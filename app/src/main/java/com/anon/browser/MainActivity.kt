package com.anon.browser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var urlInput: EditText
    private lateinit var progressBar: ProgressBar
    private var lastDetectedMediaUrl: String? = null
    private var isDesktopMode: Boolean = false

    // Historico apenas na memoria RAM (apagado ao limpar ou fechar o app)
    private val sessionHistory = mutableListOf<Pair<String, String>>()

    private val mobileUserAgent =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private val desktopUserAgent =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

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
        val btnHome: ImageButton = findViewById(R.id.btnHome)
        val btnWipe: Button = findViewById(R.id.btnWipe)
        val btnMenu: Button = findViewById(R.id.btnMenu)

        configureHardenedWebView()

        btnHome.setOnClickListener {
            loadQuery("https://duckduckgo.com")
        }

        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                loadQuery(urlInput.text.toString())
                true
            } else false
        }

        btnWipe.setOnClickListener {
            nukeAllData()
            Toast.makeText(this, "Sessão, cookies e histórico apagados", Toast.LENGTH_SHORT).show()
        }

        btnMenu.setOnClickListener { view ->
            showChromeMenu(view)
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

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val incomingUrl = intent?.dataString
        if (!incomingUrl.isNullOrBlank()) {
            loadQuery(incomingUrl)
        } else if (webView.url.isNullOrBlank()) {
            loadQuery("https://duckduckgo.com")
        }
    }

    private fun showChromeMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "Nova sessão anônima (Limpar)")
        popup.menu.add(0, 2, 1, "Avançar →")
        popup.menu.add(0, 3, 2, "Recarregar página")
        popup.menu.add(0, 4, 3, "Histórico da sessão (${sessionHistory.size})")
        popup.menu.add(0, 5, 4, "Baixar mídia da página")
        popup.menu.add(0, 6, 5, "Copiar link atual")
        val desktopItem = popup.menu.add(0, 7, 6, "Para computador")
        desktopItem.isCheckable = true
        desktopItem.isChecked = isDesktopMode
        popup.menu.add(0, 8, 7, "Sobre o Anon")

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    nukeAllData()
                    loadQuery("https://duckduckgo.com")
                    true
                }
                2 -> {
                    if (webView.canGoForward()) webView.goForward()
                    else Toast.makeText(this, "Nenhuma página para avançar", Toast.LENGTH_SHORT).show()
                    true
                }
                3 -> {
                    webView.reload()
                    true
                }
                4 -> {
                    showHistoryDialog()
                    true
                }
                5 -> {
                    detectAndDownloadMedia()
                    true
                }
                6 -> {
                    val current = webView.url ?: ""
                    if (current.isNotEmpty()) {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("URL", current))
                        Toast.makeText(this, "Link copiado", Toast.LENGTH_SHORT).show()
                    }
                    true
                }
                7 -> {
                    isDesktopMode = !isDesktopMode
                    webView.settings.userAgentString = if (isDesktopMode) desktopUserAgent else mobileUserAgent
                    webView.settings.useWideViewPort = isDesktopMode
                    webView.settings.loadWithOverviewMode = isDesktopMode
                    webView.reload()
                    true
                }
                8 -> {
                    AlertDialog.Builder(this)
                        .setTitle("Anon Browser v2.0")
                        .setMessage("Navegador anônimo sem persistência em disco.\n\nDesenvolvido por: SeuNome (@seuuser)\nTodo o histórico, cache e cookies existem apenas na RAM e são destruídos ao fechar.")
                        .setPositiveButton("OK", null)
                        .show()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showHistoryDialog() {
        if (sessionHistory.isEmpty()) {
            Toast.makeText(this, "Histórico da sessão vazio", Toast.LENGTH_SHORT).show()
            return
        }
        val items = sessionHistory.map { "${it.first}\n${it.second}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Histórico Volátil (Somente RAM)")
            .setItems(items) { _, which ->
                loadQuery(sessionHistory[which].second)
            }
            .setNeutralButton("Apagar Histórico") { _, _ ->
                sessionHistory.clear()
                webView.clearHistory()
                Toast.makeText(this, "Histórico apagado", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Fechar", null)
            .show()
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
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            userAgentString = mobileUserAgent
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
                if (!url.isNullOrBlank() && url != "about:blank") {
                    val title = view?.title?.takeIf { it.isNotBlank() } ?: url
                    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                    if (sessionHistory.firstOrNull()?.second != url) {
                        sessionHistory.add(0, Pair("[$time] $title", url))
                    }
                }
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
                    "Nenhuma mídia direta encontrada nesta página",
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
            Toast.makeText(this, "Streams blob criptografados não podem ser baixados diretamente", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                addRequestHeader("User-Agent", userAgent)
                setTitle(fileName)
                setDescription("Download Anon")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(this, "Baixando: $fileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Falha no download: ${e.message}", Toast.LENGTH_SHORT).show()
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
        sessionHistory.clear()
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
