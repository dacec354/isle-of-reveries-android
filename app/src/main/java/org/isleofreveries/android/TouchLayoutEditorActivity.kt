package org.isleofreveries.android

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Drag-and-drop editor for the on-screen controls: drag to move, select and resize,
 * toggle left-handed mode, reset to the default layout. The result is a normalised
 * layout saved in preferences, shared with GameActivity.
 */
class TouchLayoutEditorActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var overlay: TouchOverlayView
    private lateinit var status: TextView
    private lateinit var leftChip: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = FrameLayout(this)
        root.background = Ui.gradient(intArrayOf(Ui.NIGHT, Ui.NIGHT2))

        overlay = TouchOverlayView(this).apply {
            editMode = true
            layout = TouchLayout.load(prefs.layoutJson)
            leftHanded = prefs.leftHanded
            fadeWhenIdle = false
            onSelectionChanged = { c -> updateStatus(c) }
        }
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(this@TouchLayoutEditorActivity, 28f), Ui.dp(this@TouchLayoutEditorActivity, 16f), Ui.dp(this@TouchLayoutEditorActivity, 28f), Ui.dp(this@TouchLayoutEditorActivity, 12f))
            background = Ui.rounded(this@TouchLayoutEditorActivity, Color.argb(205, 18, 15, 12), 0f)
        }
        status = Ui.label(this, getString(R.string.editor_hint_drag), 13f, Ui.INK, bold = true).apply { gravity = Gravity.CENTER }
        top.addView(status)
        top.addView(Ui.label(this, getString(R.string.editor_hint_select), 11f, Ui.MUTED, pixel = false).apply { gravity = Gravity.CENTER },
            Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 5f)))
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(Ui.dp(this@TouchLayoutEditorActivity, 20f), Ui.dp(this@TouchLayoutEditorActivity, 12f), Ui.dp(this@TouchLayoutEditorActivity, 20f), Ui.dp(this@TouchLayoutEditorActivity, 16f))
            background = Ui.rounded(this@TouchLayoutEditorActivity, Color.argb(205, 18, 15, 12), 0f)
        }
        leftChip = Ui.chip(this, getString(R.string.editor_left_handed), prefs.leftHanded) {
            prefs.leftHanded = !prefs.leftHanded
            overlay.leftHanded = prefs.leftHanded
            refreshLeftChip()
        }
        bottom.addView(leftChip)
        bottom.addView(Ui.chip(this, getString(R.string.editor_smaller), false) { overlay.resizeSelected(-0.01f); updateStatus(overlay.selected()) }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 8f)))
        bottom.addView(Ui.chip(this, getString(R.string.editor_bigger), false) { overlay.resizeSelected(0.01f); updateStatus(overlay.selected()) }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 8f)))
        bottom.addView(Ui.chip(this, getString(R.string.editor_reset), false) {
            overlay.resetLayout()
            updateStatus(null)
        }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 8f)))
        bottom.addView(Ui.button(this, getString(R.string.editor_done), Ui.AMBER, Ui.ON_AMBER, sizeSp = 13f, radiusDp = 8f) {
            saveAndFinish()
        }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 14f)))
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        setContentView(root)
        applyImmersive()
    }

    private fun refreshLeftChip() {
        leftChip.background = Ui.rounded(this, if (prefs.leftHanded) Ui.AMBER else Color.argb(36, 247, 235, 211), 8f, if (prefs.leftHanded) null else Ui.LINE, 1f)
        leftChip.setTextColor(if (prefs.leftHanded) Ui.ON_AMBER else Ui.INK)
    }

    private fun updateStatus(c: TouchControl?) {
        status.text = if (c == null) getString(R.string.editor_hint_drag)
        else getString(R.string.editor_selected_status, c.label, (c.size * 100).roundToInt())
    }

    private fun save() {
        prefs.layoutJson = overlay.layout.toJson()
        prefs.leftHanded = overlay.leftHanded
    }

    private fun saveAndFinish() {
        save()
        finish()
    }

    override fun onPause() {
        if (::overlay.isInitialized) save()
        super.onPause()
    }

    private fun applyImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.decorView.windowInsetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        }
    }
}
