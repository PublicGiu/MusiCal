package com.example.musicplayer.ui.components

import com.example.musicplayer.R
import org.junit.Assert.assertEquals
import org.junit.Test

class GlobalSearchFilterTest {

    @Test
    fun searchFilterOrderMatchesUserRequirement() {
        val expectedOrder = listOf(
            SearchFilter.ALL,
            SearchFilter.TRACKS,
            SearchFilter.ARTIST,
            SearchFilter.ALBUM,
            SearchFilter.PLAYLIST
        )
        assertEquals(expectedOrder, SearchFilter.entries)
        assertEquals(SearchFilter.ALL, SearchFilter.entries.first())
    }

    @Test
    fun searchFilterLabelsMapToExpectedStringResources() {
        assertEquals(R.string.search_filter_all, SearchFilter.ALL.labelResId)
        assertEquals(R.string.search_filter_tracks, SearchFilter.TRACKS.labelResId)
        assertEquals(R.string.search_filter_artist, SearchFilter.ARTIST.labelResId)
        assertEquals(R.string.search_filter_album, SearchFilter.ALBUM.labelResId)
        assertEquals(R.string.search_filter_playlist, SearchFilter.PLAYLIST.labelResId)
    }

    @Test
    fun swipeToQueueAcceptsLeftSwipeBeforePagerSlop() {
        val slopPx = 18f
        assertEquals(
            SwipeToQueueDecision.ACCEPT_LEFT_SWIPE,
            evaluateSwipeToQueueDirection(
                deltaX = -22f,
                deltaY = 4f,
                touchSlopPx = slopPx,
                isAlreadyConsumed = false
            )
        )
    }

    @Test
    fun swipeToQueueRejectsRightSwipeAndVerticalScrollAndConsumedEvents() {
        val slopPx = 18f
        // Swipe verso destra -> deve passare al HorizontalPager per tornare alla categoria precedente
        assertEquals(
            SwipeToQueueDecision.REJECT,
            evaluateSwipeToQueueDirection(
                deltaX = 24f,
                deltaY = 2f,
                touchSlopPx = slopPx,
                isAlreadyConsumed = false
            )
        )
        // Scorrimento verticale -> deve passare alla LazyColumn
        assertEquals(
            SwipeToQueueDecision.REJECT,
            evaluateSwipeToQueueDirection(
                deltaX = -6f,
                deltaY = 25f,
                touchSlopPx = slopPx,
                isAlreadyConsumed = false
            )
        )
        // Evento già consumato -> non deve mai muovere contemporaneamente riga e pager
        assertEquals(
            SwipeToQueueDecision.REJECT,
            evaluateSwipeToQueueDirection(
                deltaX = -30f,
                deltaY = 0f,
                touchSlopPx = slopPx,
                isAlreadyConsumed = true
            )
        )
        // Movimento ancora sotto soglia -> attesa
        assertEquals(
            SwipeToQueueDecision.WAIT,
            evaluateSwipeToQueueDirection(
                deltaX = -10f,
                deltaY = 2f,
                touchSlopPx = slopPx,
                isAlreadyConsumed = false
            )
        )
    }
}
