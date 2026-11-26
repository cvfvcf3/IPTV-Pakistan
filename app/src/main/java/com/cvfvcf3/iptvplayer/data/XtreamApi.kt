package com.cvfvcf3.iptvplayer.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class Episode(val name: String, val url: String)

class XtreamApi(private val http: OkHttpClient) {

    private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun baseOf(p: PlaylistEntity) = p.url.trim().trimEnd('/')

    private fun call(base: String, u: String, p: String, action: String, extra: String = ""): String {
        val url = "$base/player_api.php?username=${enc(u)}&password=${enc(p)}&action=$action$extra"
        http.newCall(Request.Builder().url(url).header("User-Agent", "IPTVPlayer/1.0").build()).execute().use { r ->
            if (!r.isSuccessful) error("Server returned HTTP ${r.code}")
            return r.body?.string().orEmpty()
        }
    }

    private fun categories(base: String, u: String, p: String, action: String): Map<String, String> {
        val out = HashMap<String, String>()
        val arr = JSONArray(call(base, u, p, action))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out[o.str("category_id")] = o.str("category_name")
        }
        return out
    }

    private suspend fun section(
        base: String, u: String, p: String,
        catAction: String, listAction: String,
        onBatch: suspend (List<ItemEntity>) -> Unit,
        map: (JSONObject, String) -> ItemEntity
    ) {
        val cats = categories(base, u, p, catAction)
        val arr = JSONArray(call(base, u, p, listAction))
        val batch = ArrayList<ItemEntity>(500)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val g = cats[o.str("category_id")].orEmpty().ifBlank { "Uncategorized" }
            batch += map(o, g)
            if (batch.size >= 500) {
                onBatch(batch.toList())
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) onBatch(batch.toList())
    }

    suspend fun import(p: PlaylistEntity, onBatch: suspend (List<ItemEntity>) -> Unit) {
        val base = baseOf(p)
        val u = p.username
        val pw = p.password

        // Live (errors here = wrong credentials, so let them surface)
        section(base, u, pw, "get_live_categories", "get_live_streams", onBatch) { o, g ->
            ItemEntity(
                playlistId = p.id, kind = Kind.LIVE, name = o.str("name"), groupTitle = g,
                logo = o.str("stream_icon"),
                streamUrl = "$base/live/$u/$pw/${o.str("stream_id")}.m3u8",
                tvgId = o.str("epg_channel_id")
            )
        }
        // Movies (optional)
        try {
            section(base, u, pw, "get_vod_categories", "get_vod_streams", onBatch) { o, g ->
                val ext = o.str("container_extension").ifEmpty { "mp4" }
                ItemEntity(
                    playlistId = p.id, kind = Kind.MOVIE, name = o.str("name"), groupTitle = g,
                    logo = o.str("stream_icon"),
                    streamUrl = "$base/movie/$u/$pw/${o.str("stream_id")}.$ext",
                    tvgId = ""
                )
            }
        } catch (_: Exception) { }
        // Series (optional) - episodes are fetched on demand
        try {
            section(base, u, pw, "get_series_categories", "get_series", onBatch) { o, g ->
                ItemEntity(
                    playlistId = p.id, kind = Kind.SERIES, name = o.str("name"), groupTitle = g,
                    logo = o.str("cover"),
                    streamUrl = "series:${o.str("series_id")}",
                    tvgId = ""
                )
            }
        } catch (_: Exception) { }
    }

    suspend fun episodes(p: PlaylistEntity, seriesId: String): List<Episode> = withContext(Dispatchers.IO) {
        val base = baseOf(p)
        val o = JSONObject(call(base, p.username, p.password, "get_series_info", "&series_id=$seriesId"))
        val eps = o.optJSONObject("episodes") ?: return@withContext emptyList()
        val out = ArrayList<Episode>()
        val seasons = eps.keys().asSequence().sortedBy { it.toIntOrNull() ?: 0 }.toList()
        for (s in seasons) {
            val arr = eps.optJSONArray(s) ?: continue
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                val ext = e.str("container_extension").ifEmpty { "mp4" }
                out += Episode(
                    "S$s E${e.str("episode_num")} · ${e.str("title")}",
                    "$base/series/${p.username}/${p.password}/${e.str("id")}.$ext"
                )
            }
        }
        out
    }
}
