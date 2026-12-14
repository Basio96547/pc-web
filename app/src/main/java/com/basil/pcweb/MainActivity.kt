package com.basil.pcweb

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * A plain browser built for Claude on a phone in desktop mode: one page, a slim address bar, uploads, downloads,
 * microphone, sign-in pop-ups. The desktop work is in [Desktop] and assets/pc.js; settings in [SettingsSheet].
 */
class MainActivity : Activity() {
    lateinit var prefs: Prefs
    lateinit var desktop: Desktop
    lateinit var web: WebView
    private lateinit var root: FrameLayout
    private lateinit var column: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar
    private lateinit var floatingMenu: TextView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermission: PermissionRequest? = null
    private var popup: Dialog? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    /** the last failed requests and page errors, shown from the menu (⋮ > سجل الأخطاء) so problems can be copied and sent */
    val errors = java.util.ArrayDeque<String>()
    fun logError(line: String) {
        synchronized(errors) {
            errors.addLast(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + " " + line.take(300))
            while (errors.size > 60) errors.removeFirst()
        }
    }

    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        desktop = Desktop(this)
        buildUi()
        applyOrientation()
        setupWebView(web)
        web.setDownloadListener { url, ua, disposition, mime, _ -> download(url, ua, disposition, mime) }
        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null)
            web.loadUrl(intentUrl(intent) ?: prefs.lastUrl ?: prefs.home)
        applyFullscreen()
    }

    /* ======================= layout ======================= */
    private fun buildUi() {
        window.setBackgroundDrawable(null)
        root = FrameLayout(this)
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BAR) }
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(BAR); setPadding(dp(4), dp(3), dp(4), dp(3))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        bar.addView(barButton("‹") { goBack() })
        address = EditText(this).apply {
            setSingleLine(); textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(0xFF8A8580.toInt())
            hint = "ابحث أو اكتب عنواناً"; imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI or android.text.InputType.TYPE_CLASS_TEXT
            setSelectAllOnFocus(true); textDirection = View.TEXT_DIRECTION_LTR
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFF30302E.toInt()); cornerRadius = dp(18).toFloat() }
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnEditorActionListener { _, id, ev ->
                if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { go(text.toString()); true } else false
            }
        }
        bar.addView(address, LinearLayout.LayoutParams(0, dp(38), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        bar.addView(barButton("⟳") { if (web.progress < 100) web.stopLoading() else web.reload() })
        bar.addView(barButton("⋮") { SettingsSheet(this).show() })
        column.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = android.content.res.ColorStateList.valueOf(ACCENT); visibility = View.GONE
        }
        column.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)))
        web = WebView(this)
        column.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // full screen: the bar is hidden and this small button opens the menu. Drag it anywhere (position is saved);
        // by default it sits at the left edge, half way down, where pages have nothing.
        floatingMenu = TextView(this).apply {
            text = "⋮"; textSize = 16f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); alpha = 0.5f
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xCC1F1E1D.toInt()); cornerRadius = dp(14).toFloat() }
            visibility = View.GONE
            var downX = 0f; var downY = 0f; var startL = 0; var startT = 0; var moved = false
            setOnTouchListener { v, e ->
                val lp = v.layoutParams as FrameLayout.LayoutParams
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startL = lp.leftMargin; startT = lp.topMargin; moved = false; v.alpha = 0.9f }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (Math.abs(e.rawX - downX) > dp(8) || Math.abs(e.rawY - downY) > dp(8)) moved = true
                        if (moved) {
                            lp.leftMargin = (startL + e.rawX - downX).toInt().coerceIn(0, root.width - v.width)
                            lp.topMargin = (startT + e.rawY - downY).toInt().coerceIn(0, root.height - v.height)
                            v.layoutParams = lp
                        }
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        v.alpha = 0.5f
                        if (moved) prefs.sp.edit().putFloat("fmx", lp.leftMargin.toFloat() / root.width).putFloat("fmy", lp.topMargin.toFloat() / root.height).apply()
                        else SettingsSheet(this@MainActivity).show()
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> v.alpha = 0.5f
                }
                true
            }
        }
        root.addView(floatingMenu, FrameLayout.LayoutParams(dp(28), dp(40), Gravity.TOP or Gravity.START))
        root.addOnLayoutChangeListener { _, _, _, r, bt, _, _, _, _ ->
            val lp = floatingMenu.layoutParams as FrameLayout.LayoutParams
            val x = (prefs.sp.getFloat("fmx", 0f) * r).toInt()
            val y = (prefs.sp.getFloat("fmy", 0.4f) * bt).toInt()
            if (lp.leftMargin != x || lp.topMargin != y) { lp.leftMargin = x; lp.topMargin = y; floatingMenu.layoutParams = lp }
        }
        setContentView(root)

        // edge to edge (forced from Android 15): keep the bar below the status bar and the page above the keyboard
        root.setOnApplyWindowInsetsListener { v, insets ->
            val full = prefs.fullscreen
            if (Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(if (full) 0 else sys.left, if (full) 0 else sys.top, if (full) 0 else sys.right,
                    maxOf(if (full) 0 else sys.bottom, ime.bottom))
                WindowInsets.CONSUMED
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, if (full) 0 else insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                @Suppress("DEPRECATION") insets.consumeSystemWindowInsets()
            }
        }
        // the page width follows the WebView's width: rotation, split screen, folding
        web.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) desktop.installScript(v as WebView) }
    }

    private fun barButton(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        val out = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)
        setBackgroundResource(out.resourceId)
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        setOnClickListener { onClick() }
    }

    /* ======================= WebView ======================= */
    @SuppressLint("SetJavaScriptEnabled")
    internal fun setupWebView(w: WebView) {
        w.setBackgroundColor(BG)
        w.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportMultipleWindows(true); javaScriptCanOpenWindowsAutomatically = true
            allowFileAccess = false; allowContentAccess = true
            @Suppress("DEPRECATION")
            layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
        }
        // pages must not learn that this is an embedded WebView (Google sign-in refuses those)
        @Suppress("DEPRECATION")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(w.settings, emptySet())
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING))
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(w.settings, false) // Claude has its own dark theme
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true) // sign-in and Cloudflare checks need them
        w.addJavascriptInterface(Bridge(this), "PCNative")
        desktop.apply(w)
        w.webViewClient = Client()
        w.webChromeClient = Chrome()
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
            val uri = req.url
            return when (uri.scheme?.lowercase()) {
                "http", "https", "about", "data", "blob", "javascript" -> false
                else -> { openOutside(view, uri.toString()); true } // intent:, mailto:, tel:, market:, ...
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            desktop.injectLate(view)
            if (view === web && !address.hasFocus()) address.setText(url)
        }

        /** Cloudflare answers its check page with "cf-mitigated: challenge": reload it without our page scripts. */
        override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, resp: android.webkit.WebResourceResponse) {
            val cf = resp.responseHeaders?.entries?.firstOrNull { it.key.equals("cf-mitigated", true) }?.value
            logError("HTTP ${resp.statusCode} ${req.method} ${req.url.host}${req.url.path}${if (cf != null) " cf-mitigated=$cf" else ""}${if (req.isForMainFrame) " [page]" else ""}")
            if (!req.isForMainFrame || view !== web) return
            val h = resp.responseHeaders?.entries?.firstOrNull { it.key.equals("cf-mitigated", true) }?.value
            if (h?.contains("challenge", true) == true && !desktop.safe) {
                desktop.safe = true
                runOnUiThread { desktop.installScript(view); view.reload() }
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (view === web && desktop.safe) {
                view.evaluateJavascript("!!window._cf_chl_opt") { stillChallenge ->
                    // passed: back to desktop emulation (at most twice, so a stubborn check never loops forever)
                    if (stillChallenge == "false" && desktop.safe && ++desktop.challengeRounds <= 2) {
                        desktop.safe = false; desktop.installScript(view); view.reload()
                    }
                }
            }
            desktop.injectLate(view)
            if (view === web) {
                if (!address.hasFocus()) address.setText(url)
                if (url.startsWith("http")) prefs.lastUrl = url
            }
        }

        override fun onReceivedError(view: WebView, req: WebResourceRequest, err: android.webkit.WebResourceError) {
            logError("ERR ${err.errorCode} ${err.description} ${req.url.host}${req.url.path}${if (req.isForMainFrame) " [page]" else ""}")
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            if (view !== web) { popup?.dismiss(); return true }
            Toast.makeText(this@MainActivity, "توقفت الصفحة، أعيد فتحها", Toast.LENGTH_SHORT).show()
            recreate()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, p: Int) {
            if (view !== web) return
            progress.progress = p; progress.visibility = if (p in 1..99) View.VISIBLE else View.GONE
        }

        override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = cb
            val i = params.createIntent().apply {
                if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                // no accept types: everything, as on a computer
                if (params.acceptTypes.all { it.isBlank() }) type = "*/*"
            }
            return try { startActivityForResult(Intent.createChooser(i, null), FILE_REQ); true }
            catch (e: ActivityNotFoundException) { fileCallback = null; false }
        }

        override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
            if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) logError("JS ${m.message()} (${m.sourceId().substringAfterLast('/')}:${m.lineNumber()})")
            return true
        }

        override fun onPermissionRequest(req: PermissionRequest) { runOnUiThread { askPermission(req) } }
        override fun onPermissionRequestCanceled(req: PermissionRequest) { if (pendingPermission === req) pendingPermission = null }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false // only windows the person opened (sign-in buttons), no pop-up ads
            openPopup(resultMsg); return true
        }
        override fun onCloseWindow(window: WebView) { popup?.dismiss() }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            customView?.let { onHideCustomView() }
            customView = view; customCallback = callback
            root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.setBackgroundColor(Color.BLACK)
            hideSystemBars(true)
        }
        override fun onHideCustomView() {
            customView?.let { root.removeView(it) }
            customView = null; customCallback?.onCustomViewHidden(); customCallback = null
            applyFullscreen()
        }
    }

    /* ---- sign-in windows (Google, Apple, ...) and window.open: a full-screen sheet with its own page ---- */
    private fun openPopup(resultMsg: Message) {
        popup?.dismiss()
        val pw = WebView(this)
        setupWebView(pw)
        val d = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BAR) }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(4), dp(4)); layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        val title = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f; setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END }
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(barButton("✕") { d.dismiss() })
        box.addView(top)
        box.addView(pw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        pw.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val s = req.url.scheme?.lowercase()
                if (s == "http" || s == "https" || s == "about") return false
                openOutside(view, req.url.toString()); return true
            }
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { title.text = url; desktop.injectLate(view) }
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { d.dismiss(); return true }
        }
        pw.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView) { d.dismiss() }
            override fun onPermissionRequest(req: PermissionRequest) { runOnUiThread { askPermission(req) } }
        }
        pw.setDownloadListener { url, ua, disposition, mime, _ -> download(url, ua, disposition, mime) }
        d.setContentView(box)
        d.setOnDismissListener { desktop.forget(pw); box.removeView(pw); pw.destroy(); if (popup === d) popup = null }
        d.show()
        popup = d
        (resultMsg.obj as WebView.WebViewTransport).webView = pw
        resultMsg.sendToTarget()
    }

    /* ---- microphone / camera: asked once per site, then Android's own permission ---- */
    private fun askPermission(req: PermissionRequest) {
        val wanted = req.resources.filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE || it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
        if (wanted.isEmpty()) { req.deny(); return }
        val origin = req.origin.toString()
        val key = origin + "|" + wanted.sorted().joinToString(",")
        val grant = {
            val android = wanted.map { if (it == PermissionRequest.RESOURCE_AUDIO_CAPTURE) Manifest.permission.RECORD_AUDIO else Manifest.permission.CAMERA }
                .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (android.isEmpty()) req.grant(wanted.toTypedArray())
            else { pendingPermission = req; requestPermissions(android.toTypedArray(), PERM_REQ) }
        }
        if (prefs.allowed(key)) { grant(); return }
        val what = wanted.joinToString(" و") { if (it == PermissionRequest.RESOURCE_AUDIO_CAPTURE) "الميكروفون" else "الكاميرا" }
        AlertDialog.Builder(this)
            .setMessage("${req.origin.host} يطلب $what")
            .setPositiveButton("سماح") { _, _ -> prefs.allow(key); grant() }
            .setNegativeButton("رفض") { _, _ -> req.deny() }
            .setOnCancelListener { req.deny() }
            .show()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        if (code != PERM_REQ) return
        val req = pendingPermission ?: return
        pendingPermission = null
        val ok = results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }
        if (ok) req.grant(req.resources.filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE || it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }.toTypedArray())
        else req.deny()
    }

    @Deprecated("plain Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != FILE_REQ) { @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data); return }
        val cb = fileCallback ?: return
        fileCallback = null
        if (resultCode != RESULT_OK || data == null) { cb.onReceiveValue(null); return }
        val clip = data.clipData
        val uris = if (clip != null && clip.itemCount > 0) Array(clip.itemCount) { clip.getItemAt(it).uri }
            else data.data?.let { arrayOf(it) }
        cb.onReceiveValue(uris)
    }

    /* ---- downloads: normal links go to Android's download manager (with the site's cookies), blob:/data: through pc.js ---- */
    private fun download(url: String, ua: String?, disposition: String?, mime: String?) {
        logError("DOWNLOAD ${url.take(60)} $mime")
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            val name = URLUtil.guessFileName(url, disposition, mime)
            web.evaluateJavascript("window.__pcSave&&__pcSave(${org.json.JSONObject.quote(url)},${org.json.JSONObject.quote(name)})", null)
            return
        }
        try {
            val name = URLUtil.guessFileName(url, disposition, mime)
            val r = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mime); addRequestHeader("User-Agent", ua ?: web.settings.userAgentString)
                CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
                setTitle(name)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(r)
            Toast.makeText(this, "جارٍ التنزيل: $name", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "تعذّر التنزيل", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openOutside(view: WebView, url: String) {
        try {
            val i = if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
                addCategory(Intent.CATEGORY_BROWSABLE); component = null; selector = null
            } else Intent(Intent.ACTION_VIEW, Uri.parse(url))
            try { startActivity(i) } catch (e: ActivityNotFoundException) {
                i.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("http") }?.let { view.loadUrl(it) }
            }
        } catch (e: Exception) { }
    }

    /* ======================= address bar, back, intents ======================= */
    private fun go(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val url = when {
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t) -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> "https://www.google.com/search?q=" + Uri.encode(t)
        }
        web.loadUrl(url); web.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(address.windowToken, 0)
    }

    private fun goBack() { if (web.canGoBack()) web.goBack() }

    @Deprecated("plain Activity API")
    override fun onBackPressed() {
        when {
            customView != null -> web.webChromeClient?.onHideCustomView()
            address.hasFocus() -> { address.clearFocus(); web.requestFocus() }
            web.canGoBack() -> web.goBack()
            else -> moveTaskToBack(true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intentUrl(intent)?.let { web.loadUrl(it) }
    }

    private fun intentUrl(i: Intent?): String? =
        i?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString?.takeIf { it.startsWith("http://") || it.startsWith("https://") }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }
    override fun onPause() { super.onPause(); CookieManager.getInstance().flush() }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        // the new width arrives with the next layout (listener above); this covers a scale change without width change
        web.post { desktop.installScript(web) }
    }

    override fun onDestroy() { popup?.dismiss(); web.destroy(); super.onDestroy() }

    /* ======================= settings that touch the window ======================= */
    fun applyOrientation() {
        requestedOrientation = when (prefs.orientation) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    fun applyFullscreen() {
        val full = prefs.fullscreen
        bar.visibility = if (full) View.GONE else View.VISIBLE
        floatingMenu.visibility = if (full) View.VISIBLE else View.GONE
        hideSystemBars(full)
        root.requestApplyInsets()
    }

    private fun hideSystemBars(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = window.insetsController ?: return
            if (hide) { c.hide(WindowInsets.Type.systemBars()); c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
            else c.show(WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (hide) (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE) else 0
        }
    }

    /** After a settings change: identity and scripts for the page (and the pop-up), reloading only when needed. */
    fun settingsChanged(reload: Boolean) {
        desktop.apply(web)
        if (reload) web.reload()
    }

    fun clearData() {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        web.clearCache(true); web.clearHistory()
        prefs.clearAllowed(); prefs.lastUrl = null
        web.loadUrl(prefs.home)
    }

    companion object {
        const val FILE_REQ = 1
        const val PERM_REQ = 2
        const val BAR = 0xFF1F1E1D.toInt()
        const val BG = 0xFF262624.toInt()
        const val ACCENT = 0xFFD97757.toInt()
    }
}
