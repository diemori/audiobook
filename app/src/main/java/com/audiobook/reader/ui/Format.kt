package com.audiobook.reader.ui

/** 3:30, 1:02:03 */
fun clock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    val tail = "%02d:%02d".format(s / 60 % 60, s % 60)
    return if (s >= 3600) "${s / 3600}:$tail" else "${s / 60}:%02d".format(s % 60)
}

/** 6시간 10분 */
fun spoken(ms: Long): String {
    val minutes = ((ms + 30_000) / 60_000).coerceAtLeast(1)
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0L -> "${m}분"
        m == 0L -> "${h}시간"
        else -> "${h}시간 ${m}분"
    }
}

fun speedLabel(speed: Float): String = "%.2f".format(speed).trimEnd('0').trimEnd('.') + "×"
