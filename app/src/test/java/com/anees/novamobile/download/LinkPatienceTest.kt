package com.anees.novamobile.download

import com.anees.novamobile.download.LinkPatience.Next.*
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkPatienceTest {
    @Test fun deadLinkSwitchesThenGivesUp() {
        val p = LinkPatience(restarts = 2, switches = 2)
        val got = List(9) { p.nothing("a", online = true) }
        assertEquals(listOf(RECONNECT, RECONNECT, SWITCH, RECONNECT, RECONNECT, SWITCH, RECONNECT, RECONNECT, GIVE_UP), got)
    }

    @Test fun offlineNeverCounts() {
        val p = LinkPatience(restarts = 1, switches = 1)
        repeat(20) { assertEquals(RECONNECT, p.nothing("a", online = false)) }
        assertEquals(RECONNECT, p.nothing("a", online = true))
        assertEquals(SWITCH, p.nothing("a", online = true))
    }

    @Test fun progressStartsOverAndIdsAreSeparate() {
        val p = LinkPatience(restarts = 1, switches = 1)
        p.nothing("a", true)
        assertEquals(RECONNECT, p.nothing("b", true))
        p.reset("a")
        assertEquals(RECONNECT, p.nothing("a", true))
        assertEquals(SWITCH, p.nothing("b", true))
    }
}
