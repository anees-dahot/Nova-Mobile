package com.anees.novamobile.ui.player

import com.anees.novamobile.data.model.HistoryEntry
import com.anees.novamobile.data.model.MediaCard
import com.anees.novamobile.data.model.MediaType
import com.anees.novamobile.ui.player.PlaybackRules.Resume
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRulesTest {
    private val card = MediaCard(id = 1, title = "Show", overview = "", posterUrl = null, backdropUrl = null, year = "2020", rating = 0.0, type = MediaType.SERIES)
    private fun entry(season: Int, episode: Int, pos: Long) = HistoryEntry(card, season, episode, pos, 1_000_000)

    @Test fun nextUntriedWrapsToEarlierSources() {
        val tried = setOf(3, 4)
        assertEquals(0, PlaybackRules.nextUntried(5, 3) { it in tried })
        assertEquals(1, PlaybackRules.nextUntried(5, 1) { it in tried })
        assertEquals(0, PlaybackRules.nextUntried(5, 5) { it in tried })
    }

    @Test fun nextUntriedEndsWhenAllTried() = assertEquals(3, PlaybackRules.nextUntried(3, 1) { true })

    @Test fun latestEntryResumesByPosition() =
        assertEquals(Resume(ms = 500_000), PlaybackRules.resume(entry(1, 2, 500_000), false, 1, 2, 0.5f))

    @Test fun finishedLatestEntryStartsOver() =
        assertEquals(Resume(), PlaybackRules.resume(entry(1, 2, 960_000), false, 1, 2, 0.96f))

    @Test fun earlierEpisodeResumesFromItsOwnProgress() =
        assertEquals(Resume(fraction = 0.4f), PlaybackRules.resume(entry(1, 3, 500_000), false, 1, 2, 0.4f))

    @Test fun watchedOrUnknownEpisodeStartsOver() {
        assertEquals(Resume(), PlaybackRules.resume(entry(1, 3, 500_000), false, 1, 2, 0.93f))
        assertEquals(Resume(), PlaybackRules.resume(entry(1, 3, 500_000), false, 1, 2, null))
    }

    @Test fun raceEndsSoonWithYourLanguageOrOnlyLongShotsLeft() {
        assertEquals(1_500L, PlaybackRules.raceWaitMs(listOf("hi"), "hi", false))
        assertEquals(1_500L, PlaybackRules.raceWaitMs(emptyList(), "hi", true))
        assertEquals(2_500L, PlaybackRules.raceWaitMs(listOf("it", "en"), null, false))
    }

    @Test fun raceKeepsLookingForTheWantedLanguage() {
        assertEquals(null, PlaybackRules.raceWaitMs(listOf("it", "en"), "hi", false))
        assertEquals(null, PlaybackRules.raceWaitMs(listOf("en"), null, false))
    }
}
