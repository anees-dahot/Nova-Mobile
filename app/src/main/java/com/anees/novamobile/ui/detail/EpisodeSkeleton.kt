package com.anees.novamobile.ui.detail

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.anees.novamobile.ui.common.dp
import com.anees.novamobile.ui.home.pulse

/** Three grey episode rows in the shape of item_episode, pulsing like the poster grids. */
internal class EpisodeSkeleton(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F1F22.toInt() }

    init { pulse(); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun hasOverlappingRendering() = false

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), 3 * 93.dp)

    override fun onDraw(canvas: Canvas) {
        val left = 16f.dp
        val text = left + 148.dp
        val span = width - text - 64.dp
        for (i in 0 until 3) {
            val y = i * 93f.dp + 8.dp
            canvas.drawRoundRect(left, y, left + 136.dp, y + 77.dp, 10f.dp, 10f.dp, paint)
            canvas.drawRoundRect(text, y + 14.dp, text + span, y + 26.dp, 4f.dp, 4f.dp, paint)
            canvas.drawRoundRect(text, y + 36.dp, text + span * 0.5f, y + 46.dp, 4f.dp, 4f.dp, paint)
            canvas.drawRoundRect(text, y + 54.dp, text + span * 0.8f, y + 64.dp, 4f.dp, 4f.dp, paint)
        }
    }
}
