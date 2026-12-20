package com.anees.novamobile.data.api

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * DNS for every scraper request:
 *  - answers cached 5 min (sources hit the same few hosts dozens of times per search)
 *  - IPv4 first: OkHttp 4 tries addresses one after another, so a dead IPv6 route cost a full
 *    connect timeout before the working IPv4 address was tried
 *  - ISP blocks (Jio / Airtel answer blocked sites with a sinkhole or nothing): asks DNS-over-HTTPS
 *    (Cloudflare, Google by IP) instead, so the source still resolves
 *  - a stale answer beats no answer when the lookup itself fails (flaky network)
 */
object FastDns : Dns {
    private const val TTL_MS = 5 * 60_000L
    private const val FAIL_TTL_MS = 30_000L
    private class Entry(val until: Long, val ips: List<InetAddress>)
    private val cache = ConcurrentHashMap<String, Entry>()

    /** Plain client (system DNS) for the DoH calls themselves; endpoints are IPs, so no lookup recursion. */
    private val doh by lazy {
        OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).build()
    }
    /** DoH providers by IP (no lookup recursion). [json]: Cloudflare / Google JSON answers; else RFC 8484 wire format. */
    internal class Doh(val name: String, val url: String, val json: Boolean)
    internal val PROVIDERS = listOf(
        Doh("Cloudflare", "https://1.1.1.1/dns-query", true), Doh("Google", "https://8.8.8.8/resolve", true),
        Doh("Quad9", "https://9.9.9.9/dns-query", false), Doh("AdGuard", "https://94.140.14.14/dns-query", false))

    /** Settings: 0 Auto (system, DoH when blocked), 1 System only, 2.. always DoH starting at PROVIDERS[mode - 2]. */
    @Volatile internal var mode = -1
    fun applyMode(m: Int) { mode = m; cache.clear(); preferDoh.clear() }
    private fun curMode(): Int {
        if (mode < 0) mode = runCatching { com.anees.novamobile.data.local.LocalStore.settings().dnsMode }.getOrDefault(0)
        return mode
    }

    /** Test hook: replace the system resolver. */
    internal var system: Dns = Dns.SYSTEM
    internal var dohLookup: (String) -> List<InetAddress> = ::dohResolve
    internal var now: () -> Long = System::currentTimeMillis

    /** Hosts whose carrier answer led to a failed/forged connection (block page on a public IP): DoH first. */
    private const val PIN_MS = 24 * 3_600_000L   // a pin expires after a day: the block may be lifted
    private val preferDoh = ConcurrentHashMap<String, Long>()
    private fun pinned(h: String): Boolean {
        val until = preferDoh[h] ?: return false
        if (now() < until) return true
        preferDoh.remove(h); return false
    }

    /**
     * A connection to [hostname] failed in a way a carrier DNS block causes (refused, reset, wrong
     * certificate). Returns true the first time, after switching the host to DoH, so the caller retries once.
     */
    fun suspectBlock(hostname: String): Boolean {
        if (curMode() == 1 || !isName(hostname) || pinned(hostname)) return false
        preferDoh[hostname] = now() + PIN_MS
        cache.remove(hostname)
        return true
    }

    private fun isName(h: String) = h.contains('.') && !h.all { it.isDigit() || it == '.' || it == ':' }

    override fun lookup(hostname: String): List<InetAddress> {
        val t = now()
        cache[hostname]?.let { if (t < it.until) return it.ips.ifEmpty { throw UnknownHostException(hostname) } }
        val m = curMode()
        if (m == 1) return systemLookup(hostname, t)
        if ((m >= 2 || pinned(hostname)) && isName(hostname)) runCatching { dohLookup(hostname) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
            cache[hostname] = Entry(t + TTL_MS, it); return it
        }
        return systemLookup(hostname, t)
    }

    private fun systemLookup(hostname: String, t: Long): List<InetAddress> {
        val m = curMode()
        val sysResult = runCatching { system.lookup(hostname) }
        val sys = sysResult.getOrDefault(emptyList())
        val ips = sys.filterNot { blocked(it) }.ifEmpty {
            // Nothing usable from the ISP resolver: try DoH (skip for local names / raw IPs)
            if (isName(hostname) && m != 1) runCatching { dohLookup(hostname) }.getOrDefault(emptyList()) else sys
        }
        if (ips.isEmpty()) {
            cache[hostname]?.ips?.takeIf { it.isNotEmpty() }?.let { return it }   // stale beats nothing
            // Lookup itself threw (offline / network switching): don't remember the failure, retry next call
            if (sysResult.isSuccess) cache[hostname] = Entry(t + FAIL_TTL_MS, emptyList())
            throw UnknownHostException(hostname)
        }
        val sorted = ips.sortedBy { if (it is Inet4Address) 0 else 1 }
        cache[hostname] = Entry(t + TTL_MS, sorted)
        return sorted
    }

    /** Forget a host (its address stopped answering). */
    fun forget(hostname: String) { cache.remove(hostname) }

    /** Sinkhole answers ISPs give for blocked sites: loopback, 0.0.0.0, private ranges. */
    internal fun blocked(a: InetAddress): Boolean =
        a.isAnyLocalAddress || a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress ||
            a.address.let { it.size == 4 && (it[0].toInt() and 0xFF == 100 && it[1].toInt() and 0xC0 == 64) }   // 100.64/10 carrier NAT

    private fun dohResolve(host: String): List<InetAddress> {
        val first = (curMode() - 2).coerceAtLeast(0)
        for (d in PROVIDERS.drop(first) + PROVIDERS.take(first)) {
            val ips = runCatching { if (d.json) dohJson(d, host) else dohWire(d, host) }.getOrDefault(emptyList()).filterNot { blocked(it) }
            if (ips.isNotEmpty()) return ips
        }
        return emptyList()
    }

    private fun dohJson(d: Doh, host: String): List<InetAddress> =
        doh.newCall(Request.Builder().url("${d.url}?name=$host&type=A").header("Accept", "application/dns-json").build()).execute().use { r ->
            if (!r.isSuccessful) return@use emptyList()
            val answers = JSONObject(r.body?.string() ?: "").optJSONArray("Answer") ?: return@use emptyList()
            (0 until answers.length()).mapNotNull { answers.optJSONObject(it) }
                .filter { it.optInt("type") == 1 }
                .mapNotNull { a -> runCatching { InetAddress.getByAddress(host, parseV4(a.optString("data"))) }.getOrNull() }
        }

    private fun dohWire(d: Doh, host: String): List<InetAddress> {
        val q = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(dnsQuery(host))
        return doh.newCall(Request.Builder().url("${d.url}?dns=$q").header("Accept", "application/dns-message").build()).execute().use { r ->
            if (!r.isSuccessful) emptyList() else parseAnswer(host, r.body?.bytes() ?: ByteArray(0))
        }
    }

    /** RFC 1035 query for [host] A records. */
    internal fun dnsQuery(host: String): ByteArray {
        val o = java.io.ByteArrayOutputStream()
        o.write(byteArrayOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))   // id 0, recursion desired, 1 question
        host.split('.').forEach { l -> o.write(l.length); o.write(l.toByteArray()) }
        o.write(byteArrayOf(0, 0, 1, 0, 1))                           // end, type A, class IN
        return o.toByteArray()
    }

    /** A records of a DNS response (names skipped, compression handled). */
    internal fun parseAnswer(host: String, b: ByteArray): List<InetAddress> {
        if (b.size < 12) return emptyList()
        fun u16(i: Int) = (b[i].toInt() and 0xFF shl 8) or (b[i + 1].toInt() and 0xFF)
        fun skipName(start: Int): Int {
            var i = start
            while (i < b.size) { val l = b[i].toInt() and 0xFF; if (l == 0) return i + 1; if (l >= 0xC0) return i + 2; i += l + 1 }
            return b.size
        }
        if (u16(2) and 0x000F != 0) return emptyList()   // rcode: NXDOMAIN, SERVFAIL...
        var i = 12
        repeat(u16(4)) { i = skipName(i) + 4 }
        val out = mutableListOf<InetAddress>()
        repeat(u16(6)) {
            i = skipName(i)
            if (i + 10 > b.size) return out
            val type = u16(i); val len = u16(i + 8); i += 10
            if (type == 1 && len == 4 && i + 4 <= b.size) out += InetAddress.getByAddress(host, b.copyOfRange(i, i + 4))
            i += len
        }
        return out
    }

    private fun parseV4(s: String): ByteArray {
        val p = s.split('.').map { it.toInt() }
        require(p.size == 4 && p.all { it in 0..255 })
        return ByteArray(4) { p[it].toByte() }
    }
}
