package com.example.musicplayer.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import com.example.musicplayer.data.AudioTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream

/**
 * Snapshot leggero dello stato di riproduzione visualizzato dal widget Home Screen.
 */
data class MusicWidgetState(
    val trackId: Long = -1L,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val hasCover: Boolean = false,
    val coverVersion: Long = 0L
) {
    val hasTrack: Boolean
        get() = trackId > 0L || title.isNotBlank()
}

/**
 * Fascia dimensionale responsive del widget (calcolata con SizeMode.Exact).
 */
enum class WidgetSizeTier {
    COMPACT,  // 4x1 (height < 110dp)
    MEDIUM,   // 4x2 (110dp <= height < 180dp)
    EXPANDED  // 4x3+ (height >= 180dp)
}

/**
 * Determina il layout responsive ottimale in base alle dimensioni correnti del widget.
 */
internal fun resolveWidgetSizeTier(widthDp: Float, heightDp: Float): WidgetSizeTier {
    return when {
        heightDp >= 180f -> WidgetSizeTier.EXPANDED
        heightDp >= 110f -> WidgetSizeTier.MEDIUM
        else -> WidgetSizeTier.COMPACT
    }
}

/**
 * Calcola lo stato effettivo di riproduzione per il widget, includendo il breve stato
 * di buffering con `playWhenReady = true` subito dopo un cambio traccia.
 */
internal fun resolveEffectivePlayingState(
    isPlaying: Boolean,
    playWhenReady: Boolean,
    playbackState: Int
): Boolean {
    return isPlaying || (playWhenReady && playbackState == androidx.media3.common.Player.STATE_BUFFERING)
}

/**
 * Archivio leggero e thread-safe per lo stato del widget e la miniatura copertina (192x192 JPEG)
 * salvata in `cacheDir/widget_cover.jpg` per evitare TransactionTooLargeException nei RemoteViews.
 */
object WidgetStateStore {
    private const val TAG = "WidgetStateStore"
    internal const val PREFS_NAME = "musical_widget_state"
    private const val COVER_FILE_NAME = "widget_cover.jpg"
    private const val COVER_MAX_PX = 192

    private const val KEY_TRACK_ID = "track_id"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_ALBUM = "album"
    private const val KEY_IS_PLAYING = "is_playing"
    private const val KEY_HAS_COVER = "has_cover"
    private const val KEY_COVER_VERSION = "cover_version"

    // Chiavi DataStore Preferences usate da Jetpack Glance (PreferencesGlanceStateDefinition)
    internal val GLANCE_TRACK_ID = longPreferencesKey(KEY_TRACK_ID)
    internal val GLANCE_TITLE = stringPreferencesKey(KEY_TITLE)
    internal val GLANCE_ARTIST = stringPreferencesKey(KEY_ARTIST)
    internal val GLANCE_ALBUM = stringPreferencesKey(KEY_ALBUM)
    internal val GLANCE_IS_PLAYING = booleanPreferencesKey(KEY_IS_PLAYING)
    internal val GLANCE_HAS_COVER = booleanPreferencesKey(KEY_HAS_COVER)
    internal val GLANCE_COVER_VERSION = longPreferencesKey(KEY_COVER_VERSION)
    internal val GLANCE_STATE_REVISION = longPreferencesKey("state_revision")

    private val syncMutex = Mutex()
    private val _stateFlow = MutableStateFlow(MusicWidgetState())
    val stateFlow: StateFlow<MusicWidgetState> = _stateFlow.asStateFlow()

    @Volatile
    private var isInitialized = false
    @Volatile
    private var stateRevision = 0L
    @Volatile
    private var lastSavedCoverTrackId: Long = -1L
    @Volatile
    private var lastSavedCoverArtUri: String? = null

    fun ensureInitialized(context: Context): MusicWidgetState {
        if (!isInitialized) {
            val loaded = readState(context.applicationContext ?: context)
            _stateFlow.value = loaded
            isInitialized = true
        }
        return _stateFlow.value
    }

