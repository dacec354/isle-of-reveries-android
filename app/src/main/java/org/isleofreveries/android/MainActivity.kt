package org.isleofreveries.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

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

        if (prefs.startDirect && prefs.gameInstalled && !intent.getBooleanExtra(EXTRA_SKIP_DIRECT, false)) {
            startGame()
            finish()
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

        val title = Ui.label(this, "Welcome to Isle of Reveries", 25f, Ui.INK, bold = true, letterSpacing = 0.05f).apply { gravity = Gravity.CENTER }
        col.addView(title, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 12f)))

        val text = Ui.label(this, "Select your copy of the game.\nIt must be the PC (Steam) version.", 13f, Ui.MUTED, pixel = false).apply {
            gravity = Gravity.CENTER
            setLineSpacing(Ui.dp(this@MainActivity, 3f).toFloat(), 1f)
        }
        col.addView(text, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 6f)))

        col.addView(StepChip("Steam → Isle of Reveries → Manage → Browse local files"), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 12f)))
        col.addView(StepChip("Copy the game folder (or just its www/assets.dat) to your phone"), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 6f)))

        val select = Ui.button(this, "Select game files", Ui.AMBER, Ui.ON_AMBER, sizeSp = 15f, radiusDp = 10f, letterSpacing = 0.06f) { pickGameFolder() }
        col.addView(select, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 46f), top = Ui.dp(this, 16f), left = Ui.dp(this, 8f), right = Ui.dp(this, 8f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        val links = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        links.addView(Link("or pick www/assets.dat") { pickAssetsFile() })
        links.addView(Link("or import a .zip") { pickZip() }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 20f)))
        col.addView(links, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 10f)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        pickStatus = Ui.label(this, "", 12f, Ui.DANGER, pixel = false).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@MainActivity, 8f), 0, 0)
        }
        col.addView(pickStatus, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 2f)))

        val note = Ui.label(this, "No game files are included. The app imports them from your own copy.", 10f, Ui.FAINT, pixel = false).apply { gravity = Gravity.CENTER }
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
        titles.addView(Ui.label(this, "Ready to play", 12f, Ui.AMBER_LIGHT, bold = true, letterSpacing = 0.08f), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 4f)))
        hero.addView(titles, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(hero, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL })

        val play = Ui.button(this, "PLAY", Ui.AMBER, Ui.ON_AMBER, sizeSp = 21f, radiusDp = 12f, letterSpacing = 0.18f) { startGame() }
        col.addView(play, Ui.lp(Ui.dp(this, 250f), Ui.dp(this, 58f), top = Ui.dp(this, 14f)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        // Saves card
        val savesCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 16f), Ui.dp(this@MainActivity, 12f), Ui.dp(this@MainActivity, 16f), Ui.dp(this@MainActivity, 12f))
            background = Ui.rounded(this@MainActivity, Color.argb(70, 42, 33, 25), 12f, Ui.LINE, 1f)
        }
        savesCard.addView(Ui.label(this, "Your saves", 13f, Ui.INK, bold = true, letterSpacing = 0.05f))
        savesSummary = Ui.label(this, "", 12f, Ui.AMBER_LIGHT, bold = true)
        savesCard.addView(savesSummary, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 5f)))
        savesNames = Ui.label(this, "", 10f, Ui.MUTED, pixel = false).apply { setLineSpacing(Ui.dp(this@MainActivity, 2f).toFloat(), 1f) }
        savesCard.addView(savesNames, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 3f)))
        val saveButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, Ui.dp(this@MainActivity, 10f), 0, 0)
        }
        saveButtons.addView(Ui.ghostButton(this, "Import PC saves") { pickSaveFolder() })
        saveButtons.addView(Ui.ghostButton(this, "Export saves") { confirmExportSaves() }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 8f)))
        savesCard.addView(saveButtons)
        savesCard.addView(Ui.label(this, "Saves live in private storage. Import from your PC's Documents/IsleOfReveries, and export to a folder you can copy back — just like CelesteAndroid.", 10f, Ui.FAINT, pixel = false).apply {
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
        settingsCard.addView(Ui.label(this, "Settings", 13f, Ui.INK, bold = true, letterSpacing = 0.05f))
        swStartDirect = addSwitchRow(settingsCard, "Start directly", "Skip this launcher and open the game") { prefs.startDirect = it }
        swTouch = addSwitchRow(settingsCard, "On-screen controls", "Show the touch gamepad over the game") { prefs.touchControls = it }
        swFade = addSwitchRow(settingsCard, "Fade controls while idle", "Make the touch gamepad translucent when you are not touching it") { prefs.touchFade = it }
        swLeft = addSwitchRow(settingsCard, "Left-handed controls", "Mirror the touch gamepad layout horizontally") { prefs.leftHanded = it }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, Ui.dp(this@MainActivity, 10f), 0, 0)
        }
        actions.addView(Ui.ghostButton(this, "Edit control layout") {
            startActivity(Intent(this@MainActivity, TouchLayoutEditorActivity::class.java))
        })
        actions.addView(Ui.ghostButton(this, "Game files") { showGameFilesDialog() }, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = Ui.dp(this, 8f)))
        settingsCard.addView(actions)
        col.addView(settingsCard, Ui.lp(Ui.dp(this, 520f), ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 12f)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        col.addView(Ui.label(this, "No game files are included · Isle of Reveries © its authors", 10f, Ui.FAINT, pixel = false), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = Ui.dp(this, 14f)))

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
            savesSummary.text = "No saves yet"
            savesNames.text = "Saves will appear here once the game writes them."
        } else {
            savesSummary.text = String.format(Locale.US, "%d save%s · %s", saves.size, if (saves.size == 1) "" else "s", formatBytes(saves.sumOf { it.size }))
            val shown = saves.take(4).joinToString(", ") { it.name }
            savesNames.text = if (saves.size > 4) "$shown + ${saves.size - 4} more" else shown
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
    }

    // ---------------------------------------------------------------- actions

    private fun startGame() {
        if (!prefs.gameInstalled) {
            refreshUi()
            return
        }
        startActivity(Intent(this, GameActivity::class.java))
    }

    private fun setBusy(value: Boolean) {
        busy = value
        scrim.visibility = if (value) View.VISIBLE else View.GONE
        progressBox.visibility = if (value) View.VISIBLE else View.GONE
        if (value) {
            progressBar.progress = 0
            progressText.text = "Preparing…"
        }
    }

    private fun pickGameFolder() {
        if (busy) return
        pickStatus.text = ""
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try {
            startActivityForResult(intent, REQ_PICK_GAME_FOLDER)
        } catch (e: Exception) {
            pickStatus.text = "No file manager available to pick a folder."
        }
    }

    private fun pickAssetsFile() {
        if (busy) return
        pickStatus.text = ""
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivityForResult(intent, REQ_PICK_ASSETS_FILE)
        } catch (e: Exception) {
            pickStatus.text = "No file manager available to pick a file."
        }
    }

    private fun pickZip() {
        if (busy) return
        pickStatus.text = ""
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivityForResult(intent, REQ_PICK_ZIP)
        } catch (e: Exception) {
            pickStatus.text = "No file manager available to pick a file."
        }
    }

    private fun pickSaveFolder() {
        if (busy) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try {
            startActivityForResult(intent, REQ_PICK_SAVE_FOLDER)
        } catch (e: Exception) {
            toast("No file manager available to pick a folder.")
        }
    }

    private fun confirmExportSaves() {
        if (busy) return
        if (SaveManager.list(this).isEmpty()) {
            AlertDialog.Builder(this).setTitle("Export saves").setMessage("There are no saves to export yet. Play the game and save first.").setPositiveButton("OK", null).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Export saves")
            .setMessage("Pick a folder (for example Download/IsleOfReveries). The app writes the save files there; copy them into Documents/IsleOfReveries on your PC to continue playing there.")
            .setPositiveButton("Choose folder") { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                try {
                    startActivityForResult(intent, REQ_EXPORT_SAVES)
                } catch (e: Exception) {
                    toast("No file manager available to pick a folder.")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showGameFilesDialog() {
        val options = arrayOf("Re-import game files", "Remove game files")
        AlertDialog.Builder(this)
            .setTitle("Game files")
            .setItems(options) { _, which ->
                if (which == 0) {
                    pickGameFolder()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Remove game files")
                        .setMessage("This deletes the imported game files (about 74 MB). Your saves are kept. You can import them again at any time from your own copy of the game.")
                        .setPositiveButton("Remove") { _, _ ->
                            GameInstaller.uninstall(this)
                            prefs.gameInstalled = false
                            refreshUi()
                            toast("Game files removed")
                        }
                        .setNegativeButton("Cancel", null)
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
                runBackground("Importing saves") {
                    val n = SaveManager.importFromTree(this, uri)
                    runOnUiThread {
                        refreshReady()
                        AlertDialog.Builder(this).setTitle("Saves imported").setMessage("Copied $n save file${if (n == 1) "" else "s"} into the game's save folder.").setPositiveButton("OK", null).show()
                    }
                }
            }
            REQ_EXPORT_SAVES -> {
                runBackground("Exporting saves") {
                    val n = SaveManager.exportToTree(this, uri)
                    runOnUiThread {
                        AlertDialog.Builder(this).setTitle("Saves exported").setMessage("Wrote $n file${if (n == 1) "" else "s"} to the folder you picked. Copy them into Documents/IsleOfReveries on your PC.").setPositiveButton("OK", null).show()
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
                    toast("Game files imported — ready to play!")
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Import failed", t)
                runOnUiThread {
                    setBusy(false)
                    val msg = friendlyMessage(t)
                    pickStatus.text = msg
                    AlertDialog.Builder(this)
                        .setTitle("Import failed")
                        .setMessage(msg)
                        .setPositiveButton("OK", null)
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
                    AlertDialog.Builder(this).setTitle("$label failed").setMessage(friendlyMessage(t)).setPositiveButton("OK", null).show()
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
            return if (!m.isNullOrBlank()) m else "Something went wrong while importing."
        }
        return if (!m.isNullOrBlank()) m else "Unexpected error: ${t.javaClass.simpleName}"
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }
}
