package com.audiobook.reader

import com.audiobook.reader.ui.clock
import com.audiobook.reader.ui.speedLabel
import com.audiobook.reader.ui.spoken
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test fun clocks() {
        assertEquals("3:30", clock(210_000))
        assertEquals("1:02:03", clock(3_723_000))
        assertEquals("0:00", clock(-5))
    }
    @Test fun remaining() {
        assertEquals("6시간 10분", spoken(22_200_000))
        assertEquals("1시간", spoken(3_600_000))
        assertEquals("1분", spoken(1))
        assertEquals("10분", spoken(600_033))
    }
    @Test fun speeds() {
        assertEquals("1×", speedLabel(1f))
        assertEquals("1.75×", speedLabel(1.75f))
    }
}
