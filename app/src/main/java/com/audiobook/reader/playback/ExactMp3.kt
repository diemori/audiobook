package com.audiobook.reader.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.extractor.MpegAudioUtil
import java.nio.ByteBuffer
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Makes stored positions exact in variable bitrate MP3s.
 *
 * Such files carry a 100-entry seek table. In a ten-hour file one entry spans six minutes, and resuming through it
 * landed up to 88 seconds away from the words last heard. Media3 always prefers that table and only counts real
 * frames (FLAG_ENABLE_INDEX_SEEKING) when there is none, so this data source presents the header without its table.
 * The file itself is not changed.
 */
@OptIn(UnstableApi::class)
class ExactMp3DataSource private constructor(
    private val upstream: DataSource,
    private val patches: ConcurrentHashMap<Uri, Optional<Patch>>,
) : DataSource {

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        private val patches = ConcurrentHashMap<Uri, Optional<Patch>>()
        override fun createDataSource() = ExactMp3DataSource(upstream.createDataSource(), patches)
    }

    /** Bytes to present at [offset] in place of the file's own. */
    class Patch(val offset: Long, val bytes: ByteArray)

    private var patch: Patch? = null
    private var position = 0L

    override fun open(dataSpec: DataSpec): Long {
        patch = patches.getOrPut(dataSpec.uri) { Optional.ofNullable(findPatch(dataSpec.uri)) }.orElse(null)
        position = dataSpec.position
        return upstream.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = upstream.read(buffer, offset, length)
        if (count <= 0) return count
        patch?.let {
            val from = maxOf(position, it.offset)
            val to = minOf(position + count, it.offset + it.bytes.size)
            if (from < to) {
                it.bytes.copyInto(buffer, offset + (from - position).toInt(), (from - it.offset).toInt(), (to - it.offset).toInt())
            }
        }
        position += count
        return count
    }

    override fun getUri() = upstream.uri
    override fun getResponseHeaders() = upstream.responseHeaders
    override fun close() = upstream.close()
    override fun addTransferListener(listener: TransferListener) = upstream.addTransferListener(listener)

    private fun findPatch(uri: Uri): Patch? {
        val start = readAt(uri, 0, ID3_HEADER)
        if (start.size < ID3_HEADER) return null
        val audioStart = if (start.decodeToString(0, 3) == "ID3") {
            // Four 7-bit groups; the tag may hold cover art and be megabytes long.
            ID3_HEADER + (6..9).fold(0L) { size, i -> (size shl 7) or (start[i].toLong() and 0x7F) }
        } else if (isSync(start, 0)) {
            0L
        } else {
            return null
        }
        return withoutSeekTable(readAt(uri, audioStart, SEARCH_BYTES), audioStart)
    }

    private fun readAt(uri: Uri, position: Long, length: Int): ByteArray {
        val result = ByteArray(length)
        var size = 0
        try {
            upstream.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
            while (size < length) {
                val count = upstream.read(result, size, length - size)
                if (count == C.RESULT_END_OF_INPUT) break
                size += count
            }
        } finally {
            upstream.close()
        }
        return result.copyOf(size)
    }

    companion object {
        private const val ID3_HEADER = 10
        private const val SEARCH_BYTES = 16 * 1024
        private const val HAS_FRAMES = 1
        private const val HAS_BYTES = 2
        private const val HAS_TABLE = 4
        private const val TABLE_BYTES = 100
        private const val VBRI_OFFSET = 36

        private fun isSync(data: ByteArray, at: Int) =
            data[at] == 0xFF.toByte() && data[at + 1].toInt() and 0xE0 == 0xE0

        private fun ByteArray.hasTag(tag: String, at: Int) =
            at + tag.length <= size && tag.indices.all { this[at + it] == tag[it].code.toByte() }

        /** Finds a VBR header in [data], which was read from [dataOffset], and rewrites it without its table. */
        fun withoutSeekTable(data: ByteArray, dataOffset: Long): Patch? {
            val header = MpegAudioUtil.Header()
            for (frame in 0..data.size - VBRI_OFFSET - 18) {
                if (!isSync(data, frame) || !header.setForHeaderData(ByteBuffer.wrap(data).getInt(frame))) continue
                val mpeg1 = header.version and 1 != 0
                val mono = header.channels == 1
                val tagAt = frame + if (mpeg1) (if (mono) 21 else 36) else (if (mono) 13 else 21)
                val end = frame + header.frameSize
                if (end > data.size) continue
                val out = ByteBuffer.allocate(end - tagAt)
                val input = ByteBuffer.wrap(data)
                if (data.hasTag("Xing", tagAt)) {
                    val flags = input.getInt(tagAt + 4)
                    if (flags and HAS_TABLE == 0 || flags and HAS_FRAMES == 0) return null
                    val table = tagAt + 12 + if (flags and HAS_BYTES != 0) 4 else 0
                    if (table + TABLE_BYTES > end) return null
                    out.put(data, tagAt, 4).putInt(flags and HAS_TABLE.inv())
                    out.put(data, tagAt + 8, table - tagAt - 8)
                    // Encoder details after the table move up and stay readable.
                    out.put(data, table + TABLE_BYTES, end - table - TABLE_BYTES)
                } else if (data.hasTag("VBRI", frame + VBRI_OFFSET)) {
                    val bytes = input.getInt(frame + VBRI_OFFSET + 10)
                    val frames = input.getInt(frame + VBRI_OFFSET + 14)
                    if (out.capacity() < 16) return null
                    out.put("Xing".encodeToByteArray()).putInt(HAS_FRAMES or HAS_BYTES).putInt(frames).putInt(bytes)
                } else {
                    continue
                }
                return Patch(dataOffset + tagAt, out.array())
            }
            return null
        }
    }
}
