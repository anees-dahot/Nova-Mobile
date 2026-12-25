package com.anees.novamobile.ui.settings

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import com.anees.novamobile.BuildConfig
import com.anees.novamobile.R
import com.anees.novamobile.data.local.LocalStore
import com.anees.novamobile.data.local.Settings
import com.anees.novamobile.data.local.subtitleDp
import com.anees.novamobile.ui.common.ActionSheet
import com.anees.novamobile.ui.common.Parts
import com.anees.novamobile.ui.common.Ui
import com.anees.novamobile.ui.common.dp
import com.anees.novamobile.ui.common.TabPage

/** Settings: one rounded card per section; switches for on/off, a chevron where something opens. */
class SettingsFragment : Fragment(), TabPage {

    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private var card: LinearLayout? = null
    /** Row last used, to give it focus back after a redraw. */
    private var lastRow: String? = null

    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        val ctx = requireContext()
        list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, 40.dp) }
        scroll = ScrollView(ctx).apply {
            setBackgroundColor(0xFF000000.toInt())
            isVerticalScrollBarEnabled = false
            isClickable = true   // the tabs below must not get taps
            addView(list)
        }
        return scroll
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) = render()

    /** Redraw in place: same scroll position, focus back on the row just used. */
    private fun refresh() {
        val y = scroll.scrollY
        render()
        scroll.scrollTo(0, y)
        val row = lastRow?.let { list.findViewWithTag<View>(it) } ?: return
        row.requestFocus()
        val a11y = requireContext().getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
        if (a11y.isTouchExplorationEnabled) row.post { row.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun render() {
        list.removeAllViews()
        card = null
        list.addView(Parts.header(requireContext(), "Settings") { parentFragmentManager.popBackStack() })
        val s = LocalStore.settings()

        section("Playback")
        val boosts = listOf("Off", "+6 dB", "+10 dB", "+15 dB")
        choice("Volume Boost", boosts[s.volumeBoost]) { pick("Volume Boost", boosts, s.volumeBoost) { save(s.copy(volumeBoost = it)) } }
        toggle("Autoplay Next Episode", s.autoplayNext) { save(s.copy(autoplayNext = !s.autoplayNext)) }
        toggle("Skip Anime Filler", s.skipFiller, "Next episode jumps over filler and recaps.") { save(s.copy(skipFiller = !s.skipFiller)) }
        toggle("Swipe Gestures", s.gestures, "Swipe the left side for brightness, the right side for volume, sideways to seek. Hold for 2×, pinch to fill the screen.") { save(s.copy(gestures = !s.gestures)) }
        toggle("Picture-in-Picture", s.autoPip, "Leaving the player while a video plays keeps it going in a small window.") { save(s.copy(autoPip = !s.autoPip)) }

        section("Subtitles")
        toggle("Subtitles", s.subtitlesOn) { save(s.copy(subtitlesOn = !s.subtitlesOn)) }
        val sizes = com.anees.novamobile.data.local.SUBTITLE_SIZES
        val sizeNow = s.subtitleDp
        choice("Subtitle Size", sizeNow.toString()) {
            pick("Subtitle Size", sizes.map { if (it == 22) "22  ·  default" else it.toString() }, sizes.indexOf(sizeNow)) { save(s.copy(subtitleSize = sizes[it])) }
        }
        val subColors = listOf("White", "Yellow", "Cyan", "Green")
        choice("Subtitle Color", subColors[s.subtitleColor.coerceIn(0, 3)]) { pick("Subtitle Color", subColors, s.subtitleColor) { save(s.copy(subtitleColor = it)) } }
        val subBgs = listOf("Outline", "Dim Box", "Solid Box")
        choice("Subtitle Background", subBgs[s.subtitleBg.coerceIn(0, 2)], "A box makes them readable on bright scenes.") { pick("Subtitle Background", subBgs, s.subtitleBg) { save(s.copy(subtitleBg = it)) } }
        val subPos = listOf("Bottom" to 0.08f, "Raised" to 0.15f, "High" to 0.24f)
        val posNow = subPos.indexOfFirst { kotlin.math.abs(it.second - s.subtitleBottom) < 0.005f }
        choice("Subtitle Position", if (posNow >= 0) subPos[posNow].first else "Custom  ·  ${(s.subtitleBottom * 100).toInt()}% up",
            "In the player, drag the subtitles up or down to put them anywhere.") {
            pick("Subtitle Position", subPos.map { it.first }, posNow) { save(s.copy(subtitleBottom = subPos[it].second)) }
        }

        section("Video")
        val maxQs = listOf(720 to "720p", 1080 to "1080p", 2160 to "4K")
        choice("Max Quality", maxQs.firstOrNull { it.first == s.maxQuality }?.second ?: "1080p", "Streams below 720p are skipped while better sources are available.") {
            pick("Max Quality", maxQs.map { it.second }, maxQs.indexOfFirst { it.first == s.maxQuality }.coerceAtLeast(0)) {
                save(s.copy(maxQuality = maxQs[it].first))
            }
        }
        val cuts = listOf("Any", "Official length (theatrical)", "Extended / longest cut")
        choice("Movie Cut", cuts[s.prefCut.coerceIn(0, 2)].substringBefore(" (")) { pick("Movie Cut", cuts, s.prefCut.coerceIn(0, 2)) { save(s.copy(prefCut = it)) } }
        toggle("Low-CPU Playback", s.lowCpuMode, "Uses the phone's video chip directly (smoother, less battery) but some streams may not start. Turn it off if that happens.") { save(s.copy(lowCpuMode = !s.lowCpuMode)) }

        section("Downloads")
        choice("Downloads", null) { (activity as? com.anees.novamobile.MainActivity)?.openDownloads() }
        val qualities = listOf("480p (smaller)", "720p", "1080p (best)")
        choice("Download Quality", qualities[s.dlQuality].substringBefore(" ")) { pick("Download Quality", qualities, s.dlQuality) { saveDl(s.copy(dlQuality = it)) } }
        toggle("Wi-Fi Only", s.dlWifiOnly) { saveDl(s.copy(dlWifiOnly = !s.dlWifiOnly)) }
        toggle("Only While Charging", s.dlOnlyCharging, "Great for overnight downloads.") { saveDl(s.copy(dlOnlyCharging = !s.dlOnlyCharging)) }
        val limits = listOf(0, 512, 1024, 2048, 5120)
        fun limitName(k: Int) = when { k == 0 -> "Unlimited"; k < 1024 -> "$k KB/s"; else -> "${k / 1024} MB/s" }
        choice("Download Speed Limit", limitName(s.dlSpeedLimitKb)) {
            pick("Download Speed Limit", limits.map { limitName(it) }, limits.indexOf(s.dlSpeedLimitKb).coerceAtLeast(0)) { i -> save(s.copy(dlSpeedLimitKb = limits[i])) }
        }
        choice("Downloads at Once", s.dlParallel.toString()) { pick("Downloads at Once", listOf("1", "2", "3"), s.dlParallel - 1) { saveDl(s.copy(dlParallel = it + 1)) } }
        toggle("Ask Quality Each Time", s.dlAskQuality) { save(s.copy(dlAskQuality = !s.dlAskQuality)) }
        toggle("Auto-save to Gallery", s.autoSaveGallery) {
            val on = !s.autoSaveGallery
            save(s.copy(autoSaveGallery = on))
            if (on) com.anees.novamobile.download.PublicExport.catchUp(requireContext().applicationContext)
        }
        toggle("Smart Downloads", s.smartDownloads, "Finish a downloaded episode: it's deleted and the next one downloads. New episodes of shows you follow download on their own.") { save(s.copy(smartDownloads = !s.smartDownloads)) }
        if (s.smartDownloads) choice("Keep Next Episodes Ready", s.keepNext.toString()) {
            pick("Keep Next Episodes Ready", listOf("1", "2", "3"), s.keepNext - 1) { save(s.copy(keepNext = it + 1)) }
        }
        toggle("Delete After Watching", s.dlAutoDeleteWatched || s.smartDownloads, if (s.smartDownloads) "Always on with Smart Downloads." else null) { save(s.copy(dlAutoDeleteWatched = !s.dlAutoDeleteWatched)) }
        toggle("Download Finished", s.notifyDownloadDone, "Show a notification.") { save(s.copy(notifyDownloadDone = !s.notifyDownloadDone)) }
        toggle("Download Problems", s.notifyDownloadProblem, "Show a notification.") { save(s.copy(notifyDownloadProblem = !s.notifyDownloadProblem)) }

        section("New episodes")
        choice("Calendar", null) { (activity as? com.anees.novamobile.MainActivity)?.openCalendar() }
        toggle("New Episode Alerts", s.newEpisodeAlerts) {
            val app = requireContext().applicationContext
            save(s.copy(newEpisodeAlerts = !s.newEpisodeAlerts))
            if (!s.newEpisodeAlerts) (activity as? com.anees.novamobile.MainActivity)?.ensureNotificationPermission()
            viewLifecycleOwner.lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.anees.novamobile.calendar.AiringCalendar.reschedule(app) } }
        }
        if (s.newEpisodeAlerts) action("Send Test Alert") {
            val app = requireContext().applicationContext
            val why = com.anees.novamobile.calendar.AiringReceiver.blocker(app)
            if (why == com.anees.novamobile.calendar.AiringReceiver.Blocker.PERMISSION) (activity as? com.anees.novamobile.MainActivity)?.ensureNotificationPermission()
            val msg = if (why == null) com.anees.novamobile.calendar.AiringCalendar.scheduleTest(app) else "Notifications are blocked — allow them first"
            android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
        section("Accounts")
        com.anees.novamobile.sync.Sync.services.forEach { svc ->
            val state = when { !svc.configured -> "Not set up"; svc.loggedIn() -> "Connected"; else -> "Connect" }
            choice(svc.name, state) { account(svc) }
        }
        if (com.anees.novamobile.sync.Sync.services.any { it.loggedIn() }) {
            val last = LocalStore.lastSync().takeIf { it > 0 }?.let { android.text.format.DateUtils.getRelativeTimeSpanString(it).toString() } ?: "never"
            action("Sync Now", "Last synced: $last") {
                android.widget.Toast.makeText(requireContext(), "Syncing…", android.widget.Toast.LENGTH_SHORT).show()
                com.anees.novamobile.sync.Sync.syncNow(requireContext()) { if (isAdded) refresh() }
            }
        }
        section("Sources")
        choice("Sources", "${com.anees.novamobile.ui.player.StreamExtractor.PROVIDERS.size} active") { showSources() }
        choice("Source Health", null) { showHealth() }
        val dnsModes = listOf("Auto (DoH when a site is blocked)", "System only", "Always DoH · Cloudflare", "Always DoH · Google", "Always DoH · Quad9", "Always DoH · AdGuard")
        choice("DNS", dnsModes[s.dnsMode.coerceIn(0, 5)].substringBefore(" (")) {
            pick("DNS", dnsModes, s.dnsMode.coerceIn(0, 5)) { save(s.copy(dnsMode = it)); com.anees.novamobile.data.api.FastDns.applyMode(it) }
        }
        section("App")
        choice("Notification Sound & Style", null) {
            val ctx = requireContext()
            ActionSheet.show(ctx, "Notification settings", listOf(
                "Downloads in progress" to com.anees.novamobile.notify.NotifyChannels.DL_PROGRESS,
                "Finished downloads" to com.anees.novamobile.notify.NotifyChannels.DL_DONE,
                "Download problems" to com.anees.novamobile.notify.NotifyChannels.DL_PROBLEM,
                "New episodes" to com.anees.novamobile.notify.NotifyChannels.NEW_EPISODES,
            ).map { (label, ch) -> ActionSheet.Item(label) { runCatching { startActivity(com.anees.novamobile.notify.NotifyChannels.settingsIntent(ctx, ch)) } } },
                subtitle = "Opens Android's settings for each kind")
        }
        action("Clear Watch History") {
            ActionSheet.show(requireContext(), "Clear watch history?", listOf(
                ActionSheet.Item("Clear") { LocalStore.clearHistory(); Toast.makeText(requireContext(), "History cleared", Toast.LENGTH_SHORT).show() },
                ActionSheet.Item("Cancel")
            ))
        }
        info("Version", BuildConfig.VERSION_NAME)
        action("Check for Updates") { com.anees.novamobile.update.Updater.check(requireActivity(), viewLifecycleOwner.lifecycleScope, manual = true) }
        info("Content", "Family-safe (18+ removed)")
    }

    private fun account(svc: com.anees.novamobile.sync.SyncService) {
        val ctx = requireContext()
        when {
            !svc.configured -> ActionSheet.show(ctx, svc.name, listOf(ActionSheet.Item("OK")),
                subtitle = "Add this service's client ID to local.properties and rebuild (see README)")
            svc.loggedIn() -> ActionSheet.show(ctx, svc.name, listOf(
                ActionSheet.Item("Disconnect") { svc.logout(); refresh() }, ActionSheet.Item("Cancel")))
            svc === com.anees.novamobile.sync.TraktSync -> {
                var sheet: android.app.Dialog? = null
                com.anees.novamobile.sync.TraktSync.startDeviceLogin(
                    show = { code, url ->
                        if (!isAdded) return@startDeviceLogin   // user already left Settings
                        sheet = ActionSheet.show(ctx, "Connect Trakt", listOf(ActionSheet.Item("Open $url") {
                            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                        }), subtitle = "Go to $url and enter:   $code")
                    },
                    done = { ok ->
                        runCatching { sheet?.dismiss() }
                        android.widget.Toast.makeText(ctx, if (ok) "Trakt connected" else "Trakt login didn't finish", android.widget.Toast.LENGTH_SHORT).show()
                        if (ok) com.anees.novamobile.sync.Sync.syncNow(ctx) { if (isAdded) refresh() } else if (isAdded) refresh()
                    })
            }
            else -> svc.login(requireActivity())
        }
    }

    /** Each source: health score and last search time; plus a live test on a known film. */
    private fun showSources() {
        val ctx = requireContext()
        val items = com.anees.novamobile.ui.player.StreamExtractor.ordered().map { p ->
            val ms = LocalStore.providerSpeed(p.name)
            val score = LocalStore.providerScore(p.name)
            val health = when { score >= 10 -> "●"; score >= 0 -> "◐"; else -> "○" }
            ActionSheet.Item("$health  ${p.name}${if (p.multiAudio) "  · multi-audio" else ""}${if (ms > 0) "  · ${"%.1f".format(ms / 1000f)}s" else ""}")
        } + ActionSheet.Item("Test all sources now") { testSources() }
        ActionSheet.show(ctx, "Sources", items, subtitle = "● working  ◐ unsure  ○ failing   ·   list updates from GitHub")
    }

    /** Success rate of every source and file host, recent results weighing most; failing ones are tried last, never switched off. */
    private fun showHealth() {
        val h = com.anees.novamobile.data.health.SourceHealth
        val names = h.all()
        val ago = { t: Long -> if (t <= 0) "" else "  · failed ${(System.currentTimeMillis() - t).let { d -> if (d < 3_600_000) "${d / 60_000 + 1}m" else if (d < 86_400_000) "${d / 3_600_000}h" else "${d / 86_400_000}d" }} ago" }
        fun row(n: String): ActionSheet.Item {
            val pct = h.percent(n) ?: return ActionSheet.Item("○  ${n.removePrefix("@")}  · no data")
            val dot = when { pct >= 75 -> "●"; pct >= 45 -> "◐"; else -> "○" }
            val ms = h.avgMs(n)
            return ActionSheet.Item("$dot  ${n.removePrefix("@")}  $pct%${if (ms > 0) "  · ${"%.1f".format(ms / 1000f)}s" else ""}${if (h.demoted(n)) "  · tried last" else ""}${ago(h.lastFail(n))}")
        }
        val items = mutableListOf<ActionSheet.Item>()
        val srcs = names.filter { !it.startsWith("@") }
        val hosts = names.filter { it.startsWith("@") }
        items += ActionSheet.Item("Sources", header = true)
        items += (com.anees.novamobile.ui.player.StreamExtractor.PROVIDERS.map { it.name }.filter { it !in srcs } + srcs).map { row(it) }
        if (hosts.isNotEmpty()) { items += ActionSheet.Item("File hosts", header = true); items += hosts.map { row(it) } }
        items += ActionSheet.Item("Reset health") { h.reset(); Toast.makeText(requireContext(), "Source health reset", Toast.LENGTH_SHORT).show() }
        ActionSheet.show(requireContext(), "Source health", items, subtitle = "● good  ◐ unsure  ○ failing   ·   failing sources are tried last")
    }

    private fun testSources() {
        val host = com.anees.novamobile.ui.player.Prefetcher.host ?: return
        val ctx = requireContext()
        val target = com.anees.novamobile.ui.player.StreamExtractor.Target(27205, true, 0, 0, title = "Inception", year = 2010)   // Inception
        android.widget.Toast.makeText(ctx, "Testing sources… (about a minute)", android.widget.Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            // Plain lookups four at a time; hidden pages one by one (they share a window)
            val lookups = kotlinx.coroutines.sync.Semaphore(4); val pages = kotlinx.coroutines.sync.Semaphore(1)
            val results = com.anees.novamobile.ui.player.StreamExtractor.PROVIDERS.map { p -> async {
                (if (p.resolver != null) lookups else pages).withPermit {
                    val t0 = System.currentTimeMillis()
                    // One source that throws or hangs is a ✗, not the end of the test
                    val r = kotlinx.coroutines.withTimeoutOrNull(p.budgetMs) {
                        try {
                            if (p.resolver != null) p.resolver.invoke(target)
                            else com.anees.novamobile.ui.player.StreamExtractor.sniffUrl(p, target)?.let {
                                com.anees.novamobile.ui.player.WebStreamSniffer(ctx, host).sniff(it, p.budgetMs) }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                    }
                    val ms = System.currentTimeMillis() - t0
                    LocalStore.reportProvider(p.name, r != null)
                    if (r != null) LocalStore.setProviderSpeed(p.name, ms)
                    (if (r != null) "✓  " else "✗  ") + p.name + "  ${"%.1f".format(ms / 1000f)}s"
                }
            } }.awaitAll()
            if (isAdded) ActionSheet.show(requireContext(), "Test results", results.map { ActionSheet.Item(it) })
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun saveDl(s: Settings) {
        save(s)
        com.anees.novamobile.download.NovaDownloads.applySettings(requireContext())
    }

    private fun save(s: Settings) {
        LocalStore.saveSettings(s)
        refresh()
    }

    private fun pick(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
        ActionSheet.show(requireContext(), title, options.mapIndexed { i, o -> ActionSheet.Item(o, checked = i == selected) { onPick(i) } })
    }

    private fun section(text: String) {
        val ctx = requireContext()
        list.addView(TextView(ctx).apply {
            this.text = text
            textSize = 13f; setTextColor(Ui.TEXT2)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(Parts.EDGE.dp, 20.dp, Parts.EDGE.dp, 8.dp)
            ViewCompat.setAccessibilityHeading(this, true)
        })
        card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = 14f.dp; setColor(Ui.SURFACE) }
            clipToOutline = true
        }
        list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = Parts.EDGE.dp; marginEnd = Parts.EDGE.dp })
    }

    /** On/off: a switch; the whole row toggles it and is read out as a switch. */
    private fun toggle(label: String, on: Boolean, sub: String? = null, onClick: () -> Unit) {
        val row = row(label, sub, onClick)
        row.addView(SwitchCompat(requireContext()).apply {
            isChecked = on
            isClickable = false; isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(Ui.ACCENT, 0xFFB0B0B5.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(0x800A84FF.toInt(), 0x4DFFFFFF))
        })
        ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Switch::class.java.name
                info.isCheckable = true
                info.isChecked = on
            }
        })
    }

    /** Opens a list or another screen: current value (if any) and a chevron. */
    private fun choice(label: String, value: String?, sub: String? = null, onClick: () -> Unit) {
        val row = row(label, sub, onClick)
        if (value != null) row.addView(value(value))
        row.addView(ImageView(requireContext()).apply { setImageResource(R.drawable.ic_chevron); setColorFilter(Ui.TEXT3) },
            LinearLayout.LayoutParams(18.dp, 18.dp).apply { marginStart = 6.dp })
    }

    private fun action(label: String, sub: String? = null, onClick: () -> Unit) { row(label, sub, onClick) }

    private fun info(label: String, value: String) { row(label, null, null).addView(value(value)) }

    private fun value(text: String) = TextView(requireContext()).apply { this.text = text; textSize = 14f; setTextColor(Ui.TEXT2) }

    private fun row(label: String, sub: String?, onClick: (() -> Unit)?): LinearLayout {
        val ctx = requireContext()
        val box = card!!
        if (box.childCount > 0) box.addView(View(ctx).apply { setBackgroundColor(Ui.HAIRLINE) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = 16.dp; marginEnd = 16.dp })
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 52.dp
            setPadding(16.dp, 8.dp, 16.dp, 8.dp)
            tag = label
            if (onClick != null) {
                isFocusable = true
                val tv = android.util.TypedValue()
                ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                setBackgroundResource(tv.resourceId)
                setOnClickListener { lastRow = label; Ui.tick(it); onClick() }
            } else isFocusable = true   // read out as one line
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(ctx).apply { text = label; textSize = 15f; setTextColor(Ui.TEXT) })
                if (sub != null) addView(TextView(ctx).apply { text = sub; textSize = 12.5f; setTextColor(Ui.TEXT2); setPadding(0, 2.dp, 0, 0) })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 12.dp })
        }
        box.addView(row)
        return row
    }
}
