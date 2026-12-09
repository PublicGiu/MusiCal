package com.example.musicplayer.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.util.AtomicFile
import com.example.musicplayer.data.lastfm.LastFmConfig
import com.example.musicplayer.data.network.SharedHttpClient
import com.example.musicplayer.data.tagger.sanitizer.QuerySanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * Repository per il recupero, la normalizzazione, la memorizzazione persistente su cache locale
 * e la personalizzazione manuale (foto e biografia) delle informazioni sugli artisti.
 */
class ArtistInfoRepository(
    private val context: Context,
    private val client: OkHttpClient = SharedHttpClient.withTimeouts(connectSeconds = 10, readSeconds = 10),
    private val preferredLanguageProvider: (() -> String)? = null
) {

    private val tag = "ArtistInfoRepository"
    private val memoryCache = ConcurrentHashMap<String, ArtistInfo>()
    private val cacheFile = File(context.filesDir, "artist_cache.json")
    private val atomicFile = AtomicFile(cacheFile)
    private val artistUpdates = MutableSharedFlow<String>(extraBufferCapacity = 16)

    companion object {
        const val CURRENT_DISAMBIGUATION_VERSION = 4
        private const val LANGUAGE_CHANGE_EVENT = "*"
        private const val MISSING_BIO_RETRY_TTL_MS = 6 * 60 * 60 * 1000L
        private val WIKI_USER_AGENT = "MusiCal/${com.example.musicplayer.BuildConfig.VERSION_NAME} (music player app; Android 16)"
    }

    @Volatile
    private var isCacheLoaded = false
    private val cacheLoadLock = Any()

    /**
     * Carica la cache degli artisti da disco una sola volta in modo thread-safe.
     * Deve essere invocato su un thread di background (IO/Default).
     */
    fun ensureCacheLoaded() {
        if (isCacheLoaded) return
        synchronized(cacheLoadLock) {
            if (!isCacheLoaded) {
                loadCacheFromDisk()
                isCacheLoaded = true
            }
        }
    }

    /**
     * Restituisce il codice lingua preferito per i contenuti testuali delle biografie ("it" o "en").
     */
    fun getPreferredLanguageCode(): String {
        preferredLanguageProvider?.invoke()?.let { provided ->
            return if (provided.equals("it", ignoreCase = true)) "it" else "en"
        }
        return try {
            val appLang = AppPreferences(context).getAppLanguage()
            if (appLang == AppLanguage.SYSTEM) {
                val defaultLang = java.util.Locale.getDefault().language
                if (defaultLang.equals("it", ignoreCase = true)) "it" else "en"
            } else {
                if (appLang.code.isNotBlank()) appLang.code else "it"
            }
        } catch (_: Exception) {
            "it"
        }
    }

    /**
     * Notifica ai flussi aperti che la lingua dell'app è cambiata, così le biografie non custom
     * vengano rivalutate nella nuova lingua selezionata.
     */
    fun onLanguageChanged() {
        artistUpdates.tryEmit(LANGUAGE_CHANGE_EVENT)
    }

    private fun isIgnoredPlaceholderArtist(artistName: String): Boolean {
        val trimmed = artistName.trim()
        return trimmed.isBlank() ||
            QuerySanitizer.isArtistUnknownOrDirty(trimmed) ||
            isVariousArtists(trimmed)
    }

    private fun cleanArtistName(artistName: String): String {
        val raw = artistName.trim()
        if (isIgnoredPlaceholderArtist(raw)) return ""
        val cleaned = if (isCollabArtist(raw)) {
            raw
        } else {
            extractMainArtist(raw).ifBlank { raw }.trim()
        }
        return if (isIgnoredPlaceholderArtist(cleaned)) "" else cleaned
    }

    /**
     * Restituisce in modo istantaneo e non bloccante (zero I/O su disco) le informazioni
     * dell'artista se la cache in memoria è già stata inizializzata. Sicuro sul Main Thread.
     */
    fun peekCachedArtistInfo(artistName: String): ArtistInfo? {
        if (!isCacheLoaded) return null
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return null
        val cached = memoryCache[clean.lowercase(Locale.ROOT)] ?: return null
        val preferredLang = getPreferredLanguageCode()
        return if (!cached.isCustomBio && cached.biography != null && (
                cached.biographyLang != preferredLang ||
                isAbruptlyTruncatedBio(cached.biography) ||
                !isReliableMusicText(cached.biography) ||
                isSongOrAlbumDescriptionText(cached.biography)
            )
        ) {
            cached.copy(biography = null, source = null, biographyLang = null)
        } else {
            cached
        }
    }

    /**
     * Restituisce le informazioni dell'artista da cache in-memory se presenti,
     * altrimenti null.
     */
    fun getCachedArtistInfo(artistName: String): ArtistInfo? {
        ensureCacheLoaded()
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return null
        return memoryCache[clean.lowercase(Locale.ROOT)]
    }

    private fun shouldRetryMissingBiography(cached: ArtistInfo?): Boolean {
        if (cached == null || cached.isCustomBio || cached.biography != null) return false
        val ageMs = System.currentTimeMillis() - cached.lastUpdated
        return ageMs >= MISSING_BIO_RETRY_TTL_MS
    }

    /**
     * Emette prima il dato in cache (se disponibile) e poi, se mancante, obsoleto o su richiesta,
     * interroga la rete usando i nomi dei brani e degli album locali per evitare conflitti di omonimia.
     * Rimane in ascolto di successivi aggiornamenti manuali per emetterli tempestivamente.
     */
    fun getArtistInfoFlow(
        artistName: String,
        forceRefresh: Boolean = false,
        referenceTrackTitles: List<String> = emptyList(),
        referenceAlbumTitles: List<String> = emptyList()
    ): Flow<ArtistInfo> = flow {
        ensureCacheLoaded()
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) {
            emit(ArtistInfo(name = artistName))
            return@flow
        }

        val cached = memoryCache[clean.lowercase(Locale.ROOT)]
        val hasRefs = referenceTrackTitles.isNotEmpty() || referenceAlbumTitles.isNotEmpty()
        val preferredLang = getPreferredLanguageCode()

        // Verifica se la cache necessita di aggiornamento:
        // 1. Biografia non musicale, scheda brano/album, o troncata bruscamente ("...", "…", ":")
        // 2. Lingua cambiata o biografia salvata in una lingua diversa da quella attuale
        // 3. Versione disambiguazione anti-omonimia obsoleta o foto mancante
        val isBogusBio = cached?.biography != null &&
            !cached.isCustomBio &&
            (!isReliableMusicText(cached.biography) || isSongOrAlbumDescriptionText(cached.biography))
        val isTruncatedBio = cached?.biography != null && !cached.isCustomBio && isAbruptlyTruncatedBio(cached.biography)
        val isWrongLanguageBio = cached != null && !cached.isCustomBio && (
            cached.biographyRequestedLang != preferredLang ||
                (cached.biography != null && cached.biographyLang != preferredLang)
            )
        val needsDisambiguationUpgrade = cached != null &&
            cached.disambiguationVersion < CURRENT_DISAMBIGUATION_VERSION &&
            (!cached.isCustomBio || (hasRefs && !cached.isCustomPhoto))
        val needsMissingBioRetry = shouldRetryMissingBiography(cached)
        val needsBioRefresh = cached == null || isBogusBio || isTruncatedBio || isWrongLanguageBio ||
            needsDisambiguationUpgrade || needsMissingBioRetry
        val needsPhotoRefresh = cached == null || (!cached.isCustomPhoto && cached.photoUrl == null)

        if (cached != null) {
            // Se la biografia era palesemente errata, troncata o nella lingua sbagliata, emetti subito la versione pulita
            if (isBogusBio || isWrongLanguageBio || isTruncatedBio) {
                emit(cached.copy(biography = null, source = null, biographyLang = null))
            } else {
                emit(cached)
            }

            if (!forceRefresh && !needsBioRefresh && !needsPhotoRefresh) {
                artistUpdates.filter { it == LANGUAGE_CHANGE_EVENT || it.equals(clean, ignoreCase = true) }.collect { event ->
                    val keyNow = clean.lowercase(Locale.ROOT)
                    if (event == LANGUAGE_CHANGE_EVENT) {
                        val refreshed = fetchArtistInfoRemote(clean, referenceTrackTitles, referenceAlbumTitles)
                        val mergedNow = mergeFetchedIntoCache(keyNow, refreshed)
                        saveCacheToDisk()
                        emit(mergedNow)
                    } else {
                        memoryCache[keyNow]?.let { emit(it) }
                    }
                }
                return@flow
            }
        }

        val key = clean.lowercase(Locale.ROOT)
        val fetched = fetchArtistInfoRemote(clean, referenceTrackTitles, referenceAlbumTitles)
        val merged = mergeFetchedIntoCache(key, fetched)
        saveCacheToDisk()
        emit(merged)

        artistUpdates.filter { it == LANGUAGE_CHANGE_EVENT || it.equals(clean, ignoreCase = true) }.collect { event ->
            if (event == LANGUAGE_CHANGE_EVENT) {
                val refreshed = fetchArtistInfoRemote(clean, referenceTrackTitles, referenceAlbumTitles)
                val mergedNow = mergeFetchedIntoCache(key, refreshed)
                saveCacheToDisk()
                emit(mergedNow)
            } else {
                memoryCache[key]?.let { emit(it) }
            }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Unisce atomicamente un [ArtistInfo] remoto nella cache in memoria preservando eventuali
     * personalizzazioni manuali (`isCustomPhoto`, `isCustomBio`) salvate dall'utente mentre
     * la richiesta di rete era in volo (previene race TOCTOU).
     */
    private fun mergeFetchedIntoCache(key: String, fetched: ArtistInfo): ArtistInfo {
        return memoryCache.compute(key) { _, current ->
            if (current == null) {
                fetched
            } else {
                fetched.copy(
                    photoUrl = if (current.isCustomPhoto) current.photoUrl else fetched.photoUrl,
                    isCustomPhoto = current.isCustomPhoto,
                    biography = if (current.isCustomBio) current.biography else fetched.biography,
                    source = if (current.isCustomBio) current.source else fetched.source,
                    isCustomBio = current.isCustomBio,
                    biographyLang = if (current.isCustomBio) current.biographyLang else fetched.biographyLang,
                    biographyRequestedLang = if (current.isCustomBio) current.biographyRequestedLang else fetched.biographyRequestedLang
                )
            }
        } ?: fetched
    }

    /**
     * Recupera le informazioni dell'artista in modo asincrono disambiguando eventuali omonimie
     * tramite i titoli dei brani e degli album locali.
     */
    suspend fun getArtistInfo(
        artistName: String,
        forceRefresh: Boolean = false,
        referenceTrackTitles: List<String> = emptyList(),
        referenceAlbumTitles: List<String> = emptyList()
    ): ArtistInfo = withContext(Dispatchers.IO) {
        ensureCacheLoaded()
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return@withContext ArtistInfo(name = artistName)

        val cached = memoryCache[clean.lowercase(Locale.ROOT)]
        val hasRefs = referenceTrackTitles.isNotEmpty() || referenceAlbumTitles.isNotEmpty()
        val preferredLang = getPreferredLanguageCode()
        val isBogusBio = cached?.biography != null &&
            !cached.isCustomBio &&
            (!isReliableMusicText(cached.biography) || isSongOrAlbumDescriptionText(cached.biography))
        val isTruncatedBio = cached?.biography != null && !cached.isCustomBio && isAbruptlyTruncatedBio(cached.biography)
        val isWrongLanguageBio = cached != null && !cached.isCustomBio && (
            cached.biographyRequestedLang != preferredLang ||
                (cached.biography != null && cached.biographyLang != preferredLang)
            )
        val needsDisambiguationUpgrade = cached != null &&
            cached.disambiguationVersion < CURRENT_DISAMBIGUATION_VERSION &&
            (!cached.isCustomBio || (hasRefs && !cached.isCustomPhoto))
        val needsMissingBioRetry = shouldRetryMissingBiography(cached)
        val needsBioRefresh = cached == null || isBogusBio || isTruncatedBio || isWrongLanguageBio ||
            needsDisambiguationUpgrade || needsMissingBioRetry
        val needsPhotoRefresh = cached == null || (!cached.isCustomPhoto && cached.photoUrl == null)

        if (cached != null && !forceRefresh && !needsBioRefresh && !needsPhotoRefresh) {
            return@withContext cached
        }

        val key = clean.lowercase(Locale.ROOT)
        val fetched = fetchArtistInfoRemote(clean, referenceTrackTitles, referenceAlbumTitles)
        val merged = mergeFetchedIntoCache(key, fetched)
        saveCacheToDisk()
        merged
    }

    private fun deletePreviousCustomPhotos(customDir: File, prefix: String, keepFileName: String) {
        customDir.listFiles { file ->
            file.isFile && file.name.startsWith(prefix) && file.name != keepFileName
        }?.forEach { runCatching { it.delete() } }
    }

    /**
     * Imposta un'immagine personalizzata per l'artista da un Uri (Galleria o file locale).
     * L'immagine viene copiata nello storage interno dell'app con nome univoco (timestamp)
     * per invalidare immediatamente la cache Coil e garantire persistenza permanente.
     */
    suspend fun setCustomArtistPhoto(artistName: String, uri: Uri): ArtistInfo = withContext(Dispatchers.IO) {
        ensureCacheLoaded()
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return@withContext ArtistInfo(name = artistName)
        val key = clean.lowercase(Locale.ROOT)
        val customDir = File(context.filesDir, "custom_artists").apply { if (!exists()) mkdirs() }
        val prefix = "${key.hashCode()}_photo"
        val customFile = File(customDir, "${prefix}_${System.currentTimeMillis()}.jpg")

        var copiedOk = false
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                customFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            copiedOk = customFile.exists() && customFile.length() > 0L
        } catch (e: Exception) {
            Log.e(tag, "Errore salvataggio foto personalizzata per '$clean'", e)
            runCatching { customFile.delete() }
        }

        if (!copiedOk) {
            return@withContext memoryCache[key] ?: ArtistInfo(name = clean)
        }

        deletePreviousCustomPhotos(customDir, prefix, customFile.name)
        val newPhotoUrl = customFile.toURI().toString()
        val updated = memoryCache.compute(key) { _, current ->
            (current ?: ArtistInfo(name = clean)).copy(
                photoUrl = newPhotoUrl,
                isCustomPhoto = true,
                lastUpdated = System.currentTimeMillis()
            )
        }!!
        saveCacheToDisk()
        artistUpdates.emit(key)
        updated
    }

    /**
     * Imposta come foto profilo dell'artista la copertina di uno dei suoi album locali.
     */
    suspend fun setCustomArtistAlbumCover(artistName: String, albumArtUri: Uri): ArtistInfo = withContext(Dispatchers.IO) {
        ensureCacheLoaded()
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return@withContext ArtistInfo(name = artistName)
        val key = clean.lowercase(Locale.ROOT)
        val customDir = File(context.filesDir, "custom_artists").apply { if (!exists()) mkdirs() }
        val prefix = "${key.hashCode()}_photo"
        val customFile = File(customDir, "${prefix}_${System.currentTimeMillis()}.jpg")

        try {
            context.contentResolver.openInputStream(albumArtUri)?.use { input ->
                customFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "Errore copia copertina album come foto artista per '$clean'", e)
            runCatching { customFile.delete() }
        }

        val photoPath = if (customFile.exists() && customFile.length() > 0L) {
            deletePreviousCustomPhotos(customDir, prefix, customFile.name)
            customFile.toURI().toString()
        } else {
            albumArtUri.toString()
        }
        val updated = memoryCache.compute(key) { _, current ->
            (current ?: ArtistInfo(name = clean)).copy(
                photoUrl = photoPath,
                isCustomPhoto = true,
                lastUpdated = System.currentTimeMillis()
            )
        }!!
        saveCacheToDisk()
        artistUpdates.emit(key)
        updated
    }

    /**
     * Ripristina la foto profilo dell'artista, eliminando l'override personalizzato
     * e rieseguendo la ricerca automatica.
     */
    suspend fun resetCustomArtistPhoto(
        artistName: String,
        referenceTrackTitles: List<String> = emptyList(),
        referenceAlbumTitles: List<String> = emptyList()
    ): ArtistInfo = withContext(Dispatchers.IO) {
        ensureCacheLoaded()
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return@withContext ArtistInfo(name = artistName)
        val key = clean.lowercase(Locale.ROOT)
        val customDir = File(context.filesDir, "custom_artists")
        val prefix = "${key.hashCode()}_photo"
        if (customDir.exists()) {
            deletePreviousCustomPhotos(customDir, prefix, keepFileName = "")
        }
        memoryCache.compute(key) { _, current ->
            (current ?: ArtistInfo(name = clean)).copy(
                photoUrl = null,
                isCustomPhoto = false,
                lastUpdated = System.currentTimeMillis()
            )
        }
        saveCacheToDisk()

        val refreshed = fetchArtistInfoRemote(clean, referenceTrackTitles, referenceAlbumTitles)
        val merged = mergeFetchedIntoCache(key, refreshed)
        saveCacheToDisk()
        artistUpdates.emit(key)
        merged
    }

    /**
     * Imposta o modifica manualmente il testo della biografia dell'artista.
     */
    suspend fun setCustomArtistBio(artistName: String, customBio: String?): ArtistInfo = withContext(Dispatchers.IO) {
        ensureCacheLoaded()
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return@withContext ArtistInfo(name = artistName)
        val key = clean.lowercase(Locale.ROOT)
        val cleanText = customBio?.trim()?.ifBlank { null }
        val updated = memoryCache.compute(key) { _, current ->
            (current ?: ArtistInfo(name = clean)).copy(
                biography = cleanText,
                source = if (cleanText != null) "Personalizzata" else null,
                isCustomBio = true,
                lastUpdated = System.currentTimeMillis()
            )
        }!!
        saveCacheToDisk()
        artistUpdates.emit(key)
        updated
    }

    /**
     * Ripristina la biografia dell'artista ai dati automatici remoti.
     */
    suspend fun resetCustomArtistBio(
        artistName: String,
        referenceTrackTitles: List<String> = emptyList(),
        referenceAlbumTitles: List<String> = emptyList()
    ): ArtistInfo = withContext(Dispatchers.IO) {
        ensureCacheLoaded()
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return@withContext ArtistInfo(name = artistName)
        val key = clean.lowercase(Locale.ROOT)
        memoryCache.compute(key) { _, current ->
            (current ?: ArtistInfo(name = clean)).copy(
                biography = null,
                isCustomBio = false,
                source = null,
                biographyLang = null,
                biographyRequestedLang = null,
                lastUpdated = System.currentTimeMillis()
            )
        }
        saveCacheToDisk()

        val refreshed = fetchArtistInfoRemote(clean, referenceTrackTitles, referenceAlbumTitles)
        val merged = mergeFetchedIntoCache(key, refreshed)
        saveCacheToDisk()
        artistUpdates.emit(key)
        merged
    }

    /**
     * Cerca la biografia dell'artista su Wikipedia utilizzando una chiave di ricerca alternativa
     * (utile per omonimie o pseudonimi, es. "Nicola Pittalis" o "Pitta rapper").
     */
    suspend fun searchArtistBioOnWikipedia(artistName: String, query: String): ArtistInfo? = withContext(Dispatchers.IO) {
        ensureCacheLoaded()
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext null
        val clean = cleanArtistName(artistName)
        if (clean.isBlank()) return@withContext null

        var wikiResponse: JSONObject? = null
        val preferredLang = getPreferredLanguageCode()
        val domain = if (preferredLang == "it") "it.wikipedia.org" else "en.wikipedia.org"

        // 1. Prova prima con il titolo esatto della query nella lingua preferita
        val wikiTitle = cleanQuery.replace(' ', '_')
        val encodedWiki = URLEncoder.encode(wikiTitle, "UTF-8")
        val candidateResp = executeGet("https://$domain/api/rest_v1/page/summary/$encodedWiki")
        if (candidateResp != null && isReliableMusicWikipediaPage(candidateResp, cleanQuery, preferredLang)) {
            wikiResponse = candidateResp
        }

        // 2. Se non trova la pagina diretta o non era affidabile, usa OpenSearch nella lingua preferita
        if (wikiResponse == null) {
            for (candTitle in fetchOpenSearchTitles(domain, cleanQuery)) {
                val candEncoded = URLEncoder.encode(candTitle.replace(' ', '_'), "UTF-8")
                val candResp = executeGet("https://$domain/api/rest_v1/page/summary/$candEncoded")
                if (candResp != null && isReliableMusicWikipediaPage(candResp, cleanQuery, preferredLang)) {
                    wikiResponse = candResp
                    break
                }
            }
        }

        val extract = wikiResponse?.optString("extract")?.trim()
        if (!extract.isNullOrBlank()) {
            val cleanedExtract = limitBiographyLength(cleanWikipediaPlainText(extract))
            if (cleanedExtract.isBlank()) return@withContext null
            val detectedLang = detectBiographyLanguage(cleanedExtract)
            if (detectedLang != null && !detectedLang.equals(preferredLang, ignoreCase = true)) {
                return@withContext null
            }
            val key = clean.lowercase(Locale.ROOT)
            val updated = memoryCache.compute(key) { _, current ->
                (current ?: ArtistInfo(name = clean)).copy(
                    biography = cleanedExtract,
                    source = "Wikipedia",
                    isCustomBio = true,
                    lastUpdated = System.currentTimeMillis(),
                    biographyLang = detectedLang ?: preferredLang,
                    biographyRequestedLang = preferredLang
                )
            }!!
            saveCacheToDisk()
            artistUpdates.emit(key)
            updated
        } else {
            null
        }
    }

    private data class DeezerResolvedProfile(
        val photoUrl: String? = null,
        val catalogTracks: List<String> = emptyList(),
        val catalogAlbums: List<String> = emptyList(),
        val isVerifiedMatch: Boolean = false
    )

    private data class VerifiedBioCandidate(
        val biography: String,
        val source: String,
        val lang: String,
        val catalogMatches: Int,
        val topTrackOverlap: Int,
        val score: Int,
        val photoUrl: String? = null
    )

    private data class LastFmFetchResult(
        val candidate: VerifiedBioCandidate? = null,
        val rejectedAsHomonym: Boolean = false
    )

    /**
     * Risolve profilo ufficiale, foto HD e catalogo top su Deezer disambiguando eventuali omonimi
     * tramite i brani e gli album locali dell'artista.
     */
    private fun resolveDeezerArtistProfile(
        cleanName: String,
        localTrackRefs: List<String>,
        localAlbumRefs: List<String>
    ): DeezerResolvedProfile {
        var resolvedArtistId: Long? = null
        var photoUrl: String? = null
        var isVerifiedMatch = false

        // 1. Disambiguazione primaria tramite ricerca "track + artist" sui brani locali
        if (localTrackRefs.isNotEmpty()) {
            val candidateVotes = mutableMapOf<Long, Int>()
            val candidatePhotos = mutableMapOf<Long, String>()

            val queryTracks = localTrackRefs
                .sortedByDescending { it.length >= 4 }
                .take(3)

            for (trackTitle in queryTracks) {
                val safeTitle = trackTitle.replace("\"", "").trim()
                val safeArtist = cleanName.replace("\"", "").trim()
                if (safeTitle.isBlank()) continue

                val queries = listOf(
                    "track:\"$safeTitle\" artist:\"$safeArtist\"",
                    "$safeArtist $safeTitle"
                )
                for (q in queries) {
                    val encoded = URLEncoder.encode(q, "UTF-8")
                    val json = executeGet("https://api.deezer.com/search?q=$encoded&limit=10") ?: continue
                    val dataArr = json.optJSONArray("data") ?: continue
                    var foundOnQuery = false

                    for (i in 0 until dataArr.length()) {
                        val item = dataArr.optJSONObject(i) ?: continue
                        val itemTitle = item.optString("title", "")
                        val itemTitleShort = item.optString("title_short", itemTitle)
                        val artistObj = item.optJSONObject("artist") ?: continue
                        val itemArtistId = artistObj.optLong("id", 0L)
                        val itemArtistName = artistObj.optString("name", "")
                        if (itemArtistId <= 0L || itemArtistName.isBlank()) continue

                        val artistCompatible = itemArtistName.equals(cleanName, ignoreCase = true) ||
                            QuerySanitizer.artistsMatch(cleanName, itemArtistName)
                        val titleCompatible = QuerySanitizer.titlesMatch(trackTitle, itemTitle) ||
                            QuerySanitizer.titlesMatch(trackTitle, itemTitleShort)

                        if (artistCompatible && titleCompatible) {
                            foundOnQuery = true
                            var weight = if (itemArtistName.equals(cleanName, ignoreCase = true)) 4 else 2
                            val albumTitle = item.optJSONObject("album")?.optString("title", "").orEmpty()
                            if (albumTitle.isNotBlank() && localAlbumRefs.any { QuerySanitizer.titlesMatch(it, albumTitle) }) {
                                weight += 3
                            }
                            candidateVotes[itemArtistId] = (candidateVotes[itemArtistId] ?: 0) + weight

                            val artPic = artistObj.optString("picture_xl").takeIf { it.isNotBlank() }
                                ?: artistObj.optString("picture_big").takeIf { it.isNotBlank() }
                                ?: artistObj.optString("picture_medium").takeIf { it.isNotBlank() }
                            if (artPic != null && !candidatePhotos.containsKey(itemArtistId)) {
                                candidatePhotos[itemArtistId] = artPic
                            }
                        }
                    }
                    if (foundOnQuery) break
                }

                val topScore = candidateVotes.values.maxOrNull() ?: 0
                if (topScore >= 6) break
            }

            resolvedArtistId = candidateVotes.maxByOrNull { it.value }?.key
            if (resolvedArtistId != null) {
                isVerifiedMatch = true
                photoUrl = candidatePhotos[resolvedArtistId]
            }
        }

        // 2. Fallback: search/artist con verifica incrociata sui brani in caso di omonimi.
        // Quando abbiamo brani locali, accettiamo un candidato Deezer SOLO se almeno un brano
        // locale coincide con le sue top tracks (mai selezionare alla cieca un omonimo più famoso).
        if (resolvedArtistId == null) {
            try {
                val encodedQuery = URLEncoder.encode(cleanName, "UTF-8")
                val json = executeGet("https://api.deezer.com/search/artist?q=$encodedQuery&limit=8")
                val dataArray = json?.optJSONArray("data")
                if (dataArray != null && dataArray.length() > 0) {
                    val exactMatches = mutableListOf<JSONObject>()
                    val allMatches = mutableListOf<JSONObject>()
                    for (i in 0 until dataArray.length()) {
                        val obj = dataArray.optJSONObject(i) ?: continue
                        allMatches.add(obj)
                        if (obj.optString("name").equals(cleanName, ignoreCase = true)) {
                            exactMatches.add(obj)
                        }
                    }

                    val candidatesToInspect = exactMatches.ifEmpty { allMatches }
                    if (localTrackRefs.isNotEmpty()) {
                        var bestId: Long? = null
                        var bestHits = 0
                        var bestObj: JSONObject? = null

                        for (cand in candidatesToInspect.take(3)) {
                            val candId = cand.optLong("id", 0L)
                            if (candId <= 0L) continue
                            val topTracks = fetchDeezerArtistTopTracks(candId)
                            val hits = countTrackOverlap(localTrackRefs, topTracks)
                            if (hits > bestHits) {
                                bestHits = hits
                                bestId = candId
                                bestObj = cand
                            }
                        }

                        if (bestId != null && bestHits > 0) {
                            resolvedArtistId = bestId
                            isVerifiedMatch = true
                            photoUrl = extractDeezerPicture(bestObj)
                        }
                        // Se nessun candidato corrisponde ai brani locali, non selezioniamo alla cieca
                        // l'omonimo famoso su Deezer (evita sia foto errate sia contaminazione catalogo).
                    } else {
                        val target = exactMatches.firstOrNull() ?: allMatches.firstOrNull()
                        if (target != null) {
                            resolvedArtistId = target.optLong("id", 0L).takeIf { it > 0L }
                            photoUrl = extractDeezerPicture(target)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(tag, "Errore recupero foto Deezer per '$cleanName': ${e.message}")
            }
        }

        // 3. Se abbiamo identificato l'ID artista su Deezer, recuperiamo foto HD e catalogo verificato
        var catalogTracks = emptyList<String>()
        var catalogAlbums = emptyList<String>()
        if (resolvedArtistId != null && resolvedArtistId > 0L) {
            if (photoUrl.isNullOrBlank()) {
                val artistJson = executeGet("https://api.deezer.com/artist/$resolvedArtistId")
                photoUrl = extractDeezerPicture(artistJson)
            }
            if (isVerifiedMatch) {
                catalogTracks = fetchDeezerArtistTopTracks(resolvedArtistId)
                catalogAlbums = fetchDeezerArtistAlbums(resolvedArtistId)
            }
        }

        return DeezerResolvedProfile(
            photoUrl = photoUrl,
            catalogTracks = catalogTracks,
            catalogAlbums = catalogAlbums,
            isVerifiedMatch = isVerifiedMatch
        )
    }

    private fun extractDeezerPicture(obj: JSONObject?): String? {
        if (obj == null) return null
        return obj.optString("picture_xl").takeIf { it.isNotBlank() }
            ?: obj.optString("picture_big").takeIf { it.isNotBlank() }
            ?: obj.optString("picture_medium").takeIf { it.isNotBlank() }
    }

    private fun fetchDeezerArtistTopTracks(artistId: Long): List<String> {
        val json = executeGet("https://api.deezer.com/artist/$artistId/top?limit=25") ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        val tracks = mutableListOf<String>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val shortTitle = item.optString("title_short", "").trim()
            val fullTitle = item.optString("title", "").trim()
            val chosen = QuerySanitizer.stripFeaturingAndEdition(shortTitle.ifBlank { fullTitle })
                .ifBlank { shortTitle.ifBlank { fullTitle } }
            if (chosen.isNotBlank()) tracks.add(chosen)
        }
        return tracks.distinctBy { QuerySanitizer.simplifyForComparison(it) }
    }

    private fun fetchDeezerArtistAlbums(artistId: Long): List<String> {
        val json = executeGet("https://api.deezer.com/artist/$artistId/albums?limit=25") ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        val albums = mutableListOf<String>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val rawTitle = item.optString("title", "").trim()
            val norm = QuerySanitizer.normalizeAlbumTitle(rawTitle).ifBlank { rawTitle }
            if (norm.isNotBlank()) {
                albums.add(norm)
            }
        }
        return albums.distinctBy { QuerySanitizer.simplifyForComparison(it) }
    }

    /**
     * Interroga Wikipedia (MediaWiki Search con brani/album + query batch + REST summary di riserva)
     * valutando tutti i candidati musicali affidabili tramite punteggio basato su brani e album dell'artista,
     * evitando conflitti di omonimia.
     */
    private fun fetchWikipediaSummary(
        title: String,
        lang: String = "it",
        trackRefs: List<String> = emptyList(),
        albumRefs: List<String> = emptyList(),
        onHttpSuccess: (() -> Unit)? = null
    ): VerifiedBioCandidate? {
        val domain = if (lang.equals("it", ignoreCase = true)) "it.wikipedia.org" else "en.wikipedia.org"
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return null

        val hasRefs = trackRefs.isNotEmpty() || albumRefs.isNotEmpty()
        val candidateTitles = linkedSetOf<String>()

        // 1. Titolo diretto e suffissi disambiguati musicali dell'artista (prioritari affinché non vengano
        // scartati da eventuali voci di singoli/album nella ricerca incrociata)
        candidateTitles.add(cleanTitle)
        val suffixes = if (lang.equals("it", ignoreCase = true)) {
            listOf("(cantante)", "(gruppo musicale)", "(rapper)", "(cantautore)", "(cantautrice)", "(musicista)", "(band)")
        } else {
            listOf("(musician)", "(singer)", "(band)", "(rapper)", "(musical group)", "(songwriter)")
        }
        suffixes.forEach { suffix -> candidateTitles.add("$cleanTitle $suffix") }

        // 2. Ricerca full-text incrociata "Artista + (Brani/Album)" per voci omonime o nomi anagrafici,
        // escludendo preventivamente pagine chiaramente intitolate a singoli/album/brani
        if (hasRefs) {
            val distinctTerms = (trackRefs + albumRefs)
                .map { it.replace("\"", "").trim() }
                .filter { it.length >= 3 }
                .distinct()
                .take(3)
            if (distinctTerms.isNotEmpty()) {
                val orClause = distinctTerms.joinToString(" OR ") { "\"$it\"" }
                val crossQuery = "\"${cleanTitle.replace("\"", "")}\" ($orClause)"
                searchWikipediaPageTitles(domain, crossQuery, limit = 5)
                    .filterNot { hasMusicWorkTitleSuffix(it) }
                    .forEach { candidateTitles.add(it) }
            }
        }

        // 3. Ricerca MediaWiki standard su titolo/contenuto (escludendo opere)
        searchWikipediaPageTitles(domain, "\"${cleanTitle.replace("\"", "")}\"", limit = 5)
            .filterNot { hasMusicWorkTitleSuffix(it) }
            .forEach { candidateTitles.add(it) }

        // Valutazione batch via MediaWiki Query API (exintro=1&exlimit=max per ottenere gli incipit
        // completi di tutte le pagine esistenti senza troncamenti né limite exlimit=1)
        val evaluated = mutableListOf<VerifiedBioCandidate>()
        val batchTitles = candidateTitles.take(15)
        val batchPages = fetchWikipediaBatchPages(domain, batchTitles, onHttpSuccess)

        if (batchPages.isNotEmpty()) {
            val cleanArtistKey = normalizeArtistComparisonKey(cleanTitle)
            val reliablePages = batchPages
                .filter { page ->
                    isReliableMusicWikipediaPage(page.validationJson, cleanTitle, lang, fullArticleText = page.fullExtract)
                }
                .sortedByDescending { page ->
                    val baseTitle = page.pageTitle.replace(Regex("""\s*\(.*?\)\s*"""), "").trim()
                    val exact = baseTitle.equals(cleanTitle, ignoreCase = true)
                    val normalizedMatch = cleanArtistKey.isNotBlank() &&
                        normalizeArtistComparisonKey(baseTitle) == cleanArtistKey
                    val introMentions = if (hasRefs) countCatalogMentionsInText(page.fullExtract, trackRefs, albumRefs).total else 0
                    (if (introMentions > 0) 100 else 0) + (if (exact) 50 else if (normalizedMatch) 30 else 0)
                }

            var fullArticleFetches = 0
            for (page in reliablePages) {
                val introMentions = if (hasRefs) countCatalogMentionsInText(page.fullExtract, trackRefs, albumRefs).total else 0
                val needsFullArticle = (hasRefs && introMentions == 0) || page.introBio.length < 450

                var effectiveFullText = page.fullExtract
                var effectiveDisplayBio = page.introBio
                if (needsFullArticle && fullArticleFetches < 3) {
                    fullArticleFetches++
                    val fullArticle = fetchWikipediaFullArticle(domain, page.pageTitle, onHttpSuccess)
                    if (!fullArticle.isNullOrBlank()) {
                        effectiveFullText = fullArticle
                        effectiveDisplayBio = extractWikipediaIntroText(fullArticle).ifBlank { page.introBio }
                    }
                }

                val cand = evaluateWikipediaPage(
                    pageJson = page.validationJson,
                    fullText = effectiveFullText,
                    displayBio = effectiveDisplayBio,
                    photoUrl = page.photoUrl,
                    cleanTitle = cleanTitle,
                    lang = lang,
                    trackRefs = trackRefs,
                    albumRefs = albumRefs
                )
                if (cand != null) {
                    evaluated.add(cand)
                    val baseTitle = page.pageTitle.replace(Regex("""\s*\(.*?\)\s*"""), "").trim()
                    val isSameArtistTitle = baseTitle.equals(cleanTitle, ignoreCase = true) ||
                        (cleanArtistKey.isNotBlank() && normalizeArtistComparisonKey(baseTitle) == cleanArtistKey)
                    if ((cand.catalogMatches > 0 || !hasRefs) && isSameArtistTitle) {
                        break
                    }
                }
            }
        }

        // Fallback REST /page/summary/ + OpenSearch se l'endpoint batch non ha prodotto risultati
        if (evaluated.isEmpty()) {
            val restCandidates = linkedSetOf<String>().apply {
                add(cleanTitle)
                suffixes.forEach { add("$cleanTitle $it") }
                addAll(fetchOpenSearchTitles(domain, cleanTitle, onHttpSuccess))
            }
            var restFullFetches = 0
            for (candTitle in restCandidates.take(8)) {
                val encoded = URLEncoder.encode(candTitle.replace(' ', '_'), "UTF-8")
                val resp = executeGet("https://$domain/api/rest_v1/page/summary/$encoded", onHttpSuccess) ?: continue
                val extract = cleanWikipediaPlainText(resp.optString("extract").trim())
                if (!isReliableMusicWikipediaPage(resp, cleanTitle, lang, fullArticleText = extract)) {
                    continue
                }
                val originalImg = resp.optJSONObject("originalimage")?.optString("source")?.takeIf { it.isNotBlank() }
                val thumbImg = resp.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.isNotBlank() }

                var effectiveFullText = extract
                var effectiveDisplayBio = extract
                if (hasRefs && countCatalogMentionsInText(extract, trackRefs, albumRefs).total == 0 && restFullFetches < 2) {
                    restFullFetches++
                    val resolvedPageTitle = resp.optString("title", candTitle).ifBlank { candTitle }
                    val fullArticle = fetchWikipediaFullArticle(domain, resolvedPageTitle, onHttpSuccess)
                    if (!fullArticle.isNullOrBlank()) {
                        effectiveFullText = fullArticle
                        effectiveDisplayBio = extractWikipediaIntroText(fullArticle).ifBlank { extract }
                    }
                }

                val cand = evaluateWikipediaPage(
                    pageJson = resp,
                    fullText = effectiveFullText,
                    displayBio = effectiveDisplayBio,
                    photoUrl = originalImg ?: thumbImg,
                    cleanTitle = cleanTitle,
                    lang = lang,
                    trackRefs = trackRefs,
                    albumRefs = albumRefs
                )
                if (cand != null) {
                    evaluated.add(cand)
                    if (cand.catalogMatches > 0 || !hasRefs) {
                        break
                    }
                }
            }
        }

        val best = evaluated.maxByOrNull { it.score } ?: return null
        // Se abbiamo brani/album di riferimento ma il candidato non cita alcun brano/album dell'artista
        // (0 match), lo scartiamo categoricamente per evitare di mostrare un omonimo sbagliato.
        if (hasRefs && best.catalogMatches == 0) {
            return null
        }
        return best
    }

    private data class WikiBatchPage(
        val pageTitle: String,
        val validationJson: JSONObject,
        val fullExtract: String,
        val introBio: String,
        val photoUrl: String?
    )

    private fun searchWikipediaPageTitles(domain: String, query: String, limit: Int = 5): List<String> {
        return try {
            val url = "https://$domain/w/api.php?action=query&list=search&srsearch=${URLEncoder.encode(query, "UTF-8")}&srlimit=$limit&format=json"
            val json = executeGet(url) ?: return emptyList()
            val searchArr = json.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
            val titles = mutableListOf<String>()
            for (i in 0 until searchArr.length()) {
                val item = searchArr.optJSONObject(i) ?: continue
                val t = item.optString("title", "").trim()
                if (t.isNotBlank()) titles.add(t)
            }
            titles
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchOpenSearchTitles(
        domain: String,
        query: String,
        onHttpSuccess: (() -> Unit)? = null
    ): List<String> {
        return try {
            val openSearchUrl = "https://$domain/w/api.php?action=opensearch&search=${URLEncoder.encode(query, "UTF-8")}&limit=6&namespace=0&format=json"
            val searchReq = Request.Builder()
                .url(openSearchUrl)
                .header("User-Agent", WIKI_USER_AGENT)
                .build()
            client.newCall(searchReq).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                onHttpSuccess?.invoke()
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return emptyList()
                val jsonArray = JSONArray(body)
                if (jsonArray.length() < 2) return emptyList()
                val titlesArray = jsonArray.optJSONArray(1) ?: return emptyList()
                buildList {
                    for (i in 0 until titlesArray.length()) {
                        val t = titlesArray.optString(i).trim()
                        if (t.isNotBlank()) add(t)
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchWikipediaBatchPages(
        domain: String,
        titles: List<String>,
        onHttpSuccess: (() -> Unit)? = null
    ): List<WikiBatchPage> {
        if (titles.isEmpty()) return emptyList()
        return try {
            val joined = titles.joinToString("|") { it.replace(' ', '_') }
            val url = "https://$domain/w/api.php?action=query&prop=extracts|pageimages|description|pageprops" +
                "&exintro=1&exlimit=max&explaintext=1&piprop=original|thumbnail&pithumbsize=1000&redirects=1" +
                "&titles=${URLEncoder.encode(joined, "UTF-8")}&format=json"
            val json = executeGet(url, onHttpSuccess) ?: return emptyList()
            val pagesObj = json.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
            val result = mutableListOf<WikiBatchPage>()
            val keys = pagesObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val p = pagesObj.optJSONObject(key) ?: continue
                if (p.has("missing")) continue

                val pageTitle = p.optString("title", "").trim()
                val fullExtract = p.optString("extract", "").trim()
                if (pageTitle.isBlank() || fullExtract.isBlank()) continue

                val pageProps = p.optJSONObject("pageprops")
                val isDisambiguation = pageProps?.has("disambiguation") == true
                val description = p.optString("description", "").trim()

                val introBio = extractWikipediaIntroText(fullExtract)
                val validationJson = JSONObject().apply {
                    put("title", pageTitle)
                    put("type", if (isDisambiguation) "disambiguation" else "standard")
                    put("description", description)
                    put("extract", introBio.ifBlank { fullExtract.take(1500) })
                }
                val originalImg = p.optJSONObject("original")?.optString("source")?.takeIf { it.isNotBlank() }
                val thumbImg = p.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.isNotBlank() }

                result.add(
                    WikiBatchPage(
                        pageTitle = pageTitle,
                        validationJson = validationJson,
                        fullExtract = fullExtract,
                        introBio = introBio.ifBlank { fullExtract },
                        photoUrl = originalImg ?: thumbImg
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Recupera il testo completo (intro + biografia + discografia) di una singola pagina Wikipedia
     * senza `exchars`, evitando sia il limite `exlimit=1` sui batch sia il troncamento a 1200 caratteri.
     */
    private fun fetchWikipediaFullArticle(
        domain: String,
        pageTitle: String,
        onHttpSuccess: (() -> Unit)? = null
    ): String? {
        if (pageTitle.isBlank()) return null
        return try {
            val encoded = URLEncoder.encode(pageTitle.replace(' ', '_'), "UTF-8")
            val url = "https://$domain/w/api.php?action=query&prop=extracts&explaintext=1&redirects=1" +
                "&titles=$encoded&format=json"
            val json = executeGet(url, onHttpSuccess) ?: return null
            val pagesObj = json.optJSONObject("query")?.optJSONObject("pages") ?: return null
            var fallbackExtract: String? = null
            val keys = pagesObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val p = pagesObj.optJSONObject(key) ?: continue
                if (p.has("missing")) continue
                val extract = p.optString("extract", "").trim()
                if (extract.isBlank()) continue
                val returnedTitle = p.optString("title", "").trim()
                if (returnedTitle.equals(pageTitle, ignoreCase = true)) {
                    return extract
                }
                if (fallbackExtract == null) {
                    fallbackExtract = extract
                }
            }
            fallbackExtract
        } catch (_: Exception) {
            null
        }
    }

    private fun evaluateWikipediaPage(
        pageJson: JSONObject,
        fullText: String,
        displayBio: String,
        photoUrl: String?,
        cleanTitle: String,
        lang: String,
        trackRefs: List<String>,
        albumRefs: List<String>
    ): VerifiedBioCandidate? {
        if (!isReliableMusicWikipediaPage(pageJson, cleanTitle, lang, fullArticleText = fullText)) {
            return null
        }

        val cleanBioText = cleanWikipediaPlainText(displayBio)
        if (cleanBioText.isBlank()) return null

        val rawTitle = pageJson.optString("title", "").trim()
        val baseTitle = rawTitle.replace(Regex("""\s*\(.*?\)\s*"""), "").trim()
        val cleanArtistKey = normalizeArtistComparisonKey(cleanTitle)
        val baseTitleKey = normalizeArtistComparisonKey(baseTitle)
        val exactTitleMatch = baseTitle.equals(cleanTitle, ignoreCase = true) ||
            (cleanArtistKey.isNotBlank() && baseTitleKey == cleanArtistKey)
        val artistTitleCompatible = exactTitleMatch ||
            (cleanArtistKey.isNotBlank() && baseTitleKey.isNotBlank() && (
                baseTitleKey.startsWith("$cleanArtistKey ") ||
                    cleanArtistKey.startsWith("$baseTitleKey ")
                ))

        // Se il titolo della pagina coincide con un brano o album dell'artista (e non con l'artista stesso),
        // si tratta della voce di una canzone o di un disco, non della biografia del cantante.
        if (!artistTitleCompatible && (
                trackRefs.any { QuerySanitizer.titlesMatch(baseTitle, it) } ||
                albumRefs.any { QuerySanitizer.titlesMatch(baseTitle, it) }
            )
        ) {
            return null
        }

        val mentions = countCatalogMentionsInText(fullText, trackRefs, albumRefs)
        val hasRefs = trackRefs.isNotEmpty() || albumRefs.isNotEmpty()
        // Quando abbiamo brani/album di riferimento, richiediamo almeno 1 riscontro certo nel testo
        // dell'articolo (anche per stub brevi < 500 char) per evitare di accettare un omonimo.
        if (hasRefs && mentions.total == 0) {
            return null
        }

        val limitedBio = limitBiographyLength(cleanBioText)
        if (limitedBio.isBlank()) return null

        val detectedLang = detectBiographyLanguage(limitedBio)
        if (detectedLang != null && !detectedLang.equals(lang, ignoreCase = true)) {
            return null
        }

        val score = (mentions.trackMatches * 60) + (mentions.albumMatches * 45) + (if (exactTitleMatch) 15 else 0)

        return VerifiedBioCandidate(
            biography = limitedBio,
            source = "Wikipedia",
            lang = lang,
            catalogMatches = mentions.total,
            topTrackOverlap = 0,
            score = score,
            photoUrl = photoUrl
        )
    }

    /**
     * Interroga l'API di Last.fm per ottenere e verificare la biografia dell'artista
     * gestendo sia le biografie multi-artista per omonimia sia la verifica contro le top tracks.
     */
    private fun fetchVerifiedLastFmBio(
        artistName: String,
        lang: String,
        trackRefs: List<String>,
        albumRefs: List<String>,
        onHttpSuccess: (() -> Unit)? = null
    ): LastFmFetchResult {
        if (LastFmConfig.API_KEY.isBlank()) return LastFmFetchResult()
        return try {
            val encodedLastFm = URLEncoder.encode(artistName, "UTF-8")
            val lastFmUrl = "${LastFmConfig.BASE_URL}?method=artist.getinfo&artist=$encodedLastFm&api_key=${LastFmConfig.API_KEY}&format=json&autocorrect=1&lang=$lang"
            val json = executeGet(lastFmUrl, onHttpSuccess) ?: return LastFmFetchResult()

            val artistObj = json.optJSONObject("artist") ?: return LastFmFetchResult()
            val bioObj = artistObj.optJSONObject("bio")
            val rawContent = bioObj?.optString("content")?.trim().orEmpty()
            val rawSummary = bioObj?.optString("summary")?.trim().orEmpty()
            val rawBio = rawContent.ifBlank { rawSummary }
            if (rawBio.isBlank()) return LastFmFetchResult()

            val cleanedBio = cleanLastFmBio(rawBio)
            if (cleanedBio.isBlank()) return LastFmFetchResult()

            val hasRefs = trackRefs.isNotEmpty() || albumRefs.isNotEmpty()

            // Gestione biografie multi-artista su Last.fm (es. "There are multiple artists... 1) ... 2) ...")
            val multiResult = disambiguateMultiArtistBio(cleanedBio, trackRefs, albumRefs)
            when (multiResult.status) {
                MultiArtistBioStatus.AMBIGUOUS_NO_MATCH -> {
                    return LastFmFetchResult(candidate = null, rejectedAsHomonym = true)
                }
                MultiArtistBioStatus.SELECTED_SECTION -> {
                    val selectedText = multiResult.selectedBio ?: return LastFmFetchResult(rejectedAsHomonym = true)
                    if (isSongOrAlbumDescriptionText(selectedText)) {
                        return LastFmFetchResult(candidate = null, rejectedAsHomonym = true)
                    }
                    val limitedBio = limitBiographyLength(selectedText)
                    if (limitedBio.isBlank() || !isReliableMusicText(limitedBio)) return LastFmFetchResult()
                    val actualLang = detectBiographyLanguage(limitedBio)
                    if (actualLang == null || !actualLang.equals(lang, ignoreCase = true)) {
                        // Last.fm restituisce spesso inglese su richieste lang=it (o testo incerto): scarta
                        return LastFmFetchResult()
                    }
                    val mentions = countCatalogMentionsInText(selectedText, trackRefs, albumRefs)
                    return LastFmFetchResult(
                        candidate = VerifiedBioCandidate(
                            biography = limitedBio,
                            source = "Last.fm",
                            lang = actualLang,
                            catalogMatches = mentions.total,
                            topTrackOverlap = 0,
                            score = mentions.trackMatches * 60 + mentions.albumMatches * 45 + 25
                        )
                    )
                }
                MultiArtistBioStatus.SINGLE_ARTIST -> {
                    if (isSongOrAlbumDescriptionText(cleanedBio)) {
                        return LastFmFetchResult(candidate = null, rejectedAsHomonym = true)
                    }
                    val limitedBio = limitBiographyLength(cleanedBio)
                    if (limitedBio.isBlank() || !isReliableMusicText(limitedBio)) return LastFmFetchResult()
                    val actualLang = detectBiographyLanguage(limitedBio)
                    if (actualLang == null || !actualLang.equals(lang, ignoreCase = true)) {
                        // Lingua reale non corrispondente alla lingua richiesta: scarta (nessun fallback cross-lingua)
                        return LastFmFetchResult()
                    }

                    val mentions = countCatalogMentionsInText(cleanedBio, trackRefs, albumRefs)
                    var topTrackOverlap = 0
                    if (hasRefs && trackRefs.isNotEmpty()) {
                        val lastFmTopTracks = fetchLastFmTopTrackTitles(artistName)
                        if (lastFmTopTracks.isNotEmpty()) {
                            topTrackOverlap = countTrackOverlap(trackRefs, lastFmTopTracks)
                            if (topTrackOverlap == 0 && mentions.total < 2) {
                                // Il profilo Last.fm ha brani popolari noti che NON coincidono con i brani
                                // locali/Deezer e la bio non cita almeno 2 opere distinte: profilo omonimo errato.
                                return LastFmFetchResult(candidate = null, rejectedAsHomonym = true)
                            }
                        }
                    }

                    // Se abbiamo riferimenti locali ma né la bio né le topTracks confermano l'artista,
                    // scartiamo per non rischiare di mostrare un omonimo.
                    if (hasRefs && mentions.total == 0 && topTrackOverlap == 0) {
                        return LastFmFetchResult(candidate = null, rejectedAsHomonym = true)
                    }

                    val score = (mentions.trackMatches * 60) + (mentions.albumMatches * 45) + (topTrackOverlap * 15) + 20
                    return LastFmFetchResult(
                        candidate = VerifiedBioCandidate(
                            biography = limitedBio,
                            source = "Last.fm",
                            lang = actualLang,
                            catalogMatches = mentions.total,
                            topTrackOverlap = topTrackOverlap,
                            score = score
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(tag, "Errore recupero biografia Last.fm per '$artistName': ${e.message}")
            LastFmFetchResult()
        }
    }

    private fun fetchLastFmTopTrackTitles(artistName: String): List<String> {
        if (LastFmConfig.API_KEY.isBlank()) return emptyList()
        return try {
            val encoded = URLEncoder.encode(artistName, "UTF-8")
            val url = "${LastFmConfig.BASE_URL}?method=artist.gettoptracks&artist=$encoded&api_key=${LastFmConfig.API_KEY}&format=json&autocorrect=1&limit=30"
            val json = executeGet(url) ?: return emptyList()
            val tracksArr = json.optJSONObject("toptracks")?.optJSONArray("track") ?: return emptyList()
            buildList {
                for (i in 0 until tracksArr.length()) {
                    val obj = tracksArr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "").trim()
                    val clean = QuerySanitizer.stripFeaturingAndEdition(name).ifBlank { name }
                    if (clean.isNotBlank()) add(clean)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Effettua l'interrogazione delle sorgenti remote disambiguando le omonimie tramite i brani e album locali:
     * 1. Deezer: identifica l'`artist.id` esatto dai brani locali e ne estrae foto HD + catalogo top.
     * 2. Last.fm e Wikipedia: valuta i candidati in base alle menzioni dei brani/album (locali + catalogo Deezer)
     *    e alle `topTracks`, preferendo sempre la biografia verificata che appartiene effettivamente all'artista.
     */
    private suspend fun fetchArtistInfoRemote(
        cleanName: String,
        referenceTrackTitles: List<String> = emptyList(),
        referenceAlbumTitles: List<String> = emptyList()
    ): ArtistInfo = withContext(Dispatchers.IO) {
        val existing = memoryCache[cleanName.lowercase(Locale.ROOT)]
        val isCustomPhoto = existing?.isCustomPhoto == true
        val isCustomBio = existing?.isCustomBio == true
        var photoUrl: String? = existing?.photoUrl.takeIf { isCustomPhoto }
        var biography: String? = existing?.biography.takeIf { isCustomBio }
        var sourceLabel: String? = if (isCustomBio) (existing?.source ?: "Personalizzata") else null
        var biographyLang: String? = if (isCustomBio) existing?.biographyLang else null

        val localTrackRefs = prepareReferenceTracks(referenceTrackTitles, cleanName)
        val localAlbumRefs = prepareReferenceAlbums(referenceAlbumTitles)

        // 1. Disambiguazione su Deezer (foto HD + catalogo ufficiale verificato tramite i brani locali)
        var deezerProfile = DeezerResolvedProfile()
        if (!isCustomPhoto || !isCustomBio) {
            deezerProfile = resolveDeezerArtistProfile(cleanName, localTrackRefs, localAlbumRefs)
            if (!isCustomPhoto && photoUrl == null) {
                photoUrl = deezerProfile.photoUrl
            }
        }

        // Espande i riferimenti con il catalogo Deezer SOLO se il profilo Deezer è stato verificato
        // sui brani locali (evita che un omonimo famoso su Deezer contamini allTrackRefs/allAlbumRefs).
        val verifiedDeezerTracks = if (deezerProfile.isVerifiedMatch) deezerProfile.catalogTracks else emptyList()
        val verifiedDeezerAlbums = if (deezerProfile.isVerifiedMatch) deezerProfile.catalogAlbums else emptyList()

        val allTrackRefs = (localTrackRefs + verifiedDeezerTracks)
            .distinctBy { QuerySanitizer.simplifyForComparison(it) }
        val allAlbumRefs = (localAlbumRefs + verifiedDeezerAlbums)
            .distinctBy { QuerySanitizer.simplifyForComparison(it) }
        val hasCatalogRefs = allTrackRefs.isNotEmpty() || allAlbumRefs.isNotEmpty()

        // 2. Recupero Biografia verificata esclusivamente nella lingua scelta (nessun fallback cross-lingua
        // né accettazione di omonimi non verificati: se non certa al 100%, rimane vuota).
        val preferredLang = getPreferredLanguageCode()
        var hadBioEndpointResponse = false
        val markBioEndpointReachable: () -> Unit = { hadBioEndpointResponse = true }
        if (!isCustomBio && biography == null) {
            val candidates = mutableListOf<VerifiedBioCandidate>()

            // A. Last.fm nella lingua preferita (verificando la lingua reale del testo restituito)
            val lastFmPrimary = fetchVerifiedLastFmBio(
                cleanName,
                preferredLang,
                allTrackRefs,
                allAlbumRefs,
                onHttpSuccess = markBioEndpointReachable
            )
            lastFmPrimary.candidate
                ?.takeIf { it.lang.equals(preferredLang, ignoreCase = true) }
                ?.let { candidates.add(it) }

            val hasStrongPrimaryLastFm = candidates.any { it.catalogMatches > 0 }

            // B. Wikipedia esclusivamente nella lingua preferita (se Last.fm non ha già fornito una bio
            // forte nella lingua richiesta o è stato scartato)
            if (!hasStrongPrimaryLastFm) {
                fetchWikipediaSummary(
                    cleanName,
                    preferredLang,
                    allTrackRefs,
                    allAlbumRefs,
                    onHttpSuccess = markBioEndpointReachable
                )
                    ?.takeIf { it.lang.equals(preferredLang, ignoreCase = true) }
                    ?.let { candidates.add(it) }
            }

            // Selezione del miglior candidato:
            // - Lingua reale OBBLIGATORIAMENTE uguale a preferredLang
            // - Se abbiamo riferimenti locali, OBBLIGATORIAMENTE verificato (catalogMatches > 0 o topTrackOverlap > 0)
            val bestBio = candidates
                .filter { cand ->
                    cand.lang.equals(preferredLang, ignoreCase = true) &&
                        (!hasCatalogRefs || cand.catalogMatches > 0 || cand.topTrackOverlap > 0)
                }
                .sortedWith(
                    compareByDescending<VerifiedBioCandidate> { it.catalogMatches > 0 }
                        .thenByDescending { it.topTrackOverlap > 0 }
                        .thenByDescending { it.score }
                        .thenByDescending { it.source == "Wikipedia" }
                )
                .firstOrNull()

            if (bestBio != null) {
                biography = bestBio.biography
                sourceLabel = bestBio.source
                biographyLang = bestBio.lang
                if (!isCustomPhoto && photoUrl == null && !bestBio.photoUrl.isNullOrBlank()) {
                    photoUrl = bestBio.photoUrl
                }
            }
        } else if (!isCustomPhoto && photoUrl == null) {
            try {
                val wikiCand = fetchWikipediaSummary(cleanName, preferredLang, allTrackRefs, allAlbumRefs)
                if (wikiCand?.photoUrl != null) {
                    photoUrl = wikiCand.photoUrl
                }
            } catch (_: Exception) {}
        }

        val disambigVer = CURRENT_DISAMBIGUATION_VERSION
        val effectiveRequestedLang = when {
            isCustomBio -> existing?.biographyRequestedLang
            biography != null || hadBioEndpointResponse -> preferredLang
            else -> null // Nessuna risposta di rete (offline/timeout): riprova automaticamente alla prossima apertura online
        }
        ArtistInfo(
            name = cleanName,
            photoUrl = photoUrl,
            biography = biography,
            source = sourceLabel,
            isCustomPhoto = isCustomPhoto,
            isCustomBio = isCustomBio,
            lastUpdated = System.currentTimeMillis(),
            disambiguationVersion = disambigVer,
            biographyLang = biographyLang,
            biographyRequestedLang = effectiveRequestedLang
        )
    }

    private fun executeGet(url: String, onHttpSuccess: (() -> Unit)? = null): JSONObject? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", WIKI_USER_AGENT)
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    onHttpSuccess?.invoke()
                    val bodyString = response.body?.string().orEmpty()
                    if (bodyString.isNotBlank()) JSONObject(bodyString) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    private fun loadCacheFromDisk() {
        if (!cacheFile.exists()) return
        try {
            val fis: FileInputStream = atomicFile.openRead()
            fis.bufferedReader(Charsets.UTF_8).use { reader ->
                val jsonString = reader.readText()
                if (jsonString.isNotBlank()) {
                    val json = JSONObject(jsonString)
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val obj = json.optJSONObject(key)
                        if (obj != null) {
                            val info = ArtistInfo(
                                name = obj.optString("name", key),
                                photoUrl = obj.optString("photoUrl").takeIf { it.isNotBlank() },
                                biography = obj.optString("biography").takeIf { it.isNotBlank() },
                                source = obj.optString("source").takeIf { it.isNotBlank() },
                                isCustomPhoto = obj.optBoolean("isCustomPhoto", false),
                                isCustomBio = obj.optBoolean("isCustomBio", false),
                                lastUpdated = obj.optLong("lastUpdated", System.currentTimeMillis()),
                                disambiguationVersion = obj.optInt("disambiguationVersion", 0),
                                biographyLang = obj.optString("biographyLang").takeIf { it.isNotBlank() },
                                biographyRequestedLang = obj.optString("biographyRequestedLang").takeIf { it.isNotBlank() }
                            )
                            memoryCache[key.lowercase(Locale.ROOT)] = info
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "Errore durante il caricamento di artist_cache.json", e)
        }
    }

    @Synchronized
    private fun saveCacheToDisk() {
        try {
            val root = JSONObject()
            for ((key, info) in memoryCache) {
                val obj = JSONObject()
                obj.put("name", info.name)
                info.photoUrl?.let { obj.put("photoUrl", it) }
                info.biography?.let { obj.put("biography", it) }
                info.source?.let { obj.put("source", it) }
                if (info.isCustomPhoto) obj.put("isCustomPhoto", true)
                if (info.isCustomBio) obj.put("isCustomBio", true)
                obj.put("lastUpdated", info.lastUpdated)
                if (info.disambiguationVersion > 0) obj.put("disambiguationVersion", info.disambiguationVersion)
                info.biographyLang?.let { obj.put("biographyLang", it) }
                info.biographyRequestedLang?.let { obj.put("biographyRequestedLang", it) }
                root.put(key, obj)
            }

            val bytes = root.toString().toByteArray(Charsets.UTF_8)
            atomicFile.writeBytesSafely(cacheFile, bytes, tag)
        } catch (e: Exception) {
            Log.e(tag, "Errore durante il salvataggio di artist_cache.json", e)
        }
    }
}

private val BIO_WORD_REGEX = Regex("""[\p{L}']+""")

private val ITALIAN_BIO_STOPWORDS = setOf(
    "è", "sono", "stato", "stata", "stati", "state", "degli", "della", "dello", "delle",
    "nella", "nello", "nelle", "nel", "nei", "sul", "sulla", "sullo", "sulle", "sui",
    "con", "che", "dal", "dalla", "dallo", "dalle", "dai", "per", "come", "anche",
    "tra", "fra", "suo", "sua", "suoi", "sue", "loro", "questo", "questa", "questi",
    "cantante", "cantautore", "cantautrice", "gruppo", "musicale", "italiano", "italiana",
    "statunitense", "britannico", "britannica", "pubblicato", "pubblica", "carriera",
    "nato", "nata", "noto", "nota", "pseudonimo", "singolo", "singoli", "brano", "brani",
    "canzone", "canzoni", "etichetta", "discografica", "classifica", "esordio", "debutto"
)

private val ENGLISH_BIO_STOPWORDS = setOf(
    "the", "and", "was", "were", "is", "are", "with", "from", "their", "his", "her",
    "they", "that", "which", "for", "has", "have", "had", "been", "born", "known",
    "released", "release", "career", "singer", "songwriter", "musician", "american",
    "british", "canadian", "italian", "band", "formed", "studio", "debut", "best",
    "who", "whose", "into", "after", "before", "under", "during", "through", "while",
    "first", "second", "third", "single", "singles", "song", "songs", "record", "label"
)

/**
 * Rileva in modo deterministico se una biografia è scritta in italiano ("it") o in inglese ("en").
 * Restituisce `null` se il testo è troppo breve o ambiguo per determinare con sicurezza la lingua.
 */
fun detectBiographyLanguage(text: String?): String? {
    if (text.isNullOrBlank()) return null
    val tokens = BIO_WORD_REGEX.findAll(text.lowercase(Locale.ROOT)).map { it.value }.toList()
    if (tokens.size < 4) return null

    var itScore = 0
    var enScore = 0
    for (token in tokens) {
        if (token in ITALIAN_BIO_STOPWORDS) itScore++
        if (token in ENGLISH_BIO_STOPWORDS) enScore++
        // Presenza di apostrofi tipicamente italiani (dell', nell', sull', all', l', un')
        if (token.startsWith("dell'") || token.startsWith("nell'") || token.startsWith("sull'") ||
            token.startsWith("all'") || token.startsWith("l'") || token.startsWith("un'")
        ) {
            itScore++
        }
    }

    return when {
        itScore >= 2 && itScore > enScore * 1.35 -> "it"
        enScore >= 2 && enScore > itScore * 1.35 -> "en"
        else -> null
    }
}

private val NON_SENTENCE_END_ABBREVIATIONS = setOf(
    "feat", "ft", "es", "ecc", "etc", "dr", "mr", "mrs", "ms", "jr", "sr", "st",
    "vol", "nr", "no", "pag", "pp", "ca", "inc", "ltd", "co", "vs", "al", "approx",
    "prof", "rev", "gen", "col", "sgt", "capt", "fig", "op", "cit", "ss", "cfr"
)

private val CLOSING_SENTENCE_CHARS = setOf('"', '\'', '”', '’', '»', ')', ']')
private val ROMAN_NUMERAL_CONTEXT_REGEX = Regex(
    """(?i)\b(?:part|pt\.?|parte|act|atto|vol\.?|volume|chapter|cap\.?|capitolo|book|libro|side|lato|fase|phase|episodio|episode)\s*$"""
)

/**
 * Verifica se il segno di punteggiatura all'indice [punctIndex] rappresenta una reale chiusura di frase
 * e non un'abbreviazione (es. "feat.", "es.", "Dr.", "S.r.l. nel", "J. Cole") né un'ellissi ("...").
 */
private fun isRealSentenceEnd(text: String, punctIndex: Int): Boolean {
    if (punctIndex < 0 || punctIndex >= text.length) return false
    val ch = text[punctIndex]
    if (ch != '.' && ch != '!' && ch != '?') return false

    if (ch == '.') {
        // Esclude ellissi (".." o "...")
        if ((punctIndex > 0 && text[punctIndex - 1] == '.') ||
            (punctIndex + 1 < text.length && text[punctIndex + 1] == '.')
        ) {
            return false
        }
        // Esclude decimali / domini / sigle interne (es. "3.5", "Last.fm", "S.r." dentro "S.r.l.")
        if (punctIndex + 1 < text.length && text[punctIndex + 1].isLetterOrDigit()) {
            return false
        }
        // Esamina il token immediatamente precedente al punto
        var start = punctIndex - 1
        while (start >= 0 && text[start].isLetter()) {
            start--
        }
        val prevWord = text.substring(start + 1, punctIndex)
        if (prevWord.length == 1) {
            val isDottedAcronym = start >= 1 && text[start] == '.' && text[start - 1].isLetter()
            val romanPrecedingText = if (start > 0) text.substring(0, start).trimEnd() else ""
            val isRomanNumeralSuffix = prevWord.uppercase(Locale.ROOT) in setOf("I", "V", "X") &&
                ROMAN_NUMERAL_CONTEXT_REGEX.containsMatchIn(romanPrecedingText)
            if (!isDottedAcronym && !isRomanNumeralSuffix) {
                // Iniziale puntata isolata (es. "J. Cole", "W. A. Mozart")
                return false
            }
            var afterClose = punctIndex + 1
            while (afterClose < text.length && text[afterClose] in CLOSING_SENTENCE_CHARS) {
                afterClose++
            }
            if (afterClose >= text.length) return true
            var wsIdx = afterClose
            var sawNewline = false
            while (wsIdx < text.length && text[wsIdx].isWhitespace()) {
                if (text[wsIdx] == '\n' || text[wsIdx] == '\r') sawNewline = true
                wsIdx++
            }
            if (wsIdx >= text.length || sawNewline) return true
            if (wsIdx == afterClose) return false
            // Se seguito da minuscola o cifra (es. "Universal S.r.l. nel 2023"), non è fine frase
            return text[wsIdx].isUpperCase()
        }
        if (prevWord.lowercase(Locale.ROOT) in NON_SENTENCE_END_ABBREVIATIONS) {
            return false
        }
    }

    // Dopo eventuali virgolette/parentesi di chiusura deve esserci fine stringa o whitespace
    var nextIdx = punctIndex + 1
    while (nextIdx < text.length && text[nextIdx] in CLOSING_SENTENCE_CHARS) {
        nextIdx++
    }
    return nextIdx >= text.length || text[nextIdx].isWhitespace()
}

/**
 * Restituisce gli indici finali (inclusivi di eventuali virgolette/parentesi di chiusura)
 * di tutte le frasi realmente complete nel testo.
 */
private fun findRealSentenceEndIndices(text: String): List<Int> {
    val indices = mutableListOf<Int>()
    for (i in text.indices) {
        if (isRealSentenceEnd(text, i)) {
            var endIdx = i
            while (endIdx + 1 < text.length && text[endIdx + 1] in CLOSING_SENTENCE_CHARS) {
                endIdx++
            }
            indices.add(endIdx)
        }
    }
    return indices
}

/**
 * Verifica se il testo termina con una frase sintatticamente conclusa (non con "...", "…", ":" o parola tronca).
 */
fun isAbruptlyTruncatedBio(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isBlank()) return false
    if (trimmed.endsWith("...") || trimmed.endsWith("…") || trimmed.endsWith(":")) return true
    var lastMeaningful = trimmed.length - 1
    while (lastMeaningful >= 0 && trimmed[lastMeaningful] in CLOSING_SENTENCE_CHARS) {
        lastMeaningful--
    }
    if (lastMeaningful < 0) return true
    return !isRealSentenceEnd(trimmed, lastMeaningful)
}

/**
 * Tronca un testo all'ultima frase realmente conclusa entro [maxChars] caratteri,
 * ignorando abbreviazioni comuni e rimuovendo eventuali code incomplete.
 */
fun trimToCompleteSentence(text: String, maxChars: Int = Int.MAX_VALUE): String {
    val trimmed = text.trim()
    if (trimmed.isBlank()) return ""
    val limit = min(trimmed.length, maxChars)
    val sentenceEnds = findRealSentenceEndIndices(trimmed)
    val bestEnd = sentenceEnds.lastOrNull { it + 1 <= limit } ?: return ""
    return trimmed.substring(0, bestEnd + 1).trim()
}

/**
 * Rimuove paragrafi finali che lasciano un concetto aperto (terminano con `:` o senza chiusura di frase)
 * e ripulisce l'ultimo paragrafo se contiene una frase finale incompleta.
 */
private fun sanitizeParagraphsToCompleteConcepts(text: String): String {
    val rawParagraphs = text.trim()
        .split(Regex("""\r?\n\s*\r?\n"""))
        .map { it.trim() }
        .filter { it.isNotBlank() }
    if (rawParagraphs.isEmpty()) return ""

    val cleaned = rawParagraphs.toMutableList()
    while (cleaned.isNotEmpty()) {
        val last = cleaned.last()
        when {
            last.endsWith(":") -> cleaned.removeAt(cleaned.lastIndex)
            isAbruptlyTruncatedBio(last) -> {
                val fixed = trimToCompleteSentence(last)
                if (fixed.isBlank() || fixed.endsWith(":")) {
                    cleaned.removeAt(cleaned.lastIndex)
                } else {
                    cleaned[cleaned.lastIndex] = fixed
                    break
                }
            }
            else -> break
        }
    }
    return cleaned.joinToString("\n\n").trim()
}

/**
 * Pulisce il testo della biografia fornito da Last.fm:
 * - rimuove tag HTML
 * - rimuove rimandi promozionali "Read more on Last.fm" e licenze Creative Commons in calce
 * - decodifica entità HTML comuni (&quot;, &apos;, &#39;, &amp;, &lt;, &gt;)
 * - normalizza i ritorni a capo
 * - se il testo è stato troncato alla fonte ("..." / "…" prima del link o frase mozza),
 *   taglia all'indietro fino all'ultima frase realmente completa invece di trasformare "..." in ".".
 */
fun cleanLastFmBio(rawBio: String): String {
    var text = rawBio
    // Rimuove tag HTML
    text = text.replace(Regex("<[^>]*>"), "")
    // Rimuove rimandi promozionali "Read more on Last.fm"
    text = text.replace(Regex("(?is)Read more on Last\\.fm.*"), "")
    // Rimuove note di licenza Creative Commons in calce
    text = text.replace(Regex("(?is)User-contributed text is available under the Creative Commons.*"), "")
    // Decodifica entità HTML comuni
    text = text.replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
    // Normalizza ritorni a capo multipli mantenendo i paragrafi puliti
    text = text.replace(Regex("\r\n"), "\n")
    text = text.replace(Regex("\n{3,}"), "\n\n")
        .trim()

    if (text.isBlank()) return ""

    val hadTrailingEllipsis = Regex("""(?:\.{2,}|…)\s*$""").containsMatchIn(text)
    if (hadTrailingEllipsis) {
        text = text.replace(Regex("""\s*(?:\.{2,}|…)\s*$"""), "").trim()
        return sanitizeParagraphsToCompleteConcepts(text)
    }

    return sanitizeParagraphsToCompleteConcepts(text)
}

/**
 * Limita la lunghezza delle biografie preservando rigorosamente l'integrità dei paragrafi e delle frasi.
 * - Se il testo è strutturato in più paragrafi, include solo paragrafi completi fino a [maxChars]
 *   e scarta eventuali paragrafi finali che aprono concetti sospesi (es. terminanti con `:`).
 * - Se il testo è un unico blocco lungo, tronca esclusivamente su un confine di frase reale
 *   (ignorando abbreviazioni come `feat.`, `S.r.l.`, `Dr.`, `J. Cole`) senza mai emettere mezze frasi con `...`.
 */
fun limitBiographyLength(bio: String, maxChars: Int = 2800): String {
    val sanitized = sanitizeParagraphsToCompleteConcepts(bio)
    if (sanitized.isBlank()) return ""
    if (sanitized.length <= maxChars) return sanitized

    // 1. Se il testo è strutturato in paragrafi (separati da doppio a capo)
    val paragraphs = sanitized.split(Regex("""\r?\n\s*\r?\n"""))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (paragraphs.size > 1) {
        val keptParagraphs = mutableListOf<String>()
        var accumulatedLength = 0

        for (paragraph in paragraphs) {
            val addedLength = if (keptParagraphs.isEmpty()) paragraph.length else paragraph.length + 2 // +2 per "\n\n"
            if (accumulatedLength + addedLength <= maxChars || (keptParagraphs.isEmpty() && addedLength <= maxChars + 400)) {
                keptParagraphs.add(paragraph)
                accumulatedLength += addedLength
            } else {
                break
            }
        }

        // Rimuovi eventuali paragrafi finali che terminano con `:` (concetto introdotto ma tagliato)
        while (keptParagraphs.isNotEmpty() && keptParagraphs.last().endsWith(":")) {
            keptParagraphs.removeAt(keptParagraphs.lastIndex)
        }

        if (keptParagraphs.isNotEmpty()) {
            return keptParagraphs.joinToString("\n\n").trim()
        }
    }

    // 2. Unico paragrafo lungo senza interruzioni di riga: tronca a fine frase reale (abbreviation-aware)
    val sentenceEnds = findRealSentenceEndIndices(sanitized)
    val minAcceptableIndex = (maxChars * 0.35).toInt()
    val withinLimit = sentenceEnds.lastOrNull { it + 1 <= maxChars && it >= minAcceptableIndex }
    if (withinLimit != null) {
        return sanitized.substring(0, withinLimit + 1).trim()
    }

    // Se non troviamo una chiusura prima di maxChars, estendi fino a maxChars + 350 per chiudere la frase in corso
    val extensionLimit = (maxChars + 350).coerceAtMost(sanitized.length)
    val extendedMatch = sentenceEnds.firstOrNull { it + 1 > maxChars && it + 1 <= extensionLimit }
    if (extendedMatch != null) {
        return sanitized.substring(0, extendedMatch + 1).trim()
    }

    // Ultimo tentativo: qualunque frase reale precedente a maxChars (evitando sempre tagli a metà frase)
    val anyEarlier = sentenceEnds.lastOrNull { it + 1 <= maxChars }
    if (anyEarlier != null) {
        return sanitized.substring(0, anyEarlier + 1).trim()
    }

    // Se l'intero testo non contiene nemmeno una chiusura entro la finestra, restituisci vuoto
    // piuttosto che mostrare una frase tagliata bruscamente a metà.
    return ""
}

/**
 * Verifica l'affidabilità di una pagina Wikipedia rispetto all'artista musicale richiesto:
 * 1. Esclude categoricamente pagine di disambiguazione ("type == disambiguation" o testo "può riferirsi a:")
 * 2. Esclude pagine chiaramente appartenenti ad altri domini semantici (comuni, fiumi, fenomeni astronomici, chimica,
 *    specie botaniche/zoologiche, film, videogiochi, politici, atleti) che non contengono ruoli musicali
 * 3. Richiede la presenza di specifici indicatori musicali (suffissi nel titolo, descrizione di Wikidata musicale,
 *    o lemmi musicali espliciti nell'estratto come cantante, rapper, gruppo musicale, band, album, discografia, singoli)
 * 4. Verifica che il titolo della pagina corrisponda all'artista (o che il nome dell'artista sia citato nell'estratto in caso di redirect a nome anagrafico).
 */
fun isReliableMusicWikipediaPage(
    json: JSONObject,
    artistName: String,
    lang: String = "it",
    fullArticleText: String = ""
): Boolean {
    val type = json.optString("type").trim()
    if (type.equals("disambiguation", ignoreCase = true) || type.equals("no-extract", ignoreCase = true)) {
        return false
    }

    val extract = json.optString("extract").trim()
    if (extract.isBlank()) return false
    val lowerExtract = extract.lowercase()
    val combinedLower = if (fullArticleText.isNotBlank()) fullArticleText.lowercase() else lowerExtract

    // Controllo frasi tipiche di disambiguazione
    if (lowerExtract.startsWith("può riferirsi a:") ||
        lowerExtract.contains("può indicare:") ||
        lowerExtract.startsWith("may refer to:") ||
        lowerExtract.contains("may also refer to:")
    ) {
        return false
    }

    val rawTitle = json.optString("title").trim()
    if (hasMusicWorkTitleSuffix(rawTitle)) {
        return false
    }

    val lowerTitle = rawTitle.lowercase()
    val description = json.optString("description").trim().lowercase()

    if (isSongOrAlbumDescriptionText(extract, description)) {
        return false
    }

    // 1. Riconoscimento suffissi disambiguati musicali nel titolo
    val hasMusicTitleSuffix = lowerTitle.contains("(cantante)") ||
        lowerTitle.contains("(cantautore)") ||
        lowerTitle.contains("(cantautrice)") ||
        lowerTitle.contains("(rapper)") ||
        lowerTitle.contains("(trapper)") ||
        lowerTitle.contains("(gruppo musicale)") ||
        lowerTitle.contains("(musicista)") ||
        lowerTitle.contains("(compositore)") ||
        lowerTitle.contains("(disc jockey)") ||
        lowerTitle.contains("(band)") ||
        lowerTitle.contains("(musician)") ||
        lowerTitle.contains("(singer)") ||
        lowerTitle.contains("(musical group)") ||
        lowerTitle.contains("(record producer)") ||
        lowerTitle.contains("(songwriter)") ||
        lowerTitle.contains("(dj)")

    // 2. Ruoli musicali primari
    val musicRoles = listOf(
        "cantante", "cantautore", "cantautrice", "rapper", "trapper", "gruppo musicale", "band",
        "musicista", "compositore", "compositrice", "disc jockey", "dj", "chitarrista", "batterista",
        "bassista", "pianista", "tastierista", "sassofonista", "produttore discografico", "beatmaker",
        "singer", "songwriter", "musician", "musical group", "record producer", "guitarist",
        "drummer", "bassist", "pianist", "keyboardist"
    )

    val hasMusicRoleInDescription = musicRoles.any { description.contains(it) }

    // 3. Filtro negativo: domini palesemente non musicali
    val nonMusicCategories = listOf(
        "comune", "città", "frazione", "provincia", "regione", "stato", "fiume", "lago", "valle",
        "montagna", "monte", "isola", "arcipelago", "municipality", "city", "town", "village",
        "river", "lake", "mountain", "island", "distretto",
        "costellazione", "stella", "galassia", "pianeta", "satellite", "asteroide", "minerale",
        "elemento chimico", "specie", "pianta", "albero", "fiore", "animale", "uccello", "pesce",
        "mammifero", "insetto", "constellation", "star", "galaxy", "planet", "species",
        "azienda", "società", "veicolo", "autovettura", "moneta", "valuta", "copricapo", "indumento",
        "film", "serie televisiva", "programma televisivo", "romanzo", "fumetto", "videogioco",
        "personaggio fittizio", "personaggio immaginario", "fictional character", "video game",
        "calciatore", "cestista", "nuotatore", "ciclista", "pilota", "atleta", "sportivo", "politico",
        "militare", "generale", "vescovo", "papa", "santo", "filosofo", "matematico", "fisico",
        "chimico", "astronomo", "architetto", "pittore", "scultore", "footballer", "basketball player",
        "politician", "painter", "sculptor"
    )

    if (nonMusicCategories.any { description.contains(it) } && !hasMusicRoleInDescription && !hasMusicTitleSuffix) {
        return false
    }

    // 4. Indicatori di ruolo/biografia d'artista nell'estratto (evitando parole generiche come "canzone"/"album" che compaiono anche sulle schede dei brani)
    val musicKeywords = listOf(
        "cantante", "cantautore", "cantautrice", "rapper", "trapper", "gruppo musicale", "band",
        "musicista", "compositore", "compositrice", "disc jockey", "dj", "chitarrista", "batterista",
        "bassista", "pianista", "tastierista", "sassofonista", "produttore discografico", "beatmaker",
        "polistrumentista", "paroliere", "discografia", "discography", "festival di sanremo", "tournée",
        "singer", "songwriter", "musician", "musical group", "record producer", "vocalist", "guitarist",
        "drummer", "bassist", "pianist", "keyboardist"
    )

    val hasMusicKeywordsInExtract = musicKeywords.any { combinedLower.contains(it) }

    // Almeno uno tra suffisso titolo, descrizione musicale o keyword nell'estratto DEVE essere presente
    if (!hasMusicTitleSuffix && !hasMusicRoleInDescription && !hasMusicKeywordsInExtract) {
        return false
    }

    // 5. Verifica corrispondenza con il nome dell'artista (anche deaccentato / con apostrofi tipografici)
    val cleanArtist = artistName.trim().lowercase(Locale.ROOT)
    val baseTitle = rawTitle.replace(Regex("""\s*\(.*?\)\s*"""), "").trim().lowercase(Locale.ROOT)
    val cleanArtistKey = normalizeArtistComparisonKey(artistName)
    val baseTitleKey = normalizeArtistComparisonKey(baseTitle)
    val deaccentedCombined = normalizeArtistComparisonKey(combinedLower)

    val titleMatches = baseTitle == cleanArtist ||
        (cleanArtistKey.isNotBlank() && (
            baseTitleKey == cleanArtistKey ||
                baseTitleKey.startsWith("$cleanArtistKey ") ||
                cleanArtistKey.startsWith("$baseTitleKey ")
            ))

    val extractMentionsArtist = combinedLower.contains(cleanArtist) ||
        (cleanArtistKey.isNotBlank() && deaccentedCombined.contains(cleanArtistKey)) ||
        (cleanArtist.contains(" ") && cleanArtist.split(" ").all { it.length > 2 && combinedLower.contains(it) }) ||
        (cleanArtistKey.contains(" ") && cleanArtistKey.split(" ").all { it.length > 2 && deaccentedCombined.contains(it) })

    return titleMatches || extractMentionsArtist
}

private val WORK_TITLE_SUFFIX_REGEX = Regex(
    """\([^)]*\b(?:singolo|brano(?:\s+musicale)?|canzone|traccia|album|ep|mixtape|raccolta|compilation|colonna\s+sonora|soundtrack|tourn[eé]e|video\s+musicale|discografia|videografia|song|single|track|extended\s+play|music\s+video|discography|videography)\b[^)]*\)""",
    RegexOption.IGNORE_CASE
)

private val WORK_DESCRIPTION_REGEX = Regex(
    """\b(?:singolo(?:\s+discografico)?|brano\s+musicale|singolo\s+di|brano\s+di|canzone\s+di|album\s+(?:in\s+studio|dal\s+vivo|di\s+debutto|di|del)|ep\s+(?:di|del)|colonna\s+sonora|mixtape\s+(?:di|by)|single\s+by|song\s+by|song\s+of|track\s+by|studio\s+album|debut\s+album|live\s+album|compilation\s+album|soundtrack\s+album|extended\s+play|music\s+video|discography|discografia)\b|^(?:\d{4}\s+)?(?:album|single|song|brano|canzone|singolo|ep|mixtape)\b""",
    RegexOption.IGNORE_CASE
)

private val WORK_LEAD_COPULA_REGEX = Regex(
    """(?:^|[\s"'(\[«.,;:—–-])(?:[èÈéÉe]|f[uo]|era|erano|sono|furono|was|were|is|are)\s+(?:stato\s+|stata\s+|stati\s+|state\s+)?(?:un['’]?|una|uno|il|lo|la|i|gli|le|l['’]|a|an|the)(?:\s+(?:primo|secondo|terzo|quarto|quinto|sesto|nuovo|ultimo|celebre|famoso|noto|principale|debut|lead|first|second|third|fourth|fifth|promotional|promo|charity|collaborative|live|studio|compilation|remix|greatest|soundtrack|extended|self-titled|hit|popular))*\s+(?:singolo(?:\s+discografico)?|brano(?:\s+musicale)?|canzone|traccia|album(?:\s+in\s+studio|\s+dal\s+vivo|\s+di\s+debutto)?|ep|extended\s+play|mixtape|raccolta|compilation|colonna\s+sonora|cofanetto|single|song|track|ballad|album|mixtape|soundtrack|music\s+video|discography)(?=$|[\s.,;:!?)"'»])""",
    RegexOption.IGNORE_CASE
)

private val ARTIST_ROLE_COPULA_REGEX = Regex(
    """(?:^|[\s"'(\[«.,;:—–-])(?:[èÈéÉe]|f[uo]|era|erano|sono|furono|was|were|is|are)\s+(?:stato\s+|stata\s+|stati\s+|state\s+)?(?:un['’]?|una|dei|degli|delle|a|an|the)?(?:\s+(?!di\b|del\b|della\b|dello\b|dei\b|degli\b|delle\b|by\b|of\b|from\b|singol|bran|canzon|tracc|album|ep\b|mixtape|song|single|track|raccolta|compilation|colonna|soundtrack)[a-zà-ù'-]+){0,3}\s+(?:cantante|cantautore|cantautrice|rapper|trapper|musicista|gruppo(?:\s+musicale)?|band|duo|trio|compositore|compositrice|produttore|disc\s+jockey|dj|polistrumentista|artista|singer|songwriter|musician|musical\s+group|record\s+producer|composer|vocalist|guitarist|drummer|bassist|pianist)(?=$|[\s.,;:!?)"'»])""",
    RegexOption.IGNORE_CASE
)

/**
 * Rileva se il titolo di una pagina Wikipedia appartiene chiaramente a un'opera musicale
 * (singolo, brano, album, EP, raccolta, tour, discografia) anziché a un artista.
 */
fun hasMusicWorkTitleSuffix(rawTitle: String): Boolean {
    return rawTitle.isNotBlank() && WORK_TITLE_SUFFIX_REGEX.containsMatchIn(rawTitle)
}

/**
 * Rileva se la descrizione Wikidata o l'incipit di un testo descrivono un brano/singolo/album
 * invece della biografia di un cantante o gruppo musicale.
 */
fun isSongOrAlbumDescriptionText(text: String?, description: String = ""): Boolean {
    if (description.isNotBlank() && WORK_DESCRIPTION_REGEX.containsMatchIn(description)) {
        return true
    }
    if (text.isNullOrBlank()) return false
    val leadSlice = text.trim().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(420)
    if (leadSlice.isBlank()) return false

    val workMatch = WORK_LEAD_COPULA_REGEX.find(leadSlice) ?: return false
    val artistMatch = ARTIST_ROLE_COPULA_REGEX.find(leadSlice)
    // Se il soggetto viene definito prima come artista/band (es. "... è un cantante; il suo debutto è un album") è una bio valida;
    // se invece la frase definisce il soggetto stesso come singolo/canzone/album, va scartata.
    return artistMatch == null || workMatch.range.first < artistMatch.range.first
}

/**
 * Verifica sintetica se una stringa di testo contiene riferimenti a contenuti musicali.
 */
private val RELIABLE_MUSIC_WORD_REGEX = Regex(
    """(?i)\b(?:cantante|cantautore|cantautrice|rapper|trapper|gruppo\s+musicale|band|duo|trio|musicista|compositore|compositrice|disc\s+jockey|dj|chitarrista|batterista|bassista|pianista|tastierista|sassofonista|produttore|beatmaker|polistrumentista|paroliere|album|singolo|singoli|discografia|canzone|canzoni|brano|brani|disco|dischi|ep|mixtape|etichetta|casa\s+discografica|genere\s+musicale|classifica\s+fimi|festival\s+di\s+sanremo|tourn[eé]e|concerto|concerti|musica|musicale|musicali|hip[\s-]?hop|rock|pop|jazz|trap|indie|elettronica|esordio|esordito|pubblicato|inciso|featuring|singer|songwriter|musician|musical\s+group|record\s+producer|producer|vocalist|guitarist|drummer|bassist|pianist|discography|studio\s+album|record\s+label|label|billboard|grammy|single|singles|song|songs|track|tracks|tour|debut|released|music)\b"""
)

fun isReliableMusicText(text: String?): Boolean {
    if (text.isNullOrBlank()) return false
    return RELIABLE_MUSIC_WORD_REGEX.containsMatchIn(text)
}

enum class MultiArtistBioStatus {
    SINGLE_ARTIST,
    SELECTED_SECTION,
    AMBIGUOUS_NO_MATCH
}

data class MultiArtistBioResult(
    val status: MultiArtistBioStatus,
    val selectedBio: String? = null
)

data class CatalogMatchStats(
    val trackMatches: Int,
    val albumMatches: Int
) {
    val total: Int get() = trackMatches + albumMatches
}

private val MULTI_ARTIST_HEADER_REGEX = Regex(
    """(?i)(there\s+(?:are|is)\s+(?:multiple|more\s+than\s+one)\s+artists?|more\s+than\s+one\s+artist\s+with\s+this\s+name|ci\s+sono\s+più\s+artisti|esistono\s+più\s+artisti|più\s+artisti\s+con\s+questo\s+nome)"""
)
private val NUMBERED_PAREN_BLOCK_REGEX = Regex("""(?:^|\n|\s)(?=\d{1,2}\)\s+)""")
private val NUMBERED_DOT_BLOCK_REGEX = Regex("""(?:^|\n)(?=\d{1,2}\.\s+)""")
private val DIACRITICS_CLEAN_REGEX = Regex("""\p{InCombiningDiacriticalMarks}+""")
private val MULTI_WS_REGEX = Regex("""\s{2,}""")

private fun normalizeArtistComparisonKey(input: String): String {
    val lower = input.trim().lowercase(Locale.ROOT)
        .replace('’', '\'')
        .replace('‘', '\'')
        .replace('`', '\'')
    val deaccented = Normalizer.normalize(lower, Normalizer.Form.NFD)
        .replace(DIACRITICS_CLEAN_REGEX, "")
    return deaccented
        .replace("'", "")
        .replace("-", " ")
        .replace(MULTI_WS_REGEX, " ")
        .trim()
}

private fun normalizeTextForCatalogMatch(input: String): String {
    val lower = input.lowercase(Locale.ROOT)
    val deaccented = Normalizer.normalize(lower, Normalizer.Form.NFD)
        .replace(DIACRITICS_CLEAN_REGEX, "")
    return deaccented
        .replace(Regex("""[^a-z0-9\s]"""), " ")
        .replace(MULTI_WS_REGEX, " ")
        .trim()
}

fun prepareReferenceTracks(trackTitles: List<String>, artistName: String): List<String> {
    return trackTitles.mapNotNull { raw ->
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return@mapNotNull null
        val split = QuerySanitizer.splitArtistAndTitle(trimmed, allowAsymmetric = true)
        val baseTitle = if (split != null && QuerySanitizer.artistsMatch(split.first, artistName)) {
            split.second
        } else {
            trimmed
        }
        val stripped = QuerySanitizer.stripFeaturingAndEdition(baseTitle).ifBlank { baseTitle }
        val norm = normalizeTextForCatalogMatch(stripped)
        if (norm.length < 2 || norm in setOf("sconosciuto", "unknown", "untitled")) {
            null
        } else {
            stripped.trim()
        }
    }.distinctBy { normalizeTextForCatalogMatch(it) }
}

fun prepareReferenceAlbums(albumTitles: List<String>): List<String> {
    return albumTitles.mapNotNull { raw ->
        val trimmed = raw.trim()
        if (trimmed.isBlank() || isGenericAlbum(trimmed) || trimmed.contains("(Brani singoli)")) {
            return@mapNotNull null
        }
        val normalized = QuerySanitizer.normalizeAlbumTitle(trimmed).ifBlank { trimmed }
        if (normalizeTextForCatalogMatch(normalized).length < 2) null else normalized
    }.distinctBy { normalizeTextForCatalogMatch(it) }
}

private val GENERIC_CATALOG_BIO_WORDS = setOf(
    "music", "musica", "album", "single", "singolo", "singoli", "band", "song", "songs",
    "canzone", "canzoni", "brano", "brani", "live", "tour", "rock", "pop", "rap", "trap",
    "jazz", "metal", "indie", "soul", "funk", "blues", "disco", "solo", "intro", "outro",
    "italia", "italy", "italian", "italiano", "italiana", "american", "british", "english",
    // Parole comuni EN/IT che producono falsi positivi nelle biografie di omonimi
    "home", "love", "time", "life", "night", "world", "money", "dream", "dreams", "free",
    "real", "fire", "rain", "star", "stars", "days", "day", "way", "man", "new", "old",
    "one", "two", "all", "now", "out", "back", "down", "good", "bad", "best", "last",
    "first", "more", "less", "high", "low", "heart", "mind", "city", "road", "light",
    "dark", "gold", "blue", "black", "white", "red", "summer", "winter", "alone", "forever",
    "casa", "vita", "notte", "tempo", "amore", "mondo", "sole", "cuore", "giorno", "giorni",
    "fuoco", "acqua", "strada", "citta", "storia", "anno", "anni", "uomo", "donna", "sempre",
    "tutto", "niente", "nulla", "vero", "vera", "nuovo", "nuova", "primo", "prima", "ultimo",
    "ultima", "senza", "dentro", "fuori", "sopra", "sotto", "oggi", "ieri", "domani", "bene",
    "male", "arte", "sogno", "sogni", "luce", "ombra", "mare", "cielo", "terra", "aria",
    "voce", "mano", "mani", "occhi", "testa", "mente", "anima", "oro", "nero", "bianco"
)

fun containsCatalogTitle(normalizedText: String, rawTitle: String): Boolean {
    val normTitle = normalizeTextForCatalogMatch(rawTitle)
    if (normTitle.length < 3 || normTitle in GENERIC_CATALOG_BIO_WORDS || normalizedText.isBlank()) return false
    if (!normalizedText.contains(normTitle)) return false
    val pattern = Regex("""(?<![a-z0-9])${Regex.escape(normTitle)}(?![a-z0-9])""")
    return pattern.containsMatchIn(normalizedText)
}

fun countCatalogMentionsInText(
    text: String?,
    trackRefs: List<String>,
    albumRefs: List<String>
): CatalogMatchStats {
    if (text.isNullOrBlank()) return CatalogMatchStats(0, 0)
    val normText = normalizeTextForCatalogMatch(text)
    if (normText.isBlank()) return CatalogMatchStats(0, 0)

    val uniqueTracks = trackRefs.distinctBy { normalizeTextForCatalogMatch(it) }
    val uniqueAlbums = albumRefs.distinctBy { normalizeTextForCatalogMatch(it) }

    val trackMatches = uniqueTracks.count { containsCatalogTitle(normText, it) }
    val albumMatches = uniqueAlbums.count { containsCatalogTitle(normText, it) }
    return CatalogMatchStats(trackMatches = trackMatches, albumMatches = albumMatches)
}

fun countTrackOverlap(referenceTracks: List<String>, remoteTracks: List<String>): Int {
    if (referenceTracks.isEmpty() || remoteTracks.isEmpty()) return 0
    return referenceTracks.count { localTitle ->
        remoteTracks.any { remoteTitle -> QuerySanitizer.titlesMatch(localTitle, remoteTitle) }
    }
}

/**
 * Rileva se una biografia (tipicamente da Last.fm) raccoglie più artisti omonimi
 * (es. "There are multiple artists with this name: 1) ... 2) ...") ed estrae la sola sezione
 * che corrisponde ai brani e agli album dell'artista.
 */
fun disambiguateMultiArtistBio(
    bio: String,
    trackRefs: List<String>,
    albumRefs: List<String>
): MultiArtistBioResult {
    val trimmed = bio.trim()
    if (trimmed.isBlank()) return MultiArtistBioResult(MultiArtistBioStatus.SINGLE_ARTIST)

    val hasHeader = MULTI_ARTIST_HEADER_REGEX.containsMatchIn(trimmed)
    val parenSections = trimmed.split(NUMBERED_PAREN_BLOCK_REGEX)
        .map { it.trim() }
        .filter { Regex("""^\d{1,2}\)\s+""").containsMatchIn(it) && it.length >= 25 }

    val dotSections = if (parenSections.size < 2) {
        trimmed.split(NUMBERED_DOT_BLOCK_REGEX)
            .map { it.trim() }
            .filter { Regex("""^\d{1,2}\.\s+""").containsMatchIn(it) && it.length >= 25 }
    } else emptyList()

    val sections = if (parenSections.size >= 2) parenSections else dotSections
    if (sections.size < 2 && !hasHeader) {
        return MultiArtistBioResult(MultiArtistBioStatus.SINGLE_ARTIST)
    }
    if (sections.size < 2 && hasHeader) {
        return MultiArtistBioResult(MultiArtistBioStatus.AMBIGUOUS_NO_MATCH)
    }

    if (trackRefs.isEmpty() && albumRefs.isEmpty()) {
        return MultiArtistBioResult(MultiArtistBioStatus.AMBIGUOUS_NO_MATCH)
    }

    val scored = sections.map { section ->
        val cleanSection = section.replace(Regex("""^\d{1,2}[).]\s+"""), "").trim()
        val stats = countCatalogMentionsInText(cleanSection, trackRefs, albumRefs)
        Triple(cleanSection, stats, stats.trackMatches * 60 + stats.albumMatches * 45)
    }

    val bestScore = scored.maxOfOrNull { it.third } ?: 0
    if (bestScore <= 0) {
        return MultiArtistBioResult(MultiArtistBioStatus.AMBIGUOUS_NO_MATCH)
    }

    val winners = scored.filter { it.third == bestScore }
    if (winners.size > 1) {
        return MultiArtistBioResult(MultiArtistBioStatus.AMBIGUOUS_NO_MATCH)
    }

    return MultiArtistBioResult(
        status = MultiArtistBioStatus.SELECTED_SECTION,
        selectedBio = winners.first().first
    )
}

/**
 * Ripulisce gli artefatti di testo lasciati dall'estrazione `explaintext=1` di MediaWiki
 * quando vengono rimossi template fonetici IPA, file audio di pronuncia o note numeriche
 * (es. `(; Houston, 4 settembre 1981)` -> `(Houston, 4 settembre 1981)`, `()`, `(; )`, `ⓘ`).
 */
fun cleanWikipediaPlainText(raw: String): String {
    if (raw.isBlank()) return ""
    return raw
        .replace("ⓘ", "")
        .replace(Regex("""\[\d+]"""), "")
        .replace(Regex("""\(\s*(?:ascolta|listen)?\s*[;,:]+\s*""", RegexOption.IGNORE_CASE), "(")
        .replace(Regex("""\s*\(\s*(?:ascolta|listen)?\s*[;,:\-–—]*\s*\)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""[ \t]+([,.;:!?])"""), "$1")
        .replace(Regex("""[ \t]{2,}"""), " ")
        .trim()
}

/**
 * Estrae la parte biografica iniziale/rilevante da un estratto `explaintext=1` di MediaWiki:
 * - rimuove le sezioni di discografia/note/collegamenti esterni e le intestazioni `== ... ==`
 * - ripulisce eventuali parentesi corrotte lasciate da template IPA/audio rimossi da MediaWiki
 * - separa il lead (sezione introduttiva) dalle sezioni biografiche successive
 * - elimina sempre frasi mozze, elenchi puntati non discorsivi e paragrafi che terminano con `:`.
 */
fun extractWikipediaIntroText(fullExtract: String): String {
    val cleanedInput = cleanWikipediaPlainText(fullExtract)
    val lines = cleanedInput.lines()
    val stopHeadingPrefixes = listOf(
        "discografia", "discography", "selected discography",
        "videografia", "videography", "filmografia", "filmography",
        "programmi televisivi", "television", "teatro", "opere", "works",
        "tour", "tournée", "concerti",
        "note", "notes", "references", "bibliografia", "bibliography",
        "voci correlate", "see also", "altri progetti", "collegamenti esterni", "external links",
        "premi", "riconoscimenti", "awards", "onorificenze", "honours", "honors",
        "formazione", "componenti", "band members", "membri", "members", "personnel"
    )

    val leadLines = mutableListOf<String>()
    val bodyLines = mutableListOf<String>()
    var inBody = false

    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.startsWith("==")) {
            val headingTitle = trimmed.trim('=', ' ').lowercase(Locale.ROOT)
            val shouldStop = stopHeadingPrefixes.any { prefix ->
                headingTitle == prefix || headingTitle.startsWith("$prefix ")
            }
            if (shouldStop) {
                break
            }
            inBody = true
            if (bodyLines.isNotEmpty() && bodyLines.last().isNotBlank()) {
                bodyLines.add("")
            }
            continue
        }
        // Evita di incorporare righe di elenchi puntati/cronologie discografiche (es. "* 2019 – Persona")
        if (inBody && (trimmed.startsWith("* ") || trimmed.startsWith("• ") || Regex("""^\d{4}\s*[-–—]\s+.*""").matches(trimmed))) {
            continue
        }
        val target = if (inBody) bodyLines else leadLines
        if (trimmed.isNotBlank() || target.lastOrNull()?.isNotBlank() == true) {
            target.add(trimmed)
        }
    }

    val cleanLead = sanitizeParagraphsToCompleteConcepts(
        leadLines.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
    )
    val cleanBody = sanitizeParagraphsToCompleteConcepts(
        bodyLines.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
    )

    if (cleanLead.isBlank()) return cleanBody
    if (cleanBody.isBlank()) return cleanLead

    // Unisci il lead ai paragrafi completi della sezione biografica fino a ~2200 caratteri,
    // evitando di trascinare sezioni troncate o concetti a metà.
    val combined = StringBuilder(cleanLead)
    val bodyParagraphs = cleanBody.split(Regex("""\r?\n\s*\r?\n"""))
        .map { it.trim() }
        .filter { it.isNotBlank() && !it.endsWith(":") }

    for (para in bodyParagraphs) {
        if (combined.length + 2 + para.length <= 2200 || combined.length < 260) {
            combined.append("\n\n").append(para)
        } else {
            break
        }
    }
    return sanitizeParagraphsToCompleteConcepts(combined.toString())
}
