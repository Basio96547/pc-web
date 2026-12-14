package com.basil.pcweb

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.widget.Toast
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * "PCNative" in page JavaScript (assets/pc.js): clipboard and saving blob: / data: files to Downloads.
 * Runs on WebView's bridge thread. Every saved file is announced with a toast, so no page can save files silently.
 */
class Bridge(private val a: MainActivity) {
    private class Job(val uri: Uri, val name: String, val out: OutputStream, var bytes: Long = 0)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val ids = AtomicInteger()

    @JavascriptInterface
    fun copy(text: String) {
        a.runOnUiThread {
            val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("text", text))
        }
    }

    @JavascriptInterface
    fun toast(msg: String) { a.runOnUiThread { Toast.makeText(a, msg.take(200), Toast.LENGTH_SHORT).show() } }

    @JavascriptInterface
    fun begin(name: String, mime: String): String {
        val type = mime.substringBefore(';').trim().ifEmpty { "application/octet-stream" }
        val file = fileName(name, type)
        return try {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file)
                put(MediaStore.Downloads.MIME_TYPE, type)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = a.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return ""
            val out = a.contentResolver.openOutputStream(uri) ?: return ""
            val id = "f" + ids.incrementAndGet()
            jobs[id] = Job(uri, file, out)
            id
        } catch (e: Exception) { toast("تعذّر حفظ الملف"); "" }
    }

    @JavascriptInterface
    fun chunk(id: String, b64: String) {
        val j = jobs[id] ?: return
        try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            j.out.write(bytes); j.bytes += bytes.size
        } catch (e: Exception) { fail(id) }
    }

    @JavascriptInterface
    fun end(id: String) {
        val j = jobs.remove(id) ?: return
        try {
            j.out.close()
            a.contentResolver.update(j.uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            toast("حُفظ في التنزيلات: ${j.name}")
        } catch (e: Exception) { toast("تعذّر حفظ الملف") }
    }

    @JavascriptInterface
    fun fail(id: String) {
        val j = jobs.remove(id) ?: return
        try { j.out.close() } catch (e: Exception) { }
        try { a.contentResolver.delete(j.uri, null, null) } catch (e: Exception) { }
        toast("تعذّر حفظ الملف")
    }

    private fun fileName(name: String, mime: String): String {
        var n = name.substringAfterLast('/').replace(Regex("[\\\\:*?\"<>|\\u0000-\\u001f]"), "_").trim().take(120)
        if (n.isEmpty()) n = "download"
        if (!n.contains('.')) MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { n += ".$it" }
        return n
    }
}
