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

    private val executor = Executors.newSingleThreadExecutor()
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
                            if (!cur.dispatched) {
                                dispatchToBackgroundWebView(cur)
                            } else if (cur.submitted) {
                                // Page navigated after submission (e.g. /tasks -> /tasks/<id>): re-attach reply observer!
                                resumeObservingInBackgroundWebView(cur)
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

    fun stopActiveTask() {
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
     * Runs a task via:
     * - Default: Background Google Gemini Tasks agent (https://gemini.google.com/tasks) + Gemini 4 Neon
     *   with real WebView focus handoff, passive fetch stream tap, Shadow-DOM + <main> text-diff reply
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

        val targetUrl = if (meta.cid.startsWith("https://gemini.google.com/")) meta.cid else GEMINI_TASKS_URL
        if (targetUrl != bgCurrentUrl && meta.cid.startsWith("https://gemini.google.com/")) {
            bgCurrentUrl = targetUrl
            bgPageReady = false
            onStep("Loading saved Gemini Task", "running")
            wv.loadUrl(targetUrl)
            return
        }

        dispatchToBackgroundWebView(req)
    }

    private fun dispatchToBackgroundWebView(req: ActiveTaskRequest) {
        val wv = bgWebView ?: return
        req.dispatched = true
        val promptJson = JSONObject.quote(req.prompt)
        val reqIdJson = JSONObject.quote(req.reqId)
        val cidJson = JSONObject.quote(if (req.meta.cid.startsWith("https://")) "" else req.meta.cid)
        val ridJson = JSONObject.quote(req.meta.rid)
        val rcidJson = JSONObject.quote(req.meta.rcid)
        val js = buildRunTaskJs(reqIdJson, promptJson, cidJson, ridJson, rcidJson)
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
        mainHandler.post { onStep("Running Gemini 4 Neon API", "running") }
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

    private const val WARMUP_TASKS_AND_NEON_JS = """
(function(){
  try {
    // Install non-invasive passive fetch tap so streamed Gemini replies are always captured even if DOM tags change
    if (!window.__xcluiceFetchHooked && typeof window.fetch === 'function') {
      window.__xcluiceFetchHooked = true;
      window.__xcluiceNetReply = '';
      window.__xcluiceNetUpdatedAt = 0;
      var origFetch = window.fetch.bind(window);
      function parseGeminiStreamChunk(line) {
        var t = (line || '').trim();
        if (!t || t === ")]}'" || /^\d+$/.test(t) || t[0] !== '[') return;
        try {
          var env = JSON.parse(t);
          for (var i = 0; i < env.length; i++) {
            var part = env[i];
            if (!Array.isArray(part) || typeof part[2] !== 'string') continue;
            var pj = JSON.parse(part[2]);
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
      window.fetch = function() {
        var args = arguments;
        var reqUrl = '';
        try {
          reqUrl = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url ? args[0].url : '');
        } catch(e) {}
        var p = origFetch.apply(window, args);
        if (reqUrl && reqUrl.indexOf('StreamGenerate') !== -1) {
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

  function getResponseNodes() {
    var sels = [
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
      'main .markdown',
      'main [class*="markdown"]'
    ];
    for (var i = 0; i < sels.length; i++) {
      var list = queryAllDeep(sels[i]);
      if (list && list.length > 0) return list;
    }
    return [];
  }

  var UI_CHROME_SKIP = {
    'show thinking': 1, 'hide thinking': 1, 'thinking': 1, 'thinking...': 1,
    'stop': 1, 'cancel': 1, 'gemini': 1, 'ask gemini': 1, 'task': 1, 'tasks': 1,
    'neon': 1, 'gemini 4 neon': 1, 'copy': 1, 'share': 1, 'redo': 1,
    'good response': 1, 'bad response': 1, 'sources': 1, 'more': 1,
    'new chat': 1, 'new task': 1, 'settings': 1, 'sign in': 1
  };

  function collectMainTextLines() {
    var root = document.querySelector('main, [role="main"]') || document.body;
    var lines = {};
    if (!root) return lines;
    var raw = (root.innerText || '').split('\n');
    for (var i = 0; i < raw.length; i++) {
      var s = raw[i].trim();
      if (s) lines[s] = true;
    }
    return lines;
  }

  function extractDiffReply(baseLines, promptNorm) {
    var root = document.querySelector('main, [role="main"]') || document.body;
    if (!root) return '';
    var promptLines = {};
    var pSplit = (promptNorm || '').split('\n');
    for (var p = 0; p < pSplit.length; p++) {
      var ps = pSplit[p].trim();
      if (ps) promptLines[ps] = true;
    }
    var raw = (root.innerText || '').split('\n');
    var kept = [];
    var seen = {};
    for (var i = 0; i < raw.length; i++) {
      var s = raw[i].trim();
      if (s.length < 2) continue;
      if (baseLines && baseLines[s]) continue;
      if (promptLines[s] || s === promptNorm) continue;
      if (UI_CHROME_SKIP[s.toLowerCase()]) continue;
      if (seen[s]) continue;
      seen[s] = true;
      kept.push(s);
    }
    return kept.join('\n').trim();
  }

  function extractLatestReply(baseCount, baseLastText, baseLines, promptNorm, sendStartedAt) {
    // 1. Prefer passive network stream capture when available for this turn
    if (window.__xcluiceNetReply && window.__xcluiceNetUpdatedAt >= sendStartedAt) {
      var netTxt = cleanText(window.__xcluiceNetReply);
      if (netTxt && netTxt !== baseLastText) return netTxt;
    }
    // 2. Try deep DOM + Shadow DOM response selectors
    var nodes = getResponseNodes();
    if (nodes && nodes.length > 0) {
      if (nodes.length > baseCount) {
        var last = nodes[nodes.length - 1];
        var t1 = cleanText(last.innerText || last.textContent || '');
        if (t1 && t1 !== promptNorm && !UI_CHROME_SKIP[t1.toLowerCase()]) return t1;
      }
      var curLast = cleanText(nodes[nodes.length - 1].innerText || nodes[nodes.length - 1].textContent || '');
      if (curLast && curLast !== baseLastText && curLast !== promptNorm && !UI_CHROME_SKIP[curLast.toLowerCase()]) {
        return curLast;
      }
    }
    // 3. Universal <main> text-diff fallback (works for any Gemini Tasks / Spark custom layout)
    var diff = extractDiffReply(baseLines, promptNorm);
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
    var reply = extractLatestReply(0, '', null, promptNorm, 0);
    var busy = isStillGenerating();
    if (reply && reply !== lastReply) {
      lastReply = reply;
      stableTicks = 0;
      busyStableTicks = 0;
      try { window.StudioBridge.onStream(reqId, reply, location.href, document.title || ''); } catch(e){}
    } else if (lastReply) {
      if (!busy) {
        stableTicks++;
        if (stableTicks >= 4) {
          stopPrev();
          try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
          return;
        }
      } else {
        busyStableTicks++;
        if (busyStableTicks >= 28) {
          stopPrev();
          try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
          return;
        }
      }
    }
    if (elapsed > 180000) {
      stopPrev();
      if (lastReply) {
        try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
      } else {
        try { window.StudioBridge.onError(reqId, 'Gemini Task finished in the background, but no text output appeared.'); } catch(e){}
      }
    }
  }

  window.__xcluicePollTimer = setInterval(tick, 280);
  try {
    window.__xcluiceObserver = new MutationObserver(function() {
      var r = extractLatestReply(0, '', null, promptNorm, 0);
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
        promptJson: String,
        cidJson: String,
        ridJson: String,
        rcidJson: String
    ): String = """
(function(){
  var reqId = $reqIdJson;
  var promptText = $promptJson;
  var promptNorm = (promptText || '').trim();
  var fallbackCid = $cidJson;
  var fallbackRid = $ridJson;
  var fallbackRcid = $rcidJson;

  function stopPrev() {
    if (window.__xcluicePollTimer) { clearInterval(window.__xcluicePollTimer); window.__xcluicePollTimer = null; }
    if (window.__xcluiceSendTimer) { clearInterval(window.__xcluiceSendTimer); window.__xcluiceSendTimer = null; }
    if (window.__xcluiceObserver) { try { window.__xcluiceObserver.disconnect(); } catch(e){} window.__xcluiceObserver = null; }
    if (window.__xcluiceAbort) { try { window.__xcluiceAbort.abort(); } catch(e){} window.__xcluiceAbort = null; }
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

  // Proven v1.5.4 fast in-page StreamGenerate fetch fallback (only used if Tasks DOM fails to accept input)
  async function runDirectInPageStreamFallback() {
    stopPrev();
    try {
      var wiz = window.WIZ_global_data || {};
      var at = wiz.SNlM0e || '';
      var bl = wiz.cfb2h || '';
      var sid = wiz.FdrFJe || '';
      if (!at) {
        var html = document.documentElement.innerHTML || '';
        var mAt = html.match(/"SNlM0e":"([^"]+)"/);
        var mBl = html.match(/"cfb2h":"([^"]+)"/);
        var mSid = html.match(/"FdrFJe":"([^"]+)"/);
        if (mAt) at = mAt[1];
        if (mBl) bl = mBl[1];
        if (mSid) sid = mSid[1];
      }
      if (!at) {
        try { window.StudioBridge.onAuthRequired(reqId); } catch(e){}
        return;
      }
      bridgeStep('Streaming via Gemini Fast Bridge', 'running');
      var inner = [[promptText], null, [fallbackCid, fallbackRid, fallbackRcid]];
      var freq = JSON.stringify([null, JSON.stringify(inner)]);
      var ridNum = Math.floor(100000 + Math.random() * 800000);
      var q = 'hl=en&_reqid=' + ridNum + '&rt=c';
      if (bl) q += '&bl=' + encodeURIComponent(bl);
      if (sid) q += '&f.sid=' + encodeURIComponent(sid);

      var ctrl = (typeof AbortController !== 'undefined') ? new AbortController() : null;
      window.__xcluiceAbort = ctrl;
      var resp = await fetch('/_/BardChatUi/data/assistant.lamda.BardFrontendService/StreamGenerate?' + q, {
        method: 'POST',
        credentials: 'include',
        signal: ctrl ? ctrl.signal : undefined,
        headers: {
          'Content-Type': 'application/x-www-form-urlencoded;charset=utf-8',
          'X-Same-Domain': '1'
        },
        body: 'at=' + encodeURIComponent(at) + '&f.req=' + encodeURIComponent(freq)
      });
      if (!resp.ok) {
        try { window.StudioBridge.onError(reqId, 'Gemini returned HTTP ' + resp.status + '. Tap Sign in to refresh.'); } catch(e){}
        return;
      }
      var latestText = '';
      var newCid = fallbackCid;
      var newRid = fallbackRid;
      var newRcid = fallbackRcid;

      function processLine(line) {
        var t = line.trim();
        if (!t || t === ")]}'" || /^\d+$/.test(t) || t[0] !== '[') return;
        try {
          var env = JSON.parse(t);
          for (var i = 0; i < env.length; i++) {
            var part = env[i];
            if (!Array.isArray(part) || typeof part[2] !== 'string') continue;
            var pj = JSON.parse(part[2]);
            if (Array.isArray(pj[1])) {
              if (pj[1][0]) newCid = pj[1][0];
              if (pj[1][1]) newRid = pj[1][1];
            }
            var cands = pj[4];
            if (Array.isArray(cands) && cands.length > 0 && Array.isArray(cands[0])) {
              var c0 = cands[0];
              if (c0[0]) newRcid = c0[0];
              var txt = (Array.isArray(c0[1]) && typeof c0[1][0] === 'string') ? c0[1][0] : '';
              if (txt.indexOf('googleusercontent.com/card_content/') !== -1 && Array.isArray(c0[22]) && c0[22][0]) {
                txt = c0[22][0];
              }
              txt = txt.replace(/https?:\/\/googleusercontent\.com\/(?:\w+\/)+\d+\n*/g, '').trim();
              if (txt && txt !== latestText) {
                latestText = txt;
                try { window.StudioBridge.onStream(reqId, latestText, location.href, document.title || ''); } catch(e){}
              }
            }
          }
        } catch(e) {}
      }

      if (resp.body && resp.body.getReader) {
        var reader = resp.body.getReader();
        var decoder = new TextDecoder('utf-8');
        var buf = '';
        while (true) {
          var step = await reader.read();
          if (step.done) break;
          buf += decoder.decode(step.value, { stream: true });
          var lines = buf.split('\n');
          buf = lines.pop() || '';
          for (var k = 0; k < lines.length; k++) processLine(lines[k]);
        }
        if (buf) processLine(buf);
      } else {
        var full = await resp.text();
        var allLines = full.split('\n');
        for (var m = 0; m < allLines.length; m++) processLine(allLines[m]);
      }

      if (latestText) {
        try { window.StudioBridge.onComplete(reqId, latestText, location.href, document.title || '', newCid || '', newRid || '', newRcid || ''); } catch(e){}
      } else {
        try { window.StudioBridge.onError(reqId, 'Gemini returned an empty response. Tap Sign in to refresh.'); } catch(e){}
      }
    } catch(err) {
      if (err && err.name === 'AbortError') return;
      try { window.StudioBridge.onError(reqId, 'Gemini error: ' + (err && err.message ? err.message : String(err))); } catch(e){}
    }
  }

  function findEditor() {
    var sels = [
      'div.ql-editor[contenteditable="true"]',
      'rich-textarea [contenteditable="true"]',
      '[role="textbox"][contenteditable="true"]',
      'div[contenteditable="true"][aria-label]',
      'textarea'
    ];
    for (var i = 0; i < sels.length; i++) {
      var list = queryAllDeep(sels[i]);
      for (var j = 0; j < list.length; j++) {
        if (isVisibleEl(list[j])) return list[j];
      }
    }
    return document.querySelector('div.ql-editor, [contenteditable="true"], textarea');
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
    // Quill / rich-textarea contenteditable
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
    var links = document.querySelectorAll('a, button');
    for (var i = 0; i < links.length; i++) {
      var t = (links[i].innerText || '').trim().toLowerCase();
      if (t === 'sign in' || t === 'sign in to gemini') return true;
    }
    return false;
  }

  function ensureTasksMode() {
    var els = document.querySelectorAll('button, [role="button"], [role="tab"], a');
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
    var btns = document.querySelectorAll('button, [role="button"]');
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
      var opts = document.querySelectorAll('[role="menuitem"], [role="option"], button, [role="button"]');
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
        runDirectInPageStreamFallback();
      }
      return;
    }

    // Reset passive network buffer and snapshot pre-send DOM state
    window.__xcluiceNetReply = '';
    window.__xcluiceNetUpdatedAt = 0;
    var sendStartedAt = Date.now();
    var initialUrl = location.href;
    var baseNodes = getResponseNodes();
    var baseCount = baseNodes.length;
    var baseLastText = baseCount > 0 ? cleanText(baseNodes[baseCount - 1].innerText || baseNodes[baseCount - 1].textContent || '') : '';
    var baseLines = collectMainTextLines();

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
        var reply = extractLatestReply(baseCount, baseLastText, baseLines, promptNorm, sendStartedAt);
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
            if (stableTicks >= 4) {
              stopPrev();
              try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
              return;
            }
          } else {
            // Even if a page spinner lingers, complete once text stops changing for ~8s
            busyStableTicks++;
            if (busyStableTicks >= 28) {
              stopPrev();
              try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
              return;
            }
          }
        }

        // Only fall back to direct StreamGenerate if the Tasks DOM never accepted submission at all
        if (!sawActivity && elapsed > 6000) {
          runDirectInPageStreamFallback();
          return;
        }
        if (elapsed > 180000) {
          stopPrev();
          if (lastReply) {
            try { window.StudioBridge.onComplete(reqId, lastReply, location.href, document.title || '', '', '', ''); } catch(e){}
          } else {
            try { window.StudioBridge.onError(reqId, 'Gemini Task ran in the background, but no reply text appeared.'); } catch(e){}
          }
        }
      }

      window.__xcluicePollTimer = setInterval(tick, 280);
      try {
        window.__xcluiceObserver = new MutationObserver(function() {
          var r = extractLatestReply(baseCount, baseLastText, baseLines, promptNorm, sendStartedAt);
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
  function waitForDom() {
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
    if (Date.now() - waitStart > 4500) {
      runDirectInPageStreamFallback();
      return;
    }
    setTimeout(waitForDom, 100);
  }
  waitForDom();
})();
""".trimIndent()
}
