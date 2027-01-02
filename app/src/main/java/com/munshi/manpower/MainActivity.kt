package com.munshi.manpower

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private val fileExecutor = Executors.newSingleThreadExecutor()
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null

    private val openFilePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        fileChooserCallback?.onReceiveValue(uri?.let { arrayOf(it) })
        fileChooserCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = true
        webView.settings.allowContentAccess = true
        webView.addJavascriptInterface(DownloadBridge(), "AndroidDownload")
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.scheme == "file" || uri.scheme == "about") return false
                return openExternalUri(uri)
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                this@MainActivity.fileChooserCallback?.onReceiveValue(null)
                this@MainActivity.fileChooserCallback = filePathCallback
                return try {
                    openFilePicker.launch(arrayOf("*/*"))
                    true
                } catch (error: Exception) {
                    this@MainActivity.fileChooserCallback = null
                    filePathCallback.onReceiveValue(null)
                    showToast("Could not open file picker: ${error.message}")
                    false
                }
            }
        }
        webView.loadUrl("file:///android_asset/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })
    }

    private fun openExternalUri(uri: Uri): Boolean {
        val intent = when (uri.scheme) {
            "tel" -> Intent(Intent.ACTION_DIAL, uri)
            "mailto" -> Intent(Intent.ACTION_SENDTO, uri)
            "http", "https" -> Intent(Intent.ACTION_VIEW, uri)
            else -> return false
        }
        return try {
            startActivity(intent)
            true
        } catch (error: Exception) {
            showToast("Could not open link: ${error.message}")
            true
        }
    }

    inner class DownloadBridge {
        @JavascriptInterface
        fun getLegacyEntries(): String =
            getSharedPreferences("munshi_manpower_prefs", MODE_PRIVATE)
                .getString("entries_json", "[]") ?: "[]"

        @JavascriptInterface
        fun saveFile(filename: String, mimeType: String, encodedBytes: String): Boolean {
            val safeName = filename.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(120)
            if (safeName.isBlank() || encodedBytes.length > 40_000_000) {
                showToast("Export file is invalid or too large")
                return false
            }
            val bytes = try {
                Base64.decode(encodedBytes, Base64.DEFAULT)
            } catch (error: IllegalArgumentException) {
                showToast("Could not decode exported file")
                return false
            }

            fileExecutor.execute {
                try {
                    val savedTo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        saveToDownloads(safeName, mimeType, bytes)
                    } else {
                        saveToAppDownloads(safeName, bytes)
                    }
                    showToast("Saved $safeName${if (savedTo) " to Downloads" else ""}")
                } catch (error: Exception) {
                    Log.e("MunshiManpower", "Export failed", error)
                    showToast("Export failed: ${error.message}")
                }
            }
            return true
        }
    }

    private fun saveToDownloads(filename: String, mimeType: String, bytes: ByteArray): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, filename)
            put(MediaStore.Downloads.MIME_TYPE, mimeType.substringBefore(';'))
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Munshi Manpower")
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create file in Downloads")
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Could not write exported file")
        } catch (error: Exception) {
            contentResolver.delete(uri, null, null)
            throw error
        }
        return true
    }

    private fun saveToAppDownloads(filename: String, bytes: ByteArray): Boolean {
        val directory = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: filesDir.resolve("Downloads")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Could not create Downloads folder")
        }
        File(directory, filename).writeBytes(bytes)
        return false
    }

    private fun showToast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }

    override fun onDestroy() {
        webView.removeJavascriptInterface("AndroidDownload")
        webView.destroy()
        fileExecutor.shutdown()
        super.onDestroy()
    }
}
