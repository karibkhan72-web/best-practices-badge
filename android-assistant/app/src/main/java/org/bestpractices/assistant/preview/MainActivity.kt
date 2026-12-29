package org.bestpractices.assistant.preview

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

class MainActivity : ComponentActivity() {
    private class BrowserTab(val webView: WebView, var url: String)

    private val preferences by lazy { getSharedPreferences("assistant", MODE_PRIVATE) }
    private val browserTabs = mutableListOf<BrowserTab>()
    private var currentTabIndex = -1
    private var assistantWebView: WebView? = null
    private var showingAssistantSetup = false
    private var offlineEngine: Engine? = null
    private var offlineConversation: Conversation? = null
    private var offlineModelPath: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val offlineBusy = AtomicBoolean(false)
    private lateinit var addressBar: EditText
    private lateinit var tabButtons: LinearLayout
    private lateinit var pageContainer: FrameLayout
    private val pickModel = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@registerForActivityResult
        copyModelToCache(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showBrowser()
    }

    override fun onDestroy() {
        closeOfflineAi()
        destroyAllWebViews()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (showingAssistantSetup) {
            showBrowser()
            return
        }

        assistantWebView?.let { assistant ->
            if (assistant.canGoBack()) {
                assistant.goBack()
            } else {
                showBrowser()
            }
            return
        }

        val selected = browserTabs.getOrNull(currentTabIndex)?.webView
        if (selected?.canGoBack() == true) {
            selected.goBack()
        } else if (browserTabs.size > 1) {
            closeTab(currentTabIndex)
        } else {
            selected?.loadUrl(DEFAULT_URL)
        }
    }

