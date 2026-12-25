package com.anees.novamobile.data.sources

import android.util.Log
import com.anees.novamobile.data.api.RetrofitClient
import com.anees.novamobile.data.sources.vegamovies.VmHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * One cheap request that tells a live file link from a dead one before it is handed to the player or the
 * downloader. File hosts behind HubCloud & co. often list links that 404 (deleted PixelDrain files, one
 * shared decoy id for every quality), 500 (dead 10Gbps workers) or answer an HTML page: played as is, those
 * sat at 0 B / 0 % while the downloader kept fetching "fresh" copies of the same dead link.
 */
object LinkProbe {
    private val clients = java.util.concurrent.ConcurrentHashMap<Double, okhttp3.OkHttpClient>()
    private val client get() = com.anees.novamobile.data.api.NetPace.factor.let { f -> clients.getOrPut(f) {
        RetrofitClient.base.newBuilder()
            .connectTimeout((5_000 * f).toLong(), TimeUnit.MILLISECONDS).readTimeout((6_000 * f).toLong(), TimeUnit.MILLISECONDS)
            .callTimeout((8_000 * f).toLong(), TimeUnit.MILLISECONDS).build()
    } }

    /**
     * A playlist whose address doesn't say so ("/playlist/123?token=…"): player and downloader tell HLS by "m3u8" in
     * the address and took it for a plain video file, which failed. A fragment marks it; servers never see that part.
     */
    fun playlistUrl(url: String) = if (url.contains("m3u8", ignoreCase = true)) url else "$url#.m3u8"

    private val slowHosts = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun host(url: String) = url.substringAfter("://").substringBefore("/")
    /** Whether a recent probe of this link's host read the first 64 KB under ~40 KB/s (rank it last, don't drop it). */
    fun isSlow(url: String) = slowHosts[host(url)]?.let { System.currentTimeMillis() - it < 10 * 60_000L } == true

    /**
     * Whether a playlist's video really arrives: many sources answer with a fine playlist while the server holding
     * the pieces is dead or unreachable, and the download then sat at 0 B. Reads the first piece's first bytes; any
     * content type goes (pieces are often disguised as images or pages). Unreadable playlists are left to the player.
     */
    suspend fun playlistWorks(url: String, headers: Map<String, String> = emptyMap()): Boolean = withContext(Dispatchers.IO) {
        fun get(u: String) = client.newCall(Request.Builder().url(u).header("User-Agent", VmHttp.UA)
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute()
        val piece = runCatching {
            var at = url
            var found: String? = null
            for (level in 0..1) {   // master playlist, then one quality's
                val text = get(at).use { r -> if (r.isSuccessful) r.body?.string() else null } ?: return@withContext false
                val next = firstEntry(text) ?: break
                at = java.net.URL(java.net.URL(at), next).toString()
                if (!text.contains("#EXT-X-STREAM-INF")) { found = at; break }
            }
            found
        }.getOrElse { return@withContext false } ?: return@withContext true
        val ok = runCatching { get(piece).use { r -> r.isSuccessful && (r.body?.byteStream()?.read() ?: -1) >= 0 } }.getOrDefault(false)
        if (!ok) Log.i("LinkProbe", "playlist fine, pieces dead on ${host(piece)}")
        ok
    }

    /** First address in a playlist (comments and tags skipped). */
    internal fun firstEntry(playlist: String): String? =
        playlist.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }

    /** True when [url] answers 2xx with something that isn't an HTML/JSON error page, and its first bytes arrive in time. */
    suspend fun alive(url: String, headers: Map<String, String> = emptyMap()): Boolean = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val ok = runCatching {
            val rb = Request.Builder().url(url).header("User-Agent", VmHttp.UA).header("Range", "bytes=0-65535")
            headers.forEach { (k, v) -> rb.header(k, v) }
            client.newCall(rb.build()).execute().use { r ->
                if (!r.isSuccessful) return@use false
                val type = r.header("Content-Type").orEmpty().lowercase()
                if (type.startsWith("text/html") || type.contains("json")) return@use false
                val buf = ByteArray(65536)
                val t0 = System.nanoTime()
                val ins = r.body?.byteStream() ?: return@use false
                var n = 0
                while (n < buf.size) { val k = ins.read(buf, n, buf.size - n); if (k < 0) break; n += k }
                val secs = (System.nanoTime() - t0) / 1e9
                // 64 KB took long: under ~40 KB/s
                if (n >= 32 * 1024 && n / 1024.0 / secs.coerceAtLeast(0.001) < 40) slowHosts[host(url)] = System.currentTimeMillis()
                else if (n >= 32 * 1024) slowHosts.remove(host(url))
                n > 0 && !String(buf, 0, minOf(n, 1024), Charsets.ISO_8859_1).trimStart().let { it.startsWith("<", ignoreCase = true) || it.startsWith("{") }
            }
        }.getOrDefault(false)
        com.anees.novamobile.data.health.SourceHealth.record(com.anees.novamobile.data.health.SourceHealth.host(url), ok, System.currentTimeMillis() - t0)
        if (!ok) Log.i("LinkProbe", "dead link on ${url.substringAfter("://").substringBefore("/")}")
        ok
    }
}
