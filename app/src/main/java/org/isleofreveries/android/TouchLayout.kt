package org.isleofreveries.android

import org.json.JSONArray
import org.json.JSONObject

enum class ControlKind { STICK, BUTTON }

/** A movable / resizable on-screen control. Positions are normalised to the screen. */
class TouchControl(
    val id: String,
    val label: String,
    val kind: ControlKind,
    val button: Int,
    var x: Float,
    var y: Float,
    var size: Float,
) {
    val isStick: Boolean get() = kind == ControlKind.STICK
}

class TouchLayout private constructor(val controls: MutableList<TouchControl>) {

    fun copy(): TouchLayout = TouchLayout(controls.map {
        TouchControl(it.id, it.label, it.kind, it.button, it.x, it.y, it.size)
    }.toMutableList())

    fun resetToDefaults() {
        controls.clear()
        controls.addAll(defaults().controls)
    }

    fun toJson(): String {
        val arr = JSONArray()
        for (c in controls) {
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("x", c.x.toDouble())
                put("y", c.y.toDouble())
                put("size", c.size.toDouble())
            })
        }
        return JSONObject().apply {
            put("v", 1)
            put("controls", arr)
        }.toString()
    }

    companion object {
        /**
         * Default layout for a 16:9 landscape screen. A left stick for movement, the four
         * face buttons in a diamond on the right, shoulders in the top corners and
         * Start/Select near the top centre. Every control can be moved and resized in the
         * layout editor and mirrored for left-handed play.
         */
        fun defaults(): TouchLayout = TouchLayout(mutableListOf(
            TouchControl("stick", "MOVE", ControlKind.STICK, -1, 0.15f, 0.70f, 0.30f),
            TouchControl("a", "A", ControlKind.BUTTON, 0, 0.88f, 0.80f, 0.10f),
            TouchControl("b", "B", ControlKind.BUTTON, 1, 0.945f, 0.66f, 0.10f),
            TouchControl("x", "X", ControlKind.BUTTON, 2, 0.80f, 0.66f, 0.10f),
            TouchControl("y", "Y", ControlKind.BUTTON, 3, 0.875f, 0.52f, 0.10f),
            TouchControl("fairy", "FAIRY", ControlKind.BUTTON, 4, 0.085f, 0.16f, 0.10f),
            TouchControl("jump", "JUMP", ControlKind.BUTTON, 5, 0.915f, 0.16f, 0.10f),
            TouchControl("select", "SELECT", ControlKind.BUTTON, 8, 0.41f, 0.08f, 0.08f),
            TouchControl("start", "START", ControlKind.BUTTON, 9, 0.50f, 0.08f, 0.085f),
        ))

        /** Loads a saved layout; missing controls fall back to the defaults, so app updates can add controls. */
        fun load(json: String?): TouchLayout {
            val layout = defaults()
            if (json.isNullOrBlank()) return layout
            try {
                val obj = JSONObject(json)
                val arr = obj.optJSONArray("controls") ?: return layout
                val saved = HashMap<String, JSONObject>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    if (id.isNotEmpty()) saved[id] = o
                }
                for (c in layout.controls) {
                    val o = saved[c.id] ?: continue
                    c.x = o.optDouble("x", c.x.toDouble()).toFloat().coerceIn(0f, 1f)
                    c.y = o.optDouble("y", c.y.toDouble()).toFloat().coerceIn(0f, 1f)
                    c.size = o.optDouble("size", c.size.toDouble()).toFloat().coerceIn(0.05f, 0.6f)
                }
            } catch (_: Exception) {
                return defaults()
            }
            return layout
        }
    }
}
