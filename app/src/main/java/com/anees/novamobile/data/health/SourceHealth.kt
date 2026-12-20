package com.anees.novamobile.data.health

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * How well each source (provider) and file host has been answering: success / failure weights that decay,
 * so last week's outage fades and recent results count most; average time to resolve; last failure.
 * Ordering uses it (failing sources sink, never get switched off), Settings and the source picker show it.
 */
object SourceHealth {
    /** Weights: each new result shrinks the old ones by this much. */
    private const val STEP_DECAY = 0.85
    /** Weights also halve over this long without results. */
    private const val HALF_LIFE_MS = 3 * 24 * 3_600_000L
    /** Demoted (tried last): clearly failing, judged on at least this much recent evidence. */
    private const val DEMOTE_BELOW = 0.35
    private const val DEMOTE_MIN_WEIGHT = 2.5

    data class Stat(var ok: Double = 0.0, var fail: Double = 0.0, var ms: Double = 0.0, var lastFail: Long = 0, var at: Long = 0)

    internal var now: () -> Long = System::currentTimeMillis
    /** Test hook; null = LocalStore. */
    internal var load: () -> String? = { com.anees.novamobile.data.local.LocalStore.healthJson() }
    internal var save: (String) -> Unit = { com.anees.novamobile.data.local.LocalStore.saveHealthJson(it) }

    private val gson = Gson()
    private var stats: MutableMap<String, Stat>? = null

    @Synchronized private fun book(): MutableMap<String, Stat> = stats ?: (runCatching {
        gson.fromJson<MutableMap<String, Stat>>(load(), object : TypeToken<MutableMap<String, Stat>>() {}.type)
    }.getOrNull() ?: mutableMapOf()).also { stats = it }

    @Synchronized private fun persist() { runCatching { save(gson.toJson(stats)) } }

    /** [name] is a provider name, or "@host" for a file host. */
    @Synchronized fun record(name: String, ok: Boolean, ms: Long = 0) {
        val s = book().getOrPut(name) { Stat() }
        val t = now()
        age(s, t)
        s.ok *= STEP_DECAY; s.fail *= STEP_DECAY
        if (ok) s.ok += 1 else { s.fail += 1; s.lastFail = t }
        if (ok && ms > 0) s.ms = if (s.ms <= 0) ms.toDouble() else s.ms * 0.7 + ms * 0.3
        s.at = t
        persist()
    }

    /** Time to resolve alone (a successful search noted elsewhere). */
    @Synchronized fun latency(name: String, ms: Long) {
        if (ms <= 0) return
        val s = book().getOrPut(name) { Stat() }
        s.ms = if (s.ms <= 0) ms.toDouble() else s.ms * 0.7 + ms * 0.3
        persist()
    }

    private fun age(s: Stat, t: Long) {
        if (s.at <= 0 || t <= s.at) return
        val f = Math.pow(0.5, (t - s.at).toDouble() / HALF_LIFE_MS)
        s.ok *= f; s.fail *= f
    }

    private fun weights(name: String): Pair<Double, Double>? = synchronized(this) {
        val s = book()[name] ?: return null
        val f = if (s.at > 0 && now() > s.at) Math.pow(0.5, (now() - s.at).toDouble() / HALF_LIFE_MS) else 1.0
        s.ok * f to s.fail * f
    }

    /** 0..1, unknown = 0.5 (a little optimism, so a new source gets tried). Null when never seen. */
    fun rate(name: String): Double? = weights(name)?.let { (ok, fail) -> (ok + 1) / (ok + fail + 2) }

    /** Percent for display, null when there is no data. */
    fun percent(name: String): Int? = weights(name)?.takeIf { it.first + it.second >= 0.5 }?.let { rate(name)!!.times(100).toInt() }

    fun demoted(name: String): Boolean = weights(name)?.let { (ok, fail) -> ok + fail >= DEMOTE_MIN_WEIGHT && rate(name)!! < DEMOTE_BELOW } == true

    fun avgMs(name: String): Long = synchronized(this) { book()[name]?.ms?.toLong() ?: 0 }
    fun lastFail(name: String): Long = synchronized(this) { book()[name]?.lastFail ?: 0 }

    /** Higher = try / prefer first: health, a little for speed. Demoted ones sort below everything. */
    fun rank(name: String): Double {
        val speed = avgMs(name).takeIf { it > 0 }?.let { 0.15 * (1 - (it / 20_000.0).coerceIn(0.0, 1.0)) } ?: 0.0
        return (rate(name) ?: 0.5) + speed - (if (demoted(name)) 10.0 else 0.0)
    }

    fun host(url: String) = "@" + url.substringAfter("://").substringBefore("/").substringBefore(":").lowercase()

    /** Every name with data, best first. */
    fun all(): List<String> = synchronized(this) { book().keys.toList() }.sortedByDescending { rank(it) }

    @Synchronized fun reset() { stats = mutableMapOf(); persist() }
}
