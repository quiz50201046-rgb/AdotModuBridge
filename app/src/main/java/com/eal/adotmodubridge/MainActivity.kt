package com.eal.adotmodubridge

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/**
 * 에이닷올 DroidPod — https://all.adot.ai/modu/home 전용 WebView 브리지 앱.
 *
 * DroidPod(접근성 자동화)가 페이지 구조 변화와 관계없이 조작할 수 있도록
 *  1) 고정 resource-id + 한글 contentDescription 을 가진 네이티브 컨트롤 바(상단/하단)를 두고
 *  2) 페이지 로드 후 a11y_inject.js 를 주입해 누락된 aria-label/role/tabindex 를 보강하며
 *  3) 하단 input_prompt 에 적은 질문을 페이지 입력창(textarea 등)에 주입·전송하고
 *  4) 마지막 AI 응답을 추출해 클립보드 복사 + txt_last_reply 접힘 영역에 표시한다.
 *
 * 딥링크: adotmodu://open?url=https://all.adot.ai/modu/home&prompt=...&send=1
 *  - url 은 adot.ai 계열 도메인(https)만 허용한다(오픈 리다이렉트 방지).
 *  - prompt 가 있고 send=1 이면 페이지 준비 후 자동 주입·전송을 시도한다.
 *    실패하면 input_prompt 에 질문을 채워 둔 채 txt_status 에 오류를 표시한다.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var popupContainer: LinearLayout
    private lateinit var popupHolder: FrameLayout
    private lateinit var btnPopupClose: Button

    private lateinit var txtStatus: TextView
    private lateinit var btnHome: Button
    private lateinit var btnBack: Button
    private lateinit var btnReload: Button
    private lateinit var btnKeepScreen: Button
    private lateinit var btnOpenExternal: Button

    private lateinit var inputPrompt: EditText
    private lateinit var btnSend: Button
    private lateinit var btnReadReply: Button

    private lateinit var replyPanel: LinearLayout
    private lateinit var replyScroll: ScrollView
    private lateinit var txtLastReply: TextView
    private lateinit var btnReplyCopy: Button
    private lateinit var btnReplyClose: Button

    private lateinit var prefs: SharedPreferences

    private var popupWebView: WebView? = null
    private var pageReady = false
    private var keepScreenOn = true
    private var googleDialogShowing = false

    private var pendingPrompt: String? = null
    private var pendingAutoSend = false
    private var pendingConsumed = true

    private var lastResponseText: String = ""
    private var currentStatus: String = ""

    private val bridgeJs: String by lazy {
        try {
            assets.open("a11y_inject.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            ""
        }
    }

    // ------------------------------------------------------------------
    // 생명주기
    // ------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN, true)

        bindViews()
        setupWebView()
        setupListeners()
        setupBackHandler()
        applyKeepScreen(keepScreenOn)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        try {
            webView.onResume()
            webView.resumeTimers()
        } catch (e: Exception) {
            // 무시
        }
        CookieManager.getInstance().flush()
        applyKeepScreen(keepScreenOn)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        try {
            webView.onPause()
        } catch (e: Exception) {
            // 무시
        }
        super.onPause()
    }

    override fun onStop() {
        CookieManager.getInstance().flush()
        super.onStop()
    }

    override fun onDestroy() {
        CookieManager.getInstance().flush()
        closePopup()
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.removeJavascriptInterface(JS_BRIDGE_NAME)
            webView.webViewClient = WebViewClient()
            webContainer.removeView(webView)
            webView.destroy()
        } catch (e: Exception) {
            // 무시
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // 뷰 바인딩 / 리스너
    // ------------------------------------------------------------------

    private fun bindViews() {
        webContainer = findViewById(R.id.web_container)
        webView = findViewById(R.id.webView)
        popupContainer = findViewById(R.id.popup_container)
        popupHolder = findViewById(R.id.popup_holder)
        btnPopupClose = findViewById(R.id.btn_popup_close)

        txtStatus = findViewById(R.id.txt_status)
        btnHome = findViewById(R.id.btn_home)
        btnBack = findViewById(R.id.btn_back)
        btnReload = findViewById(R.id.btn_reload)
        btnKeepScreen = findViewById(R.id.btn_keep_screen)
        btnOpenExternal = findViewById(R.id.btn_open_external)

        inputPrompt = findViewById(R.id.input_prompt)
        btnSend = findViewById(R.id.btn_send)
        btnReadReply = findViewById(R.id.btn_read_reply)

        replyPanel = findViewById(R.id.reply_panel)
        replyScroll = findViewById(R.id.reply_scroll)
        txtLastReply = findViewById(R.id.txt_last_reply)
        btnReplyCopy = findViewById(R.id.btn_reply_copy)
        btnReplyClose = findViewById(R.id.btn_reply_close)
    }

    private fun setupListeners() {
        btnHome.setOnClickListener { loadUrl(HOME_URL) }

        btnBack.setOnClickListener {
            if (webView.canGoBack()) {
                webView.goBack()
            } else {
                setStatus(getString(R.string.status_first_page))
            }
        }

        btnReload.setOnClickListener {
            pageReady = false
            setStatus(getString(R.string.status_loading))
            webView.reload()
        }

        btnKeepScreen.setOnClickListener {
            applyKeepScreen(!keepScreenOn)
            prefs.edit().putBoolean(KEY_KEEP_SCREEN, keepScreenOn).apply()
        }

        btnOpenExternal.setOnClickListener { openInExternalBrowser() }

        btnSend.setOnClickListener { onSendClicked() }
        btnReadReply.setOnClickListener { onReadReplyClicked() }

        btnReplyCopy.setOnClickListener {
            val text = txtLastReply.text?.toString().orEmpty()
            if (text.isNotEmpty()) {
                copyToClipboard(text)
                setStatus(getString(R.string.status_copied))
            }
        }

        btnReplyClose.setOnClickListener { replyPanel.visibility = View.GONE }

        btnPopupClose.setOnClickListener { closePopup() }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (popupContainer.visibility == View.VISIBLE) {
                    closePopup()
                    return
                }
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    // ------------------------------------------------------------------
    // WebView 설정
    // ------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.loadsImagesAutomatically = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = false
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT

        // WebView 표식('; wv')을 제거해 일반 모바일 Chrome UA 형태로 보정
        val ua = settings.userAgentString ?: ""
        if (ua.contains("; wv")) {
            settings.userAgentString = ua.replace("; wv", "")
        }

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(Bridge(), JS_BRIDGE_NAME)
        webView.webViewClient = AdotWebViewClient(isPopup = false)
        webView.webChromeClient = AdotChromeClient()
        webView.setBackgroundColor(getColor(R.color.white))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createPopupWebView(): WebView {
        closePopup()
        val popup = WebView(this)
        popup.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        val settings = popup.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportMultipleWindows(false)
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = false
        val ua = settings.userAgentString ?: ""
        if (ua.contains("; wv")) {
            settings.userAgentString = ua.replace("; wv", "")
        }

        CookieManager.getInstance().setAcceptThirdPartyCookies(popup, true)
        popup.addJavascriptInterface(Bridge(), JS_BRIDGE_NAME)
        popup.webViewClient = AdotWebViewClient(isPopup = true)
        popup.webChromeClient = WebChromeClient()
        popup.setBackgroundColor(getColor(R.color.white))

        popupWebView = popup
        popupHolder.removeAllViews()
        popupHolder.addView(popup)
        popupContainer.visibility = View.VISIBLE
        return popup
    }

    private fun closePopup() {
        val popup = popupWebView
        popupWebView = null
        try {
            if (popup != null) {
                popupHolder.removeView(popup)
                popup.stopLoading()
                popup.loadUrl("about:blank")
                popup.removeJavascriptInterface(JS_BRIDGE_NAME)
                popup.webViewClient = WebViewClient()
                popup.webChromeClient = WebChromeClient()
                popup.destroy()
            }
        } catch (e: Exception) {
            // 무시
        }
        try {
            popupHolder.removeAllViews()
        } catch (e: Exception) {
            // 무시
        }
        popupContainer.visibility = View.GONE
    }

    // ------------------------------------------------------------------
    // 페이지 로드 / JS 주입
    // ------------------------------------------------------------------

    private fun loadUrl(url: String) {
        pageReady = false
        setStatus(getString(R.string.status_loading))
        webView.loadUrl(url)
    }

    private fun injectBridge(view: WebView, silent: Boolean) {
        if (bridgeJs.isEmpty()) return
        val prefix = if (silent) "window.__adotModuSilent = true;\n" else "window.__adotModuSilent = false;\n"
        view.evaluateJavascript(prefix + bridgeJs, null)
    }

    private fun onPageReadyFromJs(url: String?) {
        pageReady = true
        if (currentStatus.isEmpty() || currentStatus.startsWith(getString(R.string.status_loading))) {
            setStatus(getString(R.string.status_ready))
        }
        consumePendingPrompt()
    }

    // ------------------------------------------------------------------
    // 딥링크 (adotmodu://open?url=...&prompt=...&send=1)
    // ------------------------------------------------------------------

    private fun handleIntent(intent: Intent?) {
        if (intent == null) {
            loadUrl(HOME_URL)
            return
        }
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data != null) {
            val scheme = data.scheme?.lowercase(Locale.ROOT) ?: ""
            when {
                scheme == SCHEME -> applyDeepLink(data)
                scheme == "https" || scheme == "http" -> {
                    val safe = sanitizeAdotUrl(data.toString())
                    if (safe != null) loadUrl(safe) else {
                        setStatus(errorText(getString(R.string.err_url)))
                        loadUrl(HOME_URL)
                    }
                }
                else -> loadUrl(HOME_URL)
            }
        } else {
            loadUrl(HOME_URL)
        }
    }

    private fun applyDeepLink(uri: Uri) {
        if (popupContainer.visibility == View.VISIBLE) closePopup()

        val rawUrl = uri.getQueryParameter("url")
        val rawPrompt = uri.getQueryParameter("prompt")
        val sendParam = uri.getQueryParameter("send")
        val autoSend = sendParam == "1" || sendParam.equals("true", ignoreCase = true)

        var target: String? = HOME_URL
        var urlRejected = false
        if (!rawUrl.isNullOrBlank()) {
            val safe = sanitizeAdotUrl(rawUrl)
            if (safe == null) {
                target = null
                urlRejected = true
            } else {
                target = safe
            }
        }

        val prompt: String? = if (rawPrompt.isNullOrBlank()) null else clampPrompt(rawPrompt)

        if (prompt != null) {
            pendingPrompt = prompt
            pendingAutoSend = autoSend
            pendingConsumed = false
            inputPrompt.setText(prompt)
            inputPrompt.setSelection(inputPrompt.text.length)
        }

        if (urlRejected) {
            setStatus(errorText(getString(R.string.err_url)))
            if (prompt != null && pageReady) consumePendingPrompt()
            return
        }

        val current = webView.url
        if (current == target && pageReady) {
            if (prompt != null) consumePendingPrompt()
        } else {
            loadUrl(target ?: HOME_URL)
        }
    }

    private fun sanitizeAdotUrl(raw: String): String? {
        return try {
            val uri = Uri.parse(raw.trim())
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: ""
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "https" && scheme != "http") return null
            val allowed = host == ROOT_DOMAIN || host.endsWith(".$ROOT_DOMAIN")
            if (!allowed) return null
            val normalized = if (scheme == "http") uri.buildUpon().scheme("https").build() else uri
            normalized.toString()
        } catch (e: Exception) {
            null
        }
    }

    private fun clampPrompt(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length > MAX_PROMPT_LENGTH) trimmed.substring(0, MAX_PROMPT_LENGTH) else trimmed
    }

    private fun consumePendingPrompt() {
        if (pendingConsumed) return
        pendingConsumed = true
        val prompt = pendingPrompt
        pendingPrompt = null
        if (prompt.isNullOrEmpty()) return

        inputPrompt.setText(prompt)
        inputPrompt.setSelection(inputPrompt.text.length)
        if (pendingAutoSend) {
            pendingAutoSend = false
            setStatus(getString(R.string.status_sending))
            callSendPrompt(prompt, retried = false)
        } else {
            setStatus(getString(R.string.status_ready) + " · " + getString(R.string.status_ready_hint))
        }
    }

    // ------------------------------------------------------------------
    // 질문 주입 · 전송
    // ------------------------------------------------------------------

    private fun onSendClicked() {
        val text = inputPrompt.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            setStatus(errorText(getString(R.string.err_empty_prompt)))
            return
        }
        if (!pageReady) {
            // 페이지가 아직 준비되지 않았으면 준비되는 대로 전송한다.
            pendingPrompt = text
            pendingAutoSend = true
            pendingConsumed = false
            setStatus(getString(R.string.status_sending))
            return
        }
        setStatus(getString(R.string.status_sending))
        callSendPrompt(text, retried = false)
    }

    private fun callSendPrompt(text: String, retried: Boolean) {
        val quoted = JSONObject.quote(text)
        val js = "(function(){try{" +
            "if(!window.AdotModuBridge||typeof window.AdotModuBridge.sendPrompt!=='function'){return 'no_bridge';}" +
            "window.AdotModuBridge.sendPrompt($quoted);return 'called';" +
            "}catch(e){return 'error';}})()"
        webView.evaluateJavascript(js) { result ->
            val r = result ?: ""
            if (r.contains("no_bridge")) {
                if (!retried) {
                    injectBridge(webView, silent = false)
                    webView.postDelayed({ callSendPrompt(text, retried = true) }, 500)
                } else {
                    setStatus(errorText(getString(R.string.err_send_script)))
                }
            } else if (r.contains("error")) {
                setStatus(errorText(getString(R.string.err_send_script)))
            }
        }
    }

    private fun handleSendResult(jsonText: String?) {
        if (jsonText.isNullOrEmpty()) return
        try {
            val obj = JSONObject(jsonText)
            val ok = obj.optBoolean("ok", false)
            val message = obj.optString("message", "")
            if (ok) {
                inputPrompt.setText("")
                setStatus(getString(R.string.status_sent))
            } else {
                setStatus(errorText(message.ifEmpty { getString(R.string.err_send_script) }))
            }
        } catch (e: Exception) {
            setStatus(errorText(getString(R.string.err_parse)))
        }
    }

    // ------------------------------------------------------------------
    // 마지막 응답 읽기
    // ------------------------------------------------------------------

    private fun onReadReplyClicked() {
        val js = "(function(){try{" +
            "if(window.AdotModuBridge&&typeof window.AdotModuBridge.readLastReply==='function'){return window.AdotModuBridge.readLastReply();}" +
            "return JSON.stringify({ok:false,text:'',responding:false,count:0,error:'no_bridge'});" +
            "}catch(e){return JSON.stringify({ok:false,text:'',responding:false,count:0,error:String(e)});}})()"
        webView.evaluateJavascript(js) { raw ->
            val jsonStr = decodeJsString(raw)
            if (jsonStr == null) {
                setStatus(errorText(getString(R.string.err_no_reply)))
                return@evaluateJavascript
            }
            try {
                val obj = JSONObject(jsonStr)
                val text = obj.optString("text", "")
                if (text.isEmpty()) {
                    setStatus(errorText(getString(R.string.err_no_reply)))
                } else {
                    lastResponseText = text
                    showReply(text)
                    copyToClipboard(text)
                    setStatus(getString(R.string.status_copied))
                }
            } catch (e: Exception) {
                setStatus(errorText(getString(R.string.err_parse)))
            }
        }
    }

    private fun decodeJsString(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return try {
            when (val v = JSONTokener(raw).nextValue()) {
                is String -> v
                is JSONObject -> v.toString()
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun showReply(text: String) {
        txtLastReply.text = text
        replyPanel.visibility = View.VISIBLE
        replyScroll.post { replyScroll.scrollTo(0, 0) }
    }

    private fun copyToClipboard(text: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(getString(R.string.clipboard_label), text))
        } catch (e: Exception) {
            // 무시
        }
    }

    private fun handleLastResponse(text: String?) {
        if (text.isNullOrEmpty()) return
        lastResponseText = text
        if (replyPanel.visibility == View.VISIBLE) {
            txtLastReply.text = text
        }
    }

    // ------------------------------------------------------------------
    // 상태 / 화면 유지 / 외부 브라우저
    // ------------------------------------------------------------------

    private fun setStatus(text: String) {
        currentStatus = text
        txtStatus.text = text
        txtStatus.contentDescription = text
    }

    private fun errorText(detail: String): String =
        getString(R.string.status_error) + ": " + detail

    private fun applyKeepScreen(on: Boolean) {
        keepScreenOn = on
        if (on) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val label = getString(if (on) R.string.btn_keep_on else R.string.btn_keep_off)
        btnKeepScreen.text = label
        btnKeepScreen.contentDescription = label
    }

    private fun openInExternalBrowser(url: String? = null) {
        val target = url ?: webView.url ?: HOME_URL
        val uri = Uri.parse(target)
        val chromeIntent = Intent(Intent.ACTION_VIEW, uri).setPackage("com.android.chrome")
        val genericIntent = Intent(Intent.ACTION_VIEW, uri)
        try {
            try {
                startActivity(chromeIntent)
            } catch (e: Exception) {
                startActivity(genericIntent)
            }
            setStatus(getString(R.string.status_external_opened))
        } catch (e: Exception) {
            setStatus(errorText(getString(R.string.err_external)))
        }
    }

    private fun showGoogleLoginDialog(url: String) {
        if (googleDialogShowing) return
        googleDialogShowing = true
        setStatus(getString(R.string.status_blocked_google))
        AlertDialog.Builder(this)
            .setTitle(R.string.google_login_title)
            .setMessage(R.string.google_login_message)
            .setPositiveButton(R.string.btn_open_external_full) { _, _ ->
                googleDialogShowing = false
                openInExternalBrowser(url)
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ ->
                googleDialogShowing = false
                setStatus(getString(R.string.status_google_cancelled))
            }
            .setOnCancelListener { googleDialogShowing = false }
            .show()
    }

    private fun isGoogleAuthHost(host: String): Boolean {
        return host == "accounts.google.com" ||
            host == "accounts.google.co.kr" ||
            host == "accounts.youtube.com" ||
            host == "myaccount.google.com" ||
            host == "consent.google.com"
    }

    /**
     * WebView 안에서 일어나는 모든 네비게이션을 검사한다.
     * @return true 이면 WebView 기본 로드를 막는다(외부 처리).
     */
    private fun handleNavigation(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: ""
        val host = uri.host?.lowercase(Locale.ROOT) ?: ""
        if (scheme == "http" || scheme == "https") {
            if (isGoogleAuthHost(host)) {
                showGoogleLoginDialog(uri.toString())
                return true
            }
            return false
        }
        if (scheme == "intent") {
            return openIntentUri(uri)
        }
        return openExternalUri(uri)
    }

    private fun openExternalUri(uri: Uri): Boolean {
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (e: Exception) {
            setStatus(errorText(getString(R.string.err_external)))
            true
        }
    }

    private fun openIntentUri(uri: Uri): Boolean {
        return try {
            val parsed = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
            parsed.addCategory(Intent.CATEGORY_BROWSABLE)
            parsed.component = null
            startActivity(parsed)
            true
        } catch (e: Exception) {
            setStatus(errorText(getString(R.string.err_external)))
            true
        }
    }

    // ------------------------------------------------------------------
    // WebViewClient / WebChromeClient / JS 브리지
    // ------------------------------------------------------------------

    private inner class AdotWebViewClient(private val isPopup: Boolean) : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return false
            return handleNavigation(uri)
        }

        @Deprecated("Deprecated in Java")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            return if (url != null) handleNavigation(Uri.parse(url)) else false
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            if (!isPopup) {
                pageReady = false
                setStatus(getString(R.string.status_loading))
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (view == null || url == null) return
            if (!url.startsWith("http")) return
            CookieManager.getInstance().flush()
            injectBridge(view, silent = isPopup)
            if (!isPopup) {
                val expectedUrl = url
                view.postDelayed({
                    if (!pageReady && view === webView && view.url == expectedUrl) {
                        onPageReadyFromJs(expectedUrl)
                    }
                }, 1500)
            }
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            super.onReceivedError(view, request, error)
            if (!isPopup && request?.isForMainFrame == true) {
                val desc = error?.description?.toString().orEmpty()
                val detail = getString(R.string.err_load) + if (desc.isNotEmpty()) " ($desc)" else ""
                setStatus(errorText(detail))
            }
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            if (isPopup) {
                closePopup()
                return true
            }
            // 메인 WebView 렌더러가 죽으면 기본 동작(앱 재시작)에 맡긴다.
            return false
        }
    }

    private inner class AdotChromeClient : WebChromeClient() {
        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?
        ): Boolean {
            if (resultMsg == null) return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val popup = createPopupWebView()
            transport.webView = popup
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView?) {
            super.onCloseWindow(window)
            if (window != null && window === popupWebView) {
                closePopup()
            }
        }
    }

    /**
     * 페이지 JS(window.DroidPodBridge)에서 호출하는 브리지.
     * @JavascriptInterface 메서드는 백그라운드 스레드에서 호출되므로 UI 스레드로 넘긴다.
     */
    private inner class Bridge {
        @JavascriptInterface
        fun onPageReady(url: String?) {
            runOnUiThread { onPageReadyFromJs(url) }
        }

        @JavascriptInterface
        fun onSendResult(json: String?) {
            runOnUiThread { handleSendResult(json) }
        }

        @JavascriptInterface
        fun onLastResponse(text: String?) {
            runOnUiThread { handleLastResponse(text) }
        }
    }

    companion object {
        const val HOME_URL = "https://all.adot.ai/modu/home"
        const val ROOT_DOMAIN = "adot.ai"
        const val SCHEME = "adotmodu"
        const val JS_BRIDGE_NAME = "DroidPodBridge"
        const val PREFS_NAME = "adotmodu_prefs"
        const val KEY_KEEP_SCREEN = "keep_screen_on"
        const val MAX_PROMPT_LENGTH = 4000
    }
}
