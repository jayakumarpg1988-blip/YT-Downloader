package com.jp.ytdownloader

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.io.File

/**
 * Keeps the user's YouTube sign-in as a cookies.txt file that yt-dlp reads with --cookies.
 * Signing in fixes YouTube's "Sign in to confirm you're not a bot" check.
 */
object YouTubeCookies {
    private const val FILE = "youtube_cookies.txt"

    fun file(context: Context) = File(context.filesDir, FILE)

    fun isSignedIn(context: Context) = file(context).let { it.exists() && it.length() > 0 }

    /** yt-dlp options to add to every request; empty when not signed in. */
    fun args(context: Context): List<String> =
        if (isSignedIn(context)) listOf("--cookies", file(context).absolutePath) else emptyList()

    /** Copies the WebView's YouTube cookies into a Netscape cookies.txt. Returns true if signed in. */
    fun saveFromWebView(context: Context): Boolean {
        val cm = CookieManager.getInstance()
        cm.flush()
        val raw = cm.getCookie("https://www.youtube.com") ?: return false
        if (!raw.contains("SAPISID") && !raw.contains("LOGIN_INFO")) return false
        val expiry = System.currentTimeMillis() / 1000 + 180L * 24 * 3600
        val lines = raw.split(";").mapNotNull { part ->
            val kv = part.trim()
            val eq = kv.indexOf('=')
            if (eq <= 0) null
            else ".youtube.com\tTRUE\t/\tTRUE\t$expiry\t${kv.substring(0, eq)}\t${kv.substring(eq + 1)}"
        }
        file(context).writeText("# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n")
        return true
    }

    fun signOut(context: Context) {
        file(context).delete()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }
}

/** A simple in-app browser where the user signs in to YouTube. Closes itself once signed in. */
class LoginActivity : ComponentActivity() {

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        val pad = (12 * density).toInt()

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xFFE53935.toInt())
            addView(TextView(context).apply {
                text = "Sign in to YouTube"
                setTextColor(android.graphics.Color.WHITE)
                textSize = 18f
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(context).apply {
                text = "Cancel"
                setOnClickListener { finish() }
            })
        }

        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            // Google refuses sign-in from embedded browsers that announce themselves as one ("; wv").
            settings.userAgentString = settings.userAgentString
                .replace("; wv", "")
                .replace(Regex("Version/\\d+\\.\\d+ "), "")
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false

                override fun onPageFinished(view: WebView, url: String) {
                    val host = android.net.Uri.parse(url).host ?: ""
                    if (host.endsWith("youtube.com") && YouTubeCookies.saveFromWebView(this@LoginActivity)) {
                        setResult(RESULT_OK)
                        finish()
                    }
                }
            }
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        web.loadUrl(LOGIN_URL)
    }

    companion object {
        const val LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true" +
                "&continue=https%3A%2F%2Fm.youtube.com%2F"
    }
}
