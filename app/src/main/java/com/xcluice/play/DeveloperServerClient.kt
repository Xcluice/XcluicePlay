package com.xcluice.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class DeveloperAccount(
    val token: String,
    val userId: String,
    val username: String,
    val companyName: String,
    val logoUrl: String
)

data class ParsedApkMeta(
    val stagedFile: File,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val fileSizeBytes: Long,
    val iconBitmap: Bitmap?
)

data class PublishAppInput(
    val existingId: String? = null,
    val name: String,
    val packageName: String,
    val versionName: String,
    val tab: String,
    val category: String,
    val summary: String,
    val whatsNew: String,
    val stagedApkFile: File? = null,
    val externalApkOrRepo: String = "",
    val iconBitmap: Bitmap? = null,
    val existingIconUrl: String = "",
    val screenshotUris: List<Uri> = emptyList(),
    val existingScreenshotUrls: List<String> = emptyList()
)

object DeveloperServerClient {

    private const val API_BASE = "https://xcluice.vercel.app/api/play"
    private const val SUPABASE_REST_APPS_URL = "https://xcbqhpuvcjdmchbkrjsd.supabase.co/rest/v1/play_apps?select=*&order=updated_at.desc"
    private const val SUPABASE_REST_OVERRIDES_URL = "https://xcbqhpuvcjdmchbkrjsd.supabase.co/rest/v1/play_overrides?select=*"
    private const val OVERRIDES_CACHE_KEY = "cached_store_overrides_json"
    private const val SUPABASE_PUBLISHABLE_KEY = "sb_publishable_DDJhH8vB4roYrjrOxiigNQ_yfdqPhB4"
    private const val PREFS_NAME = "xcluice_play_dev_prefs"
    private const val CATALOG_CACHE_KEY = "cached_community_catalog_json"
    private const val TOKEN_REFRESH_AGE_MS = 45L * 60L * 1000L // Refresh proactively before 60-min JWT expiry

    private val executor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshLock = Any()
    @Volatile
    private var appContext: Context? = null

    fun getCurrentDeveloper(context: Context): DeveloperAccount? {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val token = p.getString("token", "") ?: ""
        val userId = p.getString("userId", "") ?: ""
        if (token.isBlank() || userId.isBlank()) return null
        return DeveloperAccount(
            token = token,
            userId = userId,
            username = p.getString("username", "") ?: "",
            companyName = p.getString("companyName", "") ?: "",
            logoUrl = p.getString("logoUrl", "") ?: ""
        )
    }

    private fun saveDeveloper(
        context: Context,
        dev: DeveloperAccount,
        refreshToken: String? = null,
        uploadTargetObj: JSONObject? = null
    ) {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("token", dev.token)
            .putString("userId", dev.userId)
            .putString("username", dev.username)
            .putString("companyName", dev.companyName)
            .putString("logoUrl", dev.logoUrl)
            .putLong("tokenSavedAt", System.currentTimeMillis())
        if (!refreshToken.isNullOrBlank()) {
            editor.putString("refreshToken", refreshToken)
        }
        if (uploadTargetObj != null) {
            editor.putString("ut_uploadBaseUrl", uploadTargetObj.optString("uploadBaseUrl", ""))
            editor.putString("ut_publicBaseUrl", uploadTargetObj.optString("publicBaseUrl", ""))
            editor.putString("ut_apiKey", uploadTargetObj.optString("apiKey", ""))
            editor.putString("ut_prefix", uploadTargetObj.optString("prefix", ""))
        }
        editor.apply()
    }

    private fun getCachedUploadTarget(context: Context): UploadTarget? {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val u = p.getString("ut_uploadBaseUrl", "") ?: ""
        val pub = p.getString("ut_publicBaseUrl", "") ?: ""
        val key = p.getString("ut_apiKey", "") ?: ""
        val pre = p.getString("ut_prefix", "") ?: ""
        if (u.isBlank() || pub.isBlank() || key.isBlank() || pre.isBlank()) return null
        return UploadTarget(u, pub, key, pre)
    }

