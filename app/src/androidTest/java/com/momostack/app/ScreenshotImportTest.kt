package com.momostack.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.content.Intent
import android.graphics.Paint
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.momostack.app.feature.screenshotvault.data.ScreenshotVaultDatabase
import com.momostack.app.feature.screenshotvault.data.ScreenshotVaultRepository
import com.momostack.app.ui.ShareCaptureActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Does the screenshot import work when the app is handed a valid image?
 *
 * The launch-film capture could not get an image into the vault through the
 * system UI, which left two possibilities: the app cannot import, or the
 * automation cannot drive the picker. This test removes the automation from the
 * question: it builds a real PNG inside the app's own files directory, wraps it
 * in a content URI through the app's own FileProvider, and calls the exact
 * entry point the share sheet calls. Then it asserts what a user would see:
 * an item in the vault, text on it, and a search hit on a word that exists only
 * inside the image.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotImportTest {

    private val report = StringBuilder()

    @Test
    fun importFromFileProviderUri_extractsText_andIsSearchable() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = ScreenshotVaultDatabase.getDatabase(ctx)
        val dao = db.screenshotDao()
        val repo = ScreenshotVaultRepository(ctx, dao)

        val before = dao.getScreenshotCount()
        report.appendLine("count_before=$before")

        // 1. a real PNG, drawn here, with text a user would have screenshotted
        val dir = File(ctx.filesDir, "screenshots").apply { mkdirs() }
        val png = File(dir, "import_test_${System.currentTimeMillis()}.png")
        drawTextPng(png, listOf("Espresso notes", "the crema sits on top", "reference 48213"))
        report.appendLine("png=${png.absolutePath} bytes=${png.length()}")

        // 2. a content URI the app can read, through its own FileProvider
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", png)
        report.appendLine("uri=$uri")

        // 3. the same entry point the share sheet calls
        val saved = repo.importScreenshotFromUri(uri)
        report.appendLine("saved_id=${saved.id}")
        report.appendLine("saved_text_len=${saved.extractedText.length}")

        // 4. what a user sees
        val after = dao.getScreenshotCount()
        report.appendLine("count_after=$after")
        assertEquals("one item was added to the vault", before + 1, after)

        val all = dao.getAllScreenshotsList()
        val item = all.firstOrNull { it.id == saved.id }
        assertTrue("the saved item is in the vault", item != null)
        val text = item!!.extractedText
        report.appendLine("extracted_text=[${text.replace("\n", " | ")}]")
        assertTrue("OCR produced text on the imported screenshot, got: '$text'", text.isNotBlank())

        // 5. the search the Screenshot Vault actually runs
        val hits = dao.searchScreenshots("crema").first()
        report.appendLine("search_hits=${hits.size}")
        assertTrue("searching 'crema' finds the screenshot", hits.isNotEmpty())
        assertTrue(
            "the hit is the item we imported",
            hits.any { it.id == saved.id }
        )
        assertTrue(
            "the word came out of the image",
            text.lowercase().contains("crema")
        )

        writeReport(ctx)
    }

    private fun drawTextPng(target: File, lines: List<String>) {
        val w = 900
        val h = 500
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 64f
            isAntiAlias = true
        }
        var y = 140f
        for (line in lines) {
            canvas.drawText(line, 60f, y, paint)
            y += 110f
        }
        FileOutputStream(target).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
    }

    private fun writeReport(ctx: android.content.Context) {
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        File(dir, "import_test.txt").writeText(report.toString())
    }

    /**
     * The entry point the capture uses: a plain ACTION_SEND of an image, aimed at
     * the app's share activity, carrying a content URI it can read. If this passes,
     * a capture run can seed and import a screenshot without the system picker.
     */
    @Test
    fun shareIntentToCaptureActivity_addsToVault() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = ScreenshotVaultDatabase.getDatabase(ctx)
        val dao = db.screenshotDao()
        val before = dao.getScreenshotCount()

        val dir = File(ctx.filesDir, "screenshots").apply { mkdirs() }
        val png = File(dir, "share_test_${System.currentTimeMillis()}.png")
        drawTextPng(png, listOf("Shared from another app", "crema again 77821"))
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", png)

        val intent = Intent(ctx, ShareCaptureActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)

        var after = before
        var waited = 0
        while (after <= before && waited < 20000) {
            Thread.sleep(250)
            waited += 250
            after = dao.getScreenshotCount()
        }
        println("SHARE_INTENT before=$before after=$after waited=${waited}ms")
        assertEquals("the shared image reached the vault", before + 1, after)

        val newest = dao.getAllScreenshotsList().firstOrNull()
        assertTrue("the newest vault item has OCR text", newest != null && newest.extractedText.isNotBlank())
        assertTrue(
            "the text came out of the shared image, got: '${newest?.extractedText}'",
            newest!!.extractedText.lowercase().contains("crema")
        )
        writeReport(ctx)
    }
}
