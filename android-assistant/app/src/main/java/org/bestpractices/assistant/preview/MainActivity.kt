package org.bestpractices.assistant.preview

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val preferences by lazy { getSharedPreferences("assistant", MODE_PRIVATE) }
    private var webView: WebView? = null
    private var serverHost: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val savedUrl = preferences.getString(SERVER_URL_KEY, null)
        if (savedUrl.isNullOrBlank()) {
            showSetup()
        } else {
            loadAssistant(savedUrl)
        }
    }

    override fun onDestroy() {
        webView?.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        val currentWebView = webView
        if (currentWebView?.canGoBack() == true) {
            currentWebView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun showSetup(error: String? = null) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        layout.addView(TextView(this).apply {
            text = "ব্যক্তিগত AI সহকারী"
            textSize = 24f
            setTextColor(Color.BLACK)
        })
        layout.addView(TextView(this).apply {
            text = "AI আপনার server-এ চলবে; ফোনে model install হবে না। আপনার assistant backend-এর HTTPS ঠিকানা দিন।"
            textSize = 16f
            setPadding(0, 20, 0, 20)
        })
        error?.let {
            layout.addView(TextView(this).apply {
                text = it
                setTextColor(Color.RED)
            })
        }
        val serverInput = EditText(this).apply {
            hint = "https://your-assistant.example"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(preferences.getString(SERVER_URL_KEY, ""))
        }
        layout.addView(serverInput, matchWidth())
        layout.addView(Button(this).apply {
            text = "সহকারীর সাথে যুক্ত করুন"
            setOnClickListener {
                val serverUrl = validateServerUrl(serverInput.text.toString())
                if (serverUrl == null) {
                    showSetup("সঠিক HTTPS server address দিন।")
                } else {
                    preferences.edit().putString(SERVER_URL_KEY, serverUrl).apply()
                    loadAssistant(serverUrl)
                }
            }
        }, matchWidth())
        setContentView(layout)
    }

    private fun loadAssistant(serverUrl: String) {
        val uri = Uri.parse(serverUrl)
        serverHost = uri.host
        val assistantUrl = uri.buildUpon()
            .appendPath("en")
            .appendPath("assistant")
            .build()

        val view = WebView(this)
        webView = view
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.allowFileAccess = false
        view.settings.allowContentAccess = false
        view.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        CookieManager.getInstance().setAcceptCookie(true)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                if (!request.isForMainFrame) return false

                val requestedUrl = request.url
                val host = requestedUrl.host
                return requestedUrl.scheme != "https" ||
                    (host != serverHost && host !in ALLOWED_LOGIN_HOSTS)
            }
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        layout.addView(Button(this).apply {
            text = "সার্ভার ঠিকানা বদলান"
            setOnClickListener { showSetup() }
        }, matchWidth())
        layout.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        setContentView(layout)
        view.loadUrl(assistantUrl.toString())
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

    companion object {
        private const val SERVER_URL_KEY = "server_url"
        private val ALLOWED_LOGIN_HOSTS = setOf("github.com", "www.github.com")
    }
}
