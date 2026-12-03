package com.example.musicplayer.data

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Snapshot immutabile delle tracce contrassegnate come Unreleased, utilizzate per il raggruppamento
 * automatico nell'album "Unreleased" di ciascun artista anche senza sovrascrivere i file su disco.
 */
data class UnreleasedSnapshot(
    val trackIds: Set<Long> = emptySet(),
    val normalizedPaths: Set<String> = emptySet(),
    val artistByTrackId: Map<Long, String> = emptyMap(),
    val artistByPath: Map<String, String> = emptyMap()
) {
    fun isEmpty(): Boolean = trackIds.isEmpty() && normalizedPaths.isEmpty()

    fun matches(track: AudioTrack): Boolean {
        if (track.id > 0L && track.id in trackIds) return true
        val pathKey = UnreleasedTrackStore.buildPathKey(track)
        return pathKey.isNotBlank() && pathKey in normalizedPaths
    }

    fun resolveArtistOverride(track: AudioTrack): String? {
        if (track.id > 0L) {
            artistByTrackId[track.id]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val pathKey = UnreleasedTrackStore.buildPathKey(track)
        if (pathKey.isNotBlank()) {
            artistByPath[pathKey]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    companion object {
        val EMPTY = UnreleasedSnapshot()
    }
}

/**
 * Archivio persistente locale e thread-safe dei brani rilevati o confermati come "Unreleased"
 * (es. non trovati su Deezer tramite Auto-Tag o durante la scansione batch dalle Impostazioni).
 */
object UnreleasedTrackStore {

    private const val PREFS_NAME = "unreleased_tracks_prefs"
    private const val KEY_TRACK_IDS = "track_ids"
    private const val KEY_TRACK_PATHS = "track_paths"
    private const val KEY_ARTIST_BY_ID_JSON = "artist_by_id_json"
    private const val KEY_ARTIST_BY_PATH_JSON = "artist_by_path_json"

    private val trackIdsCache = ConcurrentHashMap.newKeySet<Long>()
    private val trackPathsCache = ConcurrentHashMap.newKeySet<String>()
    private val artistByIdCache = ConcurrentHashMap<Long, String>()
    private val artistByPathCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var isInitialized = false

    private fun ensureInitialized(context: Context) {
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            try {
                val appContext = context.applicationContext ?: context
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val storedIds = prefs.getStringSet(KEY_TRACK_IDS, emptySet()).orEmpty()
                val storedPaths = prefs.getStringSet(KEY_TRACK_PATHS, emptySet()).orEmpty()
                storedIds.mapNotNull { it.toLongOrNull() }.forEach { trackIdsCache.add(it) }
                storedPaths.filter { it.isNotBlank() }.forEach { trackPathsCache.add(it) }

                val byIdRaw = prefs.getString(KEY_ARTIST_BY_ID_JSON, null)
                if (!byIdRaw.isNullOrBlank()) {
                    val obj = JSONObject(byIdRaw)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val id = k.toLongOrNull() ?: continue
                        val artist = obj.optString(k, "").trim()
                        if (artist.isNotBlank()) artistByIdCache[id] = artist
                    }
                }
                val byPathRaw = prefs.getString(KEY_ARTIST_BY_PATH_JSON, null)
                if (!byPathRaw.isNullOrBlank()) {
                    val obj = JSONObject(byPathRaw)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val artist = obj.optString(k, "").trim()
                        if (k.isNotBlank() && artist.isNotBlank()) artistByPathCache[k] = artist
                    }
                }
            } catch (_: Exception) {
            } finally {
                isInitialized = true
            }
        }
    }

    fun buildPathKey(track: AudioTrack): String {
        val display = track.displayName.trim()
        if (display.isBlank()) return ""
        val rel = track.relativePath.trim().replace('\\', '/').trim('/')
        return if (rel.isNotBlank()) {
            "$rel/$display".lowercase(Locale.ROOT)
        } else {
            display.lowercase(Locale.ROOT)
        }
    }

    fun getSnapshot(context: Context): UnreleasedSnapshot {
        ensureInitialized(context)
        return UnreleasedSnapshot(
            trackIds = trackIdsCache.toSet(),
            normalizedPaths = trackPathsCache.toSet(),
            artistByTrackId = artistByIdCache.toMap(),
            artistByPath = artistByPathCache.toMap()
        )
    }

    fun isMarkedUnreleased(context: Context, track: AudioTrack): Boolean {
        ensureInitialized(context)
        if (track.id > 0L && trackIdsCache.contains(track.id)) return true
        val pathKey = buildPathKey(track)
        return pathKey.isNotBlank() && trackPathsCache.contains(pathKey)
    }

    fun markUnreleased(
        context: Context,
        tracks: Collection<AudioTrack>,
        resolvedArtistsById: Map<Long, String> = emptyMap()
    ) {
        if (tracks.isEmpty()) return
        ensureInitialized(context)
        synchronized(this) {
            var changed = false
            for (track in tracks) {
                if (track.id > 0L && trackIdsCache.add(track.id)) {
                    changed = true
                }
                val pathKey = buildPathKey(track)
                if (pathKey.isNotBlank() && trackPathsCache.add(pathKey)) {
                    changed = true
                }
                val resolvedArtist = resolvedArtistsById[track.id]?.trim().orEmpty()
                if (resolvedArtist.isNotBlank()) {
                    if (track.id > 0L && artistByIdCache.put(track.id, resolvedArtist) != resolvedArtist) {
                        changed = true
                    }
                    if (pathKey.isNotBlank() && artistByPathCache.put(pathKey, resolvedArtist) != resolvedArtist) {
                        changed = true
                    }
                }
            }
            if (changed) {
                persistLocked(context)
            }
        }
    }

    fun unmarkUnreleased(context: Context, tracks: Collection<AudioTrack>) {
        if (tracks.isEmpty()) return
        ensureInitialized(context)
        synchronized(this) {
            var changed = false
            for (track in tracks) {
                if (track.id > 0L && trackIdsCache.remove(track.id)) {
                    changed = true
                }
                if (track.id > 0L && artistByIdCache.remove(track.id) != null) {
                    changed = true
                }
                val pathKey = buildPathKey(track)
                if (pathKey.isNotBlank() && trackPathsCache.remove(pathKey)) {
                    changed = true
                }
                if (pathKey.isNotBlank() && artistByPathCache.remove(pathKey) != null) {
                    changed = true
                }
            }
            if (changed) {
                persistLocked(context)
            }
        }
    }

    fun removeDeletedTracks(context: Context, tracks: Collection<AudioTrack>) {
        unmarkUnreleased(context, tracks)
    }

    private fun persistLocked(context: Context) {
        try {
            val appContext = context.applicationContext ?: context
            val byIdJson = JSONObject().apply {
                artistByIdCache.forEach { (id, artist) -> put(id.toString(), artist) }
            }.toString()
            val byPathJson = JSONObject().apply {
                artistByPathCache.forEach { (path, artist) -> put(path, artist) }
            }.toString()
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putStringSet(KEY_TRACK_IDS, trackIdsCache.map { it.toString() }.toSet())
                .putStringSet(KEY_TRACK_PATHS, trackPathsCache.toSet())
                .putString(KEY_ARTIST_BY_ID_JSON, byIdJson)
                .putString(KEY_ARTIST_BY_PATH_JSON, byPathJson)
                .apply()
        } catch (_: Exception) {
        }
    }
}
