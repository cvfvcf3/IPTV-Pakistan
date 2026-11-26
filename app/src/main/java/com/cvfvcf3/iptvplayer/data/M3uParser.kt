package com.cvfvcf3.iptvplayer.data

import java.io.BufferedReader

/**
 * Streaming M3U parser: reads line by line and emits batches,
 * so 10,000+ entries never sit in RAM at once.
 */
object M3uParser {
    private val ATTR = Regex("""([\w\-]+)="([^"]*)"""")

    private fun attrs(line: String): Map<String, String> =
        ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }

    fun detectKind(url: String, group: String): String {
        val u = url.lowercase().substringBefore('?')
        val g = group.lowercase()
        return when {
            "/series/" in u || g.contains("series") -> Kind.SERIES
            "/movie/" in u || g.contains("movie") || g.contains("vod") || g.contains("film") ||
                u.endsWith(".mp4") || u.endsWith(".mkv") || u.endsWith(".avi") -> Kind.MOVIE
            else -> Kind.LIVE
        }
    }

    /** Returns the EPG url found in the #EXTM3U header (if any). */
    suspend fun parse(
        reader: BufferedReader,
        playlistId: Long,
        batchSize: Int = 500,
        onBatch: suspend (List<ItemEntity>) -> Unit
    ): String? {
        var epg: String? = null
        var name = ""
        var group = ""
        var logo = ""
        var tvgId = ""
        var pending = false
        val batch = ArrayList<ItemEntity>(batchSize)

        for (raw in reader.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTM3U") -> {
                    val a = attrs(line)
                    epg = a["url-tvg"] ?: a["x-tvg-url"] ?: a["tvg-url"]
                }
                line.startsWith("#EXTINF") -> {
                    val a = attrs(line)
                    tvgId = a["tvg-id"].orEmpty()
                    logo = a["tvg-logo"].orEmpty()
                    group = a["group-title"].orEmpty()
                    name = line.substringAfterLast(',', "").trim().ifEmpty { a["tvg-name"].orEmpty() }
                    pending = true
                }
                line.startsWith("#EXTGRP:") -> if (group.isEmpty()) group = line.removePrefix("#EXTGRP:").trim()
                line.startsWith("#") -> Unit
                "://" in line -> {
                    val title = if (pending) name else line.substringAfterLast('/')
                    val g = group.ifBlank { "Uncategorized" }
                    batch += ItemEntity(
                        playlistId = playlistId,
                        kind = detectKind(line, g),
                        name = title.ifBlank { "Unnamed" },
                        groupTitle = g,
                        logo = logo,
                        streamUrl = line,
                        tvgId = tvgId
                    )
                    pending = false; name = ""; group = ""; logo = ""; tvgId = ""
                    if (batch.size >= batchSize) {
                        onBatch(batch.toList())
                        batch.clear()
                    }
                }
            }
        }
        if (batch.isNotEmpty()) onBatch(batch.toList())
        return epg
    }
}
