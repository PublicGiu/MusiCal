package com.example.musicplayer.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.example.musicplayer.data.tagger.sanitizer.QuerySanitizer
import java.util.concurrent.ConcurrentHashMap

private val EXCLUDED_PATH_SUBSTRINGS = listOf(
    "org.thoughtcrime.securesms",
    "com.viber",
    "com.discord",
    "com.instagram",
    "com.facebook.orca",
    "com.facebook.katana",
    "com.snapchat",
    "com.zhiliaoapp.musically",
    "com.ss.android.ugc",
    "com.lemon.lvoverseas",
    "com.camerasideas.instashot",
    "net.zedge.android",
    "com.skype",
    "com.tencent.mm",
    "micromsg",
    "truecaller",
    "cubeacr",
    "boldbeast",
    "whatsapp voice",
    "whatsapp video",
    "whatsapp animated",
    "whatsapp stickers",
    "whatsapp/.statuses",
    "whatsapp/media/.statuses",
    "telegram voice",
    "telegram video",
    "voice record",
    "voicerecord",
    "voice_record",
    "voicememo",
    "voice memo",
    "voice_memo",
    "voice-memo",
    "voicenote",
    "voice note",
    "voice_note",
    "voice-note",
    "note vocali",
    "nota vocale",
    "memo vocali",
    "memo vocale",
    "messaggi vocali",
    "registrazioni vocali",
    "registrazione vocale",
    "callrecording",
    "call recording",
    "call_recording",
    "call_rec",
    "callrecord",
    "phonerecord",
    "phone_record",
    "phone record",
    "sound_recorder",
    "soundrecorder",
    "audiorecorder",
    "audio_recorder",
    "dictaphone",
    "dittafono",
    "screenrecord",
    "screen_record",
    "screen-record",
    "screen recorder",
    "xrecorder",
    "azrecorder",
    "mobizen",
    "miui/ringtone",
    "samsung/ringtone",
    "/.trashed",
    "/.statuses",
    "/.cache",
    "/cache/",
    "/temp/",
    "/tmp/"
)

private val EXCLUDED_ROOT_PREFIXES = listOf(
    "android/data/",
    "android/obb/",
    "dcim/",
    "pictures/",
    "movies/"
)

private val EXCLUDED_EXACT_SEGMENTS_EVERYWHERE = setOf(
    "recordings",
    "registrazioni",
    "registrazione",
    "recorder",
    "registratore",
    "voicerecorder",
    "soundrecorder",
    "screenrecorder",
    "ringtones",
    "suonerie",
    "notifications",
    "notifiche",
    "alarms",
    "sveglie",
    "allarmi",
    "podcasts",
    "podcast",
    "audiobooks",
    "audiolibri",
    "chiamate",
    "voicememos",
    "statuses",
    "tiktok",
    "snapchat",
    "capcut",
    "inshot",
    "youcut",
    "kinemaster",
    "zedge",
    "audiko",
    "mobcup",
    "soundboard",
    "cache",
    "temp",
    "tmp"
)

private val MESSAGING_MEDIA_INDICATORS = listOf(
    "com.whatsapp",
    "whatsapp audio",
    "org.telegram",
    "telegram audio",
    "telegram documents"
)

private val MESSAGING_EXACT_SEGMENTS = setOf(
    "whatsapp",
    "telegram"
)

private val EXCLUDED_CHAT_SEGMENTS_OUTSIDE_MUSIC = setOf(
    "viber",
    "signal",
    "messenger",
    "instagram",
    "wechat",
    "discord",
    "skype"
)

private val RECORDING_EXCLUDED_EXTENSIONS = setOf(".amr", ".3gp", ".3ga", ".awb", ".qcp", ".spx")
private val MUSIC_SAFE_MESSAGING_EXTENSIONS = listOf(".mp3", ".flac", ".m4a", ".wav", ".aac", ".ogg")

private val RECORDING_ROOT_SEGMENT_REGEX = Regex(
    """^(?:music/)?(?:sounds|record|calls|voice|memo|audio\s*notes?)(?:/|$)""",
    RegexOption.IGNORE_CASE
)

private val SYNTHETIC_VOICE_NOTE_PREFIXES = listOf(
    "ptt-",
    "ptt_",
    "aud-",
    "aud_",
    "vid-",
    "vid_",
    "doc-",
    "doc_",
    "stk-",
    "stk_",
    "msg_",
    "msg-",
    "tts_",
    "tts-",
    "lv_0_",
    "screen-20",
    "screen_20",
    "pxl_20",
    "rpreplay_",
    "snaptik_",
    "ssstik_",
    "tikmate_",
    "audio_",
    "rec_",
    "rec-",
    "record_",
    "record-",
    "recording_",
    "recording-",
    "audio recording",
    "voice recording",
    "screen recording",
    "recorder -",
    "registrazione vocale",
    "registrazione schermo",
    "registrazione_",
    "registrazione-",
    "nuova registrazione",
    "new recording",
    "voice_",
    "voice-",
    "voce_",
    "voce-",
    "memo_",
    "memo-",
    "call_",
    "call-",
    "call@",
    "chiamata_",
    "chiamata-",
    "audiorecord",
    "soundrecord",
    "dictaphone",
    "dittafono"
)

// Richiede obbligatoriamente un numero dopo parole potenzialmente musicali ("Voce", "Voice", "Audio", "Call", "Memo")
// per non escludere canzoni reali come "Madame - Voce" o "LSD - Audio".
private val NUMBERED_RECORDING_NAME_REGEX = Regex(
    """^(?:(?:voice|voce|rec|record|recording|registrazione|memo|audio|call|chiamata|standard|interview|intervista|clip|sound)[\s_#-]+\d+(?:[\s_#-].*)?|(?:registrazione\s+vocale|memo\s+vocale|nota\s+vocale|nuova\s+registrazione|new\s+recording|voice\s+recording|audio\s+recording)(?:[\s_#-]*\d+(?:[\s_#-].*)?)?|(?:voice|voce|rec|record|recording|audio|call)\d{2,})$""",
    RegexOption.IGNORE_CASE
)

private val UI_SFX_NAME_REGEX = Regex(
    """^(?:ringtone|notification|alarm|suoneria|notifica|sveglia|camera_click|shutter|screenshot|lock|unlock|keypress|charging|low_battery|beep|ding|chime|sfx|sound_effect)(?:[\s_#-]*\d+)?$""",
    RegexOption.IGNORE_CASE
)

private val TIMESTAMP_RECORDING_NAME_REGEX = Regex(
    """^(?:@(?:rec|call)?[\s_-]*)?(?:\d{4}[-_.]?\d{2}[-_.]?\d{2}|\d{2}[-_.]\d{2}[-_.]\d{4})(?:[\s_@.-]+\d{2}[-_.]?\d{2}(?:[-_.]?\d{2})?)?(?:[\s_-]*\d*)?$""",
    RegexOption.IGNORE_CASE
)

