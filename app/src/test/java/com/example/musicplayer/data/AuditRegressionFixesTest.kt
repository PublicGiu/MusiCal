package com.example.musicplayer.data

import android.content.Context
import android.net.Uri
import com.example.musicplayer.data.update.GithubUpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import java.io.File

class AuditRegressionFixesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(tempFolder.root)
    }

    @Test
    fun playlistRepositoryPreservesCorruptFileAndKeepsFavorites() {
        val repo = PlaylistRepository(context)
        val file = File(tempFolder.root, "playlists.json")
        file.writeText("{not-valid-json")

        val loaded = repo.loadPlaylists()
        assertTrue("Su JSON corrotto deve restituire lista vuota senza crash", loaded.isEmpty())

        val corruptCopy = File(tempFolder.root, "playlists.json.corrupt")
        assertTrue("La copia .corrupt deve essere preservata", corruptCopy.exists())
        assertEquals("{not-valid-json", corruptCopy.readText())
    }

    @Test
    fun playlistAndStatsRepositoriesRemoveDeletedTracks() {
        val playlistRepo = PlaylistRepository(context)
        val created = playlistRepo.createPlaylist("Workout")
        playlistRepo.addTrackToPlaylist(created.id, 10L)
        playlistRepo.addTrackToPlaylist(created.id, 20L)
        playlistRepo.addTrackToPlaylist(FAVORITES_PLAYLIST_ID, 10L)

        val updatedPlaylists = playlistRepo.removeDeletedTracks(setOf(10L))
        val updatedWorkout = updatedPlaylists.first { it.id == created.id }
        val updatedFavorites = updatedPlaylists.first { it.id == FAVORITES_PLAYLIST_ID }
        assertEquals(listOf(20L), updatedWorkout.trackIds)
        assertTrue(updatedFavorites.trackIds.isEmpty())

        val statsRepo = StatsRepository(context)
        statsRepo.recordTrackPlayed(10L)
        statsRepo.recordTrackPlayed(20L)
        val updatedStats = statsRepo.removeDeletedTracks(setOf(10L))
        assertFalse(updatedStats.containsKey(10L))
        assertTrue(updatedStats.containsKey(20L))
    }

    @Test
    fun lyricsRepositoryAppliesOffsetHeaderTag() {
        val lyricsRepo = LyricsRepository(context)
        val parsed = lyricsRepo.parseLyrics(
            trackId = 42L,
            raw = "[offset:+500]\n[00:01.00]First line\n[00:03.50]Second line\n"
        )
        assertTrue(parsed.isSynced)
        assertEquals(2, parsed.lines.size)
        assertEquals(1500L, parsed.lines[0].timeMs)
        assertEquals(4000L, parsed.lines[1].timeMs)
    }

    @Test
    fun albumDuplicateDetectionDoesNotGenerateSlashIgnoreKeyForEmptyPaths() {
        val t1 = AudioTrack(
            id = 1L,
            title = "Same Song",
            artist = "Artist",
            album = "Album",
            duration = 180_000L,
            uri = mock(Uri::class.java),
            displayName = "",
            relativePath = ""
        )
        val t2 = AudioTrack(
            id = 2L,
            title = "Same Song",
            artist = "Artist",
            album = "Album",
            duration = 180_000L,
            uri = mock(Uri::class.java),
            displayName = "",
            relativePath = ""
        )
        val album = Album(id = 100L, title = "Album", artist = "Artist", albumArtUri = null, tracks = listOf(t1, t2))
        val groups = album.findDuplicateTrackGroups()
        assertEquals(1, groups.size)

        val keys = groups.first().toPairKeys()
        assertTrue("Deve contenere solo la chiave ID", keys.contains("1:2"))
        assertFalse("Non deve generare chiavi path vuote /|/", keys.any { it.contains('|') })
    }

    @Test
    fun githubUpdateCheckerHandlesSemVerPreReleases() {
        val checker = GithubUpdateChecker()
        assertTrue(checker.isRemoteNewer("0.3.0", "0.3.0-beta1"))
        assertFalse(checker.isRemoteNewer("0.3.0-beta1", "0.3.0"))
        assertTrue(checker.isRemoteNewer("0.3.0-beta2", "0.3.0-beta1"))
        assertTrue(checker.isRemoteNewer("0.3.0", "0.2.16"))
    }

    @Test
    fun sortOptionAsciiAndAccentedTrailingSpacesAreConsistent() {
        assertEquals(alphabeticalSortKey("Abc "), alphabeticalSortKey("Àbc "))
        assertNotNull(alphabeticalSortKey("  Test  "))
    }
}
