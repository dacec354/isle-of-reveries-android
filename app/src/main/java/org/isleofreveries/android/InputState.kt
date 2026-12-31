package org.isleofreveries.android

import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Virtual gamepad state shared between the on-screen touch controls, a physical
 * controller (forwarded from GameActivity's key/motion events) and the JS bridge polled
 * by the in-page shim (WebView JS thread).
 *
 * Button indices follow the W3C "standard" gamepad mapping:
 * 0 A, 1 B, 2 X, 3 Y, 4 Fairy (L1), 5 Jump (R1), 6 L2, 7 R2, 8 Select, 9 Start,
 * 10 L3, 11 R3, 12 D-pad up, 13 down, 14 left, 15 right, 16 Home.
 */
class InputState {
    private val touchButtons = AtomicInteger(0)
    private val hardwareButtons = AtomicInteger(0)

    @Volatile
    private var touchX = 0f

    @Volatile
    private var touchY = 0f

    @Volatile
    private var hardwareX = 0f

    @Volatile
    private var hardwareY = 0f

    private fun update(counter: AtomicInteger, index: Int, pressed: Boolean) {
        if (index !in 0 until 31) return
        while (true) {
            val cur = counter.get()
            val bit = 1 shl index
            val next = if (pressed) cur or bit else cur and bit.inv()
            if (counter.compareAndSet(cur, next)) return
        }
    }

    /** Touch overlay buttons. */
    fun setButton(index: Int, pressed: Boolean) = update(touchButtons, index, pressed)

    /** Physical controller buttons. */
    fun setHardwareButton(index: Int, pressed: Boolean) = update(hardwareButtons, index, pressed)

    fun isPressed(index: Int): Boolean =
        ((touchButtons.get() or hardwareButtons.get()) and (1 shl index)) != 0

    /** Touch stick, x/y in -1..1, y positive = down. */
    fun setStick(x: Float, y: Float) {
        touchX = x.coerceIn(-1f, 1f)
        touchY = y.coerceIn(-1f, 1f)
    }

    /** Physical stick / d-pad, x/y in -1..1. */
    fun setHardwareStick(x: Float, y: Float) {
        hardwareX = x.coerceIn(-1f, 1f)
        hardwareY = y.coerceIn(-1f, 1f)
    }

    fun clear() {
        touchButtons.set(0)
        hardwareButtons.set(0)
        touchX = 0f
        touchY = 0f
        hardwareX = 0f
        hardwareY = 0f
    }

    fun snapshotJson(): String {
        val axes = if (touchX != 0f || touchY != 0f) touchX to touchY else hardwareX to hardwareY
        return String.format(
            Locale.US,
            "{\"b\":%d,\"ax\":%.3f,\"ay\":%.3f}",
            touchButtons.get() or hardwareButtons.get(), axes.first, axes.second
        )
    }
}
