package com.example.musicplayer.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GaplessBoundaryPolicyTest {

    @Test
    fun disabledNeverSkipsSilence() {
        val bounds = TrackSilenceBounds(leadingSilenceEndMs = 3_000L, trailingSilenceStartMs = 170_000L)
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(false, 0L, 180_000L, bounds))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(false, 90_000L, 180_000L, bounds))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(false, 175_000L, 180_000L, bounds))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(false, 0L, 180_000L, null))
    }

    @Test
    fun unknownOrNonPositiveDurationNeverSkips() {
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 0L, 0L, null))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 5_000L, -1L, null))
    }

    @Test
    fun analyzedBoundsProtectEntireMiddleOfSongIncludingMidSongSilenceAndSkip10sTrailingSilence() {
        // Brano da 3:40 (220s) con 2s di silenzio iniziale, pausa drammatica a 3:25 (205s),
        // ultimo accordo fino a 3:30 (210s) e 10s di silenzio finale (210s..220s)
        val durationMs = 220_000L
        val bounds = TrackSilenceBounds(
            leadingSilenceEndMs = 2_000L,
            trailingSilenceStartMs = 210_000L
        )

        // Silenzio iniziale (0..2s) -> attivo
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 0L, durationMs, bounds))
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 1_500L, durationMs, bounds))

        // Corpo centrale (inclusa pausa drammatica a 205s!) -> RIGOROSAMENTE protetto
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 2_000L, durationMs, bounds))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 60_000L, durationMs, bounds))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 205_000L, durationMs, bounds))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 209_000L, durationMs, bounds))

        // Silenzio finale da 10s (attivato con 500ms di lookahead prima di 210s) -> attivo
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 209_500L, durationMs, bounds))
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 210_000L, durationMs, bounds))
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 215_000L, durationMs, bounds))
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 220_000L, durationMs, bounds))
    }

    @Test
    fun analyzedTrackWithoutLeadingOrTrailingSilenceNeverActivatesSkip() {
        val durationMs = 200_000L
        val bounds = TrackSilenceBounds(
            leadingSilenceEndMs = 0L,
            trailingSilenceStartMs = durationMs
        )
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 0L, durationMs, bounds))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 100_000L, durationMs, bounds))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 199_900L, durationMs, bounds))
    }

    @Test
    fun fallbackPolicyProtectsMiddleAndCoversLeadingAndTrailingWindows() {
        val durationMs = 180_000L

        // Finestra iniziale (0..5s)
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 0L, durationMs, null))
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 5_000L, durationMs, null))

        // Corpo centrale protetto
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 5_001L, durationMs, null))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 90_000L, durationMs, null))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 171_999L, durationMs, null))

        // Finestra finale (ultimi 8s)
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 172_000L, durationMs, null))
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 179_500L, durationMs, null))
    }

    @Test
    fun fallbackPolicyScalesProportionallyForShortInterludes() {
        // Interludio di 10s -> finestre da 2s testa / 2s coda, centro (2..8s) protetto
        val durationMs = 10_000L
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 1_500L, durationMs, null))
        assertFalse(GaplessBoundaryPolicy.shouldSkipSilence(true, 5_000L, durationMs, null))
        assertTrue(GaplessBoundaryPolicy.shouldSkipSilence(true, 8_500L, durationMs, null))
    }

    @Test
    fun pcmAudibleOffsetDetectionFindsExactFirstAndLastSound() {
        // 1000 Hz mono: 1 frame = 1 ms (2 bytes per sample)
        val totalFrames = 100 // 100 ms
        val buf = ByteBuffer.allocate(totalFrames * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalFrames) {
            val sample: Short = when {
                i in 20..70 -> 1500 // udibile tra 20ms e 70ms
                else -> 10 // silenzio sotto soglia (190)
            }
            buf.putShort(sample)
        }
        buf.rewind()

        val firstMs = TrackSilenceAnalyzer.findFirstAudibleOffsetMs(
            buffer = buf,
            offsetBytes = 0,
            sizeBytes = totalFrames * 2,
            sampleRate = 1000,
            channels = 1
        )
        val lastMs = TrackSilenceAnalyzer.findLastAudibleOffsetMs(
            buffer = buf,
            offsetBytes = 0,
            sizeBytes = totalFrames * 2,
            sampleRate = 1000,
            channels = 1
        )

        assertEquals(20L, firstMs)
        assertEquals(71L, lastMs)
    }

    @Test
    fun pcmAudibleOffsetReturnsNullOnPureSilence() {
        val buf = ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN)
        assertNull(
            TrackSilenceAnalyzer.findFirstAudibleOffsetMs(buf, 0, 200, 1000, 1)
        )
        assertNull(
            TrackSilenceAnalyzer.findLastAudibleOffsetMs(buf, 0, 200, 1000, 1)
        )
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun silenceSkippingAudioProcessorWithServiceParamsNeverThrowsAndShortensLongTrailingSilence() {
        val processor = SilenceSkippingAudioProcessor(
            PlaybackService.GAPLESS_MIN_SILENCE_DURATION_US,
            PlaybackService.GAPLESS_SILENCE_RETENTION_RATIO,
            PlaybackService.GAPLESS_MAX_SILENCE_TO_KEEP_US,
            PlaybackService.GAPLESS_MIN_VOLUME_PERCENT,
            PlaybackService.GAPLESS_SILENCE_THRESHOLD_LEVEL
        )
        val sampleRate = 44_100
        val channels = 2
        val bytesPerFrame = channels * 2
        processor.configure(AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT))
        processor.setEnabled(true)
        processor.flush()

        var totalOutputBytes = 0L

        fun drainOutput() {
            while (true) {
                val out = processor.output
                if (!out.hasRemaining()) break
                totalOutputBytes += out.remaining()
                out.position(out.limit())
            }
        }

        fun feedAll(chunk: ByteBuffer) {
            chunk.clear()
            while (chunk.hasRemaining()) {
                processor.queueInput(chunk)
                drainOutput()
            }
        }

        // 1 secondo di musica udibile (ampiezza 4000) in blocchi da 4096 byte
        val musicChunk = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 2048) {
            musicChunk.putShort(4000)
        }
        val musicBytes = sampleRate * bytesPerFrame
        var fedMusic = 0
        while (fedMusic < musicBytes) {
            feedAll(musicChunk)
            fedMusic += 4096
        }

        val outputAfterMusicBytes = totalOutputBytes

        // 15 secondi di silenzio assoluto a fine brano
        val silenceChunk = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        val silenceBytes = 15 * sampleRate * bytesPerFrame
        var fedSilence = 0
        while (fedSilence < silenceBytes) {
            feedAll(silenceChunk)
            fedSilence += 4096
        }

        processor.queueEndOfStream()
        drainOutput()

        val silenceOutputBytes = totalOutputBytes - outputAfterMusicBytes
        val silenceOutputMs = (silenceOutputBytes * 1000L) / (sampleRate * bytesPerFrame)

        // I 15 secondi (15.000 ms) di silenzio devono essere compressi a <= 300 ms senza eccezioni
        assertTrue("Il silenzio residuo (${silenceOutputMs}ms) deve essere <= 300ms", silenceOutputMs <= 300L)
        assertTrue(
            "I frame skippati (${processor.skippedFrames}) devono essere > 14 secondi (${14L * sampleRate})",
            processor.skippedFrames > 14L * sampleRate
        )
    }
}
