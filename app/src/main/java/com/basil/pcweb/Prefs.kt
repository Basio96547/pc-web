package com.basil.pcweb

import android.content.Context
import android.content.SharedPreferences

/** Every setting of the app in one place (SharedPreferences "pcweb"). */
class Prefs(ctx: Context) {
    val sp: SharedPreferences = ctx.getSharedPreferences("pcweb", Context.MODE_PRIVATE)

    /** Desktop mode: Windows Chrome identity + desktop-width viewport. */
    var desktop: Boolean
        get() = sp.getBoolean("desktop", true)
        set(v) = sp.edit().putBoolean("desktop", v).apply()

    /** Full PC emulation on top of desktop mode: mouse media queries (hover / fine pointer), no touch points. */
    var pcEmulation: Boolean
        get() = sp.getBoolean("pc", true)
        set(v) = sp.edit().putBoolean("pc", v).apply()

    /** Also send a desktop User-Agent. Off by default: Cloudflare accepts the phone's own identity but loops on a changed one. */
    var desktopUa: Boolean
        get() = sp.getBoolean("dua", false)
        set(v) = sp.edit().putBoolean("dua", v).apply()

    /** false (default): Linux desktop identity like Chrome for Android's "desktop site"; true: Windows. */
    var windowsId: Boolean
        get() = sp.getBoolean("win", false)
        set(v) = sp.edit().putBoolean("win", v).apply()

    /**
     * Element size in percent of the phone's normal size, per orientation. The page width is screen width / this,
     * so 50% on a 384dp-wide phone gives a 768px desktop page (the smallest width where Claude shows its desktop layout).
     */
    var scalePortrait: Int
        get() = sp.getInt("scaleP", 50)
        set(v) = sp.edit().putInt("scaleP", v).apply()
    var scaleLandscape: Int
        get() = sp.getInt("scaleL", 75)
        set(v) = sp.edit().putInt("scaleL", v).apply()

    /** Text size on top of the layout (WebSettings.textZoom), for reading without changing the layout width. */
    var textZoom: Int
        get() = sp.getInt("textZoom", 100)
        set(v) = sp.edit().putInt("textZoom", v).apply()

    /** 0 = follow the phone, 1 = portrait, 2 = landscape */
    var orientation: Int
        get() = sp.getInt("orientation", 0)
        set(v) = sp.edit().putInt("orientation", v).apply()

    var fullscreen: Boolean
        get() = sp.getBoolean("fullscreen", false)
        set(v) = sp.edit().putBoolean("fullscreen", v).apply()

    var home: String
        get() = sp.getString("home", HOME) ?: HOME
        set(v) = sp.edit().putString("home", v).apply()

    var lastUrl: String?
        get() = sp.getString("last", null)
        set(v) = sp.edit().putString("last", v).apply()

    /** Sites allowed to use the microphone / camera ("origin|resource"). */
    fun allowed(key: String) = sp.getStringSet("allowed", emptySet())!!.contains(key)
    fun allow(key: String) = sp.edit().putStringSet("allowed", sp.getStringSet("allowed", emptySet())!! + key).apply()
    fun clearAllowed() = sp.edit().remove("allowed").apply()

    companion object {
        const val HOME = "https://claude.ai/new"
        val SCALES = intArrayOf(35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 90, 100)
        val TEXT_ZOOMS = intArrayOf(90, 100, 110, 120, 135, 150)
    }
}
