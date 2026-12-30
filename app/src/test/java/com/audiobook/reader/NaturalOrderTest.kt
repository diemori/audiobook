package com.audiobook.reader

import com.audiobook.reader.data.NaturalOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalOrderTest {
    private fun check(vararg ordered: String) =
        assertEquals(ordered.toList(), ordered.toList().reversed().sortedWith(NaturalOrder))

    @Test fun numbersSortByValue() = check("1", "2", "10", "100")
    @Test fun numbersInsideNames() = check("제1장 시작", "제2장 여행", "제10장 끝")
    @Test fun zeroPaddingMixes() = check("01 a", "2 a", "003 a", "10 a")
    @Test fun discsBeforeTracks() = check("CD1/2", "CD1/10", "CD2/1", "CD10/1")
    @Test fun longNumbersDoNotOverflow() = check("20240101123456789012", "20240101123456789013")
    @Test fun prefixComesFirst() = check("서문", "서문 2")
    @Test fun equalValueIsStillAntisymmetric() {
        assertEquals(0, NaturalOrder.compare("1", "1"))
        assert(NaturalOrder.compare("01", "1") * NaturalOrder.compare("1", "01") < 0)
    }
}
