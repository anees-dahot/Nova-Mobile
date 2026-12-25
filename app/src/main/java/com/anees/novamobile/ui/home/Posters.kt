package com.anees.novamobile.ui.home

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import coil.load
import coil.request.ErrorResult
import coil.request.ImageRequest
import com.anees.novamobile.R
import com.anees.novamobile.data.model.MediaType
import com.anees.novamobile.ui.common.Parts
import com.anees.novamobile.ui.common.Ui
import com.anees.novamobile.ui.common.dp

/** Card caption: only the parts that exist, so a missing year leaves no gap. */
internal fun cardMeta(year: String, rating: Double, type: String? = null): String =
    listOfNotNull(type, year.ifEmpty { null }, rating.takeIf { it > 0 }?.let { "★ ${"%.1f".format(it)}" }).joinToString(" · ")

/** Where a Home row's chevron goes: a tab, or Browse with the filter that lists the same titles. */
data class SeeAll(
    val tab: Int? = null,
    val type: MediaType = MediaType.MOVIE,
    val genre: Int? = null,
    val lang: String? = null,
    val sort: String = "popularity.desc",
    /** My List opens on History. */
    val history: Boolean = false
) {
    companion object {
        const val MOVIES = 1
        const val SERIES = 2
        const val ANIME = 3
        const val DOWNLOADS = 6
        const val MY_LIST = 7

        /** Only exact matches: anything else gets no chevron. [page] is the Home category (0 = For You). */
        fun of(title: String, page: Int): SeeAll? {
            val top = "vote_average.desc"
            val series = MediaType.SERIES
            return when {
                title == "Bollywood" -> SeeAll(lang = "hi")
                title == "Hindi Series" -> SeeAll(type = series, lang = "hi")
                title == "Pakistani Dramas" -> SeeAll(type = series, lang = "ur")
                title == "Popular Series" -> SeeAll(type = series)
                title == "Top Rated Movies" || (page == MOVIES && title == "Top Rated") -> SeeAll(sort = top)
                title == "Top Rated Series" || (page == SERIES && title == "Top Rated") -> SeeAll(type = series, sort = top)
                page == 0 && title == "Trending Movies" -> SeeAll(tab = MOVIES)
                page == 0 && title == "Trending Series" -> SeeAll(tab = SERIES)
                page == 0 && (title == "Trending Anime" || title == "Top Anime") -> SeeAll(tab = ANIME)
                else -> null
            }
        }
    }
}

/** A 2:3 box whatever width the column gives it. */
class PosterFrame(ctx: Context, attrs: AttributeSet? = null) : FrameLayout(ctx, attrs) {
    override fun onMeasure(w: Int, h: Int) =
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) * 3 / 2, MeasureSpec.EXACTLY))
}

/** Shows [view] (the title) only once a poster turns out to be missing, so it never flashes while loading. */
internal class PosterFallback(private val view: View) : ImageRequest.Listener {
    override fun onStart(request: ImageRequest) { view.visibility = View.INVISIBLE }
    override fun onError(request: ImageRequest, result: ErrorResult) { view.visibility = View.VISIBLE }
}

/** Small list thumbnail: a film icon when there is no picture. */
internal fun ImageView.loadThumb(url: Any?) = load(url) {
    crossfade(false)
    listener(
        onStart = { scaleType = ImageView.ScaleType.CENTER_CROP },
        onError = { _, _ ->
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(context.getDrawable(R.drawable.ic_movie)?.mutate()?.apply { alpha = 90 })
        })
}

/** A chip that looks [insetDp] shorter at top and bottom than the area that takes the tap. */
internal fun View.chipBackground(shape: Drawable, sidePaddingDp: Int = 14, insetDp: Int = 8) {
    background = InsetDrawable(shape, 0, insetDp.dp, 0, insetDp.dp)
    setPadding(sidePaddingDp.dp, 0, sidePaddingDp.dp, 0)   // after the background: it brings its own
}

private fun pulseOf(v: View) = ObjectAnimator.ofFloat(v, View.ALPHA, 1f, 0.5f).apply {
    duration = 800; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
}

/** Gentle loading pulse while attached; still when system animations are off. */
internal fun View.pulse() {
    if (Ui.motion(context) == 0f) return
    val a = pulseOf(this)
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = a.start()
        override fun onViewDetachedFromWindow(v: View) = a.cancel()
    })
    if (isAttachedToWindow) a.start()
}

/** Grey poster shapes laid out like [posterGrid], shown until the answer is in. One view, pulses only on screen. */
class SkeletonGrid(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F1F22.toInt() }
    private val anim = pulseOf(this)

    override fun hasOverlappingRendering() = false

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && Ui.motion(context) > 0f) anim.start() else { anim.cancel(); alpha = 1f }
    }

    override fun onDraw(canvas: Canvas) {
        val n = context.posterColumns()
        val edge = Parts.EDGE.dp.toFloat()
        val gap = 10.dp
        val w = (width - 2 * edge - gap * (n - 1)) / n
        val h = w * 1.5f
        val r = 10f.dp
        var y = 8f.dp
        while (y < height) {
            for (i in 0 until n) {
                val x = edge + i * (w + gap)
                canvas.drawRoundRect(x, y, x + w, y + h, r, r, paint)
                canvas.drawRoundRect(x, y + h + 8.dp, x + w * 0.7f, y + h + 18.dp, 4f.dp, 4f.dp, paint)
            }
            y += h + 48.dp
        }
    }
}