private val PURE_EPOCH_OR_UUID_NAME_REGEX = Regex(
    """^(?:\d{10,17}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$""",
    RegexOption.IGNORE_CASE
)

private val DAY_TIME_RECORDING_NAME_REGEX = Regex(
    """^(?:luned[ìi]|marted[ìi]|mercoled[ìi]|gioved[ìi]|venerd[ìi]|sabato|domenica|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\s+(?:alle|at)\s+\d{1,2}[-.:]\d{2}(?:[-.:]\d{2})?(?:\s*\(\d+\))?$""",
    RegexOption.IGNORE_CASE
)

private val WHATSAPP_WA_ID_REGEX = Regex(
    """(?:^(?:ptt|aud|vid|doc|stk|vn|wa)[_-]?\d{4,}|[-_]wa\d{4,})""",
    RegexOption.IGNORE_CASE
)

private val LONG_NON_MUSIC_SPEECH_REGEX = Regex(
    """(?i)\b(lezione|lecture|seminario|conferenza|riunione|meeting|intervista|interview|registrazione|recording|voice\s*memo|nota\s*vocale|podcast|audiobook|audiolibro)\b"""
)

private val RECORDER_METADATA_NAMES = setOf(
    "voice recorder",
    "sound recorder",
    "google recorder",
    "samsung voice recorder",
    "xiaomirecorder",
    "miui sound recorder",
    "easy voice recorder",
    "smart recorder",
    "recorder",
    "registratore",
    "registratore vocale",
    "call recorder",
    "voice memos",
    "voice memo",
    "memo vocali",
    "recordings",
    "registrazioni",
    "ringtones",
    "notifications",
    "alarms",
    "suonerie",
    "notifiche",
    "sounds",
    "acr",
    "cube acr"
)

private fun isExcludedIntelligentPath(lowerPath: String): Boolean {
    if (lowerPath.isEmpty()) return false
    val cleanPath = lowerPath.trimStart('/')
    if (EXCLUDED_ROOT_PREFIXES.any { cleanPath.startsWith(it) }) return true
    if (EXCLUDED_PATH_SUBSTRINGS.any { lowerPath.contains(it) }) return true

    val segments = cleanPath.split('/').filter { it.isNotBlank() }
    if (segments.isEmpty()) return false
    if (segments.any { it in EXCLUDED_EXACT_SEGMENTS_EVERYWHERE }) return true

    val isInsideMusicRoot = segments.first() == "music"
    if (!isInsideMusicRoot && segments.any { it in EXCLUDED_CHAT_SEGMENTS_OUTSIDE_MUSIC }) {
        return true
    }
    return false
}

private fun isMessagingMediaPath(lowerPath: String): Boolean {
    if (lowerPath.isEmpty()) return false
    if (MESSAGING_MEDIA_INDICATORS.any { lowerPath.contains(it) }) return true
    val segments = lowerPath.trimStart('/').split('/').filter { it.isNotBlank() }
    return segments.any { it in MESSAGING_EXACT_SEGMENTS }
}

private fun isNonMusicAndroidAppMediaPath(lowerPath: String): Boolean {
    val cleanPath = lowerPath.trimStart('/')
    if (!cleanPath.startsWith("android/media/")) return false
    // Telegram e WhatsApp sono valutati separatamente tramite isMessagingMediaPath
    return !isMessagingMediaPath(cleanPath)
}

private fun stripAudioExtension(fileName: String): String {
    val dotIdx = fileName.lastIndexOf('.')
    return if (dotIdx > 0) fileName.substring(0, dotIdx) else fileName
}

private fun matchesRecordingNamePattern(baseName: String, title: String): Boolean {
    val candidates = listOf(baseName.trim(), title.trim()).filter { it.isNotBlank() }
    return candidates.any { value ->
        val lower = value.lowercase(java.util.Locale.ROOT)
        SYNTHETIC_VOICE_NOTE_PREFIXES.any { lower.startsWith(it) } ||
            NUMBERED_RECORDING_NAME_REGEX.matches(lower) ||
            TIMESTAMP_RECORDING_NAME_REGEX.matches(lower) ||
            PURE_EPOCH_OR_UUID_NAME_REGEX.matches(lower) ||
            DAY_TIME_RECORDING_NAME_REGEX.matches(lower) ||
            WHATSAPP_WA_ID_REGEX.containsMatchIn(lower)
    }
}

private fun hasRecorderPlaceholderMetadata(artist: String, album: String): Boolean {
    val normArtist = artist.trim().lowercase(java.util.Locale.ROOT)
    val normAlbum = album.trim().lowercase(java.util.Locale.ROOT)
    return normArtist in RECORDER_METADATA_NAMES || normAlbum in RECORDER_METADATA_NAMES
}

private fun hasValidMusicArtist(artist: String): Boolean {
    val cleanArtist = artist.trim()
    if (cleanArtist.isBlank()) return false
    if (QuerySanitizer.isArtistUnknownOrDirty(cleanArtist)) return false
    return cleanArtist.lowercase(java.util.Locale.ROOT) !in RECORDER_METADATA_NAMES
}

private fun hasSongArtistDashTitleStructure(baseName: String, title: String): Boolean {
    val fromFile = QuerySanitizer.extractFallbackArtistAndTitle(baseName)
    if (fromFile != null && hasValidMusicArtist(fromFile.first) && fromFile.second.length >= 2) {
        return true
    }
    val fromTitle = QuerySanitizer.extractFallbackArtistAndTitle(title)
    return fromTitle != null && hasValidMusicArtist(fromTitle.first) && fromTitle.second.length >= 2
}

/**
 * Valuta se un brano audio rientra nei criteri di musica autentica per la Scansione Intelligente,
 * escludendo note vocali WhatsApp/Telegram, clip social/app, registrazioni audio, chiamate e suoni di sistema,
 * ma preservando i brani musicali reali scaricati da Telegram/Download, senza tag o di lunga durata (>20 min).
 */
