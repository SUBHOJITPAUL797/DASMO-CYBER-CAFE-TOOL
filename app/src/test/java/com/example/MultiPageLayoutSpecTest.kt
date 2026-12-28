package com.example

import com.example.data.LayoutQualityTier
import com.example.data.MultiPageLayoutMode
import com.example.data.MultiPageLayoutSpec
import com.example.data.PagePlacement
import com.example.data.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiPageLayoutSpecTest {

    private val idCard = PageSize(1012, 638)
    private val a4Page = PageSize(1654, 2339)

    private fun assertNoClipping(planWidth: Int, planHeight: Int, placements: List<PagePlacement>) {
        placements.forEach { p ->
            assertTrue("left ${p.left} must be >= 0", p.left >= -0.01f)
            assertTrue("top ${p.top} must be >= 0", p.top >= -0.01f)
            assertTrue("right ${p.right} must be <= $planWidth", p.right <= planWidth + 0.01f)
            assertTrue("bottom ${p.bottom} must be <= $planHeight", p.bottom <= planHeight + 0.01f)
            assertTrue("width must be positive", p.width > 0f)
            assertTrue("height must be positive", p.height > 0f)
        }
    }

    private fun assertNoOverlap(placements: List<PagePlacement>) {
        for (i in placements.indices) {
            for (j in i + 1 until placements.size) {
                val a = placements[i]
                val b = placements[j]
                val separated = a.right <= b.left + 0.01f ||
                    b.right <= a.left + 0.01f ||
                    a.bottom <= b.top + 0.01f ||
                    b.bottom <= a.top + 0.01f
                assertTrue("placements $i ($a) and $j ($b) must not overlap", separated)
            }
        }
    }

    @Test
    fun allModesPreserveBoundsAndAvoidOverlapFor2To6IdCards() {
        val modes = listOf(
            MultiPageLayoutMode.STACK_VERTICAL,
            MultiPageLayoutMode.A4_ID_GRID,
            MultiPageLayoutMode.A4_PAGE_GRID,
            MultiPageLayoutMode.SIDE_BY_SIDE
        )
        for (mode in modes) {
            for (count in listOf(2, 3, 4, 5, 6)) {
                val sizes = List(count) { idCard }
                val plan = MultiPageLayoutSpec.computeLayout(sizes, mode)
                assertEquals(count, plan.placements.size)
                assertNoClipping(plan.canvasWidth, plan.canvasHeight, plan.placements)
                assertNoOverlap(plan.placements)
                plan.placements.forEachIndexed { idx, placement ->
                    assertTrue(
                        "aspect ratio broken for $mode count=$count idx=$idx",
                        MultiPageLayoutSpec.isAspectRatioPreserved(sizes[idx], placement)
                    )
                }
            }
        }
    }

    @Test
    fun allModesPreserveBoundsAndAvoidOverlapFor2To6A4Pages() {
        val modes = listOf(
            MultiPageLayoutMode.STACK_VERTICAL,
            MultiPageLayoutMode.A4_ID_GRID,
            MultiPageLayoutMode.A4_PAGE_GRID,
            MultiPageLayoutMode.SIDE_BY_SIDE
        )
        for (mode in modes) {
            for (count in listOf(2, 3, 4, 5, 6, 8)) {
                val sizes = List(count) { a4Page }
                val plan = MultiPageLayoutSpec.computeLayout(sizes, mode)
                assertEquals(count, plan.placements.size)
                assertNoClipping(plan.canvasWidth, plan.canvasHeight, plan.placements)
                assertNoOverlap(plan.placements)
            }
        }
    }

    @Test
    fun idGridUsesExpectedDimensions() {
        assertEquals(1 to 2, MultiPageLayoutSpec.computeIdGridDimensions(2))
        assertEquals(2 to 2, MultiPageLayoutSpec.computeIdGridDimensions(3))
        assertEquals(2 to 2, MultiPageLayoutSpec.computeIdGridDimensions(4))
        assertEquals(2 to 3, MultiPageLayoutSpec.computeIdGridDimensions(5))
        assertEquals(2 to 3, MultiPageLayoutSpec.computeIdGridDimensions(6))
    }

    @Test
    fun pageGridUsesLandscapeA4ForTwoPages() {
        val (cols, rows, isLandscape) = MultiPageLayoutSpec.computePageGridDimensions(2)
        assertEquals(2, cols)
        assertEquals(1, rows)
        assertTrue(isLandscape)

        val plan = MultiPageLayoutSpec.computeLayout(listOf(a4Page, a4Page), MultiPageLayoutMode.A4_PAGE_GRID)
        assertEquals(MultiPageLayoutSpec.A4_LANDSCAPE_W, plan.canvasWidth)
        assertEquals(MultiPageLayoutSpec.A4_LANDSCAPE_H, plan.canvasHeight)
        assertTrue(plan.drawPageBorder)
    }

    @Test
    fun qualityHintsReflectSweetSpots() {
        assertEquals(
            LayoutQualityTier.EXCELLENT,
            MultiPageLayoutSpec.qualityHint(MultiPageLayoutMode.A4_ID_GRID, 4).tier
        )
        assertEquals(
            LayoutQualityTier.GOOD,
            MultiPageLayoutSpec.qualityHint(MultiPageLayoutMode.A4_ID_GRID, 6).tier
        )
        assertEquals(
            LayoutQualityTier.COMPACT,
            MultiPageLayoutSpec.qualityHint(MultiPageLayoutMode.A4_ID_GRID, 7).tier
        )
        assertEquals(
            LayoutQualityTier.COMPACT,
            MultiPageLayoutSpec.qualityHint(MultiPageLayoutMode.STACK_VERTICAL, 5).tier
        )
        assertEquals(
            LayoutQualityTier.EXCELLENT,
            MultiPageLayoutSpec.qualityHint(MultiPageLayoutMode.A4_PAGE_GRID, 2).tier
        )
    }

    @Test
    fun pdfModePreservesComposedSheetsAndSplitsStacks() {
        assertTrue(MultiPageLayoutSpec.isSingleComposedSheetPdf(MultiPageLayoutMode.A4_ID_GRID, false))
        assertTrue(MultiPageLayoutSpec.isSingleComposedSheetPdf(MultiPageLayoutMode.A4_PAGE_GRID, false))
        assertTrue(MultiPageLayoutSpec.isSingleComposedSheetPdf(MultiPageLayoutMode.SIDE_BY_SIDE, false))
        assertFalse(MultiPageLayoutSpec.isSingleComposedSheetPdf(MultiPageLayoutMode.STACK_VERTICAL, false))
        assertTrue(MultiPageLayoutSpec.isSingleComposedSheetPdf(MultiPageLayoutMode.AUTO, true))
        assertFalse(MultiPageLayoutSpec.isSingleComposedSheetPdf(MultiPageLayoutMode.AUTO, false))
    }

    @Test
    fun shouldReuseCompressedPreviewAvoidsDoubleCompression() {
        assertTrue(
            MultiPageLayoutSpec.shouldReuseCompressedPreview(
                previewExists = true,
                previewLengthBytes = 120_000L,
                previewTargetSizeKb = 250,
                previewCodec = "WEBP",
                requestedTargetSizeKb = 250,
                requestedCodec = "webp",
                isFromRawSinglePage = false
            )
        )
        assertFalse(
            MultiPageLayoutSpec.shouldReuseCompressedPreview(
                previewExists = true,
                previewLengthBytes = 120_000L,
                previewTargetSizeKb = 250,
                previewCodec = "WEBP",
                requestedTargetSizeKb = 100,
                requestedCodec = "WEBP",
                isFromRawSinglePage = false
            )
        )
        assertFalse(
            MultiPageLayoutSpec.shouldReuseCompressedPreview(
                previewExists = true,
                previewLengthBytes = 120_000L,
                previewTargetSizeKb = 250,
                previewCodec = "WEBP",
                requestedTargetSizeKb = 250,
                requestedCodec = "JPEG",
                isFromRawSinglePage = false
            )
        )
        assertFalse(
            MultiPageLayoutSpec.shouldReuseCompressedPreview(
                previewExists = true,
                previewLengthBytes = 120_000L,
                previewTargetSizeKb = 250,
                previewCodec = "WEBP",
                requestedTargetSizeKb = 250,
                requestedCodec = "WEBP",
                isFromRawSinglePage = true
            )
        )
        assertFalse(
            MultiPageLayoutSpec.shouldReuseCompressedPreview(
                previewExists = true,
                previewLengthBytes = 0L,
                previewTargetSizeKb = 250,
                previewCodec = "WEBP",
                requestedTargetSizeKb = 250,
                requestedCodec = "WEBP",
                isFromRawSinglePage = false
            )
        )
    }
}
