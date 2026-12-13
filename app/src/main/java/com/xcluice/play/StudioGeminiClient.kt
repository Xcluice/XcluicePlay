package com.xcluice.play

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

data class StudioGeminiMeta(
    val cid: String = "",
    val rid: String = "",
    val rcid: String = "",
    val contextToken: String = ""
)

data class StudioModelOption(
    val id: String,
    val label: String,
    val modelHash: String?,
    val modelNumber: Int?
)

object StudioGeminiClient {
    private const val PREFS = "xcluice_studio_gemini_prefs"
    private const val INIT_URL = "https://gemini.google.com/app"
    private const val GENERATE_URL =
        "https://gemini.google.com/_/BardChatUi/data/assistant.lamda.BardFrontendService/StreamGenerate"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 10; Pixel 4) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val snlmRegex = Regex("\"SNlM0e\":\"([^\"]+)\"")
    private val blRegex = Regex("\"cfb2h\":\"([^\"]+)\"")
    private val sidRegex = Regex("\"FdrFJe\":\"([^\"]+)\"")
    private val artifactsRegex = Regex("https?://googleusercontent\\.com/(?:\\w+/)+\\d+\\n*")

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var accessToken: String = ""
    @Volatile private var buildLabel: String = ""
    @Volatile private var sessionId: String = ""
    @Volatile private var extraCookies: MutableMap<String, String> = mutableMapOf()
    @Volatile private var initializedForKey: String = ""
    @Volatile private var reqCounter: Int = Random.nextInt(100000, 900000)

    val models: List<StudioModelOption> = listOf(
        StudioModelOption("auto", "Auto", null, null),
        StudioModelOption("gemini-flash", "Flash", "fbb127bbb056c959", 1),
        StudioModelOption("gemini-pro", "Pro", "9d8ca3786ebdfbea", 3)
    )

    fun isSignedIn(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !p.getString("psid", "").isNullOrBlank()
    }

    fun getSelectedModel(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("model", "auto") ?: "auto"
    }

    fun setSelectedModel(context: Context, modelId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("model", modelId).apply()
    }

    fun saveCookies(context: Context, psid: String, psidts: String, rawCookies: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("psid", psid.trim())
            .putString("psidts", psidts.trim())
            .putString("rawCookies", rawCookies.trim())
            .apply()
        initializedForKey = ""
        accessToken = ""
        buildLabel = ""
        sessionId = ""
        extraCookies.clear()
    }

    fun signOut(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("psid").remove("psidts").remove("rawCookies").apply()
        initializedForKey = ""
        accessToken = ""
        buildLabel = ""
        sessionId = ""
        extraCookies.clear()
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
    }

    private fun parseCookieMap(raw: String?): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.orEmpty().split(";").forEach { part ->
            val i = part.indexOf('=')
            if (i > 0) out[part.substring(0, i).trim()] = part.substring(i + 1).trim()
        }
        return out
    }

    private fun buildCookieHeader(context: Context): String {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val map = LinkedHashMap<String, String>()
        map.putAll(parseCookieMap(p.getString("rawCookies", "")))
        map.putAll(extraCookies)
        val psid = p.getString("psid", "").orEmpty().trim()
        val psidts = p.getString("psidts", "").orEmpty().trim()
        if (psid.isNotBlank()) map["__Secure-1PSID"] = psid
        if (psidts.isNotBlank()) map["__Secure-1PSIDTS"] = psidts
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun captureResponseCookies(conn: HttpURLConnection) {
        val headers = conn.headerFields["Set-Cookie"] ?: conn.headerFields["set-cookie"] ?: return
        for (raw in headers) {
            val pair = raw.substringBefore(";").trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = pair.substring(0, eq).trim()
                val v = pair.substring(eq + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) extraCookies[k] = v
            }
        }
    }

    /** One-time modal Google Sign-In sheet; captures Gemini session cookies and immediately closes. */
    fun showGoogleSignInDialog(activity: Activity, isDark: Boolean, onSignedIn: () -> Unit) {
        val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val bg = if (isDark) 0xFF0F1419.toInt() else 0xFFFFFFFF.toInt()
        val textCol = if (isDark) 0xFFF3F4F6.toInt() else 0xFF111827.toInt()
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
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
            text = "Sign in with Google Gemini"
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textCol)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val spinner = ProgressBar(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            isIndeterminate = true
        }
        topBar.addView(closeBtn)
        topBar.addView(titleTv)
        topBar.addView(spinner)
        root.addView(topBar)

        val done = AtomicBoolean(false)
        val webView = WebView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = USER_AGENT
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
                    val raw = CookieManager.getInstance().getCookie("https://gemini.google.com").orEmpty()
                    val ck = parseCookieMap(raw)
                    val psid = ck["__Secure-1PSID"]
                    if (!psid.isNullOrBlank() && (url ?: "").contains("gemini.google.com")) {
                        if (done.compareAndSet(false, true)) {
                            CookieManager.getInstance().flush()
                            saveCookies(activity, psid, ck["__Secure-1PSIDTS"].orEmpty(), raw)
                            dialog.dismiss()
                            onSignedIn()
                        }
                    }
                }
            }
            loadUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fgemini.google.com%2Fapp&hl=en")
        }
        root.addView(webView)
        dialog.setOnDismissListener {
            try { webView.destroy() } catch (_: Exception) {}
        }
        dialog.setContentView(root)
        dialog.show()
    }

    private fun initSessionBlocking(context: Context, force: Boolean = false): Pair<Boolean, String> {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val psid = p.getString("psid", "").orEmpty().trim()
        val psidts = p.getString("psidts", "").orEmpty().trim()
        val rawLen = p.getString("rawCookies", "").orEmpty().length
        val key = "$psid|$psidts|$rawLen"
        if (!force && initializedForKey == key && (buildLabel.isNotBlank() || accessToken.isNotBlank())) {
            return true to "ready"
        }
        if (force) {
            extraCookies.clear()
            accessToken = ""
            buildLabel = ""
            sessionId = ""
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(INIT_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                val cookieStr = buildCookieHeader(context)
                if (cookieStr.isNotBlank()) setRequestProperty("Cookie", cookieStr)
            }
            val code = conn.responseCode
            captureResponseCookies(conn)
            val html = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) return false to "Gemini returned HTTP $code"

            accessToken = snlmRegex.find(html)?.groupValues?.getOrNull(1).orEmpty()
            buildLabel = blRegex.find(html)?.groupValues?.getOrNull(1).orEmpty()
            sessionId = sidRegex.find(html)?.groupValues?.getOrNull(1).orEmpty()
            initializedForKey = key
            true to if (accessToken.isNotBlank()) "Signed-in Gemini ready" else "Guest Gemini ready"
        } catch (e: Exception) {
            false to (e.message ?: "Failed to reach gemini.google.com")
        } finally {
            conn?.disconnect()
        }
    }

    fun streamPrompt(
        context: Context,
        prompt: String,
        meta: StudioGeminiMeta,
        onStreamText: (String) -> Unit,
        onComplete: (String, StudioGeminiMeta) -> Unit,
        onError: (String) -> Unit
    ) {
        val appCtx = context.applicationContext
        executor.execute {
            val (ok, statusMsg) = initSessionBlocking(appCtx, force = false)
            if (!ok) {
                mainHandler.post { onError(statusMsg) }
                return@execute
            }

            val uuidVal = UUID.randomUUID().toString().uppercase()
            val chosen = models.firstOrNull { it.id == getSelectedModel(appCtx) } ?: models.first()
            val isGuest = accessToken.isBlank()
            val useModelHeader = !isGuest && chosen.modelHash != null && chosen.modelNumber != null

            val innerList = JSONArray()
            for (i in 0 until 81) innerList.put(JSONObject.NULL)

            val messageContent = JSONArray().apply {
                put(prompt)
                put(0)
                put(JSONObject.NULL)
                put(JSONObject.NULL)
                put(JSONObject.NULL)
                put(JSONObject.NULL)
                put(0)
            }
            val metadataArr = JSONArray().apply {
                put(meta.cid)
                put(meta.rid)
                put(meta.rcid)
                put(JSONObject.NULL)
                put(JSONObject.NULL)
                put(JSONObject.NULL)
                put(JSONObject.NULL)
                put(JSONObject.NULL)
                put(JSONObject.NULL)
                put(meta.contextToken)
            }

            innerList.put(0, messageContent)
            innerList.put(1, JSONArray().put("en"))
            innerList.put(2, metadataArr)
            innerList.put(6, JSONArray().put(1))
            innerList.put(7, 1)
            innerList.put(10, 1)
            innerList.put(11, 0)
            innerList.put(17, JSONArray().put(JSONArray().put(0)))
            innerList.put(18, 0)
            innerList.put(27, 1)
            innerList.put(30, JSONArray().put(4))
            innerList.put(41, JSONArray().put(1))
            innerList.put(53, 0)
            innerList.put(59, uuidVal)
            innerList.put(61, JSONArray())
            innerList.put(68, 1)
            innerList.put(79, if (useModelHeader) chosen.modelNumber!! else 1)
            innerList.put(80, 1)

            val outerReq = JSONArray().apply {
                put(JSONObject.NULL)
                put(innerList.toString())
            }

            reqCounter += 100000
            val query = StringBuilder("hl=en&_reqid=$reqCounter&rt=c")
            if (buildLabel.isNotBlank()) query.append("&bl=").append(URLEncoder.encode(buildLabel, "UTF-8"))
            if (sessionId.isNotBlank()) query.append("&f.sid=").append(URLEncoder.encode(sessionId, "UTF-8"))

            val formBody = buildString {
                append("at=").append(URLEncoder.encode(accessToken, "UTF-8"))
                append("&f.req=").append(URLEncoder.encode(outerReq.toString(), "UTF-8"))
            }

            var conn: HttpURLConnection? = null
            try {
                conn = (URL("$GENERATE_URL?$query").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 20_000
                    readTimeout = 120_000
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=utf-8")
                    setRequestProperty("Origin", "https://gemini.google.com")
                    setRequestProperty("Referer", "https://gemini.google.com/")
                    setRequestProperty("X-Same-Domain", "1")
                    setRequestProperty("x-goog-ext-525005358-jspb", "[\"$uuidVal\",1]")
                    if (useModelHeader) {
                        val mHeader =
                            "[1,null,null,null,\"${chosen.modelHash}\",null,null,0,[4,5,6,8],null,null,1,null,null,${chosen.modelNumber},1,\"$sessionId\"]"
                        setRequestProperty("x-goog-ext-525001261-jspb", mHeader)
                        setRequestProperty("x-goog-ext-73010989-jspb", "[0]")
                        setRequestProperty("x-goog-ext-73010990-jspb", "[0,0,0]")
                    }
                    val cookieStr = buildCookieHeader(appCtx)
                    if (cookieStr.isNotBlank()) setRequestProperty("Cookie", cookieStr)
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                    it.write(formBody)
                    it.flush()
                }

                val code = conn.responseCode
                captureResponseCookies(conn)
                if (code !in 200..299) {
                    val msg = if (isGuest || code == 401 || code == 403) {
                        "Google Gemini session needed (HTTP $code). Tap 'Sign in with Google Gemini' above."
                    } else {
                        "Gemini returned HTTP $code. Try switching model or signing in again."
                    }
                    mainHandler.post { onError(msg) }
                    return@execute
                }

                var cid = meta.cid
                var rid = meta.rid
                var rcid = meta.rcid
                var ctxTok = meta.contextToken
                var latestText = ""

                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (true) {
                        line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty() || trimmed == ")]}'" || trimmed.all { it.isDigit() }) continue
                        if (!trimmed.startsWith("[")) continue
                        try {
                            val envelope = JSONArray(trimmed)
                            for (i in 0 until envelope.length()) {
                                val part = envelope.optJSONArray(i) ?: continue
                                val errCode = part.optJSONArray(5)?.optJSONArray(2)?.optJSONArray(0)?.optInt(1, 0) ?: 0
                                if (errCode != 0 && latestText.isBlank()) {
                                    val msg = when (errCode) {
                                        1037 -> "Usage limit reached for this model. Switch to Auto or Flash."
                                        1060 -> "Rate-limited by Google. Try again in a moment."
                                        else -> "Gemini returned error $errCode. Try tapping Reconnect."
                                    }
                                    mainHandler.post { onError(msg) }
                                    return@execute
                                }
                                val innerJsonStr = part.optString(2, "")
                                if (innerJsonStr.isBlank() || innerJsonStr == "null") continue
                                val partJson = JSONArray(innerJsonStr)
                                val mData = partJson.optJSONArray(1)
                                if (mData != null) {
                                    val newCid = mData.optString(0, "")
                                    val newRid = mData.optString(1, "")
                                    if (newCid.isNotBlank()) cid = newCid
                                    if (newRid.isNotBlank()) rid = newRid
                                }
                                val maybeCtx = partJson.optString(25, "")
                                if (maybeCtx.isNotBlank() && maybeCtx != "null") ctxTok = maybeCtx

                                val candidates = partJson.optJSONArray(4)
                                if (candidates != null && candidates.length() > 0) {
                                    val cand = candidates.optJSONArray(0) ?: continue
                                    val newRcid = cand.optString(0, "")
                                    if (newRcid.isNotBlank()) rcid = newRcid
                                    var text = cand.optJSONArray(1)?.optString(0, "").orEmpty()
                                    if (text.startsWith("http://googleusercontent.com/card_content/") ||
                                        text.startsWith("https://googleusercontent.com/card_content/")
                                    ) {
                                        val alt = cand.optJSONArray(22)?.optString(0, "").orEmpty()
                                        if (alt.isNotBlank()) text = alt
                                    }
                                    text = artifactsRegex.replace(text, "").trim()
                                    if (text.isNotBlank()) {
                                        latestText = text
                                        val snap = text
                                        mainHandler.post { onStreamText(snap) }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                }

                if (latestText.isNotBlank()) {
                    val newMeta = StudioGeminiMeta(cid, rid, rcid, ctxTok)
                    mainHandler.post { onComplete(latestText, newMeta) }
                } else {
                    mainHandler.post { onError("Gemini returned an empty response. Tap 'Sign in with Google Gemini' to refresh your session.") }
                }
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: "Network error talking to Google Gemini") }
            } finally {
                conn?.disconnect()
            }
        }
    }
}
