package org.isleofreveries.android

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Palette and small view builders shared by the launcher and the layout editor. */
object Ui {
    val NIGHT = Color.parseColor("#120F0C")
    val NIGHT2 = Color.parseColor("#1D1712")
    val SOIL = Color.parseColor("#2A2119")
    val INK = Color.parseColor("#F7EBD3")
    val MUTED = Color.argb(178, 247, 235, 211)
    val FAINT = Color.argb(110, 247, 235, 211)
    val LINE = Color.argb(56, 247, 235, 211)
    val AMBER = Color.parseColor("#E0A84F")
    val AMBER_LIGHT = Color.parseColor("#FFC97A")
    val AMBER_DEEP = Color.parseColor("#8A5A1E")
    val ON_AMBER = Color.parseColor("#2B1B09")
    val TEAL = Color.parseColor("#9BD0BE")
    val DANGER = Color.parseColor("#E58C6E")

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun pixel(ctx: Context, bold: Boolean = false): Typeface = try {
        val base = ctx.resources.getFont(R.font.pixelify)
        if (bold) Typeface.create(base, Typeface.BOLD) else base
    } catch (_: Throwable) {
        Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    fun rounded(ctx: Context, color: Int, radiusDp: Float, strokeColor: Int? = null, strokeWidthDp: Float = 0f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(ctx, strokeWidthDp), strokeColor)
        }

    fun gradient(colors: IntArray): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors)

    /**
     * Pixelify Sans only covers Latin glyphs, so Chinese UI strings fall back to the system
     * sans-serif font (bold as requested) instead of rendering as tofu boxes.
     */
    private fun hasCjk(text: String): Boolean = text.any { ch ->
        val c = ch.code
        c in 0x2E80..0x9FFF || c in 0xF900..0xFAFF || c in 0xFF00..0xFFEF
    }

    fun label(ctx: Context, text: String, sizeSp: Float, color: Int, bold: Boolean = false, pixel: Boolean = true, letterSpacing: Float = 0f): TextView =
        TextView(ctx).apply {
            this.text = text
            setTextColor(color)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sizeSp)
            typeface = if (pixel && !hasCjk(text)) pixel(ctx, bold) else Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            this.letterSpacing = letterSpacing
            includeFontPadding = false
        }

    fun withPressAlpha(v: View) {
        v.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.alpha = 0.82f
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.alpha = 1f
            }
            false
        }
    }

    fun button(ctx: Context, text: String, bg: Int, textColor: Int, sizeSp: Float = 15f, radiusDp: Float = 10f, strokeColor: Int? = null, strokeWidthDp: Float = 0f, letterSpacing: Float = 0.08f, onClick: () -> Unit): TextView {
        val tv = label(ctx, text, sizeSp, textColor, bold = true, letterSpacing = letterSpacing)
        tv.gravity = Gravity.CENTER
        tv.background = rounded(ctx, bg, radiusDp, strokeColor, strokeWidthDp)
        tv.isClickable = true
        tv.isFocusable = true
        tv.setPadding(dp(ctx, 16f), dp(ctx, 10f), dp(ctx, 16f), dp(ctx, 10f))
        withPressAlpha(tv)
        tv.setOnClickListener { onClick() }
        return tv
    }

    fun ghostButton(ctx: Context, text: String, color: Int = INK, onClick: () -> Unit): TextView =
        button(ctx, text, Color.TRANSPARENT, color, sizeSp = 13f, radiusDp = 10f, strokeColor = LINE, strokeWidthDp = 1f, onClick = onClick)

    fun chip(ctx: Context, text: String, active: Boolean, onClick: () -> Unit): TextView =
        button(
            ctx, text,
            if (active) AMBER else Color.argb(36, 247, 235, 211),
            if (active) ON_AMBER else INK,
            sizeSp = 12f, radiusDp = 8f,
            strokeColor = if (active) null else LINE, strokeWidthDp = 1f,
            letterSpacing = 0.06f, onClick = onClick
        ).apply {
            setPadding(dp(ctx, 12f), dp(ctx, 8f), dp(ctx, 12f), dp(ctx, 8f))
        }

    fun lp(width: Int, height: Int, top: Int = 0, left: Int = 0, right: Int = 0, bottom: Int = 0, gravity: Int = -1): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(width, height).apply {
            setMargins(left, top, right, bottom)
            if (gravity >= 0) this.gravity = gravity
        }
}
