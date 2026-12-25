package com.anees.novamobile.ui.home

import com.anees.novamobile.ui.common.Parts
import com.anees.novamobile.ui.common.dp
import android.graphics.Outline
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.anees.novamobile.R
import com.anees.novamobile.data.model.MediaCard
import com.anees.novamobile.data.model.MediaType
import com.anees.novamobile.data.model.LangTags
import com.anees.novamobile.data.local.LocalStore

/** Poster (2:3) or wide (16:9, backdrop) cards. Focus = zoom only: no shadows, which this GPU draws slowly. */
class MediaCardAdapter(
    private val items: List<MediaCard>,
    private val progress: List<Float>? = null,
    private val subtitles: List<String?>? = null,
    private val wide: Boolean = false,
    private val ranked: Boolean = false,
    private val onFocus: (MediaCard) -> Unit = {},
    private val onLongClick: ((Int, MediaCard) -> Unit)? = null,
    /** Grids of search / browse results: two title lines tell long names apart. */
    private val twoLines: Boolean = false,
    /** Mixed results: say what each one is first. */
    private val typeFirst: Boolean = false,
    private val onClick: (Int, MediaCard) -> Unit
) : RecyclerView.Adapter<MediaCardAdapter.VH>() {

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val frame: FrameLayout = view.findViewById(R.id.card_frame)
        val poster: ImageView = view.findViewById(R.id.card_poster)
        val title: TextView = view.findViewById(R.id.card_title)
        val meta: TextView = view.findViewById(R.id.card_meta)
        val badge: TextView = view.findViewById(R.id.card_badge)
        val bar: ProgressBar = view.findViewById(R.id.card_progress)
        val lang: TextView = view.findViewById(R.id.card_lang)
        val rank: TextView = view.findViewById(R.id.card_rank)
        val fallback: TextView = view.findViewById(R.id.card_fallback)
        internal val posterState = PosterFallback(fallback)

        init {
            val radius = 10f * view.resources.displayMetrics.density
            frame.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, radius)
            }
            frame.clipToOutline = true
            // Touch: a light press-down scale instead of TV focus zoom
            view.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
                false
            }
            view.setOnClickListener { pos()?.let { onClick(it, items[it]) } }
            view.setOnLongClickListener { pos()?.let { onLongClick?.invoke(it, items[it]) }; onLongClick != null }
        }

        private fun pos() = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }
    }

    override fun getItemViewType(position: Int) = if (wide) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(if (viewType == 1) R.layout.card_wide else R.layout.card_media, parent, false)
        // In a grid the card fills its column; half the 10dp gap on each side
        if ((parent as? RecyclerView)?.layoutManager is androidx.recyclerview.widget.GridLayoutManager)
            (view.layoutParams as ViewGroup.MarginLayoutParams).apply { width = ViewGroup.LayoutParams.MATCH_PARENT; marginStart = 5.dp; marginEnd = 5.dp }
        return VH(view).also { if (twoLines) { it.title.maxLines = 2; it.meta.maxLines = 2 } }
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val card = items[position]
        // No crossfade on posters: fades cost extra frames while scrolling on this box
        holder.fallback.text = card.title
        holder.poster.load(if (wide) card.backdropUrl ?: card.posterUrl else card.posterUrl) { crossfade(false); listener(holder.posterState) }
        holder.title.text = card.title
        holder.title.alpha = 0.9f
        holder.meta.text = subtitles?.getOrNull(position) ?: cardMeta(card.year, card.rating, if (!typeFirst) null else
            when (card.type) { MediaType.MOVIE -> "Movie"; MediaType.SERIES -> "Series"; MediaType.ANIME -> "Anime" })
        holder.itemView.contentDescription = listOfNotNull(
            card.title,
            when (card.type) { MediaType.MOVIE -> "Movie"; MediaType.SERIES -> "Series"; MediaType.ANIME -> "Anime" },
            card.year.ifEmpty { null },
            card.rating.takeIf { it > 0 }?.let { "rated ${"%.1f".format(it)}" }
        ).joinToString(", ")
        val fresh = isNew(card.released)
        // No type chips on posters (Apple style); only a quiet "New" when it's recent
        holder.badge.text = "New"
        holder.badge.visibility = if (!wide && fresh) View.VISIBLE else View.GONE
        holder.badge.setBackgroundResource(if (fresh) R.drawable.badge_new else R.drawable.badge_pill)
        holder.rank.visibility = if (ranked) View.VISIBLE else View.GONE
        holder.rank.text = (position + 1).toString()
        val tag = LangTags.label(card, LocalStore.audioLangs("${card.type}:${card.id}"))
        holder.lang.text = tag
        holder.lang.visibility = if (tag != null && progress == null && !ranked) View.VISIBLE else View.GONE
        val p = progress?.getOrNull(position)
        holder.bar.visibility = if (p != null && p > 0f) View.VISIBLE else View.GONE
        holder.bar.progress = ((p ?: 0f) * 1000).toInt()
    }
}

/** Released within the last 14 days (and not in the future). */
private fun isNew(date: String?): Boolean {
    if (date == null || date.length < 10) return false
    return runCatching {
        val d = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(date.take(10))!!.time
        val age = System.currentTimeMillis() - d
        age in 0..14L * 24 * 3600 * 1000
    }.getOrDefault(false)
}

/** Columns of at least 112dp between the 16dp edges, 10dp apart. */
internal fun android.content.Context.posterColumns(): Int {
    val dm = resources.displayMetrics
    return ((dm.widthPixels / dm.density - 22) / 122f).toInt().coerceAtLeast(3)
}

/** Poster grid: columns line up with the 16dp screen edges, with air between rows so captions don't touch the next poster. */
internal fun RecyclerView.posterGrid(): Int {
    val columns = context.posterColumns()
    layoutManager = androidx.recyclerview.widget.GridLayoutManager(context, columns)
    val side = (Parts.EDGE - 5).dp   // each card adds the other 5dp
    setPadding(side, paddingTop, side, paddingBottom)
    clipToPadding = false
    val gap = 18.dp
    addItemDecoration(object : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(out: android.graphics.Rect, v: View, parent: RecyclerView, state: RecyclerView.State) { out.bottom = gap }
    })
    return columns
}
