package com.basil.pcweb

import android.content.res.Configuration
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Desktop mode for one app: the site sees Chrome on a Windows PC, and gets a desktop-width page that is drawn as large
 * as the chosen element size allows (the "everything is tiny" fix).
 *
 * Why pages get tiny: a desktop layout is W CSS px wide and the phone is only ~384dp wide (Galaxy S25 Ultra at its default
 * screen zoom), so everything is drawn at 384 / W. Chrome's "desktop site" uses W = 980 (39%). Here W = screen dp / scale:
 * 50% portrait gives 768px (Claude's sidebar layout still fits), 75% landscape gives ~1110px, both adjustable.
 */
class Desktop(private val a: MainActivity) {
    private val js: String by lazy { a.assets.open("pc.js").bufferedReader().use { it.readText() } }
    private val scripts = WeakHashMap<WebView, ScriptHandler>()
    private val lastCfg = WeakHashMap<WebView, String>()
    private var mobileUa: String? = null
    private var mobileMeta: UserAgentMetadata? = null

    /** true while a Cloudflare check is on screen: same identity (its clearance cookie is tied to it), but no page scripts. */
    @Volatile var safe = false
    var challengeRounds = 0

    data class Viewport(val width: Int, val scale: Double, val percent: Int)

    /** Page width for [w] at the current orientation and element size. */
    fun viewport(w: WebView?): Viewport {
        val res = a.resources
        val density = res.displayMetrics.density
        val dp = if (w != null && w.width > 0) w.width / density else res.configuration.screenWidthDp.toFloat()
        val landscape = res.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val pct = (if (landscape) a.prefs.scaleLandscape else a.prefs.scalePortrait).coerceIn(20, 100)
        val width = (dp * 100f / pct).roundToInt().coerceAtLeast(320)
        return Viewport(width, dp.toDouble() / width, pct)
    }

    private fun config(w: WebView): String {
        val vp = viewport(w)
        return JSONObject().put("desk", a.prefs.desktop && !safe).put("pc", a.prefs.pcEmulation).put("plat", if (!a.prefs.desktopUa) "" else if (a.prefs.windowsId) "Win32" else "Linux x86_64")
            .put("w", vp.width).put("s", vp.scale).toString()
    }

    /** Identity, zoom settings and the document-start script for [w]; call once per WebView and after settings change. */
    fun apply(w: WebView) {
        val s = w.settings
        if (mobileUa == null) {
            // the phone's own Chrome identity, without the WebView marker ("; wv") that some sign-in pages refuse
            mobileUa = s.userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA))
                mobileMeta = try { WebSettingsCompat.getUserAgentMetadata(s) } catch (e: Exception) { null }
        }
        val desk = a.prefs.desktop
        val mobile = mobileUa!!
        val spoof = desk && a.prefs.desktopUa
        val ua = if (spoof) desktopUa(mobile) else mobile
        val platform = if (a.prefs.windowsId) "Windows" else "Linux"
        if (s.userAgentString != ua) {
            s.userAgentString = ua
            // Sec-CH-UA-Mobile / Sec-CH-UA-Platform and navigator.userAgentData must agree with the string
            val meta = mobileMeta
            if (meta != null && WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                try {
                    // WebView announces itself as the brand "Android WebView" (Google sign-in refuses it): say Google Chrome
                    val major = Regex("Chrome/(\\d+)").find(mobile)?.groupValues?.get(1) ?: "131"
                    fun brand(n: String, v: String) = UserAgentMetadata.BrandVersion.Builder().setBrand(n).setMajorVersion(v).setFullVersion("$v.0.0.0").build()
                    val brands = listOf(brand("Not.A/Brand", "99"), brand("Chromium", major), brand("Google Chrome", major))
                    val b = UserAgentMetadata.Builder(meta).setBrandVersionList(brands).setFullVersion("$major.0.0.0")
                    WebSettingsCompat.setUserAgentMetadata(s, if (!spoof) b.build() else
                        b.setMobile(false).setPlatform(platform).setPlatformVersion(if (a.prefs.windowsId) "15.0.0" else "").setModel("").build())
                } catch (e: Exception) { }
            }
        }
        s.useWideViewPort = true
        s.loadWithOverviewMode = desk
        s.setSupportZoom(true); s.builtInZoomControls = true; s.displayZoomControls = false
        s.textZoom = a.prefs.textZoom
        installScript(w)
    }

    /** (Re)installs the document-start script when its settings changed, and updates the open page without a reload. */
    fun installScript(w: WebView) {
        val cfg = config(w)
        if (lastCfg[w] == cfg && scripts[w] != null) return
        lastCfg[w] = cfg
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            scripts.remove(w)?.remove()
            scripts[w] = WebViewCompat.addDocumentStartJavaScript(w, "window.__PCCFG=$cfg;\n$js", setOf("*"))
        }
        val vp = viewport(w)
        if (a.prefs.desktop && !safe) w.evaluateJavascript("window.__pcSet&&__pcSet({w:${vp.width},s:${vp.scale}})", null)
    }

    /** Old WebView without document-start scripts: injected as early as the page lets us. */
    fun injectLate(w: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        w.evaluateJavascript("window.__PCCFG=${config(w)};\n$js", null)
    }

    fun forget(w: WebView) { scripts.remove(w)?.remove(); lastCfg.remove(w) }

    private fun desktopUa(mobile: String): String {
        val major = Regex("Chrome/(\\d+)").find(mobile)?.groupValues?.get(1) ?: "131"
        // the reduced user agent desktop Chrome sends today; Linux is what Chrome for Android sends in "desktop site" mode
        // (Cloudflare accepts it far more often than Windows from a phone's network and graphics stack)
        val os = if (a.prefs.windowsId) "Windows NT 10.0; Win64; x64" else "X11; Linux x86_64"
        return "Mozilla/5.0 ($os) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
    }
}
