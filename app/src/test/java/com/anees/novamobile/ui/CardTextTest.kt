package com.anees.novamobile.ui

import com.anees.novamobile.data.model.MediaType
import com.anees.novamobile.ui.home.SeeAll
import com.anees.novamobile.ui.home.cardMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardTextTest {
    @Test fun missingPartsLeaveNoGap() {
        assertEquals("★ 9.0", cardMeta("", 9.0))
        assertEquals("2023", cardMeta("2023", 0.0))
        assertEquals("Anime · 2023 · ★ 8.8", cardMeta("2023", 8.8, "Anime"))
    }

    @Test fun chevronOnlyOnExactMatches() {
        assertEquals(SeeAll(lang = "hi"), SeeAll.of("Bollywood", 0))
        assertEquals(SeeAll(type = MediaType.SERIES, sort = "vote_average.desc"), SeeAll.of("Top Rated", SeeAll.SERIES))
        assertEquals(SeeAll(tab = SeeAll.MOVIES), SeeAll.of("Trending Movies", 0))
        assertNull(SeeAll.of("Trending Movies", SeeAll.MOVIES))
        assertNull(SeeAll.of("In Theaters", SeeAll.MOVIES))
        assertNull(SeeAll.of("Top Rated", SeeAll.ANIME))
    }
}
