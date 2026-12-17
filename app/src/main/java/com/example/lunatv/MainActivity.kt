package com.example.lunatv

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var webContainer: FrameLayout
    private lateinit var cursor: VirtualCursorView
    private lateinit var mainWebView: WebView
    private val popups = mutableListOf<WebView>()
    private val handler = Handler(Looper.getMainLooper())
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var pendingPermission: PermissionRequest? = null
    private var pendingResources = emptyArray<String>()
    private var permissionDialogOpen = false
    private var backCheckInFlight = false
    private var exitDialog: AlertDialog? = null
    private var recoveryDialog: AlertDialog? = null
    private var rendererUnavailable = false
    private var lastControllerInput = 0L
    private var centerDown: KeyEvent? = null
    private var centerLongPressed = false
    private val toggleCursorOnHold = Runnable {
        if (centerDown != null) {
            centerLongPressed = true
            toggleCursor()
        }
    }

    private val currentWebView: WebView
        get() = popups.lastOrNull() ?: mainWebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        root = findViewById(R.id.root)
        webContainer = findViewById(R.id.web_container)
        cursor = findViewById(R.id.virtual_cursor)
        // Never expose remote debugging in a release build.
        WebView.setWebContentsDebuggingEnabled(
            applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        )
        mainWebView = createWebView()
        val restored = savedInstanceState?.getBundle(WEB_STATE)?.let(mainWebView::restoreState)
        if (restored == null) mainWebView.loadUrl(LUNA_URL)
        enterImmersiveMode()
        if (!getPreferences(MODE_PRIVATE).getBoolean("shown_controls", false)) {
            toast("Hold remote OK or press Menu for cursor. D-pad moves; OK clicks.", true)
            getPreferences(MODE_PRIVATE).edit().putBoolean("shown_controls", true).apply()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(this).apply {
        setBackgroundColor(Color.BLACK)
        isFocusable = true
        isFocusableInTouchMode = true
        isHorizontalScrollBarEnabled = false
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Deprecated on recent providers, but needed by older Shield WebViews.
            @Suppress("DEPRECATION")
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            userAgentString = DESKTOP_USER_AGENT
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            safeBrowsingEnabled = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: android.webkit.WebResourceRequest
            ): Boolean = handleNavigation(request.url)

            @Deprecated("Used by older providers")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleNavigation(Uri.parse(url))

            override fun onPageFinished(view: WebView, url: String) {
                CookieManager.getInstance().flush()
                enterImmersiveMode()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                recoverRenderer(view)
                return true
            }
        }
        webChromeClient = chromeClient()
        webContainer.addView(this, FrameLayout.LayoutParams(-1, -1))
        requestFocus()
    }

    private fun handleNavigation(uri: Uri): Boolean {
        // Let WebView follow HTTPS redirects and POSTs itself, including Amazon auth
        // and CloudFront. No browser intents or URL rewriting that loses POST data.
        if (uri.scheme.equals("https", true) || uri.toString() == "about:blank") return false
        toast("This link requires an unsupported or insecure external app.")
        return true
    }

    private fun chromeClient() = object : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) {
            runOnUiThread { handlePermissionRequest(request) }
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest) {
            runOnUiThread {
                if (pendingPermission === request) {
                    pendingPermission = null
                    pendingResources = emptyArray()
                }
            }
        }

        override fun onCreateWindow(
            view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message
        ): Boolean {
            if (!isUserGesture || rendererUnavailable || popups.size >= 3) return false
            // A real child WebView preserves window.opener and postMessage for sign-in.
            val popup = createWebView()
            popups.add(popup)
            (resultMsg.obj as WebView.WebViewTransport).webView = popup
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            if (window in popups) closePopup(window)
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) {
                callback.onCustomViewHidden()
                return
            }
            customView = view
            customViewCallback = callback
            root.addView(view, FrameLayout.LayoutParams(-1, -1))
            cursor.bringToFront()
            enterImmersiveMode()
        }

        override fun onHideCustomView() = hideCustomView()
    }

    private fun handlePermissionRequest(request: PermissionRequest) {
        if (isFinishing || rendererUnavailable || pendingPermission != null || permissionDialogOpen) {
            request.deny()
            return
        }
        val origin = request.origin
        val allowed = request.resources.filter { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
                    OriginPolicy.canUseProtectedMedia(origin.scheme, origin.host)
                PermissionRequest.RESOURCE_AUDIO_CAPTURE, PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                    OriginPolicy.canCapture(origin.scheme, origin.host)
                else -> false
            }
        }
        if (allowed.isEmpty()) {
            request.deny()
            return
        }
        val permissions = allowed.mapNotNull(::androidPermissionFor).distinct().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (permissions.isEmpty()) {
            request.grant(allowed.toTypedArray())
        } else {
            pendingPermission = request
            pendingResources = allowed.toTypedArray()
            permissionDialogOpen = true
            requestPermissions(permissions.toTypedArray(), CAPTURE_PERMISSION_REQUEST)
        }
    }

    private fun androidPermissionFor(resource: String): String? = when (resource) {
        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
        else -> null
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != CAPTURE_PERMISSION_REQUEST) return
        permissionDialogOpen = false
        val request = pendingPermission
        val requested = pendingResources
        pendingPermission = null
        pendingResources = emptyArray()
        if (request == null) return
        val granted = requested.filter { resource ->
            val permission = androidPermissionFor(resource)
            permission == null || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        }
        if (!isFinishing && !rendererUnavailable && granted.isNotEmpty()) {
            request.grant(granted.toTypedArray())
        } else request.deny()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (rendererUnavailable) return super.dispatchKeyEvent(event)
        // System Back is always protected. Controller B is KEYCODE_BUTTON_B and
        // remains a game button; it is never translated into Android Back.
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
            return true
        }
        // Do not map controller buttons, joystick axes or analog triggers to remote actions.
        if (isController(event.device, event.source)) {
            lastControllerInput = SystemClock.uptimeMillis()
            return currentWebView.dispatchKeyEvent(event)
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) toggleCursor()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                centerDown = KeyEvent(event)
                centerLongPressed = false
                handler.postDelayed(toggleCursorOnHold, 650)
            } else if (event.action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(toggleCursorOnHold)
                val down = centerDown
                centerDown = null
                if (!event.isCanceled && !centerLongPressed && down != null) {
                    if (cursor.visibility == View.VISIBLE) clickCursor()
                    else {
                        currentWebView.dispatchKeyEvent(down)
                        currentWebView.dispatchKeyEvent(event)
                    }
                }
            }
            return true
        }
        if (cursor.visibility == View.VISIBLE && isDpadDirection(event.keyCode)) {
            if (event.action == KeyEvent.ACTION_DOWN) moveCursor(event)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!rendererUnavailable && isController(event.device, event.source)) {
            // Ignore neutral samples when deciding whether Back needs a stream warning.
            if (intArrayOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z,
                    MotionEvent.AXIS_RZ, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER,
                    MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y).any {
                    kotlin.math.abs(event.getAxisValue(it)) > 0.15f
                }) lastControllerInput = SystemClock.uptimeMillis()
            return currentWebView.dispatchGenericMotionEvent(event)
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun isController(device: InputDevice?, source: Int): Boolean {
        val sources = source or (device?.sources ?: 0)
        return sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
    }

    private fun isDpadDirection(code: Int) = code in intArrayOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT
    )

    private fun toggleCursor() {
        cursor.visibility = if (cursor.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        cursor.bringToFront()
        currentWebView.requestFocus()
        toast(if (cursor.visibility == View.VISIBLE) "Cursor on: D-pad moves, OK clicks; hold OK to turn off."
            else "Cursor off: controller and D-pad input pass to Luna.")
    }

    private fun moveCursor(event: KeyEvent) {
        val step = (if (event.repeatCount > 8) 28f else 12f) * resources.displayMetrics.density
        val dx = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -step
            KeyEvent.KEYCODE_DPAD_RIGHT -> step
            else -> 0f
        }
        val dy = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -step
            KeyEvent.KEYCODE_DPAD_DOWN -> step
            else -> 0f
        }
        // At the viewport edge, synthesize a wheel event for scrollable sign-in/menu pages.
        if (dy < 0 && cursor.cursorY <= step || dy > 0 && cursor.cursorY >= cursor.height - step) {
            val coords = MotionEvent.PointerCoords().apply {
                x = cursor.cursorX
                y = cursor.cursorY
                setAxisValue(MotionEvent.AXIS_VSCROLL, if (dy < 0) 1f else -1f)
            }
            val props = MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            }
            val time = SystemClock.uptimeMillis()
            val wheel = MotionEvent.obtain(time, time, MotionEvent.ACTION_SCROLL, 1,
                arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
            currentWebView.dispatchGenericMotionEvent(wheel)
            wheel.recycle()
        }
        cursor.move(dx, dy)
    }

    private fun clickCursor() {
        val target = customView ?: currentWebView
        val targetPosition = IntArray(2)
        val overlayPosition = IntArray(2)
        target.getLocationOnScreen(targetPosition)
        cursor.getLocationOnScreen(overlayPosition)
        val x = cursor.cursorX + overlayPosition[0] - targetPosition[0]
        val y = cursor.cursorY + overlayPosition[1] - targetPosition[1]
        val time = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val touch = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0)
            touch.source = InputDevice.SOURCE_TOUCHSCREEN
            target.dispatchTouchEvent(touch)
            touch.recycle()
        }
    }

    @Deprecated("TV remotes use key Back; retained for system Back navigation")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        if (rendererUnavailable || backCheckInFlight || exitDialog?.isShowing == true) return
        if (customView != null || (lastControllerInput > 0 &&
                SystemClock.uptimeMillis() - lastControllerInput < 120_000)) {
            confirmBack(streamMayBeActive = true)
            return
        }
        // This is advisory only: cross-origin frames and WebRTC data-only streams may
        // be invisible. App exit ALWAYS requires confirmation, even if detection fails.
        backCheckInFlight = true
        val view = currentWebView
        var completed = false
        val finishCheck: (Boolean) -> Unit = { playing ->
            if (!completed) {
                completed = true
                backCheckInFlight = false
                if (!isFinishing && !rendererUnavailable && currentWebView === view) {
                    if (playing) confirmBack(true) else navigateBackOrConfirmExit()
                }
            }
        }
        // A hung renderer must not prevent using Back. Be conservative on timeout.
        handler.postDelayed({ finishCheck(true) }, 500)
        view.evaluateJavascript(PLAYING_MEDIA_SCRIPT) { finishCheck(it == "true") }
    }

    private fun navigateBackOrConfirmExit() {
        when {
            currentWebView.canGoBack() -> currentWebView.goBack()
            popups.isNotEmpty() -> closePopup(popups.last())
            else -> confirmBack(false)
        }
    }

    private fun confirmBack(streamMayBeActive: Boolean) {
        val builder = AlertDialog.Builder(this)
            .setTitle(if (streamMayBeActive) "Leave gameplay?" else "Exit Luna TV?")
            .setMessage(if (streamMayBeActive) "A stream may be active. Going back or exiting can disconnect it."
                else "Your Amazon sign-in stays saved on this device.")
            .setNegativeButton("Stay") { _, _ -> enterImmersiveMode() }
            .setPositiveButton("Exit app") { _, _ -> finish() }
        if (streamMayBeActive && (customView != null || currentWebView.canGoBack() || popups.isNotEmpty())) {
            builder.setNeutralButton("Back in Luna") { _, _ ->
                if (customView != null) hideCustomView() else navigateBackOrConfirmExit()
            }
        }
        exitDialog = builder.create().apply {
            setOnDismissListener { enterImmersiveMode() }
            show()
            getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
        }
    }

    private fun closePopup(view: WebView) {
        if (popups.remove(view)) destroyWebView(view)
        currentWebView.requestFocus()
    }

    private fun hideCustomView() {
        customView?.let { root.removeView(it) }
        customView = null
        val callback = customViewCallback
        customViewCallback = null
        callback?.onCustomViewHidden()
        enterImmersiveMode()
    }

    private fun recoverRenderer(view: WebView) {
        // A dead WebView must be removed and destroyed; reload() cannot revive it.
        pendingPermission = null
        pendingResources = emptyArray()
        if (view in popups) {
            popups.remove(view)
            destroyWebView(view)
        } else if (view === mainWebView && !rendererUnavailable) {
            rendererUnavailable = true
            hideCustomView()
            destroyWebView(view)
        } else return
        if (isFinishing || recoveryDialog?.isShowing == true) return
        recoveryDialog = AlertDialog.Builder(this)
            .setTitle("WebView stopped")
            .setMessage("Reload Luna to reconnect. Your saved sign-in is kept.")
            .setPositiveButton("Reload Luna") { _, _ ->
                hideCustomView()
                popups.toList().forEach { destroyWebView(it) }
                popups.clear()
                if (!rendererUnavailable) destroyWebView(mainWebView)
                rendererUnavailable = false
                mainWebView = createWebView()
                mainWebView.loadUrl(LUNA_URL)
            }
            .setNegativeButton("Exit app") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    private fun destroyWebView(view: WebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (!rendererUnavailable) {
            val state = Bundle()
            mainWebView.saveState(state)
            outState.putBundle(WEB_STATE, state)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        handler.removeCallbacks(toggleCursorOnHold)
        centerDown = null
        CookieManager.getInstance().flush()
        if (!rendererUnavailable) mainWebView.onPause()
        popups.forEach { it.onPause() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::mainWebView.isInitialized && !rendererUnavailable) mainWebView.onResume()
        popups.forEach { it.onResume() }
        enterImmersiveMode()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    @Suppress("DEPRECATION")
    private fun enterImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        pendingPermission?.deny()
        pendingPermission = null
        exitDialog?.dismiss()
        recoveryDialog?.dismiss()
        hideCustomView()
        popups.toList().forEach(::destroyWebView)
        popups.clear()
        if (::mainWebView.isInitialized && !rendererUnavailable) destroyWebView(mainWebView)
        CookieManager.getInstance().flush()
        super.onDestroy()
    }

    private fun toast(message: String, long: Boolean = false) =
        Toast.makeText(this, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    companion object {
        private const val LUNA_URL = "https://luna.amazon.com"
        private const val WEB_STATE = "web_state"
        private const val CAPTURE_PERMISSION_REQUEST = 100
        // UA affects site gating only; it cannot add a missing codec, DRM CDM or API.
        private const val DESKTOP_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36"
        private const val PLAYING_MEDIA_SCRIPT = """
            (function playing(w) {
                try {
                    if (w.document.fullscreenElement) return true;
                    for (const v of w.document.querySelectorAll('video,audio')) {
                        if (!v.paused && !v.ended && v.readyState > 1) return true;
                    }
                    for (let i = 0; i < w.frames.length; i++) {
                        try { if (playing(w.frames[i])) return true; }
                        catch (_) { return true; }
                    }
                } catch (_) { return true; }
                return false;
            })(window)
        """
    }
}
