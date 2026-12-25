package com.anees.novamobile.ui.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.Uri
import android.widget.Toast
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import coil.load
import com.anees.novamobile.R
import com.anees.novamobile.data.local.LocalStore
import com.anees.novamobile.data.local.Settings
import com.anees.novamobile.data.local.subtitleDp
import com.anees.novamobile.data.model.Episode
import com.anees.novamobile.data.model.HistoryEntry
import com.anees.novamobile.data.model.MediaCard
import com.anees.novamobile.data.model.MediaType
import com.anees.novamobile.data.repository.MediaRepository
import com.anees.novamobile.ui.common.ActionSheet
import com.anees.novamobile.ui.common.Ui
import com.anees.novamobile.ui.common.dp
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.Dns
import java.net.Inet6Address
import java.util.Date
import java.util.Locale

@UnstableApi
class PlayerActivity : AppCompatActivity(), PlayerGestures.Host {

    // ── Views ─────────────────────────────────────────────────────────────────
    private lateinit var root: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var buffering: ProgressBar
    private lateinit var topTitle: TextView
    private lateinit var topSub: TextView
    private lateinit var timeRemaining: TextView
    private lateinit var speedBtn: TextView
    private lateinit var qualityBtn: TextView
    private lateinit var episodesBtn: TextView
    private lateinit var nextEpBtn: TextView
    private lateinit var hud: View
    private lateinit var hudIcon: ImageView
    private lateinit var hudText: TextView
    private lateinit var hudBar: ProgressBar
    private lateinit var seekLeft: TextView
    private lateinit var seekRight: TextView
    private lateinit var unlockBtn: ImageButton
    private lateinit var nextCard: View
    private lateinit var nextCountdown: ProgressBar
    private lateinit var drawer: View
    private lateinit var drawerScrim: View
    private lateinit var loadingLayer: View
    private lateinit var statusText: TextView
    private lateinit var loadingBar: ProgressBar
    private lateinit var retryBtn: Button
    private lateinit var pickSourceBtn: Button
    private lateinit var skipBtn: Button

    // ── State ─────────────────────────────────────────────────────────────────
    private lateinit var card: MediaCard
    private lateinit var settings: Settings
    private val repo = MediaRepository()
    private val sniffers = mutableListOf<WebStreamSniffer>()
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var season = 0
    private var episode = 0
    private var target: StreamExtractor.Target? = null
    private var providers = StreamExtractor.ordered()
    private var providerIndex = 0
    /** Sources that failed or were passed over for this episode; the search goes through all the others. */
    private val spent = mutableSetOf<StreamExtractor.Provider>()
    /** Every stream found for this episode with its real audio languages, for the language menu. */
    private val langSources = mutableListOf<Triple<StreamExtractor.Provider, WebStreamSniffer.Sniffed, List<String>>>()
    private var langJob: kotlinx.coroutines.Job? = null
    private var usedCache = false
    /** The playing source was chosen by hand (Sources page / Source list): if it dies, say so and reopen the page instead of switching silently. */
    private var userPicked = false
    /** Sources already searched for this episode, so later waves don't repeat them. */
    private val raced = mutableSetOf<StreamExtractor.Provider>()
    /** The race ended before every language source answered: the menu is completed while playing. */
    private var languagesMissing = false
    private var resumeMs = 0L
    private var awaitingResumeChoice = false
    /** Resume point of an episode only known as a share of its length; applied once the duration is. */
    private var resumeFraction = 0f
    private var introRange: LongRange? = null
    private var outroRange: LongRange? = null
    private var skipShownAt = 0L
    private var nextEpisode: Pair<Int, Int>? = null
    private var seasonEpisodes: List<Episode> = emptyList()
    private var nextDismissed = false
    private var nextDeadline = 0L          // elapsedRealtime when the up-next countdown plays the next episode
    private var speed = 1f
    private var originalModeId = 0
    private var loudness: android.media.audiofx.LoudnessEnhancer? = null
    private var boost = 0
    private var audioPicked = false
    /** Saved copy's built-in subtitles were checked once (they match the file; downloaded ones may be another cut). */
    private var textPicked = false
    private var nextPrefetched = false
    private var syncedWatched = false
    private var playPressedAt = 0L
    private var current: WebStreamSniffer.Sniffed? = null
    private var bypassedProxy = false
    private var proxyLastResort: WebStreamSniffer.Sniffed? = null
    private var qualityLastResort: WebStreamSniffer.Sniffed? = null
    private var offlineItem: MediaItem? = null
    private var sleepJob: Job? = null
    private var sleepAt = 0L              // elapsedRealtime when the timer fires, 0 = off
    private var sleepAtEnd = false        // stop when this episode ends
    private var bandwidthMeter: androidx.media3.exoplayer.upstream.DefaultBandwidthMeter? = null
    private var locked = false
    private var inPip = false
    /** Was playing when the app went to the background (not picture-in-picture): resume when Nova brings the player back. */
    private var resumeOnReturn = false
    private var hudHide: Runnable? = null
    private var filler: com.anees.novamobile.data.sources.anime.FillerInfo.Show? = null
    private var episodeLine = ""          // "S1 · E3  ·  Episode name", shown under the title with "ends 10:42 PM"
    private lateinit var gestures: PlayerGestures
    private lateinit var subOverlay: androidx.media3.ui.SubtitleView
    private lateinit var subSync: SubtitleSync
    /** Audio sync in ms (+ = sound later); kept for the whole session, applied to every new player. */
    private var audioDelayMs = 0L
    private var audioDelay: AudioDelay? = null
    /** Subtitle files of the saved download being played, registered with [subSync] once the player exists. */
    private var offlineSubFiles: List<Triple<String, String?, java.io.File>> = emptyList()

    private var streamJob: Job? = null
    /** Offline playback's target + extras lookup; separate from [streamJob] so switchSource doesn't drop it. */
    private var extrasJob: Job? = null
    private var tickJob: Job? = null
    private var readyTimeout: Job? = null

    companion object {
        private const val TAG = "NovaTV"
        private const val EXTRA_CARD = "card"
        private const val EXTRA_SEASON = "season"
        private const val EXTRA_EPISODE = "episode"
        private const val ACTION_PIP = "com.anees.novamobile.PIP"
        /** Sources searched per wave in race(), and the gap between their starts. */
        private const val WAVE = 3
        private const val WAVE_STAGGER_MS = 4_000L
        /** Longest wait for a source with your language after the first answer. */
        private const val DUB_WAIT_MS = 14_000L
        private const val SETTLE_MS = 1_500L
        private const val UP_NEXT_MS = 10_000L
        /** Where subtitles sit when the user hasn't moved them: this share of the height above the bottom edge. */
        private const val SUB_REST = 0.08f
        private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

        /** The open player, if any. It lives in its own task (for picture-in-picture), hidden from Recents. */
        private var live: java.lang.ref.WeakReference<PlayerActivity>? = null

        /**
         * Coming back to Nova while a title is still open full-screen: put the player back on top.
         * Not while it floats in picture-in-picture, where browsing underneath is the point.
         */
        fun returnTo(ctx: android.app.Activity): Boolean {
            val a = live?.get() ?: return false
            if (a.isFinishing || a.isDestroyed || a.inPip) return false
            ctx.startActivity(Intent(ctx, PlayerActivity::class.java))   // no card: onNewIntent leaves playback alone
            return true
        }

        fun launch(ctx: Context, card: MediaCard, season: Int = 0, episode: Int = 0) {
            ctx.startActivity(Intent(ctx, PlayerActivity::class.java).apply {
                putExtra(EXTRA_CARD, Gson().toJson(card))
                putExtra(EXTRA_SEASON, season)
                putExtra(EXTRA_EPISODE, episode)
                if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }

        /** For notifications: opens the player straight on an episode. */
        fun intent(ctx: Context, card: MediaCard, season: Int, episode: Int): Intent =
            Intent(ctx, PlayerActivity::class.java)
                .putExtra(EXTRA_CARD, Gson().toJson(card)).putExtra(EXTRA_SEASON, season).putExtra(EXTRA_EPISODE, episode)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Picture-in-picture buttons: −10s, play/pause, +10s. */
    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val p = player ?: return
            when (i.getIntExtra("a", 0)) {
                1 -> p.seekTo((p.currentPosition - 10_000).coerceAtLeast(0))
                2 -> p.playWhenReady = !p.playWhenReady
                3 -> p.seekTo(p.currentPosition + 10_000)
            }
            updatePip()
        }
    }

    /** Locking the screen leaves a picture-in-picture window "visible": stop the sound ourselves. */
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!inPip) return
            saveProgress()
            player?.pause()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        live = java.lang.ref.WeakReference(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)
        LocalStore.init(this)
        Prefetcher.cancelWaiting()
        // Posters from the browse screens aren't needed while watching; free them for the video buffers
        coil.Coil.imageLoader(this).memoryCache?.clear()

        root = findViewById(R.id.player_root)
        playerView = findViewById(R.id.player_view)
        buffering = findViewById(R.id.buffering)
        topTitle = findViewById(R.id.top_title)
        topSub = findViewById(R.id.top_sub)
        timeRemaining = findViewById(R.id.time_remaining)
        speedBtn = findViewById(R.id.btn_speed)
        qualityBtn = findViewById(R.id.btn_quality)
        episodesBtn = findViewById(R.id.btn_episodes)
        nextEpBtn = findViewById(R.id.btn_next_ep)
        hud = findViewById(R.id.gesture_hud)
        hudIcon = findViewById(R.id.hud_icon)
        hudText = findViewById(R.id.hud_text)
        hudBar = findViewById(R.id.hud_bar)
        seekLeft = findViewById(R.id.seek_left)
        seekRight = findViewById(R.id.seek_right)
        unlockBtn = findViewById(R.id.btn_unlock)
        nextCard = findViewById(R.id.next_card)
        nextCountdown = findViewById(R.id.next_countdown)
        drawer = findViewById(R.id.episodes_drawer)
        drawerScrim = findViewById(R.id.episodes_scrim)
        loadingLayer = findViewById(R.id.loading_layer)
        statusText = findViewById(R.id.status_text)
        loadingBar = findViewById(R.id.loading)
        retryBtn = findViewById(R.id.btn_retry)
        pickSourceBtn = findViewById(R.id.btn_pick_source)
        skipBtn = findViewById(R.id.btn_skip)

        // Recreated (also after process death): what was playing, not what first opened the player
        val from = savedInstanceState?.takeIf { it.containsKey(EXTRA_CARD) } ?: intent.extras
        card = Gson().fromJson(from?.getString(EXTRA_CARD), MediaCard::class.java)
        settings = LocalStore.settings()
        boost = settings.volumeBoost
        season = from?.getInt(EXTRA_SEASON, 0) ?: 0
        episode = from?.getInt(EXTRA_EPISODE, 0) ?: 0
        originalModeId = window.attributes.preferredDisplayModeId