fun isIntelligentMusicTrack(
    relativePath: String,
    displayName: String,
    title: String,
    artist: String,
    album: String,
    durationMs: Long,
    isSystemNonMusic: Boolean = false,
    fileSizeBytes: Long = -1L
): Boolean {
    // 0. Esclusione immediata tramite flag nativi MediaStore o file corrotti/a durata zero
    if (isSystemNonMusic || durationMs <= 0L) {
        return false
    }

    val lowerPath = relativePath.trim().replace('\\', '/').lowercase(java.util.Locale.ROOT)
    val lowerName = displayName.trim().lowercase(java.util.Locale.ROOT)
    val lowerBaseName = stripAudioExtension(lowerName)

    // 1. Esclusione file o cartelle nascoste (es. .Statuses, .trashed)
    if (lowerName.startsWith(".") || lowerPath.contains("/.")) {
        return false
    }

    // 2. Esclusione formati esclusivi di memo/registrazioni telefoniche
    if (RECORDING_EXCLUDED_EXTENSIONS.any { lowerName.endsWith(it) }) {
        return false
    }

    // 3. Esclusione percorsi indesiderati (segment-safe per non escludere album/artisti tipo Music/Signal/ o Music/The Alarms/)
    if (isExcludedIntelligentPath(lowerPath)) {
        return false
    }

    // 4. Metadati espliciti di app registratore / messaggistica
    if (hasRecorderPlaceholderMetadata(artist, album)) {
        return false
    }

    val hasAuthenticMetadata = hasAuthenticMusicMetadata(artist, album)
    val hasValidArtist = hasValidMusicArtist(artist)
    val hasArtistDashTitle = hasSongArtistDashTitleStructure(lowerBaseName, title)
    val hasStrongSongIdentity = hasAuthenticMetadata || hasValidArtist || hasArtistDashTitle

    // 4.5 Esclusione micro-file (< 24 KB, es. click UI/suoni di sistema) privi di metadati completi
    if (fileSizeBytes in 1 until 24_576L && !hasAuthenticMetadata) {
        return false
    }

    // 4.6 Cartelle Android/media/<pkg> di app social/video/suonerie: ammesse solo con metadati completi d'album
    if (isNonMusicAndroidAppMediaPath(lowerPath) && !hasAuthenticMetadata) {
        return false
    }

    val cleanLowerPath = lowerPath.trimStart('/')
    val isInsideMusicFolder = cleanLowerPath.startsWith("music/")
    val matchesRecordingName = matchesRecordingNamePattern(lowerBaseName, title)

    // 5. Gestione selettiva cartelle Telegram / WhatsApp Audio:
    // blocca sempre note vocali (.opus, PTT-, AUD-...-WA..., audio_...), ma preserva i veri brani musicali scaricati!
    if (isMessagingMediaPath(lowerPath)) {
        if (lowerName.endsWith(".opus")) return false
        if (MUSIC_SAFE_MESSAGING_EXTENSIONS.none { lowerName.endsWith(it) }) return false
        if (matchesRecordingName) return false
        if (durationMs < 30_000L) return false
        return hasStrongSongIdentity
    }

    // 6. Cartelle OEM di registrazione (Sounds/, Record/, Calls/) a radice o prive di metadati musicali autentici
    if (RECORDING_ROOT_SEGMENT_REGEX.containsMatchIn(cleanLowerPath)) {
        if (!isInsideMusicFolder || !hasAuthenticMetadata) {
            return false
        }
    }

    // 7. Pattern nome file / titolo tipici di registratori, note vocali, UUID o timestamp puri
    if (matchesRecordingName) {
        if (!isInsideMusicFolder || !hasAuthenticMetadata) {
            return false
        }
    }

    // 7.5 Effetti sonori di sistema / suonerie brevi prive di metadati
    val matchesUiSfx = UI_SFX_NAME_REGEX.matches(lowerBaseName.trim()) || UI_SFX_NAME_REGEX.matches(title.trim())
    if (matchesUiSfx && durationMs < 60_000L && !hasAuthenticMetadata) {
        return false
    }

    // 7.6 File .opus fuori da Music/ privi di identità musicale sono quasi sempre note vocali (anche > 45s)
    if (!isInsideMusicFolder && lowerName.endsWith(".opus") && !hasStrongSongIdentity) {
        return false
    }
    if (!isInsideMusicFolder && lowerName.endsWith(".ogg") && durationMs < 45_000L && !hasStrongSongIdentity) {
        return false
    }

    val hasSpeechRecordingWords = LONG_NON_MUSIC_SPEECH_REGEX.containsMatchIn(lowerBaseName) ||
        LONG_NON_MUSIC_SPEECH_REGEX.containsMatchIn(title)

    // 8. Regole per la cartella canonica "Music/": preserva anche mix/live/suite > 20 minuti,
    // escludendo solo registrazioni parlate esplicite prive di metadati o clip < 15s anonime.
    if (isInsideMusicFolder) {
        if (durationMs < 15_000L && !hasStrongSongIdentity) return false
        if (durationMs > 1_200_000L && hasSpeechRecordingWords && !hasAuthenticMetadata) return false
        return true
    }

    // 9. Fuori da Music/ (es. Download/):
    // - Clip completamente anonime sotto i 30s vengono escluse (jingle, meme, notifiche scaricate);
    //   con artista o struttura "Artista - Titolo" la soglia resta 15s (e 0s con metadati d'album completi).
    if (!hasAuthenticMetadata) {
        val minDurationOutsideMusic = if (hasStrongSongIdentity) 15_000L else 30_000L
        if (durationMs < minDurationOutsideMusic) {
            return false
        }
    }

    // 10. Tracce lunghe (> 20 min) fuori da Music/: preserva live/mix/suite se hanno un artista valido
    // o formato "Artista - Titolo" (senza parole chiave di lezioni/riunioni); esclude registrazioni anonime > 20 min.
    if (durationMs > 1_200_000L && !hasAuthenticMetadata) {
        if (!hasStrongSongIdentity || hasSpeechRecordingWords || durationMs > 7_200_000L) {
            return false
        }
    }

    return true
}

private fun hasAuthenticMusicMetadata(artist: String, album: String): Boolean {
    val cleanArtist = artist.trim()
    val cleanAlbum = album.trim()

    val validArtist = cleanArtist.isNotBlank() &&
            cleanArtist.lowercase(java.util.Locale.ROOT) !in setOf("artista sconosciuto", "unknown artist", "unknown", "<unknown>")
    val validAlbum = cleanAlbum.isNotBlank() &&
            !isGenericAlbum(cleanAlbum, artist = cleanArtist)

    return validArtist && validAlbum
}

/**
 * Interroga MediaStore.Audio.Media.EXTERNAL_CONTENT_URI per estrarre tutti i brani
 * audio presenti sul dispositivo secondo la modalità [sourceMode] e le cartelle [customFolders].
 *
 * Implementazione moderna per Android 16 (API 36).
 */
