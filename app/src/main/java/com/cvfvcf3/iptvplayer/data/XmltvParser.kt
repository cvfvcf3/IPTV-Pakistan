package com.cvfvcf3.iptvplayer.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale

/** Streaming XMLTV parser. Only keeps programmes inside [windowStart, windowEnd]. */
object XmltvParser {

    private fun parseTime(s: String?, f: SimpleDateFormat): Long {
        if (s.isNullOrBlank()) return 0
        val t = s.trim().let { if (it.length == 14) "$it +0000" else it }
        return try { f.parse(t)?.time ?: 0 } catch (_: Exception) { 0 }
    }

    suspend fun parse(
        input: InputStream,
        windowStart: Long,
        windowEnd: Long,
        batchSize: Int = 1000,
        onBatch: suspend (List<EpgEntity>) -> Unit
    ) {
        val parser = Xml.newPullParser()
        parser.setInput(input, null)
        val f = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val batch = ArrayList<EpgEntity>(batchSize)

        var inProg = false
        var tag = ""
        var ch = ""
        var start = 0L
        var stop = 0L
        var title = ""
        var desc = ""

        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    if (tag == "programme") {
                        inProg = true
                        ch = parser.getAttributeValue(null, "channel").orEmpty()
                        start = parseTime(parser.getAttributeValue(null, "start"), f)
                        stop = parseTime(parser.getAttributeValue(null, "stop"), f)
                        title = ""
                        desc = ""
                    }
                }
                XmlPullParser.TEXT -> if (inProg) {
                    val t = parser.text.orEmpty().trim()
                    if (tag == "title" && title.isEmpty()) title = t
                    else if (tag == "desc" && desc.isEmpty()) desc = t.take(300)
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "programme") {
                        inProg = false
                        if (title.isNotEmpty() && stop > windowStart && start < windowEnd) {
                            batch += EpgEntity(channelId = ch, start = start, stop = stop, title = title, description = desc)
                            if (batch.size >= batchSize) {
                                onBatch(batch.toList())
                                batch.clear()
                            }
                        }
                    }
                    tag = ""
                }
            }
            ev = parser.next()
        }
        if (batch.isNotEmpty()) onBatch(batch.toList())
    }
}
