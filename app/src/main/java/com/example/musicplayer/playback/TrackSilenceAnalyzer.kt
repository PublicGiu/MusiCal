package com.example.musicplayer.playback

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * Analizzatore asincrono leggero dei silenzi di testa e coda di un file audio locale.
 *
 * Utilizza `MediaExtractor` + `MediaCodec` su `Dispatchers.IO` (in modo completamente
 * indipendente da ExoPlayer) per individuare:
 * - [TrackSilenceBounds.leadingSilenceEndMs]: il primo istante con suono reale a inizio brano.
 * - [TrackSilenceBounds.trailingSilenceStartMs]: l'ultimo istante con suono reale a fine brano.
 *
 * I risultati sono memorizzati in una cache LRU in memoria per evitare analisi ripetute.
 */
class TrackSilenceAnalyzer {

    private val cache = LruCache<String, TrackSilenceBounds>(MAX_CACHE_ENTRIES)
    private val failedUris: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun getCached(uri: Uri): TrackSilenceBounds? = cache.get(uri.toString())

    suspend fun analyze(context: Context, uri: Uri, durationMs: Long): TrackSilenceBounds? {
        val key = uri.toString()
        cache.get(key)?.let { return it }
        if (failedUris.contains(key)) return null
        if (durationMs < MIN_ANALYZABLE_DURATION_MS) return null

        val result = withContext(Dispatchers.IO) {
            analyzeInternal(context, uri, durationMs)
        }
        if (result != null) {
            cache.put(key, result)
        } else {
            if (failedUris.size < MAX_FAILED_ENTRIES) {
                failedUris.add(key)
            }
        }
        return result
    }

    private suspend fun analyzeInternal(
        context: Context,
        uri: Uri,
        durationMs: Long
    ): TrackSilenceBounds? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val audioTrackIndex = findAudioTrackIndex(extractor) ?: return null
            extractor.selectTrack(audioTrackIndex)

