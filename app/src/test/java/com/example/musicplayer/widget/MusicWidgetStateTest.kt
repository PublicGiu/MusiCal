package com.example.musicplayer.widget

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock

class MusicWidgetStateTest {

    @Test
    fun resolveWidgetSizeTier_mapsCompactMediumAndExpanded() {
        assertEquals(WidgetSizeTier.COMPACT, resolveWidgetSizeTier(widthDp = 280f, heightDp = 64f))
        assertEquals(WidgetSizeTier.COMPACT, resolveWidgetSizeTier(widthDp = 250f, heightDp = 109f))
        assertEquals(WidgetSizeTier.MEDIUM, resolveWidgetSizeTier(widthDp = 280f, heightDp = 110f))
        assertEquals(WidgetSizeTier.MEDIUM, resolveWidgetSizeTier(widthDp = 320f, heightDp = 179f))
        assertEquals(WidgetSizeTier.EXPANDED, resolveWidgetSizeTier(widthDp = 320f, heightDp = 180f))
        assertEquals(WidgetSizeTier.EXPANDED, resolveWidgetSizeTier(widthDp = 340f, heightDp = 260f))
    }

    @Test
    fun musicWidgetState_hasTrackReflectsTrackIdOrTitle() {
        assertFalse(MusicWidgetState().hasTrack)
        assertTrue(MusicWidgetState(trackId = 10L).hasTrack)
        assertTrue(MusicWidgetState(title = "Bohemian Rhapsody").hasTrack)
    }

    @Test
    fun resolveEffectivePlayingState_treatsBufferingWithPlayWhenReadyAsPlaying() {
        assertTrue(resolveEffectivePlayingState(isPlaying = true, playWhenReady = true, playbackState = Player.STATE_READY))
        assertTrue(resolveEffectivePlayingState(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_BUFFERING))
        assertFalse(resolveEffectivePlayingState(isPlaying = false, playWhenReady = false, playbackState = Player.STATE_BUFFERING))
        assertFalse(resolveEffectivePlayingState(isPlaying = false, playWhenReady = false, playbackState = Player.STATE_READY))
        assertFalse(resolveEffectivePlayingState(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_ENDED))
    }

    @Test
    fun nextMonotonicCoverVersion_alwaysIncreasesEvenOnSameMillisecond() {
        assertEquals(1001L, WidgetStateStore.nextMonotonicCoverVersion(previousVersion = 1000L, nowMs = 1000L))
        assertEquals(1001L, WidgetStateStore.nextMonotonicCoverVersion(previousVersion = 1000L, nowMs = 950L))
        assertEquals(2000L, WidgetStateStore.nextMonotonicCoverVersion(previousVersion = 1000L, nowMs = 2000L))
    }

    @Test
    fun glancePreferences_roundTripsWidgetStateAndHandlesEmpty() {
        val emptyPrefs = mutablePreferencesOf()
        assertNull(WidgetStateStore.fromGlancePreferences(emptyPrefs))

        val expected = MusicWidgetState(
            trackId = 99L,
            title = "Instant Crush",
            artist = "Daft Punk",
            album = "Random Access Memories",
            isPlaying = true,
            hasCover = true,
            coverVersion = 777L
        )
        val prefs = mutablePreferencesOf()
        WidgetStateStore.writeToGlancePreferences(prefs, expected, revision = 5L)

        assertEquals(expected, WidgetStateStore.fromGlancePreferences(prefs))
        assertEquals(5L, prefs[WidgetStateStore.GLANCE_STATE_REVISION])
    }

    @Test
    fun widgetStateStore_roundTripsStateThroughSharedPreferencesAndUpdatesStateFlow() {
        val map = mutableMapOf<String, Any?>()
        val editor = mock(SharedPreferences.Editor::class.java)
        `when`(editor.putLong(anyString(), anyLong())).thenAnswer {
            map[it.getArgument(0)] = it.getArgument<Long>(1)
            editor
        }
        `when`(editor.putString(anyString(), anyString())).thenAnswer {
            map[it.getArgument(0)] = it.getArgument<String>(1)
            editor
        }
        `when`(editor.putBoolean(anyString(), anyBoolean())).thenAnswer {
            map[it.getArgument(0)] = it.getArgument<Boolean>(1)
            editor
        }

        val prefs = mock(SharedPreferences::class.java)
        `when`(prefs.edit()).thenReturn(editor)
        `when`(prefs.getLong(anyString(), anyLong())).thenAnswer {
            (map[it.getArgument(0)] as? Long) ?: it.getArgument<Long>(1)
        }
        `when`(prefs.getString(anyString(), anyString())).thenAnswer {
            (map[it.getArgument(0)] as? String) ?: it.getArgument<String?>(1)
        }
        `when`(prefs.getBoolean(anyString(), anyBoolean())).thenAnswer {
            (map[it.getArgument(0)] as? Boolean) ?: it.getArgument<Boolean>(1)
        }

        val context = mock(Context::class.java)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs)

        val expected = MusicWidgetState(
            trackId = 42L,
            title = "Midnight City",
            artist = "M83",
            album = "Hurry Up, We're Dreaming",
            isPlaying = true,
            hasCover = true,
            coverVersion = 123456L
        )
        WidgetStateStore.saveState(context, expected)
        val actual = WidgetStateStore.readState(context)

        assertEquals(expected, actual)
        assertEquals(expected, WidgetStateStore.stateFlow.value)
    }
}