fun loadAudioFiles(
    context: Context,
    sourceMode: AudioSourceMode = AudioSourceMode.INTELLIGENT,
    customFolders: Set<String> = emptySet()
): List<AudioTrack> {
    val audioList = mutableListOf<AudioTrack>()
    val collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val albumArtBaseUri = MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI

    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.RELATIVE_PATH,
        MediaStore.Audio.Media.DATE_ADDED,
        MediaStore.Audio.Media.IS_MUSIC,
        MediaStore.Audio.Media.IS_RECORDING,
        MediaStore.Audio.Media.IS_RINGTONE,
        MediaStore.Audio.Media.IS_NOTIFICATION,
        MediaStore.Audio.Media.IS_ALARM,
        MediaStore.Audio.Media.IS_PODCAST,
        MediaStore.Audio.Media.IS_AUDIOBOOK,
        MediaStore.Audio.Media.GENRE,
        MediaStore.Audio.Media.TRACK,
        MediaStore.Audio.Media.DISC_NUMBER,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.ALBUM_ARTIST,
        MediaStore.Audio.Media.SIZE
    )

    val (selection, selectionArgs) = when (sourceMode) {
        AudioSourceMode.MUSIC_ONLY -> {
            val sel = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND (" +
                    "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? OR " +
                    "${MediaStore.Audio.Media.RELATIVE_PATH} = ?" +
                    ")"
            sel to arrayOf("Music/%", "Music/")
        }
        AudioSourceMode.CUSTOM_FOLDERS -> {
            if (customFolders.isEmpty()) {
                return emptyList()
            }
            val clauses = mutableListOf<String>()
            val args = mutableListOf<String>()
            for (folder in customFolders) {
                val cleanFolder = folder.trim().trimStart('/')
                val normalized = if (cleanFolder.endsWith('/')) cleanFolder else "$cleanFolder/"
                val escapedLikePrefix = normalized
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_")
                clauses.add("(${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? ESCAPE '\\' OR ${MediaStore.Audio.Media.RELATIVE_PATH} = ?)")
                args.add("$escapedLikePrefix%")
                args.add(normalized)
            }
            val sel = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND (${clauses.joinToString(" OR ")})"
            sel to args.toTypedArray()
        }
        AudioSourceMode.ALL -> {
            val sel = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
            sel to null
        }
        AudioSourceMode.INTELLIGENT -> {
            // Non filtriamo su IS_MUSIC != 0 fuori da Music/, perché su Android 16 diversi file musicali
            // scaricati (es. .m4a, .flac, .mp3 senza tag in Download/ o Telegram/) hanno IS_MUSIC = 0;
            // escludiamo invece a monte i flag di sistema certi e demandiamo la selezione fine a isIntelligentMusicTrack.
            val sel = "COALESCE(${MediaStore.Audio.Media.IS_RINGTONE}, 0) = 0 AND " +
                "COALESCE(${MediaStore.Audio.Media.IS_NOTIFICATION}, 0) = 0 AND " +
                "COALESCE(${MediaStore.Audio.Media.IS_ALARM}, 0) = 0 AND " +
                "COALESCE(${MediaStore.Audio.Media.IS_RECORDING}, 0) = 0"
            sel to null
        }
    }

    val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

    context.contentResolver.query(
        collectionUri,
        projection,
        selection,
        selectionArgs,
        sortOrder
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        val albumIdColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
        val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val dateAddedColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
        val genreColumn = cursor.getColumnIndex(MediaStore.Audio.Media.GENRE)
        val trackColumn = cursor.getColumnIndex(MediaStore.Audio.Media.TRACK)
        val discNumberColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DISC_NUMBER).takeIf { it >= 0 }
            ?: cursor.getColumnIndex("disc_number").takeIf { it >= 0 }
            ?: cursor.getColumnIndex("cd_track_number")
        val relativePathColumn = cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
        val displayNameColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
        val albumArtistColumn = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ARTIST).takeIf { it >= 0 }
            ?: cursor.getColumnIndex("album_artist")
        val sizeColumn = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
        val isRecordingColumn = cursor.getColumnIndex(MediaStore.Audio.Media.IS_RECORDING)
        val isRingtoneColumn = cursor.getColumnIndex(MediaStore.Audio.Media.IS_RINGTONE)
        val isNotificationColumn = cursor.getColumnIndex(MediaStore.Audio.Media.IS_NOTIFICATION)
        val isAlarmColumn = cursor.getColumnIndex(MediaStore.Audio.Media.IS_ALARM)
        val isPodcastColumn = cursor.getColumnIndex(MediaStore.Audio.Media.IS_PODCAST)
        val isAudiobookColumn = cursor.getColumnIndex(MediaStore.Audio.Media.IS_AUDIOBOOK)

        fun isFlagColumnTrue(colIdx: Int): Boolean =
            colIdx >= 0 && !cursor.isNull(colIdx) && cursor.getInt(colIdx) != 0

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idColumn)
            val rawTitle = cursor.getString(titleColumn)?.takeIf { it.isNotBlank() } ?: "Sconosciuto"
            val rawArtist = cursor.getString(artistColumn)?.takeIf { it.isNotBlank() } ?: "Artista sconosciuto"
            val duration = cursor.getLong(durationColumn)
            val albumId = cursor.getLong(albumIdColumn)
            val album = cursor.getString(albumColumn)?.takeIf { it.isNotBlank() } ?: "Album sconosciuto"
            val dateAdded = cursor.getLong(dateAddedColumn)
            val genre = if (genreColumn >= 0) cursor.getString(genreColumn)?.trim().orEmpty() else ""
            val relativePath = if (relativePathColumn >= 0) cursor.getString(relativePathColumn)?.trim().orEmpty() else ""
            val displayName = if (displayNameColumn >= 0) cursor.getString(displayNameColumn)?.trim().orEmpty() else ""
            val albumArtist = if (albumArtistColumn >= 0) cursor.getString(albumArtistColumn)?.trim().orEmpty() else ""
            val fileSizeBytes = if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) cursor.getLong(sizeColumn) else -1L
            val isInsideMusicDir = relativePath.replace('\\', '/').trimStart('/').startsWith("music/", ignoreCase = true)
            val hasCompleteTags = hasAuthenticMusicMetadata(rawArtist, album)
            val isSystemNonMusic = isFlagColumnTrue(isRecordingColumn) ||
                isFlagColumnTrue(isRingtoneColumn) ||
                isFlagColumnTrue(isNotificationColumn) ||
                isFlagColumnTrue(isAlarmColumn) ||
                ((isFlagColumnTrue(isPodcastColumn) || isFlagColumnTrue(isAudiobookColumn)) && !(isInsideMusicDir && hasCompleteTags))

            // Se i tag ID3 dell'artista sono assenti ("<unknown>", "Artista sconosciuto"), estrae automaticamente
            // Artista e Titolo da pattern chiari "Artista - Canzone" nel titolo o nel nome file.
            val (title, artist) = inferArtistAndTitleWhenUntagged(rawTitle, rawArtist, displayName)

            if (sourceMode == AudioSourceMode.INTELLIGENT &&
                !isIntelligentMusicTrack(
                    relativePath = relativePath,
                    displayName = displayName,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = duration,
                    isSystemNonMusic = isSystemNonMusic,
                    fileSizeBytes = fileSizeBytes
                )
            ) {
                continue
            }

            val contentUri = ContentUris.withAppendedId(collectionUri, id)
            val defaultAlbumArtUri = ContentUris.withAppendedId(albumArtBaseUri, albumId)
            val albumArtUri = TaggedCoverStore.getCoverUri(context, id) ?: defaultAlbumArtUri

            val rawTrack = if (trackColumn >= 0 && !cursor.isNull(trackColumn)) {
                cursor.getInt(trackColumn)
            } else {
                0
            }
            var trackNumber = if (rawTrack >= 1000) rawTrack % 1000 else rawTrack
            var discNumber = if (rawTrack >= 1000) rawTrack / 1000 else 1

            if (discNumberColumn >= 0 && !cursor.isNull(discNumberColumn)) {
                val disc = cursor.getInt(discNumberColumn)
                if (disc > 0) {
                    discNumber = disc
                }
            }
            trackNumber = trackNumber.coerceAtLeast(0)
            discNumber = discNumber.coerceAtLeast(1)

            audioList.add(
                AudioTrack(
                    id = id,
                    title = title,
                    artist = artist,
                    duration = duration,
                    uri = contentUri,
                    albumId = albumId,
                    album = album,
                    albumArtUri = albumArtUri,
                    dateAdded = dateAdded,
                    genre = genre,
                    trackNumber = trackNumber,
                    discNumber = discNumber,
                    albumArtist = albumArtist,
                    displayName = displayName,
                    relativePath = relativePath
                )
            )
        }
    }

    return audioList
}

