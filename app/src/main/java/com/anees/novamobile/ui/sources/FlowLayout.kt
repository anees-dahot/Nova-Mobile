package com.anees.novamobile.ui.sources

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/** A row that wraps onto more lines instead of cutting its buttons off. */
class FlowLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ViewGroup(context, attrs) {
    /** Put the last child at the right end of its line. */
    var endLast = false
    private val lines = mutableListOf<List<View>>()

    override fun generateLayoutParams(attrs: AttributeSet?) = MarginLayoutParams(context, attrs)
    override fun generateDefaultLayoutParams() = MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    override fun generateLayoutParams(p: LayoutParams) = MarginLayoutParams(p)
    override fun checkLayoutParams(p: LayoutParams) = p is MarginLayoutParams

    private fun width(v: View) = v.measuredWidth + (v.layoutParams as MarginLayoutParams).let { it.marginStart + it.marginEnd }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val max = if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
            else MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
        lines.clear()
        var line = mutableListOf<View>()
        var used = 0; var height = 0; var widest = 0
        fun close() {
            if (line.isEmpty()) return
            lines += line
            height += line.maxOf { it.measuredHeight }
            widest = maxOf(widest, used)
            line = mutableListOf(); used = 0
        }
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == GONE) continue
            measureChildWithMargins(v, widthSpec, 0, heightSpec, 0)
            if (used + width(v) > max) close()
            line.add(v); used += width(v)
        }
        close()
        setMeasuredDimension(resolveSize(widest + paddingLeft + paddingRight, widthSpec), resolveSize(height + paddingTop + paddingBottom, heightSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val w = r - l
        var y = paddingTop
        val last = lines.lastOrNull()?.lastOrNull()
        for (line in lines) {
            val h = line.maxOf { it.measuredHeight }
            var x = paddingStart
            for (v in line) {
                val lp = v.layoutParams as MarginLayoutParams
                val start = if (endLast && v === last) w - paddingEnd - v.measuredWidth - lp.marginEnd else x + lp.marginStart
                val left = if (rtl) w - start - v.measuredWidth else start
                val top = y + (h - v.measuredHeight) / 2
                v.layout(left, top, left + v.measuredWidth, top + v.measuredHeight)
                x += width(v)
            }
            y += h
        }
    }
}
