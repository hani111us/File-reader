package com.hanimahmoud.filereader

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var web: WebView
    private var pageReady = false
    private var lastSaved: Uri? = null

    @Volatile private var pendingName: String? = null
    @Volatile private var pendingData: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(Color.TRANSPARENT)
        setContentView(web)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            builtInZoomControls = false
            textZoom = 100
        }
        web.addJavascriptInterface(Bridge(), "AndroidApp")

        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
                deliverPending()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.scheme == "http" || u.scheme == "https") {
                    try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) { }
                    return true
                }
                return false
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                // We read the file ourselves so the name and type always come through.
                callback.onReceiveValue(null)
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                return try {
                    startActivityForResult(pick, PICK_FILE)
                    true
                } catch (e: Exception) {
                    toast("مفيش برنامج لاختيار الملفات")
                    true
                }
            }
        }

        handleIntent(intent)
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FILE && resultCode == RESULT_OK) {
            data?.data?.let { loadUri(it, null) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val js = """
            (function(){
              var o=document.querySelectorAll('.open');
              if(o.length){o.forEach(function(e){e.classList.remove('open')});return 1}
              if(document.body.classList.contains('on')){document.getElementById('another').click();return 1}
              return 0})()
        """.trimIndent()
        web.evaluateJavascript(js) { r ->
            if (r != "1") finish()
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { loadUri(it, intent.type) }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (stream != null) {
                    loadUri(stream, intent.type)
                } else {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                    if (!text.isNullOrEmpty()) {
                        pendingName = "نص.txt"
                        pendingData = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                        deliverPending()
                    }
                }
            }
        }
    }

    private fun loadUri(uri: Uri, mime: String?) {
        Thread {
            try {
                var name: String? = null
                try {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) name = c.getString(0)
                    }
                } catch (_: Exception) { }
                if (name.isNullOrBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "ملف"
                val type = mime ?: contentResolver.getType(uri)
                var finalName = name!!
                if (!finalName.contains('.')) finalName += extFor(type)
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                pendingName = finalName
                pendingData = Base64.encodeToString(bytes, Base64.NO_WRAP)
                runOnUiThread { deliverPending() }
            } catch (e: Exception) {
                runOnUiThread { toast("مقدرتش أفتح الملف ده") }
            }
        }.start()
    }

    private fun deliverPending() {
        if (pageReady && pendingData != null) {
            web.evaluateJavascript("window.fromAndroid&&window.fromAndroid()", null)
        }
    }

    private fun extFor(type: String?): String = when (type) {
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> ".docx"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> ".xlsx"
        "application/vnd.ms-excel" -> ".xls"
        "application/vnd.ms-excel.sheet.macroEnabled.12" -> ".xlsm"
        "application/vnd.oasis.opendocument.spreadsheet" -> ".ods"
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> ".pptx"
        "application/vnd.openxmlformats-officedocument.presentationml.slideshow" -> ".ppsx"
        "text/csv", "text/comma-separated-values" -> ".csv"
        "application/json" -> ".json"
        else -> ".txt"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    inner class Bridge {
        @JavascriptInterface
        fun takeName(): String = pendingName ?: ""

        @JavascriptInterface
        fun takeData(): String {
            val d = pendingData ?: ""
            pendingData = null
            pendingName = null
            return d
        }

        @JavascriptInterface
        fun copy(text: String) {
            runOnUiThread {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("text", text))
            }
        }

        @JavascriptInterface
        fun print(title: String) {
            runOnUiThread {
                val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
                pm.print(title, web.createPrintDocumentAdapter(title), PrintAttributes.Builder().build())
            }
        }

        @JavascriptInterface
        fun saveFile(name: String, b64: String, mime: String): Boolean {
            return try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                lastSaved = uri
                true
            } catch (e: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun openSaved(mime: String) {
            runOnUiThread {
                val u = lastSaved ?: return@runOnUiThread
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(u, mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                } catch (e: Exception) {
                    toast("مفيش برنامج على الموبايل يفتح الملف ده")
                }
            }
        }
    }

    companion object {
        private const val PICK_FILE = 41
    }
}
