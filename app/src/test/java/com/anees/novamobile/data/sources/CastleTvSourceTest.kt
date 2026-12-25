package com.anees.novamobile.data.sources

import com.anees.novamobile.data.sources.castle.CastleTvSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class CastleTvSourceTest {
    @Test fun `height is that of the resolution handed out, not the best listed`() {
        val data = JSONObject("""{"videos":[{"resolution":1,"resolutionDescription":"SD 480P"},
            {"resolution":2,"resolutionDescription":"HD 720P"},{"resolution":3,"resolutionDescription":"FHD 1080P"}]}""")
        assertEquals(720, CastleTvSource.heightOf(data, 2))
    }
}
