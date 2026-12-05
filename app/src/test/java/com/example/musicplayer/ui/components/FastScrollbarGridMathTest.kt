package com.example.musicplayer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastScrollbarGridMathTest {

    @Test
    fun grid3x3_roundTripProgressAndTargetIsExact() {
        val totalItems = 31 // 10 righe piene + 1 riga con 1 elemento = 11 righe
        val columns = 3
        val rowHeightPx = 300
        val viewportHeightPx = 1200 // 4 righe visibili -> maxScrollRows = 7.0

        // Top (0%)
        val topTarget = computeGridScrollTarget(0f, totalItems, columns, rowHeightPx, viewportHeightPx)
        assertEquals(GridScrollTarget(itemIndex = 0, scrollOffsetPx = 0), topTarget)
        assertEquals(
            0f,
            computeGridScrollProgress(totalItems, columns, topTarget.itemIndex, topTarget.scrollOffsetPx, rowHeightPx, viewportHeightPx),
            0.001f
        )

        // Mid (50% -> row 3.5 -> index 9, offset 150)
        val midTarget = computeGridScrollTarget(0.5f, totalItems, columns, rowHeightPx, viewportHeightPx)
        assertEquals(GridScrollTarget(itemIndex = 9, scrollOffsetPx = 150), midTarget)
        assertEquals(0, midTarget.itemIndex % columns)
        assertEquals(
            0.5f,
            computeGridScrollProgress(totalItems, columns, midTarget.itemIndex, midTarget.scrollOffsetPx, rowHeightPx, viewportHeightPx),
            0.001f
        )

        // Bottom (100% -> row 7.0 -> index 21, offset 0)
        val bottomTarget = computeGridScrollTarget(1f, totalItems, columns, rowHeightPx, viewportHeightPx)
        assertEquals(GridScrollTarget(itemIndex = 21, scrollOffsetPx = 0), bottomTarget)
        assertEquals(0, bottomTarget.itemIndex % columns)
        assertEquals(
            1f,
            computeGridScrollProgress(totalItems, columns, bottomTarget.itemIndex, bottomTarget.scrollOffsetPx, rowHeightPx, viewportHeightPx),
            0.001f
        )
    }

    @Test
    fun grid2x2_and_grid4x4_alwaysAlignToRowStart() {
        for (columns in listOf(2, 3, 4)) {
            val totalItems = 53
            for (step in 0..20) {
                val p = step / 20f
                val target = computeGridScrollTarget(
                    progress = p,
                    totalItems = totalItems,
                    columns = columns,
                    rowHeightPx = 240,
                    viewportHeightPx = 1200
                )
                assertEquals("Index non allineato a riga per $columns colonne", 0, target.itemIndex % columns)
                assertTrue(target.itemIndex in 0 until totalItems)
                assertTrue(target.scrollOffsetPx in 0..240)
            }
        }
    }

    @Test
    fun shortGrid_thatFitsInViewport_returnsZeroProgressAndZeroTarget() {
        val target = computeGridScrollTarget(
            progress = 0.8f,
            totalItems = 6,
            columns = 3,
            rowHeightPx = 300,
            viewportHeightPx = 1200
        )
        assertEquals(GridScrollTarget(0, 0), target)
        assertEquals(
            0f,
            computeGridScrollProgress(6, 3, 0, 0, 300, 1200),
            0.0001f
        )
    }

    @Test
    fun thumbHitBoxBounds_coversOnlyThumbWithMarginAndClampsToTrack() {
        // Pollice al centro della traccia
        val mid = computeThumbHitBoxBounds(
            currentThumbOffsetPx = 200f,
            thumbHeightPx = 80f,
            trackHeightPx = 1000f,
            marginPx = 24f,
            minHeightPx = 48f
        )
        assertEquals(176f, mid.topPx, 0.001f)
        assertEquals(128f, mid.heightPx, 0.001f)

        // Pollice in cima alla traccia (clamp a 0)
        val top = computeThumbHitBoxBounds(
            currentThumbOffsetPx = 0f,
            thumbHeightPx = 80f,
            trackHeightPx = 1000f,
            marginPx = 24f,
            minHeightPx = 48f
        )
        assertEquals(0f, top.topPx, 0.001f)
        assertEquals(104f, top.heightPx, 0.001f)

        // Pollice in fondo alla traccia (clamp a trackHeightPx)
        val bottom = computeThumbHitBoxBounds(
            currentThumbOffsetPx = 920f,
            thumbHeightPx = 80f,
            trackHeightPx = 1000f,
            marginPx = 24f,
            minHeightPx = 48f
        )
        assertEquals(896f, bottom.topPx, 0.001f)
        assertEquals(104f, bottom.heightPx, 0.001f)

        // Traccia vuota -> bounds vuoti
        val empty = computeThumbHitBoxBounds(
            currentThumbOffsetPx = 0f,
            thumbHeightPx = 0f,
            trackHeightPx = 0f,
            marginPx = 24f,
            minHeightPx = 48f
        )
        assertEquals(ThumbHitBoxBounds(0f, 0f), empty)
    }
}
