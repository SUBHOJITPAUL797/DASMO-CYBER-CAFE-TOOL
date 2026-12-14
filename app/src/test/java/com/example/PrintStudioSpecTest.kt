package com.example

import com.example.data.NormalizedCropRect
import com.example.data.PrintCardScalePreset
import com.example.data.PrintSheetItem
import com.example.data.PrintSheetLayoutMode
import com.example.data.PrintSlotRect
import com.example.data.PrintStudioSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintStudioSpecTest {

    @Test
    fun computeIdCardPairSlots_sameSizeCenteredAndEqualVerticalSpacing() {
        for (preset in PrintCardScalePreset.entries) {
            val (front, back) = PrintStudioSpec.computeIdCardPairSlots(
                pageWidth = PrintStudioSpec.A4_PRINT_WIDTH_PX,
                pageHeight = PrintStudioSpec.A4_PRINT_HEIGHT_PX,
                cardWidthFraction = preset.widthFraction
            )

            // Front and Back MUST be identical dimensions
            assertEquals("Widths must match for $preset", front.width, back.width, 0.01f)
            assertEquals("Heights must match for $preset", front.height, back.height, 0.01f)

            // Centered horizontally on A4
            val expectedCenterX = PrintStudioSpec.A4_PRINT_WIDTH_PX / 2f
            assertEquals(expectedCenterX, front.centerX, 0.5f)
            assertEquals(expectedCenterX, back.centerX, 0.5f)

            // Exact equal vertical distance: top margin == middle gap == bottom margin
            val topGap = front.top
            val middleGap = back.top - front.bottom
            val bottomGap = PrintStudioSpec.A4_PRINT_HEIGHT_PX - back.bottom
            assertEquals("Top gap must equal middle gap", topGap, middleGap, 0.5f)
            assertEquals("Middle gap must equal bottom gap", middleGap, bottomGap, 0.5f)
            assertTrue("Cards must leave positive print margins", topGap > 50f)
        }
    }

    @Test
    fun computeSingleCardSlot_matchesUpperCardAndNeverStretchesToFullPage() {
        val (frontPair, _) = PrintStudioSpec.computeIdCardPairSlots(
            pageWidth = PrintStudioSpec.A4_PRINT_WIDTH_PX,
            pageHeight = PrintStudioSpec.A4_PRINT_HEIGHT_PX,
            cardWidthFraction = PrintCardScalePreset.LARGE_CLEAR.widthFraction
        )
        val singleSlot = PrintStudioSpec.computeSingleCardSlot(
            pageWidth = PrintStudioSpec.A4_PRINT_WIDTH_PX,
            pageHeight = PrintStudioSpec.A4_PRINT_HEIGHT_PX,
            cardWidthFraction = PrintCardScalePreset.LARGE_CLEAR.widthFraction
        )

        assertEquals(frontPair.left, singleSlot.left, 0.01f)
        assertEquals(frontPair.top, singleSlot.top, 0.01f)
        assertEquals(frontPair.width, singleSlot.width, 0.01f)
        assertEquals(frontPair.height, singleSlot.height, 0.01f)
    }

    @Test
    fun computeFullA4Slot_providesCleanPrinterSafeMargins() {
        val full = PrintStudioSpec.computeFullA4Slot(
            pageWidth = PrintStudioSpec.A4_PRINT_WIDTH_PX,
            pageHeight = PrintStudioSpec.A4_PRINT_HEIGHT_PX
        )
        assertTrue(full.left > 0f && full.top > 0f)
        assertEquals(full.left, PrintStudioSpec.A4_PRINT_WIDTH_PX - full.right, 0.5f)
        assertEquals(full.top, PrintStudioSpec.A4_PRINT_HEIGHT_PX - full.bottom, 0.5f)
        assertTrue(full.width > PrintStudioSpec.A4_PRINT_WIDTH_PX * 0.90f)
        assertTrue(full.height > PrintStudioSpec.A4_PRINT_HEIGHT_PX * 0.90f)
    }

    @Test
    fun fitImageInsideSlot_preservesAspectRatioWithoutClipping() {
        val slot = PrintSlotRect(100f, 200f, 1100f, 830f)

        // Wide landscape photo inside slot
        val fitWide = PrintStudioSpec.fitImageInsideSlot(2000, 1000, slot)
        assertEquals(2f, fitWide.width / fitWide.height, 0.01f)
        assertTrue(fitWide.left >= slot.left - 0.1f && fitWide.right <= slot.right + 0.1f)
        assertTrue(fitWide.top >= slot.top - 0.1f && fitWide.bottom <= slot.bottom + 0.1f)
        assertEquals(slot.centerX, fitWide.centerX, 0.5f)
        assertEquals(slot.centerY, fitWide.centerY, 0.5f)

        // Tall portrait photo inside slot
        val fitTall = PrintStudioSpec.fitImageInsideSlot(900, 1800, slot)
        assertEquals(0.5f, fitTall.width / fitTall.height, 0.01f)
        assertTrue(fitTall.left >= slot.left - 0.1f && fitTall.right <= slot.right + 0.1f)
        assertTrue(fitTall.top >= slot.top - 0.1f && fitTall.bottom <= slot.bottom + 0.1f)
        assertEquals(slot.centerX, fitTall.centerX, 0.5f)
        assertEquals(slot.centerY, fitTall.centerY, 0.5f)
    }

    @Test
    fun expandFaceRectToPortraitBox_padsFullHeadShouldersAndClampsBounds() {
        val expanded = PrintStudioSpec.expandFaceRectToPortraitBox(
            faceLeft = 100f,
            faceTop = 80f,
            faceRight = 200f,
            faceBottom = 180f,
            imageWidth = 1000,
            imageHeight = 600
        )
        assertTrue(expanded.left < 100f)
        assertTrue(expanded.top < 80f)
        assertTrue(expanded.right > 200f)
        assertTrue(expanded.bottom > 180f)

        // Near edge clamp check
        val edgeExpanded = PrintStudioSpec.expandFaceRectToPortraitBox(
            faceLeft = 5f,
            faceTop = 5f,
            faceRight = 95f,
            faceBottom = 95f,
            imageWidth = 100,
            imageHeight = 100
        )
        assertEquals(0f, edgeExpanded.left, 0.01f)
        assertEquals(0f, edgeExpanded.top, 0.01f)
        assertEquals(100f, edgeExpanded.right, 0.01f)
        assertEquals(100f, edgeExpanded.bottom, 0.01f)
    }

    @Test
    fun computeFeatheredBoxWeight_protectsCoreAndTapersCleanlyAtEdge() {
        val box = PrintSlotRect(100f, 100f, 200f, 220f)
        val feather = 10f

        assertEquals(0f, PrintStudioSpec.computeFeatheredBoxWeight(50f, 150f, box, feather), 0.001f)
        assertEquals(1f, PrintStudioSpec.computeFeatheredBoxWeight(150f, 160f, box, feather), 0.001f)

        val midFeather = PrintStudioSpec.computeFeatheredBoxWeight(105f, 160f, box, feather)
        assertTrue("Expected smooth transition in (0,1), got $midFeather", midFeather in 0.45f..0.55f)
    }

    @Test
    fun assignImagesToSheets_fillsEmptySlotsThenPairsRemaining() {
        val initial = listOf(
            PrintSheetItem(id = "s1", label = "Sheet 1", layoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK)
        )
        val result = PrintStudioSpec.assignImagesToSheets(
            existingSheets = initial,
            newImagePaths = listOf("/tmp/a_front.jpg", "/tmp/a_back.jpg", "/tmp/b_front.jpg"),
            preferredMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK,
            idGenerator = { idx -> "gen_$idx" }
        )

        assertEquals(2, result.size)
        assertEquals("/tmp/a_front.jpg", result[0].frontImagePath)
        assertEquals("/tmp/a_back.jpg", result[0].backImagePath)
        assertEquals("/tmp/b_front.jpg", result[1].frontImagePath)
        assertNull(result[1].backImagePath)
        assertEquals("Sheet 1", result[0].label)
        assertEquals("Sheet 2", result[1].label)
    }

    @Test
    fun normalizedCropRect_enforcesMinimumSpanAndValidatesFullImage() {
        val full = NormalizedCropRect()
        assertTrue(full.isFullImage())

        val collapsed = NormalizedCropRect(0.6f, 0.6f, 0.61f, 0.61f).normalized(minSpan = 0.1f)
        assertTrue(collapsed.widthFraction >= 0.099f)
        assertTrue(collapsed.heightFraction >= 0.099f)
        assertFalse(collapsed.isFullImage())
    }

    @Test
    fun computeSmartCropFromGridSignals_trimsQuietOuterMarginWithSafetyPadding() {
        val rows = FloatArray(100) { r -> if (r in 18..75) 0.72f else 0.02f }
        val cols = FloatArray(100) { c -> if (c in 15..84) 0.68f else 0.03f }

        val rect = PrintStudioSpec.computeSmartCropFromGridSignals(rows, cols)
        assertFalse("Expected surrounding desk border to be trimmed", rect.isFullImage())
        // Must include a cushion around indices [15..84] x [18..75] so corners are never clipped
        assertTrue(rect.left <= 0.15f && rect.left >= 0.10f)
        assertTrue(rect.top <= 0.18f && rect.top >= 0.12f)
        assertTrue(rect.right >= 0.85f && rect.right <= 0.90f)
        assertTrue(rect.bottom >= 0.76f && rect.bottom <= 0.82f)
    }

    @Test
    fun computeSmartCropFromGridSignals_preservesFullBleedAndRejectsOverCrop() {
        val fullRows = FloatArray(100) { 0.7f }
        val fullCols = FloatArray(100) { 0.7f }
        assertTrue(PrintStudioSpec.computeSmartCropFromGridSignals(fullRows, fullCols).isFullImage())

        val tinyRows = FloatArray(100) { r -> if (r in 45..52) 0.6f else 0.0f }
        val tinyCols = FloatArray(100) { c -> if (c in 45..52) 0.6f else 0.0f }
        assertTrue(
            "Tiny central region must fail safety area guard and stay full image",
            PrintStudioSpec.computeSmartCropFromGridSignals(tinyRows, tinyCols).isFullImage()
        )
    }
}
