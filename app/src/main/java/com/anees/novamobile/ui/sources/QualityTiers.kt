package com.anees.novamobile.ui.sources

/** Streams grouped by quality tier for the source picker: best tier first, best score first inside a tier. */
object QualityTiers {
    enum class Tier(val label: String) { UHD("4K"), FHD("1080p"), HD("720p"), SD("480p & lower"), UNKNOWN("Unknown") }

    fun tierOf(height: Int): Tier = when {
        height >= 1900 -> Tier.UHD
        height >= 1000 -> Tier.FHD
        height >= 700 -> Tier.HD
        height > 0 -> Tier.SD
        else -> Tier.UNKNOWN
    }

    /** The height an entry is judged at: the tallest within [cap] (your quality setting), else its lowest; 0 when it has none. */
    fun judgedHeight(heights: List<Int>, cap: Int): Int {
        val hs = heights.filter { it > 0 }
        return hs.filter { it <= cap }.maxOrNull() ?: hs.minOrNull() ?: 0
    }

    fun <T> group(items: List<T>, height: (T) -> Int, score: (T) -> Double): List<Pair<Tier, List<T>>> =
        items.groupBy { tierOf(height(it)) }.toSortedMap().map { (t, l) -> t to l.sortedByDescending(score) }

    /** The picker top to bottom: your saved [pick], the good ones by tier, then the [bad] ones; [best] is never a bad one. */
    data class Order<T>(val pick: T?, val tiers: List<Pair<Tier, List<T>>>, val bad: List<T>, val best: T?)

    fun <T> arrange(items: List<T>, height: (T) -> Int, score: (T) -> Double, isPick: (T) -> Boolean, isBad: (T) -> Boolean): Order<T> {
        val pick = items.firstOrNull(isPick)
        val (bad, good) = items.filter { it !== pick }.partition(isBad)
        return Order(pick, group(good, height, score), bad.sortedByDescending(score), items.filterNot(isBad).maxByOrNull(score))
    }
}
