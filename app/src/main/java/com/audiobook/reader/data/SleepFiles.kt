package com.audiobook.reader.data

import android.content.Context
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Raw recordings of each night, for later analysis. The directory is one Android never backs up.
 *
 *  - `sound.aac`: microphone, 16 kHz mono AAC (ADTS, so it stays readable if the app dies). Begins at the session's
 *    [SleepEvent.SOUND] event.
 *  - `motion.bin`: big-endian records of int32 milliseconds since the session start, then float32 x, y, z in m/s².
 */
class SleepFiles(context: Context) {
    private val root = File(context.noBackupFilesDir, "sleep")
    private val packed = File(context.cacheDir, "share")

    fun folder(sessionId: Long) = File(root, sessionId.toString())
    fun sound(sessionId: Long) = File(folder(sessionId), "sound.aac")

    fun openMotion(sessionId: Long): DataOutputStream {
        folder(sessionId).mkdirs()
        return DataOutputStream(BufferedOutputStream(File(folder(sessionId), "motion.bin").outputStream(), 16 * 1024))
    }

    private fun nights() = root.listFiles().orEmpty().sortedBy { it.name.toLongOrNull() ?: 0 }
    private fun File.size() = walk().filter { it.isFile }.sumOf { it.length() }

    fun totalBytes() = root.size()

    /** Drops the oldest recordings once they take too much room. The summaries in the database stay. */
    fun trim(limit: Long = LIMIT_BYTES) {
        var total = totalBytes()
        for (night in nights()) {
            if (total <= limit) return
            total -= night.size()
            night.deleteRecursively()
        }
    }

    fun deleteAll() {
        root.deleteRecursively()
        clearPacked()
    }

    /** Packs everything into one zip: records.json plus one folder of recordings per night. */
    suspend fun pack(dao: SleepDao): File {
        clearPacked()
        packed.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())
        val file = File(packed, "audiobook-sleep-$stamp.zip")
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("records.json"))
            dao.export(zip.writer())
            zip.closeEntry()
            for (recording in nights().flatMap { it.listFiles().orEmpty().toList() }) {
                zip.putNextEntry(ZipEntry("${recording.parentFile?.name}/${recording.name}"))
                recording.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return file
    }

    /** The receiver reads the zip after we hand it over, so it is only removed later. */
    private fun clearPacked() {
        packed.deleteRecursively()
    }

    private companion object {
        const val LIMIT_BYTES = 2_000_000_000L
    }
}
