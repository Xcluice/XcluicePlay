package com.xcluice.play

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class StudioGeminiMeta(
    val cid: String = "",
    val rid: String = "",
    val rcid: String = "",
    val contextToken: String = ""
)

object StudioGeminiClient {
    private const val PREFS = "xcluice_studio_gemini_prefs"
    const val GEMINI_TASKS_URL = "https://gemini.google.com/tasks"
    const val NEON_MODEL_ID = "gemini-4-neon"
    private const val SIGN_IN_URL =
        "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fgemini.google.com%2Ftasks&hl=en"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    // Multi-turn history for direct gemini-4-neon API mode
    private val apiHistory = ArrayList<Pair<String, String>>()

    /** Uses the real Android device UA (never spoofing Pixel 4) while stripping only the '; wv' WebView marker. */
    fun getDeviceUserAgent(context: Context): String {
        return try {
            val raw = WebSettings.getDefaultUserAgent(context)
            raw.replace("; wv)", ")")
                .replace("Version/4.0 ", "")
        } catch (_: Exception) {
            "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; ${Build.MODEL}) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        }
    }

    fun isSignedIn(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getString("api_key", "").isNullOrBlank()) return true
        if (p.getBoolean("web_signed_in", false)) return true
        val raw = try {
            CookieManager.getInstance().getCookie("https://gemini.google.com").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return raw.contains("__Secure-1PSID=")
    }

    fun markWebSignedIn(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("web_signed_in", true)
            .apply()
    }

    fun getApiKey(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("api_key", "").orEmpty().trim()
    }

    fun setApiKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("api_key", key.trim())
            .apply()
    }

    fun isUsingDirectApi(context: Context): Boolean = getApiKey(context).isNotBlank()

    fun getEngineLabel(context: Context): String {
        return if (isUsingDirectApi(context)) "gemini-4-neon (api)"
        else "gemini tasks · neon"
    }

    fun signOut(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("web_signed_in", false)
            .apply()
        apiHistory.clear()
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
    }

    fun resetSession(activity: Activity) {
        apiHistory.clear()
    }

    /** One-time modal Google Sign-In sheet using the user's real device User-Agent. */
    @SuppressLint("SetJavaScriptEnabled")
    fun showGoogleSignInDialog(activity: Activity, isDark: Boolean, onSignedIn: () -> Unit) {
        val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val bg = if (isDark) 0xFF111110.toInt() else 0xFFF7F6F2.toInt()
        val textCol = if (isDark) 0xFFECEAE4.toInt() else 0xFF1C1B18.toInt()
        val cCoral = if (isDark) 0xFFD97757.toInt() else 0xFFC56141.toInt()
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(bg)
        }
        val closeBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(10), dp(6))
            addView(StudioIcons.view(activity, StudioIcons.Kind.CLOSE, 18, textCol))
            setOnClickListener { dialog.dismiss() }
        }
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 15, cCoral))
            addView(TextView(activity).apply {
                text = "Sign in to Gemini Tasks"
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(textCol)
                setPadding(dp(8), 0, 0, 0)
            })
        }
        val spinner = ProgressBar(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            isIndeterminate = true
        }
        topBar.addView(closeBtn)
        topBar.addView(titleRow)
        topBar.addView(spinner)
        root.addView(topBar)

        val done = AtomicBoolean(false)
        val ua = getDeviceUserAgent(activity)

        val webView = WebView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.userAgentString = ua
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(this, true)
            setBackgroundColor(Color.WHITE)
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    spinner.visibility = View.VISIBLE
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    spinner.visibility = View.GONE
                    if (done.get()) return
                    val u = url.orEmpty()
                    val raw = CookieManager.getInstance().getCookie("https://gemini.google.com").orEmpty()
                    if (u.contains("gemini.google.com") && !u.contains("accounts.google.com") && raw.contains("__Secure-1PSID=")) {
                        if (done.compareAndSet(false, true)) {
                            CookieManager.getInstance().flush()
                            markWebSignedIn(activity)
                            dialog.dismiss()
                            onSignedIn()
                        }
                    }
                }
            }
            loadUrl(SIGN_IN_URL)
        }
        root.addView(webView)
        dialog.setOnDismissListener {
            try {
                webView.destroy()
            } catch (_: Exception) {
            }
        }
        dialog.setContentView(root)
        dialog.show()
    }

    /** Direct official Gemini API using Gemini 4 Neon (gemini-4-neon). */
    fun streamPrompt(
        activity: Activity,
        prompt: String,
        meta: StudioGeminiMeta,
        onStreamText: (String) -> Unit,
        onComplete: (String, StudioGeminiMeta) -> Unit,
        onError: (String) -> Unit
    ) {
        val apiKey = getApiKey(activity)
        if (apiKey.isBlank()) {
            onError("No Gemini API key set. Using Google Gemini Tasks agent mode.")
            return
        }
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                val contents = JSONArray()
                for ((role, msg) in apiHistory) {
                    contents.put(JSONObject().apply {
                        put("role", role)
                        put("parts", JSONArray().put(JSONObject().put("text", msg)))
                    })
                }
                contents.put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                })
                val body = JSONObject().put("contents", contents).toString()

                val endpoint =
                    "https://generativelanguage.googleapis.com/v1beta/models/$NEON_MODEL_ID:generateContent?key=$apiKey"
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 20_000
                    readTimeout = 120_000
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                    it.write(body)
                    it.flush()
                }
                val code = conn.responseCode
                val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val errMsg = try {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    } catch (_: Exception) {
                        null
                    }
                    mainHandler.post { onError(errMsg ?: "Gemini 4 Neon API returned HTTP $code") }
                    return@execute
                }
                val json = JSONObject(raw)
                val parts = json.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                val sb = StringBuilder()
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        sb.append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
                    }
                }
                val reply = sb.toString().trim()
                if (reply.isBlank()) {
                    mainHandler.post { onError("Gemini 4 Neon returned an empty response.") }
                    return@execute
                }
                apiHistory.add("user" to prompt)
                apiHistory.add("model" to reply)
                mainHandler.post {
                    onStreamText(reply)
                    onComplete(reply, StudioGeminiMeta())
                }
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: "Network error reaching Gemini 4 Neon API") }
            } finally {
                conn?.disconnect()
            }
        }
    }
}