    private fun saveUploadTarget(context: Context, t: UploadTarget) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("ut_uploadBaseUrl", t.uploadBaseUrl)
            .putString("ut_publicBaseUrl", t.publicBaseUrl)
            .putString("ut_apiKey", t.apiKey)
            .putString("ut_prefix", t.prefix)
            .apply()
    }

    fun signOut(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun ensureFreshToken(context: Context, force: Boolean = false): String {
        synchronized(refreshLock) {
            val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val currentToken = p.getString("token", "") ?: ""
            val refreshToken = p.getString("refreshToken", "") ?: ""
            val savedAt = p.getLong("tokenSavedAt", 0L)
            val age = System.currentTimeMillis() - savedAt

            if (!force && currentToken.isNotBlank() && (savedAt > 0L && age < TOKEN_REFRESH_AGE_MS)) {
                return currentToken
            }
            if (refreshToken.isBlank()) {
                return currentToken
            }

            try {
                val resp = apiPost(
                    "$API_BASE?action=refresh",
                    JSONObject().apply { put("refreshToken", refreshToken) },
                    null
                )
                if (resp.optBoolean("ok", false)) {
                    val newToken = resp.optString("token", "")
                    val newRefresh = resp.optString("refreshToken", refreshToken)
                    if (newToken.isNotBlank()) {
                        val ed = p.edit()
                            .putString("token", newToken)
                            .putString("refreshToken", newRefresh)
                            .putLong("tokenSavedAt", System.currentTimeMillis())
                        resp.optJSONObject("uploadTarget")?.let { ut ->
                            ed.putString("ut_uploadBaseUrl", ut.optString("uploadBaseUrl", ""))
                            ed.putString("ut_publicBaseUrl", ut.optString("publicBaseUrl", ""))
                            ed.putString("ut_apiKey", ut.optString("apiKey", ""))
                            ed.putString("ut_prefix", ut.optString("prefix", ""))
                        }
                        ed.apply()
                        return newToken
                    }
                }
            } catch (_: Exception) {
                // Fall back to existing token if offline; caller will handle errors
            }
            return currentToken
        }
    }

    private fun isAuthError(resp: JSONObject): Boolean {
        val code = resp.optInt("_httpCode", 200)
        val err = resp.optString("error", "").lowercase()
        return code == 401 || err.contains("session expired") || err.contains("jwt") || err.contains("expired")
    }

    private fun apiPostAuthed(context: Context, urlStr: String, body: JSONObject): JSONObject {
        var token = ensureFreshToken(context, force = false)
        var resp = apiPost(urlStr, body, token)
        if (!resp.optBoolean("ok", false) && isAuthError(resp)) {
            val refreshed = ensureFreshToken(context, force = true)
            if (refreshed.isNotBlank() && refreshed != token) {
                token = refreshed
                resp = apiPost(urlStr, body, token)
            }
        }
        return resp
    }

    fun extractGitHubRepo(rawUrl: String?): Pair<String, String>? {
        val raw = rawUrl?.trim().orEmpty()
        if (raw.isBlank()) return null
        val ghRegex = Regex("^https?://(?:www\\.)?github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:/.*)?$", RegexOption.IGNORE_CASE)
        val m = ghRegex.matchEntire(raw) ?: return null
        val owner = m.groupValues[1]
        val repo = m.groupValues[2].removeSuffix(".git")
        if (owner.isBlank() || repo.isBlank()) return null
        return owner to repo
    }

    private fun parseCatalogArray(arr: JSONArray): List<Pair<StoreApp, LiveReleaseInfo>> {
        val parsed = ArrayList<Pair<StoreApp, LiveReleaseInfo>>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "")
            if (id.isBlank()) continue
            val name = obj.optString("name", "App")
            val devName = obj.optString("developer", "Developer")
            val devLogo = (obj.optString("developerLogoUrl", "").ifBlank { obj.optString("developer_logo_url", "") }).ifBlank { null }
            val pkg = obj.optString("packageName", "").ifBlank { obj.optString("package_name", "") }
            val version = obj.optString("versionTag", "").ifBlank { obj.optString("version_tag", "v1.0.0") }.ifBlank { "v1.0.0" }
            val tab = if (obj.optString("tab", "apps") == "games") "games" else "apps"
            val category = obj.optString("category", "Tools").ifBlank { "Tools" }
            val summary = obj.optString("summary", "")
            val whatsNew = obj.optString("whatsNew", "").ifBlank { obj.optString("whats_new", "Published on Xcluice Play.") }.ifBlank { "Published on Xcluice Play." }
            val iconUrl = (obj.optString("iconUrl", "").ifBlank { obj.optString("icon_url", "") }).ifBlank { null }
            val apkUrl = (obj.optString("apkDownloadUrl", "").ifBlank { obj.optString("apk_download_url", "") }).ifBlank { null }
            val apkSize = if (obj.has("apkSizeBytes")) obj.optLong("apkSizeBytes", 0L) else obj.optLong("apk_size_bytes", 0L)
            var repoOwner = obj.optString("repoOwner", "").ifBlank { obj.optString("repo_owner", "") }
            var repoName = obj.optString("repoName", "").ifBlank { obj.optString("repo_name", "") }
            val rawReleasePage = obj.optString("releasePageUrl", "").ifBlank { obj.optString("release_page_url", "") }

            // Auto-detect GitHub owner/repo from GitHub .apk or release URLs so updates stay live automatically!
            if (repoOwner.isBlank() || repoName.isBlank()) {
                val inferred = extractGitHubRepo(apkUrl) ?: extractGitHubRepo(rawReleasePage)
                if (inferred != null) {
                    repoOwner = inferred.first
                    repoName = inferred.second
                }
            }

            val releasePage = rawReleasePage.ifBlank {
                if (repoOwner.isNotBlank() && repoName.isNotBlank()) {
                    "https://github.com/$repoOwner/$repoName/releases/latest"
                } else {
                    apkUrl ?: "https://xcluice.vercel.app"
                }
            }
            val ownerId = obj.optString("ownerId", "").ifBlank { obj.optString("owner_id", "") }
            val publishedAt = obj.optString("publishedAt", "").ifBlank { obj.optString("published_at", "") }

            val shots = ArrayList<String>()
            val sArr = obj.optJSONArray("screenshotUrls") ?: obj.optJSONArray("screenshot_urls")
            if (sArr != null) {
                for (j in 0 until sArr.length()) {
                    val u = sArr.optString(j, "")
                    if (u.isNotBlank()) shots.add(u)
                }
            }

            val tags = ArrayList<String>()
            val tArr = obj.optJSONArray("tags")
            if (tArr != null) {
                for (j in 0 until tArr.length()) {
                    val t = tArr.optString(j, "")
                    if (t.isNotBlank()) tags.add(t)
                }
            }
            if (tags.isEmpty()) tags.add(category)

            val storeApp = StoreApp(
                id = id,
                name = name,
                developer = devName,
                repoOwner = repoOwner,
                repoName = repoName,
                candidatePackages = if (pkg.isNotBlank()) listOf(pkg) else emptyList(),
                tab = tab,
                category = category,
                summary = summary,
                tags = tags,
                iconRes = R.drawable.ic_play_monochrome,
                defaultScreenshots = shots,
                isPublicRelease = true,
                remoteIconUrl = iconUrl,
                developerLogoUrl = devLogo,
                isCommunityApp = true,
                ownerId = ownerId
            )

            // Smart-update patch published with the release (the .xpatch sits next to this manifest)
            val deltaManifestUrl = obj.optString("deltaManifestUrl", "").ifBlank { obj.optString("delta_manifest_url", "") }.ifBlank { null }

            val releaseInfo = LiveReleaseInfo(
                versionTag = version,
                releaseName = name,
                whatsNew = whatsNew,
                apkDownloadUrl = apkUrl,
                apkFileName = "$id.apk",
                apkSizeBytes = apkSize,
                publishedAt = publishedAt,
                screenshotUrls = shots,
                releasePageUrl = releasePage,
                deltaManifestUrl = deltaManifestUrl
            )

            parsed.add(storeApp to releaseInfo)
        }
        return parsed
    }

    fun preloadCachedCatalog(context: Context) {
        appContext = context.applicationContext
        try {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(CATALOG_CACHE_KEY, null)
            if (!raw.isNullOrBlank()) {
                val arr = JSONArray(raw)
                val parsed = parseCatalogArray(arr)
                if (parsed.isNotEmpty()) {
                    StoreCatalog.setCommunityApps(parsed)
                }
            }
        } catch (_: Exception) {
        }
        try {
            val rawOv = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(OVERRIDES_CACHE_KEY, null)
            if (!rawOv.isNullOrBlank()) StoreCatalog.setOverrides(JSONArray(rawOv))
        } catch (_: Exception) {
        }
    }

    private fun fetchDirectSupabaseCatalog(): JSONArray? = fetchSupabaseArray(SUPABASE_REST_APPS_URL)

    /** Tiny public table of store-listing edits (tags, descriptions, spotlight...). Cached so the first paint already has them. */
    private fun refreshOverrides(onChanged: () -> Unit) {
        try {
            val arr = fetchSupabaseArray(SUPABASE_REST_OVERRIDES_URL) ?: return
            val text = arr.toString()
            val prefs = appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val changed = prefs?.getString(OVERRIDES_CACHE_KEY, null) != text
            prefs?.edit()?.putString(OVERRIDES_CACHE_KEY, text)?.apply()
            StoreCatalog.setOverrides(arr)
            if (changed) onChanged()
        } catch (_: Exception) {
        }
    }

    private fun fetchSupabaseArray(urlStr: String): JSONArray? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                JSONArray(text)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun fetchCommunityCatalog(onDone: (Boolean) -> Unit) {
        executor.execute { refreshOverrides { mainHandler.post { onDone(true) } } }

        // One small conditional request covers every Xcluice release and any newly published Xcluice app
        StoreCatalog.syncManifestAsync(userInitiated = false) {
            mainHandler.post { onDone(true) }
        }

        executor.execute {
            try {
                // Fast path: direct single-hop read to Supabase Mumbai (skips US Vercel detour!)
                var arr = fetchDirectSupabaseCatalog()
                // Fallback: Vercel /api/play?action=catalog
                if (arr == null) {
                    val resp = apiGet("$API_BASE?action=catalog")
                    if (resp.optBoolean("ok", false)) {
                        arr = resp.optJSONArray("apps") ?: JSONArray()
                    }
                }
                if (arr != null) {
                    val ctx = appContext
                    if (ctx != null) {
                        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putString(CATALOG_CACHE_KEY, arr.toString())
                            .apply()
                    }
                    val parsed = parseCatalogArray(arr)
                    StoreCatalog.setCommunityApps(parsed)
                    mainHandler.post { onDone(true) }

                    // Refresh live GitHub releases for any community app linked to a GitHub repo or GitHub .apk URL
                    parsed.forEach { (app, _) ->
                        if (app.repoOwner.isNotBlank() && app.repoName.isNotBlank()) {
                            StoreCatalog.fetchReleaseAsync(app, forceRefresh = true) {
                                mainHandler.post { onDone(true) }
                            }
                        }
                    }
                } else {
                    mainHandler.post { onDone(false) }
                }
            } catch (_: Exception) {
                mainHandler.post { onDone(false) }
            }
        }
    }

    fun register(
        context: Context,
        username: String,
        password: String,
        companyName: String,
        logoBitmap: Bitmap?,
        onResult: (Result<DeveloperAccount>) -> Unit
    ) {
        executor.execute {
            try {
                val payload = JSONObject().apply {
                    put("username", username.trim())
                    put("password", password)
                    put("companyName", companyName.trim())
                }
                val resp = apiPost("$API_BASE?action=register", payload, null)
                if (!resp.optBoolean("ok", false)) {
                    val err = resp.optString("error", "Registration failed")
                    mainHandler.post { onResult(Result.failure(Exception(err))) }
                    return@execute
                }
                val token = resp.getString("token")
                val refreshToken = resp.optString("refreshToken", "")
                val devObj = resp.getJSONObject("developer")
                val utObj = resp.optJSONObject("uploadTarget")
                var logoUrl = devObj.optString("logoUrl", "")

                val initialAccount = DeveloperAccount(
                    token = token,
                    userId = devObj.getString("userId"),
                    username = devObj.optString("username", username.trim()),
                    companyName = companyName.trim(),
                    logoUrl = logoUrl
                )
                saveDeveloper(context, initialAccount, refreshToken, utObj)

                if (logoBitmap != null) {
                    val target = resolveUploadTarget(context)
                    val pngBytes = bitmapToPngBytes(logoBitmap, 320)
                    logoUrl = uploadBytesWithRetry(
                        context = context,
                        target = target,
                        relativeName = "logo_${System.currentTimeMillis()}.png",
                        contentType = "image/png",
                        data = pngBytes
                    )
                    val profPayload = JSONObject().apply {
                        put("companyName", companyName.trim())
                        put("logoUrl", logoUrl)
                    }
                    apiPostAuthed(context, "$API_BASE?action=profile", profPayload)
                }

                val finalAccount = initialAccount.copy(logoUrl = logoUrl)
                saveDeveloper(context, finalAccount, refreshToken, utObj)
                mainHandler.post { onResult(Result.success(finalAccount)) }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            }
        }
    }

    fun login(
        context: Context,
        username: String,
        password: String,
        onResult: (Result<DeveloperAccount>) -> Unit
    ) {
        executor.execute {
            try {
                val payload = JSONObject().apply {
                    put("username", username.trim())
                    put("password", password)
                }
                val resp = apiPost("$API_BASE?action=login", payload, null)
                if (!resp.optBoolean("ok", false)) {
                    val err = resp.optString("error", "Sign in failed")
                    mainHandler.post { onResult(Result.failure(Exception(err))) }
                    return@execute
                }
                val token = resp.getString("token")
                val refreshToken = resp.optString("refreshToken", "")
                val devObj = resp.getJSONObject("developer")
                val utObj = resp.optJSONObject("uploadTarget")
                val account = DeveloperAccount(
                    token = token,
                    userId = devObj.getString("userId"),
                    username = devObj.optString("username", username.trim()),
                    companyName = devObj.optString("companyName", username.trim()),
                    logoUrl = devObj.optString("logoUrl", "")
                )
                saveDeveloper(context, account, refreshToken, utObj)
                mainHandler.post { onResult(Result.success(account)) }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            }
        }
    }

    fun updateProfile(
        context: Context,
        companyName: String,
        newLogoBitmap: Bitmap?,
        onResult: (Result<DeveloperAccount>) -> Unit
    ) {
        val current = getCurrentDeveloper(context)
        if (current == null) {
            onResult(Result.failure(Exception("Not signed in")))
            return
        }
        executor.execute {
            try {
                ensureFreshToken(context, force = false)
                var logoUrl = current.logoUrl
                if (newLogoBitmap != null) {
                    val target = resolveUploadTarget(context)
                    val pngBytes = bitmapToPngBytes(newLogoBitmap, 320)
                    logoUrl = uploadBytesWithRetry(
                        context = context,
                        target = target,
                        relativeName = "logo_${System.currentTimeMillis()}.png",
                        contentType = "image/png",
                        data = pngBytes
                    )
                }
                val payload = JSONObject().apply {
                    put("companyName", companyName.trim())
                    put("logoUrl", logoUrl)
                }
                val resp = apiPostAuthed(context, "$API_BASE?action=profile", payload)
                if (!resp.optBoolean("ok", false)) {
                    val err = resp.optString("error", "Profile update failed")
                    mainHandler.post { onResult(Result.failure(Exception(err))) }
                    return@execute
                }
                val freshToken = getCurrentDeveloper(context)?.token ?: current.token
                val updated = current.copy(token = freshToken, companyName = companyName.trim(), logoUrl = logoUrl)
                saveDeveloper(context, updated)
                mainHandler.post { onResult(Result.success(updated)) }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            }
        }
    }

    fun publishApp(
        context: Context,
        input: PublishAppInput,
        onStatus: (String) -> Unit,
        onResult: (Result<Unit>) -> Unit
    ) {
        val dev = getCurrentDeveloper(context)
        if (dev == null) {
            onResult(Result.failure(Exception("Please sign in first")))
            return
        }
        executor.execute {
            try {
                mainHandler.post { onStatus("Checking session...") }
                ensureFreshToken(context, force = false)

                var target: UploadTarget? = null
                fun ensureTarget(): UploadTarget {
                    val t = target
                    if (t != null) return t
                    val resolved = resolveUploadTarget(context)
                    target = resolved
                    return resolved
                }

                var apkUrl = ""
                var apkSize = 0L
                var repoOwner = ""
                var repoName = ""
                var releasePageUrl = ""

                if (input.stagedApkFile != null && input.stagedApkFile.exists()) {
                    apkSize = input.stagedApkFile.length()
                    val t = ensureTarget()
                    mainHandler.post { onStatus("Uploading APK (0%)...") }
                    apkUrl = uploadFileWithRetry(
                        context = context,
                        target = t,
                        relativeName = "apk_${System.currentTimeMillis()}.apk",
                        contentType = "application/octet-stream",
                        file = input.stagedApkFile
                    ) { pct ->
                        mainHandler.post { onStatus("Uploading APK ($pct%)...") }
                    }
                    releasePageUrl = apkUrl
                } else {
                    val raw = input.externalApkOrRepo.trim()
                    val ghRegex = Regex("^(?:https?://github\\.com/)?([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:/.*)?$")
                    val ghMatch = ghRegex.matchEntire(raw)
                    if (raw.startsWith("http", ignoreCase = true) && !raw.contains("github.com/", ignoreCase = true)) {
                        apkUrl = raw
                        releasePageUrl = raw
                    } else if (ghMatch != null) {
                        repoOwner = ghMatch.groupValues[1]
                        repoName = ghMatch.groupValues[2].removeSuffix(".git")
                        releasePageUrl = "https://github.com/$repoOwner/$repoName/releases/latest"
                        if (raw.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = raw
                        }
                    } else if (raw.endsWith(".apk", ignoreCase = true) || raw.startsWith("http", ignoreCase = true)) {
                        apkUrl = raw
                        releasePageUrl = raw
                    }
                }

                var iconUrl = input.existingIconUrl
                if (input.iconBitmap != null) {
                    mainHandler.post { onStatus("Uploading app icon...") }
                    val t = ensureTarget()
                    val iconBytes = bitmapToPngBytes(input.iconBitmap, 256)
                    iconUrl = uploadBytesWithRetry(
                        context = context,
                        target = t,
                        relativeName = "icon_${System.currentTimeMillis()}.png",
                        contentType = "image/png",
                        data = iconBytes
                    )
                }

                val shotUrls = ArrayList<String>(input.existingScreenshotUrls)
                if (input.screenshotUris.isNotEmpty()) {
                    val t = ensureTarget()
                    input.screenshotUris.take(4).forEachIndexed { idx, uri ->
                        mainHandler.post { onStatus("Uploading screenshot ${idx + 1}/${input.screenshotUris.size.coerceAtMost(4)}...") }
                        val bmp = decodeScaledBitmap(context, uri, 1080)
                        if (bmp != null) {
                            val jpgBytes = bitmapToJpegBytes(bmp, 82)
                            val u = uploadBytesWithRetry(
                                context = context,
                                target = t,
                                relativeName = "shot_${System.currentTimeMillis()}_$idx.jpg",
                                contentType = "image/jpeg",
                                data = jpgBytes
                            )
                            shotUrls.add(u)
                            bmp.recycle()
                        }
                    }
                }

                mainHandler.post { onStatus("Publishing to Xcluice Play...") }
                val payload = JSONObject().apply {
                    if (!input.existingId.isNullOrBlank()) put("id", input.existingId)
                    put("name", input.name.trim())
                    put("packageName", input.packageName.trim())
                    put("versionName", input.versionName.trim().ifBlank { "v1.0.0" })
                    put("tab", input.tab)
                    put("category", input.category)
                    put("summary", input.summary.trim())
                    put("whatsNew", input.whatsNew.trim())
                    put("iconUrl", iconUrl)
                    put("screenshotUrls", JSONArray(shotUrls))
                    put("apkUrl", apkUrl)
                    put("apkSizeBytes", apkSize)
                    put("repoOwner", repoOwner)
                    put("repoName", repoName)
                    put("releasePageUrl", releasePageUrl)
                }
                val resp = apiPostAuthed(context, "$API_BASE?action=publish", payload)
                if (!resp.optBoolean("ok", false)) {
                    val err = resp.optString("error", "Publish failed")
                    mainHandler.post { onResult(Result.failure(Exception(err))) }
                    return@execute
                }
                mainHandler.post { onResult(Result.success(Unit)) }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            }
        }
    }

    fun deleteApp(context: Context, appId: String, onResult: (Result<Unit>) -> Unit) {
        val dev = getCurrentDeveloper(context)
        if (dev == null) {
            onResult(Result.failure(Exception("Not signed in")))
            return
        }
        executor.execute {
            try {
                val payload = JSONObject().apply { put("id", appId) }
                val resp = apiPostAuthed(context, "$API_BASE?action=delete", payload)
                if (!resp.optBoolean("ok", false)) {
                    val err = resp.optString("error", "Delete failed")
                    mainHandler.post { onResult(Result.failure(Exception(err))) }
                    return@execute
                }
                mainHandler.post { onResult(Result.success(Unit)) }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            }
        }
    }

    fun parsePickedApk(context: Context, uri: Uri, onResult: (Result<ParsedApkMeta>) -> Unit) {
        executor.execute {
            try {
                val staged = File(context.cacheDir, "upload_staging.apk")
                if (staged.exists()) staged.delete()
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(staged).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r == -1) break
                            output.write(buf, 0, r)
                        }
                    }
                } ?: throw Exception("Could not read selected APK")

                val pm = context.packageManager
                @Suppress("DEPRECATION")
                val pkgInfo = pm.getPackageArchiveInfo(staged.absolutePath, 0)
                var appName = staged.nameWithoutExtension
                var pkgName = ""
                var verName = "v1.0.0"
                var iconBmp: Bitmap? = null

                if (pkgInfo != null) {
                    pkgName = pkgInfo.packageName ?: ""
                    val rawVer = pkgInfo.versionName ?: "1.0.0"
                    verName = if (rawVer.startsWith("v", ignoreCase = true)) rawVer else "v$rawVer"
                    val appInfo = pkgInfo.applicationInfo
                    if (appInfo != null) {
                        appInfo.sourceDir = staged.absolutePath
                        appInfo.publicSourceDir = staged.absolutePath
                        val label = appInfo.loadLabel(pm)?.toString()
                        if (!label.isNullOrBlank()) appName = label
                        val iconDr = appInfo.loadIcon(pm)
                        if (iconDr != null) {
                            iconBmp = drawableToBitmap(iconDr, 192)
                        }
                    }
                }

                val meta = ParsedApkMeta(
                    stagedFile = staged,
                    appName = appName,
                    packageName = pkgName,
                    versionName = verName,
                    fileSizeBytes = staged.length(),
                    iconBitmap = iconBmp
                )
                mainHandler.post { onResult(Result.success(meta)) }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            }
        }
    }

    fun decodeScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val raw = context.contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it)
            } ?: return null
            val w = raw.width
            val h = raw.height
            if (w <= maxDim && h <= maxDim) return raw
            val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
            val nw = (w * ratio).toInt().coerceAtLeast(1)
            val nh = (h * ratio).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(raw, nw, nh, true)
            if (scaled != raw) raw.recycle()
            scaled
        } catch (_: Exception) {
            null
        }
    }

    private fun drawableToBitmap(drawable: android.graphics.drawable.Drawable, size: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            return if (src.width > size || src.height > size) {
                Bitmap.createScaledBitmap(src, size, size, true)
            } else src
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bmp
    }

    private fun bitmapToPngBytes(bmp: Bitmap, maxDim: Int): ByteArray {
        val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
            val ratio = maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
            Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * ratio).toInt().coerceAtLeast(1),
                (bmp.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 95, out)
        if (scaled != bmp) scaled.recycle()
        return out.toByteArray()
    }

    private fun bitmapToJpegBytes(bmp: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    private data class UploadTarget(
        val uploadBaseUrl: String,
        val publicBaseUrl: String,
        val apiKey: String,
        val prefix: String
    )

    private fun resolveUploadTarget(context: Context): UploadTarget {
        getCachedUploadTarget(context)?.let { return it }
        var token = ensureFreshToken(context, force = false)
        var resp = apiGet("$API_BASE?action=upload_target", token)
        if (!resp.optBoolean("ok", false) && isAuthError(resp)) {
            val refreshed = ensureFreshToken(context, force = true)
            if (refreshed.isNotBlank()) {
                token = refreshed
                resp = apiGet("$API_BASE?action=upload_target", token)
            }
        }
        if (!resp.optBoolean("ok", false)) {
            throw Exception(resp.optString("error", "Could not initialize upload"))
        }
        val t = UploadTarget(
            uploadBaseUrl = resp.getString("uploadBaseUrl"),
            publicBaseUrl = resp.getString("publicBaseUrl"),
            apiKey = resp.getString("apiKey"),
            prefix = resp.getString("prefix")
        )
        saveUploadTarget(context, t)
        return t
    }

    private fun uploadBytesWithRetry(
        context: Context,
        target: UploadTarget,
        relativeName: String,
        contentType: String,
        data: ByteArray
    ): String {
        var lastErr: Exception? = null
        for (attempt in 1..2) {
            val token = ensureFreshToken(context, force = (attempt > 1))
            try {
                return uploadBytesToTarget(target, token, relativeName, contentType, data)
            } catch (e: Exception) {
                lastErr = e
                val msg = (e.message ?: "").lowercase()
                val shouldRetry = attempt == 1 && (e is IOException || msg.contains("401") || msg.contains("403") || msg.contains("exp") || msg.contains("jwt") || msg.contains("timeout"))
                if (!shouldRetry) throw e
            }
        }
        throw lastErr ?: Exception("Upload failed")
    }

    private fun uploadFileWithRetry(
        context: Context,
        target: UploadTarget,
        relativeName: String,
        contentType: String,
        file: File,
        onProgress: (Int) -> Unit
    ): String {
        var lastErr: Exception? = null
        for (attempt in 1..2) {
            val token = ensureFreshToken(context, force = (attempt > 1))
            try {
                return uploadFileToTarget(target, token, relativeName, contentType, file, onProgress)
            } catch (e: Exception) {
                lastErr = e
                val msg = (e.message ?: "").lowercase()
                val shouldRetry = attempt == 1 && (e is IOException || msg.contains("401") || msg.contains("403") || msg.contains("exp") || msg.contains("jwt") || msg.contains("timeout"))
                if (!shouldRetry) throw e
            }
        }
        throw lastErr ?: Exception("APK upload failed")
    }

    private fun uploadBytesToTarget(
        target: UploadTarget,
        token: String,
        relativeName: String,
        contentType: String,
        data: ByteArray
    ): String {
        val fullPath = "${target.prefix}/$relativeName"
        val url = "${target.uploadBaseUrl}/$fullPath"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 90_000
            doOutput = true
            setFixedLengthStreamingMode(data.size)
            setRequestProperty("apikey", target.apiKey)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("x-upsert", "true")
            setRequestProperty("Connection", "close")
            setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
        }
        try {
            conn.outputStream.use { it.write(data) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                throw Exception("Upload failed ($code): $err")
            }
            return "${target.publicBaseUrl}/$fullPath"
        } finally {
            conn.disconnect()
        }
    }

    private fun uploadFileToTarget(
        target: UploadTarget,
        token: String,
        relativeName: String,
        contentType: String,
        file: File,
        onProgress: (Int) -> Unit
    ): String {
        val fullPath = "${target.prefix}/$relativeName"
        val url = "${target.uploadBaseUrl}/$fullPath"
        val total = file.length().coerceAtLeast(1L)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 45_000
            readTimeout = 300_000
            doOutput = true
            setFixedLengthStreamingMode(total)
            setRequestProperty("apikey", target.apiKey)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("x-upsert", "true")
            setRequestProperty("Connection", "close")
            setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
        }
        try {
            val buf = ByteArray(64 * 1024)
            var sent = 0L
            var lastPct = -1
            FileInputStream(file).use { input ->
                conn.outputStream.use { output ->
                    while (true) {
                        val r = input.read(buf)
                        if (r == -1) break
                        output.write(buf, 0, r)
                        sent += r
                        val pct = ((sent * 100L) / total).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                    output.flush()
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                throw Exception("APK upload failed ($code): $err")
            }
            return "${target.publicBaseUrl}/$fullPath"
        } finally {
            conn.disconnect()
        }
    }

    private fun apiGet(urlStr: String, token: String? = null): JSONObject {
        var lastErr: Exception? = null
        for (attempt in 1..2) {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 30_000
                readTimeout = 45_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Connection", "close")
                setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
                if (!token.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
                val obj = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                obj.put("_httpCode", code)
                return obj
            } catch (e: IOException) {
                lastErr = e
                if (attempt == 2) throw e
            } finally {
                conn.disconnect()
            }
        }
        throw lastErr ?: IOException("Network request failed")
    }

    private fun apiPost(urlStr: String, body: JSONObject, token: String?): JSONObject {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        var lastErr: Exception? = null
        for (attempt in 1..2) {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 45_000
                doOutput = true
                setFixedLengthStreamingMode(bytes.size)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Connection", "close")
                setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
                if (!token.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }
            try {
                conn.outputStream.use { it.write(bytes) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
                val obj = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                obj.put("_httpCode", code)
                return obj
            } catch (e: IOException) {
                lastErr = e
                if (attempt == 2) throw e
            } finally {
                conn.disconnect()
            }
        }
        throw lastErr ?: IOException("Network request failed")
    }
}
