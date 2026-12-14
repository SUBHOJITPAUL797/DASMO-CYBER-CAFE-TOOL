package com.example.data

import kotlin.math.max
import kotlin.math.min

enum class PrintSheetLayoutMode(
    val title: String,
    val shortLabel: String,
    val subtitle: String
) {
    ID_CARD_FRONT_BACK(
        title = "Front + Back Card",
        shortLabel = "Front+Back",
        subtitle = "Same size & equal distance on A4"
    ),
    SINGLE_CARD(
        title = "Single Card on A4",
        shortLabel = "Single Card",
        subtitle = "Front-only PAN / Aadhaar card"
    ),
    FULL_A4_PAGE(
        title = "Full A4 Page",
        shortLabel = "Full A4",
        subtitle = "Long Aadhaar, certificate or letter"
    )
}

enum class PrintCardScalePreset(
    val title: String,
    val subtitle: String,
    val widthFraction: Float
) {
    LARGE_CLEAR(
        title = "Large Clear",
        subtitle = "Crisp Xerox size (~143×90 mm)",
        widthFraction = 0.68f
    ),
    EXACT_ID_SIZE(
        title = "Exact ID (86×54mm)",
        subtitle = "Real PVC card dimensions",
        widthFraction = 85.6f / 210f
    )
}

data class PrintSlotRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    fun normalized(minSpan: Float = 0.08f): NormalizedCropRect {
        val clampedSpan = minSpan.coerceIn(0.02f, 0.5f)
        var l = left.coerceIn(0f, 1f - clampedSpan)
        var t = top.coerceIn(0f, 1f - clampedSpan)
        var r = right.coerceIn(l + clampedSpan, 1f)
        var b = bottom.coerceIn(t + clampedSpan, 1f)
        if (r - l < clampedSpan) {
            l = (r - clampedSpan).coerceAtLeast(0f)
        }
        if (b - t < clampedSpan) {
            t = (b - clampedSpan).coerceAtLeast(0f)
        }
        return NormalizedCropRect(l, t, r, b)
    }

    val widthFraction: Float get() = (right - left).coerceIn(0f, 1f)
    val heightFraction: Float get() = (bottom - top).coerceIn(0f, 1f)

    fun isFullImage(epsilon: Float = 0.005f): Boolean {
        return left <= epsilon && top <= epsilon && right >= 1f - epsilon && bottom >= 1f - epsilon
    }
}

data class PrintSheetItem(
    val id: String,
    val label: String,
    val layoutMode: PrintSheetLayoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK,
    val frontImagePath: String? = null,
    val backImagePath: String? = null
) {
    fun hasAnyImage(): Boolean = !frontImagePath.isNullOrBlank() || !backImagePath.isNullOrBlank()

    fun isReadyToPrint(): Boolean = when (layoutMode) {
        PrintSheetLayoutMode.ID_CARD_FRONT_BACK -> !frontImagePath.isNullOrBlank() || !backImagePath.isNullOrBlank()
        PrintSheetLayoutMode.SINGLE_CARD,
        PrintSheetLayoutMode.FULL_A4_PAGE -> !frontImagePath.isNullOrBlank()
    }
}

/**
 * Pure-Kotlin geometry, portrait-protection expansion, and batch slot assignment rules for Print Studio.
 */
object PrintStudioSpec {

    const val A4_WIDTH_MM = 210.0f
    const val A4_HEIGHT_MM = 297.0f
    const val STANDARD_CR80_ASPECT = 85.6f / 54.0f // ~1.5852

    const val A4_PRINT_WIDTH_PX = 2480
    const val A4_PRINT_HEIGHT_PX = 3508

    const val A4_PREVIEW_WIDTH_PX = 827
    const val A4_PREVIEW_HEIGHT_PX = 1169

    const val PRINT_JPEG_QUALITY = 94

