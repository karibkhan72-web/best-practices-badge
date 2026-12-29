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
            text = "আমার ব্যক্তিগত ব্রাউজার"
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
            hint = "ওয়েব ঠিকানা বা সার্চ লিখুন"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            setText(preferences.getString(LAST_URL_KEY, DEFAULT_URL) ?: DEFAULT_URL)
        }
        controls.addView(addressBar, LinearLayout.LayoutParams(0, dp(52), 1f))
        controls.addView(Button(this).apply {
            text = "যাও"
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
            text = "ফিরে যান"
            setOnClickListener {
                browserTabs.getOrNull(currentTabIndex)?.webView
                    ?.takeIf { it.canGoBack() }
                    ?.goBack()
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(Button(this).apply {
            text = "আবার লোড"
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
            Toast.makeText(this, "সর্বোচ্চ $MAX_TABS টি tab খোলা যাবে", Toast.LENGTH_SHORT).show()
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
                addressBar.error = "সঠিক ওয়েব ঠিকানা দিন"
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
            text = "AI সহকারী এখনো server-এ সেটআপ করা হয়নি।"
            textSize = 20f
            setTextColor(Color.BLACK)
            setPadding(0, 0, 0, dp(16))
        })
        layout.addView(TextView(this).apply {
            text = "নিজের HTTPS assistant server address দিলে সেটি খুলবে। এই APK-তে local AI model নেই; ফাঁকা address বা ভুয়া server ব্যবহার করা হবে না।"
            textSize = 16f
        })
        val serverInput = EditText(this).apply {
            hint = "https://আপনার-server.example"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(preferences.getString(SERVER_URL_KEY, ""))
        }
        layout.addView(serverInput, matchWidth())
        layout.addView(Button(this).apply {
            text = "server খুলুন"
            setOnClickListener {
                val serverUrl = validateServerUrl(serverInput.text.toString())
                if (serverUrl == null) {
                    serverInput.error = "সঠিক HTTPS server address দিন"
                } else {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("AI server খুলবেন?")
                        .setMessage("$serverUrl\n\nএই server-কে assistant page খুলতে অনুমতি দিন।")
                        .setPositiveButton("হ্যাঁ") { _, _ ->
                            preferences.edit().putString(SERVER_URL_KEY, serverUrl).apply()
                            openAssistant(serverUrl)
                        }
                        .setNegativeButton("না", null)
                        .show()
                }
            }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "ফোনে Offline AI"
            setOnClickListener { showOfflineAi() }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "ব্রাউজারে ফিরুন"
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
            text = "ফোনের Offline AI"
            textSize = 22f
            setTextColor(Color.BLACK)
        }, matchWidth())

        val modelStatus = TextView(this).apply {
            text = offlineModelStatus()
            setPadding(0, dp(12), 0, dp(12))
        }
        layout.addView(modelStatus, matchWidth())
        layout.addView(Button(this).apply {
            text = "LiteRT .litertlm Model নির্বাচন"
            setOnClickListener {
                pickModel.launch(arrayOf("*/*"))
            }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "Qwen3-0.6B Model Download"
            setOnClickListener { downloadRecommendedModel(modelStatus) }
        }, matchWidth())

        val prompt = EditText(this).apply {
            hint = "বাংলা বা English prompt লিখুন"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        layout.addView(prompt, matchWidth())
        val answer = TextView(this).apply {
            text = "Offline উত্তর এখানে দেখাবে"
            setPadding(0, dp(12), 0, dp(12))
        }
        layout.addView(answer, matchWidth())
        layout.addView(Button(this).apply {
            text = "Offline উত্তর দিন"
            setOnClickListener {
                val text = prompt.text.toString().trim()
                if (text.isEmpty()) {
                    prompt.error = "প্রশ্ন লিখুন"
                } else {
                    answer.text = "Thinking..."
                    generateOfflineAnswer(text, answer)
                }
            }
        }, matchWidth())
        layout.addView(Button(this).apply {
            text = "AI সেটআপে ফিরুন"
            setOnClickListener { showAssistantSetup() }
        }, matchWidth())
        setContentView(layout)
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
                    Toast.makeText(this, "Offline model download সম্পন্ন", Toast.LENGTH_LONG).show()
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    modelStatus.text = "Download error: ${error.message}"
                    Toast.makeText(this, "Model download ব্যর্থ", Toast.LENGTH_LONG).show()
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
                    Toast.makeText(this, "Model cache-এ নিলাম", Toast.LENGTH_LONG).show()
                    showOfflineAi()
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    Toast.makeText(this, "Model নির্বাচন ব্যর্থ: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun offlineModelStatus(): String {
        val saved = preferences.getString(OFFLINE_MODEL_KEY, null)
        offlineModelPath = saved?.takeIf { File(it).isFile }
        val model = offlineModelPath
        return if (model == null) {
            "কোনো `.litertlm` model নেই"
        } else {
            "Model ready: ${File(model).name}"
        }
    }

    private fun generateOfflineAnswer(prompt: String, answer: TextView) {
        val model = offlineModelPath
            ?: preferences.getString(OFFLINE_MODEL_KEY, null)?.takeIf { File(it).isFile }
        if (model == null) {
            answer.text = "আগে `.litertlm` model নির্বাচন করুন"
            return
        }
        if (!offlineBusy.compareAndSet(false, true)) {
            answer.text = "আগের উত্তর শেষ হচ্ছে"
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
