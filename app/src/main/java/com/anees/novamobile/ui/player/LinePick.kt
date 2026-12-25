package com.anees.novamobile.ui.player

import kotlin.math.abs

/** "Pick the line you hear": which subtitle lines to offer, and the timing a tap means. */
object LinePick {
    data class Line(val startMs: Long, val text: String)
    /** [nearest] is the line showing about now; -1 when there are none. */
    data class Picks(val lines: List<Line>, val nearest: Int)

    /** Up to [count] lines around [nowMs], as timed with [offsetMs]; only those a tap can reach within ±[limitMs]. */
    fun around(all: List<Line>, nowMs: Long, offsetMs: Long, limitMs: Long, count: Int = 40): Picks {
        val reach = all.filter { abs(nowMs - it.startMs) <= limitMs }.sortedBy { it.startMs }
        if (reach.isEmpty()) return Picks(reach, -1)
        val near = reach.indices.minByOrNull { abs(reach[it].startMs + offsetMs - nowMs) }!!
        val from = (near - count / 2).coerceIn(0, (reach.size - count).coerceAtLeast(0))
        return Picks(reach.subList(from, minOf(from + count, reach.size)), near - from)
    }

    /** The line is heard at [positionMs]: + shows subtitles later, − earlier. */
    fun offsetFor(positionMs: Long, startMs: Long, limitMs: Long) = (positionMs - startMs).coerceIn(-limitMs, limitMs)
}