internal fun inferArtistAndTitleWhenUntagged(
    rawTitle: String,
    rawArtist: String,
    displayName: String
): Pair<String, String> {
    if (!QuerySanitizer.isArtistUnknownOrDirty(rawArtist)) {
        return rawTitle to rawArtist
    }
    val baseDisplayName = stripAudioExtension(displayName)
    // Verifica un separatore simmetrico " - " nel titolo o nel nome file, preservando eventuali marker "(Unreleased)" nel titolo
    val sourceCandidates = listOf(rawTitle, baseDisplayName).filter { it.isNotBlank() }
    for (source in sourceCandidates) {
        val dashMatch = Regex("""\s+[-–—−]\s+""").find(source) ?: continue
        val left = QuerySanitizer.cleanArtistString(source.substring(0, dashMatch.range.first)).trim()
        val right = source.substring(dashMatch.range.last + 1).trim()
        if (left.isNotBlank() &&
            right.isNotBlank() &&
            hasValidMusicArtist(left) &&
            !matchesRecordingNamePattern(left, right) &&
            QuerySanitizer.extractFallbackArtistAndTitle("$left - $right") != null
        ) {
            return right to left
        }
    }
    return rawTitle to rawArtist
}

private val ALWAYS_GENERIC_ALBUM_NAMES = setOf(
    "album sconosciuto",
    "unknown album",
    "<unknown>",
    "download",
    "downloads",
    "telegram",
    "telegram audio",
    "telegram documents",
    "whatsapp audio",
    "mp3",
    "flac"
)

/**
 * Titoli ambigui che possono essere placeholder/cartelle generiche per file senza tag,
 * ma corrispondono anche a titoli reali di album ufficiali (es. "Sconosciuto" di Unk/Silent Bob,
 * "MUSIC" di Playboi Carti/Madonna, "Singles", "Soundtrack", "Unknown", ecc.) quando i brani
 * possiedono un `albumArtist` esplicito e valido.
 */
private val AMBIGUOUS_GENERIC_ALBUM_NAMES = setOf(
    "sconosciuto",
    "unknown",
    "music",
    "musica",
    "audio",
    "tracks",
    "brani",
    "canzoni",
    "singoli",
    "singles",
    "inediti",
    "nuove",
    "soundtrack"
)

private val VARIOUS_ARTISTS_NAMES = setOf(
    "various artists",
    "various artist",
    "artisti vari",
    "various",
    "va",
    "v/a",
    "compilation",
    "soundtrack",
    "ost"
)

const val UNRELEASED_ALBUM_TITLE = "Unreleased"

fun isUnreleasedAlbumTitle(name: String?): Boolean {
    return name?.trim()?.equals(UNRELEASED_ALBUM_TITLE, ignoreCase = true) == true
}

private val FEAT_ARTIST_REGEX = Regex(
    """(?i)(?:\s*,\s+.*|\s+(?:feat\.?|ft\.?|featuring|with|con|vs\.?|&|\+|x|/)\s+.*|\s*[\(\[]\s*(?:feat\.?|ft\.?|featuring|with|con)\s+.*)$"""
)
private val COLLAB_SEPARATORS_REGEX = Regex("""(?i)(\s*,\s*|\s+(&|x|\+|and)\s+)""")

private const val ARTIST_MEMO_CACHE_LIMIT = 4096
private val isCollabArtistMemoCache = ConcurrentHashMap<String, Boolean>(512)
private val extractCollaboratorsMemoCache = ConcurrentHashMap<String, List<String>>(256)
private val extractMainArtistMemoCache = ConcurrentHashMap<String, String>(512)

/**
 * Verifica se un nome artista rappresenta un progetto collaborativo o di coppia
 * (es. "Drake & 21 Savage", "Salmo & Noyz Narcos"), escludendo singoli artisti
 * il cui nome canonico contiene una virgola interna (es. "Tyler, The Creator").
 */
fun isCollabArtist(artistName: String?): Boolean {
    if (artistName.isNullOrBlank()) return false
    val trimmed = artistName.trim()
    isCollabArtistMemoCache[trimmed]?.let { return it }

    val computed = if (isVariousArtists(trimmed)) {
        false
    } else {
        val masked = QuerySanitizer.maskProtectedArtists(trimmed)
        COLLAB_SEPARATORS_REGEX.containsMatchIn(masked.maskedText)
    }
    if (isCollabArtistMemoCache.size >= ARTIST_MEMO_CACHE_LIMIT) {
        isCollabArtistMemoCache.clear()
    }
    isCollabArtistMemoCache[trimmed] = computed
    return computed
}

/**
 * Estrae i singoli artisti che compongono il progetto collaborativo.
 * Es: "Drake & 21 Savage" -> listOf("Drake", "21 Savage")
 * Es: "Tyler, The Creator & A$AP Rocky" -> listOf("Tyler, The Creator", "A$AP Rocky")
 */
fun extractCollaborators(artistName: String?): List<String> {
    if (artistName.isNullOrBlank()) return emptyList()
    val trimmed = artistName.trim()
    extractCollaboratorsMemoCache[trimmed]?.let { return it }

    val masked = QuerySanitizer.maskProtectedArtists(trimmed)
    val parts = masked.maskedText.split(COLLAB_SEPARATORS_REGEX)
    val computed = parts.map { masked.unmask(it).trim() }.filter { it.isNotBlank() }
    if (extractCollaboratorsMemoCache.size >= ARTIST_MEMO_CACHE_LIMIT) {
        extractCollaboratorsMemoCache.clear()
    }
    extractCollaboratorsMemoCache[trimmed] = computed
    return computed
}

