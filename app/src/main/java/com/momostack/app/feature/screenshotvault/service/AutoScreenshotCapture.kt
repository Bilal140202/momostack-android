package com.momostack.app.feature.screenshotvault.service

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.momostack.app.MomoStackApp
import com.momostack.app.feature.screenshotvault.data.ScreenshotVaultDatabase
import com.momostack.app.feature.screenshotvault.data.ScreenshotVaultRepository
import com.momostack.app.worker.AutoScreenshotWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Automatic screenshot capture: watches the device Screenshots folder through
 * MediaStore and imports every new screenshot into the Screenshot Vault, where it
 * gets OCR text and a copy-text notification — the same end result as sharing a
 * screenshot into the app, without the sharing step.
 *
 * Only screenshots taken after the user turns this on are imported (a watermark
 * timestamp is stored at enable time), so enabling never floods the vault with
 * the whole gallery history. Imports are deduped by MediaStore URI.
 */
object AutoScreenshotCapture {

    private const val TAG = "AutoScreenshotCapture"
    private const val PERIODIC_WORK_NAME = "momostack_auto_screenshot_capture"

    private val scanMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var observer: ContentObserver? = null
    private var pendingScan: Job? = null

    /** The runtime permission that lets MediaStore show us the Screenshots folder. */
    fun requiredPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, requiredPermission()) ==
            PackageManager.PERMISSION_GRANTED

    fun isEnabled(context: Context): Boolean =
        (context.applicationContext as MomoStackApp).userPreferences
            .isAutoCaptureScreenshotsEnabled()

    /**
     * Turn capture on or off. Turning it on stamps the watermark to now, so only
     * screenshots taken from this moment forward are imported, then arms every
     * trigger (observer + periodic worker) and runs a first scan.
     */
    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        val prefs = (appContext as MomoStackApp).userPreferences
        prefs.setAutoCaptureScreenshotsEnabled(enabled)
        if (enabled) {
            prefs.setAutoCaptureWatermarkMs(System.currentTimeMillis())
            schedulePeriodic(appContext)
            registerObserver(appContext)
            scanAsync(appContext)
        } else {
            cancelPeriodic(appContext)
            unregisterObserver(appContext)
        }
    }

    /** Re-arm triggers after process start / app open, if the user left this on. */
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        if (isEnabled(appContext)) {
            schedulePeriodic(appContext)
            registerObserver(appContext)
            scanAsync(appContext)
        }
    }

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<AutoScreenshotWorker>(15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun cancelPeriodic(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
    }

    /** While the process is alive, react to new images within seconds. */
    private fun registerObserver(context: Context) {
        if (observer != null) return
        val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                // MediaStore fires several times while a screenshot is written;
                // debounce so we scan once, after the file settles.
                pendingScan?.cancel()
                pendingScan = scope.launch {
                    delay(1_500)
                    scan(context)
                }
            }
        }
        context.contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            true,
            contentObserver
        )
        observer = contentObserver
    }

    private fun unregisterObserver(context: Context) {
        observer?.let { context.contentResolver.unregisterContentObserver(it) }
        observer = null
        pendingScan?.cancel()
        pendingScan = null
    }

    fun scanAsync(context: Context) {
        val appContext = context.applicationContext
        scope.launch { scan(appContext) }
    }

    /**
     * Import every screenshot newer than the watermark. Returns how many were
     * imported. Safe to call from any trigger; concurrent scans are serialized.
     */
    suspend fun scan(context: Context): Int = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val prefs = (appContext as MomoStackApp).userPreferences
        if (!prefs.isAutoCaptureScreenshotsEnabled()) return@withContext 0
        if (!hasPermission(appContext)) {
            Log.w(TAG, "Auto-capture on but photo permission not granted; skipping scan")
            return@withContext 0
        }

        scanMutex.withLock {
            var watermarkMs = prefs.getAutoCaptureWatermarkMs()
            if (watermarkMs <= 0L) {
                // Enabled before watermarks existed (dead toggle): start from now
                // rather than importing the entire screenshot history.
                watermarkMs = System.currentTimeMillis()
                prefs.setAutoCaptureWatermarkMs(watermarkMs)
                return@withLock 0
            }

            val candidates = queryNewScreenshots(appContext, watermarkMs)
            if (candidates.isEmpty()) return@withLock 0

            val database = ScreenshotVaultDatabase.getDatabase(appContext)
            val repository = ScreenshotVaultRepository(appContext, database.screenshotDao())
            val knownUris = database.screenshotDao().getAllOriginalUris().toHashSet()

            var imported = 0
            for (candidate in candidates) {
                val uriString = candidate.uri.toString()
                if (uriString !in knownUris) {
                    try {
                        val saved = repository.importScreenshotFromUri(candidate.uri)
                        knownUris.add(uriString)
                        imported++
                        ScreenshotNotifications.showCompletion(appContext, saved)
                    } catch (e: Exception) {
                        Log.e(TAG, "Auto-capture import failed for $uriString", e)
                    }
                }
                // Advance past this item even on failure, so one unreadable file
                // cannot block every later screenshot forever.
                if (candidate.dateAddedMs > watermarkMs) {
                    watermarkMs = candidate.dateAddedMs
                    prefs.setAutoCaptureWatermarkMs(watermarkMs)
                }
            }
            if (imported > 0) Log.i(TAG, "Auto-captured $imported screenshot(s)")
            imported
        }
    }

    private data class Candidate(val uri: Uri, val dateAddedMs: Long)

    private fun queryNewScreenshots(context: Context, watermarkMs: Long): List<Candidate> {
        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection.add(MediaStore.Images.Media.RELATIVE_PATH)
            projection.add(MediaStore.Images.Media.IS_PENDING)
        }

        // DATE_ADDED is seconds; >= plus URI dedupe covers same-second shots.
        val selection = "${MediaStore.Images.Media.DATE_ADDED} >= ?"
        val selectionArgs = arrayOf((watermarkMs / 1000).toString())
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} ASC"

        val results = mutableListOf<Candidate>()
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection.toTypedArray(),
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val bucketCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
            } else -1
            val pendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)
            } else -1

            while (cursor.moveToNext()) {
                if (pendingCol >= 0 && cursor.getInt(pendingCol) != 0) continue
                val bucket = if (bucketCol >= 0) cursor.getString(bucketCol) else null
                val relativePath = if (pathCol >= 0) cursor.getString(pathCol) else null
                if (!isScreenshotLocation(bucket, relativePath)) continue

                val id = cursor.getLong(idCol)
                val dateAddedMs = cursor.getLong(dateCol) * 1000
                if (dateAddedMs < watermarkMs) continue
                val uri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id
                )
                results.add(Candidate(uri, dateAddedMs))
            }
        }
        return results
    }

    /**
     * Screenshots live in a Screenshots bucket (Pictures/Screenshots on most
     * phones, DCIM/Screenshots on some). Match either signal, case-insensitive.
     */
    internal fun isScreenshotLocation(bucketDisplayName: String?, relativePath: String?): Boolean {
        if (bucketDisplayName?.contains("screenshot", ignoreCase = true) == true) return true
        if (relativePath == null) return false
        return relativePath.split('/', '\\')
            .any { it.contains("screenshot", ignoreCase = true) }
    }
}
