package com.xcluice.play

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class StoreApp(
    val id: String,
    val name: String,
    val developer: String,
    val repoOwner: String,
    val repoName: String,
    val candidatePackages: List<String>,
    val tab: String, // "games" | "apps"
    val category: String,
    val summary: String,
    val tags: List<String>,
    val iconRes: Int,
    val defaultScreenshots: List<String> = emptyList(),
    val isPrivate: Boolean = false,
    val featured: Boolean = false,
    val featuredBadge: String = "",
    val featuredHeadline: String = "",
    val featuredColors: IntArray = intArrayOf(0xFF16222A.toInt(), 0xFF01875F.toInt())
)

data class LiveReleaseInfo(
    val versionTag: String,
    val releaseName: String,
    val whatsNew: String,
    val apkDownloadUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long,
    val publishedAt: String,
    val screenshotUrls: List<String>,
    val releasePageUrl: String,
    val error: String? = null
)

object StoreCatalog {

    val APPS: List<StoreApp> = listOf(
        StoreApp(
            id = "dieforwin",
            name = "Dieforwin",
            developer = "Xcluice Games",
            repoOwner = "Xcluice",
            repoName = "Dieforwin",
            candidatePackages = listOf("com.xcluice.dieforwin"),
            tab = "games",
            category = "Action",
            summary = "Native Android FPS with local Wi-Fi/Hotspot LAN multiplayer, CRASH & Outpost maps, 40 Hz combat sync, and AI bots.",
            tags = listOf("FPS", "LAN Multiplayer", "Offline Bots", "Native"),
            iconRes = R.drawable.app_icon_dieforwin,
            defaultScreenshots = listOf(
                "https://raw.githubusercontent.com/Xcluice/Dieforwin/main/app/src/main/res/drawable-nodpi/menu_bg_cod.webp"
            ),
            featured = true,
            featuredBadge = "MAJOR UPDATE",
            featuredHeadline = "40 Hz LAN Combat & CRASH Map",
            featuredColors = intArrayOf(0xFF16222A.toInt(), 0xFF274046.toInt(), 0xFF01875F.toInt())
        ),
        StoreApp(
            id = "computewars",
            name = "ComputeWars",
            developer = "Xcluice Games",
            repoOwner = "Xcluice",
            repoName = "ComputeWars",
            candidatePackages = listOf("com.xcluice.computewars"),
            tab = "games",
            category = "Strategy",
            summary = "100% pure native Kotlin + OpenGL ES 2.0 3D low-poly AI-race strategy game with walkable golden campus and AGI Monolith.",
            tags = listOf("3D OpenGL ES", "Strategy", "Offline Audio"),
            iconRes = R.drawable.app_icon_computewars,
            isPrivate = true,
            featured = true,
            featuredBadge = "PURE NATIVE 3D ENGINE",
            featuredHeadline = "Build the AGI Monolith on Campus",
            featuredColors = intArrayOf(0xFF1C1917.toInt(), 0xFF44403C.toInt(), 0xFFB45309.toInt())
        ),
        StoreApp(
            id = "oreogem",
            name = "OreoGem",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "OreoGem",
            candidatePackages = listOf("com.xcluice.oreogem"),
            tab = "apps",
            category = "Productivity",
            summary = "Direct on-device Android 8.0+ Gemini client with Real Gemini full-screen mode and right-edge Native switcher.",
            tags = listOf("AI", "Dual Mode", "Oreo 8.0+"),
            iconRes = R.drawable.app_icon_oreogem,
            featured = true,
            featuredBadge = "EDITORS' CHOICE",
            featuredHeadline = "Full Gemini + Native Mode on Oreo",
            featuredColors = intArrayOf(0xFF0F172A.toInt(), 0xFF1E3A5F.toInt(), 0xFF0284C7.toInt())
        ),
        StoreApp(
            id = "pexipdf",
            name = "PexiPDF",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "pexipdf",
            candidatePackages = listOf("com.xcluice.pexipdf"),
            tab = "apps",
            category = "Productivity",
            summary = "Native Jetpack Compose monochrome OLED PDF toolkit with camera scanner, reader, and Share Sheet.",
            tags = listOf("PDF", "Scanner", "OLED"),
            iconRes = R.drawable.app_icon_pexipdf,
            featured = true,
            featuredBadge = "ULTRA-LEAN NATIVE",
            featuredHeadline = "Scan, Merge & Read PDFs Natively",
            featuredColors = intArrayOf(0xFF111827.toInt(), 0xFF1E293B.toInt(), 0xFF2563EB.toInt())
        ),
        StoreApp(
            id = "minimilitia3d",
            name = "MiniMilitia 3D",
            developer = "Xcluice Games",
            repoOwner = "Xcluice",
            repoName = "MiniMilitia3D",
            candidatePackages = listOf("com.xcluice.minimilitia3d"),
            tab = "games",
            category = "Action",
            summary = "True 3D COD-style First-Person Shooter in landscape mode built on OpenGL ES 3.0.",
            tags = listOf("3D FPS", "OpenGL ES 3.0", "Action"),
            iconRes = R.drawable.app_icon_minimilitia3d
        ),
        StoreApp(
            id = "jetstrike",
            name = "JetStrike",
            developer = "Xcluice Games",
            repoOwner = "Xcluice",
            repoName = "Jetstrike",
            candidatePackages = listOf("com.xcluice.jetstrike"),
            tab = "games",
            category = "Action",
            summary = "Fast-paced aerial combat arcade game engineered for responsive mobile touch play.",
            tags = listOf("Arcade", "Aerial Combat"),
            iconRes = R.drawable.app_icon_jetstrike
        ),
        StoreApp(
            id = "xcluice_chat",
            name = "Xcluice Chat",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Xcluice",
            candidatePackages = listOf("com.xcluice.app"),
            tab = "apps",
            category = "Communication",
            summary = "Fast Kotlin messenger backed by Supabase Mumbai and FCM push with BsPatch updates, reactions, and GIFs.",
            tags = listOf("Messaging", "Supabase", "FCM Push"),
            iconRes = R.drawable.app_icon_xcluice_chat
        ),
        StoreApp(
            id = "digitalwellbeing",
            name = "DigitalWellbeing",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "DigitalWellbeing",
            candidatePackages = listOf("com.xcluice.digitalwellbeing"),
            tab = "apps",
            category = "Productivity",
            summary = "Card-style OLED study and screen-time wellbeing companion with geometric hourglass icon.",
            tags = listOf("Focus", "Screen Time", "OLED"),
            iconRes = R.drawable.app_icon_digitalwellbeing
        ),
        StoreApp(
            id = "custosis",
            name = "Custosis",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Custosis",
            candidatePackages = listOf("com.xcluice.custosis"),
            tab = "apps",
            category = "Personalization",
            summary = "Pure native home screen Event Countdown and Custom Name widgets keeping your stock launcher untouched.",
            tags = listOf("Widgets", "Native APIs", "Monochrome"),
            iconRes = R.drawable.app_icon_custosis
        ),
        StoreApp(
            id = "sniptext",
            name = "SnipText",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Klyne",
            candidatePackages = listOf("com.xcluice.sniptext"),
            tab = "apps",
            category = "Tools",
            summary = "Double-Shake to Snip any on-screen text with offline ML Kit OCR, sensitivity control, and Quick Settings tile.",
            tags = listOf("Offline OCR", "Double-Shake", "ML Kit"),
            iconRes = R.drawable.app_icon_sniptext
        ),
        StoreApp(
            id = "oppocaller",
            name = "OppoCaller",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "OppoCaller",
            candidatePackages = listOf("com.xcluice.oppocaller"),
            tab = "apps",
            category = "Communication",
            summary = "Pure native Kotlin & Jetpack Compose dialer with ColorOS-style transitions, haptics, and A-Z rail.",
            tags = listOf("Dialer", "Contacts", "Haptics"),
            iconRes = R.drawable.app_icon_oppocaller,
            isPrivate = true
        ),
        StoreApp(
            id = "blitz",
            name = "Blitz",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Blitz",
            candidatePackages = listOf("com.xcluice.blitz"),
            tab = "apps",
            category = "Tools",
            summary = "AES-GCM encrypted file transfer app over Wi-Fi Direct and Internet relay.",
            tags = listOf("AES-GCM", "Wi-Fi Direct", "Transfer"),
            iconRes = R.drawable.app_icon_blitz
        ),
        StoreApp(
            id = "ytgrab",
            name = "Ytgrab",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Ytgrab",
            candidatePackages = listOf("com.xcluice.ytgrab"),
            tab = "apps",
            category = "Tools",
            summary = "Monochrome YouTube downloader with yt-dlp, native H.264 remuxing, ExoPlayer, and .nomedia storage.",
            tags = listOf("yt-dlp", "H.264", "ExoPlayer"),
            iconRes = R.drawable.app_icon_ytgrab
        ),
        StoreApp(
            id = "secretspace",
            name = "Vanta / SecretSpace",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "SecretSpace",
            candidatePackages = listOf("com.xcluice.thelauncherwearemaking"),
            tab = "apps",
            category = "Personalization",
            summary = "Minimalist private launcher and space built by Xcluice.",
            tags = listOf("Launcher", "Privacy"),
            iconRes = R.drawable.app_icon_secretspace
        ),
        StoreApp(
            id = "glyde",
            name = "Glyde Keyboard",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "glyde-keyboard",
            candidatePackages = listOf("app.lumen.keyboard"),
            tab = "apps",
            category = "Tools",
            summary = "Fast, clean custom Android keyboard engineered for smooth mobile typing.",
            tags = listOf("Keyboard", "Input"),
            iconRes = R.drawable.app_icon_glyde
        ),
        StoreApp(
            id = "salah",
            name = "Salah",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Salah",
            candidatePackages = listOf("com.xcluice.salah"),
            tab = "apps",
            category = "Productivity",
            summary = "Clean prayer time and daily Salah companion app for Android.",
            tags = listOf("Prayer", "Daily"),
            iconRes = R.drawable.app_icon_salah
        ),
        StoreApp(
            id = "manzil",
            name = "Manzil",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Manzil",
            candidatePackages = listOf("com.xcluice.manzil"),
            tab = "apps",
            category = "Productivity",
            summary = "Offline Manzil reader with crisp Arabic script and Urdu interlinear translation.",
            tags = listOf("Arabic", "Urdu", "Offline"),
            iconRes = R.drawable.app_icon_manzil,
            defaultScreenshots = listOf(
                "https://raw.githubusercontent.com/Xcluice/Manzil/main/app/src/main/assets/p01.jpg",
                "https://raw.githubusercontent.com/Xcluice/Manzil/main/app/src/main/assets/p02.jpg"
            )
        ),
        StoreApp(
            id = "iconstudio",
            name = "IconStudio",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Iconstudio",
            candidatePackages = listOf("com.xcluice.iconstudio"),
            tab = "apps",
            category = "Personalization",
            summary = "Custom Android app icon designer and exporter.",
            tags = listOf("Icons", "Design"),
            iconRes = R.drawable.app_icon_iconstudio
        ),
        StoreApp(
            id = "jarvis",
            name = "Jarvis",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "Jarvis",
            candidatePackages = listOf("com.xcluice.jarvis"),
            tab = "apps",
            category = "Productivity",
            summary = "Personal AI voice and assistant app built for Android.",
            tags = listOf("AI", "Assistant"),
            iconRes = R.drawable.app_icon_jarvis
        ),
        StoreApp(
            id = "syllabustracker",
            name = "SyllabusTracker",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "SyllabusTracker",
            candidatePackages = listOf("com.xcluice.syllabus"),
            tab = "apps",
            category = "Productivity",
            summary = "Track subjects, chapters, and revision progress cleanly on mobile.",
            tags = listOf("Study", "Tracker"),
            iconRes = R.drawable.app_icon_syllabustracker
        ),
        StoreApp(
            id = "frostweather",
            name = "FrostWeather",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "FrostWeather",
            candidatePackages = listOf("com.xcluice.frost"),
            tab = "apps",
            category = "Tools",
            summary = "Crisp, minimalist Android weather forecast app.",
            tags = listOf("Weather", "Minimal"),
            iconRes = R.drawable.app_icon_frostweather
        ),
        StoreApp(
            id = "geminishell",
            name = "GeminiShell",
            developer = "Xcluice",
            repoOwner = "Xcluice",
            repoName = "GeminiShell",
            candidatePackages = listOf("com.xcluice.geminishell"),
            tab = "apps",
            category = "Tools",
            summary = "Ultra-lightweight 20 KB native shell launcher for Gemini.",
            tags = listOf("20 KB", "Ultra-Lean"),
            iconRes = R.drawable.app_icon_geminishell
        )
    )