    /**
     * Computes two IDENTICAL centered ID card slots stacked vertically on A4:
     * - Exact same slot width & slot height for Front (Top) and Back (Bottom)
     * - Exact same vertical spacing: top margin == gap between cards == bottom margin
     */
    fun computeIdCardPairSlots(
        pageWidth: Int,
        pageHeight: Int,
        cardWidthFraction: Float = PrintCardScalePreset.LARGE_CLEAR.widthFraction
    ): Pair<PrintSlotRect, PrintSlotRect> {
        val safeW = pageWidth.coerceAtLeast(100).toFloat()
        val safeH = pageHeight.coerceAtLeast(140).toFloat()
        val safeFraction = cardWidthFraction.coerceIn(0.32f, 0.86f)

        val slotW = safeW * safeFraction
        val maxSlotH = safeH * 0.42f
        val slotH = min(slotW / STANDARD_CR80_ASPECT, maxSlotH)
        val adjustedW = min(slotW, slotH * STANDARD_CR80_ASPECT)

        val left = (safeW - adjustedW) / 2f
        val right = left + adjustedW
        val spacing = ((safeH - 2f * slotH) / 3f).coerceAtLeast(safeH * 0.035f)

        val frontTop = spacing
        val frontBottom = frontTop + slotH
        val backTop = frontBottom + spacing
        val backBottom = backTop + slotH

        return PrintSlotRect(left, frontTop, right, frontBottom) to
            PrintSlotRect(left, backTop, right, backBottom)
    }

    /**
     * Places a single-sided card (e.g., PAN / front-only Aadhaar) at the exact standard upper A4 card position.
     */
    fun computeSingleCardSlot(
        pageWidth: Int,
        pageHeight: Int,
        cardWidthFraction: Float = PrintCardScalePreset.LARGE_CLEAR.widthFraction
    ): PrintSlotRect {
        return computeIdCardPairSlots(pageWidth, pageHeight, cardWidthFraction).first
    }

    /**
     * Computes a full-A4 printable region with safe non-bleed margins for inkjet/laser printers.
     */
    fun computeFullA4Slot(
        pageWidth: Int,
        pageHeight: Int,
        marginFraction: Float = 0.028f
    ): PrintSlotRect {
        val safeW = pageWidth.coerceAtLeast(100).toFloat()
        val safeH = pageHeight.coerceAtLeast(140).toFloat()
        val safeMargin = marginFraction.coerceIn(0f, 0.12f)
        val marginX = safeW * safeMargin
        val marginY = safeH * safeMargin
        return PrintSlotRect(
            left = marginX,
            top = marginY,
            right = safeW - marginX,
            bottom = safeH - marginY
        )
    }

    /**
     * Scales an image uniformly (aspect-preserving, zero stretching, zero clipping) to center inside [slot].
     */
    fun fitImageInsideSlot(
        imageWidth: Int,
        imageHeight: Int,
        slot: PrintSlotRect
    ): PrintSlotRect {
        val imgW = imageWidth.coerceAtLeast(1).toFloat()
        val imgH = imageHeight.coerceAtLeast(1).toFloat()
        val slotW = slot.width.coerceAtLeast(1f)
        val slotH = slot.height.coerceAtLeast(1f)

        val scale = min(slotW / imgW, slotH / imgH)
        val drawW = imgW * scale
        val drawH = imgH * scale
        val left = slot.left + (slotW - drawW) / 2f
        val top = slot.top + (slotH - drawH) / 2f
        return PrintSlotRect(
            left = left,
            top = top,
            right = left + drawW,
            bottom = top + drawH
        )
    }

