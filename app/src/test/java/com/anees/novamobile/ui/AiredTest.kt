package com.anees.novamobile.ui

import com.anees.novamobile.data.model.Episode
import com.anees.novamobile.ui.common.aired
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AiredTest {
    private val today = LocalDate.of(2026, 12, 25)
    private fun ep(date: String?) = Episode(1, "E1", 1, 1, airDate = date)

    @Test fun pastTodayAndUnknownCount() {
        listOf("2026-12-24", "2026-12-25", null, "", "soon").forEach { assertTrue("$it", ep(it).aired(today)) }
    }

    @Test fun futureDoesNot() = assertFalse(ep("2026-12-26").aired(today))
}