    private val executor = Executors.newFixedThreadPool(4)
    private val cache = HashMap<String, LiveReleaseInfo>()

    fun getCached(appId: String): LiveReleaseInfo? = synchronized(cache) { cache[appId] }

    fun fetchReleaseAsync(
        app: StoreApp,
        githubToken: String?,
        forceRefresh: Boolean = false,
        onResult: (LiveReleaseInfo) -> Unit
    ) {
        if (!forceRefresh) {
            getCached(app.id)?.let {
                onResult(it)
                return
            }
        }
        executor.execute {
            val info = fetchReleaseBlocking(app, githubToken)
            synchronized(cache) { cache[app.id] = info }
            onResult(info)
        }
    }

    private fun fetchReleaseBlocking(app: StoreApp, githubToken: String?): LiveReleaseInfo {
        val releasePage = "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
        try {
            val apiUrl = "https://api.github.com/repos/${app.repoOwner}/${app.repoName}/releases/latest"
            val conn = openGitHubConnection(apiUrl, githubToken)
            val code = conn.responseCode
            if (code == 404 && app.isPrivate && githubToken.isNullOrBlank()) {
                return LiveReleaseInfo(
                    versionTag = "Private",
                    releaseName = app.name,
                    whatsNew = "Add a GitHub Token in Settings (M avatar) to fetch real releases, What's New notes, and APKs from private Xcluice repos.",
                    apkDownloadUrl = null,
                    apkFileName = null,
                    apkSizeBytes = 0L,
                    publishedAt = "",
                    screenshotUrls = app.defaultScreenshots,
                    releasePageUrl = releasePage,
                    error = "Private repo — token needed"
                )
            }
            if (code !in 200..299) {
                return LiveReleaseInfo(
                    versionTag = "Unavailable",
                    releaseName = app.name,
                    whatsNew = "Could not load release notes (HTTP $code).",
                    apkDownloadUrl = null,
                    apkFileName = null,
                    apkSizeBytes = 0L,
                    publishedAt = "",
                    screenshotUrls = app.defaultScreenshots,
                    releasePageUrl = releasePage,
                    error = "HTTP $code"
                )
            }

            val bodyStr = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(bodyStr)
            val tag = json.optString("tag_name", "v1.0.0")
            val name = json.optString("name", tag).ifBlank { tag }
            val notes = json.optString("body", "").trim()
                .ifBlank { "Signed release build published on GitHub Releases." }
            val published = json.optString("published_at", "").take(10)

            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L
            val screenshots = ArrayList<String>()

            val assets: JSONArray? = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val aName = asset.optString("name", "")
                    val dlUrl = asset.optString("browser_download_url", "")
                    if (aName.endsWith(".apk", ignoreCase = true) && apkUrl == null) {
                        apkUrl = dlUrl
                        apkName = aName
                        apkSize = asset.optLong("size", 0L)
                    } else if (aName.endsWith(".png", true) || aName.endsWith(".jpg", true) || aName.endsWith(".webp", true)) {
                        screenshots.add(dlUrl)
                    }
                }
            }

