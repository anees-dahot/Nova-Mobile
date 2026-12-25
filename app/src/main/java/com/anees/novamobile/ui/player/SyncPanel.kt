package com.anees.novamobile.ui.player

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.anees.novamobile.ui.common.Ui
import com.anees.novamobile.ui.common.dp

/**
 * Timing panel for subtitles or sound: the offset in big type, step buttons, a field to type seconds,
 * Reset, and optionally a "heard it now" button. Changes apply live; the video stays visible and playing.
 */
object SyncPanel {
    fun label(ms: Long) = "%+.3f s".format(java.util.Locale.US, ms / 1000.0)

    fun show(ctx: Context, title: String, note: String, cur: Long, limitMs: Long, onChange: (Long) -> Long,
             heardNow: (() -> Long?)? = null, pickLine: (((Long) -> Unit) -> Unit)? = null): Dialog {
        var value = cur
        val dialog = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val big = TextView(ctx).apply {
            textSize = 34f; setTextColor(Ui.TEXT); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val input = EditText(ctx)
        fun set(ms: Long) { value = onChange(ms.coerceIn(-limitMs, limitMs)); big.text = label(value); input.setText("") }
        fun btn(text: String, accent: Boolean = false, grow: Boolean = true, click: () -> Unit) = TextView(ctx).apply {
            this.text = text; textSize = 15f; gravity = Gravity.CENTER; setPadding(0, 12.dp, 0, 12.dp)
            setTextColor(if (accent) 0xFFFFFFFF.toInt() else Ui.TEXT)
            background = GradientDrawable().apply { setColor(if (accent) Ui.ACCENT else Ui.SURFACE2); cornerRadius = 10f.dp }
            setOnClickListener { Ui.tick(this); click() }
        }.let { it to LinearLayout.LayoutParams(if (grow) 0 else ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, if (grow) 1f else 0f).apply { setMargins(3.dp, 3.dp, 3.dp, 3.dp) } }

        fun row(vararg steps: Pair<String, Long>) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            steps.forEach { (t, d) -> btn(t) { set(value + d) }.let { (v, lp) -> addView(v, lp) } }
        }
        input.apply {
            hint = "Type seconds, e.g. -2.5"; setHintTextColor(Ui.TEXT3); setTextColor(Ui.TEXT); textSize = 16f
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            imeOptions = EditorInfo.IME_ACTION_DONE; setSingleLine()
            background = GradientDrawable().apply { setColor(Ui.SURFACE2); cornerRadius = 10f.dp }
            setPadding(14.dp, 10.dp, 14.dp, 10.dp)
        }
        fun commit() {
            val v = input.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: return
            set((v * 1000).toLong())
            input.clearFocus()
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        }
        input.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { commit(); true } else false }

        val sheet = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Ui.SURFACE); cornerRadii = floatArrayOf(16f.dp, 16f.dp, 16f.dp, 16f.dp, 0f, 0f, 0f, 0f) }
            isClickable = true
            setPadding(14.dp, 14.dp, 14.dp, 14.dp)
            addView(TextView(ctx).apply { text = title; textSize = 15f; setTextColor(Ui.TEXT2); gravity = Gravity.CENTER })
            addView(big, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 4.dp; bottomMargin = 6.dp })
            addView(row("−5 s" to -5000L, "−1 s" to -1000L, "−0.1 s" to -100L, "+0.1 s" to 100L, "+1 s" to 1000L, "+5 s" to 5000L))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(3.dp, 3.dp, 3.dp, 3.dp) })
                btn("Apply", accent = true, grow = false) { commit() }.let { (v, lp) -> v.setPadding(20.dp, 12.dp, 20.dp, 12.dp); addView(v, lp) }
            })
            pickLine?.let { pick -> btn("Pick the line you hear") { pick { set(it) } }.let { (v, lp) ->
                v.minHeight = 48.dp; lp.width = ViewGroup.LayoutParams.MATCH_PARENT; lp.weight = 0f; addView(v, lp) } }
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                btn("Reset") { set(0) }.let { (v, lp) -> addView(v, lp) }
                heardNow?.let { h -> btn("Heard it now") {
                    h()?.let { set(it) } ?: android.widget.Toast.makeText(ctx, "Loading the subtitle, try again in a moment", android.widget.Toast.LENGTH_SHORT).show()
                }.let { (v, lp) -> addView(v, lp) } }
                btn("Done") { dialog.dismiss() }.let { (v, lp) -> addView(v, lp) }
            })
            addView(TextView(ctx).apply { text = note; textSize = 12f; setTextColor(Ui.TEXT3); gravity = Gravity.CENTER; setPadding(8.dp, 8.dp, 8.dp, 0) })
        }
        val root = FrameLayout(ctx).apply {
            setOnClickListener { dialog.dismiss() }
            addView(sheet, FrameLayout.LayoutParams(minOf(ctx.resources.displayMetrics.widthPixels, 480.dp), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
        big.text = label(value)
        dialog.setContentView(root)
        dialog.show()
        return dialog
    }
}
