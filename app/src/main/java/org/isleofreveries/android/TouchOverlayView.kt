package org.isleofreveries.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/**
 * On-screen virtual gamepad drawn above the WebView. The view only maintains the raw
 * digital/analog state in [InputState]; the in-page shim turns that into game input.
 * It doubles as the editor surface: dragging a control moves it and [resizeSelected]
 * changes its size.
 */
class TouchOverlayView(context: Context) : View(context) {

    var inputState: InputState? = null
    var layout: TouchLayout = TouchLayout.defaults()
        set(value) {
            field = value
            invalidate()
        }
    var leftHanded: Boolean = false
        set(value) {
            field = value
            invalidate()
        }
    var fadeWhenIdle: Boolean = true
    var editMode: Boolean = false
        set(value) {
            field = value
            selectedId = null
            pointerControl.clear()
            invalidate()
        }
    var onSelectionChanged: ((TouchControl?) -> Unit)? = null
    var onLayoutEdited: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val pointerControl = HashMap<Int, TouchControl>()
    private var stickKnobX = 0f
    private var stickKnobY = 0f
    private var stickActive = false
    private var selectedId: String? = null
    private var editPointer = -1
    private var editDragDx = 0f
    private var editDragDy = 0f
    private var lastTouchAt = 0L
    private var overlayAlpha = 1f
    private var lastAlphaTarget = 1f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        color = Color.rgb(247, 235, 211)
    }

    private val fadeRunnable = object : Runnable {
        override fun run() {
            // Idle fade keeps the controls readable on bright game scenes: 60 % instead of
            // almost invisible (a 0.35 alpha was too subtle on the Odin).
            val target = if (fadeWhenIdle && !editMode && SystemClock.uptimeMillis() - lastTouchAt > 2600L) 0.6f else 1f
            if (lastAlphaTarget != target) {
                lastAlphaTarget = target
            }
            val delta = target - overlayAlpha
            if (kotlin.math.abs(delta) > 0.01f) {
                overlayAlpha += delta * 0.35f
                invalidate()
                postDelayed(this, 50L)
            } else if (overlayAlpha != target) {
                overlayAlpha = target
                invalidate()
                postDelayed(this, 250L)
            } else {
                postDelayed(this, 250L)
            }
        }
    }

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastTouchAt = SystemClock.uptimeMillis()
        postDelayed(fadeRunnable, 250L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(fadeRunnable)
        releaseAll()
        super.onDetachedFromWindow()
    }

    fun select(id: String?) {
        selectedId = id
        val c = layout.controls.firstOrNull { it.id == id }
        onSelectionChanged?.invoke(c)
        invalidate()
    }

    fun selected(): TouchControl? = layout.controls.firstOrNull { it.id == selectedId }

    fun resizeSelected(delta: Float) {
        val c = selected() ?: return
        c.size = (c.size + delta).coerceIn(0.05f, 0.6f)
        onLayoutEdited?.invoke()
        invalidate()
    }

    fun resetLayout() {
        layout.resetToDefaults()
        onLayoutEdited?.invoke()
        select(null)
    }

    fun releaseAll() {
        pointerControl.clear()
        stickActive = false
        editPointer = -1
        inputState?.clear()
        invalidate()
    }

    // ---- geometry ----

    private fun minDim(): Float = min(width, height).toFloat()

    private fun centerX(c: TouchControl): Float = (if (leftHanded) 1f - c.x else c.x) * width

    private fun centerY(c: TouchControl): Float = c.y * height

    private fun radius(c: TouchControl): Float = c.size * minDim() / 2f

    private fun hitRadius(c: TouchControl): Float = if (c.isStick) radius(c) else maxOf(radius(c) * 1.4f, 30f * density)

    private fun hitTest(x: Float, y: Float): TouchControl? {
        var best: TouchControl? = null
        var bestDist = Float.MAX_VALUE
        for (c in layout.controls) {
            val d = hypot(x - centerX(c), y - centerY(c))
            if (d <= hitRadius(c) && d < bestDist) {
                best = c
                bestDist = d
            }
        }
        return best
    }

    // ---- touch ----

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width == 0 || height == 0) return false
        return if (editMode) handleEditTouch(event) else handlePlayTouch(event)
    }

    private fun handlePlayTouch(event: MotionEvent): Boolean {
        val state = inputState ?: return false
        lastTouchAt = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                val x = event.getX(index)
                val y = event.getY(index)
                val control = hitTest(x, y)
                if (control != null && !pointerControl.values.contains(control)) {
                    pointerControl[id] = control
                    if (control.isStick) {
                        stickActive = true
                        updateStick(control, x, y, state)
                    } else if (control.button >= 0) {
                        state.setButton(control.button, true)
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val control = pointerControl[event.getPointerId(i)] ?: continue
                    if (control.isStick) updateStick(control, event.getX(i), event.getY(i), state)
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                val control = pointerControl.remove(id)
                if (control != null) {
                    if (control.isStick) {
                        stickActive = false
                        state.setStick(0f, 0f)
                    } else if (control.button >= 0) {
                        state.setButton(control.button, false)
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                pointerControl.clear()
                stickActive = false
                state.clear()
                invalidate()
            }
        }
        return true
    }

    private fun updateStick(control: TouchControl, x: Float, y: Float, state: InputState) {
        val cx = centerX(control)
        val cy = centerY(control)
        val r = radius(control)
        val maxTravel = r * 0.62f
        var dx = x - cx
        var dy = y - cy
        val dist = hypot(dx, dy)
        if (dist > maxTravel && dist > 0f) {
            dx = dx / dist * maxTravel
            dy = dy / dist * maxTravel
        }
        stickKnobX = cx + dx
        stickKnobY = cy + dy
        val norm = dx / maxTravel
        val normY = dy / maxTravel
        val dead = 0.16f
        if (hypot(norm, normY) < dead) state.setStick(0f, 0f)
        else state.setStick(norm, normY)
        // ACTION_MOVE only reaches here; without invalidate() the knob stayed at the position of
        // the initial ACTION_DOWN until some other redraw (the game input itself was fine).
        invalidate()
    }

    private fun handleEditTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                val hit = hitTest(x, y)
                if (hit != null) {
                    select(hit.id)
                    editPointer = event.getPointerId(0)
                    editDragDx = x - centerX(hit)
                    editDragDy = y - centerY(hit)
                } else {
                    select(null)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (editPointer < 0) return true
                val index = event.findPointerIndex(editPointer)
                if (index < 0) return true
                val c = selected() ?: return true
                val r = radius(c)
                val rawX = (event.getX(index) - editDragDx) / width
                val rawY = (event.getY(index) - editDragDy) / height
                val mirrored = if (leftHanded) 1f - rawX else rawX
                val minX = min(1f, r / width)
                val maxX = maxOf(minX, 1f - r / width)
                val minY = min(1f, r / height)
                val maxY = maxOf(minY, 1f - r / height)
                c.x = mirrored.coerceIn(minX, maxX)
                c.y = rawY.coerceIn(minY, maxY)
                onLayoutEdited?.invoke()
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                editPointer = -1
            }
        }
        return true
    }

    // ---- drawing ----

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        if (layout.controls.isNotEmpty()) {
            // Draw the stick first so buttons stay on top.
            for (c in layout.controls) if (c.isStick) drawStick(canvas, c)
            for (c in layout.controls) if (!c.isStick) drawButton(canvas, c)
        }
    }

    private fun withAlpha(color: Int, extra: Float): Int {
        val a = (Color.alpha(color) * overlayAlpha * extra).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun drawStick(canvas: Canvas, c: TouchControl) {
        val cx = centerX(c)
        val cy = centerY(c)
        val r = radius(c)
        val cream = Color.rgb(247, 235, 211)
        val amber = Color.rgb(224, 168, 79)

        fillPaint.color = withAlpha(cream, 0.14f)
        canvas.drawCircle(cx, cy, r, fillPaint)
        strokePaint.color = withAlpha(cream, 0.62f)
        canvas.drawCircle(cx, cy, r, strokePaint)
        // Inner ring to suggest travel.
        strokePaint.color = withAlpha(cream, 0.24f)
        canvas.drawCircle(cx, cy, r * 0.62f, strokePaint)

        val kx = if (stickActive) stickKnobX else cx
        val ky = if (stickActive) stickKnobY else cy
        val kr = r * 0.42f
        fillPaint.color = withAlpha(amber, if (stickActive) 0.62f else 0.42f)
        canvas.drawCircle(kx, ky, kr, fillPaint)
        strokePaint.color = withAlpha(cream, 0.72f)
        canvas.drawCircle(kx, ky, kr, strokePaint)

        if (selectedId == c.id) {
            strokePaint.color = withAlpha(amber, 0.95f)
            strokePaint.strokeWidth = 3f * density
            canvas.drawCircle(cx, cy, r + 6f * density, strokePaint)
            strokePaint.strokeWidth = 2.2f * density
        }
    }

    private fun drawButton(canvas: Canvas, c: TouchControl) {
        val cx = centerX(c)
        val cy = centerY(c)
        val r = radius(c)
        val cream = Color.rgb(247, 235, 211)
        val amber = Color.rgb(224, 168, 79)
        val pressed = inputState?.isPressed(c.button) == true

        var fillAlpha = 0.16f
        var strokeAlpha = 0.62f
        var strokeColor = cream
        if (pressed) {
            fillAlpha = 0.42f
            strokeAlpha = 0.95f
            strokeColor = amber
        }
        if (selectedId == c.id) {
            strokeAlpha = 1f
            strokeColor = amber
        }
        fillPaint.color = withAlpha(if (pressed) amber else cream, fillAlpha)
        canvas.drawCircle(cx, cy, r, fillPaint)
        strokePaint.color = withAlpha(strokeColor, strokeAlpha)
        val oldWidth = strokePaint.strokeWidth
        if (selectedId == c.id) strokePaint.strokeWidth = 3f * density
        canvas.drawCircle(cx, cy, r, strokePaint)
        strokePaint.strokeWidth = oldWidth

        val label = c.label
        if (label.isNotEmpty()) {
            textPaint.textSize = if (label.length <= 2) r * 0.82f else r * 0.46f
            textPaint.color = withAlpha(Color.rgb(255, 245, 224), if (pressed) 1f else 0.9f)
            val fm = textPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, cx, baseline, textPaint)
        }
    }
}
