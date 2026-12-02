package com.example.musicplayer.data

import android.content.Context
import java.io.File

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class LyricsData(
    val trackId: Long,
    val lines: List<LyricLine>,
    val rawLyrics: String,
    val isSynced: Boolean,
    val isInstrumental: Boolean = false
)

/**
 * Gestisce il caricamento e parsing dei testi (.lrc con timestamp [mm:ss.xx] o testo semplice).
 */
class LyricsRepository(private val context: Context) {

    private val timeTagRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")
    private val headerTagRegex = Regex("""^\[[a-zA-Z_-]+:.*]$""")
    private val offsetHeaderRegex = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)

    /**
     * Carica i testi salvati localmente per una data traccia.
     */
    fun getLyricsForTrack(trackId: Long): LyricsData? {
        val lrcFile = File(context.filesDir, "lyrics/$trackId.lrc")
        if (!lrcFile.exists() || lrcFile.length() == 0L) return null

        val raw = try {
            lrcFile.readText()
        } catch (_: Exception) {
            return null
        }

        return parseLyrics(trackId, raw)
    }

    /**
     * Esegue il parsing di una stringa .lrc estraendo i timestamp in millisecondi.
     */
    fun parseLyrics(trackId: Long, raw: String): LyricsData {
        val lines = mutableListOf<LyricLine>()
        var foundTimestamp = false

        var headerOffsetMs = 0L

        raw.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isBlank()) return@forEach

            val offsetMatch = offsetHeaderRegex.matchEntire(trimmed)
            if (offsetMatch != null) {
                headerOffsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                return@forEach
            }

            if (headerTagRegex.matches(trimmed) ||
                trimmed.equals("(strumentale)", ignoreCase = true) ||
                trimmed.equals("(instrumental)", ignoreCase = true) ||
                trimmed.equals("[instrumental]", ignoreCase = true) ||
                trimmed.equals("[strumentale]", ignoreCase = true)
            ) {
                return@forEach
            }

            val allMatches = timeTagRegex.findAll(line).toList()
            if (allMatches.isNotEmpty()) {
                foundTimestamp = true
                val textContent = line.replace(timeTagRegex, "").trim()
                if (textContent.isNotBlank()) {
                    val leadingTimestamps = mutableListOf<Long>()
                    var expectedStartIndex = 0
                    for (m in allMatches) {
                        val gap = line.substring(expectedStartIndex, m.range.first)
                        if (gap.isBlank()) {
                            val minutes = m.groupValues[1].toLongOrNull() ?: 0L
                            val seconds = m.groupValues[2].toLongOrNull() ?: 0L
                            val millisPart = m.groupValues.getOrNull(3).orEmpty()
                            val millis = when (millisPart.length) {
                                1 -> (millisPart.toLongOrNull() ?: 0L) * 100
                                2 -> (millisPart.toLongOrNull() ?: 0L) * 10
                                3 -> millisPart.toLongOrNull() ?: 0L
                                else -> 0L
                            }
                            val adjustedTs = ((minutes * 60 * 1000) + (seconds * 1000) + millis + headerOffsetMs).coerceAtLeast(0L)
                            leadingTimestamps.add(adjustedTs)
                            expectedStartIndex = m.range.last + 1
                        } else {
                            break
                        }
                    }

                    if (leadingTimestamps.isNotEmpty()) {
                        leadingTimestamps.forEach { ts ->
                            lines.add(LyricLine(ts, textContent))
                        }
                    } else {
                        val first = allMatches.first()
                        val minutes = first.groupValues[1].toLongOrNull() ?: 0L
                        val seconds = first.groupValues[2].toLongOrNull() ?: 0L
                        val millisPart = first.groupValues.getOrNull(3).orEmpty()
                        val millis = when (millisPart.length) {
                            1 -> (millisPart.toLongOrNull() ?: 0L) * 100
                            2 -> (millisPart.toLongOrNull() ?: 0L) * 10
                            3 -> millisPart.toLongOrNull() ?: 0L
                            else -> 0L
                        }
                        val totalTimeMs = ((minutes * 60 * 1000) + (seconds * 1000) + millis + headerOffsetMs).coerceAtLeast(0L)
                        lines.add(LyricLine(totalTimeMs, textContent))
                    }
                }
            } else if (trimmed.isNotBlank()) {
                lines.add(LyricLine(-1L, trimmed))
            }
        }

        lines.sortBy { if (it.timeMs >= 0) it.timeMs else Long.MAX_VALUE }

        val isInstrumentalTag = raw.contains("[instrumental:true]", ignoreCase = true) ||
                raw.contains("[au: Instrumental]", ignoreCase = true) ||
                raw.contains("[ti: Instrumental]", ignoreCase = true) ||
                raw.lines().any { line ->
                    val trimmed = line.trim()
                    trimmed.equals("(strumentale)", ignoreCase = true) ||
                    trimmed.equals("(instrumental)", ignoreCase = true) ||
                    trimmed.equals("[instrumental]", ignoreCase = true) ||
                    trimmed.equals("[strumentale]", ignoreCase = true)
                }

        return LyricsData(
            trackId = trackId,
            lines = lines,
            rawLyrics = raw,
            isSynced = foundTimestamp,
            isInstrumental = isInstrumentalTag
        )
    }

    /**
     * Regola l'offset temporale dei versi sincronizzati di un brano (+/- millisecondi)
     * e risalva il file .lrc modificato sul disco.
     */
    fun adjustOffset(trackId: Long, offsetDeltaMs: Long): LyricsData? {
        val current = getLyricsForTrack(trackId) ?: return null
        if (!current.isSynced || current.lines.isEmpty()) return current

        val adjustedLines = current.lines.map { line ->
            if (line.timeMs >= 0) {
                val newTime = (line.timeMs + offsetDeltaMs).coerceAtLeast(0L)
                LyricLine(newTime, line.text)
            } else {
                line
            }
        }

        val sb = StringBuilder()
        adjustedLines.forEach { line ->
            if (line.timeMs >= 0) {
                val minutes = line.timeMs / 60000
                val seconds = (line.timeMs % 60000) / 1000
                val hundredths = (line.timeMs % 1000) / 10
                sb.append(String.format(java.util.Locale.US, "[%02d:%02d.%02d]%s\n", minutes, seconds, hundredths, line.text))
            } else {
                sb.append("${line.text}\n")
            }
        }

        val lrcFile = File(context.filesDir, "lyrics/$trackId.lrc")
        val atomicFile = androidx.core.util.AtomicFile(lrcFile)
        val written = synchronized(this) {
            atomicFile.writeBytesSafely(lrcFile, sb.toString().toByteArray(Charsets.UTF_8), "LyricsRepository")
        }
        if (!written) return null

        return current.copy(
            lines = adjustedLines,
            rawLyrics = sb.toString()
        )
    }
}
