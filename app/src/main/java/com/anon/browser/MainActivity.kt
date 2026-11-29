package com.anon.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.net.URLEncoder

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var urlInput: EditText
    private lateinit var progressBar: ProgressBar
    private var lastDetectedMediaUrl: String? = null

    private val blockedDomains = setOf(
        "doubleclick.net", "google-analytics.com", "googletagmanager.com",
        "facebook.net", "connect.facebook.net", "adnxs.com", "criteo.com",
        "scorecardresearch.com", "hotjar.com", "mixpanel.com"
    )

    private val mediaExtensions = listOf(".mp4", ".webm", ".mkv", ".mp3", ".m4a", ".mov")

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        urlInput = findViewById(R.id.urlInput)
        progressBar = findViewById(R.id.progressBar)
        val btnDownload: Button = findViewById(R.id.btnDownload)
        val btnNuke: Button = findViewById(R.id.btnNuke)

        configureHardenedWebView()

        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                loadQuery(urlInput.text.toString())
                true
            } else false
        }

        btnDownload.setOnClickListener {
            detectAndDownloadMedia()
        }

        btnNuke.setOnClickListener {
            nukeAllData()
            Toast.makeText(this, "Session and traces wiped", Toast.LENGTH_SHORT).show()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    nukeAllData()
                    finish()
                }
            }
        })

        loadQuery("https://duckduckgo.com")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureHardenedWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(false)
        cookieManager.setAcceptThirdPartyCookies(webView, false)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            databaseEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            setGeolocationEnabled(false)
            allowFileAccess = false
            allowContentAccess = false
            saveFormData = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            mediaPlaybackRequiresUserGesture = false
            userAgentString = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            enqueueDownload(url, userAgent, contentDisposition, mimeType)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                val host = uri.host?.lowercase() ?: ""
                val fullUrl = uri.toString()

                if (blockedDomains.any { host == it || host.endsWith(".$it") }) {
                    return WebResourceResponse("text/plain", "utf-8", null)
                }

                if (mediaExtensions.any { fullUrl.lowercase().contains(it) } && !fullUrl.startsWith("blob:")) {
                    lastDetectedMediaUrl = fullUrl
                }

                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                lastDetectedMediaUrl = null
                progressBar.visibility = View.VISIBLE
                urlInput.setText(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar.visibility = View.GONE
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                callback?.invoke(origin, false, false)
            }
        }
    }

    private fun detectAndDownloadMedia() {
        webView.evaluateJavascript(
            "(function() { var v = document.querySelector('video'); return v ? (v.currentSrc || v.src) : ''; })();"
        ) { result ->
            val cleanUrl = result?.trim('"') ?: ""
            val candidate = when {
                cleanUrl.startsWith("http") -> cleanUrl
                lastDetectedMediaUrl != null -> lastDetectedMediaUrl!!
                else -> ""
            }

            if (candidate.isNotEmpty()) {
                enqueueDownload(candidate, webView.settings.userAgentString, null, "video/mp4")
            } else {
                Toast.makeText(
                    this,
                    "No direct downloadable media stream found on this page",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun enqueueDownload(
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?
    ) {
        if (url.startsWith("blob:")) {
            Toast.makeText(this, "Encrypted blob streams cannot be downloaded directly", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                addRequestHeader("User-Agent", userAgent)
                setTitle(fileName)
                setDescription("AnonBrowser Download")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(this, "Downloading: $fileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadQuery(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return

        val targetUrl = when {
            trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("http://") -> trimmed.replaceFirst("http://", "https://")
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://duckduckgo.com/?q=${URLEncoder.encode(trimmed, "UTF-8")}"
        }

        val headers = mapOf("DNT" to "1", "Sec-GPC" to "1")
        webView.loadUrl(targetUrl, headers)
    }

    private fun nukeAllData() {
        lastDetectedMediaUrl = null
        webView.stopLoading()
        webView.clearHistory()
        webView.clearCache(true)
        webView.clearFormData()
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        webView.loadUrl("about:blank")
        urlInput.setText("")
    }

    override fun onDestroy() {
        nukeAllData()
        webView.destroy()
        super.onDestroy()
    }
}