/**
 * Verifica se un artista solista è uno dei partner in un progetto collaborativo.
 * Es: isPartnerInCollab("Drake", "Drake & 21 Savage") -> true
 */
fun isPartnerInCollab(soloArtist: String?, collabArtist: String?): Boolean {
    if (soloArtist.isNullOrBlank() || collabArtist.isNullOrBlank()) return false
    val cleanSolo = soloArtist.trim()
    val partners = extractCollaborators(collabArtist)
    return partners.any { it.equals(cleanSolo, ignoreCase = true) }
}

/**
 * Verifica se una stringa di album è generica o assente.
 * Titoli ambigui come "Sconosciuto", "Unknown", "Music", "Singles", "Soundtrack", ecc.
 * sono trattati come generici quando il file è privo di `albumArtist`, ma vengono riconosciuti
 * come album reali quando il file possiede un `albumArtist` esplicito e valido (es. salvato
 * dall'Auto-Tagger / Uniforma Album) o appartiene all'album reale "Sconosciuto" di Silent Bob.
 */
fun isGenericAlbum(
    name: String?,
    artist: String? = null,
    albumArtist: String? = null
): Boolean {
    if (name.isNullOrBlank()) return true
    val normalized = name.trim().lowercase(java.util.Locale.ROOT)
    if (normalized in ALWAYS_GENERIC_ALBUM_NAMES) return true
    if (normalized in AMBIGUOUS_GENERIC_ALBUM_NAMES) {
        val hasExplicitAlbumArtist = !albumArtist.isNullOrBlank() &&
            !isVariousArtists(albumArtist) &&
            !QuerySanitizer.isArtistUnknownOrDirty(albumArtist)
        if (hasExplicitAlbumArtist) return false
        val isSilentBobSconosciuto = normalized == "sconosciuto" &&
            artist?.let { extractMainArtist(it).equals("Silent Bob", ignoreCase = true) } == true
        return !isSilentBobSconosciuto
    }
    return false
}

/**
 * Verifica se un artista rappresenta una compilation / Artisti Vari.
 */
fun isVariousArtists(name: String?): Boolean {
    if (name.isNullOrBlank()) return false
    return name.trim().lowercase(java.util.Locale.ROOT) in VARIOUS_ARTISTS_NAMES
}

/**
 * Estrae l'artista principale rimuovendo collaborazioni ("feat.", "ft.", "&", "+", "x", ecc.),
 * preservando intatti i nomi d'arte protetti che contengono virgola (es. "Tyler, The Creator").
 */
fun extractMainArtist(artist: String?): String {
    if (artist.isNullOrBlank()) return ""
    val trimmed = artist.trim()
    extractMainArtistMemoCache[trimmed]?.let { return it }

    val masked = QuerySanitizer.maskProtectedArtists(trimmed)
    val stripped = masked.maskedText.replace(FEAT_ARTIST_REGEX, "").trim()
    val computed = masked.unmask(stripped).trim()
    if (extractMainArtistMemoCache.size >= ARTIST_MEMO_CACHE_LIMIT) {
        extractMainArtistMemoCache.clear()
    }
    extractMainArtistMemoCache[trimmed] = computed
    return computed
}

/**
 * Verifica se un brano appartiene esclusivamente a un progetto collaborativo (es. "Drake & 21 Savage").
 */
fun AudioTrack.matchesCollabArtist(collabArtistName: String): Boolean {
    val target = collabArtistName.trim()
    if (target.isBlank() || !isCollabArtist(target)) return false

    val targetPartners = extractCollaborators(target)

    if (artist.trim().equals(target, ignoreCase = true) || albumArtist.trim().equals(target, ignoreCase = true)) {
        return true
    }

    if (isCollabArtist(artist)) {
        val trackPartners = extractCollaborators(artist)
        if (trackPartners.size == targetPartners.size && trackPartners.all { tp -> targetPartners.any { it.equals(tp, ignoreCase = true) } }) {
            return true
        }
    }
    if (isCollabArtist(albumArtist)) {
        val albumPartners = extractCollaborators(albumArtist)
        if (albumPartners.size == targetPartners.size && albumPartners.all { ap -> targetPartners.any { it.equals(ap, ignoreCase = true) } }) {
            return true
        }
    }

    return false
}

/**
 * Verifica se un brano appartiene a un artista solista, ESCLUDENDO i progetti collaborativi/di coppia
 * per evitare duplicazioni nei profili singoli.
 */
fun AudioTrack.matchesSoloArtist(soloArtistName: String): Boolean {
    val target = soloArtistName.trim()
    if (target.isBlank()) return false

    // Se la traccia appartiene esplicitamente a un progetto di coppia in cui questo artista è partner,
    // la escludiamo dal profilo solista (sarà visibile nel profilo di coppia dedicato).
    if (isCollabArtist(artist) && isPartnerInCollab(target, artist)) {
        return false
    }
    if (isCollabArtist(albumArtist) && isPartnerInCollab(target, albumArtist)) {
        return false
    }

    val mainArtist = extractMainArtist(artist)
    val mainAlbumArtist = extractMainArtist(albumArtist)

    if (artist.trim().equals(target, ignoreCase = true) ||
        albumArtist.trim().equals(target, ignoreCase = true) ||
        (mainArtist.isNotBlank() && mainArtist.equals(target, ignoreCase = true)) ||
        (mainAlbumArtist.isNotBlank() && mainAlbumArtist.equals(target, ignoreCase = true))
    ) {
        return true
    }

    // Se i tag ID3 dell'artista sono sconosciuti, controlla l'artista ricavabile da "Artista - Titolo" o cartella Unreleased
    if (QuerySanitizer.isArtistUnknownOrDirty(artist) && QuerySanitizer.isArtistUnknownOrDirty(albumArtist)) {
        val fallbackFromTitle = QuerySanitizer.extractFallbackArtistAndTitle(title)?.first?.let { extractMainArtist(it) }
        if (!fallbackFromTitle.isNullOrBlank() && fallbackFromTitle.equals(target, ignoreCase = true)) return true
        val fallbackFromFile = QuerySanitizer.cleanFileName(displayName).artist?.let { extractMainArtist(it) }
        if (!fallbackFromFile.isNullOrBlank() && fallbackFromFile.equals(target, ignoreCase = true)) return true
        val fallbackFromFolder = QuerySanitizer.extractUnreleasedFolderArtistHint(relativePath)?.let { extractMainArtist(it) }
        if (!fallbackFromFolder.isNullOrBlank() && fallbackFromFolder.equals(target, ignoreCase = true)) return true
    }

    return false
}

