package com.example.musicplayer.data.tagger.writer

import android.app.Activity
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.core.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import com.example.musicplayer.data.Album
import com.example.musicplayer.data.AudioTrack
import com.example.musicplayer.data.TaggedCoverStore
import com.example.musicplayer.data.writeBytesSafely
import com.example.musicplayer.data.tagger.model.EnrichedMetadata
import com.example.musicplayer.data.tagger.repository.EnricherOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Gestisce la pipeline di scrittura su disco nel rispetto delle regole di Scoped Storage (Android 16).
 * Supporta operazioni singole e batch tramite MediaStore.createWriteRequest.
 */
class StorageWriteManager(private val context: Context) {

    /**
     * Risolve l'URI effettivo del brano su MediaStore, ricostruendolo da `track.id`
     * qualora `track.uri` fosse `Uri.EMPTY` (es. traccia ripristinata dal MediaController).
     */
    fun resolveEffectiveTrackUri(track: AudioTrack): Uri {
        if (track.uri != Uri.EMPTY) return track.uri
        if (track.id > 0L) {
            return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, track.id)
        }
        return track.uri
    }

    /**
     * Prepara il file temporaneo in cache applicando i nuovi tag e copertina.
     * Rileva automaticamente il formato reale dai magic bytes qualora `displayName` sia assente
     * o l'estensione non corrisponda al container interno (es. M4A/FLAC/OGG salvati come .mp3).
     */
    suspend fun prepareTrackInCache(
        track: AudioTrack,
        metadata: EnrichedMetadata,
        options: EnricherOptions
    ): File? = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            val effectiveUri = resolveEffectiveTrackUri(track)
            if (effectiveUri == Uri.EMPTY) {
                Log.e("StorageWriteManager", "prepareTrackInCache: empty URI for trackId=${track.id}")
                return@withContext null
            }

            val rawExt = track.displayName
                .takeIf { it.contains('.') }
                ?.substringAfterLast('.')
                ?.filter { it.isLetterOrDigit() }
                ?.lowercase()
                .orEmpty()
            val initialExtension = rawExt.ifBlank { "mp3" }
            val stamp = System.currentTimeMillis()
            var file = File(context.cacheDir, "tag_${track.id}_$stamp.$initialExtension")
            tempFile = file

            context.contentResolver.openInputStream(effectiveUri)?.use { input ->
                FileOutputStream(file).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: run {
                Log.e("StorageWriteManager", "prepareTrackInCache: openInputStream returned null for uri=$effectiveUri")
                file.delete()
                return@withContext null
            }

            if (file.length() == 0L) {
                Log.e("StorageWriteManager", "prepareTrackInCache: copied 0 bytes for uri=$effectiveUri")
                file.delete()
                return@withContext null
            }

            // Verifica i magic bytes per correggere eventuali estensioni mancanti o errate
            val detectedExt = detectAudioExtensionFromMagicBytes(file)
            if (detectedExt != null && detectedExt != initialExtension && detectedExt in SUPPORTED_TAGGER_EXTENSIONS) {
                val renamed = File(context.cacheDir, "tag_${track.id}_$stamp.$detectedExt")
                if (file.renameTo(renamed)) {
                    file = renamed
                    tempFile = renamed
                }
            }

            val success = AudioTagWriter.writeTags(file, metadata, options)
            if (success) {
                file
            } else {
                Log.e("StorageWriteManager", "prepareTrackInCache: AudioTagWriter.writeTags failed for ${file.name}")
                file.delete()
                null
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            tempFile?.delete()
            throw e
        } catch (e: Exception) {
            Log.e("StorageWriteManager", "prepareTrackInCache: unexpected error for trackId=${track.id}", e)
            tempFile?.delete()
            e.printStackTrace()
            null
        }
    }

    companion object {
        private val SUPPORTED_TAGGER_EXTENSIONS = setOf("mp3", "flac", "m4a", "ogg", "wav")

        /**
         * Identifica il container audio reale dai primi byte del file (magic bytes),
         * indipendentemente dall'estensione del nome file.
         */
        internal fun detectAudioExtensionFromMagicBytes(file: File): String? {
            return try {
                val header = ByteArray(64)
                val read = FileInputStream(file).use { it.read(header) }
                if (read < 4) return null
                detectAudioExtensionFromHeader(header, read)
            } catch (_: Exception) {
                null
            }
        }

        internal fun detectAudioExtensionFromHeader(header: ByteArray, length: Int = header.size): String? {
            if (length < 4) return null
            // FLAC: "fLaC"
            if (header[0] == 'f'.code.toByte() &&
                header[1] == 'L'.code.toByte() &&
                header[2] == 'a'.code.toByte() &&
                header[3] == 'C'.code.toByte()
            ) {
                return "flac"
            }
            // WAV: "RIFF" ... "WAVE"
            if (length >= 12 &&
                header[0] == 'R'.code.toByte() &&
                header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() &&
                header[3] == 'F'.code.toByte() &&
                header[8] == 'W'.code.toByte() &&
                header[9] == 'A'.code.toByte() &&
                header[10] == 'V'.code.toByte() &&
                header[11] == 'E'.code.toByte()
            ) {
                return "wav"
            }
            // MP4 / M4A: bytes 4..7 == "ftyp"
            if (length >= 8 &&
                header[4] == 'f'.code.toByte() &&
                header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() &&
                header[7] == 'p'.code.toByte()
            ) {
                return "m4a"
            }
            // OGG container: "OggS" (distingue Opus non supportato da Vorbis)
            if (header[0] == 'O'.code.toByte() &&
                header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() &&
                header[3] == 'S'.code.toByte()
            ) {
                val ascii = String(header, 0, length, Charsets.ISO_8859_1)
                return if (ascii.contains("OpusHead")) "opus" else "ogg"
            }
            // MP3 con header ID3v2 ("ID3") o sync frame MPEG (0xFF 0xE0..0xFF)
            if (header[0] == 'I'.code.toByte() &&
                header[1] == 'D'.code.toByte() &&
                header[2] == '3'.code.toByte()
            ) {
                return "mp3"
            }
            if ((header[0].toInt() and 0xFF) == 0xFF && (header[1].toInt() and 0xE0) == 0xE0) {
                return "mp3"
            }
            return null
        }
    }

    /**
     * Verifica se per la lista di URI è necessaria la richiesta di autorizzazione tramite MediaStore.
     * Restituisce un IntentSender se occorre il consenso nativo di Android 16, oppure null se la scrittura è già permessa.
     */
    fun createWriteRequestIntentSender(uris: List<Uri>): IntentSender? {
        return try {
            MediaStore.createWriteRequest(context.contentResolver, uris).intentSender
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Crea un IntentSender per la richiesta di eliminazione definitiva di file tramite MediaStore (Android 16).
     */
    fun createDeleteRequestIntentSender(uris: List<Uri>): IntentSender? {
        return try {
            MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Sovrascrive il file audio originale con il file preparato in cache,
     * aggiorna il database MediaStore e salva i testi .lrc localmente.
     */
    suspend fun commitTrackWrite(
        track: AudioTrack,
        preparedFile: File,
        metadata: EnrichedMetadata,
        includeLyrics: Boolean = true,
        embedCover: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            // 0. Estrazione preventiva dell'eventuale copertina già scritta in preparedFile
            val coverToPersist = if (embedCover) {
                metadata.coverBytes?.takeIf { it.isNotEmpty() }
                    ?: AudioTagWriter.extractEmbeddedCoverBytes(preparedFile)
            } else {
                AudioTagWriter.extractEmbeddedCoverBytes(preparedFile)
            }

            // 1. Scrittura fisica sullo stream del MediaStore
            val effectiveUri = resolveEffectiveTrackUri(track)
            if (effectiveUri == Uri.EMPTY) return@withContext false
            context.contentResolver.openOutputStream(effectiveUri, "rwt")?.use { output ->
                FileInputStream(preparedFile).use { input ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
                output.flush()
            } ?: return@withContext false

            // 1.5 Persistenza nello store copertine locale solo dopo che la scrittura fisica sul file è riuscita
            if (coverToPersist != null && coverToPersist.isNotEmpty()) {
                TaggedCoverStore.saveTrackCover(context, track.id, coverToPersist)
            }

            // 2. Salvataggio locale del file .lrc (sincronizzato, semplice o flag strumentale) nella memoria privata dell'app
            if (includeLyrics) {
                when {
                    !metadata.syncedLyrics.isNullOrBlank() -> saveLyricsLocally(track.id, metadata.syncedLyrics)
                    !metadata.plainLyrics.isNullOrBlank() -> saveLyricsLocally(track.id, metadata.plainLyrics)
                    metadata.isInstrumental -> saveLyricsLocally(track.id, "[instrumental:true]\n")
                }
            }

            // 3. Notifica e attesa completamento scansione MediaScannerConnection PRIMA di contentResolver.update,
            // così che ModernMediaScanner di Android 16 rilevi il file modificato ed estragga la copertina APIC/FLAC
            // per il nuovo album_id prima che le colonne vengano allineate via ContentResolver.
            try {
                val storageManager = context.getSystemService(android.os.storage.StorageManager::class.java)
                val volumeRoot = try {
                    storageManager?.getStorageVolume(effectiveUri)?.directory
                } catch (_: Exception) {
                    null
                } ?: android.os.Environment.getExternalStorageDirectory()
                val physicalFile = if (track.relativePath.isNotBlank() && track.displayName.isNotBlank()) {
                    File(File(volumeRoot, track.relativePath), track.displayName)
                } else null

                if (physicalFile != null && physicalFile.exists()) {
                    try {
                        physicalFile.setLastModified(System.currentTimeMillis() + 1000L)
                    } catch (_: Exception) {}
                    val targetPath = physicalFile.absolutePath
                    withTimeoutOrNull(3000L) {
                        suspendCancellableCoroutine<Unit> { continuation ->
                            MediaScannerConnection.scanFile(
                                context,
                                arrayOf(targetPath),
                                null
                            ) { _, _ ->
                                if (continuation.isActive) {
                                    continuation.resume(Unit)
                                }
                            }
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {}

            // 4. Aggiornamento esplicito delle colonne nel database MediaStore
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.TITLE, metadata.title)
                    put(MediaStore.Audio.Media.ARTIST, metadata.artist)
                    put(MediaStore.Audio.Media.ALBUM, metadata.album)
                    put(MediaStore.Audio.Media.ALBUM_ARTIST, metadata.albumArtist)
                    val mediaStoreTrack = if ((metadata.discNumber ?: 1) > 1 && (metadata.trackNumber ?: 0) > 0) {
                        (metadata.discNumber!! * 1000) + metadata.trackNumber!!
                    } else {
                        metadata.trackNumber
                    }
                    mediaStoreTrack?.let { put(MediaStore.Audio.Media.TRACK, it) }
                    metadata.discNumber?.let { put(MediaStore.Audio.Media.DISC_NUMBER, it) }
                    metadata.releaseYear?.let { put(MediaStore.Audio.Media.YEAR, it) }
                }
                context.contentResolver.update(effectiveUri, values, null, null)
            } catch (_: Exception) {
                // Se l'aggiornamento diretto dei campi DB non è supportato da qualche colonna, si affida al MediaScanner
            }

            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            preparedFile.delete()
        }
    }

    /**
     * Estrae la copertina preesistente di un album leggendo i frame embedded dei brani o l'URI di copertina corrente.
     * Eseguito sempre su Dispatchers.IO per evitare blocchi sul Main Thread.
     */
    suspend fun extractExistingAlbumCoverBytes(album: Album): ByteArray? = withContext(Dispatchers.IO) {
        for (track in album.tracks) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, track.uri)
                val embedded = retriever.embeddedPicture
                if (embedded != null && embedded.isNotEmpty()) {
                    return@withContext embedded
                }
            } catch (_: Exception) {
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {}
            }
        }
        val artUri = album.albumArtUri ?: return@withContext null
        try {
            context.contentResolver.openInputStream(artUri)?.use { input ->
                val bytes = input.readBytes()
                bytes.takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Rimuove eventuali file temporanei `tag_*` rimasti orfani in cacheDir (es. dopo kill processo).
     */
    fun cleanupStaleTempFiles(maxAgeMs: Long = 60 * 60 * 1000L) {
        try {
            val cutoff = System.currentTimeMillis() - maxAgeMs
            context.cacheDir.listFiles { file ->
                file.isFile && file.name.startsWith("tag_") && file.lastModified() < cutoff
            }?.forEach { it.delete() }
        } catch (_: Exception) {}
    }

    /**
     * Memorizza in modo atomico i testi sincronizzati (.lrc) o semplici nella directory filesDir/lyrics/
     */
    fun saveLyricsLocally(trackId: Long, lyricsContent: String) {
        try {
            val lyricsDir = File(context.filesDir, "lyrics").apply { mkdirs() }
            val lrcFile = File(lyricsDir, "$trackId.lrc")
            val atomicFile = AtomicFile(lrcFile)
            atomicFile.writeBytesSafely(lrcFile, lyricsContent.toByteArray(Charsets.UTF_8), "StorageWriteManager")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Recupera il testo sincronizzato salvato localmente per una traccia (se presente).
     */
    fun loadLocalLyrics(trackId: Long): String? {
        return try {
            val lrcFile = File(context.filesDir, "lyrics/$trackId.lrc")
            if (lrcFile.exists() && lrcFile.length() > 0) {
                lrcFile.readText()
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Converte e ridimensiona un'immagine selezionata da URI a un array di byte JPEG di alta qualità (max 1200x1200).
 * Ottimizzato per l'incorporamento pulito nei tag ID3/Vorbis senza eccedere i limiti di memoria.
 */
fun loadResizedJpegBytesFromUri(context: Context, uri: Uri, maxDimension: Int = 1200): ByteArray? {
    return try {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { s ->
                val exif = ExifInterface(s)
                exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        }
        if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) return null

        var inSampleSize = 1
        if (boundsOptions.outWidth > maxDimension || boundsOptions.outHeight > maxDimension) {
            val halfWidth = boundsOptions.outWidth / 2
            val halfHeight = boundsOptions.outHeight / 2
            while ((halfWidth / inSampleSize) >= maxDimension && (halfHeight / inSampleSize) >= maxDimension) {
                inSampleSize *= 2
            }
        }

        val decodeOptions = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
        }

        context.contentResolver.openInputStream(uri)?.use { stream ->
            val original = BitmapFactory.decodeStream(stream, null, decodeOptions) ?: return null
            val matrix = android.graphics.Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                    ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        postRotate(90f)
                        postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        postRotate(270f)
                        postScale(-1f, 1f)
                    }
                }
            }
            val rotated = if (!matrix.isIdentity) {
                Bitmap.createBitmap(original, 0, 0, original.width, original.height, matrix, true).also {
                    if (it != original) original.recycle()
                }
            } else {
                original
            }

            val width = rotated.width
            val height = rotated.height
            val scaled = if (width > maxDimension || height > maxDimension) {
                val ratio = width.toFloat() / height.toFloat()
                val (newW, newH) = if (ratio > 1f) {
                    maxDimension to (maxDimension / ratio).toInt()
                } else {
                    (maxDimension * ratio).toInt() to maxDimension
                }
                Bitmap.createScaledBitmap(rotated, newW.coerceAtLeast(1), newH.coerceAtLeast(1), true).also {
                    if (it != rotated) rotated.recycle()
                }
            } else {
                rotated
            }

            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 92, baos)
            scaled.recycle()
            baos.toByteArray()
        }
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }
}
