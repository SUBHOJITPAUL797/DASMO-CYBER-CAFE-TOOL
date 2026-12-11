package com.example

import com.example.data.DirectDctPdfEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class DirectDctPdfEngineTest {

    private fun buildMinimalJpegHeader(width: Int, height: Int, components: Int): ByteArray {
        // SOI (FF D8) + SOF0 (FF C0, len=11 + extra) + EOI (FF D9)
        return byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC0.toByte(),
            0x00, 0x0B, // segment length = 11
            0x08,       // precision = 8-bit
            ((height shr 8) and 0xFF).toByte(), (height and 0xFF).toByte(),
            ((width shr 8) and 0xFF).toByte(), (width and 0xFF).toByte(),
            components.toByte(),
            0x01, 0x11, 0x00,
            0xFF.toByte(), 0xD9.toByte()
        )
    }

    @Test
    fun assembleDirectDctPdfBytes_producesSpecCompliantMultiPagePdfWithDctDecode() {
        val page1Jpeg = buildMinimalJpegHeader(width = 1240, height = 1754, components = 3)
        val page2Jpeg = buildMinimalJpegHeader(width = 1000, height = 1400, components = 1)

        val pages = listOf(
            DirectDctPdfEngine.EncodedPdfPage(
                jpegBytes = page1Jpeg,
                widthPx = 1240,
                heightPx = 1754,
                qualityUsed = 78,
                isMonochromeOptimized = false
            ),
            DirectDctPdfEngine.EncodedPdfPage(
                jpegBytes = page2Jpeg,
                widthPx = 1000,
                heightPx = 1400,
                qualityUsed = 72,
                isMonochromeOptimized = true
            )
        )

        val pdfBytes = DirectDctPdfEngine.assembleDirectDctPdfBytes(pages)
        val ascii = String(pdfBytes, StandardCharsets.ISO_8859_1)

        assertTrue("Must start with PDF 1.4 header", ascii.startsWith("%PDF-1.4\n"))
        assertTrue("Must declare 2 pages", ascii.contains("/Count 2"))
        assertTrue("Must embed direct DCTDecode streams", ascii.contains("/Filter /DCTDecode"))
        assertTrue("Must declare RGB colorspace for 3-channel JPEG", ascii.contains("/ColorSpace /DeviceRGB"))
        assertTrue("Must declare Gray colorspace for 1-channel JPEG", ascii.contains("/ColorSpace /DeviceGray"))
        assertTrue("Must declare exact SOF0 dimensions", ascii.contains("/Width 1240 /Height 1754"))
        assertTrue("Must contain valid xref and EOF", ascii.contains("xref\n0 9\n") && ascii.endsWith("%%EOF\n"))

        // Verify startxref offset points directly to "xref"
        val startXrefIdx = ascii.lastIndexOf("startxref\n")
        assertTrue(startXrefIdx > 0)
        val offsetLine = ascii.substring(startXrefIdx + "startxref\n".length).substringBefore("\n").trim()
        val parsedOffset = offsetLine.toInt()
        val atOffset = String(pdfBytes, parsedOffset, 4, StandardCharsets.US_ASCII)
        assertEquals("xref", atOffset)

        // Verify every single xref entry points to the exact "<objId> 0 obj" byte position
        val xrefBlock = ascii.substring(parsedOffset, startXrefIdx)
        val xrefLines = xrefBlock.lines().filter { it.endsWith(" 00000 n ") }
        assertEquals("Must contain 8 in-use xref entries for 2 pages", 8, xrefLines.size)
        xrefLines.forEachIndexed { idx, line ->
            assertEquals("Strict PDF 1.4 20-byte xref entry (19 chars + LF)", 19, line.length)
            val objId = idx + 1
            val byteOffset = line.substring(0, 10).toInt()
            val expectedHeader = "$objId 0 obj"
            val actualHeader = String(pdfBytes, byteOffset, expectedHeader.length, StandardCharsets.US_ASCII)
            assertEquals("Object $objId offset must match exact byte header", expectedHeader, actualHeader)
        }
    }

    @Test
    fun assembleDirectDctPdfBytes_handlesLandscapeAndEmptyInputsSafely() {
        assertEquals(0, DirectDctPdfEngine.assembleDirectDctPdfBytes(emptyList()).size)

        val landscapeJpeg = buildMinimalJpegHeader(width = 1600, height = 1000, components = 3)
        val pdfBytes = DirectDctPdfEngine.assembleDirectDctPdfBytes(
            listOf(
                DirectDctPdfEngine.EncodedPdfPage(
                    jpegBytes = landscapeJpeg,
                    widthPx = 999, // intentionally mismatched to verify SOF0 header takes precedence
                    heightPx = 999,
                    qualityUsed = 80,
                    isMonochromeOptimized = false
                )
            )
        )
        val ascii = String(pdfBytes, StandardCharsets.ISO_8859_1)
        assertTrue("Must declare full ProcSet", ascii.contains("/ProcSet [/PDF /ImageB /ImageC]"))
        assertTrue("Must use SOF0 width/height", ascii.contains("/Width 1600 /Height 1000"))
        assertTrue("Must compute landscape MediaBox height 371.88 pt", ascii.contains("/MediaBox [0 0 595.00 371.88]"))
    }
}
