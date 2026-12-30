package com.audiobook.reader.data

import android.util.JsonWriter
import java.io.Writer

/** Writes every sleep record as JSON. Books appear as numbers only. */
suspend fun SleepDao.export(out: Writer) {
    val json = JsonWriter(out)
    json.beginArray()
    for (s in sessions()) {
        json.beginObject()
        json.name("startedAt").value(s.startedAt).name("bookId").value(s.bookId)
        json.name("mode").value(s.mode.toLong()).name("speed").value(s.speed.toDouble())
        json.name("awakeAt").value(s.awakeAt).name("awakeChapterId").value(s.awakeChapterId)
        json.name("awakePositionMs").value(s.awakePositionMs)
        json.name("stoppedAt").value(s.stoppedAt).name("stopChapterId").value(s.stopChapterId)
        json.name("stopPositionMs").value(s.stopPositionMs).name("endReason").value(s.endReason)
        json.name("outcome").value(s.outcome).name("resumedAt").value(s.resumedAt)
        json.name("resumedChapterId").value(s.resumedChapterId).name("resumedPositionMs").value(s.resumedPositionMs)
        json.name("events").beginArray()
        for (e in events(s.startedAt)) json.beginObject().name("at").value(e.at).name("type").value(e.type).endObject()
        json.endArray()
        json.name("samples").beginArray()
        for (m in samples(s.startedAt)) {
            json.beginObject()
            json.name("at").value(m.at).name("readings").value(m.readings.toLong())
            json.name("meanMotion").value(m.meanMotion.toDouble()).name("maxMotion").value(m.maxMotion.toDouble())
            json.name("gravity").beginArray()
            json.value(m.gravityX.toDouble()).value(m.gravityY.toDouble()).value(m.gravityZ.toDouble()).endArray()
            json.name("chapterId").value(m.chapterId).name("positionMs").value(m.positionMs)
            json.name("playing").value(m.playing).name("volume").value(m.volume.toDouble())
            json.name("screenOn").value(m.screenOn)
            json.endObject()
        }
        json.endArray()
        json.endObject()
    }
    json.endArray()
    json.flush()
}
