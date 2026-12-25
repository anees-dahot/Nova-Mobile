package com.anees.novamobile.data.api

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Handshake
import java.io.IOException

/**
 * How long this connection takes to open a secure link to a site. Some carriers hold it up for 4-5 seconds for
 * streaming sites while everything else is instant; a source that walks through 5-8 hosts then ran into its time
 * limit and looked empty. Limits are stretched (at most doubled) while that lasts, and go back by themselves.
 */
object NetPace {
    private const val KEEP = 16
    private const val MIN_SAMPLES = 3
    private val recent = ArrayDeque<Long>()
    @Volatile var factor = 1.0; private set

    @Synchronized fun note(handshakeMs: Long) {
        recent.addLast(handshakeMs)
        while (recent.size > KEEP) recent.removeFirst()
        if (recent.size < MIN_SAMPLES) return
        // The slow quarter decides: fast image and API hosts are in here too and would hide it
        val slow = recent.sorted()[recent.size * 3 / 4]
        factor = when { slow < 1_200 -> 1.0; slow < 3_000 -> 1.5; else -> 2.0 }
    }

    fun scale(ms: Long): Long = (ms * factor).toLong()

    @Synchronized internal fun reset() { recent.clear(); factor = 1.0 }

    val listener = EventListener.Factory { object : EventListener() {
        private var since = 0L
        override fun secureConnectStart(call: Call) { since = System.nanoTime() }
        override fun secureConnectEnd(call: Call, handshake: Handshake?) = done()
        // Cut off by a time limit in the middle of it: at least this long
        override fun callFailed(call: Call, ioe: IOException) = done()
        private fun done() { if (since != 0L) { note((System.nanoTime() - since) / 1_000_000); since = 0L } }
    } }
}
