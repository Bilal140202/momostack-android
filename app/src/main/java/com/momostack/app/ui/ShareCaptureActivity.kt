package com.momostack.app.ui

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.momostack.app.LinkVaultApp
import com.momostack.app.classifier.AutoClassifier
import com.momostack.app.data.model.LinkItem
import com.momostack.app.data.model.ProcessingStatus
import com.momostack.app.util.UrlExtractor
import com.momostack.app.worker.EnrichmentScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class ShareCaptureActivity : ComponentActivity() {

    companion object { private const val TAG = "ShareCapture" }

    override fun onCreate(savedInstanceState: Bundle?) {
        overridePendingTransition(0, 0)
        super.onCreate(savedInstanceState)
        handleIncomingShareIntent(intent)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null || (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE && intent.action != Intent.ACTION_VIEW)) {
            finish()
            return
        }

        // 1. First extract any shared text or URL. An app link arrives as a VIEW of
        // https://bilal140202.github.io/momostack/save/?url=..., so the URL to save is the
        // query parameter; anything else on that path is the page itself, not a link to keep.
        var sharedText = when (intent.action) {
            Intent.ACTION_VIEW -> {
                val target = intent.data?.getQueryParameter("url")
                    ?: intent.dataString?.takeIf { it.startsWith("momostack://") }
                    ?: ""
                if (target.isBlank()) {
                    // Opened the plain page, not a save link: hand over to the main screen.
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                    return
                }
                target
            }
            else -> intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                ?: ""
        }

        var htmlContent: String? = null
        val clipData = intent.clipData
        if (clipData != null && clipData.itemCount > 0) {
            val item = clipData.getItemAt(0)
            if (sharedText.isBlank()) {
                sharedText = item.text?.toString() ?: ""
            }
            htmlContent = item.htmlText
        }

        // Check if shared text contains a URL (e.g. Chrome or browser link share)
        val hasUrl = sharedText.isNotBlank() && UrlExtractor.extract(sharedText).url != null

        // 2. Check for image share only when not a URL share (single or multiple)
        val imageUris: List<android.net.Uri> = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java) ?: emptyList()
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM) ?: emptyList()
                }
            }
            else -> {
                val single: android.net.Uri? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(single)
            }
        }.ifEmpty {
            // Some senders put images only in ClipData
            val cd = intent.clipData
            if (cd != null) (0 until cd.itemCount).mapNotNull { cd.getItemAt(it).uri } else emptyList()
        }

        val isImageShare = !hasUrl && imageUris.isNotEmpty() && (
            intent.type?.startsWith("image/") == true ||
            imageUris.any { contentResolver.getType(it)?.startsWith("image/") == true }
        )

        if (isImageShare) {
            handleImageShare(imageUris)
            return
        }
        if (intent.type?.startsWith("image/") == true && imageUris.isEmpty()) {
            Log.w(TAG, "Image share received with no readable image URI")
            Toast.makeText(this, "⚠️ Couldn't read that image — try sharing again", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        if (sharedText.isBlank()) {
                sharedText = item.text?.toString() ?: ""
            }
            htmlContent = item.htmlText
        }

        // Check if shared text contains a URL (e.g. Chrome or browser link share)
        val hasUrl = sharedText.isNotBlank() && UrlExtractor.extract(sharedText).url != null

        // 2. Check for image share only when not a URL share
        val imageUri: android.net.Uri? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

        val isImageShare = !hasUrl && (
            intent.type?.startsWith("image/") == true ||
            (imageUri != null && contentResolver.getType(imageUri)?.startsWith("image/") == true)
        )

        if (isImageShare && imageUri != null) {
            handleImageShare(imageUri)
            return
        }

        if (sharedText.isBlank()) {
            Toast.makeText(this, "No content found to save", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Smart format if HTML is present
        val formattedBody = if (!htmlContent.isNullOrBlank() && com.momostack.app.util.RichTextFormatter.containsHtml(htmlContent)) {
            com.momostack.app.util.RichTextFormatter.htmlToMarkdown(htmlContent)
        } else if (com.momostack.app.util.RichTextFormatter.containsHtml(sharedText)) {
            com.momostack.app.util.RichTextFormatter.htmlToMarkdown(sharedText)
        } else {
            sharedText
        }

        val extracted = UrlExtractor.extract(sharedText)
        val itemId = UUID.randomUUID().toString()

        val itemToSave = if (extracted.url != null) {
            val initialCategory = AutoClassifier.classify(extracted.domain, null, null)
            LinkItem(
                id = itemId,
                url = extracted.url,
                normalizedUrl = extracted.normalizedUrl,
                title = extracted.domain ?: extracted.url,
                domain = extracted.domain,
                notes = extracted.accompanyingText ?: if (formattedBody != sharedText) formattedBody else null,
                category = initialCategory,
                status = ProcessingStatus.PENDING
            )
        } else {
            // Smart note recognition from clipboard/text share
            val cleanTitle = formattedBody.lines().firstOrNull { it.isNotBlank() }
                ?.replace(Regex("^#+\\s*"), "")
                ?.take(50)
                ?: "Clipboard Note"

            LinkItem(
                id = itemId,
                url = "",
                title = cleanTitle,
                notes = formattedBody,
                category = "Work",
                status = ProcessingStatus.COMPLETED
            )
        }

        lifecycleScope.launch {
            val savedItem = withContext(Dispatchers.IO) {
                LinkVaultApp.instance.repository.saveOrMergeItem(itemToSave)
            }

            if (savedItem.url.isNotBlank()) {
                EnrichmentScheduler.scheduleEnrichment(applicationContext, savedItem.id)
            }

            Toast.makeText(
                applicationContext,
                if (savedItem.url.isNotBlank()) "🥟 Saved to MomoStack" else "📝 Note saved to MomoStack",
                Toast.LENGTH_SHORT
            ).show()

            finishAndRemoveTask()
        }
    }

    private fun handleImageShare(imageUris: List<android.net.Uri>) {
        lifecycleScope.launch {
            Toast.makeText(applicationContext, "📸 Saving to Screenshot Vault...", Toast.LENGTH_SHORT).show()
            var savedCount = 0
            var lastText = ""
            var lastId = 0L
            withContext(Dispatchers.IO) {
                val db = com.momostack.app.feature.screenshotvault.data.ScreenshotVaultDatabase.getDatabase(applicationContext)
                val repo = com.momostack.app.feature.screenshotvault.data.ScreenshotVaultRepository(applicationContext, db.screenshotDao())
                for (uri in imageUris) {
                    try {
                        val saved = repo.importScreenshotFromUri(uri)
                        savedCount++
                        lastText = saved.extractedText
                        lastId = saved.id
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to save shared screenshot $uri", e)
                    }
                }
            }
            if (savedCount > 0) {
                val notificationId = (lastId % 10000).toInt() + 1000
                showScreenshotCompletionNotification(notificationId, lastText)
                Toast.makeText(
                    applicationContext,
                    if (savedCount == 1) "✨ Screenshot & text saved to Vault!" else "✨ $savedCount screenshots saved to Vault!",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(applicationContext, "⚠️ Couldn't save screenshot — please try again", Toast.LENGTH_LONG).show()
            }
            finishAndRemoveTask()
        }
    }

    private fun showScreenshotCompletionNotification(notificationId: Int, text: String) {
        val copyIntent = Intent(this, com.momostack.app.feature.screenshotvault.service.CopyTextReceiver::class.java).apply {
            action = com.momostack.app.feature.screenshotvault.service.CopyTextReceiver.ACTION_COPY_TEXT
            putExtra(com.momostack.app.feature.screenshotvault.service.CopyTextReceiver.EXTRA_TEXT, text)
            putExtra(com.momostack.app.feature.screenshotvault.service.CopyTextReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val copyPendingIntent = android.app.PendingIntent.getBroadcast(
            this,
            notificationId,
            copyIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_ROUTE, "settings")
        }
        val openPendingIntent = android.app.PendingIntent.getActivity(
            this,
            notificationId + 1,
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val builder = androidx.core.app.NotificationCompat.Builder(this, com.momostack.app.MomoStackApp.SCREENSHOT_RESULTS_CHANNEL_ID)
            .setSmallIcon(com.momostack.app.R.mipmap.ic_launcher)
            .setContentTitle("✨ Transcription Completed")
            .setContentText(if (text.isBlank()) "Screenshot saved to your Vault." else text.take(80))
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text.ifBlank { "Screenshot saved to your Vault." }))
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)

        if (text.isNotBlank()) {
            builder.addAction(
                android.R.drawable.ic_menu_send,
                "Copy Text",
                copyPendingIntent
            )
        }

        val manager = getSystemService(android.app.NotificationManager::class.java)
        if (manager == null || !manager.areNotificationsEnabled()) {
            Log.w(TAG, "Notifications disabled; screenshot saved but copy-text notification not shown")
            return
        }
        manager.notify(notificationId, builder.build())
    }
}
