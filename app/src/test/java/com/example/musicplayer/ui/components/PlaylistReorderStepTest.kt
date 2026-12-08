package com.example.musicplayer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistReorderStepTest {

    @Test
    fun movesDownWhenOffsetExceedsThresholdAndCompensatesOffset() {
        val step = computePlaylistReorderStep(
            currentIndex = 1,
            itemCount = 5,
            dragOffsetY = 80f,
            itemHeightPx = 100f
        )
        assertEquals(2, step.targetIndex)
        assertEquals(-20f, step.adjustedOffsetY, 0.001f)
    }

    @Test
    fun movesUpWhenOffsetExceedsNegativeThresholdAndCompensatesOffset() {
        val step = computePlaylistReorderStep(
            currentIndex = 2,
            itemCount = 5,
            dragOffsetY = -85f,
            itemHeightPx = 100f
        )
        assertEquals(1, step.targetIndex)
        assertEquals(15f, step.adjustedOffsetY, 0.001f)
    }

    @Test
    fun staysInBoundsAtListEdgesAndBelowThreshold() {
        val atTop = computePlaylistReorderStep(0, 5, -90f, 100f)
        assertEquals(0, atTop.targetIndex)

        val atBottom = computePlaylistReorderStep(4, 5, 90f, 100f)
        assertEquals(4, atBottom.targetIndex)

        val belowThreshold = computePlaylistReorderStep(2, 5, 50f, 100f)
        assertEquals(2, belowThreshold.targetIndex)
        assertEquals(50f, belowThreshold.adjustedOffsetY, 0.001f)
    }
}