            val mdImgRegex = Regex("!\\[[^\\]]*\\]\\((https?://[^\\s)]+)\\)")
            mdImgRegex.findAll(notes).forEach { m ->
                val url = m.groupValues[1]
                if (!screenshots.contains(url)) screenshots.add(url)
            }

            if (screenshots.size < 5) {
                fetchFolderImages("https://api.github.com/repos/${app.repoOwner}/${app.repoName}/contents/screenshots", githubToken)
                    .forEach { if (!screenshots.contains(it)) screenshots.add(it) }
            }

            if (screenshots.size < 5) {
                fetchFolderImages("https://api.github.com/repos/Xcluice/XcluicePlay/contents/screenshots/${app.id}", githubToken)
                    .forEach { if (!screenshots.contains(it)) screenshots.add(it) }
            }

            if (screenshots.isEmpty()) {
                screenshots.addAll(app.defaultScreenshots)
            }

            return LiveReleaseInfo(
                versionTag = tag,
                releaseName = name,
                whatsNew = notes,
                apkDownloadUrl = apkUrl,
                apkFileName = apkName,
                apkSizeBytes = apkSize,
                publishedAt = published,
                screenshotUrls = screenshots.take(6),
                releasePageUrl = json.optString("html_url", releasePage)
            )
        } catch (e: Exception) {
            return LiveReleaseInfo(
                versionTag = "Offline",
                releaseName = app.name,
                whatsNew = "Check your internet connection and tap to retry.",
                apkDownloadUrl = null,
                apkFileName = null,
                apkSizeBytes = 0L,
                publishedAt = "",
                screenshotUrls = app.defaultScreenshots,
                releasePageUrl = releasePage,
                error = e.message ?: "Network error"
            )
        }
    }

    private fun fetchFolderImages(apiUrl: String, githubToken: String?): List<String> {
        val result = ArrayList<String>()
        try {
            val conn = openGitHubConnection(apiUrl, githubToken)
            if (conn.responseCode in 200..299) {
                val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val name = item.optString("name", "")
                    val dl = item.optString("download_url", "")
                    if (dl.isNotBlank() && (name.endsWith(".png", true) || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) || name.endsWith(".webp", true))) {
                        result.add(dl)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun openGitHubConnection(urlStr: String, githubToken: String?): HttpURLConnection {
        return (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "XcluicePlay-Android/1.1")
            if (!githubToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer ${githubToken.trim()}")
            }
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format("%.0f KB", kb)
        val mb = kb / 1024.0
        return String.format("%.2f MB", mb)
    }
}
