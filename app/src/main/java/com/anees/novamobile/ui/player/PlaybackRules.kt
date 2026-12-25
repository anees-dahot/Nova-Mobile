package com.anees.novamobile.ui.player

import com.anees.novamobile.data.model.HistoryEntry

/** The player's decisions that need no Android, so they can be tested. */
object PlaybackRules {
    /** Longest wait for slow pages that mostly fail, once something can play. */
    const val LONG_SHOT_MS = 1_500L

    /**
     * How much longer to look for a richer stream once one with [langs] is in: a moment when it already has the
     * [want]ed language or only [longShots] are left, a bit more when it just has several. Null = keep waiting.
     */
    fun raceWaitMs(langs: List<String>, want: String?, longShots: Boolean): Long? = when {
        longShots -> LONG_SHOT_MS
        want != null -> if (want in langs) 1_500L else null
        langs.size >= 2 -> 2_500L
        else -> null
    }

    /**
     * The next source to try: the first one not yet tried from [from], wrapping to the start, so a
     * saved pick or a late race winner failing never skips the earlier ones. [size] when all were tried.
     */
    fun nextUntried(size: Int, from: Int, tried: (Int) -> Boolean): Int =
        (0 until size).map { (from.coerceIn(0, size) + it) % size }.firstOrNull { !tried(it) } ?: size

    /** Where to resume: a position when known, else a share of the duration (known once the video loads). */
    data class Resume(val ms: Long = 0, val fraction: Float = 0f)

    /**
     * [saved] is the title's latest history entry. History keeps only one episode per title, so an
     * earlier half-watched one falls back to its own [episodeProgress]. Finished ones start from 0.
     */
    fun resume(saved: HistoryEntry?, movie: Boolean, season: Int, episode: Int, episodeProgress: Float?): Resume {
        if (saved != null && (movie || (saved.season == season && saved.episode == episode)))
            return if (saved.positionMs > 30_000 && saved.progress < 0.95f) Resume(ms = saved.positionMs) else Resume()
        val f = episodeProgress ?: return Resume()
        // 0.9 is where an episode counts as watched
        return if (!movie && f > 0.02f && f < 0.9f) Resume(fraction = f) else Resume()
    }
}
