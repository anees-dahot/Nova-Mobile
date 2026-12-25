package com.anees.novamobile.data.sources

import com.anees.novamobile.data.sources.hub.HubSources
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

class HubSourcesTest {
    @Test fun `download file worker is a candidate after FSL and PixelDrain`() {
        val links = listOf(
            "Download File [4 GB]" to "https://files.x.workers.dev/abc/A Movie.mkv",
            "Download [FSL Server]" to "https://pub.r2.dev/a.mkv",
            "Download [PixelServer]" to "https://pixeldrain.dev/u/abc123",
            "Download [TBOX Server]" to "https://hubcloud.example/tbox",
        )
        assertEquals(
            listOf("https://pub.r2.dev/a.mkv", "https://pixeldrain.dev/api/file/abc123", "https://files.x.workers.dev/abc/A%20Movie.mkv"),
            HubSources.directLinks(links),
        )
    }

    @Test fun `HubCloud button is tried before HubDrive`() {
        val block = Jsoup.parse(
            """<div><a href="https://gate.example/?id=1">Download HubDrive</a>
               <a href="https://gate.example/?id=2">Download HubCloud</a>
               <a href="https://team.example/">Team</a></div>""",
        ).selectFirst("div")!!
        assertEquals(listOf("https://gate.example/?id=2", "https://gate.example/?id=1"), HubSources.releaseLinks(block))
    }

    @Test fun movedDomainOnlyForTheSameSite() {
        assertEquals("https://new19.site.cl", HubSources.movedBase("https://new18.site.cl", "https://new19.site.cl/?t=1"))
        assertEquals("https://site.lol", HubSources.movedBase("https://site.fans", "https://site.lol/"))
        assertEquals("https://new18.site.cl", HubSources.movedBase("https://new18.site.cl", "https://ads.example.com/x"))
        assertEquals("https://new18.site.cl", HubSources.movedBase("https://new18.site.cl", "https://new18.site.cl/home"))
    }
}
