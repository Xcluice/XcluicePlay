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
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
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

    // Cached pool so a stopped request that is still waiting on the network never blocks the next one.
    private val executor = Executors.newCachedThreadPool()

    // Bumped on every stop; direct-API replies from an older generation are dropped.
    @Volatile
    private var apiGeneration = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    // Multi-turn history for optional direct gemini-4-neon API mode
    private val apiHistory = ArrayList<Pair<String, String>>()

    // Live full-viewport background WebView running https://gemini.google.com/tasks behind opaque native UI
    private var bgWebView: WebView? = null
    private var bgHostActivity: Activity? = null
    private var bgPageReady = false
    private var bgCurrentUrl = GEMINI_TASKS_URL

    private data class ActiveTaskRequest(
        val reqId: String,
        val prompt: String,
        val meta: StudioGeminiMeta,
        val onStep: (String, String) -> Unit,
        val onStreamText: (String) -> Unit,
        val onComplete: (String, StudioGeminiMeta) -> Unit,
        val onAuthRequired: () -> Unit,
        val onError: (String) -> Unit,
        var dispatched: Boolean = false,
        var submitted: Boolean = false,
        var alive: Boolean = false,
        var finished: Boolean = false
    )

    private var activeReq: ActiveTaskRequest? = null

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
        val raw = try {
            CookieManager.getInstance().getCookie("https://gemini.google.com").orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (raw.contains("__Secure-1PSID=")) return true
        return p.getBoolean("web_signed_in", false)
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
        return if (isUsingDirectApi(context)) "gemini-4-neon · api"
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
        bgPageReady = false
        bgCurrentUrl = GEMINI_TASKS_URL
        mainHandler.post {
            try {
                bgWebView?.loadUrl(GEMINI_TASKS_URL)
            } catch (_: Exception) {
            }
        }
    }

    fun resetSession(activity: Activity) {
        apiHistory.clear()
        stopActiveTask()
        bgCurrentUrl = GEMINI_TASKS_URL
        bgPageReady = false
        mainHandler.post {
            try {
                bgWebView?.loadUrl(GEMINI_TASKS_URL)
            } catch (_: Exception) {
            }
        }
    }

    /** Loads a specific saved Gemini Tasks thread URL into the background WebView. */
    fun loadTaskUrl(url: String) {
        val target = if (url.startsWith("https://gemini.google.com/")) url else GEMINI_TASKS_URL
        if (target == bgCurrentUrl && bgPageReady) return
        bgCurrentUrl = target
        bgPageReady = false
        mainHandler.post {
            try {
                bgWebView?.loadUrl(target)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Attaches the full-viewport background WebView at index 0 behind the opaque native Studio UI.
     * Keeping it full-size, VISIBLE, and alpha=1f behind the opaque native layer prevents Chromium
     * from throttling timers, Quill editors, or MutationObservers while keeping the website invisible.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun attachBackgroundHost(activity: Activity, hostFrame: FrameLayout, initialUrl: String = GEMINI_TASKS_URL) {
        detachBackgroundHost()
        bgHostActivity = activity
        val targetUrl = if (initialUrl.startsWith("https://gemini.google.com/")) initialUrl else GEMINI_TASKS_URL
        bgCurrentUrl = targetUrl
        bgPageReady = false

        val ua = getDeviceUserAgent(activity)
        val wv = WebView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            visibility = View.VISIBLE
            alpha = 1.0f
            isFocusable = true
            isFocusableInTouchMode = true
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.userAgentString = ua
            settings.setSupportMultipleWindows(false)
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(TasksJsBridge(), "StudioBridge")

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                    val u = req?.url?.toString().orEmpty()
                    if (u.contains("accounts.google.com")) {
                        val cur = activeReq
                        if (cur != null && !cur.finished) {
                            cur.finished = true
                            activeReq = null
                            mainHandler.post { cur.onAuthRequired() }
                        }
                        return true
                    }
                    return false
                }

                override fun onPageFinished(v: WebView?, url: String?) {
                    val u = url.orEmpty()
                    if (u.contains("accounts.google.com")) {
                        val cur = activeReq
                        if (cur != null && !cur.finished) {
                            cur.finished = true
                            activeReq = null
                            mainHandler.post { cur.onAuthRequired() }
                        }
                        return
                    }
                    if (u.contains("gemini.google.com")) {
                        bgCurrentUrl = u
                        bgPageReady = true
                        val rawCookie = try {
                            CookieManager.getInstance().getCookie("https://gemini.google.com").orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                        if (rawCookie.contains("__Secure-1PSID=")) {
                            markWebSignedIn(activity)
                        }
                        v?.evaluateJavascript(WARMUP_TASKS_AND_NEON_JS, null)
                        val cur = activeReq
                        if (cur != null && !cur.finished) {
                            if (cur.submitted) {
                                // Page navigated after submission (e.g. /tasks -> /tasks/<id>): re-attach reply observer
                                resumeObservingInBackgroundWebView(cur)
                            } else {
                                // Page finished loading or redirected before submission: (re-)dispatch prompt script cleanly
                                dispatchToBackgroundWebView(cur)
                            }
                        }
                    }
                }
            }
            loadUrl(targetUrl)
        }

        bgWebView = wv
        hostFrame.addView(wv, 0)
    }

    fun detachBackgroundHost() {
        stopActiveTask()
        val wv = bgWebView
        bgWebView = null
        bgHostActivity = null
        bgPageReady = false
        if (wv != null) {
            try {
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            } catch (_: Exception) {
            }
        }
    }

    fun hasBackgroundHost(): Boolean = bgWebView != null

    /** Rebuilds the direct-API conversation when a saved chat is reopened. */
    fun restoreHistory(turns: List<Pair<String, String>>) {
        apiHistory.clear()
        apiHistory.addAll(turns)
    }

    fun stopActiveTask() {
        apiGeneration++
        val cur = activeReq
        if (cur != null) {
            cur.finished = true
            activeReq = null
        }
        mainHandler.post {
            try {
                bgWebView?.evaluateJavascript(
                    "(function(){ try { if (window.__xcluiceStopTask) window.__xcluiceStopTask(); } catch(e){} })();",
                    null
                )
            } catch (_: Exception) {
            }
        }
    }

    private class TasksJsBridge {
        @JavascriptInterface
        fun onSubmitted(reqId: String, url: String) {
            mainHandler.post {
                val cur = activeReq ?: return@post
                if (cur.reqId != reqId || cur.finished) return@post
                cur.submitted = true
                cur.alive = true
                if (url.startsWith("https://gemini.google.com/")) {
                    bgCurrentUrl = url
                }
            }
        }

        @JavascriptInterface
        fun onStep(reqId: String, label: String, status: String) {
            mainHandler.post {
                val cur = activeReq ?: return@post
                if (cur.reqId != reqId || cur.finished) return@post
                cur.alive = true
                val clean = label.trim()
                if (clean.isNotEmpty()) cur.onStep(clean, status)
            }
        }

        @JavascriptInterface
        fun onStream(reqId: String, text: String, url: String, title: String) {
            mainHandler.post {
                val cur = activeReq ?: return@post
                if (cur.reqId != reqId || cur.finished) return@post
                cur.submitted = true
                cur.alive = true
                if (url.startsWith("https://gemini.google.com/")) {
                    bgCurrentUrl = url
                }
                cur.onStreamText(text)
            }
        }

        @JavascriptInterface
        fun onComplete(reqId: String, text: String, url: String, title: String, cid: String, rid: String, rcid: String) {
            mainHandler.post {
                val cur = activeReq ?: return@post
                if (cur.reqId != reqId || cur.finished) return@post
                cur.finished = true
                activeReq = null
                val finalCid = when {
                    cid.isNotBlank() -> cid
                    url.startsWith("https://gemini.google.com/") -> url
                    else -> bgCurrentUrl
                }
                if (url.startsWith("https://gemini.google.com/")) bgCurrentUrl = url
                cur.onComplete(
                    text,
                    StudioGeminiMeta(
                        cid = finalCid,
                        rid = rid,
                        rcid = rcid,
                        contextToken = title.trim()
                    )
                )
            }
        }

        @JavascriptInterface
        fun onAuthRequired(reqId: String) {
            mainHandler.post {
                val cur = activeReq ?: return@post
                if (cur.reqId != reqId || cur.finished) return@post
                cur.finished = true
                activeReq = null
                cur.onAuthRequired()
            }
        }

        @JavascriptInterface
        fun onNeedNavigateToTasks(reqId: String) {
            mainHandler.post {
                val cur = activeReq ?: return@post
                if (cur.reqId != reqId || cur.finished) return@post
                cur.dispatched = false
                cur.submitted = false
                bgPageReady = false
                bgCurrentUrl = GEMINI_TASKS_URL
                cur.onStep("Switching to Google Gemini Tasks", "running")
                try {
                    bgWebView?.loadUrl(GEMINI_TASKS_URL)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun onError(reqId: String, message: String) {
            mainHandler.post {
                val cur = activeReq ?: return@post
                if (cur.reqId != reqId || cur.finished) return@post
                cur.finished = true
                activeReq = null
                cur.onError(message.ifBlank { "Gemini Tasks could not complete this request." })
            }
        }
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
                            bgPageReady = false
                            bgCurrentUrl = GEMINI_TASKS_URL
                            try {
                                bgWebView?.loadUrl(GEMINI_TASKS_URL)
                            } catch (_: Exception) {
                            }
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

    /**
     * Runs a task exclusively via:
     * - Default: Background Google Gemini Tasks agent (https://gemini.google.com/tasks) + Gemini 4 Neon
     *   with real WebView focus handoff, passive XHR + fetch stream tap, Shadow-DOM/iframe DOM-to-Markdown
     *   extraction, and automatic observer re-attachment across /tasks -> /tasks/<id> navigations.
     * - Optional API Key: Direct Gemini 4 Neon REST API (gemini-4-neon)
     */
    fun streamPrompt(
        activity: Activity,
        prompt: String,
        meta: StudioGeminiMeta,
        onStep: (String, String) -> Unit = { _, _ -> },
        onStreamText: (String) -> Unit,
        onComplete: (String, StudioGeminiMeta) -> Unit,
        onAuthRequired: () -> Unit = {},
        onError: (String) -> Unit
    ) {
        val apiKey = getApiKey(activity)
        if (apiKey.isNotBlank()) {
            streamViaDirectNeonApi(apiKey, prompt, onStep, onStreamText, onComplete, onError)
            return
        }

        if (!isSignedIn(activity)) {
            onAuthRequired()
            return
        }

        val wv = bgWebView
        if (wv == null) {
            onError("Background Gemini Tasks engine is initializing. Please retry.")
            return
        }

        stopActiveTask()
        val reqId = UUID.randomUUID().toString().take(8)
        val req = ActiveTaskRequest(
            reqId = reqId,
            prompt = prompt,
            meta = meta,
            onStep = onStep,
            onStreamText = onStreamText,
            onComplete = onComplete,
            onAuthRequired = onAuthRequired,
            onError = onError
        )
        activeReq = req

        // Without this, a page that never loads leaves the task spinning forever.
        mainHandler.postDelayed({
            if (activeReq === req && !req.alive && !req.finished) {
                req.finished = true
                activeReq = null
                bgPageReady = false
                req.onError("Gemini Tasks did not respond. Check your internet connection and try again.")
            }
        }, 45_000L)

        val targetUrl = if (meta.cid.startsWith("https://gemini.google.com/")) meta.cid else GEMINI_TASKS_URL
        val liveUrl = wv.url.orEmpty()

        // If switching to a different saved task URL or page isn't on gemini.google.com yet, load first
        if ((targetUrl != bgCurrentUrl && meta.cid.startsWith("https://gemini.google.com/")) || !liveUrl.contains("gemini.google.com")) {
            bgCurrentUrl = targetUrl
            bgPageReady = false
            onStep("Loading Google Gemini Tasks...", "running")
            wv.loadUrl(targetUrl)
            return
        }

        // If page is still mid-load, wait for onPageFinished (with a 4s fallback if progress is already complete)
        if (!bgPageReady) {
            onStep("Loading Google Gemini Tasks...", "running")
            mainHandler.postDelayed({
                if (activeReq === req && !req.dispatched && !req.finished) {
                    dispatchToBackgroundWebView(req)
                }
            }, 4000L)
            return
        }

        dispatchToBackgroundWebView(req)
    }

    private fun dispatchToBackgroundWebView(req: ActiveTaskRequest) {
        val wv = bgWebView ?: return
        req.dispatched = true
        val promptJson = JSONObject.quote(req.prompt)
        val reqIdJson = JSONObject.quote(req.reqId)
        val js = buildRunTaskJs(reqIdJson, promptJson)
        mainHandler.post {
            try {
                // Give bgWebView real Android View focus briefly so Chromium/Quill accepts input reliably
                val act = bgHostActivity
                if (act != null) {
                    val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    act.currentFocus?.let { focused ->
                        imm?.hideSoftInputFromWindow(focused.windowToken, 0)
                        focused.clearFocus()
                    }
                }
                wv.requestFocus()
                wv.evaluateJavascript(js, null)
            } catch (e: Exception) {
                if (!req.finished) {
                    req.finished = true
                    activeReq = null
                    req.onError(e.message ?: "Failed to dispatch Gemini Task")
                }
            }
        }
    }

    private fun resumeObservingInBackgroundWebView(req: ActiveTaskRequest) {
        val wv = bgWebView ?: return
        val reqIdJson = JSONObject.quote(req.reqId)
        val promptJson = JSONObject.quote(req.prompt)
        val js = buildObserveOnlyJs(reqIdJson, promptJson)
        mainHandler.post {
            try {
                wv.evaluateJavascript(js, null)
            } catch (_: Exception) {
            }
        }
    }

    private fun streamViaDirectNeonApi(
        apiKey: String,
        prompt: String,
        onStep: (String, String) -> Unit,
        onStreamText: (String) -> Unit,
        onComplete: (String, StudioGeminiMeta) -> Unit,
        onError: (String) -> Unit
    ) {
        val generation = ++apiGeneration
        fun deliver(block: () -> Unit) {
            mainHandler.post { if (generation == apiGeneration) block() }
        }
        val history = ArrayList(apiHistory)
        deliver { onStep("Running Gemini 4 Neon API", "running") }
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                val contents = JSONArray()
                for ((role, msg) in history) {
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
                    "https://generativelanguage.googleapis.com/v1beta/models/$NEON_MODEL_ID:generateContent"
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 20_000
                    readTimeout = 120_000
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("x-goog-api-key", apiKey)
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
                    deliver { onError(errMsg ?: "Gemini 4 Neon API returned HTTP $code") }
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
                        val part = parts.optJSONObject(i) ?: continue
                        if (!part.optBoolean("thought", false)) sb.append(part.optString("text", ""))
                    }
                }
                val reply = sb.toString().trim()
                if (reply.isBlank()) {
                    deliver { onError("Gemini 4 Neon returned an empty response.") }
                    return@execute
                }
                deliver {
                    apiHistory.add("user" to prompt)
                    apiHistory.add("model" to reply)
                    onStreamText(reply)
                    onComplete(reply, StudioGeminiMeta())
                }
            } catch (e: Exception) {
                deliver { onError(e.message ?: "Network error reaching Gemini 4 Neon API") }
            } finally {
                conn?.disconnect()
            }
        }
    }

    /**
     * Passive read-only observer for BOTH XMLHttpRequest (used by Google Wiz / Closure XhrIo on gemini.google.com/tasks)
     * and window.fetch. Never sends any requests itself — only reads Gemini Tasks' own streamed responses.
     */
    private const val SHARED_NET_TAP_JS = """
  function installPassiveNetworkTap() {
    if (window.__xcluiceNetTapInstalled) return;
    window.__xcluiceNetTapInstalled = true;
    window.__xcluiceNetReply = window.__xcluiceNetReply || '';
    window.__xcluiceNetUpdatedAt = window.__xcluiceNetUpdatedAt || 0;

    function parseGeminiStreamChunk(line) {
      var t = (line || '').trim();
      if (!t || t === ")]}'" || /^\d+$/.test(t) || t[0] !== '[') return;
      try {
        var env = JSON.parse(t);
        for (var i = 0; i < env.length; i++) {
          var part = env[i];
          if (!Array.isArray(part) || typeof part[2] !== 'string') continue;
          var pj = null;
          try { pj = JSON.parse(part[2]); } catch(e) { continue; }
          var cands = pj && pj[4];
          if (Array.isArray(cands) && cands.length > 0 && Array.isArray(cands[0])) {
            var c0 = cands[0];
            var txt = (Array.isArray(c0[1]) && typeof c0[1][0] === 'string') ? c0[1][0] : '';
            if (txt.indexOf('googleusercontent.com/card_content/') !== -1 && Array.isArray(c0[22]) && c0[22][0]) {
              txt = c0[22][0];
            }
            txt = txt.replace(/https?:\/\/googleusercontent\.com\/(?:\w+\/)+\d+\n*/g, '').trim();
            if (txt && txt.length >= (window.__xcluiceNetReply || '').length * 0.5) {
              window.__xcluiceNetReply = txt;
              window.__xcluiceNetUpdatedAt = Date.now();
            }
          }
        }
      } catch(e) {}
    }

    function isTargetUrl(u) {
      if (!u) return false;
      return u.indexOf('StreamGenerate') !== -1 ||
        u.indexOf('batchexecute') !== -1 ||
        u.indexOf('BardFrontendService') !== -1 ||
        u.indexOf('Task') !== -1 ||
        u.indexOf('task') !== -1;
    }

    // 1. Hook XMLHttpRequest (Google Wiz / Angular XhrIo primary transport)
    if (typeof XMLHttpRequest !== 'undefined' && XMLHttpRequest.prototype) {
      var origOpen = XMLHttpRequest.prototype.open;
      var origSend = XMLHttpRequest.prototype.send;
      XMLHttpRequest.prototype.open = function(method, url) {
        try { this.__xcluiceUrl = typeof url === 'string' ? url : String(url || ''); } catch(e) {}
        return origOpen.apply(this, arguments);
      };
      XMLHttpRequest.prototype.send = function() {
        var xhr = this;
        var u = xhr.__xcluiceUrl || '';
        if (isTargetUrl(u)) {
          var parsedLen = 0;
          var onData = function() {
            try {
              if (xhr.responseType && xhr.responseType !== '' && xhr.responseType !== 'text') return;
              var raw = xhr.responseText || '';
              if (raw.length <= parsedLen) return;
              parsedLen = raw.length;
              var lines = raw.split('\n');
              for (var k = 0; k < lines.length; k++) parseGeminiStreamChunk(lines[k]);
            } catch(e) {}
          };
          try {
            xhr.addEventListener('progress', onData);
            xhr.addEventListener('load', onData);
          } catch(e) {}
        }
        return origSend.apply(this, arguments);
      };
    }

    // 2. Hook window.fetch as well
    if (typeof window.fetch === 'function') {
      var origFetch = window.fetch.bind(window);
      window.fetch = function() {
        var args = arguments;
        var reqUrl = '';
        try {
          reqUrl = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url ? args[0].url : '');
        } catch(e) {}
        var p = origFetch.apply(window, args);
        if (isTargetUrl(reqUrl)) {
          p.then(function(res) {
            try {
              var clone = res.clone();
              if (clone.body && clone.body.getReader) {
                var reader = clone.body.getReader();
                var dec = new TextDecoder('utf-8');
                var buf = '';
                function pump() {
                  reader.read().then(function(step) {
                    if (step.done) {
                      if (buf) parseGeminiStreamChunk(buf);
                      return;
                    }
                    buf += dec.decode(step.value, { stream: true });
                    var lines = buf.split('\n');
                    buf = lines.pop() || '';
                    for (var k = 0; k < lines.length; k++) parseGeminiStreamChunk(lines[k]);
                    pump();
                  }).catch(function(){});
                }
                pump();
              }
            } catch(e) {}
          }).catch(function(){});
        }
        return p;
      };
    }
  }
"""

    private const val WARMUP_TASKS_AND_NEON_JS = """
(function(){
  try {
$SHARED_NET_TAP_JS
    installPassiveNetworkTap();

    var tries = 0;
    function warm() {
      tries++;
      var tabs = document.querySelectorAll('button, [role="button"], [role="tab"], a');
      for (var i = 0; i < tabs.length; i++) {
        var t = (tabs[i].innerText || tabs[i].getAttribute('aria-label') || '').trim();
        if (t === 'Task' || t === 'Tasks') {
          var sel = tabs[i].getAttribute('aria-selected') || tabs[i].getAttribute('aria-pressed');
          if (sel === 'false') tabs[i].click();
        }
      }
      if (!window.__xcluiceNeonLocked) {
        var btns = document.querySelectorAll('button, [role="button"]');
        for (var j = 0; j < btns.length; j++) {
          var txt = (btns[j].innerText || '').trim().toLowerCase();
          if (!txt || txt.length > 36) continue;
          if (txt.indexOf('neon') !== -1) {
            window.__xcluiceNeonLocked = true;
            return;
          }
          if (txt.indexOf('hydrogen') !== -1 || txt.indexOf('flash') !== -1 || txt.indexOf('fast') !== -1 || txt.indexOf('pro') !== -1) {
            btns[j].click();
            setTimeout(function() {
              var opts = document.querySelectorAll('[role="menuitem"], [role="option"], button');
              for (var k = 0; k < opts.length; k++) {
                if ((opts[k].innerText || '').toLowerCase().indexOf('neon') !== -1) {
                  opts[k].click();
                  window.__xcluiceNeonLocked = true;
                  break;
                }
              }
            }, 180);
            return;
          }
        }
      }
      if (tries < 6 && !window.__xcluiceNeonLocked) setTimeout(warm, 250);
    }
    setTimeout(warm, 180);
  } catch(e){}
})();
"""

    private const val SHARED_REPLY_HELPERS_JS = """
$SHARED_NET_TAP_JS

  function queryAllDeep(selector, root) {
    var out = [];
    var seen = new Set();
    function walk(node) {
      if (!node || !node.querySelectorAll) return;
      try {
        var matched = node.querySelectorAll(selector);
        for (var i = 0; i < matched.length; i++) {
          if (!seen.has(matched[i])) {
            seen.add(matched[i]);
            out.push(matched[i]);
          }
        }
      } catch(e) {}
      var all = [];
      try { all = node.querySelectorAll('*'); } catch(e) {}
      for (var j = 0; j < all.length; j++) {
        if (all[j].shadowRoot) walk(all[j].shadowRoot);
        if (all[j].tagName === 'IFRAME') {
          try {
            if (all[j].contentDocument) walk(all[j].contentDocument);
          } catch(e) {}
        }
      }
    }
    walk(root || document);
    return out;
  }

  function isVisibleEl(el) {
    if (!el) return false;
    try {
      var st = window.getComputedStyle(el);
      if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) === 0) return false;
      var r = el.getBoundingClientRect();
      return r.width > 1 && r.height > 1;
    } catch(e) { return false; }
  }

  function cleanText(raw) {
    return (raw || '').replace(/\r\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
  }

  function domToMarkdown(root) {
    if (!root) return '';
    function walk(node, listDepth) {
      if (!node) return '';
      if (node.nodeType === 3) return node.nodeValue || '';
      if (node.nodeType !== 1) return '';
      var tag = (node.tagName || '').toLowerCase();
      if (tag === 'button' || tag === 'svg' || tag === 'style' || tag === 'script' || tag === 'mat-icon') return '';
      if (node.getAttribute && node.getAttribute('aria-hidden') === 'true') return '';
      var cls = (node.className || '').toString().toLowerCase();
      if (cls.indexOf('code-block-decoration') !== -1 || cls.indexOf('response-footer') !== -1 || cls.indexOf('action-button') !== -1) return '';

      if (tag === 'br') return '\n';
      if (tag === 'hr') return '\n---\n';

      if (tag === 'pre') {
        var codeEl = node.querySelector('code');
        var lang = '';
        if (codeEl && codeEl.className) {
          var m = codeEl.className.toString().match(/language-([a-zA-Z0-9_+#-]+)/);
          if (m) lang = m[1];
        }
        var rawCode = (codeEl ? codeEl.textContent : node.textContent) || '';
        return '\n```' + lang + '\n' + rawCode.replace(/^\n+|\n+$/g, '') + '\n```\n';
      }

      if (tag === 'code') {
        var cTxt = (node.textContent || '').trim();
        return cTxt ? ('`' + cTxt + '`') : '';
      }

      if (tag === 'table') {
        var rows = node.querySelectorAll('tr');
        var mdRows = [];
        for (var r = 0; r < rows.length; r++) {
          var cells = rows[r].querySelectorAll('th, td');
          var line = [];
          for (var c = 0; c < cells.length; c++) {
            line.push((cells[c].innerText || cells[c].textContent || '').replace(/\s+/g, ' ').trim());
          }
          if (line.length > 0) {
            mdRows.push('| ' + line.join(' | ') + ' |');
            if (r === 0) {
              mdRows.push('| ' + line.map(function(){ return '---'; }).join(' | ') + ' |');
            }
          }
        }
        return mdRows.length ? ('\n' + mdRows.join('\n') + '\n') : '';
      }

      var children = '';
      var list = node.childNodes || [];
      for (var i = 0; i < list.length; i++) {
        children += walk(list[i], (tag === 'ul' || tag === 'ol') ? listDepth + 1 : listDepth);
      }
      if (node.shadowRoot) {
        var sList = node.shadowRoot.childNodes || [];
        for (var s = 0; s < sList.length; s++) {
          children += walk(sList[s], listDepth);
        }
      }

      if (tag === 'h1') return '\n# ' + children.trim() + '\n';
      if (tag === 'h2') return '\n## ' + children.trim() + '\n';
      if (tag === 'h3') return '\n### ' + children.trim() + '\n';
      if (tag === 'h4' || tag === 'h5' || tag === 'h6') return '\n#### ' + children.trim() + '\n';
      if (tag === 'strong' || tag === 'b') {
        var st = children.trim();
        return st ? ('**' + st + '**') : '';
      }
      if (tag === 'em' || tag === 'i') {
        var em = children.trim();
        return em ? ('*' + em + '*') : '';
      }
      if (tag === 'del' || tag === 's') {
        var dl = children.trim();
        return dl ? ('~~' + dl + '~~') : '';
      }
      if (tag === 'a') {
        var href = node.getAttribute('href') || '';
        var lbl = children.trim();
        if (href && href.indexOf('http') === 0 && lbl) return '[' + lbl + '](' + href + ')';
        return lbl;
      }
      if (tag === 'blockquote') {
        var bq = children.trim().split('\n').map(function(l){ return '> ' + l; }).join('\n');
        return '\n' + bq + '\n';
      }
      if (tag === 'li') {
        var pad = '';
        for (var d = 1; d < listDepth; d++) pad += '  ';
        var parentTag = node.parentElement ? node.parentElement.tagName.toLowerCase() : 'ul';
        if (parentTag === 'ol') {
          var idx = 1;
          var prev = node.previousElementSibling;
          while (prev) { if (prev.tagName.toLowerCase() === 'li') idx++; prev = prev.previousElementSibling; }
          return '\n' + pad + idx + '. ' + children.trim();
        }
        return '\n' + pad + '- ' + children.trim();
      }
      if (tag === 'ul' || tag === 'ol') return '\n' + children.trim() + '\n';
      if (tag === 'p') return '\n' + children.trim() + '\n';
      return children;
    }
    var md = cleanText(walk(root, 0));
    return md || cleanText(root.innerText || root.textContent || '');
  }

  var RESPONSE_SELECTORS = [
    'model-response .markdown',
    'model-response .model-response-text',
    'model-response message-content',
    'model-response',
    '[data-message-author-role="model"]',
    '.response-container-content .markdown',
    '.response-container-content',
    'message-content .markdown',
    'message-content',
    'structured-content-container',
    'response-container',
    '[class*="task-result"]',
    '[class*="task-output"]',
    '[class*="final-response"]',
    '[class*="agent-response"]',
    '[class*="markdown-main-panel"]',
    'main .markdown',
    'main [class*="markdown"]'
  ];

  var UI_CHROME_SKIP = {
    'show thinking': 1, 'hide thinking': 1, 'thinking': 1, 'thinking...': 1,
    'stop': 1, 'cancel': 1, 'gemini': 1, 'ask gemini': 1, 'task': 1, 'tasks': 1,
    'neon': 1, 'gemini 4 neon': 1, 'copy': 1, 'share': 1, 'redo': 1,
    'good response': 1, 'bad response': 1, 'sources': 1, 'more': 1,
    'new chat': 1, 'new task': 1, 'settings': 1, 'sign in': 1
  };

  function collectResponseSnapshot() {
    var seenTexts = {};
    for (var i = 0; i < RESPONSE_SELECTORS.length; i++) {
      var list = queryAllDeep(RESPONSE_SELECTORS[i]);
      for (var j = 0; j < list.length; j++) {
        var md = domToMarkdown(list[j]);
        if (md) seenTexts[md] = true;
      }
    }
    return seenTexts;
  }

  // Pierces Shadow DOM & same-origin iframes (unlike plain root.innerText) while skipping nav/chrome/composer
  function collectDeepTextLines() {
    var root = document.querySelector('main, [role="main"]') || document.body;
    var lines = {};
    if (!root) return lines;
    function walkText(node) {
      if (!node) return;
      if (node.nodeType === 3) {
        var parts = (node.nodeValue || '').split('\n');
        for (var i = 0; i < parts.length; i++) {
          var s = parts[i].trim();
          if (s) lines[s] = true;
        }
        return;
      }
      if (node.nodeType !== 1) return;
      var tag = (node.tagName || '').toLowerCase();
      if (tag === 'script' || tag === 'style' || tag === 'svg' || tag === 'nav' || tag === 'aside' || tag === 'button' || tag === 'textarea' || tag === 'rich-textarea') return;
      if (node.getAttribute && node.getAttribute('contenteditable') === 'true') return;
      if (node.shadowRoot) walkText(node.shadowRoot);
      if (tag === 'iframe') {
        try { if (node.contentDocument && node.contentDocument.body) walkText(node.contentDocument.body); } catch(e) {}
      }
      var kids = node.childNodes || [];
      for (var k = 0; k < kids.length; k++) walkText(kids[k]);
    }
    walkText(root);
    return lines;
  }

  function extractDeepDiffReply(baseLines, promptNorm) {
    var root = document.querySelector('main, [role="main"]') || document.body;
    if (!root) return '';
    var promptLines = {};
    var pSplit = (promptNorm || '').split('\n');
    for (var p = 0; p < pSplit.length; p++) {
      var ps = pSplit[p].trim();
      if (ps) promptLines[ps] = true;
    }
    var kept = [];
    var seen = {};
    function walkText(node) {
      if (!node) return;
      if (node.nodeType === 3) {
        var parts = (node.nodeValue || '').split('\n');
        for (var i = 0; i < parts.length; i++) {
          var s = parts[i].trim();
          if (s.length < 2) continue;
          if (baseLines && baseLines[s]) continue;
          if (promptLines[s] || s === promptNorm) continue;
          if (UI_CHROME_SKIP[s.toLowerCase()]) continue;
          if (seen[s]) continue;
          seen[s] = true;
          kept.push(s);
        }
        return;
      }
      if (node.nodeType !== 1) return;
      var tag = (node.tagName || '').toLowerCase();
      if (tag === 'script' || tag === 'style' || tag === 'svg' || tag === 'nav' || tag === 'aside' || tag === 'button' || tag === 'textarea' || tag === 'rich-textarea' || tag === 'mat-icon') return;
      if (node.getAttribute && (node.getAttribute('contenteditable') === 'true' || node.getAttribute('aria-hidden') === 'true')) return;
      if (node.shadowRoot) walkText(node.shadowRoot);
      if (tag === 'iframe') {
        try { if (node.contentDocument && node.contentDocument.body) walkText(node.contentDocument.body); } catch(e) {}
      }
      var kids = node.childNodes || [];
      for (var k = 0; k < kids.length; k++) walkText(kids[k]);
    }
    walkText(root);
    return kept.join('\n').trim();
  }

  function extractLatestReply(baseSnapshot, baseLines, promptNorm, sendStartedAt) {
    // 1. Prefer passive XHR / fetch stream capture (already raw Markdown from Gemini Tasks)
    if (window.__xcluiceNetReply && window.__xcluiceNetUpdatedAt >= sendStartedAt) {
      var netTxt = cleanText(window.__xcluiceNetReply);
      if (netTxt && (!baseSnapshot || !baseSnapshot[netTxt])) return netTxt;
    }
    // 2. Check ALL deep DOM + Shadow DOM + iframe response selectors (do not stop on an empty skeleton)
    var bestDom = '';
    for (var i = 0; i < RESPONSE_SELECTORS.length; i++) {
      var list = queryAllDeep(RESPONSE_SELECTORS[i]);
      if (!list || list.length === 0) continue;
      for (var j = list.length - 1; j >= 0; j--) {
        var md = domToMarkdown(list[j]);
        if (!md || md.length < 2) continue;
        if (md === promptNorm || UI_CHROME_SKIP[md.toLowerCase()]) continue;
        if (baseSnapshot && baseSnapshot[md]) continue;
        if (md.length > bestDom.length) bestDom = md;
        break;
      }
    }
    if (bestDom) return bestDom;
    // 3. Universal Shadow-DOM + iframe text-diff fallback for custom Gemini Tasks layouts
    var diff = extractDeepDiffReply(baseLines, promptNorm);
    if (diff && diff.length >= 2) return diff;
    return '';
  }

  function extractLiveAgentStep() {
    var sels = [
      '[class*="thought"] header',
      '[class*="task-step"]',
      '[class*="step-title"]',
      '[class*="status-text"]',
      '[class*="progress"] [class*="label"]',
      '[role="status"]',
      'mat-expansion-panel-header'
    ];
    for (var i = 0; i < sels.length; i++) {
      var els = queryAllDeep(sels[i]);
      if (els && els.length > 0) {
        var el = els[els.length - 1];
        if (!isVisibleEl(el)) continue;
        var txt = (el.innerText || '').replace(/\s+/g, ' ').trim();
        if (txt.length >= 4 && txt.length <= 96) return txt;
      }
    }
    return '';
  }

  function isStillGenerating() {
    var stops = queryAllDeep('button[aria-label*="Stop" i], button[aria-label*="Cancel" i]');
    for (var i = 0; i < stops.length; i++) {
      if (isVisibleEl(stops[i])) return true;
    }
    var mainEl = document.querySelector('main, [role="main"]') || document.body;
    var busyEls = queryAllDeep('[aria-busy="true"], mat-progress-bar, mat-spinner, .streaming', mainEl);
    for (var j = 0; j < busyEls.length; j++) {
      if (isVisibleEl(busyEls[j])) return true;
    }
    return false;
  }
"""

    private fun buildObserveOnlyJs(reqIdJson: String, promptJson: String): String = """
(function(){
  var reqId = $reqIdJson;
  var promptText = $promptJson;
  var promptNorm = (promptText || '').trim();
  var startedAt = Date.now();

  function stopPrev() {
    if (window.__xcluicePollTimer) { clearInterval(window.__xcluicePollTimer); window.__xcluicePollTimer = null; }
    if (window.__xcluiceSendTimer) { clearInterval(window.__xcluiceSendTimer); window.__xcluiceSendTimer = null; }
    if (window.__xcluiceObserver) { try { window.__xcluiceObserver.disconnect(); } catch(e){} window.__xcluiceObserver = null; }
  }
  stopPrev();

$SHARED_REPLY_HELPERS_JS
  installPassiveNetworkTap();

  var lastReply = '';
  var lastStep = '';
  var stableTicks = 0;
  var busyStableTicks = 0;

  function tick() {
    var elapsed = Date.now() - startedAt;
    var step = extractLiveAgentStep();
    if (step && step !== lastStep) {
      lastStep = step;
      try { window.StudioBridge.onStep(reqId, step, 'running'); } catch(e){}
    }
    var reply = extractLatestReply(null, null, promptNorm, 0);
    var busy = isStillGenerating();
    if (reply && reply !== lastReply) {
      lastReply = reply;
      stableTicks = 0;
      busyStableTicks = 0;
      try { window.StudioBridge.onStream(reqId, reply, location.href, document.title || ''); } catch(e){}
    } else if (lastReply) {
      if (!busy) {
        stableTicks++;
        if (stableTicks >= 9) {
          stopPrev();
          try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
          return;
        }
      } else {
        busyStableTicks++;
        if (busyStableTicks >= 64) {
          stopPrev();
          try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
          return;
        }
      }
    }
    if (elapsed > 240000) {
      stopPrev();
      if (lastReply) {
        try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
      } else {
        try { window.StudioBridge.onError(reqId, 'Gemini Task finished in the background, but no text output appeared. Tap Inspect Page to view.'); } catch(e){}
      }
    }
  }

  window.__xcluicePollTimer = setInterval(tick, 280);
  try {
    window.__xcluiceObserver = new MutationObserver(function() {
      var r = extractLatestReply(null, null, promptNorm, 0);
      if (r && r !== lastReply) {
        lastReply = r;
        stableTicks = 0;
        busyStableTicks = 0;
        try { window.StudioBridge.onStream(reqId, r, location.href, document.title || ''); } catch(e){}
      }
    });
    window.__xcluiceObserver.observe(document.body, { childList: true, subtree: true, characterData: true });
  } catch(e){}
})();
""".trimIndent()

    private fun buildRunTaskJs(
        reqIdJson: String,
        promptJson: String
    ): String = """
(function(){
  var reqId = $reqIdJson;
  var promptText = $promptJson;
  var promptNorm = (promptText || '').trim();

  function stopPrev() {
    if (window.__xcluicePollTimer) { clearInterval(window.__xcluicePollTimer); window.__xcluicePollTimer = null; }
    if (window.__xcluiceSendTimer) { clearInterval(window.__xcluiceSendTimer); window.__xcluiceSendTimer = null; }
    if (window.__xcluiceObserver) { try { window.__xcluiceObserver.disconnect(); } catch(e){} window.__xcluiceObserver = null; }
  }

  window.__xcluiceStopTask = function() {
    stopPrev();
    try {
      var stopBtn = document.querySelector('button[aria-label*="Stop" i], button[aria-label*="Cancel" i]');
      if (stopBtn) stopBtn.click();
    } catch(e){}
  };

  stopPrev();

  function bridgeStep(label, status) {
    try { window.StudioBridge.onStep(reqId, label, status); } catch(e){}
  }

$SHARED_REPLY_HELPERS_JS
  installPassiveNetworkTap();

  function findEditor() {
    var sels = [
      'div.ql-editor[contenteditable]',
      'rich-textarea [contenteditable]',
      '[role="textbox"][contenteditable]',
      '[role="textbox"]',
      '[contenteditable="true"]',
      '[contenteditable="plaintext-only"]',
      'textarea',
      'input[type="text"]'
    ];
    for (var i = 0; i < sels.length; i++) {
      var list = queryAllDeep(sels[i]);
      for (var j = 0; j < list.length; j++) {
        var el = list[j];
        if (!el || el.disabled || el.readOnly) continue;
        if (el.getAttribute && el.getAttribute('contenteditable') === 'false') continue;
        if (isVisibleEl(el)) return el;
      }
    }
    for (var k = 0; k < 5; k++) {
      var any = queryAllDeep(sels[k]);
      if (any && any.length > 0) return any[0];
    }
    return null;
  }

  function tryOpenTasksComposerOrDismissGate() {
    var btns = queryAllDeep('button, [role="button"], a');
    var targets = [
      'new task', 'create task', 'start a task', 'create a task',
      'get started', 'continue', 'try now', 'i agree', 'accept all', 'got it'
    ];
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (!b || b.dataset && b.dataset.xcluiceAutoClicked) continue;
      if (!isVisibleEl(b)) continue;
      var txt = (b.innerText || b.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim().toLowerCase();
      if (!txt || txt.length > 40) continue;
      for (var t = 0; t < targets.length; t++) {
        if (txt === targets[t] || txt.indexOf(targets[t]) === 0) {
          try { if (b.dataset) b.dataset.xcluiceAutoClicked = '1'; } catch(e){}
          try { b.click(); } catch(e){}
          return txt;
        }
      }
    }
    return '';
  }

  function setEditorValue(editor, text) {
    editor.focus();
    if (editor.tagName === 'TEXTAREA' || editor.tagName === 'INPUT') {
      var proto = editor.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var desc = Object.getOwnPropertyDescriptor(proto, 'value');
      if (desc && desc.set) desc.set.call(editor, text);
      else editor.value = text;
      editor.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
      editor.dispatchEvent(new Event('change', { bubbles: true }));
      return;
    }
    try {
      var sel = window.getSelection();
      var range = document.createRange();
      range.selectNodeContents(editor);
      sel.removeAllRanges();
      sel.addRange(range);
    } catch(e) {}
    var inserted = false;
    try { inserted = document.execCommand('insertText', false, text); } catch(e) {}
    if (!inserted || (editor.innerText || '').trim().length === 0) {
      var esc = text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
      var lines = esc.split('\n').map(function(l){ return '<p>' + (l || '<br>') + '</p>'; }).join('');
      editor.innerHTML = lines;
      editor.classList.remove('ql-blank');
      editor.dispatchEvent(new InputEvent('beforeinput', { bubbles: true, cancelable: true, inputType: 'insertText', data: text }));
      editor.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
      editor.dispatchEvent(new Event('change', { bubbles: true }));
    }
  }

  function hasSignInGate() {
    if (location.href.indexOf('accounts.google.com') !== -1) return true;
    var ed = findEditor();
    if (ed) return false;
    var links = queryAllDeep('a, button');
    for (var i = 0; i < links.length; i++) {
      if (!isVisibleEl(links[i])) continue;
      var t = (links[i].innerText || '').trim().toLowerCase();
      if (t === 'sign in' || t === 'sign in to gemini') return true;
    }
    return false;
  }

  function ensureTasksMode() {
    var els = queryAllDeep('button, [role="button"], [role="tab"], a');
    for (var i = 0; i < els.length; i++) {
      var t = (els[i].innerText || els[i].getAttribute('aria-label') || '').trim();
      var href = (els[i].getAttribute('href') || '');
      if (t === 'Task' || t === 'Tasks' || href.indexOf('/tasks') !== -1) {
        var sel = els[i].getAttribute('aria-selected') || els[i].getAttribute('aria-pressed');
        var cls = (els[i].className || '').toString().toLowerCase();
        if (sel === 'false' || (location.pathname.indexOf('/tasks') === -1 && cls.indexOf('active') === -1 && cls.indexOf('selected') === -1)) {
          els[i].click();
          return true;
        }
      }
    }
    return false;
  }

  function ensureNeonModel(cb) {
    if (window.__xcluiceNeonLocked) { cb(); return; }
    var btns = queryAllDeep('button, [role="button"]');
    var picker = null;
    for (var i = 0; i < btns.length; i++) {
      var t = (btns[i].innerText || '').trim().toLowerCase();
      if (!t || t.length > 36) continue;
      if (t.indexOf('neon') !== -1) {
        window.__xcluiceNeonLocked = true;
        cb();
        return;
      }
      if (t.indexOf('hydrogen') !== -1 || t.indexOf('flash') !== -1 || t.indexOf('fast') !== -1 || t.indexOf('pro') !== -1 || t.indexOf('thinking') !== -1) {
        picker = btns[i];
        break;
      }
    }
    if (!picker) { cb(); return; }
    picker.click();
    setTimeout(function() {
      var opts = queryAllDeep('[role="menuitem"], [role="option"], button, [role="button"]');
      var picked = false;
      for (var k = 0; k < opts.length; k++) {
        var ot = (opts[k].innerText || '').toLowerCase();
        if (ot.indexOf('neon') !== -1) {
          opts[k].click();
          window.__xcluiceNeonLocked = true;
          picked = true;
          break;
        }
      }
      if (!picked) { try { document.body.click(); } catch(e){} }
      setTimeout(cb, 100);
    }, 180);
  }

  function findSendButton() {
    var sendSels = [
      'button[aria-label*="Send" i]',
      'button[aria-label*="Submit" i]',
      'button[aria-label*="Run" i]',
      'button.send-button',
      'button[data-test-id*="send" i]'
    ];
    for (var i = 0; i < sendSels.length; i++) {
      var list = queryAllDeep(sendSels[i]);
      for (var k = 0; k < list.length; k++) {
        var b = list[k];
        if (b && !b.disabled && b.getAttribute('aria-disabled') !== 'true') return b;
      }
    }
    var icons = queryAllDeep('mat-icon, span.google-symbols');
    for (var j = 0; j < icons.length; j++) {
      var nm = (icons[j].getAttribute('fonticon') || icons[j].innerText || '').trim().toLowerCase();
      if (nm === 'send' || nm === 'arrow_upward') {
        var btn = icons[j].closest('button, [role="button"]');
        if (btn && !btn.disabled && btn.getAttribute('aria-disabled') !== 'true') return btn;
      }
    }
    return null;
  }

  function submitAndObserve() {
    var editor = findEditor();
    if (!editor) {
      if (hasSignInGate()) {
        try { window.StudioBridge.onAuthRequired(reqId); } catch(e){}
      } else {
        try { window.StudioBridge.onError(reqId, 'Gemini Tasks input box not found on ' + (location.pathname || '/tasks') + '. Tap Inspect Page to check.'); } catch(e){}
      }
      return;
    }

    // Reset passive network buffer and snapshot pre-send DOM state
    window.__xcluiceNetReply = '';
    window.__xcluiceNetUpdatedAt = 0;
    var sendStartedAt = Date.now();
    var initialUrl = location.href;
    var baseSnapshot = collectResponseSnapshot();
    var baseLines = collectDeepTextLines();

    setEditorValue(editor, promptText);

    var sendTries = 0;
    function trySendNow() {
      var btn = findSendButton();
      if (btn) {
        if (window.__xcluiceSendTimer) { clearInterval(window.__xcluiceSendTimer); window.__xcluiceSendTimer = null; }
        btn.click();
        try { window.StudioBridge.onSubmitted(reqId, location.href); } catch(e){}
        startObserving(editor);
        return true;
      }
      sendTries++;
      if (sendTries >= 12) {
        if (window.__xcluiceSendTimer) { clearInterval(window.__xcluiceSendTimer); window.__xcluiceSendTimer = null; }
        try {
          editor.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
          editor.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
        } catch(e){}
        startObserving(editor);
        return true;
      }
      return false;
    }

    function startObserving(edRef) {
      bridgeStep('Running Google Gemini Task · Neon', 'running');
      var startedAt = Date.now();
      var lastReply = '';
      var lastStep = '';
      var stableTicks = 0;
      var busyStableTicks = 0;
      var sawActivity = false;

      function tick() {
        var elapsed = Date.now() - startedAt;
        if (hasSignInGate()) {
          stopPrev();
          try { window.StudioBridge.onAuthRequired(reqId); } catch(e){}
          return;
        }
        // Check if editor cleared or URL changed (proves Gemini Tasks accepted submission)
        var edTxt = edRef ? ((edRef.value !== undefined ? edRef.value : edRef.innerText) || '').trim() : '';
        if (edTxt.length === 0 || location.href !== initialUrl) {
          if (!sawActivity) {
            sawActivity = true;
            try { window.StudioBridge.onSubmitted(reqId, location.href); } catch(e){}
          }
        }

        var step = extractLiveAgentStep();
        if (step && step !== lastStep) {
          lastStep = step;
          sawActivity = true;
          bridgeStep(step, 'running');
        }
        var reply = extractLatestReply(baseSnapshot, baseLines, promptNorm, sendStartedAt);
        var busy = isStillGenerating();
        if (busy) sawActivity = true;

        if (reply && reply !== lastReply) {
          lastReply = reply;
          sawActivity = true;
          stableTicks = 0;
          busyStableTicks = 0;
          try { window.StudioBridge.onStream(reqId, reply, location.href, document.title || ''); } catch(e){}
        } else if (lastReply) {
          if (!busy) {
            stableTicks++;
            if (stableTicks >= 9) {
              stopPrev();
              try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
              return;
            }
          } else {
            // Even if a page spinner lingers, complete once text stops changing for ~18s
            busyStableTicks++;
            if (busyStableTicks >= 64) {
              stopPrev();
              try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
              return;
            }
          }
        }

        if (!sawActivity && elapsed > 15000) {
          stopPrev();
          try { window.StudioBridge.onError(reqId, 'Gemini Tasks did not start the task. Tap Inspect Page to verify your session.'); } catch(e){}
          return;
        }
        if (elapsed > 240000) {
          stopPrev();
          if (lastReply) {
            try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
          } else {
            try { window.StudioBridge.onError(reqId, 'Gemini Task ran in the background, but no reply text appeared. Tap Inspect Page to view.'); } catch(e){}
          }
        }
      }

      window.__xcluicePollTimer = setInterval(tick, 280);
      try {
        window.__xcluiceObserver = new MutationObserver(function() {
          var r = extractLatestReply(baseSnapshot, baseLines, promptNorm, sendStartedAt);
          if (r && r !== lastReply) {
            lastReply = r;
            sawActivity = true;
            stableTicks = 0;
            busyStableTicks = 0;
            try { window.StudioBridge.onStream(reqId, r, location.href, document.title || ''); } catch(e){}
          }
        });
        window.__xcluiceObserver.observe(document.body, { childList: true, subtree: true, characterData: true });
      } catch(e){}
    }

    if (!trySendNow()) {
      window.__xcluiceSendTimer = setInterval(trySendNow, 40);
    }
  }

  var waitStart = Date.now();
  var waitTicks = 0;
  function waitForDom() {
    waitTicks++;
    if (hasSignInGate()) {
      try { window.StudioBridge.onAuthRequired(reqId); } catch(e){}
      return;
    }
    var ed = findEditor();
    if (ed) {
      var modeRes = ensureTasksMode();
      if (modeRes) {
        setTimeout(function() { ensureNeonModel(submitAndObserve); }, 180);
      } else {
        ensureNeonModel(submitAndObserve);
      }
      return;
    }
    if (waitTicks % 8 === 0) {
      var clicked = tryOpenTasksComposerOrDismissGate();
      if (clicked) {
        bridgeStep('Opening Gemini Tasks composer...', 'running');
      }
    }
    if (Date.now() - waitStart > 14000) {
      var path = '';
      var hint = '';
      try {
        path = location.pathname || location.href || '';
        hint = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').trim().slice(0, 72);
      } catch(e){}
      var detail = 'Gemini Tasks composer not ready on ' + (path || '/tasks') + (hint ? (' (' + hint + ')') : '') + '. Tap Inspect Page below to check.';
      try { window.StudioBridge.onError(reqId, detail); } catch(e){}
      return;
    }
    setTimeout(waitForDom, 125);
  }
  waitForDom();
})();
""".trimIndent()
}
