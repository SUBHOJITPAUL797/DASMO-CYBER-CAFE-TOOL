package com.example.data

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

/**
 * User-selectable layout options when combining 2+ scanned pages into a single image.
 */
enum class MultiPageLayoutMode(
    val shortLabel: String,
    val description: String
) {
    AUTO(
        shortLabel = "Auto",
        description = "Smart A4 for 2 ID cards, vertical stack otherwise"
    ),
    STACK_VERTICAL(
        shortLabel = "Stack",
        description = "All pages stacked top-to-bottom in one column"
    ),
    A4_ID_GRID(
        shortLabel = "ID Grid",
        description = "ID cards arranged neatly on an A4 sheet (up to 6)"
    ),
    A4_PAGE_GRID(
        shortLabel = "A4 Grid",
        description = "Full pages arranged side-by-side or in a grid on A4"
    ),
    SIDE_BY_SIDE(
        shortLabel = "Side-by-Side",
        description = "Pages placed left-to-right at matching height"
    )
}

data class PageSize(
    val width: Int,
    val height: Int
)

data class PagePlacement(
    val index: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

data class MultiPageLayoutPlan(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val placements: List<PagePlacement>,
    val drawPageBorder: Boolean = false
)

enum class LayoutQualityTier(val label: String) {
    EXCELLENT("Razor sharp"),
    GOOD("Clean & readable"),
    COMPACT("Smaller text • PDF is sharper")
}

data class LayoutQualityHint(
    val tier: LayoutQualityTier,
    val summary: String
)

object MultiPageLayoutSpec {
    const val A4_PORTRAIT_W = 1654
    const val A4_PORTRAIT_H = 2339
    const val A4_LANDSCAPE_W = 2339
    const val A4_LANDSCAPE_H = 1654

    const val MAX_STACK_WIDTH = 2400
    const val MAX_STACK_HEIGHT = 3600
    const val MAX_SIDE_BY_SIDE_WIDTH = 3600
    const val MAX_SIDE_BY_SIDE_HEIGHT = 2400

    const val RECOMMENDED_MAX_ID_CARDS_PER_A4 = 6
    const val RECOMMENDED_MAX_A4_PAGES_STACKED = 3

    /**
     * Returns whether this layout produces a composed single sheet that should be
     * embedded directly when the user exports as PDF (instead of splitting back into separate pages).
     */
    fun isSingleComposedSheetPdf(mode: MultiPageLayoutMode, isAutoA4IdSheet: Boolean): Boolean {
        return when (mode) {
            MultiPageLayoutMode.AUTO -> isAutoA4IdSheet
            MultiPageLayoutMode.STACK_VERTICAL -> false
            MultiPageLayoutMode.A4_ID_GRID -> true
            MultiPageLayoutMode.A4_PAGE_GRID -> true
            MultiPageLayoutMode.SIDE_BY_SIDE -> true
        }
    }

    /**
     * Returns true when the confirmation preview file can be reused directly without
     * running a second lossy compression pass (same target KB, same codec, non-empty file,
     * and not sourced from an un-compressed raw single page).
     */
    fun shouldReuseCompressedPreview(
        previewExists: Boolean,
        previewLengthBytes: Long,
        previewTargetSizeKb: Int,
        previewCodec: String,
        requestedTargetSizeKb: Int,
        requestedCodec: String,
        isFromRawSinglePage: Boolean
    ): Boolean {
        if (isFromRawSinglePage) return false
        if (!previewExists || previewLengthBytes <= 0L) return false
        if (previewTargetSizeKb <= 0 || previewTargetSizeKb != requestedTargetSizeKb) return false
        return previewCodec.isNotBlank() && previewCodec.equals(requestedCodec, ignoreCase = true)
    }

    /**
     * Provides a clear quality hint for the given page count and layout choice.
     */
    fun qualityHint(mode: MultiPageLayoutMode, pageCount: Int): LayoutQualityHint {
        val n = pageCount.coerceAtLeast(1)
        if (n == 1) {
            return LayoutQualityHint(LayoutQualityTier.EXCELLENT, "Original single-page crop")
        }
        return when (mode) {
            MultiPageLayoutMode.AUTO -> when {
                n == 2 -> LayoutQualityHint(
                    LayoutQualityTier.EXCELLENT,
                    "2 pages • Auto A4 for ID cards or crisp vertical stack"
                )
                n <= 3 -> LayoutQualityHint(
                    LayoutQualityTier.GOOD,
                    "$n pages stacked • Best at 500 KB+"
                )
                else -> LayoutQualityHint(
                    LayoutQualityTier.COMPACT,
                    "$n pages stacked • Try A4 Grid or PDF for sharper text"
                )
            }
            MultiPageLayoutMode.STACK_VERTICAL -> when {
                n == 2 -> LayoutQualityHint(
                    LayoutQualityTier.EXCELLENT,
                    "2 pages top-to-bottom • Full width, zero cropping"
                )
                n == 3 -> LayoutQualityHint(
                    LayoutQualityTier.GOOD,
                    "3 pages stacked • Best at 500 KB–1 MB+"
                )
                else -> LayoutQualityHint(
                    LayoutQualityTier.COMPACT,
                    "$n pages stacked vertically • PDF stays sharper"
                )
            }
            MultiPageLayoutMode.A4_ID_GRID -> {
                val (cols, rows) = computeIdGridDimensions(n)
                when {
                    n <= 2 -> LayoutQualityHint(
                        LayoutQualityTier.EXCELLENT,
                        "2 ID cards • Large A4 front & back"
                    )
                    n <= 4 -> LayoutQualityHint(
                        LayoutQualityTier.EXCELLENT,
                        "$n ID cards • $cols×$rows A4 grid (250–500 KB+)"
                    )
                    n <= 6 -> LayoutQualityHint(
                        LayoutQualityTier.GOOD,
                        "$n ID cards • $cols×$rows A4 grid (500 KB+)"
                    )
                    else -> LayoutQualityHint(
                        LayoutQualityTier.COMPACT,
                        "$n ID cards • $cols×$rows A4 grid (best ≤ 6 per sheet)"
                    )
                }
            }
            MultiPageLayoutMode.A4_PAGE_GRID -> {
                val (cols, rows, isLandscape) = computePageGridDimensions(n)
                val orientation = if (isLandscape) "Landscape A4" else "Portrait A4"
                when {
                    n == 2 -> LayoutQualityHint(
                        LayoutQualityTier.EXCELLENT,
                        "2 pages side-by-side on $orientation"
                    )
                    n <= 4 -> LayoutQualityHint(
                        LayoutQualityTier.GOOD,
                        "$n pages • $cols×$rows grid on $orientation"
                    )
                    else -> LayoutQualityHint(
                        LayoutQualityTier.COMPACT,
                        "$n pages • $cols×$rows grid • PDF is sharper"
                    )
                }
            }
            MultiPageLayoutMode.SIDE_BY_SIDE -> when {
                n == 2 -> LayoutQualityHint(
                    LayoutQualityTier.EXCELLENT,
                    "2 pages left-to-right • Zero cropping"
                )
                n == 3 -> LayoutQualityHint(
                    LayoutQualityTier.GOOD,
                    "3 pages left-to-right • Best at 500 KB+"
                )
                else -> LayoutQualityHint(
                    LayoutQualityTier.COMPACT,
                    "$n pages wide strip • Grid or PDF stays sharper"
                )
            }
        }
    }

    /**
     * Grid dimensions (columns, rows) for A4 ID Card Grid mode.
     * - 1 card: 1x1
     * - 2 cards: 1x2 (front above back, large landscape slots)
     * - 3..4 cards: 2x2
     * - 5..6 cards: 2x3
     * - 7+ cards: 2xceil(n/2) or 3 columns for 9+
     */
    fun computeIdGridDimensions(count: Int): Pair<Int, Int> {
        val n = count.coerceAtLeast(1)
        return when {
            n == 1 -> 1 to 1
            n == 2 -> 1 to 2
            n <= 4 -> 2 to 2
            n <= 6 -> 2 to 3
            n <= 8 -> 2 to 4
            else -> {
                val cols = 3
                cols to ceil(n.toFloat() / cols).toInt()
            }
        }
    }

    /**
     * Grid dimensions (columns, rows, useLandscapeA4) for A4 Page Grid mode.
     * For 2 portrait full pages, landscape A4 side-by-side uses ~95% of the sheet area
     * instead of shrinking both vertically.
     */
    fun computePageGridDimensions(count: Int): Triple<Int, Int, Boolean> {
        val n = count.coerceAtLeast(1)
        return when {
            n == 1 -> Triple(1, 1, false)
            n == 2 -> Triple(2, 1, true)
            n <= 4 -> Triple(2, 2, false)
            n <= 6 -> Triple(3, 2, true)
            n <= 9 -> Triple(3, 3, false)
            else -> {
                val cols = 4
                val rows = ceil(n.toFloat() / cols).toInt()
                Triple(cols, rows, cols >= rows)
            }
        }
    }

    /**
     * Computes exact non-overlapping, zero-clipping draw coordinates for every input page.
     */
    fun computeLayout(
        sizes: List<PageSize>,
        mode: MultiPageLayoutMode
    ): MultiPageLayoutPlan {
        require(sizes.isNotEmpty()) { "At least one page size is required" }
        val safeSizes = sizes.map { PageSize(it.width.coerceAtLeast(1), it.height.coerceAtLeast(1)) }
        if (safeSizes.size == 1) {
            val s = safeSizes[0]
            return MultiPageLayoutPlan(
                canvasWidth = s.width,
                canvasHeight = s.height,
                placements = listOf(PagePlacement(0, 0f, 0f, s.width.toFloat(), s.height.toFloat())),
                drawPageBorder = false
            )
        }

        return when (mode) {
            MultiPageLayoutMode.AUTO,
            MultiPageLayoutMode.STACK_VERTICAL -> computeVerticalStackLayout(safeSizes)
            MultiPageLayoutMode.A4_ID_GRID -> {
                val (cols, rows) = computeIdGridDimensions(safeSizes.size)
                computeGridLayout(
                    sizes = safeSizes,
                    canvasW = A4_PORTRAIT_W,
                    canvasH = A4_PORTRAIT_H,
                    cols = cols,
                    rows = rows,
                    outerMargin = 64f,
                    cellGap = 44f,
                    drawPageBorder = false
                )
            }
            MultiPageLayoutMode.A4_PAGE_GRID -> {
                val (cols, rows, isLandscape) = computePageGridDimensions(safeSizes.size)
                val canvasW = if (isLandscape) A4_LANDSCAPE_W else A4_PORTRAIT_W
                val canvasH = if (isLandscape) A4_LANDSCAPE_H else A4_PORTRAIT_H
                computeGridLayout(
                    sizes = safeSizes,
                    canvasW = canvasW,
                    canvasH = canvasH,
                    cols = cols,
                    rows = rows,
                    outerMargin = 48f,
                    cellGap = 32f,
                    drawPageBorder = true
                )
            }
            MultiPageLayoutMode.SIDE_BY_SIDE -> computeSideBySideLayout(safeSizes)
        }
    }

    private fun computeVerticalStackLayout(sizes: List<PageSize>): MultiPageLayoutPlan {
        val margin = 40f
        if (sizes.size == 2) {
            val s0 = sizes[0]
            val s1 = sizes[1]
            val targetW = min(maxOf(s0.width, s1.width), MAX_STACK_WIDTH)
            val scale0 = targetW.toFloat() / s0.width.toFloat()
            val scale1 = targetW.toFloat() / s1.width.toFloat()
            val h0 = (s0.height * scale0).coerceAtLeast(1f)
            val h1 = (s1.height * scale1).coerceAtLeast(1f)
            val totalH = (margin + h0 + margin + h1 + margin).toInt().coerceAtLeast(1)
            return MultiPageLayoutPlan(
                canvasWidth = targetW,
                canvasHeight = totalH,
                placements = listOf(
                    PagePlacement(0, 0f, margin, targetW.toFloat(), margin + h0),
                    PagePlacement(1, 0f, margin + h0 + margin, targetW.toFloat(), margin + h0 + margin + h1)
                ),
                drawPageBorder = false
            )
        }

        val rawMaxW = sizes.maxOf { it.width } + (margin * 2f)
        val rawTotalH = sizes.sumOf { it.height } + (margin * (sizes.size + 1))
        val scale = minOf(
            1.0f,
            MAX_STACK_WIDTH.toFloat() / rawMaxW,
            MAX_STACK_HEIGHT.toFloat() / rawTotalH
        )
        val canvasW = (rawMaxW * scale).toInt().coerceAtLeast(1)
        val canvasH = (rawTotalH * scale).toInt().coerceAtLeast(1)
        val scaledMargin = (margin * scale).coerceAtLeast(4f)

        val placements = mutableListOf<PagePlacement>()
        var currentY = scaledMargin
        sizes.forEachIndexed { idx, s ->
            val w = (s.width * scale).coerceAtLeast(1f)
            val h = (s.height * scale).coerceAtLeast(1f)
            val left = (canvasW - w) / 2f
            placements.add(PagePlacement(idx, left, currentY, left + w, currentY + h))
            currentY += h + scaledMargin
        }
        return MultiPageLayoutPlan(canvasW, canvasH, placements, drawPageBorder = false)
    }

    private fun computeSideBySideLayout(sizes: List<PageSize>): MultiPageLayoutPlan {
        val margin = 36f
        val targetRefH = sizes.maxOf { it.height }.coerceAtMost(MAX_SIDE_BY_SIDE_HEIGHT)
        val rawWidths = sizes.map { s ->
            (s.width.toFloat() * (targetRefH.toFloat() / s.height.toFloat())).coerceAtLeast(1f)
        }
        val rawTotalW = rawWidths.sum() + margin * (sizes.size + 1)
        val rawTotalH = targetRefH + margin * 2f

        val scale = minOf(
            1.0f,
            MAX_SIDE_BY_SIDE_WIDTH.toFloat() / rawTotalW,
            MAX_SIDE_BY_SIDE_HEIGHT.toFloat() / rawTotalH
        )
        val canvasW = (rawTotalW * scale).toInt().coerceAtLeast(1)
        val canvasH = (rawTotalH * scale).toInt().coerceAtLeast(1)
        val scaledMargin = (margin * scale).coerceAtLeast(4f)
        val contentH = (canvasH - 2f * scaledMargin).coerceAtLeast(1f)

        val placements = mutableListOf<PagePlacement>()
        var currentX = scaledMargin
        sizes.forEachIndexed { idx, s ->
            val fitScale = contentH / s.height.toFloat()
            val w = (s.width * fitScale).coerceAtLeast(1f)
            val h = (s.height * fitScale).coerceAtLeast(1f)
            val top = (canvasH - h) / 2f
            placements.add(PagePlacement(idx, currentX, top, currentX + w, top + h))
            currentX += w + scaledMargin
        }
        return MultiPageLayoutPlan(canvasW, canvasH, placements, drawPageBorder = true)
    }

    private fun computeGridLayout(
        sizes: List<PageSize>,
        canvasW: Int,
        canvasH: Int,
        cols: Int,
        rows: Int,
        outerMargin: Float,
        cellGap: Float,
        drawPageBorder: Boolean
    ): MultiPageLayoutPlan {
        val cellW = ((canvasW - outerMargin * 2f - cellGap * (cols - 1)) / cols).coerceAtLeast(1f)
        val cellH = ((canvasH - outerMargin * 2f - cellGap * (rows - 1)) / rows).coerceAtLeast(1f)

        val placements = mutableListOf<PagePlacement>()
        sizes.forEachIndexed { idx, s ->
            val row = idx / cols
            val col = idx % cols
            // Center the last row if it is partially filled for balanced cyber cafe print look
            val itemsInRow = if (row == rows - 1) sizes.size - row * cols else cols
            val rowStartX = if (itemsInRow in 1 until cols) {
                val occupiedW = itemsInRow * cellW + (itemsInRow - 1) * cellGap
                (canvasW - occupiedW) / 2f
            } else {
                outerMargin
            }
            val cellLeft = rowStartX + col * (cellW + cellGap)
            val cellTop = outerMargin + row * (cellH + cellGap)

            val scale = min(cellW / s.width.toFloat(), cellH / s.height.toFloat())
            val drawW = (s.width * scale).coerceAtLeast(1f)
            val drawH = (s.height * scale).coerceAtLeast(1f)
            val left = cellLeft + (cellW - drawW) / 2f
            val top = cellTop + (cellH - drawH) / 2f

            placements.add(PagePlacement(idx, left, top, left + drawW, top + drawH))
        }
        return MultiPageLayoutPlan(canvasW, canvasH, placements, drawPageBorder = drawPageBorder)
    }

    /**
     * Convenience helper for verifying aspect ratio preservation in tests or debug logs.
     */
    fun isAspectRatioPreserved(source: PageSize, placement: PagePlacement, tolerance: Float = 0.03f): Boolean {
        val srcRatio = source.width.toFloat() / source.height.coerceAtLeast(1).toFloat()
        val dstRatio = placement.width / placement.height.coerceAtLeast(1f)
        return abs(srcRatio - dstRatio) <= tolerance * maxOf(srcRatio, dstRatio, 1f)
    }
}
