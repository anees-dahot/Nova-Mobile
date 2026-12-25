package com.anees.novamobile.download

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedFileTest {
    private fun file(key: String) = SavedFile(false, emptySet(), key, "A")
    private fun list(provider: String, vararg tracks: String) = SavedFile(true, tracks.toSet(), null, provider)

    @Test fun freshLinkToTheSameDataKeepsIt() {
        assertTrue(file("k").continuedBy(file("k")))
        assertTrue(list("A", "0.0.1", "0.1.0").continuedBy(list("A", "0.1.0", "0.0.1")))
    }

    @Test fun otherDataReplacesIt() {
        assertFalse(file("k").continuedBy(file("other")))
        assertFalse(file("k").continuedBy(list("A", "0.0.1")))
        assertFalse(list("A", "0.0.1").continuedBy(file("k")))
        assertFalse(list("A", "0.0.1").continuedBy(list("A", "0.0.2")))
        assertFalse(list("A", "0.0.1").continuedBy(list("B", "0.0.1")))
    }
}