/**
 * Verifica se un brano appartiene a un determinato artista, distinguendo tra profili di coppia e solisti.
 */
fun AudioTrack.matchesArtist(artistName: String): Boolean {
    return if (isCollabArtist(artistName)) {
        matchesCollabArtist(artistName)
    } else {
        matchesSoloArtist(artistName)
    }
}

/**
 * Verifica se un album appartiene al progetto collaborativo di coppia.
 */
fun Album.matchesCollabArtist(collabArtistName: String): Boolean {
    val target = collabArtistName.trim()
    if (target.isBlank() || !isCollabArtist(target)) return false

    if (artist.trim().equals(target, ignoreCase = true)) return true
    if (isCollabArtist(artist)) {
        val albumPartners = extractCollaborators(artist)
        val targetPartners = extractCollaborators(target)
        if (albumPartners.size == targetPartners.size && albumPartners.all { ap -> targetPartners.any { it.equals(ap, ignoreCase = true) } }) {
            return true
        }
    }
    return tracks.isNotEmpty() && tracks.all { it.matchesCollabArtist(target) }
}

/**
 * Verifica se un album appartiene all'artista solista, ESCLUDENDO gli album collaborativi di coppia.
 */
fun Album.matchesSoloArtist(soloArtistName: String): Boolean {
    val target = soloArtistName.trim()
    if (target.isBlank()) return false

    if (isCollabArtist(artist) && isPartnerInCollab(target, artist)) {
        return false
    }

    val validTracks = tracks.filter { it.matchesSoloArtist(target) }
    if (validTracks.isEmpty()) return false

    val mainAlbumArtist = extractMainArtist(artist)
    return artist.trim().equals(target, ignoreCase = true) ||
            (mainAlbumArtist.isNotBlank() && mainAlbumArtist.equals(target, ignoreCase = true))
}

/**
 * Verifica se un album appartiene a un determinato artista, distinguendo tra profili di coppia e solisti.
 */
fun Album.matchesArtist(artistName: String): Boolean {
    return if (isCollabArtist(artistName)) {
        matchesCollabArtist(artistName)
    } else {
        matchesSoloArtist(artistName)
    }
}

/**
 * Determina se un brano deve essere classificato come Unreleased e raggruppato nell'album "Unreleased"
 * del proprio artista principale:
 * 1. Il tag album del file è già "Unreleased".
 * 2. L'album attuale è generico/assente (o "Brani singoli") E il brano è registrato in [unreleasedSnapshot]
 *    (non trovato su Deezer tramite Auto-Tag o scansione batch) oppure presenta un marcatore esplicito
 *    di inedito nel titolo/nome file/cartella.
 */
fun isTrackUnreleased(
    track: AudioTrack,
    unreleasedSnapshot: UnreleasedSnapshot = UnreleasedSnapshot.EMPTY
): Boolean {
    val rawAlbum = track.album.trim()
    if (isUnreleasedAlbumTitle(rawAlbum)) return true

    if (!unreleasedSnapshot.isEmpty() && unreleasedSnapshot.matches(track)) {
        return true
    }

    val hasOfficialAlbum = !isGenericAlbum(rawAlbum, track.artist, track.albumArtist) &&
        !rawAlbum.contains("(Brani singoli)")
    if (hasOfficialAlbum) return false

    if (QuerySanitizer.hasExplicitUnreleasedMarker(track.title) ||
        QuerySanitizer.hasExplicitUnreleasedMarker(track.displayName)
    ) {
        return true
    }

    val folderSegments = track.relativePath.split('/', '\\').map { it.trim().lowercase(java.util.Locale.ROOT) }
    return folderSegments.any { it == "unreleased" || it == "leaks" }
}

/**
 * Restituisce l'`albumArtist` esplicito e coerente delle tracce dell'album (se presente e univoco),
 * escludendo placeholder generici e "Various Artists".
 */
internal fun Album.representativeAlbumArtist(): String? {
    val validAlbumArtists = tracks
        .map { it.albumArtist.trim() }
        .filter {
            it.isNotBlank() &&
                !isVariousArtists(it) &&
                !QuerySanitizer.isArtistUnknownOrDirty(it)
        }
    if (validAlbumArtists.isEmpty()) return null
    val distinctMain = validAlbumArtists
        .map { extractMainArtist(it).ifBlank { it }.lowercase(java.util.Locale.ROOT) }
        .distinct()
    return if (distinctMain.size == 1) validAlbumArtists.first() else null
}

/**
 * Verifica se un album raggruppa tracce eterogenee (album diversi o titolo generico)
 * che necessitano di separazione/disaggregazione.
 */
fun Album.isMixedOrGeneric(): Boolean {
    // Un album "Unreleased" di un singolo artista è una raccolta intenzionale e non un album misto anomalo
    if (isUnreleasedAlbumTitle(title)) return false

    // 1. Collezione sintetica di brani singoli
    if (title.contains("(Brani singoli)")) return true

    // 2. Tracce che presentano tag album differenti e non generici
    val distinctAlbums = tracks
        .filter { it.album.isNotBlank() && !isGenericAlbum(it.album, it.artist, it.albumArtist) }
        .map { it.album.trim().lowercase(java.util.Locale.ROOT) }
        .distinct()
    if (distinctAlbums.size > 1) return true

    // 3. Album con nome generico ("Album sconosciuto", "Downloads", ecc.), considerando l'albumArtist reale delle tracce
    val explicitAlbumArtist = representativeAlbumArtist()
    if (isGenericAlbum(title, artist = artist, albumArtist = explicitAlbumArtist)) return true

    // Se tutte le tracce condividono lo stesso titolo album non generico, l'album è unificato/ufficiale
    return false
}

/**
 * Raggruppa i brani in una lista di modelli Album con tracce associate.
 * Crea automaticamente un album "Unreleased" per singolo artista solo quando sono presenti
 * almeno un brano unreleased di quell'artista.
 */
