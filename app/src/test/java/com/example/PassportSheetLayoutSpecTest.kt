package com.example

import com.example.data.PassportSheetLayoutSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PassportSheetLayoutSpecTest {

    @Test
    fun computeLayout_generatesExactCountsWithValidBoundsAndNoOverlap() {
        val configs = listOf(
            Triple(4, 2, 2),
            Triple(5, 3, 2),
            Triple(6, 3, 2),
            Triple(8, 4, 2)
        )
        val dimensions = listOf(413 to 531, 600 to 600)

        for ((w, h) in dimensions) {
            for ((count, cols, rows) in configs) {
                val layout = PassportSheetLayoutSpec.computeLayout(
                    copyCount = count,
                    cols = cols,
                    rows = rows,
                    singleWidthPx = w,
                    singleHeightPx = h
                )
                assertEquals("Expected $count slots", count, layout.slots.size)
                assertTrue(layout.cellWidthPx > 0 && layout.cellHeightPx > 0)

                // Bounds check
                layout.slots.forEach { slot ->
                    assertTrue(slot.left >= PassportSheetLayoutSpec.MIN_MARGIN_PX.toFloat() - 1f)
                    assertTrue(slot.top >= PassportSheetLayoutSpec.MIN_MARGIN_PX.toFloat() - 1f)
                    assertTrue(slot.right <= PassportSheetLayoutSpec.SHEET_WIDTH_PX.toFloat())
                    assertTrue(slot.bottom <= PassportSheetLayoutSpec.SHEET_HEIGHT_PX.toFloat())
                }

                // Non-overlap check
                for (i in layout.slots.indices) {
                    for (j in i + 1 until layout.slots.size) {
                        val a = layout.slots[i]
                        val b = layout.slots[j]
                        val separated = a.right <= b.left || b.right <= a.left || a.bottom <= b.top || b.bottom <= a.top
                        assertTrue("Slots $i and $j overlapped for count=$count", separated)
                    }
                }
            }
        }
    }

    @Test
    fun computeLayout_fivePhotoGridPlacesThreeOnTopAndTwoOnBottom() {
        val layout = PassportSheetLayoutSpec.computeLayout(
            copyCount = 5,
            cols = 3,
            rows = 2,
            singleWidthPx = 413,
            singleHeightPx = 531
        )
        assertEquals(5, layout.slots.size)
        assertEquals(413, layout.cellWidthPx)
        assertEquals(531, layout.cellHeightPx)
        // First 3 share top Y, last 2 share second row Y
        assertEquals(layout.slots[0].top, layout.slots[1].top, 0.01f)
        assertEquals(layout.slots[1].top, layout.slots[2].top, 0.01f)
        assertEquals(layout.slots[3].top, layout.slots[4].top, 0.01f)
        assertTrue(layout.slots[3].top > layout.slots[0].bottom)
    }
}
