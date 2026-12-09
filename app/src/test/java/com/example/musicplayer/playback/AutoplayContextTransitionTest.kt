package com.example.musicplayer.playback

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoplayContextTransitionTest {

    @Test
    fun transitionsToAutoplay_whenLeavingCustomContextWithRepeatOff() {
        assertTrue(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = true,
                activeContextTrackIds = setOf(1L, 2L, 3L),
                repeatMode = Player.REPEAT_MODE_OFF,
                stepsForward = 1,
                userQueueSize = 0,
                newTrackId = 99L
            )
        )
    }

    @Test
    fun transitionsToAutoplay_whenSkippingPastUserQueueDirectlyIntoAutoplayTrack() {
        assertTrue(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = true,
                activeContextTrackIds = setOf(1L, 2L, 3L),
                repeatMode = Player.REPEAT_MODE_OFF,
                stepsForward = 3,
                userQueueSize = 2,
                newTrackId = 42L
            )
        )
    }

    @Test
    fun staysInCustomContext_whenAdvancingIntoUserQueueTrack() {
        assertFalse(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = true,
                activeContextTrackIds = setOf(1L, 2L, 3L),
                repeatMode = Player.REPEAT_MODE_OFF,
                stepsForward = 1,
                userQueueSize = 2,
                newTrackId = 99L
            )
        )
    }

    @Test
    fun staysInCustomContext_whenNewTrackStillBelongsToContext() {
        assertFalse(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = true,
                activeContextTrackIds = setOf(1L, 2L, 3L),
                repeatMode = Player.REPEAT_MODE_OFF,
                stepsForward = 1,
                userQueueSize = 0,
                newTrackId = 2L
            )
        )
    }

    @Test
    fun staysInCustomContext_whenRepeatModeAllOrOneIsActive() {
        assertFalse(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = true,
                activeContextTrackIds = setOf(1L, 2L, 3L),
                repeatMode = Player.REPEAT_MODE_ALL,
                stepsForward = 1,
                userQueueSize = 0,
                newTrackId = 99L
            )
        )
        assertFalse(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = true,
                activeContextTrackIds = setOf(1L, 2L, 3L),
                repeatMode = Player.REPEAT_MODE_ONE,
                stepsForward = 1,
                userQueueSize = 0,
                newTrackId = 99L
            )
        )
    }

    @Test
    fun staysInCustomContext_whenSteppingBackOrNotCustomContext() {
        assertFalse(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = true,
                activeContextTrackIds = setOf(1L, 2L, 3L),
                repeatMode = Player.REPEAT_MODE_OFF,
                stepsForward = -1,
                userQueueSize = 0,
                newTrackId = 99L
            )
        )
        assertFalse(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = false,
                activeContextTrackIds = setOf(1L, 2L, 3L),
                repeatMode = Player.REPEAT_MODE_OFF,
                stepsForward = 1,
                userQueueSize = 0,
                newTrackId = 99L
            )
        )
        assertFalse(
            shouldTransitionContextToAutoplay(
                isCustomContextActive = true,
                activeContextTrackIds = emptySet(),
                repeatMode = Player.REPEAT_MODE_OFF,
                stepsForward = 1,
                userQueueSize = 0,
                newTrackId = 99L
            )
        )
    }
}
