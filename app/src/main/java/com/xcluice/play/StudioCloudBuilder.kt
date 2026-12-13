package com.xcluice.play

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class StudioBuildResult(
    val buildId: String,
    val status: String, // queued | in_progress | finalizing | success | failure
    val apkDownloadUrl: String? = null,
    val apkFileName: String? = null,
    val apkSizeBytes: Long = 0L,
    val releasePageUrl: String? = null,
    val errorLog: String? = null
)

object StudioCloudBuilder {
    private const val STUDIO_API = "https://xcluice.vercel.app/api/studio"
    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Smart Gemini Task wrapper: handles ANY coding, planning, debugging, or autonomous Android app task.
     * Only requires MainActivity.kt when the user asks to build/create/edit an Android app.
     */
    fun buildAgentTaskPrompt(
        appName: String,
        packageName: String,
        accentColor: String,
        userRequest: String,
        isFollowUp: Boolean,
        hasExistingCode: Boolean
    ): String {
        val lower = userRequest.lowercase()
        val wantsApp = hasExistingCode ||
            lower.contains("build") || lower.contains("create an app") || lower.contains("make an app") ||
            lower.contains("android app") || lower.contains("apk") || lower.contains("calculator") ||
            lower.contains("timer") || lower.contains("tracker") || lower.contains("game") ||
            lower.contains("fix this kotlin")

        if (!wantsApp) {
            return """
You are Xcluice Studio, an autonomous Gemini coding & task agent running inside Xcluice Play.
Complete this user task cleanly, concisely, and thoroughly:
"$userRequest"

If the task involves a plan or checklist, present clear concise steps. If the user asks to build an Android app later, you can output a complete pure-native `MainActivity.kt` in a ```kotlin block.
            """.trimIndent()
        }

        return buildSystemWrappedPrompt(appName, packageName, accentColor, userRequest, isFollowUp)
    }

    fun buildSystemWrappedPrompt(
        appName: String,
        packageName: String,
        accentColor: String,
        userRequest: String,
        isFollowUp: Boolean
    ): String {
        if (isFollowUp) {
            return """
Update the Android app based on this request:
$userRequest

CRITICAL RULES:
- Return the COMPLETE updated `MainActivity.kt` inside a single ```kotlin ... ``` code fence.
- Use ONLY pure native Android OS APIs (`android.app.Activity`, `android.widget.*`, `android.view.*`, `android.graphics.*`, `android.animation.*`, `android.os.*`, `android.content.*`, `android.webkit.*`, `android.media.*`, `android.hardware.*`).
- NEVER import `androidx.*`, `com.google.android.material.*`, or Jetpack Compose.
- Package MUST be `package $packageName`, class MUST be `class MainActivity : Activity()`.
- Include smooth native animations and crisp drawn icons (no unicode symbols), proper status bar padding, and zero crashes on Android 8.0+ (minSdk 26).
            """.trimIndent()
        }
        return """
You are Xcluice Studio, an autonomous Gemini Android engineering agent.
Execute this task and build a complete, polished, self-contained Android app:
"$userRequest"

App metadata:
- App Name: $appName
- Package: $packageName
- Accent Color: $accentColor

CRITICAL RULES (MUST FOLLOW SO CLOUD GRADLE BUILD SUCCEEDS):
1. Return the COMPLETE, self-contained `MainActivity.kt` inside a single ```kotlin ... ``` code fence.
2. Package MUST be `package $packageName` and main class MUST be `class MainActivity : Activity()`.
3. Use ONLY standard Android SDK APIs (`android.app.*`, `android.widget.*`, `android.view.*`, `android.graphics.*`, `android.graphics.drawable.*`, `android.animation.*`, `android.os.*`, `android.content.*`, `android.text.*`, `android.webkit.*`, `android.media.*`, `org.json.*`, `java.*`, `kotlin.*`).
4. NEVER import `androidx.*`, `com.google.android.material.*`, `R.layout.*`, `R.id.*`, or Jetpack Compose — build the entire UI programmatically in Kotlin with rounded `GradientDrawable` cards, smooth native animations, crisp typography, and proper system bar padding.
5. Make every button, input, and feature genuinely functional.
6. Before the ```kotlin block, give a short 2-line task summary of what you built.
        """.trimIndent()
    }