    fun readState(context: Context): MusicWidgetState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return MusicWidgetState(
            trackId = prefs.getLong(KEY_TRACK_ID, -1L),
            title = prefs.getString(KEY_TITLE, "") ?: "",
            artist = prefs.getString(KEY_ARTIST, "") ?: "",
            album = prefs.getString(KEY_ALBUM, "") ?: "",
            isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false),
            hasCover = prefs.getBoolean(KEY_HAS_COVER, false),
            coverVersion = prefs.getLong(KEY_COVER_VERSION, 0L)
        )
    }

    fun saveState(context: Context, state: MusicWidgetState) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_TRACK_ID, state.trackId)
            .putString(KEY_TITLE, state.title)
            .putString(KEY_ARTIST, state.artist)
            .putString(KEY_ALBUM, state.album)
            .putBoolean(KEY_IS_PLAYING, state.isPlaying)
            .putBoolean(KEY_HAS_COVER, state.hasCover)
            .putLong(KEY_COVER_VERSION, state.coverVersion)
            .apply()
        isInitialized = true
        _stateFlow.value = state
    }

    internal fun writeToGlancePreferences(prefs: MutablePreferences, state: MusicWidgetState, revision: Long) {
        prefs[GLANCE_TRACK_ID] = state.trackId
        prefs[GLANCE_TITLE] = state.title
        prefs[GLANCE_ARTIST] = state.artist
        prefs[GLANCE_ALBUM] = state.album
        prefs[GLANCE_IS_PLAYING] = state.isPlaying
        prefs[GLANCE_HAS_COVER] = state.hasCover
        prefs[GLANCE_COVER_VERSION] = state.coverVersion
        prefs[GLANCE_STATE_REVISION] = revision
    }

    internal fun fromGlancePreferences(prefs: Preferences): MusicWidgetState? {
        val trackId = prefs[GLANCE_TRACK_ID] ?: return null
        return MusicWidgetState(
            trackId = trackId,
            title = prefs[GLANCE_TITLE] ?: "",
            artist = prefs[GLANCE_ARTIST] ?: "",
            album = prefs[GLANCE_ALBUM] ?: "",
            isPlaying = prefs[GLANCE_IS_PLAYING] ?: false,
            hasCover = prefs[GLANCE_HAS_COVER] ?: false,
            coverVersion = prefs[GLANCE_COVER_VERSION] ?: 0L
        )
    }

    internal fun nextMonotonicCoverVersion(previousVersion: Long, nowMs: Long = System.currentTimeMillis()): Long {
        return maxOf(previousVersion + 1L, nowMs)
    }

    fun loadCoverBitmap(context: Context): Bitmap? {
        return try {
            val file = File(context.cacheDir, COVER_FILE_NAME)
            if (!file.exists() || file.length() == 0L) return null
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Aggiorna in modo serializzato lo stato persistente, lo [stateFlow] reattivo, lo stato Glance
     * (`PreferencesGlanceStateDefinition`) e la miniatura copertina, quindi aggiorna tutti i widget.
     */
    suspend fun syncAndRefreshWidgets(
        context: Context,
        trackId: Long,
        title: String,
        artist: String,
        album: String,
        albumArtUri: Uri?,
        isPlaying: Boolean
    ) {
        val appContext = context.applicationContext ?: context
        syncMutex.withLock {
            val prev = readState(appContext)
            val artUriStr = albumArtUri?.toString()
            val coverFileMissing = prev.hasCover && !File(appContext.cacheDir, COVER_FILE_NAME).exists()
            val coverNeedsRefresh =
                (trackId != lastSavedCoverTrackId) ||
                    (artUriStr != lastSavedCoverArtUri) ||
                    coverFileMissing

            var hasCover = prev.hasCover
            var coverVersion = prev.coverVersion

            if (coverNeedsRefresh) {
                val decoded = if (albumArtUri != null) decodeSmallCover(appContext, albumArtUri) else null
                if (decoded != null) {
                    hasCover = writeCoverToCache(appContext, decoded)
                    decoded.recycle()
                } else {
                    deleteCoverFromCache(appContext)
                    hasCover = false
                }
                lastSavedCoverTrackId = trackId
                lastSavedCoverArtUri = artUriStr
                coverVersion = nextMonotonicCoverVersion(prev.coverVersion)
            }

            val next = MusicWidgetState(
                trackId = trackId,
                title = title,
                artist = artist,
                album = album,
                isPlaying = isPlaying,
                hasCover = hasCover,
                coverVersion = coverVersion
            )

            if (next != prev || !isInitialized) {
                saveState(appContext, next)
                refreshAllWidgets(appContext, next)
            }
        }
    }

    suspend fun syncFromTrack(context: Context, track: AudioTrack?, isPlaying: Boolean) {
        if (track == null) {
            val appContext = context.applicationContext ?: context
            syncMutex.withLock {
                val prev = readState(appContext)
                if (prev.isPlaying != isPlaying || !isInitialized) {
                    val next = prev.copy(isPlaying = isPlaying)
                    saveState(appContext, next)
                    refreshAllWidgets(appContext, next)
                }
            }
            return
        }
        syncAndRefreshWidgets(
            context = context,
            trackId = track.id,
            title = track.title,
            artist = track.artist,
            album = track.album,
            albumArtUri = track.albumArtUri,
            isPlaying = isPlaying
        )
    }

    suspend fun refreshAllWidgets(context: Context, state: MusicWidgetState = readState(context)) {
        val appContext = context.applicationContext ?: context
        try {
            val manager = GlanceAppWidgetManager(appContext)
            val glanceIds = manager.getGlanceIds(MusicPlayerWidget::class.java)
            if (glanceIds.isEmpty()) return

            val revision = ++stateRevision
            val widget = MusicPlayerWidget()
            for (glanceId in glanceIds) {
                updateAppWidgetState(
                    context = appContext,
                    glanceId = glanceId
                ) { prefs ->
                    writeToGlancePreferences(prefs, state, revision)
                }
                widget.update(appContext, glanceId)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Impossibile aggiornare i widget Glance: ${e.message}")
        }
    }

    private fun decodeSmallCover(context: Context, uri: Uri): Bitmap? {
        // 1. File locale diretto (es. TaggedCoverStore)
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            return decodeSampledFromFile(uri.path!!)
        }
        // 2. API moderna Android 16 ContentResolver.loadThumbnail
        try {
            val thumb = context.contentResolver.loadThumbnail(uri, Size(COVER_MAX_PX, COVER_MAX_PX), null)
            return scaleDownIfNeeded(thumb)
        } catch (_: Exception) {}

        // 3. Fallback su openInputStream con downsampling
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while ((bounds.outWidth / sampleSize) > COVER_MAX_PX * 2 ||
                (bounds.outHeight / sampleSize) > COVER_MAX_PX * 2
            ) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }?.let { scaleDownIfNeeded(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeSampledFromFile(path: String): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while ((bounds.outWidth / sampleSize) > COVER_MAX_PX * 2 ||
                (bounds.outHeight / sampleSize) > COVER_MAX_PX * 2
            ) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(path, opts)?.let { scaleDownIfNeeded(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleDownIfNeeded(source: Bitmap): Bitmap {
        val maxSide = maxOf(source.width, source.height)
        if (maxSide <= COVER_MAX_PX) return source
        val scale = COVER_MAX_PX.toFloat() / maxSide.toFloat()
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, w, h, true)
        if (scaled !== source) {
            source.recycle()
        }
        return scaled
    }

    private fun writeCoverToCache(context: Context, bitmap: Bitmap): Boolean {
        return try {
            val file = File(context.cacheDir, COVER_FILE_NAME)
            val tmp = File(context.cacheDir, "$COVER_FILE_NAME.tmp")
            FileOutputStream(tmp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                out.flush()
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            file.exists() && file.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    private fun deleteCoverFromCache(context: Context) {
        try {
            File(context.cacheDir, COVER_FILE_NAME).delete()
        } catch (_: Exception) {}
    }
}