    /**
     * Expands a tight ML Kit face bounding box into the full citizen ID portrait frame
     * (crown/hair above, ears/shoulders horizontally, shirt/chest below) so the entire
     * embedded photo on Aadhaar/PAN/Voter ID/DL stays 100% raw and un-bleached.
     */
    fun expandFaceRectToPortraitBox(
        faceLeft: Float,
        faceTop: Float,
        faceRight: Float,
        faceBottom: Float,
        imageWidth: Int,
        imageHeight: Int
    ): PrintSlotRect {
        val maxW = imageWidth.coerceAtLeast(1).toFloat()
        val maxH = imageHeight.coerceAtLeast(1).toFloat()

        val l = min(faceLeft, faceRight)
        val r = max(faceLeft, faceRight)
        val t = min(faceTop, faceBottom)
        val b = max(faceTop, faceBottom)

        val faceW = (r - l).coerceAtLeast(4f)
        val faceH = (b - t).coerceAtLeast(4f)

        val padX = faceW * 0.46f
        val padTop = faceH * 0.44f
        val padBottom = faceH * 0.88f

        return PrintSlotRect(
            left = (l - padX).coerceIn(0f, maxW),
            top = (t - padTop).coerceIn(0f, maxH),
            right = (r + padX).coerceIn(0f, maxW),
            bottom = (b + padBottom).coerceIn(0f, maxH)
        )
    }

