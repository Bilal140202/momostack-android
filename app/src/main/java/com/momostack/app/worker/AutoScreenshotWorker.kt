package com.momostack.app.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.momostack.app.feature.screenshotvault.service.AutoScreenshotCapture

/**
 * Periodic backstop for auto screenshot capture (every 15 minutes while enabled),
 * covering screenshots taken while the app process was dead. The scan itself
 * no-ops when capture is off or the photo permission was revoked.
 */
class AutoScreenshotWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            AutoScreenshotCapture.scan(applicationContext)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
