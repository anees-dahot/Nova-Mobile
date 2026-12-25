package com.anees.novamobile

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** Whether any Nova screen is showing: hidden pages and service starts only work reliably while one is. */
object AppVisible : Application.ActivityLifecycleCallbacks {
    private var started = 0
    val now get() = started > 0
    /** Called each time the app comes to the front (main thread). */
    var onShown: (() -> Unit)? = null

    override fun onActivityStarted(a: Activity) { if (started++ == 0) onShown?.invoke() }
    override fun onActivityStopped(a: Activity) { started = (started - 1).coerceAtLeast(0) }
    override fun onActivityCreated(a: Activity, b: Bundle?) {}
    override fun onActivityResumed(a: Activity) {}
    override fun onActivityPaused(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {}
}