fun groupTracksIntoAlbums(
    tracks: List<AudioTrack>,
    unreleasedSnapshot: UnreleasedSnapshot = UnreleasedSnapshot.EMPTY,
    artistPhotoUriProvider: ((String) -> Uri?)? = null
): List<Album> {
    val usedAlbumIds = mutableSetOf<Long>()
    val mainArtistCache = HashMap<String, String>()
    fun getMainArtist(artist: String?): String {
        if (artist.isNullOrBlank()) return ""
        return mainArtistCache.getOrPut(artist) { extractMainArtist(artist) }
    }
    fun isUsableArtistName(artist: String): Boolean {
        if (artist.isBlank() || QuerySanitizer.isArtistUnknownOrDirty(artist)) return false
        return artist.lowercase(java.util.Locale.ROOT) !in ALWAYS_GENERIC_ALBUM_NAMES
    }

    fun resolveUnreleasedMainArtist(track: AudioTrack): String {
        val fromOverride = unreleasedSnapshot.resolveArtistOverride(track)
            ?.takeIf { !isVariousArtists(it) && !QuerySanitizer.isArtistUnknownOrDirty(it) }
            ?.let { getMainArtist(it) }
            .orEmpty()
        if (isUsableArtistName(fromOverride)) {
            return fromOverride
        }

        val fromAlbumArtist = track.albumArtist.trim()
            .takeIf { it.isNotBlank() && !isVariousArtists(it) && !QuerySanitizer.isArtistUnknownOrDirty(it) }
            ?.let { getMainArtist(it) }
            .orEmpty()
        if (isUsableArtistName(fromAlbumArtist)) {
            return fromAlbumArtist
        }

        val fromTrackArtist = track.artist.trim()
            .takeIf { it.isNotBlank() && !isVariousArtists(it) && !QuerySanitizer.isArtistUnknownOrDirty(it) }
            ?.let { getMainArtist(it) }
            .orEmpty()
        if (isUsableArtistName(fromTrackArtist)) {
            return fromTrackArtist
        }

        val fromTitleFallback = QuerySanitizer.extractFallbackArtistAndTitle(track.title)?.first
            ?.takeIf { !isVariousArtists(it) && !QuerySanitizer.isArtistUnknownOrDirty(it) }
            ?.let { getMainArtist(it) }
            .orEmpty()
        if (isUsableArtistName(fromTitleFallback)) {
            return fromTitleFallback
        }

        val fromDisplayNameFallback = QuerySanitizer.cleanFileName(track.displayName).artist
            ?.takeIf { !isVariousArtists(it) && !QuerySanitizer.isArtistUnknownOrDirty(it) }
            ?.let { getMainArtist(it) }
            .orEmpty()
        if (isUsableArtistName(fromDisplayNameFallback)) {
            return fromDisplayNameFallback
        }

        val fromFolderHint = QuerySanitizer.extractUnreleasedFolderArtistHint(track.relativePath)
            ?.takeIf { !isVariousArtists(it) && !QuerySanitizer.isArtistUnknownOrDirty(it) }
            ?.let { getMainArtist(it) }
            .orEmpty()
        if (isUsableArtistName(fromFolderHint)) {
            return fromFolderHint
        }

        return ""
    }

    return tracks.groupBy { track ->
        val rawAlbum = track.album.trim()
        val isUnreleased = isTrackUnreleased(track, unreleasedSnapshot)

        if (isUnreleased) {
            val mainArtist = resolveUnreleasedMainArtist(track)
            if (mainArtist.isNotBlank()) {
                "unreleased:artist:${mainArtist.lowercase(java.util.Locale.ROOT)}"
            } else {
                "unreleased:unknown"
            }
        } else {
            val isGeneric = isGenericAlbum(rawAlbum, track.artist, track.albumArtist)
            if (isGeneric) {
                val mainArtist = getMainArtist(track.artist)
                if (isUsableArtistName(mainArtist)) {
                    "generic_artist:${mainArtist.lowercase(java.util.Locale.ROOT)}"
                } else {
                    "generic_single:${track.id}"
                }
            } else {
                val cleanAlbum = rawAlbum.lowercase(java.util.Locale.ROOT)
                val rawAlbumArtist = track.albumArtist.trim().ifBlank { getMainArtist(track.artist) }
                val isVa = isVariousArtists(rawAlbumArtist) || isVariousArtists(track.artist)
                if (isVa) {
                    "album:$cleanAlbum:va"
                } else {
                    "album:$cleanAlbum:artist:${rawAlbumArtist.lowercase(java.util.Locale.ROOT)}"
                }
            }
        }
    }.map { (groupKey, albumTracks) ->
        val first = albumTracks.first()
        val isUnreleasedGroup = groupKey.startsWith("unreleased:")
        val isGeneric = !isUnreleasedGroup && isGenericAlbum(first.album, first.artist, first.albumArtist)

        val albumTitle = when {
            isUnreleasedGroup -> UNRELEASED_ALBUM_TITLE
            isGeneric -> {
                val mainArtist = getMainArtist(first.artist)
                if (isUsableArtistName(mainArtist)) {
                    "$mainArtist (Brani singoli)"
                } else {
                    first.title
                }
            }
            else -> first.album
        }

        val albumArtist = when {
            isUnreleasedGroup -> {
                resolveUnreleasedMainArtist(first).ifBlank {
                    getMainArtist(first.artist).ifBlank { first.artist }
                }
            }
            isGeneric -> {
                getMainArtist(first.artist).ifBlank { first.artist }
            }
            else -> {
                val rawAlbumArtist = first.albumArtist.trim().ifBlank { getMainArtist(first.artist) }
                if (isVariousArtists(rawAlbumArtist)) "Artisti Vari" else rawAlbumArtist.ifBlank { first.artist }
            }
        }

        // Calcolo ID univoco e stabile: per gli album sintetici "Unreleased" per-artista
        // generiamo sempre un ID deterministico basato su groupKey per evitare collisioni MediaStore
        val albumIdCandidates = albumTracks.map { it.albumId }.distinct()
        val primaryCandidate = if (!isUnreleasedGroup && albumIdCandidates.size == 1 && albumIdCandidates.first() > 0L) {
            albumIdCandidates.first()
        } else {
            null
        }

        val albumId = if (primaryCandidate != null && primaryCandidate !in usedAlbumIds) {
            usedAlbumIds.add(primaryCandidate)
            primaryCandidate
        } else {
            var syntheticId = (groupKey.hashCode().toLong() and 0x7FFFFFFF_FFFFFFFFL)
            while (syntheticId == 0L || syntheticId in usedAlbumIds) {
                syntheticId++
            }
            usedAlbumIds.add(syntheticId)
            syntheticId
        }

        val representativeArtUri = albumTracks.firstOrNull { it.albumArtUri?.scheme == "file" }?.albumArtUri
            ?: albumTracks.firstOrNull { it.albumArtUri != null }?.albumArtUri
            ?: first.albumArtUri
            ?: (if (isUnreleasedGroup && albumArtist.isNotBlank()) artistPhotoUriProvider?.invoke(albumArtist) else null)

        val sortedAlbumTracks = albumTracks.sortedWith(
            compareBy<AudioTrack> { it.discNumber }
                .thenBy { it.trackNumber }
                .thenBy { it.title }
        )

        Album(
            id = albumId,
            title = albumTitle,
            artist = albumArtist,
            albumArtUri = representativeArtUri,
            tracks = sortedAlbumTracks
        )
    }.sortedWith(
        compareBy<Album> { it.title.lowercase(java.util.Locale.ROOT) }
            .thenBy { it.artist.lowercase(java.util.Locale.ROOT) }
    )
}
