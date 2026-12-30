package com.audiobook.reader

import com.audiobook.reader.playback.ExactMp3DataSource.Companion.withoutSeekTable
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExactMp3Test {
    // MPEG-1 Layer III, 128 kbps, 44.1 kHz, stereo: 417-byte frames with the Xing tag at 36.
    private fun frame(fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(2000).apply { putInt(0xFFFB9000.toInt()); fill() }.array()

    @Test fun removesTheTableAndKeepsWhatFollows() {
        val data = frame {
            position(36)
            put("Xing".toByteArray()).putInt(0xF).putInt(1234).putInt(5678)
            put(ByteArray(100) { it.toByte() }).putInt(77).put("LAME3.100".toByteArray())
        }
        val patch = withoutSeekTable(data, 1000)!!
        assertEquals(1036, patch.offset)
        assertEquals(417 - 36, patch.bytes.size)
        val out = ByteBuffer.wrap(patch.bytes)
        assertEquals(listOf(0xB, 1234, 5678, 77), listOf(out.getInt(4), out.getInt(8), out.getInt(12), out.getInt(16)))
        assertArrayEquals("LAME3.100".toByteArray(), patch.bytes.copyOfRange(20, 29))
    }

    @Test fun turnsVbriIntoAHeaderWithoutTable() {
        val data = frame {
            position(36)
            put("VBRI".toByteArray()).putShort(1).putShort(0).putShort(0).putInt(5678).putInt(1234)
        }
        val out = ByteBuffer.wrap(withoutSeekTable(data, 0)!!.bytes)
        assertEquals(listOf(3, 1234, 5678), listOf(out.getInt(4), out.getInt(8), out.getInt(12)))
    }

    @Test fun leavesConstantBitrateAlone() {
        assertNull(withoutSeekTable(frame { position(36); put("Info".toByteArray()).putInt(0xF) }, 0))
        assertNull(withoutSeekTable(frame {}, 0))
        assertNull(withoutSeekTable(ByteArray(5), 0))
    }
}
