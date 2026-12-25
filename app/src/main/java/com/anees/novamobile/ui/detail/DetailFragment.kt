package com.anees.novamobile.ui.detail

import android.content.Intent
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.anees.novamobile.ui.common.dp
import com.anees.novamobile.ui.common.aired
import com.anees.novamobile.R
import com.anees.novamobile.data.local.LocalStore
import com.anees.novamobile.data.model.Episode
import com.anees.novamobile.data.model.MediaCard
import com.anees.novamobile.data.model.MediaType
import com.anees.novamobile.data.repository.MediaRepository
import com.anees.novamobile.ui.player.PlayerActivity
import com.anees.novamobile.ui.common.ActionSheet
import com.google.gson.Gson
import kotlinx.coroutines.launch

class DetailFragment : Fragment() {

    companion object {
        private const val ARG_CARD = "card_json"
        private const val ARG_S = "focus_s"
        private const val ARG_E = "focus_e"
        /** [season]/[episode] > 0: open on that episode (new-episode alert, calendar) instead of the history one. */
        fun newInstance(card: MediaCard, season: Int = 0, episode: Int = 0) = DetailFragment().apply {
            arguments = Bundle().apply { putString(ARG_CARD, Gson().toJson(card)); putInt(ARG_S, season); putInt(ARG_E, episode) }
        }
    }