            val format = extractor.getTrackFormat(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = format.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44_100)
            var channelCount = format.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2).coerceAtLeast(1)

            val effectiveDurationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                (format.getLong(MediaFormat.KEY_DURATION) / 1000L).takeIf { it > 0L } ?: durationMs
            } else {
                durationMs
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            // Pass 1: scansione silenzio di testa (max primi 12s o metà brano)
            val leadingScanLimitMs = minOf(LEADING_SCAN_MAX_MS, effectiveDurationMs / 2L)
            val leadingEndMs = scanLeadingSilence(
                extractor = extractor,
                codec = codec,
                initialSampleRate = sampleRate,
                initialChannels = channelCount,
                limitMs = leadingScanLimitMs,
                onFormatChanged = { sr, ch ->
                    sampleRate = sr
                    channelCount = ch
                }
            )

            // Pass 2: scansione silenzio di coda (ultimi 30s; estendibile fino a 60s se completamente silenziosi)
            var trailingStartMs = scanTrailingSilenceWindow(
                extractor = extractor,
                codec = codec,
                sampleRate = sampleRate,
                channelCount = channelCount,
                windowStartMs = (effectiveDurationMs - TRAILING_SCAN_WINDOW_MS).coerceAtLeast(leadingEndMs),
                windowEndMs = effectiveDurationMs,
                onFormatChanged = { sr, ch ->
                    sampleRate = sr
                    channelCount = ch
                }
            )

            if (trailingStartMs == null && effectiveDurationMs > TRAILING_SCAN_WINDOW_MS) {
                val extendedStart = (effectiveDurationMs - TRAILING_SCAN_EXTENDED_MS).coerceAtLeast(leadingEndMs)
                val extendedEnd = (effectiveDurationMs - TRAILING_SCAN_WINDOW_MS).coerceAtLeast(extendedStart)
                if (extendedEnd > extendedStart) {
                    trailingStartMs = scanTrailingSilenceWindow(
                        extractor = extractor,
                        codec = codec,
                        sampleRate = sampleRate,
                        channelCount = channelCount,
                        windowStartMs = extendedStart,
                        windowEndMs = extendedEnd,
                        onFormatChanged = { sr, ch ->
                            sampleRate = sr
                            channelCount = ch
                        }
                    )
                }
            }

            val finalTrailingStartMs = trailingStartMs
                ?.let { (it + TRAILING_SAFETY_MARGIN_MS).coerceIn(leadingEndMs, effectiveDurationMs) }
                ?: effectiveDurationMs

            return TrackSilenceBounds(
                leadingSilenceEndMs = leadingEndMs.coerceIn(0L, finalTrailingStartMs),
                trailingSilenceStartMs = finalTrailingStartMs
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {}
            try {
                codec?.release()
            } catch (_: Exception) {}
            try {
                extractor.release()
            } catch (_: Exception) {}
        }
    }

    private suspend fun scanLeadingSilence(
        extractor: MediaExtractor,
        codec: MediaCodec,
        initialSampleRate: Int,
        initialChannels: Int,
        limitMs: Long,
        onFormatChanged: (Int, Int) -> Unit
    ): Long {
        extractor.seekTo(0L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        val bufferInfo = MediaCodec.BufferInfo()
        var inputDone = false
        var sampleRate = initialSampleRate
        var channels = initialChannels

        while (true) {
            coroutineContext.ensureActive()

            if (!inputDone) {
                val inputIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inputIndex >= 0) {
                    val inputBuffer = codec.getInputBuffer(inputIndex)
                    val sampleSize = if (inputBuffer != null) extractor.readSampleData(inputBuffer, 0) else -1
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                        codec.queueInputBuffer(inputIndex, 0, sampleSize, ptsUs, 0)
                        extractor.advance()
                    }
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
            when {
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val outFormat = codec.outputFormat
                    sampleRate = outFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                    channels = outFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels).coerceAtLeast(1)
                    onFormatChanged(sampleRate, channels)
                }
                outputIndex >= 0 -> {
                    val ptsMs = bufferInfo.presentationTimeUs / 1000L
                    val outputBuffer = codec.getOutputBuffer(outputIndex)
                    var firstAudibleMs: Long? = null
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        val offsetInBufMs = findFirstAudibleOffsetMs(
                            buffer = outputBuffer,
                            offsetBytes = bufferInfo.offset,
                            sizeBytes = bufferInfo.size,
                            sampleRate = sampleRate,
                            channels = channels,
                            threshold = SILENCE_AMPLITUDE_THRESHOLD
                        )
                        if (offsetInBufMs != null) {
                            firstAudibleMs = (ptsMs + offsetInBufMs - LEADING_SAFETY_MARGIN_MS).coerceAtLeast(0L)
                        }
                    }
                    val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(outputIndex, false)

                    if (firstAudibleMs != null) return firstAudibleMs
                    if (isEos || ptsMs >= limitMs) return 0L
                }
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone -> return 0L
            }
        }
    }

    /**
     * Scansiona la finestra `[windowStartMs, windowEndMs]` e restituisce l'ultimo timestamp (ms)
     * con audio udibile, oppure `null` se l'intera finestra è risultata silenziosa.
     */
    private suspend fun scanTrailingSilenceWindow(
        extractor: MediaExtractor,
        codec: MediaCodec,
        sampleRate: Int,
        channelCount: Int,
        windowStartMs: Long,
        windowEndMs: Long,
        onFormatChanged: (Int, Int) -> Unit
    ): Long? {
        codec.flush()
        extractor.seekTo(windowStartMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val bufferInfo = MediaCodec.BufferInfo()
        var inputDone = false
        var sr = sampleRate
        var ch = channelCount
        var lastAudibleMs: Long? = null

        while (true) {
            coroutineContext.ensureActive()

            if (!inputDone) {
                val inputIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inputIndex >= 0) {
                    val inputBuffer = codec.getInputBuffer(inputIndex)
                    val sampleSize = if (inputBuffer != null) extractor.readSampleData(inputBuffer, 0) else -1
                    val ptsUs = extractor.sampleTime
                    if (sampleSize < 0 || (ptsUs >= 0L && ptsUs / 1000L > windowEndMs + 500L)) {
                        codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inputIndex, 0, sampleSize, ptsUs.coerceAtLeast(0L), 0)
                        extractor.advance()
                    }
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
            when {
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val outFormat = codec.outputFormat
                    sr = outFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sr)
                    ch = outFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, ch).coerceAtLeast(1)
                    onFormatChanged(sr, ch)
                }
                outputIndex >= 0 -> {
                    val ptsMs = bufferInfo.presentationTimeUs / 1000L
                    val outputBuffer = codec.getOutputBuffer(outputIndex)
                    if (outputBuffer != null && bufferInfo.size > 0 && ptsMs <= windowEndMs) {
                        val lastOffsetMs = findLastAudibleOffsetMs(
                            buffer = outputBuffer,
                            offsetBytes = bufferInfo.offset,
                            sizeBytes = bufferInfo.size,
                            sampleRate = sr,
                            channels = ch,
                            threshold = SILENCE_AMPLITUDE_THRESHOLD
                        )
                        if (lastOffsetMs != null) {
                            val candidateMs = ptsMs + lastOffsetMs
                            if (lastAudibleMs == null || candidateMs > lastAudibleMs) {
                                lastAudibleMs = candidateMs
                            }
                        }
                    }
                    val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (isEos) return lastAudibleMs
                }
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone -> return lastAudibleMs
            }
        }
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int {
        return if (containsKey(key)) getInteger(key) else default
    }

    companion object {
        private const val MAX_CACHE_ENTRIES = 128
        private const val MAX_FAILED_ENTRIES = 64
        private const val MIN_ANALYZABLE_DURATION_MS = 2_000L
        private const val LEADING_SCAN_MAX_MS = 12_000L
        private const val TRAILING_SCAN_WINDOW_MS = 30_000L
        private const val TRAILING_SCAN_EXTENDED_MS = 60_000L
        private const val LEADING_SAFETY_MARGIN_MS = 80L
        private const val TRAILING_SAFETY_MARGIN_MS = 150L
        private const val CODEC_TIMEOUT_US = 10_000L

        /**
         * Soglia di ampiezza PCM 16-bit (~ -44.7 dBFS su scala 32767):
         * sotto questo livello il segnale è considerato silenzio digitale / tempo morto.
         */
        internal const val SILENCE_AMPLITUDE_THRESHOLD = 190

        /**
         * Restituisce l'offset in ms del primo frame audio nel buffer PCM 16-bit LE
         * che supera [threshold], oppure `null` se l'intero buffer è silenzioso.
         */
        internal fun findFirstAudibleOffsetMs(
            buffer: ByteBuffer,
            offsetBytes: Int,
            sizeBytes: Int,
            sampleRate: Int,
            channels: Int,
            threshold: Int = SILENCE_AMPLITUDE_THRESHOLD
        ): Long? {
            if (sizeBytes < 2 || sampleRate <= 0 || channels <= 0) return null
            val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            dup.position(offsetBytes)
            val limit = (offsetBytes + sizeBytes).coerceAtMost(dup.capacity())
            val frameBytes = channels * 2
            var bytePos = offsetBytes
            while (bytePos + 1 < limit) {
                val sample = abs(dup.getShort(bytePos).toInt())
                if (sample >= threshold) {
                    val frameIndex = (bytePos - offsetBytes) / frameBytes
                    return (frameIndex * 1000L) / sampleRate
                }
                bytePos += 2
            }
            return null
        }

        /**
         * Restituisce l'offset in ms dell'ultimo frame audio nel buffer PCM 16-bit LE
         * che supera [threshold], oppure `null` se l'intero buffer è silenzioso.
         */
        internal fun findLastAudibleOffsetMs(
            buffer: ByteBuffer,
            offsetBytes: Int,
            sizeBytes: Int,
            sampleRate: Int,
            channels: Int,
            threshold: Int = SILENCE_AMPLITUDE_THRESHOLD
        ): Long? {
            if (sizeBytes < 2 || sampleRate <= 0 || channels <= 0) return null
            val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val limit = (offsetBytes + sizeBytes).coerceAtMost(dup.capacity())
            val frameBytes = channels * 2
            var bytePos = ((limit - offsetBytes) / 2) * 2 + offsetBytes - 2
            while (bytePos >= offsetBytes) {
                val sample = abs(dup.getShort(bytePos).toInt())
                if (sample >= threshold) {
                    val frameIndex = (bytePos - offsetBytes) / frameBytes + 1
                    return (frameIndex * 1000L) / sampleRate
                }
                bytePos -= 2
            }
            return null
        }
    }
}