    /**
     * Returns 1.0f inside the core portrait box and smoothly tapers to 0.0f across [featherPx]
     * at the border so compositing raw photo pixels onto an enhanced card leaves zero visible seam.
     */
    fun computeFeatheredBoxWeight(
        px: Float,
        py: Float,
        box: PrintSlotRect,
        featherPx: Float
    ): Float {
        if (px < box.left || px > box.right || py < box.top || py > box.bottom) {
            return 0f
        }
        if (featherPx <= 0.5f) return 1f

        val distLeft = px - box.left
        val distRight = box.right - px
        val distTop = py - box.top
        val distBottom = box.bottom - py
        val minEdgeDist = min(min(distLeft, distRight), min(distTop, distBottom))

        if (minEdgeDist >= featherPx) return 1f
        val t = (minEdgeDist / featherPx).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * Assigns newly picked or scanned image paths smoothly into existing sheets:
     * 1. Fills any open empty slot (Front then Back) on existing sheets first.
     * 2. Pairs remaining images into new sheets according to [preferredMode].
     */
    fun assignImagesToSheets(
        existingSheets: List<PrintSheetItem>,
        newImagePaths: List<String>,
        preferredMode: PrintSheetLayoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK,
        idGenerator: (index: Int) -> String = { idx -> "sheet_${System.currentTimeMillis()}_$idx" }
    ): List<PrintSheetItem> {
        val cleanNew = newImagePaths.filter { it.isNotBlank() }
        if (cleanNew.isEmpty()) return existingSheets

        val mutable = existingSheets.map { it.copy() }.toMutableList()
        var cursor = 0

        // Fill empty slots on existing sheets first
        for (i in mutable.indices) {
            if (cursor >= cleanNew.size) break
            var sheet = mutable[i]
            if (sheet.frontImagePath.isNullOrBlank()) {
                sheet = sheet.copy(frontImagePath = cleanNew[cursor++])
            }
            if (cursor < cleanNew.size &&
                sheet.layoutMode == PrintSheetLayoutMode.ID_CARD_FRONT_BACK &&
                sheet.backImagePath.isNullOrBlank()
            ) {
                sheet = sheet.copy(backImagePath = cleanNew[cursor++])
            }
            mutable[i] = sheet
        }

        // Allocate any remaining images onto fresh sheets
        var newIndex = mutable.size + 1
        while (cursor < cleanNew.size) {
            when (preferredMode) {
                PrintSheetLayoutMode.ID_CARD_FRONT_BACK -> {
                    val front = cleanNew[cursor++]
                    val back = if (cursor < cleanNew.size) cleanNew[cursor++] else null
                    mutable.add(
                        PrintSheetItem(
                            id = idGenerator(newIndex),
                            label = "Sheet $newIndex",
                            layoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK,
                            frontImagePath = front,
                            backImagePath = back
                        )
                    )
                }
                PrintSheetLayoutMode.SINGLE_CARD,
                PrintSheetLayoutMode.FULL_A4_PAGE -> {
                    val front = cleanNew[cursor++]
                    mutable.add(
                        PrintSheetItem(
                            id = idGenerator(newIndex),
                            label = "Sheet $newIndex",
                            layoutMode = preferredMode,
                            frontImagePath = front,
                            backImagePath = null
                        )
                    )
                }
            }
            newIndex++
        }

        return renumberSheetLabels(mutable)
    }

    fun renumberSheetLabels(sheets: List<PrintSheetItem>): List<PrintSheetItem> {
        return sheets.mapIndexed { idx, item ->
            val defaultPattern = item.label.matches(Regex("^Sheet \\d+$")) || item.label.isBlank()
            if (defaultPattern) {
                item.copy(label = "Sheet ${idx + 1}")
            } else {
                item
            }
        }
    }

    /**
     * Pure-Kotlin rectangular document/card edge solver over row/column foreground ratios (`0f..1f`).
     * Finds sustained content runs inward from all 4 borders, adds a [safetyPadFraction] cushion so
     * rounded ID card corners & text near edges never clip, and rejects unsafe over-crops.
     */
    fun computeSmartCropFromGridSignals(
        rowForegroundRatios: FloatArray,
        colForegroundRatios: FloatArray,
        activeRatioThreshold: Float = 0.20f,
        safetyPadFraction: Float = 0.024f
    ): NormalizedCropRect {
        val gridH = rowForegroundRatios.size
        val gridW = colForegroundRatios.size
        if (gridH < 16 || gridW < 16) return NormalizedCropRect()

        fun isSustainedActive(arr: FloatArray, idx: Int, stepDir: Int): Boolean {
            var hits = 0
            for (k in 0..2) {
                val p = idx + k * stepDir
                if (p in arr.indices && arr[p] >= activeRatioThreshold) {
                    hits++
                }
            }
            return hits >= 2
        }

        val maxRowMargin = (gridH * 0.36f).toInt()
        val maxColMargin = (gridW * 0.36f).toInt()

        var topIdx = 0
        while (topIdx < maxRowMargin && !isSustainedActive(rowForegroundRatios, topIdx, 1)) {
            topIdx++
        }

        var bottomIdx = gridH - 1
        while (bottomIdx > gridH - 1 - maxRowMargin && !isSustainedActive(rowForegroundRatios, bottomIdx, -1)) {
            bottomIdx--
        }

        var leftIdx = 0
        while (leftIdx < maxColMargin && !isSustainedActive(colForegroundRatios, leftIdx, 1)) {
            leftIdx++
        }

        var rightIdx = gridW - 1
        while (rightIdx > gridW - 1 - maxColMargin && !isSustainedActive(colForegroundRatios, rightIdx, -1)) {
            rightIdx--
        }

        if (rightIdx <= leftIdx || bottomIdx <= topIdx) {
            return NormalizedCropRect()
        }

        val safePad = safetyPadFraction.coerceIn(0f, 0.06f)
        val rawLeft = (leftIdx.toFloat() / gridW.toFloat() - safePad).coerceIn(0f, 0.38f)
        val rawTop = (topIdx.toFloat() / gridH.toFloat() - safePad).coerceIn(0f, 0.38f)
        val rawRight = ((rightIdx + 1).toFloat() / gridW.toFloat() + safePad).coerceIn(0.62f, 1f)
        val rawBottom = ((bottomIdx + 1).toFloat() / gridH.toFloat() + safePad).coerceIn(0.62f, 1f)

        val candidate = NormalizedCropRect(rawLeft, rawTop, rawRight, rawBottom).normalized()
        if (candidate.widthFraction < 0.40f ||
            candidate.heightFraction < 0.32f ||
            candidate.widthFraction * candidate.heightFraction < 0.24f
        ) {
            return NormalizedCropRect()
        }
        if (candidate.widthFraction >= 0.94f && candidate.heightFraction >= 0.94f) {
            return NormalizedCropRect()
        }
        return candidate
    }
}

