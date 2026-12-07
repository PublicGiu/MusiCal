package com.example.musicplayer.playback

/**
 * Confini di silenzio rilevati tramite analisi reale del file audio:
 * - [leadingSilenceEndMs]: istante (ms) in cui inizia il primo suono udibile del brano.
 * - [trailingSilenceStartMs]: istante (ms) in cui termina l'ultimo suono udibile del brano
 *   (incluso un margine morbido per preservare eventuali riverberi).
 */
data class TrackSilenceBounds(
    val leadingSilenceEndMs: Long,
    val trailingSilenceStartMs: Long
)

/**
 * Politica deterministica per la "Riproduzione senza pause" (Gapless Playback).
 *
 * Determina in quale finestra temporale abilitare il salto del silenzio su ExoPlayer
 * garantendo che eventuali pause intenzionali nel corpo centrale di un brano non vengano
 * mai skippate per errore.
 */
object GaplessBoundaryPolicy {
    /** Finestra di fallback iniziale quando l'analisi del file non è ancora disponibile. */
    const val FALLBACK_LEADING_WINDOW_MS = 5_000L

    /** Finestra di fallback finale quando l'analisi del file non è ancora disponibile. */
    const val FALLBACK_TRAILING_WINDOW_MS = 8_000L

    /** Soglia sotto la quale un brano è considerato breve/interludio in modalità fallback. */
    const val SHORT_TRACK_THRESHOLD_MS = 16_000L

    /** Ampiezza massima delle finestre di fallback per brani brevi/interludi. */
    const val SHORT_TRACK_MAX_WINDOW_MS = 2_500L

    /**
     * Anticipo (ms) per compensare il buffer di lookahead tra `currentPosition` di ExoPlayer
     * e l'AudioProcessor del DefaultAudioSink, così da agganciare l'inizio del silenzio di coda.
     */
    const val AUDIO_BUFFER_LOOKAHEAD_MS = 500L

    /** Durata minima di silenzio (ms) su un bordo per giustificare l'attivazione dello skip. */
    const val MIN_SKIPPABLE_SILENCE_MS = 350L

    /**
     * Restituisce `true` se in corrispondenza di [positionMs] su un brano di durata [durationMs]
     * il processore di salto silenzio deve essere attivo.
     *
     * - Con [analyzedBounds] presenti: attivo **solo** nel silenzio iniziale (prima del primo
     *   suono) e nel silenzio finale (dopo l'ultimo suono reale), mantenendo il corpo centrale
     *   protetto al 100%.
     * - Senza [analyzedBounds] (analisi in corso o formato non analizzabile): fallback sicuro
     *   su finestre conservative di testa/coda.
     */
    fun shouldSkipSilence(
        gaplessEnabled: Boolean,
        positionMs: Long,
        durationMs: Long,
        analyzedBounds: TrackSilenceBounds? = null
    ): Boolean {
        if (!gaplessEnabled) return false
        if (durationMs <= 0L) return false

        val safePos = positionMs.coerceIn(0L, durationMs)

        if (analyzedBounds != null) {
            val leadingEnd = analyzedBounds.leadingSilenceEndMs.coerceIn(0L, durationMs)
            val trailingStart = analyzedBounds.trailingSilenceStartMs.coerceIn(leadingEnd, durationMs)

            val hasLeadingSilence = leadingEnd >= MIN_SKIPPABLE_SILENCE_MS
            val inLeading = hasLeadingSilence && safePos < leadingEnd

            val hasTrailingSilence = (durationMs - trailingStart) >= MIN_SKIPPABLE_SILENCE_MS
            val trailingTriggerMs = (trailingStart - AUDIO_BUFFER_LOOKAHEAD_MS).coerceAtLeast(leadingEnd)
            val inTrailing = hasTrailingSilence && safePos >= trailingTriggerMs

            return inLeading || inTrailing
        }

        val (leadingWindow, trailingWindow) = if (durationMs <= SHORT_TRACK_THRESHOLD_MS) {
            val w = (durationMs / 5L).coerceAtMost(SHORT_TRACK_MAX_WINDOW_MS)
            w to w
        } else {
            FALLBACK_LEADING_WINDOW_MS to FALLBACK_TRAILING_WINDOW_MS
        }

        val inLeadingBoundary = safePos <= leadingWindow
        val inTrailingBoundary = (durationMs - safePos) <= trailingWindow
        return inLeadingBoundary || inTrailingBoundary
    }
}
