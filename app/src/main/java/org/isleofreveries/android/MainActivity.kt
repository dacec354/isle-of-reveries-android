package org.isleofreveries.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale

/**
 * Launcher in the spirit of CelesteAndroid: pick your own copy of the game once, then
 * tap PLAY. Saves are one tap away (import from / export to your PC folder), settings
 * cover touch controls, direct start and the layout editor.
 */
class MainActivity : Activity() {

    companion object {
        const val EXTRA_SKIP_DIRECT = "skip_direct"

        /** Long-press shortcut action (dynamic shortcut published in onCreate). */
        const val ACTION_SETTINGS = "org.isleofreveries.android.SETTINGS"

        private const val REQ_PICK_GAME_FOLDER = 1001
        private const val REQ_PICK_ASSETS_FILE = 1002
        private const val REQ_PICK_ZIP = 1003
        private const val REQ_PICK_SAVE_FOLDER = 1004
        private const val REQ_EXPORT_SAVES = 1005
        private const val TAG = "IORLauncher"
    }

    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var pickScreen: ScrollView
    private lateinit var readyScreen: ScrollView
    private lateinit var pickStatus: TextView
    private lateinit var scrim: View
    private lateinit var progressBox: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var heroIcon: ImageView
    private lateinit var savesSummary: TextView
    private lateinit var savesNames: TextView
    private var swStartDirect: Switch? = null
    private var swTouch: Switch? = null
    private var swFade: Switch? = null
    private var swLeft: Switch? = null
    private var updatingSwitches = false
    private var busy = false
    private var settingsCard: View? = null
    private var pendingSettings = false
    private var directStarted = false
    private var skipDirectOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        publishShortcuts()
        if (intent?.action == ACTION_SETTINGS) pendingSettings = true

        root = FrameLayout(this)
        root.background = Ui.gradient(intArrayOf(Ui.NIGHT, Color.parseColor("#201811"), Ui.NIGHT))
        root.addView(buildPickScreen(), match())
        root.addView(buildReadyScreen(), match())

        scrim = View(this).apply {
            setBackgroundColor(Color.argb(190, 10, 8, 6))
            visibility = View.GONE
            isClickable = true
        }
        root.addView(scrim, match())

