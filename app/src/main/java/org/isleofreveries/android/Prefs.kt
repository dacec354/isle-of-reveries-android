package org.isleofreveries.android

import android.content.Context

/** Shared preferences for the launcher, the game activity and the layout editor. */
class Prefs(context: Context) {
    private val appContext = context.applicationContext
    private val sp = appContext.getSharedPreferences("ior_prefs", Context.MODE_PRIVATE)

    var gameInstalled: Boolean
        get() = sp.getBoolean("game_installed", false) && java.io.File(GameInstaller.wwwDir(appContext), "index.html").isFile
        set(value) = sp.edit().putBoolean("game_installed", value).apply()

    /** Skip the launcher and open the game straight away. */
    var startDirect: Boolean
        get() = sp.getBoolean("start_direct", false)
        set(value) = sp.edit().putBoolean("start_direct", value).apply()

    var touchControls: Boolean
        get() = sp.getBoolean("touch_controls", true)
        set(value) = sp.edit().putBoolean("touch_controls", value).apply()

    /** Fade the controls to translucent while idle. */
    var touchFade: Boolean
        get() = sp.getBoolean("touch_fade", true)
        set(value) = sp.edit().putBoolean("touch_fade", value).apply()

    /** Mirror the whole control layout left to right. */
    var leftHanded: Boolean
        get() = sp.getBoolean("left_handed", false)
        set(value) = sp.edit().putBoolean("left_handed", value).apply()

    var layoutJson: String?
        get() = sp.getString("touch_layout", null)
        set(value) = sp.edit().putString("touch_layout", value).apply()

    var gameSource: String?
        get() = sp.getString("game_source", null)
        set(value) = sp.edit().putString("game_source", value).apply()

    var importedAt: Long
        get() = sp.getLong("imported_at", 0L)
        set(value) = sp.edit().putLong("imported_at", value).apply()

    var importedFiles: Int
        get() = sp.getInt("imported_files", 0)
        set(value) = sp.edit().putInt("imported_files", value).apply()

    var importedBytes: Long
        get() = sp.getLong("imported_bytes", 0L)
        set(value) = sp.edit().putLong("imported_bytes", value).apply()
}