        findViewById<ImageView>(R.id.loading_backdrop).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.6f, 0.6f, 0.6f, 1f) })
            load(card.backdropUrl ?: card.posterUrl) { crossfade(300) }
        }
        // Draws subtitles while a sync offset is set (see SubtitleSync); sits right above the video
        subOverlay = androidx.media3.ui.SubtitleView(this).apply { visibility = View.GONE; isClickable = false; isFocusable = false }
        root.addView(subOverlay, root.indexOfChild(playerView) + 1, FrameLayout.LayoutParams(-1, -1))
        subSync = SubtitleSync(subOverlay, { playerView.subtitleView }, lifecycleScope)
        styleSubtitles()
        // Zoom is now a picture scale on top of Fit; an old "zoom to fill" setting becomes Fit + fill zoom
        val wasZoom = settings.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        playerView.resizeMode = if (wasZoom) AspectRatioFrameLayout.RESIZE_MODE_FIT else settings.resizeMode
        if (wasZoom) playerView.post { playerView.postDelayed({ gestures.setZoom(gestures.fillZoom(), showHud = false) }, 1500) }
        playerView.controllerShowTimeoutMs = 3500

        setupControls()
        gestures = PlayerGestures(this, playerView, this).also { it.attach() }
        immersive()
        ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(ACTION_PIP), ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(this, screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)

        startEpisode(season, episode)
    }

    /** Player is single-instance (picture-in-picture): a new title replaces the one playing. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val json = intent.getStringExtra(EXTRA_CARD) ?: run {
            // Brought back by returnTo(): carry on if it was playing when the user left
            if (resumeOnReturn) player?.play()
            resumeOnReturn = false
            return
        }
        resumeOnReturn = false
        setIntent(intent)
        saveProgress()
        finishOfflineIfWatched(); offlineItem = null   // before card changes: the finished copy is the old title's
        card = Gson().fromJson(json, MediaCard::class.java)
        target = null
        seasonEpisodes = emptyList()
        findViewById<ImageView>(R.id.loading_backdrop).load(card.backdropUrl ?: card.posterUrl)
        startEpisode(intent.getIntExtra(EXTRA_SEASON, 0), intent.getIntExtra(EXTRA_EPISODE, 0))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_CARD, Gson().toJson(card))
        outState.putInt(EXTRA_SEASON, season)
        outState.putInt(EXTRA_EPISODE, episode)
    }

    // ── Episode start / resume prompt ─────────────────────────────────────────

    private fun startEpisode(s: Int, e: Int) {
        playPressedAt = SystemClock.elapsedRealtime()
        userPicked = false
        // Watched-download cleanup must see the episode that was playing, not the one about to start
        finishOfflineIfWatched(); offlineItem = null
        savedPickTried = false
        season = s; episode = e
        providers = StreamExtractor.ordered()
        providerIndex = 0
        langJob?.cancel(); langSources.clear(); raced.clear(); spent.clear()
        introRange = null
        outroRange = null
        skipShownAt = 0
        nextEpisode = null
        filler = null   // may be another show now (onNewIntent); loadExtras refills it
        nextDismissed = false
        nextDeadline = 0
        nextPrefetched = false
        syncedWatched = false
        proxyLastResort = null
        qualityLastResort = null
        offlineSubFiles = emptyList()
        closeSync()   // it would save the old timing to this episode
        subSync.set(0)   // another episode, another subtitle file
        listOf(skipBtn, nextCard, retryBtn, pickSourceBtn, episodesBtn, nextEpBtn).forEach { it.visibility = View.GONE }
        closeDrawer()
        releasePlayer()
        topTitle.text = card.title
        episodeLine = when {
            card.type == MediaType.SERIES -> "S$s · E$e"
            card.type == MediaType.ANIME && card.episodes != 1 -> "E$e"
            else -> ""
        }
        topSub.text = episodeLine
        findViewById<TextView>(R.id.loading_title).text = title()
        loadingLayer.visibility = View.VISIBLE
        loadingLayer.alpha = 1f

        val saved = LocalStore.historyFor(card)
        val resume = PlaybackRules.resume(saved, card.type == MediaType.MOVIE, s, e, LocalStore.episodeProgress(key())["$s:$e"])
        resumeMs = resume.ms
        resumeFraction = resume.fraction

        // Ask Resume / Start Over while the source search runs in the background (no extra wait)
        awaitingResumeChoice = false
        if (resumeMs > 0 || resumeFraction > 0f) {
            awaitingResumeChoice = true
            ActionSheet.show(this, title(), listOf(
                ActionSheet.Item(if (resumeMs > 0) "Resume from ${fmt(resumeMs)}" else "Resume (${(resumeFraction * 100).toInt()}% watched)") { onResumeChoice(resumeMs) },
                ActionSheet.Item("Start from Beginning") { resumeFraction = 0f; onResumeChoice(0) }
            ), onDismiss = { if (awaitingResumeChoice) onResumeChoice(resumeMs) })
        }

        offlineItem = null
        offlineDlId = null
        offlineRetries = 0
        target = null   // the previous episode's: a source switch must not search with it
        streamJob?.cancel()
        extrasJob?.cancel()   // a late answer for the previous episode must not overwrite this one's
        // Downloaded? Play the saved copy: no search, works offline
        val dl = savedDownload(s, e)
        if (dl?.state == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED) { playOffline(dl); return }
        // Still downloading (MovieBox-style "watch while downloading"): play the same file from what's saved,
        // fetching the rest as needed — starts instantly, no source search. Offline too: the saved part plays.
        // A hiccup retries the download's (fresh) link first; only a truly dead copy falls back to streaming.
        if (dl != null && dl.state != androidx.media3.exoplayer.offline.Download.STATE_FAILED && dl.bytesDownloaded > 8L * 1024 * 1024) {
            Log.i(TAG, "watching while downloading (${dl.percentDownloaded.toInt()}%)"); playOffline(dl); return
        }
        streamJob = lifecycleScope.launch {
            showStatus("Finding ${title()}…")
            // Family-safe check runs alongside the stream search instead of before it
            launch {
                if (repo.isBlocked(card)) {
                    streamJob?.cancel(); extrasJob?.cancel(); releasePlayer()
                    showRetry("This title isn't available in Nova", retry = false)
                }
            }
            target = StreamExtractor.resolveTarget(card, s, e, repo)
            if (target == null) { showRetry("Couldn't match this title to a stream source."); return@launch }
            startExtras()
            findSource()
        }
    }

    private fun onResumeChoice(ms: Long) {
        if (!awaitingResumeChoice) return
        awaitingResumeChoice = false
        resumeMs = ms
        player?.let { it.seekTo(ms); it.playWhenReady = true; applyResumeFraction(it) }
    }

    private fun applyResumeFraction(exo: ExoPlayer) {
        val f = resumeFraction
        if (f <= 0f || awaitingResumeChoice || exo.duration <= 0) return
        resumeFraction = 0f
        val ms = (exo.duration * f).toLong()
        if (ms > 30_000) { resumeMs = ms; exo.seekTo(ms) }
    }

    // ── Source search: health-ordered, cached, three at a time in staggered waves ──

    private fun sourceLabel(p: StreamExtractor.Provider) = "${p.name}  ·  source ${providers.indexOf(p) + 1} of ${providers.size}"

    private suspend fun findSource() {
        val t = target ?: run { showRetry("Couldn't look up this title · check your connection and retry"); return }
        OpenSubs.prefetch(t, repo, subLangs())
        // An instant start gives the search a moment; a race takes longer than the search anyway
        if (providers.any { StreamExtractor.cached(it, t) != null }) OpenSubs.await(t, repo, subLangs(), 1_500)
        if (playSavedPick(t)) return
        while (true) {
            providerIndex = PlaybackRules.nextUntried(providers.size, providerIndex) { providers[it] in spent }
            if (providerIndex >= providers.size) break
            val p = providers[providerIndex]
            val cachedLink = StreamExtractor.cached(p, t)
            if (cachedLink != null) {
                if (proxyOnly(cachedLink)) continue
                if (!qualityGate(cachedLink)) continue
                if (!lacksWanted(cachedLink)) { usedCache = true; Log.i(TAG, "instant: cached link for ${p.name}"); play(cachedLink); return }
                Log.i(TAG, "cached ${p.name} link is single-language: racing multi-audio sources first")
            }
            // A background search for exactly this may already be running (title page / Continue Watching)
            val inFlight = Prefetcher.claim(StreamExtractor.embedUrl(p, t))
            if (inFlight != null) {
                showStatus("Connecting to ${sourceLabel(p)}")
                // A cancelled prefetch falls back to a normal lookup; our own cancellation must still stop us
                val r = try { inFlight.await() }
                    catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null }
                    catch (e: Exception) { null }
                if (r != null) {
                    StreamExtractor.remember(p, t, r)
                    if (proxyOnly(r)) continue
                    if (!qualityGate(r)) continue
                    if (!lacksWanted(r)) { Log.i(TAG, "instant: joined prefetch for ${p.name}"); usedCache = false; play(r); return }
                    Log.i(TAG, "prefetched ${p.name} link is single-language: racing multi-audio sources first")
                }
            }
            // Up to 3 sources per wave, 4s apart: the stagger keeps a low-RAM device from opening
            // every hidden page at once but still beats waiting out one full timeout per source
            // Race every multi-audio source at once (most are cheap HTTP resolvers) to find the richest stream
            // Movies, series and anime alike: every multi-audio source left joins, wherever it sits in the order
            val rest = (providers.drop(providerIndex) + providers.take(providerIndex)).filter { it !in spent }
            val wave = (rest.take(WAVE) + rest.filter { it.multiAudio }).distinct()
            raced += wave
            showStatus("Connecting to ${sourceLabel(p)}")
            val won = race(t, wave)
            if (won != null) {
                providerIndex = providers.indexOf(won.first)
                usedCache = false
                StreamExtractor.remember(won.first, t, won.second)
                if (proxyOnly(won.second)) continue
                if (!qualityGate(won.second)) continue
                play(won.second)
                return
            }
        }
        proxyLastResort?.let { s -> proxyLastResort = null; Log.i(TAG, "last resort: source's own proxy"); play(s, bypassProxy = false); return }
        qualityLastResort?.let { s -> qualityLastResort = null; Log.i(TAG, "last resort: only sub-720p sources answered"); play(s); return }
        showRetry("No source answered in time.\nRetry usually works, or pick a source yourself.")
    }

    /**
     * The version you picked on the Sources page for this title (any episode): that source, dub/server and
     * quality play first. Only on the first search; a failure falls back to the normal search.
     */
    private var savedPickTried = false
    private suspend fun playSavedPick(t: StreamExtractor.Target): Boolean {
        if (savedPickTried || offlineItem != null) return false
        savedPickTried = true
        val (pk, h) = LocalStore.sourcePick(key()) ?: return false
        val (name, v) = StreamExtractor.splitPick(pk)
        val p = providers.firstOrNull { it.name == name } ?: return false
        showStatus("Connecting to your pick: $name")
        val r = StreamExtractor.cached(p, t) ?: searchOne(t, p) ?: return false.also { spent += p; Log.i(TAG, "saved pick $pk didn't answer") }
        StreamExtractor.remember(p, t, r)
        val s = StreamExtractor.variant(r, v) ?: r
        providerIndex = providers.indexOf(p).coerceAtLeast(0)
        usedCache = false
        Log.i(TAG, "playing saved pick $pk ${if (h > 0) "${h}p" else "auto"}")
        if (h > 0 && s.options.isNullOrEmpty()) pickedHeight = h
        play(if (h > 0) com.anees.novamobile.download.DownloadStarter.pickOption(s, h) else s)
        return true
    }

    /** HLS quality picked on the Sources page: locked once its tracks are known (the tallest at or under it). */
    private var pickedHeight = 0
    private fun applyPickedHeight(tracks: Tracks) {
        val want = pickedHeight.takeIf { it > 0 } ?: return
        val exo = player ?: return
        val g = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return
        val idx = (0 until g.length).filter { g.getTrackFormat(it).height > 0 }
        val i = idx.filter { g.getTrackFormat(it).height <= want }.maxByOrNull { g.getTrackFormat(it).height }
            ?: idx.minByOrNull { g.getTrackFormat(it).height } ?: return
        pickedHeight = 0
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
        Log.i(TAG, "picked quality: ${g.getTrackFormat(i).height}p")
    }

    /** Subtitle languages worth fetching: yours, then English. */
    private fun subLangs() = listOfNotNull(LocalStore.subtitleFor(key())?.takeIf { it != "off" }, "en")

    /** Audio language you picked in the menu for this title (no app-wide setting: the richest stream plays). */
    private fun wantedLang(): String? = LocalStore.audioFor(key())?.takeIf { it != "orig" }

    /**
     * First search only: a ready link with a single language waits for the multi-audio race
     * (the link stays cached), unless a recent search found no source with more.
     */
    private suspend fun lacksWanted(s: WebStreamSniffer.Sniffed): Boolean {
        if (raced.isNotEmpty() || providers.none { it.multiAudio && it !in raced }) return false
        if (LocalStore.noDub(key(), "multi")) return false   // searched lately and nobody had more
        val langs = AudioProbe.langs(s)
        val want = wantedLang()
        return langs.size < 2 || (want != null && want !in langs)
    }

    /**
     * A link whose origin refuses direct access only plays through the source's slow proxy.
     * While other sources remain, keep it as the last resort and move on.
     */
    private fun proxyOnly(s: WebStreamSniffer.Sniffed): Boolean {
        val origin = originHost(s.url) ?: return false
        if (!s.url.contains("proxy?") || !LocalStore.directBad(origin) || !otherUntried()) return false
        if (proxyLastResort == null) proxyLastResort = s
        Log.i(TAG, "${providers.getOrNull(providerIndex)?.name}: proxy-only link, trying other sources first")
        providers.getOrNull(providerIndex)?.let { spent += it }
        return true
    }

    private fun otherUntried() = providers.indices.any { it != providerIndex && providers[it] !in spent }

    /** Saved download: same player and track rules, data from the download store, subtitles from disk. */
    private fun online(): Boolean {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    /** Watching while it still downloads (label says so; the rest streams in). */
    private var offlinePartial = false
    /** Times the saved copy was re-opened after a network hiccup before giving up on it. */
    private var offlineRetries = 0

    private fun playOffline(d: androidx.media3.exoplayer.offline.Download) {
        offlinePartial = d.state != androidx.media3.exoplayer.offline.Download.STATE_COMPLETED
        offlineDlId = d.request.id
        val subs = offlineSubConfigs(savedSubs(d.request.id))
        offlineSubFiles = subs.mapIndexedNotNull { i, c -> c.id?.let { id -> Triple(id, c.label, java.io.File(c.uri.path ?: return@mapIndexedNotNull null)) } }
        offlineItem = d.request.toMediaItem().buildUpon()
            .setSubtitleConfigurations(subs)
            .setMediaMetadata(metadata())
            .build()
        Log.i(TAG, "offline: playing saved download (${subs.size} subtitle files)")
        extrasJob?.cancel()
        extrasJob = lifecycleScope.launch {
            try {
                target = StreamExtractor.resolveTarget(card, season, episode, repo)
                // Saved without subtitles (source had none, OpenSubtitles was slow): look again now, keep what's found
                if (subs.isEmpty() && online()) target?.let { addLateSubs(d.request.id, it) }
                // Not matched to this file's audio yet (downloaded before, or still running): do it now, swap in when done
                if (!offlinePartial && com.anees.novamobile.download.SubAligner.due(this@PlayerActivity, d.request.id)) {
                    val id = d.request.id
                    val self = java.lang.ref.WeakReference(this@PlayerActivity)   // the job outlives the screen: don't hold it
                    com.anees.novamobile.download.SubAligner.enqueue(applicationContext, id) { changed ->
                        self.get()?.let { a -> if (changed && !a.isDestroyed && !a.isFinishing && a.offlineDlId == id) a.reloadOfflineSubs(retimed = true) }
                    }
                }
                loadExtras()
            }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Log.w(TAG, "offline extras failed: ${e.message}") }
        }
        play(WebStreamSniffer.Sniffed(d.request.uri.toString(), emptyMap(), "", emptyList()), bypassProxy = false)
    }

    /** Download being played (offline), for its subtitle files. */
    private var offlineDlId: String? = null

    /** Every subtitle file kept with download [id]: saved with it, then any found or picked later. */
    private fun savedSubs(id: String): List<Pair<java.io.File, String?>> {
        val meta = com.anees.novamobile.download.NovaDownloads.get(this, id)?.let { com.anees.novamobile.download.DownloadMeta.of(it) }
        val paths = meta?.subtitles ?: listOfNotNull(meta?.subtitle)
        val langs = meta?.subtitleLangs
        return (paths.mapIndexed { i, path -> java.io.File(path) to langs?.getOrNull(i) } +
            com.anees.novamobile.download.NovaDownloads.lateSubtitles(id).map { it.first to it.second })
            .filter { it.first.exists() && it.first.length() > 20 }.distinctBy { it.first.absolutePath }
    }

    /** Subtitle files changed on disk (matched to the audio, or picked): re-open the saved copy in place with them. */
    private fun reloadOfflineSubs(select: java.io.File? = null, retimed: Boolean = false) {
        val p = player ?: return
        val item = offlineItem ?: return
        val id = offlineDlId ?: return
        val files = savedSubs(id)
        val subs = offlineSubConfigs(files)
        offlineSubFiles = subs.mapIndexedNotNull { _, c -> c.id?.let { sid -> Triple(sid, c.label, java.io.File(c.uri.path ?: return@mapIndexedNotNull null)) } }
        val updated = item.buildUpon().setSubtitleConfigurations(subs).build()
        offlineItem = updated
        val pos = p.currentPosition
        val playing = p.playWhenReady
        subSync.attach(p)
        subSync.set(savedSubOffset() ?: 0)
        offlineSubFiles.forEach { (sid, label, f) -> subSync.register(sid, label, { f }) }
        p.setMediaItem(updated, pos)
        p.prepare()
        p.playWhenReady = playing
        if (retimed) {
            subSync.set(0)   // the file itself is timed now; a manual shift on top would undo it
            syncKeys().forEach { LocalStore.setSubOffset(it, 0) }
        }
        val want = select?.let { f -> subs.firstOrNull { it.uri.path == f.absolutePath }?.id }
        if (want == null) applyTrackPrefs(p) else selectTextWhenReady(p, want)
    }

    /** Selects the subtitle track whose id ends with [idSuffix] once the re-opened item lists it. */
    private fun selectTextWhenReady(p: Player, idSuffix: String) {
        val want = idSuffix
        p.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                for (g in tracks.groups) if (g.type == C.TRACK_TYPE_TEXT) for (i in 0 until g.length) {
                    if (g.getTrackFormat(i).id?.endsWith(want) == true) {
                        p.removeListener(this)
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                        return
                    }
                }
            }
        })
    }

    private fun offlineSubConfigs(files: List<Pair<java.io.File, String?>>): List<MediaItem.SubtitleConfiguration> =
        files.mapIndexedNotNull { i, (f, l) ->
            if (!f.exists()) return@mapIndexedNotNull null
            SubtitleCleaner.fixFile(f)
            val lang = l?.takeIf { it.isNotBlank() } ?: if (i == 0) "en" else null
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f)).setMimeType(MimeTypes.TEXT_VTT)
                .setId("nsub:$i")
                .setLanguage(lang)
                .setLabel(lang?.let { Locale(it).displayLanguage } ?: "Subtitles ${i + 1}").build()
        }

    private fun embeddedText(tracks: Tracks) = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g ->
        (0 until g.length).filter { g.isTrackSupported(it) && g.getTrackFormat(it).id?.contains("nsub:") != true }.map { g to it }
    }

    /**
     * A downloaded file (MKV) with its own subtitles: show those, not the separately saved file. Built-in
     * ones are timed to this exact release; the saved file may come from another cut and drift out of sync.
     */
    private fun pickEmbeddedSubs(exo: ExoPlayer, tracks: Tracks, langOf: (Format) -> String?) {
        val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (text.isEmpty()) return
        textPicked = true
        text.forEach { g -> (0 until g.length).forEach { i -> val f = g.getTrackFormat(i)
            Log.i(TAG, "text track: id=${f.id} lang=${f.language} label=${f.label} mime=${f.sampleMimeType} forced=${f.selectionFlags and C.SELECTION_FLAG_FORCED != 0} ok=${g.isTrackSupported(i)}") } }
        val sub = LocalStore.subtitleFor(key())
        if (sub == "off" || (sub == null && !settings.subtitlesOn)) return
        val want = sub ?: "en"
        // Matched to this file's audio already: that saved file beats the built-in track
        if (offlineDlId?.let { com.anees.novamobile.download.SubAligner.done(this, it) } == true) {
            val ext = text.flatMap { g -> (0 until g.length).filter { g.getTrackFormat(it).id?.contains("nsub:") == true }.map { g to it } }
                .firstOrNull { (g, i) -> langOf(g.getTrackFormat(i)) == want }
            if (ext != null) {
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(ext.first.mediaTrackGroup, ext.second)).build()
                Log.i(TAG, "subtitles → matched file ${ext.first.getTrackFormat(ext.second).id}")
                return
            }
        }
        fun forced(f: Format) = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || f.label?.contains("forced", true) == true
        val embedded = embeddedText(tracks).filterNot { (g, i) -> forced(g.getTrackFormat(i)) }
        // Your language; an untagged track counts as English when English is wanted. Plain before SDH.
        val pick = (embedded.filter { (g, i) -> langOf(g.getTrackFormat(i)) == want }
            .ifEmpty { if (want == "en") embedded.filter { (g, i) -> g.getTrackFormat(i).language.isNullOrBlank() } else emptyList() })
            .sortedBy { (g, i) -> if (g.getTrackFormat(i).label?.contains("sdh", true) == true) 1 else 0 }
            .firstOrNull() ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(pick.first.mediaTrackGroup, pick.second)).build()
        Log.i(TAG, "subtitles → built-in ${pick.first.getTrackFormat(pick.second).label ?: want}")
    }

    /** OpenSubtitles for a saved copy that has none: saved beside the download, added to the playing item in place. */
    private suspend fun addLateSubs(dlId: String, t: StreamExtractor.Target) {
        val langs = listOfNotNull(LocalStore.subtitleFor(key())?.takeIf { it != "off" }, "en").distinct()
        val found = runCatching { OpenSubs.await(t, repo, langs, 20_000) }.getOrDefault(emptyList()).take(3)
        if (found.isEmpty()) { Log.i(TAG, "offline: no subtitles found online either"); return }
        // The file brought its own (MKV): those match it, no need for others
        if (player?.let { embeddedText(it.currentTracks).isNotEmpty() } == true) { Log.i(TAG, "offline: file has built-in subtitles"); return }
        val files = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            found.mapIndexedNotNull { i, sub ->
                val out = com.anees.novamobile.download.NovaDownloads.lateSubtitleFile(dlId, i, sub.lang)
                if (SubtitleCleaner.saveTo(this@PlayerActivity, sub.url, com.anees.novamobile.data.api.RetrofitClient.base, emptyMap(), out)) out to sub.lang else null
            }
        }
        val p = player ?: return
        val item = offlineItem ?: return
        if (files.isEmpty()) return
        val subs = offlineSubConfigs(files.map { it.first to it.second })
        offlineSubFiles = subs.mapIndexedNotNull { i, c -> c.id?.let { id -> Triple(id, c.label, java.io.File(c.uri.path ?: return@mapIndexedNotNull null)) } }
        val updated = item.buildUpon().setSubtitleConfigurations(subs).build()
        offlineItem = updated
        val pos = p.currentPosition
        p.setMediaItem(updated, pos)   // local file: re-opens in a blink, keeps the position
        p.prepare()
        offlineSubFiles.forEach { (id, label, f) -> subSync.register(id, label, { f }) }
        applyTrackPrefs(p)
        Log.i(TAG, "offline: added ${subs.size} subtitle files from OpenSubtitles")
    }

    /**
     * The saved copy of this title, if any. Movies are saved as 0/0, but some screens (Detail's Play,
     * history from older versions) open them as 1/1: try both. Opened from another catalog (another id):
     * match by TMDB / IMDb id.
     */
    private fun savedDownload(s: Int, e: Int): androidx.media3.exoplayer.offline.Download? {
        val nd = com.anees.novamobile.download.NovaDownloads
        val dm = com.anees.novamobile.download.DownloadMeta
        val movie = card.type == MediaType.MOVIE
        val ids = (if (movie) listOf(dm.id(card, 0, 0), dm.id(card, s, e)) else listOf(dm.id(card, s, e))).distinct()
        val direct = ids.mapNotNull { nd.get(this, it) }
        direct.firstOrNull { it.state != androidx.media3.exoplayer.offline.Download.STATE_FAILED }?.let { return it }
        fun same(c: com.anees.novamobile.data.model.MediaCard) = c.type == card.type &&
            ((card.tmdbId != null && c.tmdbId == card.tmdbId) || (!card.imdbId.isNullOrBlank() && c.imdbId == card.imdbId))
        val other = nd.all(this).firstOrNull { d ->
            d.state != androidx.media3.exoplayer.offline.Download.STATE_FAILED &&
                dm.of(d)?.let { m -> same(m.card) && (movie || (m.season == s && m.episode == e)) } == true
        }
        return other ?: direct.firstOrNull()
    }

    /** "…/api/robot-proxy?url=https://origin/…" → "origin". */
    private fun originHost(url: String): String? =
        // Braflix's /dash-proxy signs CDN cookies: never bypass it
        if (url.contains("dash-proxy")) null else runCatching { Uri.parse(Uri.parse(url).getQueryParameter("url")).host }.getOrNull()

    /**
     * Searches every provider in [wave]: hidden pages start 0s/4s/8s apart, resolvers (plain HTTP)
     * at once. After a good answer the others get [PlaybackRules.raceWaitMs] more; the stream with the
     * most real audio languages (yours first) wins.
     */
    private suspend fun race(t: StreamExtractor.Target, wave: List<StreamExtractor.Provider>):
            Pair<StreamExtractor.Provider, WebStreamSniffer.Sniffed>? = coroutineScope {
        val results = Channel<Pair<StreamExtractor.Provider, WebStreamSniffer.Sniffed?>>(wave.size)
        fun search(p: StreamExtractor.Provider, delayMs: Long) = launch {
            delay(delayMs)
            if (delayMs > 0) showStatus("Still looking…  also trying ${sourceLabel(p)}")
            val t0 = System.currentTimeMillis()
            val r = searchOne(t, p)
            if (r != null) LocalStore.setProviderSpeed(p.name, System.currentTimeMillis() - t0)
            results.send(p to r)
        }
        var pages = 0
        val jobs = wave.mapIndexed { i, p ->
            search(p, if (p.resolver != null) 0L else pages++ * WAVE_STAGGER_MS)
        }
        var pending = jobs.size
        val waiting = wave.toMutableSet()
        val found = mutableListOf<Pair<StreamExtractor.Provider, WebStreamSniffer.Sniffed>>()
        var deadline = 0L
        while (pending > 0) {
            val next = if (found.isEmpty()) results.receive()
                else withTimeoutOrNull((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1)) { results.receive() } ?: break
            val (p, r) = next
            pending--; waiting -= p
            val now = SystemClock.elapsedRealtime()
            // Slow pages that mostly fail aren't worth holding up a stream that's ready
            val longShots = waiting.all { it.resolver == null && (com.anees.novamobile.data.health.SourceHealth.rate(it.name) ?: 1.0) < 0.5 }
            if (r == null) {
                spent += p; Log.i(TAG, "${p.name} gave nothing"); LocalStore.reportProvider(p.name, false)
                if (found.isNotEmpty() && longShots) deadline = minOf(deadline, now + PlaybackRules.LONG_SHOT_MS)
                continue
            }
            found += p to r
            // Multi-audio pages (VidLux) often answer last: while every answer has one language, wait
            // longer for them; once a stream is good, the rest get a short moment to beat it
            if (deadline == 0L) { deadline = now + DUB_WAIT_MS; showStatus("Checking languages…") }
            val langs = AudioProbe.langs(r)
            val want = wantedLang()
            PlaybackRules.raceWaitMs(langs, want, longShots)?.let { deadline = minOf(deadline, now + it) }
        }
        jobs.forEach { it.cancel() }
        languagesMissing = waiting.any { it.multiAudio && it.resolver != null }
        if (found.isEmpty()) return@coroutineScope null
        found.forEach { (p, r) -> StreamExtractor.remember(p, t, r) }
        // Language variants (separate per-language streams) compete as their own entries
        val probed = found.flatMap { (p, r) -> r.withVariants().map { p to it } }
            .map { (p, r) -> async { Triple(p, r, AudioProbe.langs(r)) } }.awaitAll()
        addLangSources(probed)
        // Most languages wins (your pick for this title first, if you made one)
        val best = probed.maxByOrNull { AudioProbe.score(it.third, wantedLang() ?: "orig") }!!
        // Nobody had more than one language: next plays of this title start from the saved link right away
        if (best.third.size < 2) LocalStore.setNoDub(key(), "multi")
        Log.i(TAG, "languages: ${probed.joinToString { "${it.first.name}=${it.third}" }} → ${best.first.name}")
        best.first to best.second
    }

    private fun addLangSources(list: List<Triple<StreamExtractor.Provider, WebStreamSniffer.Sniffed, List<String>>>) {
        list.forEach { n -> langSources.removeAll { it.second.url == n.second.url }; langSources += n }
    }

    /**
     * Played from a saved or prefetched link skipped the race: fill the language menu in the
     * background from the cheap multi-audio resolvers (no hidden pages), plus the stream playing now.
     */
    private fun gatherLanguages(now: WebStreamSniffer.Sniffed) {
        val t = target ?: return
        val cur = providers.getOrNull(providerIndex)
        langJob?.cancel()
        langJob = lifecycleScope.launch {
            val list = coroutineScope {
                providers.filter { it.multiAudio && (it.resolver != null || it == cur) }.map { p ->
                    async {
                        val r = if (p == cur) now else StreamExtractor.cached(p, t)
                            ?: withTimeoutOrNull(p.budgetMs) { runCatching { p.resolver!!.invoke(t) }.getOrNull() }
                        r?.let { StreamExtractor.remember(p, t, it); it.withVariants().map { v -> Triple(p, v, AudioProbe.langs(v)) } }
                    }
                }.awaitAll().filterNotNull().flatten()
            }
            addLangSources(list)
            Log.i(TAG, "languages found: ${langSources.joinToString { "${it.first.name}=${it.third}" }}")
        }
    }

    /** Language menu picked a language only another found source has: play that stream from the same second. */
    private fun switchTo(p: StreamExtractor.Provider, s: WebStreamSniffer.Sniffed) {
        player?.currentPosition?.takeIf { it > 0 }?.let { resumeMs = it }
        releasePlayer()
        providerIndex = providers.indexOf(p).coerceAtLeast(0)
        usedCache = false   // a failure here counts against the source and moves past it
        loadingLayer.alpha = 1f
        loadingLayer.visibility = View.VISIBLE
        showStatus("Switching to ${sourceLabel(p)}")
        play(s)
    }

    /**
     * One attempt against a source: plain HTTP for resolver sources (search-based scrapers
     * like Vegamovies return the stream URL directly), a hidden WebView for embed pages.
     */
    private suspend fun searchOne(t: StreamExtractor.Target, p: StreamExtractor.Provider): WebStreamSniffer.Sniffed? {
        StreamExtractor.cached(p, t)?.let { return it }   // already found: answers the race at once
        val resolver = p.resolver
        if (resolver != null) return withTimeoutOrNull(p.budgetMs) { runCatching { resolver.invoke(t) }.onFailure { if (it is CancellationException) throw it; Log.w(TAG, "${p.name} failed: ${it.message}") }.getOrNull() }
        val sn = WebStreamSniffer(this@PlayerActivity, root).also { sniffers += it }
        return try { StreamExtractor.sniffUrl(p, t)?.let { sn.sniff(it, p.budgetMs) } } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "${p.name} page failed: ${e.message}"); null } finally { sniffers -= sn }
    }

    /**
     * Quality gate: a stream whose best variant is below 720p is skipped while other sources
     * remain, but remembered so a low-res stream still beats no stream at all.
     * Returns true when the link may play.
     */
    private suspend fun qualityGate(s: WebStreamSniffer.Sniffed): Boolean {
        if (offlineItem != null) return true
        // CAM recording, the cut you don't want (Settings), or so short it's another title: other sources first
        if (otherUntried()) {
            val t = target
            val movie = card.type == MediaType.MOVIE || t?.isMovie == true
            val expected = if (movie) card.runtime else seasonEpisodes.firstOrNull { it.episodeNumber == episode }?.runtime
            val sec = s.meta?.durationSec ?: AudioProbe.info(s).durationSec
            if (CutRules.avoid(sec, s.meta, expected, movie, card.title)) {
                Log.i(TAG, "${providers.getOrNull(providerIndex)?.name}: CAM / unwanted cut / wrong length (${sec}s), trying other sources")
                if (qualityLastResort == null) qualityLastResort = s
                providers.getOrNull(providerIndex)?.let { spent += it }
                return false
            }
        }
        if (!s.url.contains("m3u8", ignoreCase = true)) return true
        val max = QualityGate.maxHeightAsync(s)
        if (max < 0 || max >= QualityGate.MIN_HEIGHT) return true
        val p = providers.getOrNull(providerIndex)
        Log.i(TAG, "${p?.name}: best variant ${max}p is below ${QualityGate.MIN_HEIGHT}p, trying other sources")
        p?.let { LocalStore.reportProvider(it.name, false) }
        if (qualityLastResort == null) qualityLastResort = s
        p?.let { spent += it }
        return false
    }

    /** Player error / stall: re-sniff once if the link was cached, else move on. */
    private fun fallback(reason: String) {
        Log.w(TAG, "source failed: $reason")
        // Saved download broken or gone: stream it instead (once), never replay the broken file
        if (offlineItem != null) {
            if (offlinePartial) {
                // Watching while downloading: a stall or a dropped/expired link must not throw away the saved copy
                if (!online()) { player?.currentPosition?.takeIf { it > 0 }?.let { resumeMs = it }; releasePlayer()
                    showRetry("No connection · the rest plays once you're back online"); return }
                val dl = savedDownload(season, episode)
                if (offlineRetries < 2 && dl != null && dl.state != androidx.media3.exoplayer.offline.Download.STATE_FAILED) {
                    offlineRetries++
                    player?.currentPosition?.takeIf { it > 0 }?.let { resumeMs = it }
                    releasePlayer()
                    loadingLayer.alpha = 1f; loadingLayer.visibility = View.VISIBLE
                    showStatus("Reconnecting to the download…")
                    playOffline(dl)
                    return
                }
            }
            offlineItem = null
            offlineDlId = null
            usedCache = false
            showStatus("Downloaded copy didn't play · streaming instead")
            switchSource(0)
            return
        }
        // Direct-to-origin refused: remember that server, keep this link as a last resort (its proxy
        // is slow), and move on to the next source first
        val failed = current
        if (bypassedProxy && failed != null && reason.contains("HTTP")) {
            originHost(failed.url)?.let { LocalStore.setDirectBad(it) }
            proxyLastResort = failed
        }
        val t = target
        val p = providers.getOrNull(providerIndex)
        // A source picked by hand is dead (error, or stuck at 0 B): say which, and hand the choice back
        if (userPicked && t != null && p != null) {
            userPicked = false
            StreamExtractor.forget(p, t)
            LocalStore.reportProvider(p.name, false)
            player?.currentPosition?.takeIf { it > 0 }?.let { resumeMs = it }
            readyTimeout?.cancel()
            releasePlayer()
            showRetry("${p.name} isn't working right now · pick another source")
            serverSheet()
            return
        }
        if (t != null && p != null) {
            StreamExtractor.forget(p, t)
            if (!usedCache) { LocalStore.reportProvider(p.name, false); spent += p }
            // Another stream found for this episode beats a new search
            langSources.removeAll { it.first == p || it.first in spent }
            val want = wantedLang()
            langSources.maxByOrNull { AudioProbe.score(it.third, want ?: "orig") }?.let { (np, ns, ls) ->
                Log.i(TAG, "trying ${np.name}, already found for this episode")
                switchTo(np, ns)
                if (want != null && want !in ls)   // say why the language is gone instead of switching silently
                    showStatus("${com.anees.novamobile.data.model.LangTags.name(want) ?: want} source failed · trying ${sourceLabel(np)}")
                return
            }
        }
        usedCache = false
        switchSource(providerIndex)
        if (p != null) showStatus("${p.name} isn't working · trying the next source")
    }

    /** Stop the current stream and search again from source [index], keeping the position. */
    private fun switchSource(index: Int) {
        player?.currentPosition?.takeIf { it > 0 }?.let { resumeMs = it }
        releasePlayer()
        providerIndex = index
        retryBtn.visibility = View.GONE; pickSourceBtn.visibility = View.GONE
        loadingLayer.alpha = 1f
        loadingLayer.visibility = View.VISIBLE
        streamJob?.cancel()
        streamJob = lifecycleScope.launch {
            if (target == null) {
                target = StreamExtractor.resolveTarget(card, season, episode, repo)
                if (target != null) startExtras()   // cancelled before it got that far the first time
            }
            findSource()
        }
    }

    /** Next episode, episode list and skip times. Its own job: switching source must not cancel it. */
    private fun startExtras() {
        extrasJob?.cancel()
        extrasJob = lifecycleScope.launch { loadExtras() }
    }

    private suspend fun loadExtras() {
        val t = target ?: return
        if (t.isMovie) episodeLine = ""
        if (card.type == MediaType.ANIME && t.malId != null) {
            val skips = StreamExtractor.animeSkips(t.malId, episode)
            introRange = skips["op"]
            outroRange = skips["ed"]
        } else if (card.type == MediaType.SERIES) {
            introRange = 30_000L..180_000L      // no intro data for series: a short-lived "Skip +85s" hint
        }
        nextEpisode = when (card.type) {
            MediaType.SERIES -> {
                val eps = repo.getSeasonEpisodes(card.id, season)
                seasonEpisodes = eps
                eps.firstOrNull { it.episodeNumber == episode }?.let { ep ->
                    if (ep.name.isNotBlank()) { episodeLine = "S$season · E$episode  ·  ${ep.name}"; updateTimes() }
                }
                val seasons = card.totalSeasons ?: repo.getSeriesDetail(card.id)?.second?.numberOfSeasons ?: season
                // Episode numbers, not list size (gaps happen); an empty list is a failed fetch, not "last episode"
                val last = eps.maxOfOrNull { it.episodeNumber }
                when {
                    last == null -> season to episode + 1
                    episode < last -> season to episode + 1
                    season < seasons -> season + 1 to 1
                    else -> null
                }
            }
            MediaType.ANIME -> if (!t.isMovie && (card.episodes == null || episode < card.episodes!!)) 1 to episode + 1 else null
            else -> null
        }
        // Anime filler knowledge: this episode's real title + kind; "Skip Anime Filler" makes Next jump to the next story episode
        if (com.anees.novamobile.data.sources.anime.FillerInfo.applies(card) && !t.isMovie) {
            val f = com.anees.novamobile.data.sources.anime.FillerInfo.forShow(card, t.malId)
            filler = f
            f.at(season, episode)?.let { e ->
                episodeLine = listOfNotNull("E$episode", e.title, com.anees.novamobile.ui.common.FillerBadge.text(e.kind)?.lowercase()?.replaceFirstChar { it.uppercase() }).joinToString("  ·  ")
                updateTimes()
                if (e.kind.skippable) android.widget.Toast.makeText(this@PlayerActivity, "${e.kind.label} episode" +
                    (if (e.kind == com.anees.novamobile.data.sources.anime.FillerInfo.Kind.FILLER) " · not part of the manga story" else ""), android.widget.Toast.LENGTH_LONG).show()
            }
            val last = if (card.type == MediaType.ANIME) card.episodes ?: Int.MAX_VALUE else seasonEpisodes.size
            nextEpisode?.let { (ns, ne) ->
                var n = ne
                if (settings.skipFiller) while (n < last && f.at(ns, n)?.kind?.skippable == true) n++
                nextEpisode = ns to n
            }
        }
        val hasEpisodes = (card.type == MediaType.SERIES && seasonEpisodes.isNotEmpty()) || (card.type == MediaType.ANIME && !t.isMovie)
        episodesBtn.visibility = if (hasEpisodes) View.VISIBLE else View.GONE
        nextEpBtn.visibility = if (nextEpisode != null) View.VISIBLE else View.GONE
    }

    // ── Playback ──────────────────────────────────────────────────────────────

    private fun metadata(): MediaMetadata = MediaMetadata.Builder()
        .setTitle(title())
        .setArtist(if (card.type == MediaType.MOVIE) null else card.title)
        .setArtworkUri((card.backdropUrl ?: card.posterUrl)?.let { Uri.parse(it) })
        .build()

    /**
     * [bypassProxy]: fetch straight from the origin behind a source's proxy (much faster). Some
     * origins refuse direct access; then the same link is retried through the proxy (see fallback).
     */
    private fun play(s: WebStreamSniffer.Sniffed, bypassProxy: Boolean = true) {
        current = s
        if (offlineItem == null && (langSources.isEmpty() || languagesMissing) && langJob?.isActive != true) { languagesMissing = false; gatherLanguages(s) }
        val origin = originHost(s.url)
        bypassedProxy = bypassProxy && s.url.contains("proxy?") && origin != null && !LocalStore.directBad(origin)
        // Stream tokens are often locked to the IP family the WebView used (usually IPv6)
        val preferV6 = tokenPrefersV6(s.url)
        val client = com.anees.novamobile.data.api.RetrofitClient.base.newBuilder()   // shares warm connections
            .dns(object : Dns { override fun lookup(hostname: String) = com.anees.novamobile.data.api.FastDns.lookup(hostname).sortedBy { if ((it is Inet6Address) == preferV6) 0 else 1 } })
            .build()
        val http = OkHttpDataSource.Factory(client).setUserAgent(s.userAgent).setDefaultRequestProperties(s.headers)
        val dataSource = if (offlineItem != null) com.anees.novamobile.download.NovaDownloads.playbackFactory(this)
            else SubtitleCleaner.factory(this, http, client, s.headers + ("User-Agent" to s.userAgent), bypassedProxy)

        val own = s.subtitles.filterNot { SubtitleCleaner.isThumbnailTrack(it) }.take(8)
        val ownLangs = own.map { SubtitleCleaner.langOf(it) ?: "en" }
        // Source brought none (or not yours): OpenSubtitles fills in, found while sources raced
        val extra = if (offlineItem != null) emptyList() else target?.let { OpenSubs.ready(it) }.orEmpty()
            .filter { it.lang !in ownLangs }.take(3)
        val subs = own.mapIndexed { i, url ->
            MediaItem.SubtitleConfiguration.Builder(SubtitleCleaner.wrap(url))
                .setMimeType(MimeTypes.TEXT_VTT)   // the cleaner turns SubRip into WebVTT
                .setId("nsub:$i")
                .setLanguage(ownLangs[i])
                .setLabel(subLabel(url, i))
                .build()
        } + extra.mapIndexed { i, sub ->
            MediaItem.SubtitleConfiguration.Builder(SubtitleCleaner.wrap(sub.url))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setId("nsub:x$i")
                .setLanguage(sub.lang)
                .setLabel("${Locale(sub.lang).displayLanguage} · OpenSubtitles")
                .build()
        }
        val item = MediaItem.Builder()
            .setUri(s.url)
            .apply {
                val u = s.url.lowercase()
                if (u.contains("m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
                else if (u.contains(".mpd") || u.contains("dash-proxy")) setMimeType(MimeTypes.APPLICATION_MPD)
            }
            .setSubtitleConfigurations(subs)
            .setMediaMetadata(metadata())
            .build()
            .let { offlineItem ?: it }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 30_000, 1_000, 3_000)   // start after 1s of video
            .setTargetBufferBytes(24 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        // Low-CPU mode: tunneled playback hands A/V sync to the video chip
        val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this).apply {
            setParameters(buildUponParameters().setTunnelingEnabled(settings.lowCpuMode))
        }
        // Start at the quality the connection really managed last time: no blurry first seconds, no stall
        val meter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(this)
            .apply { LocalStore.lastBandwidth().takeIf { it > 0 }?.let { setInitialBitrateEstimate(it) } }
            .build()
        bandwidthMeter = meter
        // Audio sync: a processor in the audio sink shifts the sound against the picture
        savedAudioDelay()?.let { audioDelayMs = it }   // else the session's last value carries on
        val delay = AudioDelay().also { it.delayMs = audioDelayMs; audioDelay = it }
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean) =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(delay))
                    .build()
        }.setEnableDecoderFallback(true)
            // FFmpeg audio (AC3, E-AC3, DTS, TrueHD) when the phone has no decoder for it: MKV downloads often carry Dolby/DTS
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val exo = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource,
                // Files with no seek index (TS, MP3, AAC, odd MP4/MKV): estimate positions from bitrate instead of refusing to seek
                androidx.media3.extractor.DefaultExtractorsFactory()
                    .setConstantBitrateSeekingEnabled(true)
                    .setConstantBitrateSeekingAlwaysEnabled(true)))
            .setLoadControl(loadControl)
            .setTrackSelector(selector)
            .setBandwidthMeter(meter)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setHandleAudioBecomingNoisy(true)       // headphones unplugged: pause
            // Audio focus: calls and other apps' sound pause or duck us instead of playing over each other
            .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build()
        player = exo
        audioPicked = false
        textPicked = false
        playerView.player = exo
        subSync.attach(exo)
        subSync.set(savedSubOffset() ?: 0)
        if (offlineItem != null) offlineSubFiles.forEach { (id, label, f) -> subSync.register(id, label, { f }) }
        else {
            val subHeaders = s.headers + ("User-Agent" to s.userAgent)
            own.forEachIndexed { i, url -> subSync.register("nsub:$i", subLabel(url, i)) { SubtitleCleaner.cleaned(this, url, client, subHeaders) } }
            extra.forEachIndexed { i, sub -> subSync.register("nsub:x$i", "${Locale(sub.lang).displayLanguage} · OpenSubtitles") { SubtitleCleaner.cleaned(this, sub.url, client, emptyMap()) } }
        }
        // Headset buttons, Bluetooth, Android's media controls (also in picture-in-picture)
        session = runCatching { MediaSession.Builder(this, exo).setId("nova-${SystemClock.elapsedRealtimeNanos()}").build() }.getOrNull()
        applyTrackPrefs(exo)
        attachBoost(exo)

        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        if (readyTimeout?.isActive == true) providers.getOrNull(providerIndex)?.let { LocalStore.reportProvider(it.name, true) }
                        readyTimeout?.cancel()
                        buffering.visibility = View.GONE
                        findViewById<View>(R.id.center_controls).visibility = View.VISIBLE
                        applyResumeFraction(exo)
                        if (loadingLayer.visibility == View.VISIBLE) {
                            Log.i(TAG, "timing: first frame ${SystemClock.elapsedRealtime() - playPressedAt}ms after Play")
                            loadingLayer.animate().alpha(0f).setDuration(300).withEndAction { loadingLayer.visibility = View.GONE }.start()
                            if (!inPip) playerView.showController()
                            matchFrameRate(exo)
                        }
                    }
                    Player.STATE_BUFFERING -> if (loadingLayer.visibility != View.VISIBLE) {
                        buffering.visibility = View.VISIBLE
                        findViewById<View>(R.id.center_controls).visibility = View.INVISIBLE
                    }
                    Player.STATE_ENDED -> {
                        saveProgress()
                        when {
                            sleepAtEnd -> goToSleep()
                            nextEpisode != null && settings.autoplayNext && !nextDismissed -> playNext()
                            // Dismissed to watch the credits, or autoplay off: offer it, don't jump
                            nextEpisode != null -> { if (!settings.autoplayNext) nextDismissed = false; showNextCard(countdown = false) }
                            else -> finish()
                        }
                    }
                    else -> {}
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) = updatePip()
            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) = subSync.onCues(cueGroup)
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                updatePip(); updateQualityLabel()
                // Keep the zoom after the picture's frame is re-laid out for the new size
                if (gestures.zoom > 1f) playerView.post { gestures.setZoom(gestures.zoom, showHud = false) }
            }
            override fun onPlayerError(error: PlaybackException) {
                (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.let {
                    Log.w(TAG, "HTTP ${it.responseCode} on ${it.dataSpec.uri.toString().take(200)}")
                }
                fallback(error.errorCodeName)
            }
            override fun onTracksChanged(tracks: Tracks) {
                applyPickedHeight(tracks)
                updateQualityLabel()
                val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                fun langOf(f: Format) = com.anees.novamobile.data.model.LangTags.norm(f.language) ?: com.anees.novamobile.data.model.LangTags.code(f.label)
                // Remember real audio languages so cards can be tagged "Hindi · English"
                val langs = audio.flatMap { g -> (0 until g.length).mapNotNull { langOf(g.getTrackFormat(it)) } }.distinct()
                if (langs.isNotEmpty()) LocalStore.setAudioLangs(key(), langs)

                if (!textPicked && offlineItem != null) pickEmbeddedSubs(exo, tracks, ::langOf)

                // Sources like VidLux name tracks ("Hindi") without a language code, so match by name once
                if (audioPicked || audio.isEmpty()) return
                audioPicked = true
                val want = wantedLang() ?: return   // nothing picked for this title: the stream's default track
                val selected = audio.firstOrNull { it.isSelected }?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { langOf(g.getTrackFormat(it)) } }
                if (selected == want) return
                // A track this phone can play first: forcing one it can't decode (AC3 on some phones) fails the whole file
                val matches = audio.flatMap { g -> (0 until g.length).filter { langOf(g.getTrackFormat(it)) == want }.map { g to it } }
                    .sortedByDescending { (g, i) -> g.isTrackSupported(i) }
                matches.firstOrNull()?.let { (g, i) ->
                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                    Log.i(TAG, "audio → ${g.getTrackFormat(i).label ?: want} (supported=${g.isTrackSupported(i)})")
                    return
                }
                // No automatic source switching for a missing dub: other sources stay one tap away (⋯ → Source)
                Log.i(TAG, "${com.anees.novamobile.data.model.LangTags.name(want) ?: want} not in this stream; playing available audio")
            }
        })

        exo.setMediaItem(item, resumeMs)
        exo.setPlaybackSpeed(speed)
        exo.prepare()
        // Search finished after the user left (Home / lock): load paused, carry on when they come back
        val screenOn = getSystemService(android.os.PowerManager::class.java)?.isInteractive != false
        val visible = (inPip && screenOn) || lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        exo.playWhenReady = !awaitingResumeChoice && visible
        if (!visible && !awaitingResumeChoice) resumeOnReturn = true

        readyTimeout?.cancel()
        // Watching while downloading shares the line with the download itself: give it longer
        val readyMs = if (offlineItem != null && offlinePartial) 60_000L else 25_000L
        readyTimeout = lifecycleScope.launch { delay(readyMs); if (exo.playbackState != Player.STATE_READY) fallback("not ready in ${readyMs / 1000}s") }
        startTicker()
        Log.i(TAG, if (offlineItem != null) "playing saved download" else "playing via ${providers.getOrNull(providerIndex)?.name}, subs=${subs.size}")
    }

    /** Audio language picked for this title (if any), subtitles, quality cap, low-CPU mode. */
    private fun applyTrackPrefs(exo: ExoPlayer) {
        val lang = wantedLang()
        val sub = LocalStore.subtitleFor(key())
        val subsOn = if (sub != null) sub != "off" else settings.subtitlesOn
        val cap = settings.maxQuality
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .apply { if (lang != null) setPreferredAudioLanguages(lang) }
            .setPreferredTextLanguage(sub?.takeIf { it != "off" } ?: "en")
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subsOn)
            .setMaxVideoSize(cap * 16 / 9, cap)   // a 4K stream would stutter a weak device unless allowed
            .build()
    }

    /** Quiet streams: a loudness enhancer (with built-in limiter, so loud scenes don't clip). */
    private fun attachBoost(exo: ExoPlayer) {
        loudness?.release()
        loudness = null
        val sessionId = androidx.media3.common.util.Util.generateAudioSessionIdV21(this)
        exo.setAudioSessionId(sessionId)
        loudness = runCatching { android.media.audiofx.LoudnessEnhancer(sessionId) }.getOrNull()
        applyBoost()
    }

    private fun applyBoost() {
        val mb = when (boost) { 1 -> 600; 2 -> 1000; 3 -> 1500; else -> 0 }
        loudness?.let { runCatching { it.setTargetGain(mb); it.enabled = mb > 0 } }
    }

    private fun styleSubtitles() {
        listOfNotNull(playerView.subtitleView, subOverlay).forEach { it.apply {
            val st = LocalStore.settings()      // fresh: the player outlives a trip to Settings
            val text = when (st.subtitleColor) { 1 -> 0xFFFFE14D.toInt(); 2 -> 0xFF7DF9FF.toInt(); 3 -> 0xFF7CFC8A.toInt(); else -> Color.WHITE }
            val box = when (st.subtitleBg) { 1 -> 0x99000000.toInt(); 2 -> Color.BLACK; else -> Color.TRANSPARENT }
            // Embedded styles (colours, boxes baked into the track) would override the user's choice
            setApplyEmbeddedStyles(st.subtitleColor == 0 && st.subtitleBg == 0)
            setStyle(CaptionStyleCompat(text, box, Color.TRANSPARENT,
                if (box == Color.TRANSPARENT) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null))
            setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, st.subtitleDp.toFloat())
        } }
        placeSubs(subBottom(playerView.isControllerFullyVisible))
        if (!subsLayoutHooked) {
            subsLayoutHooked = true
            // First layout, rotation, leaving picture-in-picture: the shift is in pixels, so redo it
            playerView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop && !inPip) placeSubs(subBottom(playerView.isControllerFullyVisible))
            }
        }
    }

    private var subsLayoutHooked = false

    /**
     * Puts the subtitles [bottom] (share of the screen height) above the bottom edge by sliding the whole
     * subtitle layer. Padding alone isn't enough: many tracks pin their own line, which ignores padding.
     */
    private fun placeSubs(bottom: Float) {
        val shift = -(bottom - SUB_REST).coerceAtLeast(0f) * playerView.height
        listOfNotNull(playerView.subtitleView, subOverlay).forEach {
            it.setBottomPaddingFraction(SUB_REST)
            it.translationY = shift
        }
    }

    /** Subtitle height: the user's position, lifted clear of the time bar while controls show. */
    private fun subBottom(controls: Boolean): Float {
        val base = LocalStore.settings().subtitleBottom.coerceIn(SUB_REST, 0.82f)
        if (!controls) return base
        val bar = findViewById<View>(R.id.exo_bottom_bar)?.height ?: 0
        val above = if (bar > 0 && playerView.height > 0) (bar.toFloat() / playerView.height).coerceAtMost(0.6f) else 0f
        return maxOf(base, 0.2f, above)
    }

    private fun subtitlesShowing(): Boolean =
        player?.currentTracks?.groups?.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected } == true

    /** Roughly three lines of text above the subtitle baseline, in the middle of the screen: the area a drag can grab. */
    override fun subtitleBand(): android.graphics.RectF? {
        if (!subtitlesShowing() || inPip) return null
        val w = playerView.width.toFloat(); val h = playerView.height.toFloat()
        if (w <= 0 || h <= 0) return null
        val bottom = h * (1f - subBottom(playerView.isControllerFullyVisible))
        val text = LocalStore.settings().subtitleDp.toFloat().dp
        return android.graphics.RectF(w * 0.12f, bottom - text * 3.4f - 12f.dp, w * 0.88f, bottom + h * 0.07f)
    }

    override fun subtitleBottom(): Float = LocalStore.settings().subtitleBottom.coerceIn(SUB_REST, 0.82f)

    override fun moveSubtitles(bottom: Float, done: Boolean) {
        placeSubs(bottom)
        if (done) {
            LocalStore.saveSettings(LocalStore.settings().copy(subtitleBottom = bottom))
            scheduleHudHide(700)
        } else hud(R.drawable.ic_subtitles, "Subtitle position", null)
    }

    /** Switch the display to a refresh rate that fits the film (e.g. 24Hz) to remove judder. */
    private fun matchFrameRate(exo: ExoPlayer) {
        if (!settings.matchFrameRate) return
        val fps = exo.videoFormat?.frameRate?.takeIf { it > 0 } ?: return
        @Suppress("DEPRECATION") val display = windowManager.defaultDisplay
        val cur = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .filter { val r = it.refreshRate / fps; kotlin.math.abs(r - Math.round(r)) < 0.01f }
            .minByOrNull { it.refreshRate } ?: return
        if (best.modeId != cur.modeId) window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    // ── Controls ──────────────────────────────────────────────────────────────

    private fun setupControls() {
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<View>(R.id.loading_close).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_options).setOnClickListener { moreSheet() }
        findViewById<View>(R.id.btn_tracks).setOnClickListener { tracksSheet() }
        findViewById<View>(R.id.btn_lock).setOnClickListener { setLocked(true) }
        findViewById<View>(R.id.btn_pip).apply {
            visibility = if (pipSupported()) View.VISIBLE else View.GONE
            setOnClickListener { enterPip() }
        }
        findViewById<View>(R.id.btn_rew10).setOnClickListener { player?.let { p -> p.seekBack(); seekFlash(false, 10) } }
        findViewById<View>(R.id.btn_fwd10).setOnClickListener { player?.let { p -> p.seekForward(); seekFlash(true, 10) } }
        // Quiet text buttons: 18dp icons
        listOf(R.id.btn_speed, R.id.btn_tracks, R.id.btn_quality, R.id.btn_server, R.id.btn_episodes, R.id.btn_next_ep).forEach { id ->
            findViewById<TextView>(id).apply {
                val d = compoundDrawablesRelative[0]?.mutate()?.apply { setBounds(0, 0, 18.dp, 18.dp) }
                setCompoundDrawablesRelative(d, null, null, null)
            }
        }
        speedBtn.setOnClickListener { speedSheet() }
        qualityBtn.setOnClickListener { qualitySheet() }
        findViewById<View>(R.id.btn_server).setOnClickListener { serverSheet() }
        episodesBtn.setOnClickListener { openDrawer() }
        nextEpBtn.setOnClickListener { playNext() }
        unlockBtn.setOnClickListener { setLocked(false) }
        skipBtn.setOnClickListener { skip() }
        retryBtn.setOnClickListener { startEpisode(season, episode) }
        pickSourceBtn.setOnClickListener { serverSheet() }
        findViewById<View>(R.id.next_play).setOnClickListener { playNext() }
        findViewById<View>(R.id.next_dismiss).setOnClickListener { nextDismissed = true; hideNextCard() }
        drawerScrim.setOnClickListener { closeDrawer() }
        findViewById<View>(R.id.next_still).apply {
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 8f.dp) }
            clipToOutline = true
        }
        speedBtn.text = speedLabel(speed)
        val bottomBar = findViewById<View>(R.id.exo_bottom_bar)
        findViewById<com.anees.novamobile.ui.sources.FlowLayout>(R.id.bottom_buttons).endLast = true
        keepClearOfBars(bottomBar)
        // The bar is taller when its buttons wrap: skip / up-next follow it
        bottomBar.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            listOf(skipBtn, nextCard).forEach { card ->
                val lp = card.layoutParams as FrameLayout.LayoutParams
                val m = v.height + 12.dp
                if (v.height > 0 && lp.bottomMargin != m) card.post { lp.bottomMargin = m; card.layoutParams = lp }
            }
        }
        // Skip / up-next sit above the time bar while controls show, lower when they hide
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            val lift = if (v == View.VISIBLE) 0f else maxOf(bottomBar.height - 48.dp, 0).toFloat()
            skipBtn.animate().translationY(lift).setDuration(200).start()
            nextCard.animate().translationY(lift).setDuration(200).start()
            // Subtitles move up out of the way of the time bar while controls show
            placeSubs(subBottom(v == View.VISIBLE))
            if (v == View.VISIBLE) updateTimes()
        })
    }

    /** Gesture bar and cutout: the bars are hidden, but their space is still where the system takes swipes. */
    private fun keepClearOfBars(bottomBar: View) {
        val top = findViewById<View>(R.id.player_top)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(playerView) { _, ins ->
            val nav = ins.getInsetsIgnoringVisibility(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val cut = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            val l = maxOf(nav.left, cut.left); val r = maxOf(nav.right, cut.right)
            top.setPadding(8.dp + l, 8.dp + cut.top, 8.dp + r, 0)
            bottomBar.setPadding(16.dp + l, 0, 16.dp + r, maxOf(8.dp, nav.bottom, cut.bottom))
            ins
        }
    }

    private fun rotate() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun setLocked(on: Boolean) {
        locked = on
        unlockBtn.setImageResource(R.drawable.ic_lock)
        playerView.useController = !on
        if (on) {
            playerView.hideController()
            flashUnlock()
            hud(R.drawable.ic_lock, "Screen locked", null); scheduleHudHide(900)
        } else {
            unlockBtn.visibility = View.GONE
            playerView.showController()
        }
        updatePip()
    }

    private fun flashUnlock() {
        unlockBtn.animate().cancel()
        unlockBtn.visibility = View.VISIBLE
        unlockBtn.alpha = 1f
        unlockBtn.animate().alpha(0f).setStartDelay(2500).setDuration(300).withEndAction { if (locked) unlockBtn.visibility = View.GONE }.start()
    }

    private fun updateTimes() {
        val p = player ?: return
        val dur = p.duration.takeIf { it > 0 } ?: return
        val remaining = ((dur - p.currentPosition) / speed).toLong()
        val sleep = when {
            sleepAt > 0 -> "  ·  sleep in ${(sleepAt - SystemClock.elapsedRealtime()) / 60_000 + 1}m"
            sleepAtEnd -> "  ·  sleep at end"
            else -> ""
        }
        timeRemaining.text = "-${fmt(remaining)}"
        val ends = "ends ${android.text.format.DateFormat.getTimeFormat(this).format(Date(System.currentTimeMillis() + remaining))}$sleep"   // follows the phone's 12/24-hour setting
        topSub.text = if (episodeLine.isNotEmpty()) "$episodeLine  ·  $ends" else ends
    }

    private fun updateQualityLabel() {
        val p = player ?: return
        val h = p.videoSize.height.takeIf { it > 0 }
        val manual = p.trackSelectionParameters.overrides.keys.any { it.type == C.TRACK_TYPE_VIDEO }
        qualityBtn.text = when {
            offlineItem != null -> (if (offlinePartial) "Downloading" else "Downloaded") + (h?.let { " · ${it}p" } ?: "")
            h == null -> "Auto"
            manual -> "${h}p"
            else -> "Auto · ${h}p"
        }
    }

    private fun startTicker() {
        tickJob?.cancel()
        tickJob = lifecycleScope.launch {
            var n = 0
            while (isActive) {
                delay(250)
                val p = player ?: continue
                val pos = p.currentPosition
                val dur = p.duration.takeIf { it > 0 } ?: continue
                val remaining = dur - pos
                val next = nextEpisode

                // Up-next countdown fills the Play button, then plays the next episode
                if (nextCard.visibility == View.VISIBLE && nextDeadline > 0) {
                    val left = nextDeadline - SystemClock.elapsedRealtime()
                    nextCountdown.progress = (1000 - left * 1000 / UP_NEXT_MS).toInt().coerceIn(0, 1000)
                    if (left <= 0 && p.isPlaying) { playNext(); continue }
                }
                if (++n % 2 != 0) continue          // everything below: twice a second

                if (playerView.isControllerFullyVisible) updateTimes()

                // Skip intro (anime: AniSkip times; series: a hint shown 8s at most) / skip credits (anime)
                val intro = introRange
                val outro = outroRange
                val inIntro = intro != null && pos in intro && pos < intro.last - 3000
                val inOutro = outro != null && pos in outro && pos < outro.last - 3000 && (next == null || nextDismissed)
                val seriesHint = card.type == MediaType.SERIES
                if ((inIntro || inOutro) && !inPip && nextCard.visibility != View.VISIBLE) {
                    if (skipBtn.visibility != View.VISIBLE) {
                        skipBtn.text = when { inOutro -> "Skip Credits"; seriesHint -> "Skip  +85s"; else -> "Skip Intro" }
                        skipBtn.visibility = View.VISIBLE
                        skipBtn.alpha = 0f; skipBtn.animate().alpha(1f).setDuration(200).start()
                        skipShownAt = SystemClock.elapsedRealtime()
                    } else if (seriesHint && inIntro && SystemClock.elapsedRealtime() - skipShownAt > 8_000) {
                        skipBtn.visibility = View.GONE; introRange = null
                    }
                } else if (skipBtn.visibility == View.VISIBLE) skipBtn.visibility = View.GONE

                // Two minutes before the end, find the next episode's stream so "Next" starts at once
                if (next != null && !nextPrefetched && remaining in 1..120_000) {
                    nextPrefetched = true
                    Prefetcher.request(this@PlayerActivity, card, next.first, next.second, hostOverride = root)
                }
                // Up next: at the credits (when known) or 20s before the end
                val creditsAt = outro?.first ?: (dur - 20_000)
                if (next != null && !nextDismissed && pos >= creditsAt && remaining > 0 && nextCard.visibility != View.VISIBLE && !inPip)
                    showNextCard(countdown = settings.autoplayNext)
                // Seeked back out of the credits: no surprise jump to the next episode
                else if (nextCard.visibility == View.VISIBLE && pos < creditsAt - 5_000) hideNextCard()

                if (n % 20 == 0) saveProgress()
            }
        }
    }

    private fun showNextCard(countdown: Boolean) {
        val next = nextEpisode ?: return
        @Suppress("NAME_SHADOWING") val countdown = countdown && !sleepAtEnd   // "stop at the end" means no autoplay
        val ep = if (next.first == season) seasonEpisodes.firstOrNull { it.episodeNumber == next.second } else null
        findViewById<TextView>(R.id.next_title).text = buildString {
            append(if (card.type == MediaType.ANIME) "Episode ${next.second}" else "S${next.first} · E${next.second}")
            val f = filler?.at(next.first, next.second)
            (f?.title ?: ep?.name)?.takeIf { it.isNotBlank() }?.let { append("  ·  $it") }
            com.anees.novamobile.ui.common.FillerBadge.text(f?.kind)?.let { append("  ·  $it") }
            if (next.first == season && next.second > episode + 1) append("  (skipped ${next.second - episode - 1} filler)")
        }
        findViewById<ImageView>(R.id.next_still).load(ep?.stillPath?.let { "https://image.tmdb.org/t/p/w300$it" } ?: card.backdropUrl)
        nextDeadline = if (countdown) SystemClock.elapsedRealtime() + UP_NEXT_MS else 0
        nextCountdown.progress = if (countdown) 0 else 1000
        findViewById<TextView>(R.id.next_play_label).text = if (countdown) "Next episode" else "Play next"
        skipBtn.visibility = View.GONE
        nextCard.visibility = View.VISIBLE
        nextCard.alpha = 0f; nextCard.translationX = 40f.dp
        nextCard.animate().alpha(1f).translationX(0f).setDuration(250).start()
    }

    private fun hideNextCard() {
        nextDeadline = 0
        nextCard.animate().alpha(0f).setDuration(150).withEndAction { nextCard.visibility = View.GONE }.start()
    }

    // ── Gesture host ──────────────────────────────────────────────────────────

    override val enabled get() = !locked && loadingLayer.visibility != View.VISIBLE && drawer.visibility != View.VISIBLE
    override val swipes get() = settings.gestures
    override fun position() = player?.currentPosition ?: 0L
    override fun duration() = player?.duration ?: 0L
    override fun seekTo(ms: Long) { player?.seekTo(ms) }
    override fun togglePlay(): Boolean { val p = player ?: return false; p.playWhenReady = !p.playWhenReady; return p.playWhenReady }
    override fun setTempSpeed(speed: Float?) { player?.setPlaybackSpeed(speed ?: this.speed) }
    override fun boost() = boost
    override fun setBoost(level: Int) { boost = level; applyBoost() }
    override fun onResize(mode: Int) { settings = settings.copy(resizeMode = mode); LocalStore.saveSettings(LocalStore.settings().copy(resizeMode = mode)) }
    override fun onLockedTap() = flashUnlock()

    override fun hud(icon: Int, text: String, fraction: Float?) {
        hudHide?.let { hud.removeCallbacks(it) }
        // Everything, brightness and volume included, shows in the pill at the top
        hud.animate().cancel()
        hudIcon.setImageResource(icon)
        hudText.text = text
        hudBar.visibility = if (fraction == null) View.GONE else View.VISIBLE
        fraction?.let { hudBar.progress = (it * 1000).toInt() }
        if (hud.visibility != View.VISIBLE || hud.alpha < 1f) { hud.visibility = View.VISIBLE; hud.animate().alpha(1f).setDuration(120).start() }
    }

    /** Phone volume keys: same pill on top instead of the system slider covering the picture. */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode != android.view.KeyEvent.KEYCODE_VOLUME_UP && keyCode != android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
            return super.onKeyDown(keyCode, event)
        val audio = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val stream = android.media.AudioManager.STREAM_MUSIC
        audio.adjustStreamVolume(stream,
            if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) android.media.AudioManager.ADJUST_RAISE else android.media.AudioManager.ADJUST_LOWER, 0)
        val max = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        val cur = audio.getStreamVolume(stream)
        hud(R.drawable.ic_volume, if (cur == 0) "Muted" else "${cur * 100 / max}%", cur.toFloat() / max)
        scheduleHudHide(1200)
        return true
    }

    override fun hideHud() {
        hud.animate().alpha(0f).setDuration(200).withEndAction { hud.visibility = View.GONE }.start()
        listOf(R.id.side_left, R.id.side_right).map { findViewById<View>(it) }.filter { it.visibility == View.VISIBLE }
            .forEach { b -> b.animate().alpha(0f).setDuration(250).withEndAction { b.visibility = View.GONE }.start() }
    }

    private fun scheduleHudHide(ms: Long) {
        hudHide?.let { hud.removeCallbacks(it) }
        hudHide = Runnable { hideHud() }.also { hud.postDelayed(it, ms) }
    }

    override fun seekFlash(forward: Boolean, seconds: Int) {
        val v = if (forward) seekRight else seekLeft
        (if (forward) seekLeft else seekRight).visibility = View.GONE
        v.text = "$seconds seconds"
        v.animate().cancel()
        if (v.visibility != View.VISIBLE) { v.alpha = 0f; v.visibility = View.VISIBLE }
        v.animate().alpha(1f).setStartDelay(0).setDuration(100).withEndAction {
            v.animate().alpha(0f).setStartDelay(550).setDuration(250).withEndAction { v.visibility = View.GONE }.start()
        }.start()
    }

    // ── Picture-in-picture ────────────────────────────────────────────────────

    private fun pipSupported() = packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun pipParams(): PictureInPictureParams {
        val p = player
        val vs = p?.videoSize
        val ratio = if (vs != null && vs.width > 0 && vs.height > 0) {
            val r = vs.width.toFloat() * vs.pixelWidthHeightRatio / vs.height
            Rational((r.coerceIn(0.42f, 2.38f) * 1000).toInt(), 1000)
        } else Rational(16, 9)
        fun action(code: Int, icon: Int, label: String) = RemoteAction(Icon.createWithResource(this, icon), label, label,
            PendingIntent.getBroadcast(this, code, Intent(ACTION_PIP).setPackage(packageName).putExtra("a", code),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        val playing = p?.playWhenReady == true
        val b = PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(listOf(
                action(1, R.drawable.ic_replay10, "Back 10 seconds"),
                action(2, if (playing) R.drawable.ic_pause else R.drawable.ic_play, if (playing) "Pause" else "Play"),
                action(3, R.drawable.ic_forward10, "Forward 10 seconds"),
            ))
        val r = Rect(); playerView.getGlobalVisibleRect(r); if (!r.isEmpty) b.setSourceRectHint(r)
        if (Build.VERSION.SDK_INT >= 31) {
            b.setAutoEnterEnabled(settings.autoPip && p?.isPlaying == true && !locked)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun updatePip() {
        if (!pipSupported() || player == null) return
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    private fun enterPip() {
        if (!pipSupported() || player == null || loadingLayer.visibility == View.VISIBLE) return
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    /** Before Android 12 there's no auto-enter: going Home while playing opens PiP here. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && settings.autoPip && player?.isPlaying == true && !locked) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        playerView.useController = !inPip && !locked
        if (inPip) {
            playerView.hideController()
            listOf(hud, skipBtn, nextCard, seekLeft, seekRight, unlockBtn).forEach { it.visibility = View.GONE }
            closeDrawer()
            listOfNotNull(playerView.subtitleView, subOverlay).forEach { it.setFractionalTextSize(0.08f); it.translationY = 0f }
        } else {
            styleSubtitles()
            // PiP window closed with ✕: the activity is already stopped
            if (lifecycle.currentState == Lifecycle.State.CREATED) { saveProgress(); player?.pause(); finish() }
        }
    }

    // ── Episodes drawer ───────────────────────────────────────────────────────

    private fun openDrawer() {
        val list = findViewById<LinearLayout>(R.id.episodes_list)
        list.removeAllViews()
        val progress = LocalStore.episodeProgress(key())
        findViewById<TextView>(R.id.episodes_title).text = if (card.type == MediaType.ANIME) card.title else "${card.title} · Season $season"
        val rows: List<Triple<Int, String, String?>> = if (card.type == MediaType.SERIES)
            seasonEpisodes.map { Triple(it.episodeNumber, it.name, it.stillPath?.let { p -> "https://image.tmdb.org/t/p/w300$p" }) }
        else (1..(card.episodes ?: (episode + 1))).map { Triple(it, "", null) }
        var currentRow: View? = null
        rows.forEach { (num, name, still) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(16.dp, 8.dp, 16.dp, 8.dp)
                if (num == episode) setBackgroundColor(0x1AFFFFFF)
                setOnClickListener { closeDrawer(); if (num != episode) { saveProgress(); startEpisode(season, num) } }
            }
            Ui.pressable(row, 0.98f)
            val thumb = FrameLayout(this).apply {
                setBackgroundColor(0x22FFFFFF)
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 6f.dp) }
                clipToOutline = true
            }
            if (still != null) thumb.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; load(still) }, FrameLayout.LayoutParams(-1, -1))
            else thumb.addView(TextView(this).apply { text = "$num"; gravity = Gravity.CENTER; setTextColor(Ui.TEXT); textSize = 15f }, FrameLayout.LayoutParams(-1, -1))
            val p = progress["$season:$num"] ?: 0f
            if (p > 0.02f) thumb.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; this.progress = (p * 100).toInt(); progressDrawable = ContextCompat.getDrawable(this@PlayerActivity, R.drawable.seek_track)
            }, FrameLayout.LayoutParams(-1, 3.dp, Gravity.BOTTOM))
            row.addView(thumb, LinearLayout.LayoutParams(if (still != null) 120.dp else 44.dp, if (still != null) 68.dp else 44.dp))
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12.dp, 0, 0, 0)
                addView(TextView(this@PlayerActivity).apply {
                    text = if (name.isNotBlank()) "$num. $name" else "Episode $num"
                    setTextColor(if (num == episode) Ui.ACCENT else Ui.TEXT); textSize = 14f; maxLines = 2
                })
                val status = when { num == episode -> "Playing"; p >= 0.9f -> "Watched"; p > 0.02f -> "${(p * 100).toInt()}% watched"; else -> "" }
                if (status.isNotEmpty()) addView(TextView(this@PlayerActivity).apply { text = status; setTextColor(Ui.TEXT2); textSize = 12f })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            list.addView(row)
            if (num == episode) currentRow = row
        }
        playerView.hideController()
        drawerScrim.visibility = View.VISIBLE
        drawer.visibility = View.VISIBLE
        drawer.translationX = 380f.dp
        drawer.animate().translationX(0f).setDuration(220).start()
        val scroll = list.parent as ScrollView
        currentRow?.let { r -> scroll.post { scroll.smoothScrollTo(0, (r.top - 80.dp).coerceAtLeast(0)) } }
    }

    private fun closeDrawer() {
        if (drawer.visibility != View.VISIBLE) return
        drawerScrim.visibility = View.GONE
        drawer.animate().translationX(380f.dp).setDuration(180).withEndAction { drawer.visibility = View.GONE }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            drawer.visibility == View.VISIBLE -> closeDrawer()
            locked -> flashUnlock()
            nextCard.visibility == View.VISIBLE -> { nextDismissed = true; hideNextCard() }
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun skip() {
        val p = player ?: return
        val pos = p.currentPosition
        val outro = outroRange
        val intro = introRange
        when {
            outro != null && pos in outro -> if (nextEpisode != null) playNext() else p.seekTo(outro.last)
            card.type == MediaType.ANIME && intro != null -> { p.seekTo(intro.last); introRange = null }
            else -> { p.seekTo(pos + 85_000); introRange = null }
        }
        skipBtn.visibility = View.GONE
    }

    private fun playNext() {
        val next = nextEpisode ?: return
        saveProgress()
        nextCard.visibility = View.GONE
        startEpisode(next.first, next.second)
    }

    /** Watched download: auto-delete / queue the next ones, only once the player stops reading the file. */
    private fun finishOfflineIfWatched() {
        val p = player ?: return
        if (offlineItem != null && p.duration > 0 && p.currentPosition > p.duration * 0.95)
            com.anees.novamobile.download.SmartDownloads.onWatched(this, card, season, episode)
    }

    private fun saveProgress() {
        val p = player ?: return
        if (p.duration <= 0 || resumeFraction > 0f) return   // not at the resume point yet: don't overwrite it
        LocalStore.saveProgress(HistoryEntry(card, season, episode, p.currentPosition, p.duration))
        LocalStore.setEpisodeProgress(key(), season, episode, p.currentPosition.toFloat() / p.duration)
        if (!syncedWatched && p.currentPosition > p.duration * 0.9) { syncedWatched = true; com.anees.novamobile.sync.Sync.watched(card, season, episode) }
    }

    // ── Sheets: Speed · Audio & Subtitles · Quality · More (playback keeps going) ──

    private fun speedLabel(s: Float) = if (s == 1f) "1×" else "${s.toString().removeSuffix(".0")}×"

    private fun speedSheet() {
        val exo = player ?: return
        ActionSheet.show(this, "Playback speed", SPEEDS.map { sp ->
            ActionSheet.Item(if (sp == 1f) "Normal" else speedLabel(sp), checked = speed == sp) {
                speed = sp; exo.setPlaybackSpeed(sp); speedBtn.text = speedLabel(sp)
            }
        })
    }

    /** Turning subtitles on or off here becomes the default for every title, not just this one. */
    private fun rememberSubsOn(on: Boolean) {
        if (settings.subtitlesOn == on) return
        settings = settings.copy(subtitlesOn = on)
        LocalStore.saveSettings(LocalStore.settings().copy(subtitlesOn = on))
    }

    private fun tracksSheet() {
        val exo = player ?: return
        val items = mutableListOf<ActionSheet.Item>()
        val audio = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audio.sumOf { it.length } > 0) items += ActionSheet.Item("Audio", header = true)
        audio.forEach { g ->
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                items += ActionSheet.Item(trackName(f, "Track ${i + 1}"), checked = g.isTrackSelected(i)) {
                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                    (com.anees.novamobile.data.model.LangTags.norm(f.language) ?: com.anees.novamobile.data.model.LangTags.code(f.label))
                        ?.let { LocalStore.setAudioFor(key(), it) }   // remembered for the next episode
                }
            }
        }
        // Languages only other found sources have: picking one switches source at the same second
        val have = audio.flatMap { g -> (0 until g.length).mapNotNull { i -> val f = g.getTrackFormat(i)
            com.anees.novamobile.data.model.LangTags.norm(f.language) ?: com.anees.novamobile.data.model.LangTags.code(f.label) } }.toSet()
        val extra = langSources.filter { it.second.url != current?.url }
            .flatMap { (p, s, ls) -> ls.map { Triple(it, p, s) } }
            .filter { it.first !in have }.distinctBy { it.first }
        if (extra.isNotEmpty() && audio.sumOf { it.length } == 0) items += ActionSheet.Item("Audio", header = true)
        extra.forEach { (lang, p, s) ->
            items += ActionSheet.Item("${com.anees.novamobile.data.model.LangTags.name(lang) ?: lang}  ·  ${p.name}") {
                LocalStore.setAudioFor(key(), lang)
                switchTo(p, s)
            }
        }

        val text = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        items += ActionSheet.Item("Subtitles", header = true)
        items += ActionSheet.Item("Off", checked = text.none { it.isSelected }) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            LocalStore.setSubtitleFor(key(), "off")
            rememberSubsOn(false)
        }
        text.forEach { g ->
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                items += ActionSheet.Item(trackName(f, "Subtitle ${i + 1}"), checked = g.isTrackSelected(i)) {
                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                    LocalStore.setSubtitleFor(key(), com.anees.novamobile.data.model.LangTags.norm(f.language) ?: "en")
                    rememberSubsOn(true)
                }
            }
        }
        if (target != null) items += ActionSheet.Item("Find other subtitles…") { findSubsSheet() }
        items += ActionSheet.Item("Sync", header = true)
        items += ActionSheet.Item("Subtitle timing  ·  ${syncLabel(subSync.offsetMs)}") { syncSheet(subtitles = true) }
        items += ActionSheet.Item("Audio timing  ·  ${syncLabel(audioDelayMs)}") { syncSheet(subtitles = false) }
        items += ActionSheet.Item("Subtitle look", header = true)
        items += ActionSheet.Item("Size  ·  ${LocalStore.settings().subtitleDp}") { subtitleSizeSheet() }
        if (kotlin.math.abs(LocalStore.settings().subtitleBottom - 0.08f) > 0.005f)
            items += ActionSheet.Item("Move back to the bottom") {
                LocalStore.saveSettings(LocalStore.settings().copy(subtitleBottom = 0.08f)); styleSubtitles()
            }
        ActionSheet.show(this, "Audio & Subtitles", items, subtitle = "Drag the subtitles up or down to move them.")
    }

    private fun say(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** Downloaded and complete: subtitles can be timed to its audio. */
    private fun matchableDownload(): String? = offlineDlId?.takeIf { offlineItem != null && !offlinePartial }

    /** Every OpenSubtitles version for this title; picking one swaps it in (timed to the audio for downloads). */
    private fun findSubsSheet() {
        val t = target ?: return
        val dl = matchableDownload()
        if (!online()) { if (dl != null) autoMatch(dl) else say("Needs an internet connection"); return }
        val want = LocalStore.subtitleFor(key())?.takeIf { it != "off" } ?: "en"
        say("Looking for subtitles…")
        lifecycleScope.launch {
            val list = runCatching { OpenSubs.versions(t, repo, listOf(want, "en").distinct()) }.getOrDefault(emptyList())
            if (isDestroyed) return@launch
            if (list.isEmpty() && dl == null) { say("No other subtitles found"); return@launch }
            val items = mutableListOf<ActionSheet.Item>()
            if (dl != null) items += ActionSheet.Item("Best match for this audio  ·  automatic") { autoMatch(dl) }
            list.take(40).forEach { v ->
                val name = com.anees.novamobile.data.model.LangTags.name(v.lang) ?: v.lang
                items += ActionSheet.Item("$name  ·  ${v.release.ifBlank { "Unnamed" }.take(70)}${if (v.hearingImpaired) "  ·  SDH" else ""}  ·  ${v.downloads} downloads") { useVersion(v) }
            }
            ActionSheet.show(this@PlayerActivity, "Other subtitles", items,
                subtitle = if (dl != null) "The one you pick is timed to this download's audio."
                else "Pick the one named like your source; fine-tune with Subtitle timing.")
        }
    }

    /** Scores every version against the download's audio and keeps the best, shifted into place. */
    private fun autoMatch(dl: String) {
        say("Matching subtitles to the audio… this can take a minute")
        lifecycleScope.launch {
            val r = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.anees.novamobile.download.SubAligner.ensure(this@PlayerActivity, dl, force = true) }
            }.onFailure { Log.w(TAG, "subtitle match failed", it) }.getOrNull()
            if (isDestroyed || offlineDlId != dl) return@launch
            when (r?.outcome) {
                com.anees.novamobile.download.SubAligner.Outcome.CHANGED -> { reloadOfflineSubs(select = r.file, retimed = true); say("Subtitles matched to the audio") }
                com.anees.novamobile.download.SubAligner.Outcome.ALREADY_GOOD -> { if (r.file != null) reloadOfflineSubs(select = r.file); say("These subtitles already fit the audio best") }
                com.anees.novamobile.download.SubAligner.Outcome.NO_SUBTITLES -> say("No subtitles in this language to match")
                com.anees.novamobile.download.SubAligner.Outcome.NO_AUDIO -> say("Couldn't read this file's audio")
                else -> say("Couldn't match subtitles")
            }
        }
    }

    private fun useVersion(v: OpenSubs.Version) {
        say("Getting subtitles…")
        val s = season; val e = episode; val c = card   // the download is slow: the episode may change under it
        lifecycleScope.launch {
            val raw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { SubtitleCleaner.cleaned(this@PlayerActivity, v.url, com.anees.novamobile.data.api.RetrofitClient.base, emptyMap()) }.getOrNull()
            }
            if (isDestroyed || season != s || episode != e || card != c) return@launch
            if (raw == null || raw.length() < 20) { say("Couldn't get those subtitles"); return@launch }
            LocalStore.setSubtitleFor(key(), v.lang)
            rememberSubsOn(true)
            val dl = matchableDownload()
            if (dl != null) {
                val out = com.anees.novamobile.download.NovaDownloads.lateSubtitleFile(dl, 7, v.lang)
                say("Timing them to the audio…")
                val timed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.anees.novamobile.download.SubAligner.alignInto(this@PlayerActivity, dl, raw, out) }.getOrDefault(false)
                        .also { if (!it) raw.copyTo(out, overwrite = true) }
                }
                val moved = timed && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cueStarts(raw) != cueStarts(out) }
                if (isDestroyed || offlineDlId != dl) return@launch
                reloadOfflineSubs(select = out, retimed = moved)
                if (!timed) say("Couldn't read the audio; use Subtitle timing if they're off")
                return@launch
            }
            // Streaming: added to the playing item
            val p = player ?: return@launch
            val cur = p.currentMediaItem ?: return@launch
            val id = "nsub:pick${System.currentTimeMillis() % 100000}"
            val label = "${com.anees.novamobile.data.model.LangTags.name(v.lang) ?: v.lang} · picked"
            val conf = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(raw)).setMimeType(MimeTypes.TEXT_VTT)
                .setId(id).setLanguage(v.lang).setLabel(label).build()
            val configs = cur.localConfiguration?.subtitleConfigurations.orEmpty() + conf
            val pos = p.currentPosition
            p.setMediaItem(cur.buildUpon().setSubtitleConfigurations(configs).build(), pos)
            p.prepare()
            subSync.register(id, label) { raw }
            selectTextWhenReady(p, id)
        }
    }

    /** When each line of [f] starts: tells whether the aligner moved a subtitle or left it as it was. */
    private fun cueStarts(f: java.io.File) = com.anees.novamobile.download.SubText.cues(f.readText())?.map { it.startMs }

    private fun subtitleSizeSheet() {
        val now = LocalStore.settings().subtitleDp
        ActionSheet.show(this, "Subtitle size", com.anees.novamobile.data.local.SUBTITLE_SIZES.map { dp ->
            ActionSheet.Item(if (dp == 22) "22  ·  default" else dp.toString(), checked = dp == now) {
                settings = settings.copy(subtitleSize = dp)
                LocalStore.saveSettings(LocalStore.settings().copy(subtitleSize = dp))
                styleSubtitles()
            }
        })
    }

    private fun syncLabel(ms: Long) = when {
        ms == 0L -> "in sync"
        ms > 0 -> "+%.1fs later".format(ms / 1000f)
        else -> "%.1fs earlier".format(ms / 1000f)
    }

    /** Where manual timing is saved: this download, and this title's season and episode. */
    private fun syncKeys() = listOfNotNull(offlineDlId?.let { "dl:$it" }, "${key()}:$season:$episode")
    private fun savedSubOffset() = syncKeys().firstNotNullOfOrNull { LocalStore.subOffset(it) }
    private fun savedAudioDelay() = syncKeys().firstNotNullOfOrNull { LocalStore.audioDelay(it) }

    private var syncDialog: android.app.Dialog? = null
    private var lineDialog: android.app.Dialog? = null
    private var lineJob: Job? = null

    private fun closeSync() {
        lineJob?.cancel()
        lineDialog?.dismiss()
        syncDialog?.dismiss()
    }

    /** "Pick the line you hear": the video keeps playing, and the position at the tap sets the timing. */
    private fun pickLine(set: (Long) -> Unit) {
        if (lineJob?.isActive == true || lineDialog?.isShowing == true) return
        lineJob = lifecycleScope.launch {
            var all = subSync.lines()
            var waited = 0
            while (all == null && waited++ < 20) { delay(100); all = subSync.lines() }   // file still being read
            if (syncDialog?.isShowing != true) return@launch
            val now = player?.currentPosition ?: return@launch
            val picks = all?.let { LinePick.around(it, now, subSync.offsetMs, 60_000) }
            if (picks == null || picks.lines.isEmpty()) { say(if (all == null) "Loading the subtitle, try again in a moment" else "No subtitle lines near here"); return@launch }
            lineDialog = LinePicker.show(this@PlayerActivity, picks, subSync.offsetMs) { line ->
                player?.let { set(LinePick.offsetFor(it.currentPosition, line.startMs, 60_000)) }
            }
        }
    }

    /** Timing panel for subtitles or sound: live changes, saved for this episode and this download. */
    private fun syncSheet(subtitles: Boolean) {
        val cur = if (subtitles) subSync.offsetMs else audioDelayMs
        if (subtitles) subSync.preload()
        fun apply(ms: Long): Long {
            val v = ms.coerceIn(if (subtitles) -60_000L else -10_000L, if (subtitles) 60_000L else 10_000L)
            if (subtitles) { subSync.set(v); syncKeys().forEach { LocalStore.setSubOffset(it, v) } }
            else { audioDelayMs = v; audioDelay?.delayMs = v; syncKeys().forEach { LocalStore.setAudioDelay(it, v) } }
            hud(if (subtitles) R.drawable.ic_subtitles else R.drawable.ic_volume,
                "${if (subtitles) "Subtitles" else "Audio"} ${"%+.2f".format(java.util.Locale.US, v / 1000.0)} s", null)
            scheduleHudHide(1200)
            return v
        }
        val note = when {
            subtitles && subSync.laterOnly() -> "This subtitle is inside the stream: it can only move later. Saved for this episode."
            subtitles -> "Words before the speech: use +. After it: use −. Saved for this episode."
            else -> "Voices before lips move: use +. After: use −. Saved for this episode."
        }
        syncDialog = SyncPanel.show(this, if (subtitles) "Subtitle timing" else "Audio timing", note, cur, if (subtitles) 60_000 else 10_000,
            onChange = { apply(it) }, heardNow = if (subtitles) ({ subSync.offsetForNow() }) else null,
            pickLine = if (subtitles && subSync.hasFile()) ({ set -> pickLine(set) }) else null)
    }

    private fun qualitySheet() {
        val exo = player ?: return
        val items = mutableListOf<ActionSheet.Item>()
        val manual = exo.trackSelectionParameters.overrides.keys.any { it.type == C.TRACK_TYPE_VIDEO }
        items += ActionSheet.Item("Auto (recommended)", checked = !manual) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
        }
        exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.forEach { g ->
            // Below-720p variants are hidden only when the stream really has better ones,
            // so a 480p-only last-resort stream still offers its only quality
            val maxH = (0 until g.length).map { g.getTrackFormat(it).height }.filter { it > 0 }.maxOrNull() ?: 0
            (0 until g.length).sortedByDescending { g.getTrackFormat(it).height }.forEach { i ->
                val f = g.getTrackFormat(i)
                val h = f.height
                if (h <= 0 || h > settings.maxQuality) return@forEach
                if (maxH >= QualityGate.MIN_HEIGHT && h < QualityGate.MIN_HEIGHT) return@forEach
                val mbps = f.bitrate.takeIf { it > 0 }?.let { "  ·  %.1f Mbps".format(it / 1_000_000f) } ?: ""
                items += ActionSheet.Item("${h}p$mbps", checked = manual && exo.trackSelectionParameters.overrides[g.mediaTrackGroup]?.trackIndices?.contains(i) == true) {
                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                }
            }
        }
        ActionSheet.show(this, "Quality", items, subtitle = when {
            offlineItem != null -> "Downloaded copy"
            items.size == 1 -> "This stream has one quality"
            else -> null
        })
    }

    private fun moreSheet() {
        val items = mutableListOf<ActionSheet.Item>()
        items += ActionSheet.Item("Sleep timer", header = true)
        val left = if (sleepAt > 0) (sleepAt - SystemClock.elapsedRealtime()) / 60_000 else 0
        items += ActionSheet.Item(if (sleepAt > 0) "On · ${left + 1} min left" else "Off", checked = sleepAt == 0L && !sleepAtEnd) { setSleep(0) }
        listOf(15, 30, 60).forEach { m -> items += ActionSheet.Item("$m minutes") { setSleep(m) } }
        items += ActionSheet.Item("End of this ${if (card.type == MediaType.MOVIE) "movie" else "episode"}", checked = sleepAtEnd) { setSleep(-1) }

        items += ActionSheet.Item("Picture", header = true)
        items += ActionSheet.Item(if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) "Rotate to portrait" else "Rotate to landscape") { rotate() }
        // Zoom presets (pinch for any value 100%–400%); subtitles stay in place at any zoom
        val fill = gestures.fillZoom()
        val stretched = playerView.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FILL
        val z = gestures.zoom
        listOf(1f to "Fit  ·  100%", fill to "Fill screen  ·  ${(fill * 100).toInt()}%", 1.25f to "125%", 1.5f to "150%", 2f to "200%").distinctBy { it.first }.forEach { (v, label) ->
            items += ActionSheet.Item(label, checked = !stretched && kotlin.math.abs(z - v) < 0.01f) { gestures.setZoom(v); scheduleHudHide(1000) }
        }
        items += ActionSheet.Item("Stretch", checked = stretched) {
            gestures.setZoom(1f, showHud = false)
            playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL; onResize(AspectRatioFrameLayout.RESIZE_MODE_FILL)
        }

        items += ActionSheet.Item("Volume boost", header = true)
        listOf("Off", "+6 dB", "+10 dB", "+15 dB").forEachIndexed { i, label ->
            items += ActionSheet.Item(label, checked = boost == i) {
                boost = i
                applyBoost()
                LocalStore.saveSettings(LocalStore.settings().copy(volumeBoost = i))   // quiet sources stay fixed next time
            }
        }
        if (offlineItem == null) {
            items += ActionSheet.Item("Source", header = true)
            items += ActionSheet.Item("Switch server…") { serverSheet() }
            if (current != null) items += ActionSheet.Item("Open in another player…") { openExternal() }
        }
        items += ActionSheet.Item("Advanced", header = true)
        items += ActionSheet.Item("Playback stats", checked = statsJob != null) { toggleStats() }
        ActionSheet.show(this, null, items)
    }

    // ── External player ───────────────────────────────────────────────────────

    /**
     * Hands the stream to VLC, MX Player, mpv… at the same second. Headers travel in the extras those
     * players read; a player that ignores them can fail on sources that check the Referer.
     */
    private fun openExternal() {
        val s = current ?: return
        val pos = player?.currentPosition?.coerceAtLeast(0) ?: 0
        val hls = s.url.substringBefore('?').endsWith(".m3u8", true) || s.url.contains(".m3u8")
        val headers = (s.headers + ("User-Agent" to s.userAgent)).filter { it.value.isNotBlank() }
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(android.net.Uri.parse(s.url), if (hls) "application/x-mpegURL" else "video/*")
            .putExtra("title", title())
            .putExtra("position", pos.toInt())                                          // MX Player, VLC, mpv
            .putExtra("headers", headers.flatMap { listOf(it.key, it.value) }.toTypedArray())   // MX Player, mpv
            .putExtra("http-user-agent", s.userAgent)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        saveProgress()
        player?.pause()
        runCatching { startActivity(Intent.createChooser(view, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { android.widget.Toast.makeText(this, "No video player app found", android.widget.Toast.LENGTH_SHORT).show() }
    }

    // ── Playback stats ────────────────────────────────────────────────────────

    private var statsJob: Job? = null
    private var statsView: TextView? = null

    private fun toggleStats() {
        if (statsJob != null) {
            statsJob?.cancel(); statsJob = null
            statsView?.visibility = View.GONE
            return
        }
        val tv = statsView ?: TextView(this).apply {
            textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.WHITE); setBackgroundColor(0xB3000000.toInt())
            setPadding(10.dp, 8.dp, 10.dp, 8.dp); setLineSpacing(0f, 1.15f)
            isClickable = false; isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            root.addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(16.dp, 64.dp, 0, 0) })
            statsView = this
        }
        tv.visibility = View.VISIBLE
        statsJob = lifecycleScope.launch {
            while (true) {
                tv.visibility = if (inPip) View.GONE else View.VISIBLE
                tv.text = statsText()
                delay(1000)
            }
        }
    }

    private fun statsText(): String {
        val p = player ?: return "No stream"
        fun kbps(b: Int) = if (b > 0) "${b / 1000} kbps" else "–"
        val v = p.videoFormat
        val a = p.audioFormat
        val lines = mutableListOf<String>()
        lines += "Video   " + (v?.let {
            listOfNotNull("${it.width}×${it.height}", it.frameRate.takeIf { f -> f > 0 }?.let { f -> "${"%.0f".format(f)} fps" },
                it.codecs ?: it.sampleMimeType?.substringAfter('/'), kbps(it.bitrate).takeIf { k -> k != "–" }).joinToString("  ")
        } ?: "–")
        lines += "Audio   " + (a?.let {
            listOfNotNull(it.codecs ?: it.sampleMimeType?.substringAfter('/'), it.channelCount.takeIf { c -> c > 0 }?.let { c -> "$c ch" },
                it.sampleRate.takeIf { r -> r > 0 }?.let { r -> "${r / 1000} kHz" }, it.language, kbps(it.bitrate).takeIf { k -> k != "–" }).joinToString("  ")
        } ?: "–")
        lines += "Buffer  ${"%.1f".format(p.totalBufferedDuration / 1000f)} s"
        lines += "Dropped ${p.videoDecoderCounters?.droppedBufferCount ?: 0} frames"
        bandwidthMeter?.bitrateEstimate?.takeIf { it > 0 }?.let { lines += "Network ${"%.1f".format(it / 1_000_000f)} Mbps" }
        lines += "Speed   ${p.playbackParameters.speed}×"
        lines += "Source  " + if (offlineItem != null) "Download" else
            listOfNotNull(providers.getOrNull(providerIndex)?.name, current?.url?.let { runCatching { android.net.Uri.parse(it).host }.getOrNull() }).joinToString("  ·  ")
        return lines.joinToString("\n")
    }

    /** Every server with its languages, type, qualities, size and running time; tap = play it from the same second. */
    private fun serverSheet() {
        if (offlineItem != null) { android.widget.Toast.makeText(this, "Playing the downloaded copy", android.widget.Toast.LENGTH_SHORT).show(); return }
        val t = target ?: run { sourceSheet(); return }
        val expected = if (card.type == MediaType.MOVIE || t.isMovie) card.runtime
            else seasonEpisodes.firstOrNull { it.episodeNumber == episode }?.runtime
        val movie = card.type == MediaType.MOVIE || t.isMovie
        com.anees.novamobile.ui.sources.SourcesPage(this, card, season, episode, com.anees.novamobile.ui.sources.SourcesPage.Mode.STREAM,
            { expected }, playingUrl = current?.url) { pick ->
            if (pick == null) { userPicked = false; return@SourcesPage }   // Auto: keep what plays; the next search goes by your settings
            usedCache = false
            userPicked = true
            val (name, v) = StreamExtractor.splitPick(pick.provider)
            val p = providers.firstOrNull { it.name == name } ?: return@SourcesPage
            spent.remove(p)   // picked by hand: try it again
            val s = pick.stream?.let { StreamExtractor.variant(it, null) } ?: StreamExtractor.cached(p, t)?.let { StreamExtractor.variant(it, v) }
            if (s != null && pick.height > 0 && s.options.isNullOrEmpty()) pickedHeight = pick.height
            if (s != null) switchTo(p, if (pick.height > 0) com.anees.novamobile.download.DownloadStarter.pickOption(s, pick.height) else s)
            else switchSource(providers.indexOf(p).coerceAtLeast(0))
        }.show()
    }

    private fun sourceSheet() {
        ActionSheet.show(this, "Source", providers.mapIndexed { i, p ->
            val ms = LocalStore.providerSpeed(p.name)
            ActionSheet.Item(p.name + (if (ms > 0) "  ·  ~${(ms + 500) / 1000}s" else "") + (if (p.multiAudio) "  ·  multi-audio" else ""),
                checked = i == providerIndex && player != null) {
                if (i != providerIndex || player == null) { usedCache = false; userPicked = true; spent.remove(p); switchSource(i) }
            }
        }, subtitle = "If a stream stutters or lacks your language, try another")
    }

    /** minutes > 0: stop after that long; -1: at the end of this episode; 0: off. */
    private fun setSleep(minutes: Int) {
        sleepJob?.cancel()
        sleepAt = 0; sleepAtEnd = minutes < 0
        if (sleepAtEnd && nextDeadline > 0) {   // a countdown already running stops
            nextDeadline = 0
            nextCountdown.progress = 1000
            findViewById<TextView>(R.id.next_play_label).text = "Play next"
        }
        if (minutes > 0) {
            sleepAt = SystemClock.elapsedRealtime() + minutes * 60_000L
            sleepJob = lifecycleScope.launch { delay(minutes * 60_000L); goToSleep() }
        }
        hud(R.drawable.ic_pause, when {
            minutes > 0 -> "Sleep in $minutes minutes"
            minutes < 0 -> "Stops at the end"
            else -> "Sleep timer off"
        }, null)
        scheduleHudHide(1200)
    }

    private fun goToSleep() {
        saveProgress()
        player?.pause()
        finish()
    }

    private fun trackName(f: Format, fallback: String): String {
        val lang = f.language?.let { Locale(it).displayLanguage }?.takeIf { it.isNotBlank() && it != "und" }
        val channels = when (f.channelCount) { 6 -> "5.1"; 8 -> "7.1"; else -> null }
        return listOfNotNull(f.label, lang, channels).distinct().joinToString(" · ").ifBlank { fallback }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun key() = "${card.type}:${card.id}"

    private fun title() = when {
        card.type == MediaType.MOVIE || target?.isMovie == true -> card.title
        card.type == MediaType.ANIME -> "${card.title} · Episode $episode"
        else -> "${card.title} · S$season E$episode"
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun showStatus(msg: String) {
        loadingBar.visibility = View.VISIBLE
        retryBtn.visibility = View.GONE; pickSourceBtn.visibility = View.GONE   // working again: no stale error buttons
        statusText.text = msg
    }

    private fun showRetry(msg: String, retry: Boolean = true) {
        loadingLayer.alpha = 1f
        loadingLayer.visibility = View.VISIBLE
        loadingBar.visibility = View.INVISIBLE
        statusText.text = msg
        if (retry) {
            retryBtn.visibility = View.VISIBLE; retryBtn.requestFocus()
            pickSourceBtn.visibility = if (target != null) View.VISIBLE else View.GONE
        }
    }

    /** Reads `ip_cidr` from a JWT `token=` param if present; otherwise prefer IPv6 like Chromium does. */
    private fun tokenPrefersV6(url: String): Boolean = runCatching {
        val jwt = Uri.parse(url).getQueryParameter("token") ?: return true
        val payload = String(android.util.Base64.decode(jwt.split(".")[1], android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING))
        val cidr = Regex(""""ip_cidr"\s*:\s*"([^"]+)"""").find(payload)?.groupValues?.get(1) ?: return true
        cidr.contains(':')
    }.getOrDefault(true)

    private fun subLabel(url: String, i: Int): String =
        SubtitleCleaner.langOf(url)?.let { Locale(it).displayLanguage } ?: if (i == 0) "English" else "Subtitles ${i + 1}"

    private fun releasePlayer() {
        finishOfflineIfWatched()
        bandwidthMeter?.bitrateEstimate?.takeIf { it > 300_000 }?.let { LocalStore.setLastBandwidth(it) }
        session?.release()
        session = null
        loudness?.release()
        loudness = null
        readyTimeout?.cancel()
        tickJob?.cancel()
        player?.release()
        player = null
        playerView.player = null
        buffering.visibility = View.GONE
    }

    /** Hide status + navigation bars (swipe from the edge brings them back briefly). */
    private fun immersive() {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
        if (!inPip) { resumeOnReturn = player?.isPlaying == true; player?.pause() }      // in picture-in-picture it keeps playing
    }

    override fun onDestroy() {
        super.onDestroy()
        if (live?.get() === this) live = null
        closeSync()
        runCatching { unregisterReceiver(pipReceiver) }
        runCatching { unregisterReceiver(screenOffReceiver) }
        subSync.set(0)
        streamJob?.cancel()
        extrasJob?.cancel()
        sniffers.toList().forEach { it.release() }
        Prefetcher.cancel()
        releasePlayer()
        if (settings.matchFrameRate) window.attributes = window.attributes.apply { preferredDisplayModeId = originalModeId }
    }
}
