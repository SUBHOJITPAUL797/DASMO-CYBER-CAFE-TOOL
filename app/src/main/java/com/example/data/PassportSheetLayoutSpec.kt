package com.example.data

import kotlin.math.min
import kotlin.math.roundToInt

data class SheetPhotoSlot(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class ComputedSheetLayout(
    val sheetWidthPx: Int,
    val sheetHeightPx: Int,
    val cellWidthPx: Int,
    val cellHeightPx: Int,
    val slots: List<SheetPhotoSlot>
)

/**
 * Pure-Kotlin geometry engine for 4×6 inch (1800×1200 px @ 300 DPI) passport print sheets
 * supporting 4, 5, 6, and 8 photo grids without overlap or clipping.
 */
object PassportSheetLayoutSpec {
    const val SHEET_WIDTH_PX = 1800
    const val SHEET_HEIGHT_PX = 1200
    const val MIN_MARGIN_PX = 44

    fun computeLayout(
        copyCount: Int,
        cols: Int,
        rows: Int,
        singleWidthPx: Int,
        singleHeightPx: Int,
        sheetWidthPx: Int = SHEET_WIDTH_PX,
        sheetHeightPx: Int = SHEET_HEIGHT_PX,
        minMarginPx: Int = MIN_MARGIN_PX
    ): ComputedSheetLayout {
        val safeCols = cols.coerceAtLeast(1)
        val safeRows = rows.coerceAtLeast(1)
        val safeSingleW = singleWidthPx.coerceAtLeast(1)
        val safeSingleH = singleHeightPx.coerceAtLeast(1)
        val targetCount = copyCount.coerceIn(1, safeCols * safeRows)

        val maxAllowedW = ((sheetWidthPx - (safeCols + 1) * minMarginPx) / safeCols).coerceAtLeast(1)
        val maxAllowedH = ((sheetHeightPx - (safeRows + 1) * minMarginPx) / safeRows).coerceAtLeast(1)

        val candidateW = min(safeSingleW, maxAllowedW)
        val aspectH = (candidateW.toFloat() * safeSingleH.toFloat() / safeSingleW.toFloat())
            .roundToInt()
            .coerceAtLeast(1)

        val (cellW, cellH) = if (aspectH <= maxAllowedH) {
            candidateW to aspectH
        } else {
            val h = maxAllowedH
            val w = (h.toFloat() * safeSingleW.toFloat() / safeSingleH.toFloat())
                .roundToInt()
                .coerceIn(1, maxAllowedW)
            w to h
        }

        val totalGridW = safeCols * cellW
        val totalGridH = safeRows * cellH
        val gapX = ((sheetWidthPx - totalGridW) / (safeCols + 1)).coerceAtLeast(1)
        val gapY = ((sheetHeightPx - totalGridH) / (safeRows + 1)).coerceAtLeast(1)

        val slots = List(targetCount) { idx ->
            val r = idx / safeCols
            val c = idx % safeCols
            val left = (gapX + c * (cellW + gapX)).toFloat()
            val top = (gapY + r * (cellH + gapY)).toFloat()
            SheetPhotoSlot(
                left = left,
                top = top,
                right = left + cellW,
                bottom = top + cellH
            )
        }

        return ComputedSheetLayout(
            sheetWidthPx = sheetWidthPx,
            sheetHeightPx = sheetHeightPx,
            cellWidthPx = cellW,
            cellHeightPx = cellH,
            slots = slots
        )
    }
}
