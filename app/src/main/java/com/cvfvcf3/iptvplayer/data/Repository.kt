package com.cvfvcf3.iptvplayer.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

class Repository(private val ctx: Context) {
    val dao = AppDb.get(ctx).dao()

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val xtream = XtreamApi(http)

    private val prefs = ctx.getSharedPreferences("iptv", Context.MODE_PRIVATE)

    var selectedPlaylist: Long
        get() = prefs.getLong("playlist", 0)
        set(v) { prefs.edit().putLong("playlist", v).apply() }

    // ---- parental PIN (stored hashed) ----
    fun hasPin() = prefs.contains("pin")
    fun setPin(pin: String) { prefs.edit().putString("pin", hash(pin)).apply() }
    fun checkPin(pin: String) = prefs.getString("pin", null) == hash(pin)
    private fun hash(s: String) =
        MessageDigest.getInstance("SHA-256").digest("iptv:$s".toByteArray())
            .joinToString("") { "%02x".format(it) }

    // ---- IO ----
    private fun open(url: String): InputStream =
        if (url.startsWith("content://")) {
            ctx.contentResolver.openInputStream(Uri.parse(url)) ?: error("Cannot open file")
        } else {
            val r = http.newCall(Request.Builder().url(url).header("User-Agent", "VLC/3.0.18 LibVLC/3.0.18").build()).execute()
            if (!r.isSuccessful) {
                r.close()
                error("HTTP ${r.code}")
            }
            r.body!!.byteStream()
        }

    suspend fun importPlaylist(id: Long, progress: (String) -> Unit): Int = withContext(Dispatchers.IO) {
        val p = dao.playlist(id) ?: return@withContext 0
        dao.clearItems(id)
        var count = 0
        val sink: suspend (List<ItemEntity>) -> Unit = {
            dao.insertItems(it)
            count += it.size
            progress("Imported $count items…")
        }
        var epg = p.epgUrl
        if (p.type == "XTREAM") {
            xtream.import(p, sink)
            if (epg.isBlank()) {
                epg = "${p.url.trim().trimEnd('/')}/xmltv.php?username=${p.username}&password=${p.password}"
            }
        } else {
            open(p.url).bufferedReader().use { r ->
                M3uParser.parse(r, id, 500, sink)?.let { if (epg.isBlank()) epg = it }
            }
        }
        dao.updatePlaylist(p.copy(epgUrl = epg, updatedAt = System.currentTimeMillis()))
        count
    }

    suspend fun refreshEpg(url: String, progress: (String) -> Unit) = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext
        val now = System.currentTimeMillis()
        dao.clearEpg()
        var n = 0
        val b = open(url).buffered()
        b.mark(2)
        val m1 = b.read()
        val m2 = b.read()
        b.reset()
        val stream: InputStream = if (m1 == 0x1f && m2 == 0x8b) GZIPInputStream(b) else b
        stream.use {
            XmltvParser.parse(it, now - 3 * 3_600_000L, now + 48 * 3_600_000L) { batch ->
                dao.insertEpg(batch)
                n += batch.size
                progress("EPG: $n programmes")
            }
        }
    }
}
