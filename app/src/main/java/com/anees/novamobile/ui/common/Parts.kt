package com.anees.novamobile.ui.common

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.anees.novamobile.R

/** Pieces every screen shares, so headers and empty pages look and behave the same everywhere. */
object Parts {
    /** Side margin of every screen: titles, rows and grids line up on it. */
    const val EDGE = 16

    /** Page title; with [onBack], a 48dp back button before it. Its text starts on [EDGE] when there's no button. */
    fun header(ctx: Context, title: String, onBack: (() -> Unit)? = null): LinearLayout = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(if (onBack != null) 4.dp else EDGE.dp, 8.dp, EDGE.dp, 8.dp)
        if (onBack != null) addView(ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_back); contentDescription = "Back"
            background = null; scaleType = ImageView.ScaleType.CENTER
            setOnClickListener { Ui.tick(it); onBack() }
        }, LinearLayout.LayoutParams(48.dp, 48.dp))
        addView(TextView(ctx).apply {
            text = title; textSize = if (onBack != null) 24f else 30f; setTextColor(Ui.TEXT)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); maxLines = 1
            ViewCompat.setAccessibilityHeading(this, true)
        })
    }

    /** Nothing to show: why, and the one thing to do about it. */
    fun empty(ctx: Context, icon: Int, title: String, text: String, button: String? = null, onClick: () -> Unit = {}): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        setPadding(40.dp, 72.dp, 40.dp, 40.dp)
        addView(ImageView(ctx).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Ui.TEXT3) }, LinearLayout.LayoutParams(48.dp, 48.dp))
        addView(TextView(ctx).apply {
            this.text = title; textSize = 19f; setTextColor(Ui.TEXT); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding(0, 16.dp, 0, 6.dp)
        })
        addView(TextView(ctx).apply { this.text = text; textSize = 14.5f; setTextColor(Ui.TEXT2); gravity = Gravity.CENTER })
        if (button != null) addView(TextView(ctx).apply {
            this.text = button; textSize = 15f; setTextColor(0xFF000000.toInt()); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = GradientDrawable().apply { cornerRadius = 24f.dp; setColor(Ui.TEXT) }
            setPadding(26.dp, 0, 26.dp, 0); isFocusable = true
            Ui.pressable(this); setOnClickListener { Ui.tick(it); onClick() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp).apply { topMargin = 20.dp })
    }
}
