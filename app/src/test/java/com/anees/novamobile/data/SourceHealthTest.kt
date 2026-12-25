package com.anees.novamobile.data

import com.anees.novamobile.calendar.AiringCalendar
import com.anees.novamobile.calendar.AiringEp
import com.anees.novamobile.data.health.SourceHealth
import com.anees.novamobile.data.model.MediaCard
import com.anees.novamobile.data.model.MediaType
import com.anees.novamobile.ui.sources.QualityTiers
import com.anees.novamobile.ui.sources.QualityTiers.Tier
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

class SourceHealthTest {
    private var t = 1_000_000_000_000L
    @Before fun setUp() {
        var saved: String? = null
        SourceHealth.load = { saved }; SourceHealth.save = { saved = it }; SourceHealth.now = { t }
        SourceHealth.reset()
    }

    @Test fun recentResultsOutweighOld() {
        repeat(10) { SourceHealth.record("A", true, 2000) }
        repeat(10) { SourceHealth.record("A", false) }
        assertTrue(SourceHealth.rate("A")!! < 0.3)       // recent failures win
        t += 14 * 24 * 3_600_000L
        assertTrue(SourceHealth.rate("A")!! in 0.4..0.6) // long ago: fades back toward unknown
    }

    @Test fun failingSourceDemotedNotDropped() {
        repeat(6) { SourceHealth.record("Bad", false) }
        repeat(6) { SourceHealth.record("Good", true, 1500) }
        assertTrue(SourceHealth.demoted("Bad")); assertFalse(SourceHealth.demoted("Good"))
        assertEquals(listOf("Good", "Bad"), SourceHealth.all())
        assertTrue(SourceHealth.rank("Unknown") > SourceHealth.rank("Bad"))
    }

    @Test fun tiersBestFirst() {
        assertEquals(Tier.UHD, QualityTiers.tierOf(2160)); assertEquals(Tier.FHD, QualityTiers.tierOf(1080))
        assertEquals(Tier.HD, QualityTiers.tierOf(720)); assertEquals(Tier.SD, QualityTiers.tierOf(480)); assertEquals(Tier.UNKNOWN, QualityTiers.tierOf(0))
        val items = listOf("a" to 480, "b" to 1080, "c" to 1080, "d" to 0, "e" to 2160)
        val score = mapOf("a" to 1.0, "b" to 0.2, "c" to 0.9, "d" to 1.0, "e" to 0.1)
        val g = QualityTiers.group(items, { it.second }, { score[it.first]!! })
        assertEquals(listOf(Tier.UHD, Tier.FHD, Tier.SD, Tier.UNKNOWN), g.map { it.first })
        assertEquals(listOf("c", "b"), g[1].second.map { it.first })
        assertEquals(1080, QualityTiers.judgedHeight(listOf(2160, 1080, 720), 1080))
    }

    @Test fun pickerOrder() {
        val items = listOf("cam" to 2160, "b" to 1080, "c" to 1080, "mine" to 720, "e" to 2160)
        val score = mapOf("cam" to 9.0, "b" to 0.2, "c" to 0.9, "mine" to 0.1, "e" to 0.5)
        fun order(pick: String?, bad: Set<String>) = QualityTiers.arrange(items, { it.second }, { score[it.first]!! },
            isPick = { it.first == pick }, isBad = { it.first in bad })
        val o = order("mine", setOf("cam"))
        assertEquals("mine", o.pick?.first)
        assertEquals(listOf(Tier.UHD to listOf("e"), Tier.FHD to listOf("c", "b")), o.tiers.map { t -> t.first to t.second.map { it.first } })
        assertEquals(listOf("cam"), o.bad.map { it.first })
        assertEquals("c", o.best?.first)
        // A bad saved pick still shows on top, once, and is never best
        val p = order("cam", setOf("cam"))
        assertEquals("cam", p.pick?.first); assertEquals(emptyList<Any>(), p.bad); assertEquals("c", p.best?.first)
        assertEquals(null, order(null, items.map { it.first }.toSet()).best)
    }

    @Test fun countdownText() {
        val zone = TimeZone.getTimeZone("UTC")
        val card = MediaCard(id = 1, title = "x", overview = "", posterUrl = null, backdropUrl = null, year = "", rating = 0.0, type = MediaType.SERIES)
        val now = 1_700_000_000_000L - 1_700_000_000_000L % 86_400_000L + 3_600_000L   // 01:00 UTC
        fun ep(d: Long, exact: Boolean = true) = AiringEp(card, 2, 14, "", now + d, exact)
        assertEquals("S2 E14 airs today 18:30", AiringCalendar.countdown(ep(17 * 3_600_000L + 30 * 60_000L), now, zone))
        assertEquals("S2 E14 in 2d 5h", AiringCalendar.countdown(ep(2 * 86_400_000L + 5 * 3_600_000L), now, zone))
        assertNull(AiringCalendar.countdown(ep(-1000), now, zone))
    }

    @Test fun dnsWireRoundTrip() {
        val q = com.anees.novamobile.data.api.FastDns.dnsQuery("a.test")
        val resp = q.copyOf(q.size).also { it[2] = 0x81.toByte(); it[3] = 0x80.toByte(); it[7] = 1 } +
            byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 1, 2, 3, 4)
        assertEquals("1.2.3.4", com.anees.novamobile.data.api.FastDns.parseAnswer("a.test", resp).single().hostAddress)
    }
}
