package com.anees.novamobile.download

/**
 * When to stop believing in a link that gives nothing. A dead host looks just like network trouble (timeout,
 * refused, reset), so "keep retrying" sat at 0 B forever: with a working connection, a few tries without a
 * single new byte mean the link is dead and another source is asked; a few sources without a byte end it.
 */
internal class LinkPatience(private val restarts: Int = 1, private val switches: Int = 3) {
    enum class Next { RECONNECT, SWITCH, GIVE_UP }
    private class Run(var stalls: Int = 0, var switched: Int = 0)
    private val runs = HashMap<String, Run>()

    /** [id] went a whole stall period (or a failed try) without new bytes. [online]: the phone's own connection works. */
    @Synchronized fun nothing(id: String, online: Boolean): Next {
        if (!online) return Next.RECONNECT
        val r = runs.getOrPut(id) { Run() }
        if (++r.stalls <= restarts) return Next.RECONNECT
        r.stalls = 0
        if (++r.switched <= switches) return Next.SWITCH
        runs.remove(id)
        return Next.GIVE_UP
    }

    /** New bytes arrived, or the user asked for a fresh start. */
    @Synchronized fun reset(id: String) { runs.remove(id) }
}
