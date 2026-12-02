package com.example.musicplayer.data

import android.util.Log
import androidx.core.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Scrive [bytes] in modo atomico sul file [targetFile] gestito da questo [AtomicFile].
 *
 * A differenza di un fallback eseguito fuori dal blocco try/catch, eventuali errori durante
 * `startWrite()` o `write()` invocano `failWrite()` e ritornano immediatamente `false`
 * senza mai sovrascrivere [targetFile] con un file `.new` parziale o corrotto.
 */
internal fun AtomicFile.writeBytesSafely(
    targetFile: File,
    bytes: ByteArray,
    logTag: String
): Boolean {
    var fos: FileOutputStream? = null
    return try {
        targetFile.parentFile?.mkdirs()
        fos = startWrite()
        fos.write(bytes)
        fos.flush()
        finishWrite(fos)
        fos = null

        // Fallback cross-platform (es. Windows NTFS nei test JVM) se .new non è stato rinominato da finishWrite
        val newFile = File(targetFile.parentFile, "${targetFile.name}.new")
        if (newFile.exists()) {
            Files.move(newFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        val backupFile = File(targetFile.parentFile, "${targetFile.name}.bak")
        if (backupFile.exists() && targetFile.exists()) {
            try {
                Files.deleteIfExists(backupFile.toPath())
            } catch (_: Exception) {}
        }
        true
    } catch (e: Exception) {
        Log.e(logTag, "Errore durante la scrittura atomica di ${targetFile.name}", e)
        fos?.let {
            try {
                failWrite(it)
            } catch (_: Exception) {}
        }
        false
    }
}

/**
 * Se [targetFile] esiste e non è vuoto ma il parsing è fallito, crea una copia di sicurezza
 * `.corrupt` così da non perdere irreversibilmente i dati originali dell'utente.
 */
internal fun preserveCorruptFileCopy(targetFile: File, logTag: String) {
    try {
        if (targetFile.exists() && targetFile.length() > 0L) {
            val corruptCopy = File(targetFile.parentFile, "${targetFile.name}.corrupt")
            Files.copy(targetFile.toPath(), corruptCopy.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (e: Exception) {
        Log.w(logTag, "Impossibile salvare copia di sicurezza di ${targetFile.name}", e)
    }
}