    private val repo = MediaRepository()
    private lateinit var card: MediaCard
    private lateinit var playBtn: Button
    private lateinit var listBtn: Button
    private var season = 1
    private var episode = 1

    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View =
        inflater.inflate(R.layout.fragment_detail, c, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        card = Gson().fromJson(arguments?.getString(ARG_CARD), MediaCard::class.java) ?: return
        playBtn = view.findViewById(R.id.detail_play)
        listBtn = view.findViewById(R.id.detail_list)
        val trailerBtn = view.findViewById<Button>(R.id.detail_trailer)
        setupDownloads(view)
        val loading = view.findViewById<ProgressBar>(R.id.detail_loading)

        view.findViewById<ImageView>(R.id.detail_backdrop).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setScale(0.7f, 0.7f, 0.7f, 1f) })
            load(card.backdropUrl ?: card.posterUrl) { crossfade(300) }
        }
        view.findViewById<TextView>(R.id.detail_title).text = card.title
        view.findViewById<TextView>(R.id.detail_overview).text = card.overview
        renderMeta(view, card)
        setupTopBar(view)
        // The bigger sizes of the XML icons would crowd the button
        view.findViewById<TextView>(R.id.download_season).apply {
            val icon = compoundDrawablesRelative[0]?.mutate()?.apply { setBounds(0, 0, 18.dp, 18.dp) }
            setCompoundDrawablesRelative(icon, null, null, null)
        }

        // Resume from history if present; a new-episode alert / calendar tap opens on that episode instead
        applyHistory()
        updatePlayLabel()
        updateListLabel()

        playBtn.setOnClickListener {
            // Movies are saved as 0/0: open them the same way so a downloaded copy is found
            if (card.type == MediaType.MOVIE) PlayerActivity.launch(requireContext(), card, 0, 0)
            else PlayerActivity.launch(requireContext(), card, season, episode)
        }
        // Every stream from every source, grouped by cut and quality; the pick plays and sticks to the title
        view.findViewById<TextView>(R.id.detail_sources).apply {
            val d = compoundDrawablesRelative[0]?.mutate()?.apply { val px = (18 * resources.displayMetrics.density).toInt(); setBounds(0, 0, px, px) }
            setCompoundDrawablesRelative(d, null, null, null)
        }.setOnClickListener {
            val act = activity as? androidx.appcompat.app.AppCompatActivity ?: return@setOnClickListener
            val s = if (card.type == com.anees.novamobile.data.model.MediaType.MOVIE) 0 else season.coerceAtLeast(1)
            val e = if (card.type == com.anees.novamobile.data.model.MediaType.MOVIE) 0 else episode.coerceAtLeast(1)
            com.anees.novamobile.ui.sources.SourcesPage(act, card, s, e, com.anees.novamobile.ui.sources.SourcesPage.Mode.STREAM, { expectedMinutes(s, e) }) {
                PlayerActivity.launch(act, card, s, e)   // the sheet can outlive this fragment
            }.show()
        }
        listBtn.setOnClickListener { com.anees.novamobile.ui.common.Ui.confirm(it); LocalStore.toggleWatchlist(card); updateListLabel() }
        trailerBtn.setOnClickListener {
            loading.visibility = View.VISIBLE
            viewLifecycleOwner.lifecycleScope.launch {
                val key = repo.trailerKey(card)
                loading.visibility = View.GONE
                val ctx = context ?: return@launch
                if (key == null) { Toast.makeText(ctx, "No trailer found", Toast.LENGTH_SHORT).show(); return@launch }
                openTrailer(key)
            }
        }
        view.findViewById<View>(R.id.detail_back).setOnClickListener { parentFragmentManager.popBackStack() }
        view.findViewById<View>(R.id.detail_share).setOnClickListener { share() }
        // Tap the description to expand it
        view.findViewById<TextView>(R.id.detail_overview).let { o -> o.setOnClickListener { o.maxLines = if (o.maxLines == 4) 40 else 4 } }
        // Instant Play: find the stream for the episode Play would start, while the user reads
        view.postDelayed({
            context?.let { com.anees.novamobile.ui.player.Prefetcher.request(it, card, season, episode) }
        }, 600)

        if (card.type != MediaType.MOVIE) viewLifecycleOwner.lifecycleScope.launch { showNext(view) }

        // Episodes take their place at once, as grey rows, while the show's details load
        if (card.type != MediaType.MOVIE) {
            view.findViewById<View>(R.id.episode_section).visibility = View.VISIBLE
            showEpisodesLoading(view)
        }

        // Enrich with full details (runtime, genres, seasons, episodes)
        viewLifecycleOwner.lifecycleScope.launch(kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("NovaTV", "detail load failed", e) }) {
            launch { showRelated(view) }
            launch { showCast(view) }
            if (repo.isBlocked(card)) {
                view.findViewById<TextView>(R.id.detail_overview).text = "This title isn't available in Nova TV."
                listOf(playBtn, listBtn, trailerBtn, view.findViewById<View>(R.id.detail_sources), view.findViewById<View>(R.id.detail_download), view.findViewById<View>(R.id.episode_section)).forEach { it.visibility = View.GONE }
                return@launch
            }
            when (card.type) {
                MediaType.MOVIE -> repo.getMovieDetail(card.id)?.let { d ->
                    card = card.copy(imdbId = d.imdbId, runtime = d.runtime, genres = d.genres.ifEmpty { card.genres })
                    view.let { renderMeta(it, card) }
                    launch { loadImdb(view) }
                }
                MediaType.SERIES -> repo.getSeriesDetail(card.id)?.let { (c, raw) ->
                    card = card.copy(imdbId = c.imdbId, totalSeasons = raw.numberOfSeasons)
                    renderMeta(view, card)
                    launch { loadImdb(view) }
                    // New / unaired shows list no season with episodes yet: still show season 1
                    val seasons = raw.seasons?.filter { it.seasonNumber > 0 && it.episodeCount > 0 }?.map { it.seasonNumber }
                        ?.takeIf { it.isNotEmpty() } ?: listOf(1)
                    setupSeasons(view, seasons)
                } ?: setupSeasons(view, (1..(card.totalSeasons ?: 1).coerceAtLeast(1)).toList())   // offline: episodes say so + retry
                MediaType.ANIME -> {
                    val full = repo.getAnimeDetail(card.id)
                    if (full != null) card = card.copy(episodes = full.episodes ?: card.episodes)
                    renderMeta(view, card)
                    val count = (card.episodes ?: 1).coerceIn(1, 2000)
                    view.findViewById<View>(R.id.episode_section).visibility = View.VISIBLE
                    showEpisodes(view, (1..count).map { Episode(it, "Episode $it", it, 1) })
                }
            }
        }
    }

    /** "S2 E14 in 2d 5h" under the title while the show is airing; refreshed every minute while on screen. */
    private suspend fun showNext(view: View) {
        val ep = com.anees.novamobile.calendar.AiringCalendar.next(card) ?: return
        val tv = view.findViewById<TextView>(R.id.detail_next) ?: return
        viewLifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                val text = com.anees.novamobile.calendar.AiringCalendar.countdown(ep)
                tv.text = text ?: ""
                tv.visibility = if (text != null) View.VISIBLE else View.GONE
                if (text == null) return@repeatOnLifecycle
                kotlinx.coroutines.delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
    }

    override fun onDestroyView() {
        com.anees.novamobile.ui.player.Prefetcher.cancel()
        super.onDestroyView()
    }

    override fun onPause() {
        super.onPause()
        dlTick.removeCallbacks(dlRunnable)
    }

    override fun onResume() {
        super.onResume()
        dlTick.postDelayed(dlRunnable, 1000)
        if (!::playBtn.isInitialized) return
        applyHistory()
        updatePlayLabel()
        view?.findViewById<RecyclerView>(R.id.episode_list)?.adapter?.notifyDataSetChanged()
    }

    // ── Downloads ─────────────────────────────────────────────────────────────

    private var currentEpisodes: List<Episode> = emptyList()

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun dlState(s: Int, e: Int): String? {
        val d = com.anees.novamobile.download.NovaDownloads.get(requireContext(), com.anees.novamobile.download.DownloadMeta.id(card, s, e)) ?: return null
        return when (d.state) {
            androidx.media3.exoplayer.offline.Download.STATE_COMPLETED -> "✓"
            androidx.media3.exoplayer.offline.Download.STATE_FAILED -> null
            else -> "${d.percentDownloaded.toInt().coerceAtLeast(0)}%"
        }
    }

    /** Every download starts in the download sheet: quality, then live progress with actions. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    /** Download: every version from every source first; tapping one starts it (live status in the download sheet).
     *  With asking turned off it starts at once; [ask] (long press) brings the choice back. */
    private fun download(items: List<com.anees.novamobile.download.DownloadStarter.Item>, ask: Boolean = LocalStore.settings().dlAskQuality) {
        val act = activity as? androidx.appcompat.app.AppCompatActivity ?: return
        val first = items.firstOrNull() ?: return
        val sheet = com.anees.novamobile.ui.downloads.DownloadSheet
        // Already downloaded (single): the sheet says so and offers Play
        if (items.size == 1 && com.anees.novamobile.download.NovaDownloads.completed(act, com.anees.novamobile.download.DownloadMeta.id(first.card, first.season, first.episode))) {
            sheet.show(act, items) { refreshDownloads() }; return
        }
        if (!ask) { sheet.quick(act, items) { refreshDownloads() }; return }
        com.anees.novamobile.ui.sources.SourcesPage(act, first.card, first.season, first.episode, com.anees.novamobile.ui.sources.SourcesPage.Mode.DOWNLOAD,
            { first.minutes ?: expectedMinutes(first.season, first.episode) }, count = items.size,
            moreOptions = { sheet.show(act, items) { refreshDownloads() } }) { pick ->
            sheet.startNow(act, items, pick?.provider, pick?.height?.takeIf { it > 0 }, pick?.bytes) { refreshDownloads() }
        }.show()
    }

    /** Official runtime: the movie's, else this episode's (when its season is loaded). */
    private fun expectedMinutes(s: Int, e: Int): Int? =
        if (card.type == com.anees.novamobile.data.model.MediaType.MOVIE) card.runtime
        else currentEpisodes.firstOrNull { it.seasonNumber == s && it.episodeNumber == e }?.runtime

    /** Download button + episode rings follow the downloads live while this page is open. */
    private val dlTick = android.os.Handler(android.os.Looper.getMainLooper())
    private val dlRunnable = object : Runnable {
        override fun run() { refreshDownloads(); dlTick.postDelayed(this, 1000) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun refreshDownloads() {
        val v = view ?: return
        if (!isAdded) return
        setupDownloads(v)
        v.findViewById<RecyclerView>(R.id.episode_list)?.adapter?.let { it.notifyItemRangeChanged(0, it.itemCount, "dl") }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun episodeDownload(ep: Episode) {
        val ctx = requireContext()
        val s = if (card.type == MediaType.ANIME) 1 else ep.seasonNumber
        val item = com.anees.novamobile.download.DownloadStarter.Item(card, s, ep.episodeNumber)
        val d = com.anees.novamobile.download.NovaDownloads.get(ctx, com.anees.novamobile.download.DownloadMeta.id(card, s, ep.episodeNumber))
        when {
            d == null -> download(listOf(item))
            d.state == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED -> ActionSheet.show(ctx, "Episode ${ep.episodeNumber}", listOf(
                ActionSheet.Item("Play downloaded") { PlayerActivity.launch(ctx, card, s, ep.episodeNumber) },
                ActionSheet.Item("Go to Downloads") { (activity as? com.anees.novamobile.MainActivity)?.openDownloadsShow(card) },
                ActionSheet.Item("Save to phone…") { (activity as? com.anees.novamobile.MainActivity)?.let { com.anees.novamobile.ui.downloads.SaveToPhone.show(it, listOf(d)) } },
                ActionSheet.Item("Delete download") { com.anees.novamobile.ui.downloads.DownloadUi.delete(ctx, listOf(d)) { dlTick.postDelayed({ refreshDownloads() }, 300) } },
            ), subtitle = com.anees.novamobile.download.DownloadMeta.of(d)?.let { com.anees.novamobile.ui.downloads.DownloadUi.details(it) }?.ifBlank { null })
            else -> { com.anees.novamobile.ui.downloads.DownloadUi.toggle(ctx, d); refreshDownloads() }
        }
    }

    private fun setupDownloads(view: View) {
        val btn = view.findViewById<Button>(R.id.detail_download)
        val seasonBtn = view.findViewById<TextView>(R.id.download_season)
        if (card.type == MediaType.MOVIE) {
            btn.text = when (val st = dlState(0, 0)) { null -> "Download"; "✓" -> "Downloaded"; else -> "Downloading $st" }
            btn.setOnClickListener {
                if (dlState(0, 0) == null) { download(listOf(com.anees.novamobile.download.DownloadStarter.Item(card, 0, 0))); btn.text = "Queued" }
                else (activity as? com.anees.novamobile.MainActivity)?.openDownloads()
            }
            btn.setOnLongClickListener {
                if (dlState(0, 0) != null) return@setOnLongClickListener false
                download(listOf(com.anees.novamobile.download.DownloadStarter.Item(card, 0, 0)), ask = true); true
            }
        } else {
            btn.text = when (val st = dlState(season.coerceAtLeast(1), episode.coerceAtLeast(1))) { null -> "Download"; "✓" -> "Downloaded"; else -> "Downloading $st" }
            btn.setOnClickListener { download(listOf(com.anees.novamobile.download.DownloadStarter.Item(card, season, episode))) }
            btn.setOnLongClickListener { download(listOf(com.anees.novamobile.download.DownloadStarter.Item(card, season, episode)), ask = true); true }
        }
        topIcon(btn, if (btn.text == "Downloaded") R.drawable.ic_check else R.drawable.ic_download)
        seasonBtn.setOnClickListener { downloadSeason(LocalStore.settings().dlAskQuality) }
        seasonBtn.setOnLongClickListener { downloadSeason(ask = true); true }
    }

    private fun downloadSeason(ask: Boolean) {
        if (card.type == MediaType.ANIME) {
            val total = currentEpisodes.size
            val ranges = (1..total step 12).map { it to minOf(it + 11, total) }
            ActionSheet.show(requireContext(), "Download episodes", ranges.map { (a, b) ->
                ActionSheet.Item("Episodes $a–$b") { download((a..b).map { com.anees.novamobile.download.DownloadStarter.Item(card, 1, it) }, ask) }
            } + ActionSheet.Item("All $total episodes") { download((1..total).map { com.anees.novamobile.download.DownloadStarter.Item(card, 1, it) }, ask) })
        } else downloadAired(currentEpisodes, ask)
    }

    /** Several episodes at once: the ones still to air have nothing to download. */
    private fun downloadAired(eps: List<Episode>, ask: Boolean = LocalStore.settings().dlAskQuality) {
        val out = eps.filter { it.aired() }
        if (out.isEmpty() && eps.isNotEmpty()) { Toast.makeText(requireContext(), "No episodes have aired yet", Toast.LENGTH_SHORT).show(); return }
        download(out.map { com.anees.novamobile.download.DownloadStarter.Item(card, if (card.type == MediaType.ANIME) 1 else it.seasonNumber, it.episodeNumber, title = it.name.ifBlank { null }, minutes = it.runtime) }, ask)
    }

    private fun episodeMenu(ep: Episode) {
        val s = if (card.type == MediaType.ANIME) 1 else ep.seasonNumber
        val rest = currentEpisodes.filter { it.episodeNumber >= ep.episodeNumber }
        val out = rest.count { it.aired() }
        ActionSheet.show(requireContext(), "Episode ${ep.episodeNumber}", listOf(
            ActionSheet.Item("Play") { PlayerActivity.launch(requireContext(), card, s, ep.episodeNumber) },
            ActionSheet.Item("Download Episode") { download(listOf(com.anees.novamobile.download.DownloadStarter.Item(card, s, ep.episodeNumber))) },
            ActionSheet.Item("Download From Here ($out)") { downloadAired(rest) }
        ))
    }

    private var imdbRating: String? = null

    private suspend fun loadImdb(view: View) {
        val id = card.imdbId?.takeIf { it.startsWith("tt") } ?: return
        imdbRating = repo.imdbRating(id, card.type == MediaType.SERIES) ?: return
        if (isAdded) renderMeta(view, card)
    }

    private fun renderMeta(view: View, c: MediaCard) {
        view.findViewById<TextView>(R.id.detail_meta).text = listOfNotNull(
            c.year.ifEmpty { null },
            c.rating.takeIf { it > 0 }?.let { "★ ${"%.1f".format(it)}" },
            imdbRating?.let { "IMDb $it" },
            c.runtime?.takeIf { it > 0 }?.let { "${it / 60}h ${it % 60}m" },
            c.totalSeasons?.let { "$it Season${if (it > 1) "s" else ""}" },
            c.episodes?.takeIf { c.type == MediaType.ANIME }?.let { "$it Episodes" },
            c.genres.ifEmpty { null },
            com.anees.novamobile.data.model.LangTags.label(c, LocalStore.audioLangs("${c.type}:${c.id}"))?.let { "🔊 $it" }
        ).joinToString("  ·  ")
    }

    private fun updatePlayLabel() {
        val h = LocalStore.historyFor(card)
        val resume = h != null && h.positionMs > 30_000 && (card.type != MediaType.MOVIE || h.progress < 0.95f)
        val where = when (card.type) {
            MediaType.MOVIE -> ""
            MediaType.ANIME -> "  Ep $episode"
            MediaType.SERIES -> "  S$season · E$episode"
        }
        playBtn.text = (if (resume && h!!.season.coerceAtLeast(1) == season && h.episode.coerceAtLeast(1) == episode) "Resume" else "Play") + where
        playBtn.text = com.anees.novamobile.ui.common.Ui.iconText(requireContext(), R.drawable.ic_play, playBtn.text.toString(), playBtn.currentTextColor)
    }

    private fun updateListLabel() {
        val saved = LocalStore.inWatchlist(card)
        listBtn.text = if (saved) "In My List" else "My List"
        listBtn.contentDescription = if (saved) "In My List, remove" else "Add to My List"
        topIcon(listBtn, if (saved) R.drawable.ic_check else R.drawable.ic_add)
    }

    private fun topIcon(btn: Button, icon: Int) {
        if (btn.tag == icon) return   // the download button is repainted every second
        btn.tag = icon
        btn.setCompoundDrawablesRelativeWithIntrinsicBounds(0, icon, 0, 0)
    }

    /** Back and Share sit on a bar that goes black as the backdrop scrolls away, then carries the title. */
    private fun setupTopBar(view: View) {
        val bar = view.findViewById<View>(R.id.detail_bar)
        val bg = bar.background.mutate().apply { alpha = 0 }
        val barTitle = view.findViewById<TextView>(R.id.detail_bar_title).apply { text = card.title }
        val title = view.findViewById<View>(R.id.detail_title)
        val body = title.parent as View
        val header = view.findViewById<View>(R.id.detail_header)
        fun paint(y: Int) {
            val end = (header.height - bar.height).coerceAtLeast(1)
            val a = ((y - end + bar.height).toFloat() / bar.height.coerceAtLeast(1)).coerceIn(0f, 1f)
            bg.alpha = (a * 255).toInt()
            val solid = a >= 1f
            if (bar.isClickable != solid) bar.isClickable = solid
            barTitle.alpha = if (solid && y + bar.height >= body.top + title.bottom) 1f else 0f
        }
        bar.isClickable = false
        val scroll = view.findViewById<androidx.core.widget.NestedScrollView>(R.id.detail_scroll)
        scroll.setOnScrollChangeListener(androidx.core.widget.NestedScrollView.OnScrollChangeListener { _, _, y, _, _ -> paint(y) })
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
            v.setPadding(v.paddingLeft, 4.dp + insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars()).top, v.paddingRight, v.paddingBottom); insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(bar)
    }

    private fun openTrailer(key: String) {
        val uri = Uri.parse("https://www.youtube.com/watch?v=$key")
        val ctx = requireContext()
        val smartTube = Intent(Intent.ACTION_VIEW, uri).setPackage("org.smarttube.stable")
        runCatching { startActivity(smartTube) }.recoverCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            .onFailure { Toast.makeText(ctx, "Install SmartTube to watch trailers", Toast.LENGTH_SHORT).show() }
    }

    /** History's episode, unless a focused episode (alert / calendar) is newer than it: that one stays picked. */
    private fun applyHistory() {
        val fs = arguments?.getInt(ARG_S) ?: 0
        val fe = arguments?.getInt(ARG_E) ?: 0
        val h = LocalStore.historyFor(card)
        val hs = h?.season?.coerceAtLeast(1); val he = h?.episode?.coerceAtLeast(1)
        if (fs > 0 && fe > 0 && (hs == null || he == null || hs < fs || (hs == fs && he < fe))) { season = fs; episode = fe; return }
        if (hs != null && he != null) { season = hs; episode = he }
    }

    // ── Seasons / episodes ────────────────────────────────────────────────────

    private fun setupSeasons(view: View, seasons: List<Int>) {
        val ctx = context ?: return
        view.findViewById<View>(R.id.episode_section).visibility = View.VISIBLE
        val chips = view.findViewById<LinearLayout>(R.id.season_chips)
        val dp = resources.displayMetrics.density
        chips.removeAllViews()
        if (season !in seasons) { season = seasons.first(); episode = 1; updatePlayLabel() }

        seasons.forEach { s ->
            chips.addView(TextView(ctx).apply {
                text = "Season $s"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()), intArrayOf(0xFF000000.toInt(), 0xE6FFFFFF.toInt())))
                setBackgroundResource(R.drawable.season_chip)
                setPadding((16 * dp).toInt(), 0, (16 * dp).toInt(), 0)   // after the background: it brings its own
                isFocusable = true
                isSelected = s == season
                setOnClickListener { loadSeason(view, s, chips) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (48 * dp).toInt()).apply { marginEnd = (8 * dp).toInt() })
        }
        loadSeason(view, season, chips, keepEpisode = true)
    }

    private var seasonJob: kotlinx.coroutines.Job? = null

    private fun loadSeason(view: View, s: Int, chips: LinearLayout, keepEpisode: Boolean = false) {
        for (i in 0 until chips.childCount) chips.getChildAt(i).isSelected = (chips.getChildAt(i) as TextView).text == "Season $s"
        showSelectedChip(chips)
        showEpisodesLoading(view)
        seasonJob?.cancel()   // a slow earlier season must not render over the one just tapped
        seasonJob = viewLifecycleOwner.lifecycleScope.launch {
            val eps = repo.getSeasonEpisodes(card.id, s)
            if (!keepEpisode) { season = s; episode = 1; updatePlayLabel() }
            if (eps.isEmpty()) showEpisodesFailed(view, s, chips, keepEpisode) else showEpisodes(view, eps)
        }
    }

    private fun showSelectedChip(chips: LinearLayout) {
        val scroller = chips.parent as? android.widget.HorizontalScrollView ?: return
        chips.post {
            val chip = (0 until chips.childCount).map { chips.getChildAt(it) }.firstOrNull { it.isSelected } ?: return@post
            scroller.smoothScrollTo(scroller.paddingLeft + chip.left - (scroller.width - chip.width) / 2, 0)
        }
    }

    private fun showEpisodesLoading(view: View) {
        view.findViewById<View>(R.id.download_season).visibility = View.GONE
        singleRow(view) { EpisodeSkeleton(it) }
    }

    /** The episode list holding one full-width thing instead of episodes. */
    private fun singleRow(view: View, make: (android.content.Context) -> View) {
        val list = view.findViewById<RecyclerView>(R.id.episode_list)
        list.layoutManager = LinearLayoutManager(list.context)
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = 1
            override fun onCreateViewHolder(p: ViewGroup, t: Int) = object : RecyclerView.ViewHolder(make(p.context).apply {
                layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
            }) {}
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, p: Int) {}
        }
    }

    /** Season didn't load (offline / TMDB error): one tappable line instead of a blank list. */
    private fun showEpisodesFailed(view: View, s: Int, chips: LinearLayout, keepEpisode: Boolean) {
        if (context == null) return
        singleRow(view) { ctx ->
            LinearLayout(ctx).apply {
                gravity = Gravity.CENTER; minimumHeight = 72.dp
                setOnClickListener { loadSeason(view, s, chips, keepEpisode) }
                addView(TextView(ctx).apply { text = "Couldn't load episodes."; textSize = 14f; setTextColor(0xCCFFFFFF.toInt()) })
                addView(TextView(ctx).apply { text = "Try again"; textSize = 14f; setTextColor(0xFF0A84FF.toInt()); setPadding(8.dp, 0, 0, 0) })
            }
        }
    }

    private fun showEpisodes(view: View, eps: List<Episode>) {
        currentEpisodes = eps
        view.findViewById<View>(R.id.download_season).visibility = View.VISIBLE
        // Real episode runtimes, and only what isn't downloaded yet
        val q = LocalStore.settings().dlQuality
        val left = eps.filter { it.aired() && dlState(if (card.type == MediaType.ANIME) 1 else it.seasonNumber, it.episodeNumber) != "✓" }
        val est = android.text.format.Formatter.formatShortFileSize(requireContext(), left.sumOf { ep ->
            ep.runtime?.takeIf { it > 0 }?.let { com.anees.novamobile.download.DownloadStarter.estimateMinutes(it, q) }
                ?: com.anees.novamobile.download.DownloadStarter.estimateBytes(card, q) })
        view.findViewById<TextView>(R.id.download_season).text =
            if (card.type == MediaType.ANIME) "Download Episodes…" else "Download Season ${eps.firstOrNull()?.seasonNumber ?: season}" + if (left.isEmpty()) "" else "  ·  ~$est"
        val list = view.findViewById<RecyclerView>(R.id.episode_list)
        list.layoutManager = LinearLayoutManager(requireContext())   // phone: vertical episode list
        list.itemAnimator = null
        list.adapter = EpisodeAdapter(eps) { ep ->
            season = if (card.type == MediaType.ANIME) 1 else ep.seasonNumber
            episode = ep.episodeNumber
            updatePlayLabel()
            PlayerActivity.launch(requireContext(), card, season, episode)
        }
        // Anime: filler / mixed / recap badges and real episode titles (animefillerlist.com, cached)
        if (com.anees.novamobile.data.sources.anime.FillerInfo.applies(card)) viewLifecycleOwner.lifecycleScope.launch {
            val f = com.anees.novamobile.data.sources.anime.FillerInfo.forShow(card)
            if (f.eps.isNotEmpty()) (list.adapter as? EpisodeAdapter)?.let { a -> a.filler = f; a.notifyDataSetChanged() }
        }
    }

    /** Title, year and a link anyone can open (TMDB / AniList page), through the system share sheet. */
    private fun share() {
        val url = when (card.type) {
            MediaType.MOVIE -> "https://www.themoviedb.org/movie/${card.id}"
            MediaType.SERIES -> "https://www.themoviedb.org/tv/${card.id}"
            MediaType.ANIME -> "https://anilist.co/anime/${card.id}"
        }
        val name = card.title + card.year.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .putExtra(Intent.EXTRA_TEXT, "$name\n$url")
        runCatching { startActivity(Intent.createChooser(send, "Share")) }
    }

    private suspend fun showCast(view: View) {
        val people = repo.cast(card)
        if (people.isEmpty() || !isAdded) return
        view.findViewById<View>(R.id.cast_title).visibility = View.VISIBLE
        view.findViewById<RecyclerView>(R.id.cast_list).apply {
            visibility = View.VISIBLE
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            itemAnimator = null
            adapter = CastAdapter(people)
        }
    }

    /** Round photo, name, role. Tap opens everything else that person is in. */
    private inner class CastAdapter(val people: List<com.anees.novamobile.data.api.CastMember>) : RecyclerView.Adapter<CastAdapter.VH>() {
        inner class VH(val box: android.widget.LinearLayout, val photo: ImageView, val name: TextView, val role: TextView) : RecyclerView.ViewHolder(box)

        override fun getItemCount() = people.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val d = ctx.resources.displayMetrics.density
            fun px(v: Int) = (v * d).toInt()
            val photo = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.skeleton)
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) = o.setOval(0, 0, v.width, v.height)
                }
                clipToOutline = true
            }
            fun line(size: Float, color: Int) = TextView(ctx).apply {
                textSize = size; setTextColor(color); gravity = android.view.Gravity.CENTER_HORIZONTAL
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val name = line(12f, 0xE6FFFFFF.toInt()).apply { setPadding(0, px(6), 0, 0) }
            val role = line(11f, 0x99FFFFFF.toInt())
            val box = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
                layoutParams = RecyclerView.LayoutParams(px(84), ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(px(4), 0, px(4), 0)
                addView(photo, android.widget.LinearLayout.LayoutParams(px(68), px(68)))
                addView(name); addView(role)
                com.anees.novamobile.ui.common.Ui.pressable(this, 0.95f)
            }
            return VH(box, photo, name, role).also { h ->
                box.setOnClickListener {
                    val p = people.getOrNull(h.bindingAdapterPosition) ?: return@setOnClickListener
                    (activity as? com.anees.novamobile.MainActivity)?.openPerson(p.id, p.name, p.photoUrl)
                }
            }
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val p = people[position]
            h.name.text = p.name
            h.role.text = p.role
            h.role.visibility = if (p.role.isBlank()) View.GONE else View.VISIBLE
            h.box.contentDescription = listOf(p.name, p.role).filter { it.isNotBlank() }.joinToString(", ")
            h.photo.load(p.photoUrl) { crossfade(150) }
        }
    }

    private suspend fun showRelated(view: View) {
        val cards = repo.related(card).take(15)
        if (cards.isEmpty() || !isAdded) return
        view.findViewById<View>(R.id.related_title).visibility = View.VISIBLE
        view.findViewById<RecyclerView>(R.id.related_list).apply {
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            itemAnimator = null
            adapter = com.anees.novamobile.ui.home.MediaCardAdapter(cards,
                onLongClick = { _, c -> com.anees.novamobile.ui.common.QuickActions.show(requireContext(), c) },
                onClick = { _, c -> (activity as? com.anees.novamobile.MainActivity)?.openDetail(c) })
        }
    }

    private inner class EpisodeAdapter(val eps: List<Episode>, val onClick: (Episode) -> Unit) :
        RecyclerView.Adapter<EpisodeAdapter.VH>() {
        private val progress get() = LocalStore.episodeProgress("${card.type}:${card.id}")
        var filler: com.anees.novamobile.data.sources.anime.FillerInfo.Show? = com.anees.novamobile.data.sources.anime.FillerInfo.cached(card)

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val frame: FrameLayout = v.findViewById(R.id.ep_frame)
            val still: ImageView = v.findViewById(R.id.ep_still)
            val number: TextView = v.findViewById(R.id.ep_number)
            val title: TextView = v.findViewById(R.id.ep_title)
            val desc: TextView = v.findViewById(R.id.ep_desc)
            val date: TextView = v.findViewById(R.id.ep_date)
            val status: TextView = v.findViewById(R.id.ep_status)
            val badge: TextView = v.findViewById(R.id.ep_badge)
            val dim: View = v.findViewById(R.id.ep_dim)
            val bar: ProgressBar = v.findViewById(R.id.ep_progress)
            val dl: com.anees.novamobile.ui.downloads.ProgressRing = v.findViewById(R.id.ep_dl)

            init {
                val r = 10f * v.resources.displayMetrics.density
                frame.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, o: Outline) = o.setRoundRect(0, 0, view.width, view.height, r)
                }
                frame.clipToOutline = true
                v.setOnClickListener { bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let { onClick(eps[it]) } }
                v.setOnLongClickListener { bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let { episodeMenu(eps[it]) }; true }
                dl.setOnClickListener { com.anees.novamobile.ui.common.Ui.tick(it); bindingAdapterPosition.takeIf { p -> p != RecyclerView.NO_POSITION }?.let { p -> episodeDownload(eps[p]) } }
            }
        }

        override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_episode, p, false))
        override fun getItemCount() = eps.size

        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        private fun bindRing(h: VH, ep: Episode) {
            val s = if (card.type == MediaType.ANIME) 1 else ep.seasonNumber
            val d = com.anees.novamobile.download.NovaDownloads.get(requireContext(), com.anees.novamobile.download.DownloadMeta.id(card, s, ep.episodeNumber))
            h.dl.state = com.anees.novamobile.ui.downloads.DownloadUi.ring(d)
            h.dl.progress = ((d?.percentDownloaded ?: 0f) / 100f).coerceAtLeast(0f)
        }

        override fun onBindViewHolder(h: VH, i: Int, payloads: MutableList<Any>) {
            if (payloads.contains("dl")) bindRing(h, eps[i]) else onBindViewHolder(h, i)
        }

        override fun onBindViewHolder(h: VH, i: Int) {
            bindRing(h, eps[i])
            val ep = eps[i]
            h.title.text = if (card.type == MediaType.ANIME) "Episode ${ep.episodeNumber}" else "${ep.episodeNumber}. ${ep.name}"
            h.number.text = ep.episodeNumber.toString()
            val sNum = if (card.type == MediaType.ANIME) 1 else ep.seasonNumber
            val prog = progress["$sNum:${ep.episodeNumber}"] ?: 0f
            val watched = prog >= 0.9f
            // Status line: Watched / time left (download state lives in the ring on the right)
            val parts = mutableListOf<String>()
            if (watched) parts += "Watched"
            else if (prog > 0.02f) parts += ep.runtime?.let { "${(it * (1 - prog)).toInt().coerceAtLeast(1)} min left" } ?: "${(prog * 100).toInt()}% watched"
            h.status.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
            h.status.text = parts.joinToString("   ")
            h.status.setTextColor(if (watched) 0xFF30D158.toInt() else 0xCCFFFFFF.toInt())
            val f = filler?.at(if (card.type == MediaType.ANIME) 1 else ep.seasonNumber, ep.episodeNumber)
            if (card.type == MediaType.ANIME && f?.title != null) h.title.text = "${ep.episodeNumber}. ${f.title}"
            com.anees.novamobile.ui.common.FillerBadge.apply(h.badge, f?.kind)
            h.dim.visibility = if (watched) View.VISIBLE else View.GONE
            h.title.alpha = if (watched) 0.6f else 1f
            // Release date: "Nov 10, 2026" once out, "Coming Nov 10" before (shown in the status line)
            val air = ep.airDate?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            val upcoming = air != null && air.isAfter(java.time.LocalDate.now())
            if (upcoming) {
                h.status.visibility = View.VISIBLE
                h.status.text = "Coming " + air!!.format(java.time.format.DateTimeFormatter.ofPattern(if (air.year == java.time.LocalDate.now().year) "EEE, MMM d" else "MMM d, yyyy"))
                h.status.setTextColor(0xFF0A84FF.toInt())
            }
            val date = air?.takeIf { !upcoming }?.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy"))
            h.date.text = listOfNotNull(date, ep.runtime?.let { "${it}m" }).joinToString("  ·  ")
            h.date.visibility = if (h.date.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            h.desc.text = ep.overview.trim()
            h.desc.visibility = if (h.desc.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            if (ep.stillPath != null) {
                h.number.visibility = View.GONE
                h.still.load("https://image.tmdb.org/t/p/w300${ep.stillPath}") { crossfade(false) }
            } else {
                h.number.visibility = View.VISIBLE
                h.still.setImageDrawable(null)
            }
            h.bar.visibility = if (prog > 0.02f && !watched) View.VISIBLE else View.GONE
            h.bar.progress = (prog * 1000).toInt()
        }
    }
}
