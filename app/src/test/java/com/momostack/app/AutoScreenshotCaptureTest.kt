package com.momostack.app

import com.momostack.app.feature.screenshotvault.service.AutoScreenshotCapture
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoScreenshotCaptureTest {

    @Test
    fun `screenshots bucket matches`() {
        assertTrue(AutoScreenshotCapture.isScreenshotLocation("Screenshots", null))
        assertTrue(AutoScreenshotCapture.isScreenshotLocation("screenshots", "Pictures/Screenshots/"))
    }

    @Test
    fun `screenshots relative path matches`() {
        assertTrue(AutoScreenshotCapture.isScreenshotLocation("Camera", "DCIM/Screenshots/"))
        assertTrue(AutoScreenshotCapture.isScreenshotLocation(null, "Pictures/Screenshots/"))
    }

    @Test
    fun `other folders do not match`() {
        assertFalse(AutoScreenshotCapture.isScreenshotLocation("Camera", "DCIM/Camera/"))
        assertFalse(AutoScreenshotCapture.isScreenshotLocation("Download", "Download/"))
        assertFalse(AutoScreenshotCapture.isScreenshotLocation(null, null))
    }
}
