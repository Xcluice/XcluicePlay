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
        mainHandler.post {
            val wv = hiddenWebViewRef?.get()
            if (wv != null) {
                hiddenPageReady = false
                wv.loadUrl(GEMINI_APP_URL)
            }
        }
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

    /** One-time modal Google Sign-In sheet using the user's real device User-Agent. */
    @SuppressLint("SetJavaScriptEnabled")
    fun showGoogleSignInDialog(activity: Activity, isDark: Boolean, onSignedIn: () -> Unit) {
        val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val bg = if (isDark) 0xFF111110.toInt() else 0xFFF7F6F2.toInt()
        val textCol = if (isDark) 0xFFECEAE4.toInt() else 0xFF1C1B18.toInt()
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
        val closeBtn = TextView(activity).apply {
            text = "✕"
            textSize = 18f
            setTextColor(textCol)
            setPadding(dp(8), dp(4), dp(12), dp(4))
            setOnClickListener { dialog.dismiss() }
        }
        val titleTv = TextView(activity).apply {
            text = "✳ Connect Google Gemini"
            textSize = 15.5f
            typeface = Typeface.MONOSPACE
            setTextColor(textCol)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val spinner = ProgressBar(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            isIndeterminate = true
        }
        topBar.addView(closeBtn)
        topBar.addView(titleTv)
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

        val d = activity.resources.displayMetrics.density
        val ua = getDeviceUserAgent(activity)
        val wv = WebView(activity).apply {
            // Normal mobile viewport translated offscreen so gemini.google.com renders its full DOM cleanly
            layoutParams = FrameLayout.LayoutParams((360 * d).toInt(), (640 * d).toInt())
            translationX = -20000f
            alpha = 0f
            isFocusable = false
            isFocusableInTouchMode = false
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
                                errCb?.invoke("Google session expired — tap 'connect' at top right to sign in again.")
                            }
                        }
                        return
                    }
                    if (u.contains("gemini.google.com")) {
                        hiddenPageReady = true
                        val run = pendingRun
                        if (run != null) {
                            pendingRun = null
                            mainHandler.postDelayed(run, 600L)
                        }
                    }
                }
            }
            loadUrl(GEMINI_APP_URL)
        }

        val contentRoot = activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content)
        contentRoot?.addView(wv)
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
        fun onDone(text: String) {
            if (!activeInFlight.compareAndSet(true, false)) return
            val cb = activeOnComplete ?: return
            mainHandler.post { cb(text, StudioGeminiMeta()) }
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
                    injectPromptIntoGeminiWebView(wv, prompt)
                }
            }
            if (hiddenPageReady && (wv.url ?: "").contains("gemini.google.com")) {
                dispatch()
            } else {
                pendingRun = dispatch
                if (!(wv.url ?: "").contains("gemini.google.com")) {
                    wv.loadUrl(GEMINI_APP_URL)
                }
                // Safety timeout if page never finishes loading
                mainHandler.postDelayed({
                    if (pendingRun != null && activeInFlight.compareAndSet(true, false)) {
                        pendingRun = null
                        onError("Gemini took too long to initialize. Tap 'connect' to sign in again or add a free API key in ⚙.")
                    }
                }, 18_000L)
            }
        }
    }

    private fun injectPromptIntoGeminiWebView(wv: WebView, prompt: String) {
        val quoted = JSONObject.quote(prompt)
        val js = """
            (function() {
              try {
                if (window.__xcluiceTimer) { clearInterval(window.__xcluiceTimer); window.__xcluiceTimer = null; }
                if (location.href.indexOf('accounts.google.com') !== -1) {
                  XcluiceStudioBridge.onError('Google session expired — tap connect to sign in again.');
                  return;
                }
                var promptText = $quoted;

                function findEditor() {
                  return document.querySelector('div.ql-editor[contenteditable="true"]')
                    || document.querySelector('rich-textarea [contenteditable="true"]')
                    || document.querySelector('[contenteditable="true"][role="textbox"]')
                    || document.querySelector('textarea');
                }

                function findResponses() {
                  var list = document.querySelectorAll('model-response');
                  if (list.length > 0) return list;
                  list = document.querySelectorAll('message-content');
                  if (list.length > 0) return list;
                  return document.querySelectorAll('.model-response-text');
                }

                function extractMarkdown(el) {
                  if (!el) return '';
                  var clone = el.cloneNode(true);
                  var blocks = clone.querySelectorAll('code-block, pre');
                  for (var i = 0; i < blocks.length; i++) {
                    var b = blocks[i];
                    if (b.tagName === 'PRE' && b.closest('code-block')) continue;
                    var codeEl = b.querySelector('code') || b.querySelector('pre') || b;
                    var rawCode = (codeEl.innerText || codeEl.textContent || '').trim();
                    if (rawCode.length > 0) {
                      var marker = document.createTextNode('\n```kotlin\n' + rawCode + '\n```\n');
                      b.parentNode.replaceChild(marker, b);
                    }
                  }
                  return (clone.innerText || clone.textContent || '').trim();
                }

                function isGenerating() {
                  return !!(
                    document.querySelector('button[aria-label*="Stop"]')
                    || document.querySelector('button.stop-button')
                    || document.querySelector('mat-icon[fonticon="stop"]')
                    || document.querySelector('.stop-icon')
                  );
                }

                var waitTries = 0;
                function startWhenReady() {
                  var editor = findEditor();
                  if (!editor) {
                    waitTries++;
                    if (waitTries > 25) {
                      XcluiceStudioBridge.onError('Could not find Gemini input box. Tap connect to refresh your Google login.');
                      return;
                    }
                    setTimeout(startWhenReady, 400);
                    return;
                  }

                  var prevCount = findResponses().length;
                  editor.focus();
                  if (editor.tagName === 'TEXTAREA') {
                    editor.value = promptText;
                    editor.dispatchEvent(new Event('input', { bubbles: true }));
                  } else {
                    try {
                      document.execCommand('selectAll', false, null);
                      document.execCommand('insertText', false, promptText);
                    } catch (e) {}
                    if (!editor.innerText || editor.innerText.trim().length < 2) {
                      editor.textContent = promptText;
                      editor.dispatchEvent(new InputEvent('input', { bubbles: true, data: promptText, inputType: 'insertText' }));
                    }
                  }

                  setTimeout(function() {
                    var sendBtn = document.querySelector('button.send-button')
                      || document.querySelector('button[aria-label*="Send"]')
                      || document.querySelector('button[data-test-id="send-button"]');
                    if (sendBtn && !sendBtn.disabled) {
                      sendBtn.click();
                    } else {
                      editor.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                    }

                    var lastText = '';
                    var stableTicks = 0;
                    var totalTicks = 0;
                    window.__xcluiceTimer = setInterval(function() {
                      totalTicks++;
                      var resps = findResponses();
                      if (resps.length > prevCount) {
                        var latest = resps[resps.length - 1];
                        var txt = extractMarkdown(latest);
                        if (txt.length > 0 && txt !== lastText) {
                          lastText = txt;
                          stableTicks = 0;
                          XcluiceStudioBridge.onChunk(txt);
                        } else if (txt.length > 0 && !isGenerating()) {
                          stableTicks++;
                          if (stableTicks >= 3) {
                            clearInterval(window.__xcluiceTimer);
                            window.__xcluiceTimer = null;
                            XcluiceStudioBridge.onDone(lastText);
                          }
                        }
                      }
                      if (totalTicks > 240) {
                        clearInterval(window.__xcluiceTimer);
                        window.__xcluiceTimer = null;
                        if (lastText.length > 0) XcluiceStudioBridge.onDone(lastText);
                        else XcluiceStudioBridge.onError('Gemini timed out. Try again or add a free Gemini API key in ⚙.');
                      } else if (totalTicks > 75 && lastText.length === 0 && !isGenerating()) {
                        clearInterval(window.__xcluiceTimer);
                        window.__xcluiceTimer = null;
                        XcluiceStudioBridge.onError('No response from Gemini. Tap connect at top right to refresh your Google sign-in.');
                      }
                    }, 400);
                  }, 250);
                }
                startWhenReady();
              } catch (err) {
                XcluiceStudioBridge.onError('Studio bridge error: ' + err.message);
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
