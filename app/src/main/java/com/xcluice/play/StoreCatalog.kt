package com.xcluice.play

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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
    val isPublicRelease: Boolean = true,
    val featured: Boolean = false,
    val featuredBadge: String = "",
    val featuredHeadline: String = "",
    val featuredColors: IntArray = intArrayOf(0xFF16222A.toInt(), 0xFF01875F.toInt()),
    val remoteIconUrl: String? = null,
    val developerLogoUrl: String? = null,
    val isCommunityApp: Boolean = false,
    val ownerId: String = ""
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
    val error: String? = null,
    val deltaManifestUrl: String? = null,
    val releaseAssets: Map<String, String> = emptyMap()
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
            isPublicRelease = false,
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
            candidatePackages = listOf("com.xcluice.phone", "com.xcluice.oppocaller"),
            tab = "apps",
            category = "Communication",
            summary = "Pure native Kotlin dialer with smooth transitions, tactile haptics, and fast A-Z contact rail.",
            tags = listOf("Dialer", "Contacts", "Haptics"),
            iconRes = R.drawable.app_icon_oppocaller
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

    val communityApps = CopyOnWriteArrayList<StoreApp>()
    val discoveredApps = CopyOnWriteArrayList<StoreApp>()

    // ---- Remote store-listing overrides (tags, descriptions, spotlight cards, order, hiding) ----
    // Managed from the Xcluice Play developer MCP; read from the small public play_overrides table.
    data class AppOverride(
        val appId: String,
        val name: String?, val summary: String?, val category: String?, val tab: String?,
        val tags: List<String>?, val screenshots: List<String>?, val iconUrl: String?,
        val hidden: Boolean, val sortOrder: Int?,
        val featured: Boolean?, val badge: String?, val headline: String?, val colors: IntArray?, val featuredOrder: Int?
    )

    @Volatile
    private var overrides: Map<String, AppOverride> = emptyMap()

    private fun JSONObject.optStr(key: String): String? =
        if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

    private fun JSONObject.optIntOrNull(key: String): Int? = if (isNull(key)) null else optInt(key)

    private fun JSONObject.optStrList(key: String): List<String>? {
        val a = optJSONArray(key) ?: return null
        return (0 until a.length()).map { a.optString(it, "") }.filter { it.isNotBlank() }
    }

    private fun parseHexColor(hex: String): Int? = try {
        (0xFF000000L or java.lang.Long.parseLong(hex.trim().removePrefix("#"), 16)).toInt()
    } catch (_: Exception) {
        null
    }

    fun setOverrides(arr: JSONArray) {
        val map = HashMap<String, AppOverride>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("app_id", "")
            if (id.isBlank()) continue
            val colors = o.optStrList("featured_colors")?.mapNotNull { parseHexColor(it) }?.takeIf { it.size >= 2 }?.toIntArray()
            map[id] = AppOverride(
                appId = id,
                name = o.optStr("name"), summary = o.optStr("summary"), category = o.optStr("category"),
                tab = o.optStr("tab")?.takeIf { it == "apps" || it == "games" },
                tags = o.optStrList("tags"), screenshots = o.optStrList("screenshot_urls"), iconUrl = o.optStr("icon_url"),
                hidden = o.optBoolean("hidden", false), sortOrder = o.optIntOrNull("sort_order"),
                featured = if (o.isNull("featured")) null else o.optBoolean("featured"),
                badge = o.optStr("featured_badge"), headline = o.optStr("featured_headline"),
                colors = colors, featuredOrder = o.optIntOrNull("featured_order")
            )
        }
        overrides = map
    }

    private fun applyOverride(app: StoreApp, o: AppOverride): StoreApp {
        val featured = o.featured ?: app.featured
        return app.copy(
            name = o.name ?: app.name,
            summary = o.summary ?: app.summary,
            category = o.category ?: app.category,
            tab = o.tab ?: app.tab,
            tags = o.tags?.takeIf { it.isNotEmpty() } ?: app.tags,
            defaultScreenshots = o.screenshots?.takeIf { it.isNotEmpty() } ?: app.defaultScreenshots,
            remoteIconUrl = o.iconUrl ?: app.remoteIconUrl,
            featured = featured,
            featuredBadge = o.badge ?: app.featuredBadge.ifBlank { if (featured) "FEATURED" else "" },
            featuredHeadline = o.headline ?: app.featuredHeadline.ifBlank { if (featured) (o.name ?: app.name) else "" },
            featuredColors = o.colors ?: app.featuredColors
        )
    }

    private fun withOverrides(list: List<StoreApp>): List<StoreApp> {
        val ov = overrides
        if (ov.isEmpty()) return list
        return list
            .filter { ov[it.id]?.hidden != true }
            .map { app -> ov[app.id]?.let { applyOverride(app, it) } ?: app }
            .sortedBy { ov[it.id]?.sortOrder ?: 1000 }
    }

    fun allApps(): List<StoreApp> = withOverrides(communityApps.toList() + discoveredApps.toList() + APPS)

    /** Developer-uploaded apps with overrides applied (used by the "Developer Releases" shelf). */
    fun communityShelf(): List<StoreApp> = withOverrides(communityApps.toList())

    /** Spotlight / featured cards for a tab, in the order set from the MCP. */
    fun featuredApps(tab: String): List<StoreApp> =
        allApps().filter { it.featured && it.tab == tab }.sortedBy { overrides[it.id]?.featuredOrder ?: 500 }

    fun setCommunityApps(items: List<Pair<StoreApp, LiveReleaseInfo>>) {
        communityApps.clear()
        synchronized(cache) {
            items.forEach { (app, release) ->
                communityApps.add(app)
                val existing = cache[app.id]
                val hasGitHubRepo = app.repoOwner.isNotBlank() && app.repoName.isNotBlank()
                if (existing != null && hasGitHubRepo && existing.releasePageUrl.contains("github.com/", ignoreCase = true) && existing.versionTag != release.versionTag) {
                    val mergedShots = if (release.screenshotUrls.isNotEmpty()) release.screenshotUrls else existing.screenshotUrls
                    cache[app.id] = existing.copy(screenshotUrls = mergedShots)
                } else {
                    val saved = if (hasGitHubRepo) loadPersisted(app.id) else null
                    if (saved != null && saved.versionTag == release.versionTag) {
                        cache[app.id] = saved.copy(
                            screenshotUrls = release.screenshotUrls.ifEmpty { saved.screenshotUrls }
                        )
                    } else {
                        cache[app.id] = release
                        if (hasGitHubRepo) forgetChecked(app.id)
                    }
                }
            }
        }
        val communityRepos = items.mapNotNull { (app, _) ->
            if (app.repoOwner.equals("Xcluice", ignoreCase = true) && app.repoName.isNotBlank()) {
                app.repoName.lowercase()
            } else null
        }.toSet()
        if (communityRepos.isNotEmpty()) {
            discoveredApps.removeAll { it.repoName.lowercase() in communityRepos }
        }
    }

    private val executor = Executors.newFixedThreadPool(4)
    private val cache = HashMap<String, LiveReleaseInfo>()

    // ---- On-disk release cache: info + ETag + time of last successful check, per app ----
    private const val REL_PREFS = "xcluice_release_cache_v1"
    private const val DISCOVERY_PREFS = "xcluice_discovered_apps_v1"
    // Short 1-minute cooldown: ETag 304 responses do not count against GitHub's primary rate limit.
    private const val RELEASE_TTL_MS = 60 * 1000L
    private const val DISCOVERY_TTL_MS = 2 * 60 * 1000L
    private val IGNORED_DISCOVERY_REPOS = setOf("xcluiceplay", "xcluicestudiobuilder")
    private val discoveryInFlight = AtomicBoolean(false)
    private var appCtx: Context? = null

    private fun relPrefs() = appCtx?.getSharedPreferences(REL_PREFS, Context.MODE_PRIVATE)
    private fun discoveryPrefs() = appCtx?.getSharedPreferences(DISCOVERY_PREFS, Context.MODE_PRIVATE)

    private fun isFresh(appId: String): Boolean {
        val cached = getCached(appId)
        if (cached == null || cached.apkDownloadUrl.isNullOrBlank()) return false
        val at = relPrefs()?.getLong("at_$appId", 0L) ?: 0L
        val age = System.currentTimeMillis() - at
        return at > 0L && age in 0..RELEASE_TTL_MS
    }

    private fun markChecked(appId: String) {
        relPrefs()?.edit()?.putLong("at_$appId", System.currentTimeMillis())?.apply()
    }

    private fun forgetChecked(appId: String) {
        relPrefs()?.edit()?.remove("at_$appId")?.apply()
    }

    private fun infoToJson(i: LiveReleaseInfo): JSONObject = JSONObject().apply {
        put("versionTag", i.versionTag)
        put("releaseName", i.releaseName)
        put("whatsNew", i.whatsNew)
        put("apkDownloadUrl", i.apkDownloadUrl ?: "")
        put("apkFileName", i.apkFileName ?: "")
        put("apkSizeBytes", i.apkSizeBytes)
        put("publishedAt", i.publishedAt)
        put("screenshotUrls", JSONArray(i.screenshotUrls))
        put("releasePageUrl", i.releasePageUrl)
        put("deltaManifestUrl", i.deltaManifestUrl ?: "")
        put("releaseAssets", JSONObject(i.releaseAssets as Map<*, *>))
    }

    private fun jsonToInfo(o: JSONObject): LiveReleaseInfo {
        val shots = ArrayList<String>()
        o.optJSONArray("screenshotUrls")?.let { for (k in 0 until it.length()) shots.add(it.optString(k)) }
        val assets = HashMap<String, String>()
        o.optJSONObject("releaseAssets")?.let { a -> a.keys().forEach { k -> assets[k] = a.optString(k) } }
        return LiveReleaseInfo(
            versionTag = o.optString("versionTag"),
            releaseName = o.optString("releaseName"),
            whatsNew = o.optString("whatsNew"),
            apkDownloadUrl = o.optString("apkDownloadUrl").ifBlank { null },
            apkFileName = o.optString("apkFileName").ifBlank { null },
            apkSizeBytes = o.optLong("apkSizeBytes"),
            publishedAt = o.optString("publishedAt"),
            screenshotUrls = shots,
            releasePageUrl = o.optString("releasePageUrl"),
            deltaManifestUrl = o.optString("deltaManifestUrl").ifBlank { null },
            releaseAssets = assets
        )
    }

    private fun discoveredAppToJson(a: StoreApp): JSONObject = JSONObject().apply {
        put("id", a.id)
        put("name", a.name)
        put("developer", a.developer)
        put("repoOwner", a.repoOwner)
        put("repoName", a.repoName)
        put("candidatePackages", JSONArray(a.candidatePackages))
        put("tab", a.tab)
        put("category", a.category)
        put("summary", a.summary)
        put("tags", JSONArray(a.tags))
        put("defaultScreenshots", JSONArray(a.defaultScreenshots))
        put("remoteIconUrl", a.remoteIconUrl ?: "")
    }

    private fun jsonToDiscoveredApp(o: JSONObject): StoreApp? {
        val id = o.optString("id", "").trim()
        val repoName = o.optString("repoName", "").trim()
        if (id.isBlank() || repoName.isBlank()) return null
        val pkgs = ArrayList<String>()
        o.optJSONArray("candidatePackages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optString(i, "").trim()
                if (p.isNotBlank()) pkgs.add(p)
            }
        }
        val tags = ArrayList<String>()
        o.optJSONArray("tags")?.let { arr ->
            for (i in 0 until arr.length()) {
                val t = arr.optString(i, "").trim()
                if (t.isNotBlank()) tags.add(t)
            }
        }
        val shots = ArrayList<String>()
        o.optJSONArray("defaultScreenshots")?.let { arr ->
            for (i in 0 until arr.length()) {
                val u = arr.optString(i, "").trim()
                if (u.isNotBlank()) shots.add(u)
            }
        }
        val tab = if (o.optString("tab", "apps") == "games") "games" else "apps"
        val category = o.optString("category", if (tab == "games") "Action" else "Tools")
        return StoreApp(
            id = id,
            name = o.optString("name", repoName).ifBlank { repoName },
            developer = o.optString("developer", if (tab == "games") "Xcluice Games" else "Xcluice"),
            repoOwner = o.optString("repoOwner", "Xcluice").ifBlank { "Xcluice" },
            repoName = repoName,
            candidatePackages = pkgs,
            tab = tab,
            category = category,
            summary = o.optString("summary", "Signed Android release from Xcluice."),
            tags = if (tags.isNotEmpty()) tags else listOf(category),
            iconRes = R.drawable.ic_play_monochrome,
            defaultScreenshots = shots,
            isPublicRelease = true,
            remoteIconUrl = o.optString("remoteIconUrl", "").ifBlank { null }
        )
    }

    private fun loadPersistedDiscoveredApps() {
        val raw = discoveryPrefs()?.getString("apps_json", null) ?: return
        try {
            val arr = JSONArray(raw)
            val builtInRepos = APPS.map { it.repoName.lowercase() }.toSet()
            val loaded = ArrayList<StoreApp>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val app = jsonToDiscoveredApp(obj) ?: continue
                if (app.repoName.lowercase() in builtInRepos || app.repoName.lowercase() in IGNORED_DISCOVERY_REPOS) continue
                loaded.add(app)
                loadPersisted(app.id)?.let { rel ->
                    synchronized(cache) { cache[app.id] = rel }
                }
            }
            if (loaded.isNotEmpty()) {
                discoveredApps.clear()
                discoveredApps.addAll(loaded)
            }
        } catch (_: Exception) {
        }
    }

    private fun savePersistedDiscoveredApps(list: List<StoreApp>) {
        val arr = JSONArray()
        list.forEach { arr.put(discoveredAppToJson(it)) }
        discoveryPrefs()?.edit()?.putString("apps_json", arr.toString())?.apply()
    }

    private fun loadPersisted(appId: String): LiveReleaseInfo? = try {
        relPrefs()?.getString("info_$appId", null)?.let { jsonToInfo(JSONObject(it)) }
    } catch (_: Exception) {
        null
    }

    private fun savePersisted(appId: String, info: LiveReleaseInfo, etag: String?) {
        relPrefs()?.edit()
            ?.putString("info_$appId", infoToJson(info).toString())
            ?.putString("etag_$appId", etag ?: "")
            ?.putLong("at_$appId", System.currentTimeMillis())
            ?.apply()
    }

    private fun isBundledNewer(bundled: LiveReleaseInfo, persisted: LiveReleaseInfo): Boolean {
        if (persisted.apkDownloadUrl.isNullOrBlank() && !bundled.apkDownloadUrl.isNullOrBlank()) return true
        val bDate = bundled.publishedAt.trim()
        val pDate = persisted.publishedAt.trim()
        if (bDate.length >= 10 && pDate.length >= 10 && bDate > pDate) return true
        return false
    }

    fun getCached(appId: String): LiveReleaseInfo? = synchronized(cache) { cache[appId] }

    fun preloadBundledSnapshot(context: Context) {
        appCtx = context.applicationContext
        synchronized(cache) {
            for (app in APPS) {
                loadPersisted(app.id)?.let { cache[app.id] = it }
            }
        }
        loadPersistedDiscoveredApps()
        DeveloperServerClient.preloadCachedCatalog(context)
        try {
            val raw = context.assets.open("catalog_releases.json").bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            synchronized(cache) {
                for (app in APPS) {
                    val obj = root.optJSONObject(app.id) ?: continue
                    val shots = ArrayList<String>()
                    val sArr = obj.optJSONArray("screenshotUrls")
                    if (sArr != null) {
                        for (i in 0 until sArr.length()) {
                            val u = sArr.optString(i, "")
                            if (u.isNotBlank()) shots.add(u)
                        }
                    }
                    if (shots.isEmpty()) shots.addAll(app.defaultScreenshots)
                    val bundled = LiveReleaseInfo(
                        versionTag = obj.optString("versionTag", "v1.0.0"),
                        releaseName = obj.optString("releaseName", app.name),
                        whatsNew = obj.optString("whatsNew", "Signed release build published on GitHub Releases."),
                        apkDownloadUrl = obj.optString("apkDownloadUrl", "").ifBlank { null },
                        apkFileName = obj.optString("apkFileName", "").ifBlank { null },
                        apkSizeBytes = obj.optLong("apkSizeBytes", 0L),
                        publishedAt = obj.optString("publishedAt", ""),
                        screenshotUrls = shots,
                        releasePageUrl = obj.optString("releasePageUrl", "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest")
                    )
                    val existing = cache[app.id]
                    if (existing == null || isBundledNewer(bundled, existing)) {
                        cache[app.id] = bundled
                        if (existing != null) {
                            relPrefs()?.edit()?.remove("etag_${app.id}")?.remove("at_${app.id}")?.apply()
                        }
                    }
                }
            }

            val discArr = root.optJSONArray("_discovered")
            if (discArr != null && discArr.length() > 0) {
                val builtInRepos = APPS.map { it.repoName.lowercase() }.toSet()
                val existingRepos = discoveredApps.map { it.repoName.lowercase() }.toMutableSet()
                for (i in 0 until discArr.length()) {
                    val item = discArr.optJSONObject(i) ?: continue
                    val app = jsonToDiscoveredApp(item) ?: continue
                    val key = app.repoName.lowercase()
                    if (key in builtInRepos || key in IGNORED_DISCOVERY_REPOS) continue
                    val relObj = item.optJSONObject("release")
                    if (relObj != null) {
                        val bundledRel = jsonToInfo(relObj)
                        synchronized(cache) {
                            val cur = cache[app.id]
                            if (cur == null || isBundledNewer(bundledRel, cur)) {
                                cache[app.id] = bundledRel
                            }
                        }
                    }
                    if (existingRepos.add(key)) {
                        discoveredApps.add(app)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Compatibility entry point used by MainActivity and DeveloperServerClient.
     * Uses direct GitHub API discovery + ETag conditional checks (v1.8.4 architecture)
     * so newly published Xcluice apps and updates appear immediately without waiting for cron.
     */
    fun syncManifestAsync(userInitiated: Boolean = false, onUpdated: () -> Unit = {}) {
        discoverNewXcluiceAppsAsync(forceRefresh = userInitiated, onUpdated = onUpdated)
        if (!userInitiated) {
            refreshInstalledAppsAsync(onUpdated = onUpdated)
        }
    }

    /**
     * Automatically discovers any newly released public Android APK repos under github.com/Xcluice
     * without requiring manual entries in StoreCatalog.APPS. Uses ETag conditional requests so
     * unchanged checks cost 0 GitHub rate-limit quota, and remembers non-APK repos by pushed_at.
     */
    fun discoverNewXcluiceAppsAsync(forceRefresh: Boolean = false, onUpdated: () -> Unit = {}) {
        val prefs = discoveryPrefs()
        val lastAt = prefs?.getLong("repos_checked_at", 0L) ?: 0L
        if (!forceRefresh && lastAt > 0L && (System.currentTimeMillis() - lastAt) < DISCOVERY_TTL_MS) {
            refreshDiscoveredReleasesAsync(forceRefresh = false, onUpdated = onUpdated)
            return
        }
        if (!discoveryInFlight.compareAndSet(false, true)) return

        executor.execute {
            try {
                val etag = prefs?.getString("repos_etag", null)?.ifBlank { null }
                val conn = openGitHubConnection(
                    "https://api.github.com/users/Xcluice/repos?sort=pushed&direction=desc&per_page=100",
                    etag
                )
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    conn.disconnect()
                    prefs?.edit()?.putLong("repos_checked_at", System.currentTimeMillis())?.apply()
                    refreshDiscoveredReleasesAsync(forceRefresh = forceRefresh, onUpdated = onUpdated)
                    return@execute
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    return@execute
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val newEtag = conn.getHeaderField("ETag")
                conn.disconnect()

                val repos = JSONArray(body)
                val builtInRepos = APPS.map { it.repoName.lowercase() }.toSet()
                val communityRepos = communityApps.mapNotNull {
                    if (it.repoOwner.equals("Xcluice", ignoreCase = true) && it.repoName.isNotBlank()) it.repoName.lowercase() else null
                }.toSet()
                val existingByRepo = discoveredApps.associateBy { it.repoName.lowercase() }
                val updatedList = ArrayList<StoreApp>()
                var changed = false
                var probesThisRun = 0

                for (i in 0 until repos.length()) {
                    val r = repos.optJSONObject(i) ?: continue
                    if (r.optBoolean("private", false) || r.optBoolean("archived", false) || r.optBoolean("fork", false)) continue
                    val repoName = r.optString("name", "").trim()
                    if (repoName.isBlank()) continue
                    val key = repoName.lowercase()
                    if (key in IGNORED_DISCOVERY_REPOS || key in builtInRepos || key in communityRepos) continue

                    val pushedAt = r.optString("pushed_at", "")
                    val existing = existingByRepo[key]
                    if (existing != null) {
                        var currentApp = existing
                        val prevPushed = prefs?.getString("pushed_$key", "") ?: ""
                        if (forceRefresh || pushedAt != prevPushed) {
                            val freshRel = fetchReleaseBlocking(existing)
                            if (freshRel != null && freshRel.error == null && !freshRel.apkDownloadUrl.isNullOrBlank()) {
                                synchronized(cache) { cache[existing.id] = freshRel }
                                prefs?.edit()?.putString("pushed_$key", pushedAt)?.apply()
                                val iconAssetUrl = freshRel.releaseAssets.entries.firstOrNull { (aName, _) ->
                                    val low = aName.lowercase()
                                    low.contains("icon") && (low.endsWith(".png") || low.endsWith(".webp") || low.endsWith(".jpg"))
                                }?.value
                                if (!iconAssetUrl.isNullOrBlank() && iconAssetUrl != existing.remoteIconUrl) {
                                    currentApp = currentApp.copy(remoteIconUrl = iconAssetUrl)
                                }
                                if (freshRel.screenshotUrls.isNotEmpty() && freshRel.screenshotUrls != existing.defaultScreenshots) {
                                    currentApp = currentApp.copy(defaultScreenshots = freshRel.screenshotUrls)
                                }
                                changed = true
                            }
                        }
                        updatedList.add(currentApp)
                        continue
                    }

                    // Skip non-APK repos we already checked at this exact pushed_at timestamp
                    val skipPushed = prefs?.getString("noapk_$key", null)
                    if (!forceRefresh && skipPushed != null && skipPushed == pushedAt) continue
                    if (probesThisRun >= 12) continue
                    probesThisRun++

                    val desc = r.optString("description", "").trim()
                    val topicsArr = r.optJSONArray("topics")
                    val topics = ArrayList<String>()
                    if (topicsArr != null) {
                        for (t in 0 until topicsArr.length()) {
                            val s = topicsArr.optString(t, "").trim()
                            if (s.isNotBlank()) topics.add(s)
                        }
                    }

                    val probe = buildDiscoveredStoreApp(repoName, desc, topics, emptyList(), null)
                    val rel = fetchReleaseBlocking(probe)
                    if (rel != null && rel.error == null && !rel.apkDownloadUrl.isNullOrBlank()) {
                        val iconAssetUrl = rel.releaseAssets.entries.firstOrNull { (aName, _) ->
                            val low = aName.lowercase()
                            low.contains("icon") && (low.endsWith(".png") || low.endsWith(".webp") || low.endsWith(".jpg"))
                        }?.value
                        val finalApp = buildDiscoveredStoreApp(
                            repoName = repoName,
                            description = desc.ifBlank { firstSummaryLine(rel.whatsNew) },
                            topics = topics,
                            screenshots = rel.screenshotUrls,
                            remoteIconUrl = iconAssetUrl
                        )
                        updatedList.add(finalApp)
                        synchronized(cache) { cache[finalApp.id] = rel }
                        prefs?.edit()
                            ?.putString("pushed_$key", pushedAt)
                            ?.remove("noapk_$key")
                            ?.apply()
                        changed = true
                    } else if (rel == null || rel.error == "HTTP 404" || rel.apkDownloadUrl.isNullOrBlank()) {
                        prefs?.edit()?.putString("noapk_$key", pushedAt)?.apply()
                    }
                }

                prefs?.edit()
                    ?.putString("repos_etag", newEtag ?: "")
                    ?.putLong("repos_checked_at", System.currentTimeMillis())
                    ?.apply()

                if (updatedList.size != discoveredApps.size || changed) {
                    discoveredApps.clear()
                    discoveredApps.addAll(updatedList)
                    savePersistedDiscoveredApps(updatedList)
                    onUpdated()
                }
            } catch (_: Exception) {
            } finally {
                discoveryInFlight.set(false)
            }
        }
    }

    private fun refreshDiscoveredReleasesAsync(forceRefresh: Boolean, onUpdated: () -> Unit) {
        val current = discoveredApps.toList()
        if (current.isEmpty()) return
        current.forEach { app ->
            fetchReleaseAsync(app, forceRefresh = forceRefresh, userInitiated = forceRefresh) {
                onUpdated()
            }
        }
    }

    /** Quietly ETag-checks installed apps so the Updates badge catches new releases on startup. */
    fun refreshInstalledAppsAsync(onUpdated: () -> Unit = {}) {
        val ctx = appCtx ?: return
        val targets = (discoveredApps.toList() + APPS).filter { app ->
            app.isPublicRelease && ApkInstaller.resolveInstalledPackage(ctx, app) != null
        }
        targets.forEach { app ->
            fetchReleaseAsync(app, forceRefresh = true, userInitiated = false) {
                onUpdated()
            }
        }
    }

    private fun buildDiscoveredStoreApp(
        repoName: String,
        description: String,
        topics: List<String>,
        screenshots: List<String>,
        remoteIconUrl: String?
    ): StoreApp {
        val cleanSlug = repoName.lowercase().replace(Regex("[^a-z0-9]"), "")
        val id = "gh_" + repoName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        val displayName = repoName
            .replace('-', ' ')
            .replace('_', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
            .ifBlank { repoName }

        val blob = (repoName + " " + description + " " + topics.joinToString(" ")).lowercase()
        val isGame = listOf(
            "game", "fps", "shooter", "horror", "survival", "arcade", "escape",
            "clash", "3d", "opengl", "strategy", "puzzle", "runner", "racing", "rpg", "ward"
        ).any { blob.contains(it) }

        val tab = if (isGame) "games" else "apps"
        val category = when {
            isGame && (blob.contains("strategy") || blob.contains("puzzle") || blob.contains("chess")) -> "Strategy"
            isGame -> "Action"
            blob.contains("chat") || blob.contains("dialer") || blob.contains("call") || blob.contains("msg") -> "Communication"
            blob.contains("launcher") || blob.contains("widget") || blob.contains("icon") || blob.contains("theme") -> "Personalization"
            blob.contains("note") || blob.contains("study") || blob.contains("ai") || blob.contains("pdf") || blob.contains("focus") -> "Productivity"
            else -> "Tools"
        }

        val summary = description.ifBlank { "Signed Android release published by Xcluice on GitHub Releases." }
        val tagList = buildList {
            topics.take(3).forEach { add(it.replaceFirstChar { c -> c.uppercaseChar() }) }
            if (isEmpty()) {
                add(category)
                add("GitHub Release")
            }
        }

        return StoreApp(
            id = id,
            name = displayName,
            developer = if (isGame) "Xcluice Games" else "Xcluice",
            repoOwner = "Xcluice",
            repoName = repoName,
            candidatePackages = listOf("com.xcluice.$cleanSlug"),
            tab = tab,
            category = category,
            summary = summary,
            tags = tagList,
            iconRes = R.drawable.ic_play_monochrome,
            defaultScreenshots = screenshots,
            isPublicRelease = true,
            remoteIconUrl = remoteIconUrl
        )
    }

    private fun firstSummaryLine(notes: String): String {
        val line = notes.lines()
            .map { it.trim().trimStart('#', '*', '-', ' ') }
            .firstOrNull { it.length >= 12 && !it.startsWith("![") && !it.startsWith("http") }
        return line?.take(140) ?: "Signed Android release published by Xcluice on GitHub Releases."
    }

    fun fetchReleaseAsync(
        app: StoreApp,
        forceRefresh: Boolean = false,
        userInitiated: Boolean = false,
        onResult: (LiveReleaseInfo) -> Unit
    ) {
        if (app.isCommunityApp) {
            val cached = getCached(app.id)
            val hasGitHubRepo = app.repoOwner.isNotBlank() && app.repoName.isNotBlank()
            if (cached != null && !hasGitHubRepo) {
                onResult(cached)
                return
            }
        }
        if (!forceRefresh) {
            getCached(app.id)?.let {
                onResult(it)
                return
            }
        }
        if (!app.isPublicRelease) {
            getCached(app.id)?.let {
                onResult(it)
                return
            }
            val info = LiveReleaseInfo(
                versionTag = "Release",
                releaseName = app.name,
                whatsNew = "Signed release available on GitHub Releases.",
                apkDownloadUrl = null,
                apkFileName = null,
                apkSizeBytes = 0L,
                publishedAt = "",
                screenshotUrls = app.defaultScreenshots,
                releasePageUrl = "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
            )
            synchronized(cache) { cache[app.id] = info }
            onResult(info)
            return
        }
        if (app.repoOwner.isBlank() || app.repoName.isBlank()) {
            getCached(app.id)?.let { onResult(it) }
            return
        }
        // Short 1-min cooldown for background checks; pull-to-refresh always bypasses.
        if (!userInitiated && isFresh(app.id)) {
            getCached(app.id)?.let {
                onResult(it)
                return
            }
        }
        executor.execute {
            val info = fetchReleaseBlocking(app)
            if (info != null) {
                if (info.error == null) {
                    synchronized(cache) { cache[app.id] = info }
                }
                onResult(info)
            } else {
                getCached(app.id)?.let { onResult(it) }
            }
        }
    }

    private fun fetchReleaseBlocking(app: StoreApp, allowEtag: Boolean = true): LiveReleaseInfo? {
        val releasePage = "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
        try {
            val apiUrl = "https://api.github.com/repos/${app.repoOwner}/${app.repoName}/releases/latest"
            val savedInfo = if (allowEtag) loadPersisted(app.id) else null
            val etag = if (savedInfo != null) relPrefs()?.getString("etag_${app.id}", null)?.ifBlank { null } else null
            val conn = openGitHubConnection(apiUrl, etag)
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && savedInfo != null) {
                // Nothing changed: GitHub sent no body and 304 does not count against rate limit.
                conn.disconnect()
                markChecked(app.id)
                return savedInfo
            }
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                conn.disconnect()
                return fetchReleaseBlocking(app, allowEtag = false)
            }
            if (code !in 200..299) {
                conn.disconnect()
                return getCached(app.id) ?: LiveReleaseInfo(
                    versionTag = "Unavailable",
                    releaseName = app.name,
                    whatsNew = "Release notes will load when GitHub Releases is reachable.",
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
            val respEtag = conn.getHeaderField("ETag")
            conn.disconnect()
            val json = JSONObject(bodyStr)
            val tag = json.optString("tag_name", "v1.0.0")
            val name = json.optString("name", tag).ifBlank { tag }
            val notes = json.optString("body", "").trim()
                .ifBlank { "Signed release build published on GitHub Releases." }
            val published = json.optString("published_at", "").take(10)

            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L
            var deltaManifestUrl: String? = null
            val releaseAssets = HashMap<String, String>()
            val screenshots = ArrayList<String>()

            val assets: JSONArray? = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val aName = asset.optString("name", "")
                    val dlUrl = asset.optString("browser_download_url", "")
                    if (aName.isNotBlank() && dlUrl.isNotBlank()) {
                        releaseAssets[aName] = dlUrl
                    }
                    if (aName.endsWith(".apk", ignoreCase = true)) {
                        val isDebug = aName.contains("debug", ignoreCase = true)
                        val prevIsDebug = apkName?.contains("debug", ignoreCase = true) == true
                        val preferNew = apkUrl == null || (prevIsDebug && !isDebug)
                        if (preferNew) {
                            apkUrl = dlUrl
                            apkName = aName
                            apkSize = asset.optLong("size", 0L)
                        }
                    } else if (aName.equals("delta-manifest.json", ignoreCase = true)) {
                        deltaManifestUrl = dlUrl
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

            val finalScreenshots = if (app.isCommunityApp && app.defaultScreenshots.isNotEmpty()) {
                app.defaultScreenshots
            } else if (screenshots.isEmpty()) {
                app.defaultScreenshots
            } else {
                screenshots
            }

            val fallbackCached = getCached(app.id)
            val resolvedApkUrl = apkUrl ?: fallbackCached?.apkDownloadUrl
            val resolvedApkSize = if (apkSize > 0L) apkSize else (fallbackCached?.apkSizeBytes ?: 0L)

            val result = LiveReleaseInfo(
                versionTag = tag,
                releaseName = name,
                whatsNew = notes,
                apkDownloadUrl = resolvedApkUrl,
                apkFileName = apkName ?: fallbackCached?.apkFileName,
                apkSizeBytes = resolvedApkSize,
                publishedAt = published,
                screenshotUrls = finalScreenshots.take(6),
                releasePageUrl = json.optString("html_url", releasePage),
                deltaManifestUrl = deltaManifestUrl ?: fallbackCached?.deltaManifestUrl,
                releaseAssets = if (releaseAssets.isNotEmpty()) releaseAssets else (fallbackCached?.releaseAssets ?: emptyMap())
            )
            savePersisted(app.id, result, respEtag)
            return result
        } catch (_: Exception) {
            return getCached(app.id)
        }
    }

    fun openGitHubConnection(urlStr: String, etag: String? = null): HttpURLConnection {
        return (URL(urlStr).openConnection() as HttpURLConnection).apply {
            if (!etag.isNullOrBlank()) setRequestProperty("If-None-Match", etag)
            connectTimeout = 10000
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "XcluicePlay-Android/1.8")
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
