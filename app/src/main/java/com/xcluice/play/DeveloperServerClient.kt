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
    private const val PREFS_NAME = "xcluice_play_dev_prefs"

    private val executor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())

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

    private fun saveDeveloper(context: Context, dev: DeveloperAccount) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("token", dev.token)
            .putString("userId", dev.userId)
            .putString("username", dev.username)
            .putString("companyName", dev.companyName)
            .putString("logoUrl", dev.logoUrl)
            .apply()
    }

    fun signOut(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun fetchCommunityCatalog(onDone: (Boolean) -> Unit) {
        executor.execute {
            try {
                val resp = apiGet("$API_BASE?action=catalog")
                if (resp.optBoolean("ok", false)) {
                    val arr = resp.optJSONArray("apps") ?: JSONArray()
                    val parsed = ArrayList<Pair<StoreApp, LiveReleaseInfo>>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "").ifBlank { continue }
                        val name = obj.optString("name", "App")
                        val devName = obj.optString("developer", "Developer")
                        val devLogo = obj.optString("developerLogoUrl", "").ifBlank { null }
                        val pkg = obj.optString("packageName", "")
                        val version = obj.optString("versionTag", "v1.0.0")
                        val tab = if (obj.optString("tab", "apps") == "games") "games" else "apps"
                        val category = obj.optString("category", "Tools")
                        val summary = obj.optString("summary", "")
                        val whatsNew = obj.optString("whatsNew", "Published on Xcluice Play.")
                        val iconUrl = obj.optString("iconUrl", "").ifBlank { null }
                        val apkUrl = obj.optString("apkDownloadUrl", "").ifBlank { null }
                        val apkSize = obj.optLong("apkSizeBytes", 0L)
                        val repoOwner = obj.optString("repoOwner", "")
                        val repoName = obj.optString("repoName", "")
                        val releasePage = obj.optString("releasePageUrl", "").ifBlank {
                            if (repoOwner.isNotBlank() && repoName.isNotBlank()) {
                                "https://github.com/$repoOwner/$repoName/releases/latest"
                            } else {
                                apkUrl ?: "https://xcluice.vercel.app"
                            }
                        }
                        val ownerId = obj.optString("ownerId", "")
                        val publishedAt = obj.optString("publishedAt", "")

                        val shots = ArrayList<String>()
                        val sArr = obj.optJSONArray("screenshotUrls")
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

                        val releaseInfo = LiveReleaseInfo(
                            versionTag = version,
                            releaseName = name,
                            whatsNew = whatsNew,
                            apkDownloadUrl = apkUrl,
                            apkFileName = "$id.apk",
                            apkSizeBytes = apkSize,
                            publishedAt = publishedAt,
                            screenshotUrls = shots,
                            releasePageUrl = releasePage
                        )

                        parsed.add(storeApp to releaseInfo)
                    }
                    StoreCatalog.setCommunityApps(parsed)
                    mainHandler.post { onDone(true) }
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
                val devObj = resp.getJSONObject("developer")
                var logoUrl = devObj.optString("logoUrl", "")

                if (logoBitmap != null) {
                    val target = getUploadTarget(token)
                    val pngBytes = bitmapToPngBytes(logoBitmap, 320)
                    logoUrl = uploadBytesToTarget(
                        target = target,
                        token = token,
                        relativeName = "logo_${System.currentTimeMillis()}.png",
                        contentType = "image/png",
                        data = pngBytes
                    )
                    val profPayload = JSONObject().apply {
                        put("companyName", companyName.trim())
                        put("logoUrl", logoUrl)
                    }
                    apiPost("$API_BASE?action=profile", profPayload, token)
                }

                val account = DeveloperAccount(
                    token = token,
                    userId = devObj.getString("userId"),
                    username = devObj.optString("username", username.trim()),
                    companyName = companyName.trim(),
                    logoUrl = logoUrl
                )
                saveDeveloper(context, account)
                mainHandler.post { onResult(Result.success(account)) }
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
                val devObj = resp.getJSONObject("developer")
                val account = DeveloperAccount(
                    token = token,
                    userId = devObj.getString("userId"),
                    username = devObj.optString("username", username.trim()),
                    companyName = devObj.optString("companyName", username.trim()),
                    logoUrl = devObj.optString("logoUrl", "")
                )
                saveDeveloper(context, account)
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
                var logoUrl = current.logoUrl
                if (newLogoBitmap != null) {
                    val target = getUploadTarget(current.token)
                    val pngBytes = bitmapToPngBytes(newLogoBitmap, 320)
                    logoUrl = uploadBytesToTarget(
                        target = target,
                        token = current.token,
                        relativeName = "logo_${System.currentTimeMillis()}.png",
                        contentType = "image/png",
                        data = pngBytes
                    )
                }
                val payload = JSONObject().apply {
                    put("companyName", companyName.trim())
                    put("logoUrl", logoUrl)
                }
                val resp = apiPost("$API_BASE?action=profile", payload, current.token)
                if (!resp.optBoolean("ok", false)) {
                    val err = resp.optString("error", "Profile update failed")
                    mainHandler.post { onResult(Result.failure(Exception(err))) }
                    return@execute
                }
                val updated = current.copy(companyName = companyName.trim(), logoUrl = logoUrl)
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
                var target: UploadTarget? = null
                fun ensureTarget(): UploadTarget {
                    val t = target
                    if (t != null) return t
                    val fresh = getUploadTarget(dev.token)
                    target = fresh
                    return fresh
                }

                // 1. Upload APK if picked from phone, or parse GitHub/URL link
                var apkUrl = ""
                var apkSize = 0L
                var repoOwner = ""
                var repoName = ""
                var releasePageUrl = ""

                if (input.stagedApkFile != null && input.stagedApkFile.exists()) {
                    apkSize = input.stagedApkFile.length()
                    val t = ensureTarget()
                    mainHandler.post { onStatus("Uploading APK (0%)...") }
                    apkUrl = uploadFileToTarget(
                        target = t,
                        token = dev.token,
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
                    } else if (raw.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = raw
                        releasePageUrl = raw
                    } else if (ghMatch != null) {
                        repoOwner = ghMatch.groupValues[1]
                        repoName = ghMatch.groupValues[2].removeSuffix(".git")
                        releasePageUrl = "https://github.com/$repoOwner/$repoName/releases/latest"
                    } else if (raw.startsWith("http", ignoreCase = true)) {
                        apkUrl = raw
                        releasePageUrl = raw
                    }
                }

                // 2. Upload App Icon if provided
                var iconUrl = input.existingIconUrl
                if (input.iconBitmap != null) {
                    mainHandler.post { onStatus("Uploading app icon...") }
                    val t = ensureTarget()
                    val iconBytes = bitmapToPngBytes(input.iconBitmap, 256)
                    iconUrl = uploadBytesToTarget(
                        target = t,
                        token = dev.token,
                        relativeName = "icon_${System.currentTimeMillis()}.png",
                        contentType = "image/png",
                        data = iconBytes
                    )
                }

                // 3. Upload Screenshots if picked
                val shotUrls = ArrayList<String>(input.existingScreenshotUrls)
                if (input.screenshotUris.isNotEmpty()) {
                    val t = ensureTarget()
                    input.screenshotUris.take(4).forEachIndexed { idx, uri ->
                        mainHandler.post { onStatus("Uploading screenshot ${idx + 1}/${input.screenshotUris.size.coerceAtMost(4)}...") }
                        val bmp = decodeScaledBitmap(context, uri, 1080)
                        if (bmp != null) {
                            val jpgBytes = bitmapToJpegBytes(bmp, 82)
                            val u = uploadBytesToTarget(
                                target = t,
                                token = dev.token,
                                relativeName = "shot_${System.currentTimeMillis()}_$idx.jpg",
                                contentType = "image/jpeg",
                                data = jpgBytes
                            )
                            shotUrls.add(u)
                            bmp.recycle()
                        }
                    }
                }

                // 4. Publish metadata to custom server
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
                val resp = apiPost("$API_BASE?action=publish", payload, dev.token)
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
                val resp = apiPost("$API_BASE?action=delete", payload, dev.token)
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
                        val buf = ByteArray(16 * 1024)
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

    private fun getUploadTarget(token: String): UploadTarget {
        val resp = apiGet("$API_BASE?action=upload_target", token)
        if (!resp.optBoolean("ok", false)) {
            throw Exception(resp.optString("error", "Could not initialize upload"))
        }
        return UploadTarget(
            uploadBaseUrl = resp.getString("uploadBaseUrl"),
            publicBaseUrl = resp.getString("publicBaseUrl"),
            apiKey = resp.getString("apiKey"),
            prefix = resp.getString("prefix")
        )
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
            connectTimeout = 15000
            readTimeout = 30000
            doOutput = true
            setFixedLengthStreamingMode(data.size)
            setRequestProperty("apikey", target.apiKey)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("x-upsert", "true")
            setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
        }
        conn.outputStream.use { it.write(data) }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
            throw Exception("Upload failed ($code): $err")
        }
        return "${target.publicBaseUrl}/$fullPath"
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
            connectTimeout = 20000
            readTimeout = 120000
            doOutput = true
            setFixedLengthStreamingMode(total)
            setRequestProperty("apikey", target.apiKey)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("x-upsert", "true")
            setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
        }
        val buf = ByteArray(16 * 1024)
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
            }
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
            throw Exception("APK upload failed ($code): $err")
        }
        return "${target.publicBaseUrl}/$fullPath"
    }

    private fun apiGet(urlStr: String, token: String? = null): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
            if (!token.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        return try { JSONObject(text) } catch (_: Exception) { JSONObject() }
    }

    private fun apiPost(urlStr: String, body: JSONObject, token: String?): JSONObject {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12000
            readTimeout = 20000
            doOutput = true
            setFixedLengthStreamingMode(bytes.size)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
            if (!token.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        conn.outputStream.use { it.write(bytes) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        return try { JSONObject(text) } catch (_: Exception) { JSONObject() }
    }
}
