package org.isleofreveries.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Full-screen game activity: a WebView showing the extracted Construct 3 web export of
 * the user's own copy, served from a loopback HTTP server, wrapped in our JS shim that
 * emulates the desktop wrapper extension (file system, Steam stub, virtual gamepad).
 * The on-screen touch controls are drawn above the WebView and feed InputState.
 */
class GameActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var webView: WebView
    private lateinit var overlay: TouchOverlayView
    private lateinit var loading: View
    private val inputState = InputState()
    private var server: GameHttpServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (!prefs.gameInstalled) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawableResource(android.R.color.black)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        webView = WebView(this)
        configureWebView()
        root.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        overlay = TouchOverlayView(this)
        overlay.inputState = inputState
        overlay.layout = TouchLayout.load(prefs.layoutJson)
        overlay.leftHanded = prefs.leftHanded
        overlay.fadeWhenIdle = prefs.touchFade
        overlay.visibility = if (prefs.touchControls) View.VISIBLE else View.GONE
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        loading = buildLoadingView()
        root.addView(loading, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        // Must run after setContentView(): before the decor view exists,
        // Window.getInsetsController() throws a NullPointerException on Android 15.
        applyImmersive()

        try {
            // web-shim/ is merged into the APK assets by app/build.gradle.kts.
            val srv = GameHttpServer(GameInstaller.wwwDir(this), { name -> assetBytes(name) })
            srv.start()
            server = srv
            webView.loadUrl(srv.pageUrl)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start local server", e)
            showFatal("Could not start the local game server: ${e.message}")
        }
    }

    private fun assetBytes(name: String): ByteArray? = try {
        assets.open(name).use { it.readBytes() }
    } catch (_: Exception) {
        null
    }

    private fun configureWebView() {
        val debug = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (debug) WebView.setWebContentsDebuggingEnabled(true)
        webView.setBackgroundColor(Color.BLACK)
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.cacheMode = WebSettings.LOAD_NO_CACHE
        s.userAgentString = s.userAgentString + " IsleOfReveriesAndroid/" + hostVersion()
        webView.addJavascriptInterface(AndroidHost(this, inputState), "AndroidHost")
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                consoleMessage?.let { Log.i(WEB_TAG, "${it.message()} (${it.sourceId()}:${it.lineNumber()})") }
                return true
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                webView.requestFocus()
                loading.animate().alpha(0f).setDuration(250).withEndAction {
                    loading.visibility = View.GONE
                }.start()
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    Log.e(TAG, "Page error: ${error?.description}")
                    showFatal("The game page failed to load: ${error?.description}")
                }
            }
        }
    }

    private fun hostVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
    } catch (_: Exception) {
        "1.0"
    }

    private fun buildLoadingView(): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setBackgroundColor(Color.BLACK)
        box.addView(TextView(this).apply {
            text = "Starting Isle of Reveries…"
            setTextColor(Color.rgb(247, 235, 211))
            textSize = 16f
        })
        box.addView(ProgressBar(this).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { topMargin = dp(14) })
        return box
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun applyImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            // window.decorView installs the decor if it does not exist yet; window.insetsController
            // alone crashes with an NPE before the decor exists (Android 15).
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        webView.requestFocus()
        applyImmersive()
        if (prefs.touchControls) overlay.visibility = View.VISIBLE else overlay.visibility = View.GONE
    }

    override fun onPause() {
        inputState.clear()
        overlay.releaseAll()
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        overlay.releaseAll()
        try {
            webView.loadUrl("about:blank")
            webView.removeJavascriptInterface("AndroidHost")
            webView.stopLoading()
            webView.destroy()
        } catch (_: Exception) {
        }
        server?.stop()
        server = null
        super.onDestroy()
    }

    // ---- physical controller support (buttons, d-pad and analog stick) ----
    // The in-page shim exposes a virtual gamepad with index 0; hardware controllers are
    // merged into the same InputState so they work alongside the touch overlay.

    private var hwAxisX = 0f
    private var hwAxisY = 0f
    private var hwHatX = 0f
    private var hwHatY = 0f
    private val hwDpad = HashSet<Int>()

    private fun isGamepadSource(event: KeyEvent): Boolean =
        (event.source and InputDevice.SOURCE_GAMEPAD) != 0 || (event.source and InputDevice.SOURCE_JOYSTICK) != 0

    private fun isDpadKey(code: Int): Boolean =
        code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT

    private fun gamepadButton(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> 0
        KeyEvent.KEYCODE_BUTTON_B -> 1
        KeyEvent.KEYCODE_BUTTON_X -> 2
        KeyEvent.KEYCODE_BUTTON_Y -> 3
        KeyEvent.KEYCODE_BUTTON_L1 -> 4
        KeyEvent.KEYCODE_BUTTON_R1 -> 5
        KeyEvent.KEYCODE_BUTTON_L2 -> 6
        KeyEvent.KEYCODE_BUTTON_R2 -> 7
        KeyEvent.KEYCODE_BUTTON_SELECT -> 8
        KeyEvent.KEYCODE_BUTTON_START -> 9
        KeyEvent.KEYCODE_BUTTON_THUMBL -> 10
        KeyEvent.KEYCODE_BUTTON_THUMBR -> 11
        KeyEvent.KEYCODE_DPAD_UP -> 12
        KeyEvent.KEYCODE_DPAD_DOWN -> 13
        KeyEvent.KEYCODE_DPAD_LEFT -> 14
        KeyEvent.KEYCODE_DPAD_RIGHT -> 15
        KeyEvent.KEYCODE_BUTTON_MODE -> 16
        else -> -1
    }

    private fun applyHardwareStick() {
        var dx = hwAxisX + hwHatX
        var dy = hwAxisY + hwHatY
        if (hwDpad.contains(KeyEvent.KEYCODE_DPAD_LEFT)) dx -= 1f
        if (hwDpad.contains(KeyEvent.KEYCODE_DPAD_RIGHT)) dx += 1f
        if (hwDpad.contains(KeyEvent.KEYCODE_DPAD_UP)) dy -= 1f
        if (hwDpad.contains(KeyEvent.KEYCODE_DPAD_DOWN)) dy += 1f
        inputState.setHardwareStick(dx.coerceIn(-1f, 1f), dy.coerceIn(-1f, 1f))
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val dpad = isDpadKey(code)
        val button = gamepadButton(code)
        val gamepadOnly = code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN &&
            code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT
        if (button >= 0 && (gamepadOnly || isGamepadSource(event))) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) inputState.setHardwareButton(button, true)
                }
                KeyEvent.ACTION_UP -> inputState.setHardwareButton(button, false)
            }
            if (dpad) {
                if (event.action == KeyEvent.ACTION_DOWN) hwDpad.add(code) else hwDpad.remove(code)
                applyHardwareStick()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.isFromSource(InputDevice.SOURCE_GAMEPAD)) {
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                hwAxisX = event.getAxisValue(MotionEvent.AXIS_X)
                hwAxisY = event.getAxisValue(MotionEvent.AXIS_Y)
                hwHatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
                hwHatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
                applyHardwareStick()
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        AlertDialog.Builder(this)
            .setTitle("Leave Isle of Reveries?")
            .setMessage("The game is saved by its own save points. Your saves stay on this device.")
            .setPositiveButton("Quit to launcher") { _, _ -> exitToLauncher() }
            .setNegativeButton("Keep playing", null)
            .show()
    }

    private fun exitToLauncher() {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_SKIP_DIRECT, true)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
        finish()
    }

    private fun showFatal(message: String) {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle("Isle of Reveries")
            .setMessage(message)
            .setPositiveButton("OK") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    companion object {
        private const val TAG = "IORGame"
        private const val WEB_TAG = "IORWeb"
    }
}
