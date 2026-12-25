package com.anees.novamobile.data

import com.anees.novamobile.data.api.NetPace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class NetPaceTest {
    @Before @After fun clean() = NetPace.reset()

    @Test fun normalConnectionKeepsLimits() {
        repeat(20) { NetPace.note(200) }
        assertEquals(30_000L, NetPace.scale(30_000))
    }

    @Test fun slowSitesStretchLimitsDespiteFastOnes() {
        repeat(10) { NetPace.note(200) }
        repeat(6) { NetPace.note(4_500) }
        assertEquals(60_000L, NetPace.scale(30_000))
    }

    @Test fun oneSlowSiteIsNotEnoughAndItRecovers() {
        repeat(8) { NetPace.note(200) }; NetPace.note(5_000)
        assertEquals(1.0, NetPace.factor, 0.0)
        repeat(16) { NetPace.note(5_000) }
        assertEquals(2.0, NetPace.factor, 0.0)
        repeat(16) { NetPace.note(200) }
        assertEquals(1.0, NetPace.factor, 0.0)
    }
}
