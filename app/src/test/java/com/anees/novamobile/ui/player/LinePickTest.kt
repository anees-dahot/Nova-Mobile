package com.anees.novamobile.ui.player

import com.anees.novamobile.ui.player.LinePick.Line
import org.junit.Assert.assertEquals
import org.junit.Test

class LinePickTest {
    private val lines = (0..99).map { Line(it * 5_000L, "line $it") }

    @Test fun nothingToList() = assertEquals(LinePick.Picks(emptyList(), -1), LinePick.around(emptyList(), 0, 0, 60_000))

    @Test fun nearestCountsTheOffset() {
        val p = LinePick.around(lines, 250_000, 10_000, 60_000)
        assertEquals("line 48", p.lines[p.nearest].text)
    }

    @Test fun leavesOutLinesBeyondTheLimit() {
        val p = LinePick.around(lines, 250_000, 0, 60_000)
        assertEquals(190_000L, p.lines.first().startMs)
        assertEquals(310_000L, p.lines.last().startMs)
    }

    @Test fun capsTheCountAroundNearest() {
        val p = LinePick.around(lines, 250_000, 0, 600_000)
        assertEquals(40, p.lines.size)
        assertEquals(20, p.nearest)
        val start = LinePick.around(lines, 0, 0, 600_000)
        assertEquals(0, start.nearest)
        assertEquals(40, start.lines.size)
    }

    @Test fun offsetSignAndLimits() {
        assertEquals(2_000L, LinePick.offsetFor(12_000, 10_000, 60_000))
        assertEquals(-2_000L, LinePick.offsetFor(8_000, 10_000, 60_000))
        assertEquals(60_000L, LinePick.offsetFor(200_000, 10_000, 60_000))
        assertEquals(-60_000L, LinePick.offsetFor(0, 200_000, 60_000))
    }
}
