package com.anees.novamobile.ui.settings

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.anees.novamobile.BuildConfig
import com.anees.novamobile.R
import com.anees.novamobile.data.local.LocalStore
import com.anees.novamobile.data.local.Settings
import com.anees.novamobile.data.local.subtitleDp
import com.anees.novamobile.ui.common.ActionSheet
import com.anees.novamobile.ui.common.TabPage

/** Apple TV Settings look: a centred list, label on the left, value on the right. */
class SettingsFragment : Fragment(), TabPage {

    private lateinit var list: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        val ctx = requireContext()
        list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        return ScrollView(ctx).apply {
            setBackgroundColor(0xFF0B0B0D.toInt())
            isVerticalScrollBarEnabled = false
            val dp = resources.displayMetrics.density
            setPadding(0, (56 * dp).toInt(), 0, (40 * dp).toInt())
            clipToPadding = false
            addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((16 * dp).toInt(), 0, (16 * dp).toInt(), 0)
                addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            })
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) = render()

    private fun render() {
        list.removeAllViews()
        list.addView(TextView(requireContext()).apply {
            text = "‹  Settings"; textSize = 22f; setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, 0, (8 * resources.displayMetrics.density).toInt())
            setOnClickListener { parentFragmentManager.popBackStack() }
        })
        val s = LocalStore.settings()
        header("Playback")
        row("Subtitles", if (s.subtitlesOn) "On" else "Off") { save(s.copy(subtitlesOn = !s.subtitlesOn)) }
        val sizes = com.anees.novamobile.data.local.SUBTITLE_SIZES
        val sizeNow = s.subtitleDp
        row("Subtitle Size", sizeNow.toString()) {
            pick("Subtitle Size", sizes.map { if (it == 22) "22  ·  default" else it.toString() }, sizes.indexOf(sizeNow)) { save(s.copy(subtitleSize = sizes[it])) }
        }
        val subColors = listOf("White", "Yellow", "Cyan", "Green")
        row("Subtitle Color", subColors[s.subtitleColor.coerceIn(0, 3)]) { pick("Subtitle Color", subColors, s.subtitleColor) { save(s.copy(subtitleColor = it)) } }
        val subBgs = listOf("Outline", "Dim Box", "Solid Box")
        row("Subtitle Background", subBgs[s.subtitleBg.coerceIn(0, 2)]) { pick("Subtitle Background", subBgs, s.subtitleBg) { save(s.copy(subtitleBg = it)) } }
        val subPos = listOf("Bottom" to 0.08f, "Raised" to 0.15f, "High" to 0.24f)
        val posNow = subPos.indexOfFirst { kotlin.math.abs(it.second - s.subtitleBottom) < 0.005f }
        row("Subtitle Position", if (posNow >= 0) subPos[posNow].first else "Custom  ·  ${(s.subtitleBottom * 100).toInt()}% up") {
            pick("Subtitle Position", subPos.map { it.first }, posNow) { save(s.copy(subtitleBottom = subPos[it].second)) }
        }
        note("In the player, drag the subtitles up or down to put them anywhere. A box makes them readable on bright scenes.")
        val boosts = listOf("Off", "+6 dB", "+10 dB", "+15 dB")
        row("Volume Boost", boosts[s.volumeBoost]) { pick("Volume Boost", boosts, s.volumeBoost) { save(s.copy(volumeBoost = it)) } }
        row("Autoplay Next Episode", if (s.autoplayNext) "On" else "Off") { save(s.copy(autoplayNext = !s.autoplayNext)) }
        row("Skip Anime Filler", if (s.skipFiller) "On · next episode jumps over filler & recaps" else "Off") { save(s.copy(skipFiller = !s.skipFiller)) }
        row("Swipe Gestures", if (s.gestures) "On" else "Off") { save(s.copy(gestures = !s.gestures)) }
        note("Swipe the left side for brightness, the right side for volume, sideways to seek. Hold for 2×, pinch to fill the screen.")
        row("Picture-in-Picture", if (s.autoPip) "Automatic" else "Button only") { save(s.copy(autoPip = !s.autoPip)) }
        note("Leaving the player while a video plays keeps it going in a small window.")
        header("Video")
        val maxQs = listOf(720 to "720p", 1080 to "1080p", 2160 to "4K")
        row("Max Quality", maxQs.firstOrNull { it.first == s.maxQuality }?.second ?: "1080p") {
            pick("Max Quality", maxQs.map { it.second }, maxQs.indexOfFirst { it.first == s.maxQuality }.coerceAtLeast(0)) {
                save(s.copy(maxQuality = maxQs[it].first))
            }
        }
        note("Streams below 720p are skipped while better sources are available.")
        row("Low-CPU Playback", if (s.lowCpuMode) "On" else "Off") { save(s.copy(lowCpuMode = !s.lowCpuMode)) }
        note("Low-CPU Playback uses the phone's video chip directly (smoother, less battery) but some streams may not start — turn it off if that happens.")
        header("New Episodes")
        row("Calendar", "") { (activity as? com.anees.novamobile.MainActivity)?.openCalendar() }
        row("New Episode Alerts", if (s.newEpisodeAlerts) "On" else "Off") {
            val app = requireContext().applicationContext
            save(s.copy(newEpisodeAlerts = !s.newEpisodeAlerts))
            if (!s.newEpisodeAlerts) (activity as? com.anees.novamobile.MainActivity)?.ensureNotificationPermission()
            viewLifecycleOwner.lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.anees.novamobile.calendar.AiringCalendar.reschedule(app) } }
        }
        if (s.newEpisodeAlerts) row("Send Test Alert", "") {
            val app = requireContext().applicationContext
            val why = com.anees.novamobile.calendar.AiringReceiver.blocker(app)
            if (why == com.anees.novamobile.calendar.AiringReceiver.Blocker.PERMISSION) (activity as? com.anees.novamobile.MainActivity)?.ensureNotificationPermission()
            val msg = if (why == null) com.anees.novamobile.calendar.AiringCalendar.scheduleTest(app) else "Notifications are blocked — allow them first"
            android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
        header("Accounts")
        com.anees.novamobile.sync.Sync.services.forEach { svc ->
            val state = when { !svc.configured -> "Not set up"; svc.loggedIn() -> "Connected"; else -> "Connect" }
            row(svc.name, state) { account(svc) }
        }
        if (com.anees.novamobile.sync.Sync.services.any { it.loggedIn() }) {
            val last = LocalStore.lastSync().takeIf { it > 0 }?.let { android.text.format.DateUtils.getRelativeTimeSpanString(it).toString() } ?: "never"
            row("Sync Now", "Last: $last") {
                android.widget.Toast.makeText(requireContext(), "Syncing…", android.widget.Toast.LENGTH_SHORT).show()
                com.anees.novamobile.sync.Sync.syncNow(requireContext()) { if (isAdded) render() }
            }
        }
        header("Downloads")
        row("Downloads", "") { (activity as? com.anees.novamobile.MainActivity)?.openDownloads() }
        val qualities = listOf("480p (smaller)", "720p", "1080p (best)")
        val cuts = listOf("Any", "Official length (theatrical)", "Extended / longest cut")
        row("Movie Cut", cuts[s.prefCut.coerceIn(0, 2)].substringBefore(" (")) { pick("Movie Cut", cuts, s.prefCut.coerceIn(0, 2)) { save(s.copy(prefCut = it)) } }
        row("Download Quality", qualities[s.dlQuality].substringBefore(" ")) { pick("Download Quality", qualities, s.dlQuality) { saveDl(s.copy(dlQuality = it)) } }
        row("Wi-Fi Only", if (s.dlWifiOnly) "On" else "Off") { saveDl(s.copy(dlWifiOnly = !s.dlWifiOnly)) }
        row("Only While Charging", if (s.dlOnlyCharging) "On · great for overnight downloads" else "Off") { saveDl(s.copy(dlOnlyCharging = !s.dlOnlyCharging)) }
        val limits = listOf(0, 512, 1024, 2048, 5120)
        fun limitName(k: Int) = when { k == 0 -> "Unlimited"; k < 1024 -> "$k KB/s"; else -> "${k / 1024} MB/s" }
        row("Download Speed Limit", limitName(s.dlSpeedLimitKb)) {
            pick("Download Speed Limit", limits.map { limitName(it) }, limits.indexOf(s.dlSpeedLimitKb).coerceAtLeast(0)) { i -> save(s.copy(dlSpeedLimitKb = limits[i])) }
        }
        row("Downloads at Once", s.dlParallel.toString()) { pick("Downloads at Once", listOf("1", "2", "3"), s.dlParallel - 1) { saveDl(s.copy(dlParallel = it + 1)) } }
        row("Ask Quality Each Time", if (s.dlAskQuality) "On" else "Off") { save(s.copy(dlAskQuality = !s.dlAskQuality)) }
        row("Auto-save to Gallery", if (s.autoSaveGallery) "On" else "Off") {
            val on = !s.autoSaveGallery
            save(s.copy(autoSaveGallery = on))
            if (on) com.anees.novamobile.download.PublicExport.catchUp(requireContext().applicationContext)
        }
        row("Smart Downloads", if (s.smartDownloads) "On" else "Off") { save(s.copy(smartDownloads = !s.smartDownloads)) }
        if (s.smartDownloads) row("Keep Next Episodes Ready", s.keepNext.toString()) {
            pick("Keep Next Episodes Ready", listOf("1", "2", "3"), s.keepNext - 1) { save(s.copy(keepNext = it + 1)) }
        }
        note("Finish a downloaded episode: it's deleted and the next one downloads. New episodes of shows you follow download on their own.")
        row("Delete After Watching", if (s.dlAutoDeleteWatched || s.smartDownloads) "On" else "Off") { save(s.copy(dlAutoDeleteWatched = !s.dlAutoDeleteWatched)) }
        header("Notifications")
        row("Download Finished", if (s.notifyDownloadDone) "On" else "Off") { save(s.copy(notifyDownloadDone = !s.notifyDownloadDone)) }
        row("Download Problems", if (s.notifyDownloadProblem) "On" else "Off") { save(s.copy(notifyDownloadProblem = !s.notifyDownloadProblem)) }
        row("Sound & Style", "") {
            val ctx = requireContext()
            ActionSheet.show(ctx, "Notification settings", listOf(
                "Downloads in progress" to com.anees.novamobile.notify.NotifyChannels.DL_PROGRESS,
                "Finished downloads" to com.anees.novamobile.notify.NotifyChannels.DL_DONE,
                "Download problems" to com.anees.novamobile.notify.NotifyChannels.DL_PROBLEM,
                "New episodes" to com.anees.novamobile.notify.NotifyChannels.NEW_EPISODES,
            ).map { (label, ch) -> ActionSheet.Item(label) { runCatching { startActivity(com.anees.novamobile.notify.NotifyChannels.settingsIntent(ctx, ch)) } } },
                subtitle = "Opens Android's settings for each kind")
        }
        header("Streaming")
        row("Sources", "${com.anees.novamobile.ui.player.StreamExtractor.PROVIDERS.size} active") { showSources() }
        row("Source Health", "") { showHealth() }
        val dnsModes = listOf("Auto (DoH when a site is blocked)", "System only", "Always DoH · Cloudflare", "Always DoH · Google", "Always DoH · Quad9", "Always DoH · AdGuard")
        row("DNS", dnsModes[s.dnsMode.coerceIn(0, 5)].substringBefore(" (")) {
            pick("DNS", dnsModes, s.dnsMode.coerceIn(0, 5)) { save(s.copy(dnsMode = it)); com.anees.novamobile.data.api.FastDns.applyMode(it) }
        }
        header("Library")
        row("Clear Watch History", "") {
            ActionSheet.show(requireContext(), "Clear watch history?", listOf(
                ActionSheet.Item("Clear") { LocalStore.clearHistory(); Toast.makeText(requireContext(), "History cleared", Toast.LENGTH_SHORT).show() },
                ActionSheet.Item("Cancel")
            ))
        }
        header("About")
        row("Version", BuildConfig.VERSION_NAME) {}
        row("Check for Updates", "") { com.anees.novamobile.update.Updater.check(requireActivity(), viewLifecycleOwner.lifecycleScope, manual = true) }
        row("Content", "Family-safe (18+ removed)") {}
    }

    private fun account(svc: com.anees.novamobile.sync.SyncService) {
        val ctx = requireContext()
        when {
            !svc.configured -> ActionSheet.show(ctx, svc.name, listOf(ActionSheet.Item("OK")),
                subtitle = "Add this service's client ID to local.properties and rebuild (see README)")
            svc.loggedIn() -> ActionSheet.show(ctx, svc.name, listOf(
                ActionSheet.Item("Disconnect") { svc.logout(); render() }, ActionSheet.Item("Cancel")))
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
                        if (ok) com.anees.novamobile.sync.Sync.syncNow(ctx) { if (isAdded) render() } else if (isAdded) render()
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
            val results = mutableListOf<String>()
            for (p in com.anees.novamobile.ui.player.StreamExtractor.PROVIDERS) {
                val t0 = System.currentTimeMillis()
                val r = if (p.resolver != null) p.resolver.invoke(target)
                else com.anees.novamobile.ui.player.StreamExtractor.sniffUrl(p, target)?.let {
                    com.anees.novamobile.ui.player.WebStreamSniffer(ctx, host).sniff(it, p.timeoutMs) }
                val ms = System.currentTimeMillis() - t0
                LocalStore.reportProvider(p.name, r != null)
                if (r != null) LocalStore.setProviderSpeed(p.name, ms)
                results += (if (r != null) "✓  ${p.name}  ${"%.1f".format(ms / 1000f)}s" else "✗  ${p.name}")
            }
            if (isAdded) ActionSheet.show(requireContext(), "Test results", results.map { ActionSheet.Item(it) })
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun saveDl(s: Settings) {
        save(s)
        com.anees.novamobile.download.NovaDownloads.applySettings(requireContext())
    }

    private fun save(s: Settings) {
        val focused = list.indexOfChild(list.focusedChild)
        LocalStore.saveSettings(s)
        render()
        list.getChildAt(focused)?.requestFocus()
    }

    private fun pick(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
        val focused = list.indexOfChild(list.focusedChild)
        ActionSheet.show(requireContext(), title, options.mapIndexed { i, o -> ActionSheet.Item(o, checked = i == selected) { onPick(i) } }) {
            list.getChildAt(focused)?.requestFocus()
        }
    }

    private fun header(text: String) {
        val dp = resources.displayMetrics.density
        list.addView(TextView(requireContext()).apply {
            this.text = text
            textSize = 11f
            textSize = 15f; setTextColor(0xB3FFFFFF.toInt())
            setTextColor(0x80FFFFFF.toInt())
            setPadding((16 * dp).toInt(), (22 * dp).toInt(), 0, (6 * dp).toInt())
        })
    }

    private fun note(text: String) {
        val dp = resources.displayMetrics.density
        list.addView(TextView(requireContext()).apply {
            this.text = text
            textSize = 12f
            setTextColor(0x66FFFFFF)
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), 0)
        })
    }

    private fun row(label: String, value: String, onClick: () -> Unit) {
        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        list.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), 0, (16 * dp).toInt(), 0)
            setBackgroundResource(R.drawable.settings_row)
            isFocusable = true
            setOnClickListener { onClick() }
            foreground = ctx.getDrawable(android.R.drawable.list_selector_background)
            addView(TextView(ctx).apply {
                text = label; textSize = 15f; isDuplicateParentStateEnabled = true
                setTextColor(ctx.getColorStateList(R.color.btn_overlay_text))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(ctx).apply {
                text = value; textSize = 14f; isDuplicateParentStateEnabled = true
                setTextColor(ctx.getColorStateList(R.color.settings_value))
                typeface = Typeface.DEFAULT
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (48 * dp).toInt()).apply { topMargin = (4 * dp).toInt() })
    }
}
