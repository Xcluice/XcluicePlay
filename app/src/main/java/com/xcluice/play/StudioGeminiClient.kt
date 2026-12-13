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
import android.webkit.JavascriptInterface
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
import java.lang.ref.WeakReference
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
    private const val GEMINI_APP_URL = "https://gemini.google.com/app"
    private const val SIGN_IN_URL =
        "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fgemini.google.com%2Fapp&hl=en"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var hiddenWebViewRef: WeakReference<WebView>? = null
    private var hiddenHostRef: WeakReference<Activity>? = null
    private var hiddenPageReady = false
    private var pendingRun: (() -> Unit)? = null

    private var activeOnStream: ((String) -> Unit)? = null
    private var activeOnComplete: ((String, StudioGeminiMeta) -> Unit)? = null
    private var activeOnError: ((String) -> Unit)? = null
    private var activeInFlight = AtomicBoolean(false)

    // Multi-turn history for optional Gemini API key mode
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
        return raw.contains("__Secure-1PSID=") || !p.getString("psid", "").isNullOrBlank()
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

    fun getEngineLabel(context: Context): String {
        return if (getApiKey(context).isNotBlank()) "gemini-2.5-flash (api)"
        else if (isSignedIn(context)) "gemini (google)"
        else "disconnected"
    }

    fun signOut(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("psid").remove("psidts").remove("rawCookies")
            .putBoolean("web_signed_in", false)
            .apply()
        apiHistory.clear()
        destroyHiddenWebView()
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
    }

    fun resetSession(activity: Activity) {
        apiHistory.clear()
        activeInFlight.set(false)
    }

    private fun destroyHiddenWebView() {
        mainHandler.post {
            try {
                val wv = hiddenWebViewRef?.get()
                (wv?.parent as? ViewGroup)?.removeView(wv)
                wv?.destroy()
            } catch (_: Exception) {
            }
            hiddenWebViewRef = null
            hiddenHostRef = null
            hiddenPageReady = false
        }
    }

    /** One-time modal Google Sign-In sheet using the user's real device User-Agent and vector icons. */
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
                text = "Connect Google Gemini"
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
                            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                .putBoolean("web_signed_in", true)
                                .apply()
                            dialog.dismiss()
                            destroyHiddenWebView()
                            ensureHiddenWebView(activity)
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

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private fun ensureHiddenWebView(activity: Activity): WebView {
        val existing = hiddenWebViewRef?.get()
        val sameHost = hiddenHostRef?.get() === activity
        if (existing != null && sameHost && existing.parent != null) {
            return existing
        }
        try {
            (existing?.parent as? ViewGroup)?.removeView(existing)
            existing?.destroy()
        } catch (_: Exception) {
        }

        val ua = getDeviceUserAgent(activity)
        val wv = WebView(activity).apply {
            // Keep 1x1px ON-SCREEN with alpha 0.01f (not 0f / offscreen) so Chromium never throttles JS/fetch!
            layoutParams = FrameLayout.LayoutParams(1, 1)
            alpha = 0.01f
            isFocusable = false
            isClickable = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.userAgentString = ua
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(BridgeObject(), "XcluiceStudioBridge")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    val u = url.orEmpty()
                    if (u.contains("accounts.google.com")) {
                        hiddenPageReady = false
                        val errCb = activeOnError
                        if (activeInFlight.compareAndSet(true, false)) {
                            pendingRun = null
                            mainHandler.post {
                                errCb?.invoke("Google session expired — tap Connect at top right to sign in again.")
                            }
                        }
                        return
                    }
                    if (u.contains("gemini.google.com")) {
                        hiddenPageReady = true
                        val run = pendingRun
                        if (run != null) {
                            pendingRun = null
                            mainHandler.postDelayed({ run() }, 300L)
                        }
                    }
                }
            }
            loadUrl(GEMINI_APP_URL)
        }

        val contentRoot = activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content)
        contentRoot?.addView(wv, 0)
        hiddenWebViewRef = WeakReference(wv)
        hiddenHostRef = WeakReference(activity)
        hiddenPageReady = false
        return wv
    }

    private class BridgeObject {
        @JavascriptInterface
        fun onChunk(text: String) {
            if (!activeInFlight.get()) return
            val cb = activeOnStream ?: return
            mainHandler.post { cb(text) }
        }

        @JavascriptInterface
        fun onDone(text: String, cid: String, rid: String, rcid: String) {
            if (!activeInFlight.compareAndSet(true, false)) return
            val cb = activeOnComplete ?: return
            mainHandler.post { cb(text, StudioGeminiMeta(cid = cid, rid = rid, rcid = rcid)) }
        }

        @JavascriptInterface
        fun onError(msg: String) {
            if (!activeInFlight.compareAndSet(true, false)) return
            val cb = activeOnError ?: return
            mainHandler.post { cb(msg) }
        }
    }

    fun streamPrompt(
        activity: Activity,
        prompt: String,
        meta: StudioGeminiMeta,
        onStreamText: (String) -> Unit,
        onComplete: (String, StudioGeminiMeta) -> Unit,
        onError: (String) -> Unit
    ) {
        val apiKey = getApiKey(activity)
        if (apiKey.isNotBlank()) {
            callOfficialGeminiApi(apiKey, prompt, onStreamText, onComplete, onError)
            return
        }

        mainHandler.post {
            activeOnStream = onStreamText
            activeOnComplete = onComplete
            activeOnError = onError
            activeInFlight.set(true)

            val wv = ensureHiddenWebView(activity)
            val dispatch = {
                if (activeInFlight.get()) {
                    executeInPageStreamFetch(wv, prompt, meta)
                }
            }
            if (hiddenPageReady && (wv.url ?: "").contains("gemini.google.com")) {
                dispatch()
            } else {
                pendingRun = dispatch
                if (!(wv.url ?: "").contains("gemini.google.com")) {
                    wv.loadUrl(GEMINI_APP_URL)
                }
                mainHandler.postDelayed({
                    if (pendingRun != null && activeInFlight.compareAndSet(true, false)) {
                        pendingRun = null
                        onError("Gemini took too long to load. Tap Connect to sign in again or add a free API key in Settings.")
                    }
                }, 18_000L)
            }
        }
    }

    /**
     * Runs StreamGenerate via fetch(..., { credentials: 'include' }) INSIDE the authenticated
     * gemini.google.com WebView using live window.WIZ_global_data tokens and minimal 3-item payload.
     * - Zero DOM/focus/Quill fragility (never hangs on "Thinking...")
     * - Full browser cookies, sec-ch-ua, and live SNlM0e token (eliminates HTTP 400)
     */
    private fun executeInPageStreamFetch(wv: WebView, prompt: String, meta: StudioGeminiMeta) {
        val qPrompt = JSONObject.quote(prompt)
        val qCid = JSONObject.quote(meta.cid)
        val qRid = JSONObject.quote(meta.rid)
        val qRcid = JSONObject.quote(meta.rcid)

        val js = """
            (async function() {
              try {
                if (location.href.indexOf('accounts.google.com') !== -1) {
                  XcluiceStudioBridge.onError('Google session expired — tap Connect to sign in again.');
                  return;
                }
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
                  XcluiceStudioBridge.onError('Not signed in to Google Gemini — tap Connect at top right.');
                  return;
                }

                var promptText = $qPrompt;
                var cid = $qCid;
                var rid = $qRid;
                var rcid = $qRcid;

                var inner = [[promptText], null, [cid, rid, rcid]];
                var freq = JSON.stringify([null, JSON.stringify(inner)]);
                var reqId = Math.floor(100000 + Math.random() * 800000);
                var q = 'hl=en&_reqid=' + reqId + '&rt=c';
                if (bl) q += '&bl=' + encodeURIComponent(bl);
                if (sid) q += '&f.sid=' + encodeURIComponent(sid);

                var body = 'at=' + encodeURIComponent(at) + '&f.req=' + encodeURIComponent(freq);
                var resp = await fetch('/_/BardChatUi/data/assistant.lamda.BardFrontendService/StreamGenerate?' + q, {
                  method: 'POST',
                  credentials: 'include',
                  headers: {
                    'Content-Type': 'application/x-www-form-urlencoded;charset=utf-8',
                    'X-Same-Domain': '1'
                  },
                  body: body
                });

                if (!resp.ok) {
                  XcluiceStudioBridge.onError('Gemini returned HTTP ' + resp.status + '. Tap Connect to refresh session or add a free Gemini API key in Settings.');
                  return;
                }

                var latestText = '';
                var newCid = cid;
                var newRid = rid;
                var newRcid = rcid;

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
                          XcluiceStudioBridge.onChunk(latestText);
                        }
                      }
                    }
                  } catch (e) {}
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
                  XcluiceStudioBridge.onDone(latestText, newCid || '', newRid || '', newRcid || '');
                } else {
                  XcluiceStudioBridge.onError('Gemini returned an empty response. Tap Connect to refresh login or use a free Gemini API key in Settings.');
                }
              } catch (err) {
                XcluiceStudioBridge.onError('Gemini fetch error: ' + (err && err.message ? err.message : String(err)));
              }
            })();
        """.trimIndent()

        wv.evaluateJavascript(js, null)
    }

    private fun callOfficialGeminiApi(
        apiKey: String,
        prompt: String,
        onStreamText: (String) -> Unit,
        onComplete: (String, StudioGeminiMeta) -> Unit,
        onError: (String) -> Unit
    ) {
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
                    "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 20_000
                    readTimeout = 90_000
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
                    mainHandler.post { onError(errMsg ?: "Gemini API returned HTTP $code") }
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
                    mainHandler.post { onError("Gemini API returned an empty response.") }
                    return@execute
                }
                apiHistory.add("user" to prompt)
                apiHistory.add("model" to reply)
                mainHandler.post {
                    onStreamText(reply)
                    onComplete(reply, StudioGeminiMeta())
                }
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: "Network error reaching Gemini API") }
            } finally {
                conn?.disconnect()
            }
        }
    }
}