        progressBox = buildProgressBox()
        root.addView(progressBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = Ui.dp(this@MainActivity, 30f)
        })

        setContentView(root)
        applyEdgeInsets()
        refreshUi()
        // Direct start is handled in onResume(): it has to cover reopening the app from the
        // launcher icon while this activity is still alive (Android only brings the task to the
        // front then, with no new onCreate/onNewIntent).
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.action == ACTION_SETTINGS && prefs.gameInstalled) {
            refreshUi()
            scrollToSettings()
        }
    }

    /** Long-press "Settings" shortcut on the launcher icon, like CelesteAndroid. */
    private fun publishShortcuts() {
        try {
            val manager = getSystemService(ShortcutManager::class.java) ?: return
            val icon: Icon? = try {
                Icon.createWithResource(this, R.mipmap.ic_launcher)
            } catch (_: Exception) {
                null
            }
            fun intent(action: String): Intent = Intent(this, MainActivity::class.java)
                .setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            fun shortcut(id: String, short: String, long: String, action: String): ShortcutInfo {
                val builder = ShortcutInfo.Builder(this, id)
                    .setShortLabel(short)
                    .setLongLabel(long)
                    .setIntent(intent(action))
                if (icon != null) builder.setIcon(icon)
                return builder.build()
            }
            // Only "Settings": tapping the icon already opens the launcher, so a separate
            // "Play" shortcut is redundant (the user asked to drop it).
            manager.setDynamicShortcuts(listOf(
                shortcut("settings", getString(R.string.shortcut_settings_short), getString(R.string.shortcut_settings_long), ACTION_SETTINGS),
            ))
        } catch (e: Exception) {
            Log.w(TAG, "Could not publish launcher shortcuts", e)
        }
    }

    /** Scrolls the ready screen to the Settings card (used by the "Settings" shortcut). */
    private fun scrollToSettings() {
        val card = settingsCard ?: return
        readyScreen.post {
            if (readyScreen.visibility == View.VISIBLE && card.height > 0) {
                readyScreen.smoothScrollTo(0, (card.top - Ui.dp(this, 10f)).coerceAtLeast(0))
            } else {
                // Layout might not be done yet; retry once on the next frame.
                readyScreen.post {
                    if (readyScreen.visibility == View.VISIBLE) {
                        readyScreen.smoothScrollTo(0, (card.top - Ui.dp(this, 10f)).coerceAtLeast(0))
                    }
                }
            }
        }
    }

    private fun match(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    private fun applyEdgeInsets() {
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left, i.top, i.right, i.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
    }

    private fun appIcon() = try {
        packageManager.getApplicationIcon(packageName)
    } catch (_: Exception) {
        null
    }

    private fun scroll(child: View): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        addView(child, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // ---------------------------------------------------------------- pick screen

    private fun buildPickScreen(): ScrollView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(this@MainActivity, 24f), Ui.dp(this@MainActivity, 26f), Ui.dp(this@MainActivity, 24f), Ui.dp(this@MainActivity, 60f))
        }

        val icon = ImageView(this).apply {
            setImageDrawable(appIcon())
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        col.addView(icon, Ui.lp(Ui.dp(this, 68f), Ui.dp(this, 68f)))

        val title = Ui.label(this, getString(R.string.welcome_title), 25f, Ui.INK, bold = true, letterSpacing = 0.05f).apply { gravity = Gravity.CENTER }
        col.addView(title, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 12f)))

        val text = Ui.label(this, getString(R.string.welcome_subtitle), 13f, Ui.MUTED, pixel = false).apply {
            gravity = Gravity.CENTER
            setLineSpacing(Ui.dp(this@MainActivity, 3f).toFloat(), 1f)
        }
        col.addView(text, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 6f)))

        col.addView(StepChip(getString(R.string.step_steam)), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 12f)))
        col.addView(StepChip(getString(R.string.step_copy)), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 6f)))

        val select = Ui.button(this, getString(R.string.select_game_files), Ui.AMBER, Ui.ON_AMBER, sizeSp = 15f, radiusDp = 10f, letterSpacing = 0.06f) { pickGameFolder() }
        col.addView(select, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 46f), top = Ui.dp(this, 16f), left = Ui.dp(this, 8f), right = Ui.dp(this, 8f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        val links = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        links.addView(Link(getString(R.string.or_pick_assets)) { pickAssetsFile() })
        links.addView(Link(getString(R.string.or_import_zip)) { pickZip() }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 20f)))
        col.addView(links, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 10f)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        pickStatus = Ui.label(this, "", 12f, Ui.DANGER, pixel = false).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@MainActivity, 8f), 0, 0)
        }
        col.addView(pickStatus, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 2f)))

        val note = Ui.label(this, getString(R.string.no_game_files_note), 10f, Ui.FAINT, pixel = false).apply { gravity = Gravity.CENTER }
        col.addView(note, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 18f)))

        pickScreen = scroll(col)
        return pickScreen
    }

    private fun StepChip(text: String): TextView = Ui.label(this, text, 11f, Ui.MUTED, pixel = false).apply {
        background = Ui.rounded(this@MainActivity, Color.argb(30, 247, 235, 211), 7f, Ui.LINE, 1f)
        setPadding(Ui.dp(this@MainActivity, 11f), Ui.dp(this@MainActivity, 6f), Ui.dp(this@MainActivity, 11f), Ui.dp(this@MainActivity, 6f))
        gravity = Gravity.CENTER
    }

    private fun Link(text: String, onClick: () -> Unit): TextView = Ui.label(this, text, 12f, Ui.MUTED, pixel = false).apply {
        paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
        setPadding(Ui.dp(this@MainActivity, 6f), Ui.dp(this@MainActivity, 6f), Ui.dp(this@MainActivity, 6f), Ui.dp(this@MainActivity, 6f))
        setOnClickListener { onClick() }
    }

    // ---------------------------------------------------------------- ready screen

    private fun buildReadyScreen(): ScrollView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(this@MainActivity, 30f), Ui.dp(this@MainActivity, 18f), Ui.dp(this@MainActivity, 30f), Ui.dp(this@MainActivity, 30f))
        }

        // Hero row: icon + wordmark
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroIcon = ImageView(this).apply {
            setImageDrawable(appIcon())
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        hero.addView(heroIcon, Ui.lp(Ui.dp(this, 78f), Ui.dp(this, 78f)))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 16f), 0, 0, 0)
        }
        val title = Ui.label(this, "ISLE OF REVERIES", 26f, Ui.INK, bold = true, letterSpacing = 0.10f)
        title.setShadowLayer(Ui.dp(this, 8f).toFloat(), 0f, Ui.dp(this, 2f).toFloat(), Color.argb(170, 0, 0, 0))
        // Explicit WRAP params: the default LayoutParams of a child in a vertical LinearLayout is
        // MATCH_PARENT, which made the title wrap at the subtitle's width and clip to "ISLE".
        titles.addView(title, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        titles.addView(Ui.label(this, getString(R.string.ready_subtitle), 12f, Ui.AMBER_LIGHT, bold = true, letterSpacing = 0.08f), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 4f)))
        hero.addView(titles, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(hero, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL })

        val play = Ui.button(this, getString(R.string.play), Ui.AMBER, Ui.ON_AMBER, sizeSp = 21f, radiusDp = 12f, letterSpacing = 0.18f) { startGame() }
        col.addView(play, Ui.lp(Ui.dp(this, 250f), Ui.dp(this, 58f), top = Ui.dp(this, 14f)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        // Saves card
        val savesCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 16f), Ui.dp(this@MainActivity, 12f), Ui.dp(this@MainActivity, 16f), Ui.dp(this@MainActivity, 12f))
            background = Ui.rounded(this@MainActivity, Color.argb(70, 42, 33, 25), 12f, Ui.LINE, 1f)
        }
        savesCard.addView(Ui.label(this, getString(R.string.your_saves), 13f, Ui.INK, bold = true, letterSpacing = 0.05f))
        savesSummary = Ui.label(this, "", 12f, Ui.AMBER_LIGHT, bold = true)
        savesCard.addView(savesSummary, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 5f)))
        savesNames = Ui.label(this, "", 10f, Ui.MUTED, pixel = false).apply { setLineSpacing(Ui.dp(this@MainActivity, 2f).toFloat(), 1f) }
        savesCard.addView(savesNames, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 3f)))
        val saveButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, Ui.dp(this@MainActivity, 10f), 0, 0)
        }
        saveButtons.addView(Ui.ghostButton(this, getString(R.string.import_pc_saves)) { pickSaveFolder() })
        saveButtons.addView(Ui.ghostButton(this, getString(R.string.export_saves)) { confirmExportSaves() }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 8f)))
        savesCard.addView(saveButtons)
        savesCard.addView(Ui.label(this, getString(R.string.saves_note), 10f, Ui.FAINT, pixel = false).apply {
            setLineSpacing(Ui.dp(this@MainActivity, 2f).toFloat(), 1f)
            setPadding(0, Ui.dp(this@MainActivity, 8f), 0, 0)
        })
        col.addView(savesCard, Ui.lp(Ui.dp(this, 520f), ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 16f)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        // Settings card
        val settingsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 16f), Ui.dp(this@MainActivity, 12f), Ui.dp(this@MainActivity, 16f), Ui.dp(this@MainActivity, 12f))
            background = Ui.rounded(this@MainActivity, Color.argb(70, 42, 33, 25), 12f, Ui.LINE, 1f)
        }
        this.settingsCard = settingsCard
        settingsCard.addView(Ui.label(this, getString(R.string.settings), 13f, Ui.INK, bold = true, letterSpacing = 0.05f))
        swStartDirect = addSwitchRow(settingsCard, getString(R.string.start_direct_title), getString(R.string.start_direct_desc)) { prefs.startDirect = it }
        swTouch = addSwitchRow(settingsCard, getString(R.string.touch_controls_title), getString(R.string.touch_controls_desc)) { prefs.touchControls = it }
        swFade = addSwitchRow(settingsCard, getString(R.string.fade_controls_title), getString(R.string.fade_controls_desc)) { prefs.touchFade = it }
        swLeft = addSwitchRow(settingsCard, getString(R.string.left_handed_title), getString(R.string.left_handed_desc)) { prefs.leftHanded = it }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, Ui.dp(this@MainActivity, 10f), 0, 0)
        }
        actions.addView(Ui.ghostButton(this, getString(R.string.edit_layout)) {
            skipDirectOnce = true
            startActivity(Intent(this@MainActivity, TouchLayoutEditorActivity::class.java))
        })
        actions.addView(Ui.ghostButton(this, getString(R.string.game_files)) { showGameFilesDialog() }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 8f)))
        settingsCard.addView(actions)
        col.addView(settingsCard, Ui.lp(Ui.dp(this, 520f), ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 12f)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        col.addView(Ui.label(this, getString(R.string.footer_note), 10f, Ui.FAINT, pixel = false), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 14f)))

        readyScreen = scroll(col)
        return readyScreen
    }

    private fun addSwitchRow(parent: LinearLayout, title: String, desc: String, onChange: (Boolean) -> Unit): Switch {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(this@MainActivity, 8f), 0, Ui.dp(this@MainActivity, 8f))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(Ui.label(this, title, 13f, Ui.INK, bold = true))
        texts.addView(Ui.label(this, desc, 10f, Ui.FAINT, pixel = false), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 2f)))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val checked = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ui.AMBER, Ui.FAINT))
        val track = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ui.AMBER_DEEP, Ui.LINE))
        val sw = Switch(this).apply {
            thumbTintList = checked
            trackTintList = track
            setOnCheckedChangeListener { _, isChecked -> if (!updatingSwitches) onChange(isChecked) }
        }
        row.addView(sw, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 12f)))
        parent.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return sw
    }

    private fun buildProgressBox(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        progressText = Ui.label(this, "", 12f, Ui.INK, pixel = false)
        box.addView(progressText)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(Ui.AMBER)
            progressBackgroundTintList = ColorStateList.valueOf(Ui.LINE)
        }
        box.addView(progressBar, Ui.lp(Ui.dp(this, 300f), Ui.dp(this, 10f), top = Ui.dp(this, 10f)))
        return box
    }

    // ---------------------------------------------------------------- state

    private fun refreshUi() {
        val installed = prefs.gameInstalled
        pickScreen.visibility = if (installed) View.GONE else View.VISIBLE
        readyScreen.visibility = if (installed) View.VISIBLE else View.GONE
        if (installed) refreshReady()
    }

    private fun refreshReady() {
        val gameIcon = File(GameInstaller.wwwDir(this), "icons/icon-256.png")
        val bmp = try {
            if (gameIcon.isFile) BitmapFactory.decodeFile(gameIcon.absolutePath) else null
        } catch (_: Throwable) {
            null
        }
        if (bmp != null) heroIcon.setImageBitmap(bmp) else heroIcon.setImageDrawable(appIcon())

        val saves = SaveManager.list(this)
        if (saves.isEmpty()) {
            savesSummary.text = getString(R.string.no_saves)
            savesNames.text = getString(R.string.no_saves_hint)
        } else {
            savesSummary.text = resources.getQuantityString(
                R.plurals.saves_count, saves.size, saves.size, formatBytes(saves.sumOf { it.size })
            )
            val shown = saves.take(4).joinToString(", ") { it.name }
            savesNames.text = if (saves.size > 4) getString(R.string.saves_more, shown, saves.size - 4) else shown
        }

        updatingSwitches = true
        swStartDirect?.isChecked = prefs.startDirect
        swTouch?.isChecked = prefs.touchControls
        swFade?.isChecked = prefs.touchFade
        swLeft?.isChecked = prefs.leftHanded
        updatingSwitches = false
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) refreshUi()
        if (pendingSettings) {
            pendingSettings = false
            if (prefs.gameInstalled) scrollToSettings()
        }
        maybeStartDirect()
    }

    /**
     * "Start directly" should take effect whenever the app is opened from the launcher icon,
     * including when [MainActivity] is still alive and Android merely brings its task to the
     * front (that delivers no new intent, so onCreate/onNewIntent are not called).
     *
     * The "Settings" shortcut and the game's "Quit to launcher" open the launcher on purpose;
     * they show it for this visit and have their marker consumed, so the next icon tap goes
     * straight into the game again.
     */
    private fun maybeStartDirect() {
        if (directStarted || busy) return
        val current = intent
        val fromSettings = current?.action == ACTION_SETTINGS
        val skip = current?.getBooleanExtra(EXTRA_SKIP_DIRECT, false) == true
        if (fromSettings || skip) {
            if (current != null) {
                current.removeExtra(EXTRA_SKIP_DIRECT)
                current.action = Intent.ACTION_MAIN
                setIntent(current)
            }
            skipDirectOnce = false
            return
        }
        if (skipDirectOnce) {
            // Returning from our own screen (layout editor, SAF picker) is not an app launch.
            skipDirectOnce = false
            return
        }
        if (prefs.startDirect && prefs.gameInstalled) {
            directStarted = true
            startGame()
            finish()
        }
    }

    // ---------------------------------------------------------------- actions

    private fun startGame() {
        if (!prefs.gameInstalled) {
            refreshUi()
            return
        }
        // Coming back from the game (quit dialog / Back) must show the launcher, not bounce
        // straight back into the game through maybeStartDirect().
        skipDirectOnce = true
        startActivity(Intent(this, GameActivity::class.java))
    }

    private fun setBusy(value: Boolean) {
        busy = value
        scrim.visibility = if (value) View.VISIBLE else View.GONE
        progressBox.visibility = if (value) View.VISIBLE else View.GONE
        if (value) {
            progressBar.progress = 0
            progressText.text = getString(R.string.preparing)
        }
    }

    private fun pickGameFolder() {
        if (busy) return
        pickStatus.text = ""
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        skipDirectOnce = true
        try {
            startActivityForResult(intent, REQ_PICK_GAME_FOLDER)
        } catch (e: Exception) {
            skipDirectOnce = false
            pickStatus.text = getString(R.string.no_file_manager_folder)
        }
    }

    private fun pickAssetsFile() {
        if (busy) return
        pickStatus.text = ""
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        skipDirectOnce = true
        try {
            startActivityForResult(intent, REQ_PICK_ASSETS_FILE)
        } catch (e: Exception) {
            skipDirectOnce = false
            pickStatus.text = getString(R.string.no_file_manager_file)
        }
    }

    private fun pickZip() {
        if (busy) return
        pickStatus.text = ""
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        skipDirectOnce = true
        try {
            startActivityForResult(intent, REQ_PICK_ZIP)
        } catch (e: Exception) {
            skipDirectOnce = false
            pickStatus.text = getString(R.string.no_file_manager_file)
        }
    }

    private fun pickSaveFolder() {
        if (busy) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        skipDirectOnce = true
        try {
            startActivityForResult(intent, REQ_PICK_SAVE_FOLDER)
        } catch (e: Exception) {
            skipDirectOnce = false
            toast(getString(R.string.no_file_manager_folder))
        }
    }

    private fun confirmExportSaves() {
        if (busy) return
        if (SaveManager.list(this).isEmpty()) {
            AlertDialog.Builder(this).setTitle(R.string.export_saves_title).setMessage(R.string.export_no_saves).setPositiveButton(R.string.ok, null).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.export_saves_title)
            .setMessage(R.string.export_choose_folder_msg)
            .setPositiveButton(R.string.choose_folder) { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                skipDirectOnce = true
                try {
                    startActivityForResult(intent, REQ_EXPORT_SAVES)
                } catch (e: Exception) {
                    skipDirectOnce = false
                    toast(getString(R.string.no_file_manager_folder))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showGameFilesDialog() {
        val options = arrayOf(getString(R.string.reimport_game_files), getString(R.string.remove_game_files))
        AlertDialog.Builder(this)
            .setTitle(R.string.game_files)
            .setItems(options) { _, which ->
                if (which == 0) {
                    pickGameFolder()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.remove_game_files)
                        .setMessage(R.string.remove_game_files_msg)
                        .setPositiveButton(R.string.remove) { _, _ ->
                            GameInstaller.uninstall(this)
                            prefs.gameInstalled = false
                            refreshUi()
                            toast(getString(R.string.game_files_removed))
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
            }
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        when (requestCode) {
            REQ_PICK_GAME_FOLDER -> {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {
                }
                runImport { onProgress -> GameInstaller.installFromTree(this, uri, onProgress) }
            }
            REQ_PICK_ASSETS_FILE, REQ_PICK_ZIP -> {
                runImport { onProgress -> GameInstaller.installFromDocument(this, uri, onProgress) }
            }
            REQ_PICK_SAVE_FOLDER -> {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {
                }
                runBackground(getString(R.string.importing_saves)) {
                    val n = SaveManager.importFromTree(this, uri)
                    runOnUiThread {
                        refreshReady()
                        AlertDialog.Builder(this)
                            .setTitle(R.string.saves_imported_title)
                            .setMessage(resources.getQuantityString(R.plurals.saves_imported_msg, n, n))
                            .setPositiveButton(R.string.ok, null)
                            .show()
                    }
                }
            }
            REQ_EXPORT_SAVES -> {
                runBackground(getString(R.string.exporting_saves)) {
                    val n = SaveManager.exportToTree(this, uri)
                    runOnUiThread {
                        AlertDialog.Builder(this)
                            .setTitle(R.string.saves_exported_title)
                            .setMessage(resources.getQuantityString(R.plurals.saves_exported_msg, n, n))
                            .setPositiveButton(R.string.ok, null)
                            .show()
                    }
                }
            }
        }
    }

    private fun runImport(task: ((Int, String) -> Unit) -> GameInstaller.ImportResult) {
        if (busy) return
        setBusy(true)
        Thread({
            try {
                val res = task { pct, text ->
                    runOnUiThread {
                        if (!isFinishing) {
                            progressBar.progress = pct.coerceIn(0, 1000)
                            progressText.text = "$text  ${(pct / 10).coerceIn(0, 100)}%"
                        }
                    }
                }
                prefs.gameInstalled = true
                prefs.gameSource = res.source
                prefs.importedAt = System.currentTimeMillis()
                prefs.importedFiles = res.files
                prefs.importedBytes = res.bytes
                runOnUiThread {
                    setBusy(false)
                    refreshUi()
                    pickStatus.text = ""
                    toast(getString(R.string.game_imported_toast))
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Import failed", t)
                runOnUiThread {
                    setBusy(false)
                    val msg = friendlyMessage(t)
                    pickStatus.text = msg
                    AlertDialog.Builder(this)
                        .setTitle(R.string.import_failed_title)
                        .setMessage(msg)
                        .setPositiveButton(R.string.ok, null)
                        .show()
                }
            }
        }, "ior-import").start()
    }

    private fun runBackground(label: String, work: () -> Unit) {
        if (busy) return
        setBusy(true)
        progressBar.isIndeterminate = true
        progressText.text = label + "…"
        Thread({
            try {
                work()
            } catch (t: Throwable) {
                Log.e(TAG, "$label failed", t)
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle(getString(R.string.label_failed, label)).setMessage(friendlyMessage(t)).setPositiveButton(R.string.ok, null).show()
                }
            } finally {
                runOnUiThread {
                    progressBar.isIndeterminate = false
                    setBusy(false)
                }
            }
        }, "ior-bg").start()
    }

    private fun friendlyMessage(t: Throwable): String {
        val m = t.message
        if (t is IllegalArgumentException || t is IllegalStateException) {
            return if (!m.isNullOrBlank()) localizeError(m) else getString(R.string.import_error_generic)
        }
        return getString(R.string.unexpected_error, m?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName)
    }

    /**
     * Bundle parser errors (C3ab) are English-only; translate the known ones when the UI is
     * Chinese. Installer and save-manager errors are already localized where they are thrown.
     */
    private fun localizeError(m: String): String {
        val locale = resources.configuration.locales[0]
        if (locale.language != "zh") return m
        return when {
            m == "assets.dat is too small" -> "assets.dat 文件太小"
            m == "Not a Construct 3 desktop asset bundle (bad magic)" -> "不是 Construct 3 桌面版资源包（文件头不匹配）"
            m == "Unsupported Construct 3 bundle layout (missing fdir)" -> "不支持的 Construct 3 资源包结构（缺少 fdir）"
            m.startsWith("Unsupported bundle entry count: ") -> "不支持的资源包条目数：" + m.removePrefix("Unsupported bundle entry count: ")
            m.startsWith("Unexpected blob record at ") -> "资源包数据块记录异常：" + m.removePrefix("Unexpected blob record at ")
            m.startsWith("Corrupt directory entry: ") -> "资源包目录项损坏：" + m.removePrefix("Corrupt directory entry: ")
            m == "Bundle has no blob record" -> "资源包缺少数据块记录"
            m.startsWith("Bundle size mismatch (expected ") -> "资源包大小不匹配（" + m.removePrefix("Bundle size mismatch (expected ").removeSuffix(")")
            m.startsWith("unsafe path in bundle: ") -> "资源包包含不安全的路径：" + m.removePrefix("unsafe path in bundle: ")
            m.startsWith("truncated bundle while reading ") -> "资源包被截断：" + m.removePrefix("truncated bundle while reading ")
            else -> m
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }
}
