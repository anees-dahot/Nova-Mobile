package com.anees.novamobile.download

/** What a download keeps on disk: a whole file under [cacheKey], or the pieces [tracks] of [provider]'s playlist. */
data class SavedFile(val playlist: Boolean, val tracks: Set<String>, val cacheKey: String?, val provider: String?) {
    /**
     * Whether a new link goes on with this data. If not, the old download has to go first: Media3 joins the track
     * lists of two requests with one id (another source's playlist then came down in every quality at once), and
     * the old file would stay on the phone with nothing pointing at it.
     */
    fun continuedBy(next: SavedFile) = playlist == next.playlist &&
        if (playlist) provider == next.provider && tracks == next.tracks else cacheKey == next.cacheKey
}
