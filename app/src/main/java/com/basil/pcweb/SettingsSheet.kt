package com.basil.pcweb

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** The ⋮ menu: home, desktop mode, element size per orientation, text size, rotation, full screen, clear data. */
class SettingsSheet(private val a: MainActivity) {
    private val p = a.prefs
    private lateinit var dialog: AlertDialog
    private var needsReload = false

    fun show() {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), a.dp(8), a.dp(20), a.dp(8)) }

        col.addView(action("الصفحة الرئيسية (Claude)") { a.web.loadUrl(p.home); dialog.dismiss() })
        col.addView(action("نسخ رابط الصفحة") {
            a.web.url?.let { Bridge(a).copy(it) }; dialog.dismiss()
        })

        col.addView(action("التنزيلات") {
            try { a.startActivity(android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (e: Exception) { Bridge(a).toast("تعذّر فتح التنزيلات") }
            dialog.dismiss()
        })
        col.addView(action("فتح الصفحة في كروم") {
            val u = a.web.url
            if (u != null) {
                val i = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)).setPackage("com.android.chrome")
                try { a.startActivity(i) } catch (e: Exception) {
                    try { a.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) } catch (e2: Exception) { }
                }
            }
            dialog.dismiss()
        })

        col.addView(header("وضع الكمبيوتر"))
        col.addView(switch("وضع سطح المكتب", "الموقع يرى كروم على ويندوز بعرض شاشة كمبيوتر", p.desktop) { p.desktop = it; needsReload = true })
        col.addView(switch("محاكاة الماوس الكاملة", "قوائم التمرير (hover) وواجهة الماوس بدل واجهة اللمس", p.pcEmulation) { p.pcEmulation = it; needsReload = true })

        col.addView(switch("User-Agent كمبيوتر", "مطفأ (الأفضل): الاتصال بهوية الجوال والشكل المكتبي من عرض الصفحة. التشغيل قد يعيد تحقق Cloudflare", p.desktopUa) { p.desktopUa = it; needsReload = true })
        col.addView(switch("هوية ويندوز", "مطفأ = لينكس مثل «نسخة الكمبيوتر» في كروم (أنسب عند تحقق Cloudflare)", p.windowsId) { p.windowsId = it; needsReload = true })

        col.addView(header("حجم العناصر"))
        col.addView(note("عرض الصفحة = عرض الشاشة ÷ الحجم. حجم أكبر = عناصر أكبر وصفحة أضيق. Claude يحتاج عرض 768 على الأقل ليُظهر الشريط الجانبي."))
        col.addView(choice("الوضع العمودي", Prefs.SCALES.map { scaleLabel(it, false) }, Prefs.SCALES.indexOf(p.scalePortrait)) {
            p.scalePortrait = Prefs.SCALES[it]
        })
        col.addView(choice("الوضع الأفقي", Prefs.SCALES.map { scaleLabel(it, true) }, Prefs.SCALES.indexOf(p.scaleLandscape)) {
            p.scaleLandscape = Prefs.SCALES[it]
        })
        col.addView(choice("حجم النص", Prefs.TEXT_ZOOMS.map { "$it%" }, Prefs.TEXT_ZOOMS.indexOf(p.textZoom)) {
            p.textZoom = Prefs.TEXT_ZOOMS[it]
        })

        col.addView(header("الشاشة"))
        col.addView(choice("اتجاه الشاشة", listOf("حسب الجوال", "عمودي دائماً", "أفقي دائماً"), p.orientation) {
            p.orientation = it; a.applyOrientation()
        })
        col.addView(switch("ملء الشاشة", "إخفاء شريط العنوان وأشرطة النظام (زر ⋮ صغير يبقى في الزاوية)", p.fullscreen) {
            p.fullscreen = it; a.applyFullscreen()
        })

        col.addView(header("البيانات"))
        col.addView(action("سجل الأخطاء (للتشخيص)") {
            val text = synchronized(a.errors) { a.errors.joinToString("\n") }.ifEmpty { "لا أخطاء" } +
                "\n\nUA: " + a.web.settings.userAgentString + "\nصفحة: " + a.web.url + "\nحماية Cloudflare: " + a.desktop.safe
            AlertDialog.Builder(a).setMessage(text).setPositiveButton("نسخ") { _, _ -> Bridge(a).copy(text) }.setNegativeButton("إغلاق", null).show()
        })
        col.addView(action("مسح بيانات التصفح (يخرجك من الحسابات)") {
            AlertDialog.Builder(a).setMessage("مسح الكوكيز والتخزين وسجل الصفحات؟ ستحتاج لتسجيل الدخول مجدداً.")
                .setPositiveButton("مسح") { _, _ -> dialog.dismiss(); a.clearData() }
                .setNegativeButton("إلغاء", null).show()
        })

        dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(col) })
            .setPositiveButton("تم", null).create()
        dialog.setOnDismissListener { a.settingsChanged(needsReload) }
        dialog.show()
    }

    /** "50% · عرض 768" for the current screen (landscape width computed from the screen's long side). */
    private fun scaleLabel(pct: Int, landscape: Boolean): String {
        val c = a.resources.configuration
        val isLand = c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val dp = if (landscape == isLand) c.screenWidthDp else c.screenHeightDp
        return "$pct% · عرض ${Math.round(dp * 100f / pct)}"
    }

    private fun header(t: String) = TextView(a).apply {
        text = t; textSize = 13f; setTextColor(MainActivity.ACCENT); setPadding(0, a.dp(16), 0, a.dp(4))
    }

    private fun note(t: String) = TextView(a).apply { text = t; textSize = 12f; alpha = 0.7f; setPadding(0, 0, 0, a.dp(6)) }

    private fun action(t: String, onClick: () -> Unit) = TextView(a).apply {
        text = t; textSize = 15f; setPadding(0, a.dp(12), 0, a.dp(12))
        setOnClickListener { onClick() }
    }

    private fun switch(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, a.dp(6), 0, a.dp(6)) }
        val texts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(a).apply { text = title; textSize = 15f })
        texts.addView(TextView(a).apply { text = sub; textSize = 12f; alpha = 0.7f })
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(a).apply { isChecked = on; setOnCheckedChangeListener { _, v -> onChange(v) } }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun choice(title: String, labels: List<String>, index: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(0, a.dp(8), 0, a.dp(8)) }
        row.addView(TextView(a).apply { text = title; textSize = 15f })
        val value = TextView(a).apply { text = labels.getOrElse(index) { "" }; textSize = 13f; setTextColor(MainActivity.ACCENT) }
        row.addView(value)
        var current = index
        row.setOnClickListener {
            AlertDialog.Builder(a).setTitle(title).setSingleChoiceItems(labels.toTypedArray(), current) { d, i ->
                current = i; value.text = labels[i]; onPick(i); d.dismiss()
            }.show()
        }
        return row
    }
}
