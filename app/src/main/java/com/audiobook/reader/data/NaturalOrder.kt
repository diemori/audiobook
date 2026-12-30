package com.audiobook.reader.data

/** Compares names the way a reader numbers chapters: "2.mp3" comes before "10.mp3". */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                val endA = a.digitsEnd(i)
                val endB = b.digitsEnd(j)
                val numA = a.substring(i, endA).trimStart('0')
                val numB = b.substring(j, endB).trimStart('0')
                if (numA.length != numB.length) return numA.length - numB.length
                numA.compareTo(numB).let { if (it != 0) return it }
                i = endA
                j = endB
            } else {
                val diff = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (diff != 0) return diff
                i++
                j++
            }
        }
        val rest = (a.length - i) - (b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }

    private fun String.digitsEnd(from: Int): Int {
        var end = from
        while (end < length && this[end].isDigit()) end++
        return end
    }
}
