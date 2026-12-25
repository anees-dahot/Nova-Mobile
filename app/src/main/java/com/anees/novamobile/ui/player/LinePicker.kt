package com.anees.novamobile.ui.player

import android.app.Dialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import com.anees.novamobile.ui.common.Ui
import com.anees.novamobile.ui.common.dp

/** Bottom sheet of subtitle lines; the one nearest to now is marked and in the middle. */
object LinePicker {
    fun show(ctx: Context, picks: LinePick.Picks, offsetMs: Long, onPick: (LinePick.Line) -> Unit): Dialog {
        val dialog = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val rows = picks.lines.mapIndexed { i, line ->
            val near = i == picks.nearest
            val time = clock(line.startMs + offsetMs)
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = 48.dp
                setPadding(12.dp, 8.dp, 12.dp, 8.dp)
                if (near) background = GradientDrawable().apply { setColor(Ui.SURFACE2); cornerRadius = 10f.dp }
                isFocusable = true
                contentDescription = "$time, ${line.text}" + if (near) ", nearest to now" else ""
                addView(TextView(ctx).apply { text = time; textSize = 13f; setTextColor(if (near) Ui.ACCENT else Ui.TEXT3) },
                    LinearLayout.LayoutParams(64.dp, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(TextView(ctx).apply { text = line.text; textSize = 15f; setTextColor(Ui.TEXT); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                setOnClickListener { Ui.tick(this); onPick(line); dialog.dismiss() }
                column.addView(this)
            }
        }
        val scroll = ScrollView(ctx).apply { addView(column) }
        val sheet = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Ui.SURFACE); cornerRadii = floatArrayOf(16f.dp, 16f.dp, 16f.dp, 16f.dp, 0f, 0f, 0f, 0f) }
            isClickable = true
            setPadding(8.dp, 12.dp, 8.dp, 8.dp)
            addView(TextView(ctx).apply { text = "Tap the line as you hear it"; textSize = 15f; setTextColor(Ui.TEXT2); gravity = Gravity.CENTER; setPadding(0, 0, 0, 8.dp) })
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val metrics = ctx.resources.displayMetrics
        val root = FrameLayout(ctx).apply {
            setOnClickListener { dialog.dismiss() }
            addView(sheet, FrameLayout.LayoutParams(minOf(metrics.widthPixels, 480.dp), (metrics.heightPixels * 0.65f).toInt(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
        dialog.setContentView(root)
        rows.getOrNull(picks.nearest)?.let { row -> scroll.doOnPreDraw { scroll.scrollTo(0, row.top - (scroll.height - row.height) / 2) } }
        dialog.show()
        return dialog
    }

    private fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.US, s / 3600, s / 60 % 60, s % 60)
        else "%d:%02d".format(java.util.Locale.US, s / 60, s % 60)
    }
}
