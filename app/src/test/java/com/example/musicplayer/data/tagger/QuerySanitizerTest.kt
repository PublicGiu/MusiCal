package com.example.musicplayer.data.tagger

import android.net.Uri
import com.example.musicplayer.data.AudioTrack
import com.example.musicplayer.data.tagger.client.DeezerApiClient
import com.example.musicplayer.data.tagger.model.DeezerAlbumTrackInfo
import com.example.musicplayer.data.tagger.model.EnrichedMetadata
import com.example.musicplayer.data.tagger.repository.MetadataEnricherRepository
import com.example.musicplayer.data.tagger.sanitizer.QuerySanitizer
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class QuerySanitizerTest {

    @Test
    fun testCleanFileNameWithStandardDashPattern() {
        val fileName = "01 - Daft Punk feat. Pharrell - Get Lucky (Official Video) [320kbps].mp3"
        val result = QuerySanitizer.cleanFileName(fileName)
        assertEquals("Daft Punk feat. Pharrell", result.artist)
        assertEquals("Get Lucky", result.title)
    }

    @Test
    fun testCleanFileNameWithUnderscoresAndTrackNumbers() {
        val fileName = "02_Queen - Bohemian Rhapsody [HD Audio].flac"
        val result = QuerySanitizer.cleanFileName(fileName)
        assertEquals("Queen", result.artist)
        assertEquals("Bohemian Rhapsody", result.title)
    }

    @Test
    fun testCleanFileNameWithoutArtistDelimiter() {
        val fileName = "05 Song Without Artist (Visualizer).mp3"
        val result = QuerySanitizer.cleanFileName(fileName)
        assertEquals(null, result.artist)
        assertEquals("Song Without Artist", result.title)
    }

    @Test
    fun testNormalizeAlbumTitle() {
        assertEquals("Random Access Memories", QuerySanitizer.normalizeAlbumTitle("Random Access Memories (10th Anniversary Edition)"))
        assertEquals("Hybrid Theory", QuerySanitizer.normalizeAlbumTitle("Hybrid Theory [Deluxe Edition]"))
        assertEquals("Nevermind", QuerySanitizer.normalizeAlbumTitle("Nevermind (Remastered 2021)"))
        assertEquals("Parachutes", QuerySanitizer.normalizeAlbumTitle("Parachutes [Special Edition]"))
        assertEquals("Abbey Road", QuerySanitizer.normalizeAlbumTitle("Abbey Road"))
    }

    @Test
    fun testIsDurationMatching() {
        val actualMs = 248000L // 248 seconds
        assertTrue(QuerySanitizer.isDurationMatching(actualMs, 248, toleranceSec = 3))
        assertTrue(QuerySanitizer.isDurationMatching(actualMs, 250, toleranceSec = 3))
        assertTrue(QuerySanitizer.isDurationMatching(actualMs, 246, toleranceSec = 3))
        assertFalse(QuerySanitizer.isDurationMatching(actualMs, 255, toleranceSec = 3))
        assertFalse(QuerySanitizer.isDurationMatching(actualMs, 240, toleranceSec = 3))
    }

    @Test
    fun testGetEffectiveSearchTermsWithUnknownTags() {
        val mockUri = Mockito.mock(Uri::class.java)
        val track = AudioTrack(
            id = 1L,
            title = "Sconosciuto",
            artist = "Artista sconosciuto",
            duration = 180000L,
            uri = mockUri,
            displayName = "01 - Coldplay - Yellow (Official Audio).mp3"
        )

        val (artist, title) = QuerySanitizer.getEffectiveSearchTerms(track)
        assertEquals("Coldplay", artist)
        assertEquals("Yellow", title)
    }

    @Test
    fun testGetEffectiveSearchTermsPreservesLiteralSconosciutoWithKnownArtistAndNumericFile() {
        val mockUri = Mockito.mock(Uri::class.java)
        val track = AudioTrack(
            id = 19L,
            title = "Sconosciuto",
            artist = "Silent Bob",
            album = "Sconosciuto",
            albumArtist = "Silent Bob",
            duration = 192000L,
            uri = mockUri,
            displayName = "01.mp3"
        )

        val (artist, title) = QuerySanitizer.getEffectiveSearchTerms(track)
        assertEquals("Silent Bob", artist)
        assertEquals("Sconosciuto", title)
    }

    @Test
    fun testGetEffectiveSearchTermsWithValidTags() {
        val mockUri = Mockito.mock(Uri::class.java)
        val track = AudioTrack(
            id = 2L,
            title = "Clocks (Official Video)",
            artist = "Coldplay",
            duration = 300000L,
            uri = mockUri,
            displayName = "coldplay_clocks.mp3"
        )

        val (artist, title) = QuerySanitizer.getEffectiveSearchTerms(track)
        assertEquals("Coldplay", artist)
        assertEquals("Clocks", title)
    }

    @Test
    fun testExtractTrackNumberFromFileName() {
        assertEquals(1, QuerySanitizer.extractTrackNumberFromFileName("01 - Song.mp3"))
        assertEquals(4, QuerySanitizer.extractTrackNumberFromFileName("04. Harder Better Faster Stronger.flac"))
        assertEquals(12, QuerySanitizer.extractTrackNumberFromFileName("12_Track_Name.m4a"))
        assertEquals(5, QuerySanitizer.extractTrackNumberFromFileName("1-05 - Song.mp3"))
        assertEquals(null, QuerySanitizer.extractTrackNumberFromFileName("Song Without Number.mp3"))
    }

    @Test
    fun testTitlesMatch() {
        // Corrispondenza esatta e case-insensitive
        assertTrue(QuerySanitizer.titlesMatch("One More Time", "one more time"))
        // Variazioni con remaster e parentesi
        assertTrue(QuerySanitizer.titlesMatch("Harder, Better, Faster, Stronger", "Harder Better Faster Stronger (Remastered 2021)"))
        // Corrispondenza con feat
        assertTrue(QuerySanitizer.titlesMatch("Get Lucky", "Get Lucky (feat. Pharrell Williams)"))
        // Titoli completamente differenti
        assertFalse(QuerySanitizer.titlesMatch("Aerodynamic", "Digital Love"))
    }

    @Test
    fun testNumericSongTitlesWithVersionOrReversedArtistAreNotCorrupted() {
        val mockUri = Mockito.mock(Uri::class.java)
        val remasteredNumericTrack = AudioTrack(
            id = 505L,
            title = "505 - Remastered 2013",
            artist = "Arctic Monkeys",
            duration = 253_000L,
            uri = mockUri,
            displayName = "505 - Remastered 2013.mp3"
        )
        assertFalse(
            QuerySanitizer.isTitleUnknownOrDirty(
                remasteredNumericTrack.title,
                remasteredNumericTrack.displayName,
                remasteredNumericTrack.artist
            )
        )
        val (artist1, title1) = QuerySanitizer.getEffectiveSearchTerms(remasteredNumericTrack)
        assertEquals("Arctic Monkeys", artist1)
        assertEquals("505 - Remastered 2013", title1)

        val acousticSingleDigit = AudioTrack(
            id = 7L,
            title = "7 - Acoustic",
            artist = "Catfish and the Bottlemen",
            duration = 230_000L,
            uri = mockUri,
            displayName = "7 - Acoustic.mp3"
        )
        assertEquals("7 - Acoustic", QuerySanitizer.cleanRawString(acousticSingleDigit.title))
        assertEquals(null, QuerySanitizer.extractTrackNumberFromFileName("7 - Acoustic.mp3"))

        val reversedNumeric = QuerySanitizer.extractReversedTitleAndArtist("505 - Arctic Monkeys")
        assertEquals("Arctic Monkeys" to "505", reversedNumeric)
    }

    @Test
    fun testAlignAlbumTracksStrictFirstPreventsPrefixSwap() {
        val mockUri = Mockito.mock(Uri::class.java)
        val mainTrack = AudioTrack(
            id = 10L,
            title = "All of the Lights",
            artist = "Kanye West",
            duration = 299_000L,
            uri = mockUri
        )
        val interludeTrack = AudioTrack(
            id = 11L,
            title = "All of the Lights (Interlude)",
            artist = "Kanye West",
            duration = 62_000L,
            uri = mockUri
        )
        // Nella tracklist ufficiale l'Interlude (pos. 4) precede il brano principale (pos. 5)
        val official = listOf(
            DeezerAlbumTrackInfo(id = 1004L, title = "All of the Lights (Interlude)", trackPosition = 4, diskNumber = 1),
            DeezerAlbumTrackInfo(id = 1005L, title = "All of the Lights", trackPosition = 5, diskNumber = 1)
        )

        val repo = MetadataEnricherRepository()
        val aligned = repo.alignAlbumTracks(listOf(mainTrack, interludeTrack), official)
        assertEquals(5, aligned[10L]?.trackPosition)
        assertEquals(4, aligned[11L]?.trackPosition)
    }

    @Test
    fun testDeezerAlbumDetailRetriesQuotaErrorAndCachesByAlbumId() = runBlocking {
        var albumApiHits = 0
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                albumApiHits++
                val body = if (albumApiHits == 1) {
                    """{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}"""
                } else {
                    """
                    {
                      "id": 777,
                      "title": "After Hours (Deluxe)",
                      "release_date": "2020-03-20",
                      "record_type": "album",
                      "nb_tracks": 1,
                      "artist": { "name": "The Weeknd" },
                      "genres": { "data": [{ "name": "R&B" }] },
                      "tracks": { "data": [{ "id": 1, "title": "Blinding Lights", "track_position": 9, "disk_number": 1 }] }
                    }
                    """.trimIndent()
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val client = DeezerApiClient(client = mockHttp, rateLimitBaseDelayMs = 1L)
        val firstRes = client.getAlbumDetail(777L)
        assertTrue(firstRes.isSuccess)
        assertEquals("After Hours (Deluxe)", firstRes.getOrNull()?.title)
        assertEquals(2, albumApiHits) // 1 quota error + 1 retry riuscito

        // Seconda chiamata sullo stesso albumId: servita dalla cache in-memory (0 chiamate HTTP aggiuntive)
        val secondRes = client.getAlbumDetail(777L)
        assertTrue(secondRes.isSuccess)
        assertEquals("After Hours (Deluxe)", secondRes.getOrNull()?.title)
        assertEquals(2, albumApiHits)
    }

    @Test
    fun testEnrichedMetadataResolveAlbumForNormalizationToggle() {
        val meta = EnrichedMetadata(
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            albumArtist = "The Weeknd",
            rawAlbum = "After Hours (Deluxe Edition)"
        )
        assertEquals("After Hours", meta.resolveAlbumForNormalization(normalizeAlbum = true))
        assertEquals("After Hours (Deluxe Edition)", meta.resolveAlbumForNormalization(normalizeAlbum = false))
    }
}
