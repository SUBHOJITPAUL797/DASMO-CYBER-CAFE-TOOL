package com.example

import com.example.data.PortalCaptureSpec
import com.example.data.PortalMimeMode
import com.example.data.PortalSizeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalCaptureSpecTest {

    @Test
    fun parsePortalRequestConfig_imageOnlyIntent_locksToImageMode() {
        val cfg = PortalCaptureSpec.parsePortalRequestConfig(
            intentType = "image/*",
            extraMimeTypes = null
        )
        assertEquals(PortalMimeMode.IMAGE_ONLY, cfg.mimeMode)
        assertFalse(cfg.defaultOutputAsPdf)
    }

    @Test
    fun parsePortalRequestConfig_pdfOnlyIntent_locksToPdfMode() {
        val cfg = PortalCaptureSpec.parsePortalRequestConfig(
            intentType = "application/pdf",
            extraMimeTypes = null
        )
        assertEquals(PortalMimeMode.PDF_ONLY, cfg.mimeMode)
        assertTrue(cfg.defaultOutputAsPdf)
    }

    @Test
    fun parsePortalRequestConfig_chromeExtraMimeTypesImageAndPdf_allowsBoth() {
        val cfg = PortalCaptureSpec.parsePortalRequestConfig(
            intentType = "*/*",
            extraMimeTypes = arrayOf("image/*", "application/pdf"),
            allowMultiple = true
        )
        assertEquals(PortalMimeMode.IMAGE_OR_PDF, cfg.mimeMode)
        assertFalse(cfg.defaultOutputAsPdf)
        assertTrue(cfg.allowMultiple)
    }

    @Test
    fun computeSafeTargetKb_respectsBothDecimalMbAndBinaryMibPortalLimits() {
        val twoMbBudgetKb = PortalCaptureSpec.computeSafeTargetKb(2.0, PortalSizeUnit.MB)
        val twoMbBudgetBytes = twoMbBudgetKb * 1024L
        assertTrue("2 MB budget ($twoMbBudgetBytes B) must fit under 2,000,000 B decimal MB", twoMbBudgetBytes <= 2_000_000L)
        assertTrue("2 MB budget ($twoMbBudgetBytes B) should stay high quality (>1.9 MB)", twoMbBudgetBytes >= 1_900_000L)

        val oneMbBudgetKb = PortalCaptureSpec.computeSafeTargetKb(1.0, PortalSizeUnit.MB)
        val oneMbBudgetBytes = oneMbBudgetKb * 1024L
        assertTrue("1 MB budget ($oneMbBudgetBytes B) must fit under 1,000,000 B decimal MB", oneMbBudgetBytes <= 1_000_000L)
    }

    @Test
    fun computeSafeTargetKb_addsCleanMarginForKbLimits() {
        val budget200 = PortalCaptureSpec.computeSafeTargetKb(200.0, PortalSizeUnit.KB)
        assertTrue("200 KB budget should leave safety margin (190..198 KB)", budget200 in 190..198)

        val budget50 = PortalCaptureSpec.computeSafeTargetKb(50.0, PortalSizeUnit.KB)
        assertTrue("50 KB budget should leave safety margin (45..49 KB)", budget50 in 45..49)
    }

    @Test
    fun formatReadableSize_displaysKbUnder1000AndMbAbove() {
        assertEquals("194.0 KB", PortalCaptureSpec.formatReadableSize(194L * 1024L))
        assertEquals("1.90 MB", PortalCaptureSpec.formatReadableSize(1950L * 1024L))
    }

    @Test
    fun parsePortalRequestConfig_handlesCommaSeparatedAndFileExtensions() {
        val mixedCfg = PortalCaptureSpec.parsePortalRequestConfig(
            intentType = "image/jpeg,application/pdf",
            extraMimeTypes = null
        )
        assertEquals(PortalMimeMode.IMAGE_OR_PDF, mixedCfg.mimeMode)
        assertFalse(mixedCfg.defaultOutputAsPdf)

        val pdfExtCfg = PortalCaptureSpec.parsePortalRequestConfig(
            intentType = null,
            extraMimeTypes = arrayOf(".pdf", "application/x-pdf")
        )
        assertEquals(PortalMimeMode.PDF_ONLY, pdfExtCfg.mimeMode)
        assertTrue(pdfExtCfg.defaultOutputAsPdf)

        val jpgExtCfg = PortalCaptureSpec.parsePortalRequestConfig(
            intentType = ".jpg,.jpeg,.png",
            extraMimeTypes = null
        )
        assertEquals(PortalMimeMode.IMAGE_ONLY, jpgExtCfg.mimeMode)
        assertFalse(jpgExtCfg.defaultOutputAsPdf)
    }

    @Test
    fun isPdfMagicBytes_detectsPdfSignatureAccurately() {
        assertTrue(PortalCaptureSpec.isPdfMagicBytes("%PDF-1.7".toByteArray()))
        assertFalse(PortalCaptureSpec.isPdfMagicBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertFalse(PortalCaptureSpec.isPdfMagicBytes(byteArrayOf(0x25, 0x50)))
        assertFalse(PortalCaptureSpec.isPdfMagicBytes(null))
    }

    @Test
    fun convertTargetBetweenUnits_convertsCleanlyWithoutOversizedJump() {
        assertEquals("0.5", PortalCaptureSpec.convertTargetBetweenUnits("200", PortalSizeUnit.KB, PortalSizeUnit.MB))
        assertEquals("2", PortalCaptureSpec.convertTargetBetweenUnits("2000", PortalSizeUnit.KB, PortalSizeUnit.MB))
        assertEquals("2000", PortalCaptureSpec.convertTargetBetweenUnits("2", PortalSizeUnit.MB, PortalSizeUnit.KB))
        assertEquals("500", PortalCaptureSpec.convertTargetBetweenUnits("0.5", PortalSizeUnit.MB, PortalSizeUnit.KB))
    }
}