    fun extractKotlinCode(geminiReply: String): String? {
        val ktFence = Regex("```(?:kotlin|kt)\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        val m = ktFence.find(geminiReply)
        if (m != null && m.groupValues[1].contains("class MainActivity")) {
            return m.groupValues[1].trim()
        }
        val anyFence = Regex("```\\s*\\n([\\s\\S]*?)```")
        val m2 = anyFence.findAll(geminiReply).firstOrNull { it.groupValues[1].contains("class MainActivity") }
        return m2?.groupValues?.get(1)?.trim()
    }

    fun stripCodeBlocksForChat(geminiReply: String): String {
        val cleaned = Regex("```[\\s\\S]*?```").replace(geminiReply, "\n[Updated MainActivity.kt]\n").trim()
        return if (cleaned.length > 520) cleaned.take(520) + "..." else cleaned
    }

    fun slugPackage(appName: String): String {
        val clean = appName.lowercase().replace(Regex("[^a-z0-9]+"), "").take(22)
        return "com.xcluice.studio.${clean.ifBlank { "app" }}"
    }

    fun startBuild(
        context: Context,
        appName: String,
        packageName: String,
        versionName: String,
        accentColor: String,
        mainActivityKt: String,
        onResult: (Result<String>) -> Unit
    ) {
        val dev = DeveloperServerClient.getCurrentDeveloper(context)
        if (dev == null) {
            onResult(Result.failure(Exception("Sign in to your Xcluice Play Developer Account in Me -> Console first.")))
            return
        }
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                val payload = JSONObject().apply {
                    put("appName", appName.trim())
                    put("packageName", packageName.trim())
                    put("versionName", versionName.trim().ifBlank { "1.0.0" })
                    put("versionCode", 1)
                    put("accentColor", accentColor)
                    put("mainActivityKt", mainActivityKt)
                    put("permissions", JSONArray().put("android.permission.INTERNET").put("android.permission.VIBRATE"))
                }
                val bytes = payload.toString().toByteArray(Charsets.UTF_8)
                conn = (URL("$STUDIO_API?action=build").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 25_000
                    readTimeout = 45_000
                    setFixedLengthStreamingMode(bytes.size)
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Authorization", "Bearer ${dev.token}")
                    setRequestProperty("User-Agent", "XcluicePlay-Android/1.5")
                }
                conn.outputStream.use { it.write(bytes) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                if (code in 200..299 && json.optBoolean("ok", false)) {
                    val buildId = json.optString("buildId", "")
                    mainHandler.post { onResult(Result.success(buildId)) }
                } else {
                    val err = json.optString("error", "Cloud build request failed (HTTP $code)")
                    mainHandler.post { onResult(Result.failure(Exception(err))) }
                }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            } finally {
                conn?.disconnect()
            }
        }
    }

    fun pollBuildStatus(buildId: String, onResult: (Result<StudioBuildResult>) -> Unit) {
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("$STUDIO_API?action=status&buildId=$buildId").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "XcluicePlay-Android/1.5")
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
                val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                if (code in 200..299 && json.optBoolean("ok", false)) {
                    val res = StudioBuildResult(
                        buildId = buildId,
                        status = json.optString("status", "in_progress"),
                        apkDownloadUrl = json.optString("apkDownloadUrl", "").ifBlank { null },
                        apkFileName = json.optString("apkFileName", "").ifBlank { null },
                        apkSizeBytes = json.optLong("apkSizeBytes", 0L),
                        releasePageUrl = json.optString("releasePageUrl", "").ifBlank { null },
                        errorLog = json.optString("errorLog", "").ifBlank { null }
                    )
                    mainHandler.post { onResult(Result.success(res)) }
                } else {
                    mainHandler.post { onResult(Result.failure(Exception(json.optString("error", "HTTP $code")))) }
                }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            } finally {
                conn?.disconnect()
            }
        }
    }

    fun downloadAndInstallApk(
        context: Context,
        buildId: String,
        apkUrl: String,
        versionName: String,
        onStatus: (String) -> Unit,
        onDone: (Result<Unit>) -> Unit
    ) {
        if (!ApkInstaller.canInstallPackages(context)) {
            ApkInstaller.openInstallPermissionSettings(context)
            onDone(Result.failure(Exception("Allow 'Install unknown apps' for Xcluice Play, then tap Install again.")))
            return
        }
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                mainHandler.post { onStatus("Downloading APK...") }
                val outFile = File(context.cacheDir, "studio_$buildId.apk")
                if (outFile.exists()) outFile.delete()
                conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "XcluicePlay-Android/1.5")
                }
                val code = conn.responseCode
                if (code !in 200..299) throw Exception("APK download failed (HTTP $code)")
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r == -1) break
                            output.write(buf, 0, r)
                        }
                    }
                }
                mainHandler.post { onStatus("Launching installer...") }
                val res = ApkInstaller.installApkInApp(context, "studio_$buildId", outFile, versionName)
                mainHandler.post { onDone(res) }
            } catch (e: Exception) {
                mainHandler.post { onDone(Result.failure(e)) }
            } finally {
                conn?.disconnect()
            }
        }
    }
}