    private fun showBrowser() {
        destroyAssistantWebView()
        showingAssistantSetup = false
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 0)
        }
        layout.addView(TextView(this).apply {
            text = "My Personal Browser"
            textSize = 22f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER_VERTICAL
        }, matchWidth())

        val tabStrip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        tabButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        tabStrip.addView(tabButtons)
        layout.addView(tabStrip, matchWidth())

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        addressBar = EditText(this).apply {
            hint = "Website or search"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            setText(preferences.getString(LAST_URL_KEY, DEFAULT_URL) ?: DEFAULT_URL)
        }
        controls.addView(addressBar, LinearLayout.LayoutParams(0, dp(52), 1f))
        controls.addView(Button(this).apply {
            text = "Go"
            setOnClickListener { navigateFromAddressBar() }
        }, LinearLayout.LayoutParams(dp(64), dp(52)))
        layout.addView(controls, matchWidth())
        addressBar.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                navigateFromAddressBar()
                true
            } else {
                false
            }
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        actions.addView(Button(this).apply {
            text = "Back"
            setOnClickListener {
                browserTabs.getOrNull(currentTabIndex)?.webView
                    ?.takeIf { it.canGoBack() }
                    ?.goBack()
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(Button(this).apply {
            text = "Reload"
            setOnClickListener { browserTabs.getOrNull(currentTabIndex)?.webView?.reload() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(Button(this).apply {
            text = "AI"
            setOnClickListener { showAssistantSetup() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        layout.addView(actions, matchWidth())

        pageContainer = FrameLayout(this)
        layout.addView(
            pageContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        setContentView(layout)
        if (browserTabs.isEmpty()) {
            createTab(preferences.getString(LAST_URL_KEY, DEFAULT_URL) ?: DEFAULT_URL)
        } else {
            selectTab(currentTabIndex.coerceAtLeast(0))
        }
    }

    private fun createTab(url: String = DEFAULT_URL) {
        if (browserTabs.size >= MAX_TABS) {
            Toast.makeText(this, "Maximum $MAX_TABS tabs", Toast.LENGTH_SHORT).show()
            return
        }

        lateinit var tab: BrowserTab
        val view = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    if (!request.isForMainFrame) return false

                    return request.url.scheme != "https"
                }

                override fun onPageStarted(
                    view: WebView,
                    url: String?,
                    favicon: android.graphics.Bitmap?
                ) {
                    url ?: return
                    tab.url = url
                    if (browserTabs.getOrNull(currentTabIndex) === tab) {
                        addressBar.setText(url)
                        preferences.edit().putString(LAST_URL_KEY, url).apply()
                    }
                }
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        tab = BrowserTab(view, url)
        browserTabs.add(tab)
        selectTab(browserTabs.lastIndex)
        view.loadUrl(url)
    }

    private fun selectTab(index: Int) {
        val tab = browserTabs.getOrNull(index) ?: return
        currentTabIndex = index
        pageContainer.removeAllViews()
        pageContainer.addView(
            tab.webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        addressBar.setText(tab.url)
        preferences.edit().putString(LAST_URL_KEY, tab.url).apply()
        renderTabButtons()
    }

    private fun renderTabButtons() {
        tabButtons.removeAllViews()
        browserTabs.forEachIndexed { index, _ ->
            val tabControls = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            tabControls.addView(Button(this).apply {
                text = "Tab ${index + 1}"
                isEnabled = index != currentTabIndex
                setOnClickListener { selectTab(index) }
            }, LinearLayout.LayoutParams(dp(96), dp(44)))
            tabControls.addView(Button(this).apply {
                text = "×"
                contentDescription = "Close tab ${index + 1}"
                setOnClickListener { closeTab(index) }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            tabButtons.addView(tabControls)
        }
        tabButtons.addView(Button(this).apply {
            text = "+"
            contentDescription = "New tab"
            isEnabled = browserTabs.size < MAX_TABS
            setOnClickListener { createTab() }
        }, LinearLayout.LayoutParams(dp(52), dp(44)))
    }

    private fun closeTab(index: Int) {
        val tab = browserTabs.getOrNull(index) ?: return
        (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
        tab.webView.stopLoading()
        tab.webView.destroy()
        browserTabs.removeAt(index)

        if (browserTabs.isEmpty()) {
            currentTabIndex = -1
            createTab()
            return
        }

        val nextIndex = when {
            index < currentTabIndex -> currentTabIndex - 1
            index == currentTabIndex -> minOf(index, browserTabs.lastIndex)
            else -> currentTabIndex
        }
        selectTab(nextIndex)
    }

    private fun navigateFromAddressBar() {
        val entered = addressBar.text.toString().trim()
        if (entered.isEmpty()) return

        val candidate = if (entered.contains(' ')) {
            Uri.parse("https://www.google.com/search").buildUpon()
                .appendQueryParameter("q", entered)
                .build()
                .toString()
        } else {
            val withScheme = if ("://" in entered) entered else "https://$entered"
            val uri = Uri.parse(withScheme)
            if (
                uri.scheme != "https" ||
                uri.host.isNullOrBlank() ||
                uri.userInfo != null
            ) {
                addressBar.error = "Enter a valid website address"
                return
            }
            uri.toString()
        }
        browserTabs.getOrNull(currentTabIndex)?.webView?.loadUrl(candidate)
    }

    private fun showAssistantSetup() {
        showingAssistantSetup = true
        pageContainer.removeAllViews()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(24))
        }
        layout.addView(TextView(this).apply {
            text = "AI / Offline Setup"
            textSize = 20f
            setTextColor(Color.BLACK)
            setPadding(0, 0, 0, dp(16))
        })
        layout.addView(TextView(this).apply {
            text = "Open your own HTTPS AI server, or use Offline AI on this phone."
            textSize = 16f
        })
        val serverInput = EditText(this).apply {
            hint = "https://your-server.example"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(preferences.getString(SERVER_URL_KEY, ""))
        }
        layout.addView(serverInput, matchWidth())
        layout.addView(Button(this).apply {
            text = "Open AI Server"
            setOnClickListener {
                val serverUrl = validateServerUrl(serverInput.text.toString())
                if (serverUrl == null) {
                    serverInput.error = "Enter a valid HTTPS address"
                } else {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Open this AI server?")
                        .setMessage("$serverUrl")
                        .setPositiveButton("Yes") { _, _ ->
                            preferences.edit().putString(SERVER_URL_KEY, serverUrl).apply()
                            openAssistant(serverUrl)
                        }
                        .setNegativeButton("No", null)
                        .show()
                }
            }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "Offline AI on Phone"
            setOnClickListener { showOfflineAi() }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "Back to Browser"
            setOnClickListener { showBrowser() }
        }, matchWidth())
        setContentView(layout)
    }

    private fun openAssistant(serverUrl: String) {
        destroyAssistantWebView()
        pageContainer.removeAllViews()
        showingAssistantSetup = false
        val uri = Uri.parse(serverUrl)
        val serverHost = uri.host
        val assistantUrl = uri.buildUpon()
            .appendPath("en")
            .appendPath("assistant")
            .build()

        val view = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    if (!request.isForMainFrame) return false

                    val url = request.url
                    return url.scheme != "https" ||
                        (url.host != serverHost && url.host !in ALLOWED_LOGIN_HOSTS)
                }
            }
        }
        assistantWebView = view
        setContentView(view)
        CookieManager.getInstance().setAcceptCookie(true)
        view.loadUrl(assistantUrl.toString())
    }

    private fun showOfflineAi() {
        showingAssistantSetup = true
        pageContainer.removeAllViews()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        layout.addView(TextView(this).apply {
            text = "Offline AI on Phone"
            textSize = 22f
            setTextColor(Color.BLACK)
        }, matchWidth())

        val modelStatus = TextView(this).apply {
            text = offlineModelStatus()
            setPadding(0, dp(12), 0, dp(12))
        }
        layout.addView(modelStatus, matchWidth())
        layout.addView(Button(this).apply {
            text = "Choose .litertlm Model"
            setOnClickListener {
                pickModel.launch(arrayOf("*/*"))
            }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "Download Qwen3-0.6B"
            setOnClickListener { downloadRecommendedModel(modelStatus) }
        }, matchWidth())

        val prompt = EditText(this).apply {
            hint = "Type your question / প্রশ্ন লিখুন"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        layout.addView(prompt, matchWidth())
        val answer = TextView(this).apply {
            text = "The offline answer will appear here"
            setPadding(0, dp(12), 0, dp(12))
        }
        layout.addView(answer, matchWidth())
        layout.addView(Button(this).apply {
            text = "Summarize current page"
            setOnClickListener {
                answer.text = "Reading this page..."
                summarizeCurrentPage(prompt, answer)
            }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "Translate page to Bangla"
            setOnClickListener {
                answer.text = "Reading this page..."
                translateCurrentPage(prompt, answer)
            }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "Send"
            setOnClickListener {
                val text = prompt.text.toString().trim()
                if (text.isEmpty()) {
                    prompt.error = "Type your question / প্রশ্ন লিখুন"
                } else {
                    answer.text = "Thinking..."
                    generateOfflineAnswer(text, answer)
                }
            }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "Back to AI Setup"
            setOnClickListener { showAssistantSetup() }
        }, matchWidth())
        setContentView(ScrollView(this).apply {
            addView(layout)
        })
    }

    private fun summarizeCurrentPage(prompt: EditText, answer: TextView) {
        processCurrentPage(prompt, answer) { pageText ->
            "Summarize this web page in simple English or Bangla. Use only its content:\n\n$pageText"
        }
    }

    private fun translateCurrentPage(prompt: EditText, answer: TextView) {
        processCurrentPage(prompt, answer) { pageText ->
            "Translate this web page into simple Bangla. Keep names and technical terms clear:\n\n$pageText"
        }
    }

    private fun processCurrentPage(
        prompt: EditText,
        answer: TextView,
        makeRequest: (String) -> String
    ) {
        val page = browserTabs.getOrNull(currentTabIndex)?.webView
        if (page == null) {
            answer.text = "Open a web page in Browser first"
            return
        }
        page.evaluateJavascript(
            "(function(){return JSON.stringify({title:document.title,text:(document.body&&document.body.innerText||'').slice(0,12000)});})()"
        ) { result ->
            val pageContent = runCatching {
                val jsonString = JSONTokener(result).nextValue() as? String
                    ?: throw IllegalStateException("Could not read page text")
                val data = JSONObject(jsonString)
                val title = data.optString("title")
                val text = data.optString("text").trim()
                if (text.isEmpty()) throw IllegalStateException("This page has no readable text")
                if (title.isBlank()) text else "$title\n\n$text"
            }.getOrElse { error ->
                answer.text = "Could not read page: ${error.message}"
                return@evaluateJavascript
            }
            val request = makeRequest(pageContent)
            prompt.setText(request)
            answer.text = "Thinking..."
            generateOfflineAnswer(request, answer)
        }
    }

    private fun downloadRecommendedModel(modelStatus: TextView) {
        Thread {
            try {
                val modelUrl = findRecommendedModelUrl()
                    ?: throw IllegalStateException("Qwen3-0.6B-এর LiteRT model পাওয়া যায়নি")
                val destination = File(cacheDir, "qwen3-0.6b.litertlm")
                downloadModelFile(modelUrl, destination) { downloaded, total ->
                    mainHandler.post {
                        modelStatus.text = if (total > 0) {
                            "Downloading: ${downloaded * 100 / total}%"
                        } else {
                            "Downloading: ${downloaded / (1024 * 1024)} MB"
                        }
                    }
                }
                offlineModelPath = destination.absolutePath
                preferences.edit().putString(
                    OFFLINE_MODEL_KEY,
                    destination.absolutePath
                ).apply()
                closeOfflineEngine()
                mainHandler.post {
                    modelStatus.text = "Model ready: ${destination.name}"
                    Toast.makeText(this, "Offline model downloaded", Toast.LENGTH_LONG).show()
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    modelStatus.text = "Download error: ${error.message}"
                    Toast.makeText(this, "Model download failed", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun findRecommendedModelUrl(): String? {
        val repoUrl = URL("https://huggingface.co/api/models/litert-community/Qwen3-0.6B")
        val connection = repoUrl.openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 20_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "PersonalBrowserAssistant/1.0")
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Model repository HTTP ${connection.responseCode}")
            }
            val payload = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val siblings = payload.optJSONArray("siblings") ?: JSONArray()
            var selectedName: String? = null
            var selectedSize = Long.MAX_VALUE
            for (index in 0 until siblings.length()) {
                val sibling = siblings.optJSONObject(index) ?: continue
                val name = sibling.optString("rfilename")
                if (!name.lowercase().endsWith(".litertlm")) continue
                val size = sibling.optLong("size", 0)
                if (selectedName == null || (size > 0 && size < selectedSize)) {
                    selectedName = name
                    selectedSize = size
                }
            }
            selectedName?.let { name ->
                "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/" +
                    name.replace(" ", "%20") +
                    "?download=true"
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadModelFile(
        url: String,
        destination: File,
        progress: (Long, Long) -> Unit
    ) {
        val connection = URL(url).openConnection() as HttpURLConnection
        val part = File(destination.absolutePath + ".part")
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 30_000
            connection.readTimeout = 120_000
            connection.setRequestProperty("User-Agent", "PersonalBrowserAssistant/1.0")
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Model download HTTP ${connection.responseCode}")
            }
            val total = connection.contentLengthLong
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(part, false).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        progress(downloaded, total)
                    }
                    output.flush()
                }
            }
            if (!part.renameTo(destination)) {
                throw IllegalStateException("Downloaded model-কে cache-এ move করা যায়নি")
            }
        } finally {
            part.delete()
            connection.disconnect()
        }
    }

    private fun copyModelToCache(uri: Uri) {
        Thread {
            val name = "personal-model.litertlm"
            val destination = File(cacheDir, name)
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destination).use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalArgumentException("Cannot open model")
                offlineModelPath = destination.absolutePath
                preferences.edit().putString(OFFLINE_MODEL_KEY, destination.absolutePath).apply()
                closeOfflineEngine()
                mainHandler.post {
                    Toast.makeText(this, "Model saved to cache", Toast.LENGTH_LONG).show()
                    showOfflineAi()
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    Toast.makeText(this, "Model selection failed: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun offlineModelStatus(): String {
        val saved = preferences.getString(OFFLINE_MODEL_KEY, null)
        offlineModelPath = saved?.takeIf { File(it).isFile }
        val model = offlineModelPath
        return if (model == null) {
            "No `.litertlm` model selected"
        } else {
            "Model ready: ${File(model).name}"
        }
    }

    private fun generateOfflineAnswer(prompt: String, answer: TextView) {
        val model = offlineModelPath
            ?: preferences.getString(OFFLINE_MODEL_KEY, null)?.takeIf { File(it).isFile }
        if (model == null) {
            answer.text = "Choose a `.litertlm` model first"
            return
        }
        if (!offlineBusy.compareAndSet(false, true)) {
            answer.text = "Please wait for the current answer"
            return
        }

        Thread {
            try {
                ensureOfflineEngine(model)
                val conversation = offlineConversation
                    ?: throw IllegalStateException("Offline conversation তৈরি হয়নি")
                val contents = Contents.of(listOf(Content.Text(prompt)))
                conversation.sendMessageAsync(contents, object : MessageCallback {
                    private val response = StringBuilder()

                    override fun onMessage(message: Message) {
                        val text = message.contents.contents
                            .filterIsInstance<Content.Text>()
                            .joinToString("") { it.text }
                        response.append(text)
                        mainHandler.post { answer.text = response.toString() }
                    }

                    override fun onDone() {
                        offlineBusy.set(false)
                    }

                    override fun onError(error: Throwable) {
                        offlineBusy.set(false)
                        mainHandler.post { answer.text = "Offline AI error: ${error.message}" }
                    }
                })
            } catch (error: Throwable) {
                offlineBusy.set(false)
                mainHandler.post { answer.text = "Offline AI error: ${error.message}" }
            }
        }.start()
    }

    private fun ensureOfflineEngine(model: String) {
        if (offlineConversation != null) return
        val engine = Engine(
            EngineConfig(
                modelPath = model,
                backend = Backend.CPU(),
                cacheDir = cacheDir.absolutePath
            )
        )
        engine.initialize()
        offlineEngine = engine
        offlineConversation = engine.createConversation()
    }

    private fun closeOfflineEngine() {
        runCatching { offlineConversation?.close() }
        offlineConversation = null
        runCatching { offlineEngine?.close() }
        offlineEngine = null
    }

    private fun closeOfflineAi() {
        offlineBusy.set(false)
        closeOfflineEngine()
    }

    private fun validateServerUrl(value: String): String? {
        val uri = Uri.parse(value.trim().trimEnd('/'))
        if (uri.scheme != "https" || uri.host.isNullOrBlank()) return null
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null

        return uri.toString()
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        bottomMargin = 16
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun destroyAssistantWebView() {
        assistantWebView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.destroy()
        }
        assistantWebView = null
    }

    private fun destroyAllWebViews() {
        destroyAssistantWebView()
        browserTabs.forEach { tab ->
            (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
            tab.webView.stopLoading()
            tab.webView.destroy()
        }
        browserTabs.clear()
        currentTabIndex = -1
    }

    companion object {
        private const val MAX_TABS = 5
        private const val DEFAULT_URL = "https://www.google.com"
        private const val SERVER_URL_KEY = "server_url"
        private const val LAST_URL_KEY = "last_url"
        private const val OFFLINE_MODEL_KEY = "offline_model"
        private val ALLOWED_LOGIN_HOSTS = setOf("github.com", "www.github.com")
    }
}
