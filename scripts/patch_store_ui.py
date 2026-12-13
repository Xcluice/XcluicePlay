#!/usr/bin/env python3
"""Applies v1.4.1–v1.5.0 Play Store Material 3 nav icons, Apps/Games separation, Update flow, Branded Share Links & Me → Studio."""
from pathlib import Path
import sys

target = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("app/src/main/java/com/xcluice/play/MainActivity.kt")
src = target.read_text(encoding="utf-8")

# 1. Material 3 bottom nav: outline vs filled icons, 64dp pill, 22dp icon, tinted active label
old_nav = '''        val items = listOf(
            Triple("games", "Games", R.drawable.ic_nav_games),
            Triple("apps", "Apps", R.drawable.ic_nav_apps),
            Triple("me", "Me", R.drawable.ic_nav_me),
            Triple("manage", "Manage", R.drawable.ic_nav_manage)
        )

        items.forEach { (id, label, iconRes) ->
            val active = (id == primaryTab)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (primaryTab != id) {
                        primaryTab = id
                        clearSearch()
                        renderSubTabs()
                        renderBottomNav(animatePill = true)
                        mainScroll.scrollTo(0, 0)
                        renderContent(animate = true)
                    }
                }
            }

            val pillFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(32)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            if (active) {
                val pillBg = View(this).apply {
                    background = roundedBg(cNavPill(), 16)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                if (animatePill) {
                    pillBg.scaleX = 0.50f
                    pillBg.alpha = 0.35f
                    pillBg.animate()
                        .scaleX(1f)
                        .alpha(1f)
                        .setDuration(240L)
                        .setInterpolator(OvershootInterpolator(1.4f))
                        .start()
                }
                pillFrame.addView(pillBg)
            }
            pillFrame.addView(ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(if (active) cNavPillText() else cSubText())
                layoutParams = FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)
            })
            if (id == "manage" && realUpdates > 0) {
                pillFrame.addView(TextView(this).apply {
                    text = realUpdates.toString()
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = roundedBg(cPlayGreen(), 8)
                    setPadding(dp(4), 0, dp(4), 0)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(15), Gravity.TOP or Gravity.END).apply {
                        marginEnd = dp(4)
                    }
                })
            }
            col.addView(pillFrame)

            col.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) cText() else cSubText())'''

new_nav = '''        class NavTabItem(val id: String, val label: String, val outlineRes: Int, val filledRes: Int)
        val items = listOf(
            NavTabItem("games", "Games", R.drawable.ic_nav_games, R.drawable.ic_nav_games_filled),
            NavTabItem("apps", "Apps", R.drawable.ic_nav_apps, R.drawable.ic_nav_apps_filled),
            NavTabItem("me", "Me", R.drawable.ic_nav_me, R.drawable.ic_nav_me_filled),
            NavTabItem("manage", "Manage", R.drawable.ic_nav_manage, R.drawable.ic_nav_manage_filled)
        )

        items.forEach { item ->
            val id = item.id
            val label = item.label
            val active = (id == primaryTab)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (primaryTab != id) {
                        primaryTab = id
                        clearSearch()
                        renderSubTabs()
                        renderBottomNav(animatePill = true)
                        mainScroll.scrollTo(0, 0)
                        renderContent(animate = true)
                    }
                }
            }

            val pillFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(32)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            if (active) {
                val pillBg = View(this).apply {
                    background = roundedBg(cNavPill(), 16)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                if (animatePill) {
                    pillBg.scaleX = 0.50f
                    pillBg.alpha = 0.35f
                    pillBg.animate()
                        .scaleX(1f)
                        .alpha(1f)
                        .setDuration(240L)
                        .setInterpolator(OvershootInterpolator(1.4f))
                        .start()
                }
                pillFrame.addView(pillBg)
            }
            pillFrame.addView(ImageView(this).apply {
                setImageResource(if (active) item.filledRes else item.outlineRes)
                setColorFilter(if (active) cNavPillText() else cSubText())
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
            if (id == "manage" && realUpdates > 0) {
                pillFrame.addView(TextView(this).apply {
                    text = realUpdates.toString()
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = roundedBg(cPlayGreen(), 8)
                    setPadding(dp(4), 0, dp(4), 0)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(15), Gravity.TOP or Gravity.END).apply {
                        marginEnd = dp(4)
                    }
                })
            }
            col.addView(pillFrame)

            col.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) (if (isDark) cNavPillText() else cText()) else cSubText())'''

if old_nav in src:
    src = src.replace(old_nav, new_nav, 1)
elif "NavTabItem(" not in src:
    raise RuntimeError("Could not find renderBottomNav block")

# 2. Keep Apps screen strictly free of Games (featured, developer releases, and full list)
old_feat = 'val featured = StoreCatalog.APPS.filter { it.featured && (primaryTab != "games" || it.tab == "games") }'
new_feat = 'val featured = StoreCatalog.APPS.filter { it.featured && it.tab == primaryTab }'
if old_feat in src:
    src = src.replace(old_feat, new_feat, 1)

old_comm = 'val community = StoreCatalog.communityApps.filter { primaryTab != "games" || it.tab == "games" }'
new_comm = 'val community = StoreCatalog.communityApps.filter { it.tab == primaryTab }'
if old_comm in src:
    src = src.replace(old_comm, new_comm, 1)

old_for_you_bottom = '''        if (primaryTab == "apps") {
            val gamesList = all.filter { it.tab == "games" }
            contentContainer.addView(sectionHeader("Xcluice Games", "Tap any game for screenshots, What's New & direct install"))
            gamesList.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }

            contentContainer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(8)) })
            contentContainer.addView(sectionHeader("All Android Apps (${all.size})", "Every signed APK on Xcluice Play"))
            all.forEach { app ->
                val row = buildAppRowCard(app)
                contentContainer.addView(row)
            }
        } else {
            val utilsList = all.filter { it.tab == "apps" }.take(8)
            contentContainer.addView(sectionHeader("Essential Xcluice Utilities", "Tap any app for screenshots, What's New & direct install"))
            utilsList.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }
        }'''

new_for_you_bottom = '''        if (primaryTab == "apps") {
            val appsOnly = all.filter { it.tab == "apps" }
            contentContainer.addView(sectionHeader("All Android Apps (${appsOnly.size})", "Every signed app on Xcluice Play"))
            appsOnly.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }
        } else {
            val gamesOnly = all.filter { it.tab == "games" }
            contentContainer.addView(sectionHeader("All Xcluice Games (${gamesOnly.size})", "Tap any game for screenshots, What's New & direct install"))
            gamesOnly.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }
        }'''

if old_for_you_bottom in src:
    src = src.replace(old_for_you_bottom, new_for_you_bottom, 1)
elif 'val appsOnly = all.filter { it.tab == "apps" }' not in src:
    raise RuntimeError("Could not find renderForYouView bottom block")

# 3. Top Charts: keep Apps Top Charts strictly free of Games (and Games Top Charts strictly Games)
old_charts = '''    private fun renderTopChartsView(animate: Boolean) {
        val all = StoreCatalog.allApps()
        val filters = listOf("All", "Games", "Productivity", "Tools", "Communication", "Personalization")
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(12))
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filters.forEach { f ->
            val active = (f == chartFilter)
            val chip = TextView(this).apply {
                text = f
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) cPlayTonalText() else cSubText())
                background = rippleRounded(if (active) cPlayTonal() else cBg(), 10, if (active) null else cBorder())
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    if (chartFilter != f) {
                        chartFilter = f
                        renderContent(animate = true)
                    }
                }
            }
            attachPressSpring(chip, 0.94f)
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        contentContainer.addView(chipScroll)

        val list = when (chartFilter) {
            "All" -> if (primaryTab == "games") all.filter { it.tab == "games" } + all.filter { it.tab != "games" } else all
            "Games" -> all.filter { it.tab == "games" }
            else -> all.filter { it.category == chartFilter }
        }'''

new_charts = '''    private fun renderTopChartsView(animate: Boolean) {
        val tabApps = StoreCatalog.allApps().filter { it.tab == primaryTab }
        val filters = if (primaryTab == "games") {
            listOf("All", "Action", "Strategy")
        } else {
            listOf("All", "Productivity", "Tools", "Communication", "Personalization")
        }
        if (!filters.contains(chartFilter)) chartFilter = "All"

        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(12))
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filters.forEach { f ->
            val active = (f == chartFilter)
            val chip = TextView(this).apply {
                text = f
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) cPlayTonalText() else cSubText())
                background = rippleRounded(if (active) cPlayTonal() else cBg(), 10, if (active) null else cBorder())
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    if (chartFilter != f) {
                        chartFilter = f
                        renderContent(animate = true)
                    }
                }
            }
            attachPressSpring(chip, 0.94f)
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        contentContainer.addView(chipScroll)

        val list = if (chartFilter == "All") tabApps else tabApps.filter { it.category == chartFilter }'''

if old_charts in src:
    src = src.replace(old_charts, new_charts, 1)
elif 'val tabApps = StoreCatalog.allApps().filter { it.tab == primaryTab }' not in src:
    raise RuntimeError("Could not find renderTopChartsView block")

# 4. Dedicated "Update" Release Flow in Developer Console (My Apps)
old_var = '    private var uploadEditAppId: String? = null'
new_var = '''    private var uploadEditAppId: String? = null
    private var uploadUpdateMode = false
    private var uploadPreviousVersion = ""'''
if old_var in src and 'private var uploadUpdateMode' not in src:
    src = src.replace(old_var, new_var, 1)

old_edit_btn = '''            val editBtn = TextView(this).apply {
                text = "Edit"
                setTextColor(cPlayGreen())
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = rippleRounded(cPlayTonal(), 14)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener { openUploadSheet(app) }
            }
            bar.addView(editBtn)'''

new_edit_btn = '''            val updateBtn = TextView(this).apply {
                text = "Update"
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = rippleRounded(cPlayGreen(), 14)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener { openUploadSheet(app, isReleaseUpdate = true) }
            }
            bar.addView(updateBtn)

            val editBtn = TextView(this).apply {
                text = "Edit"
                setTextColor(cPlayGreen())
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = rippleRounded(cPlayTonal(), 14)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener { openUploadSheet(app, isReleaseUpdate = false) }
            }
            bar.addView(editBtn)'''

if old_edit_btn in src:
    src = src.replace(old_edit_btn, new_edit_btn, 1)
elif 'val updateBtn = TextView(this)' not in src:
    raise RuntimeError("Could not find editBtn block in renderMyAppsList")

old_open_sheet = '''    private fun openUploadSheet(editingApp: StoreApp?) {
        uploadSheetOpen = true
        uploadBusy = false
        uploadStatusText = ""
        uploadStagedApk = null
        uploadApkSizeBytes = 0L
        uploadIconBitmap = null
        uploadShotUris.clear()
        uploadExistingShotUrls.clear()

        if (editingApp != null) {
            val live = StoreCatalog.getCached(editingApp.id)
            uploadEditAppId = editingApp.id
            uploadName = editingApp.name
            uploadPackage = editingApp.candidatePackages.firstOrNull() ?: ""
            uploadVersion = live?.versionTag ?: "v1.0.0"
            uploadTab = editingApp.tab
            uploadCategory = editingApp.category
            uploadSummary = editingApp.summary
            uploadWhatsNew = live?.whatsNew ?: ""
            uploadExistingIconUrl = editingApp.remoteIconUrl ?: ""
            uploadExistingShotUrls.addAll(live?.screenshotUrls.orEmpty())
            uploadExternalLink = when {
                editingApp.repoOwner.isNotBlank() && editingApp.repoName.isNotBlank() -> "${editingApp.repoOwner}/${editingApp.repoName}"
                !live?.apkDownloadUrl.isNullOrBlank() -> live?.apkDownloadUrl ?: ""
                else -> ""
            }
            uploadSourceMode = if (uploadExternalLink.isNotBlank()) "link" else "apk"
        } else {
            uploadEditAppId = null
            uploadName = ""
            uploadPackage = ""
            uploadVersion = "v1.0.0"
            uploadTab = "apps"
            uploadCategory = "Tools"
            uploadSummary = ""
            uploadWhatsNew = ""
            uploadExternalLink = ""
            uploadExistingIconUrl = ""
            uploadSourceMode = "apk"
        }'''

new_open_sheet = '''    private fun openUploadSheet(editingApp: StoreApp?, isReleaseUpdate: Boolean = false) {
        uploadSheetOpen = true
        uploadBusy = false
        uploadStatusText = ""
        uploadStagedApk = null
        uploadApkSizeBytes = 0L
        uploadIconBitmap = null
        uploadShotUris.clear()
        uploadExistingShotUrls.clear()

        if (editingApp != null) {
            val live = StoreCatalog.getCached(editingApp.id)
            uploadEditAppId = editingApp.id
            uploadUpdateMode = isReleaseUpdate
            uploadPreviousVersion = live?.versionTag ?: "v1.0.0"
            uploadName = editingApp.name
            uploadPackage = editingApp.candidatePackages.firstOrNull() ?: ""
            uploadVersion = live?.versionTag ?: "v1.0.0"
            uploadTab = editingApp.tab
            uploadCategory = editingApp.category
            uploadSummary = editingApp.summary
            uploadWhatsNew = if (isReleaseUpdate) "" else (live?.whatsNew ?: "")
            uploadExistingIconUrl = editingApp.remoteIconUrl ?: ""
            uploadExistingShotUrls.addAll(live?.screenshotUrls.orEmpty())
            uploadExternalLink = when {
                editingApp.repoOwner.isNotBlank() && editingApp.repoName.isNotBlank() -> "${editingApp.repoOwner}/${editingApp.repoName}"
                !live?.apkDownloadUrl.isNullOrBlank() -> live?.apkDownloadUrl ?: ""
                else -> ""
            }
            uploadSourceMode = if (isReleaseUpdate) "apk" else if (uploadExternalLink.isNotBlank()) "link" else "apk"
        } else {
            uploadEditAppId = null
            uploadUpdateMode = false
            uploadPreviousVersion = ""
            uploadName = ""
            uploadPackage = ""
            uploadVersion = "v1.0.0"
            uploadTab = "apps"
            uploadCategory = "Tools"
            uploadSummary = ""
            uploadWhatsNew = ""
            uploadExternalLink = ""
            uploadExistingIconUrl = ""
            uploadSourceMode = "apk"
        }'''

if old_open_sheet in src:
    src = src.replace(old_open_sheet, new_open_sheet, 1)
elif 'isReleaseUpdate: Boolean = false' not in src:
    raise RuntimeError("Could not find openUploadSheet block")

old_overlay_start = '''    private fun renderUploadOverlay() {
        uploadBody.removeAllViews()

        // Source Mode Toggle: Upload APK from Phone | GitHub / Direct URL'''

new_overlay_start = '''    private fun renderUploadOverlay() {
        uploadBody.removeAllViews()

        if (uploadUpdateMode) {
            val banner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(cPlayTonal(), 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            }
            banner.addView(TextView(this).apply {
                text = "Push Update · $uploadName"
                setTextColor(cPlayTonalText())
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            })
            banner.addView(TextView(this).apply {
                text = "Current live: $uploadPreviousVersion  →  New: $uploadVersion\\nPick the new .apk below; the old release file on the server is deleted automatically."
                setTextColor(cText())
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
            })
            uploadBody.addView(banner)
        }

        // Source Mode Toggle: Upload APK from Phone | GitHub / Direct URL'''

if old_overlay_start in src:
    src = src.replace(old_overlay_start, new_overlay_start, 1)
elif 'if (uploadUpdateMode)' not in src:
    raise RuntimeError("Could not find renderUploadOverlay start")

old_pub_btn = 'text = if (uploadBusy) uploadStatusText.ifBlank { "Publishing..." } else if (uploadEditAppId != null) "Save & Update Listing" else "Publish to Xcluice Play"'
new_pub_btn = 'text = if (uploadBusy) uploadStatusText.ifBlank { "Publishing..." } else if (uploadUpdateMode) "Publish Update & Replace Old Release" else if (uploadEditAppId != null) "Save & Update Listing" else "Publish to Xcluice Play"'
if old_pub_btn in src:
    src = src.replace(old_pub_btn, new_pub_btn, 1)

old_submit_check = '''        if (uploadSourceMode == "apk" && uploadStagedApk == null && uploadExternalLink.isBlank()) {
            Toast.makeText(this, "Choose an .apk file from your phone first", Toast.LENGTH_SHORT).show()
            return
        }'''
new_submit_check = '''        if (uploadUpdateMode && uploadSourceMode == "apk" && uploadStagedApk == null) {
            Toast.makeText(this, "Choose the new .apk file from your phone to publish this update", Toast.LENGTH_SHORT).show()
            return
        }
        if (uploadSourceMode == "apk" && uploadStagedApk == null && uploadExternalLink.isBlank()) {
            Toast.makeText(this, "Choose an .apk file from your phone first", Toast.LENGTH_SHORT).show()
            return
        }'''
if old_submit_check in src and 'if (uploadUpdateMode && uploadSourceMode == "apk"' not in src:
    src = src.replace(old_submit_check, new_submit_check, 1)

old_toast = 'Toast.makeText(this, "${uploadName.trim()} published live to Xcluice Play!", Toast.LENGTH_LONG).show()'
new_toast = 'Toast.makeText(this, if (uploadUpdateMode) "${uploadName.trim()} updated to $uploadVersion (old release removed)!" else "${uploadName.trim()} published live to Xcluice Play!", Toast.LENGTH_LONG).show()'
if old_toast in src:
    src = src.replace(old_toast, new_toast, 1)

# 5. Clean branded Share links (never expose raw Supabase storage URLs!)
old_share = '''                activeDetailApp?.let { app ->
                    val url = StoreCatalog.getCached(app.id)?.releasePageUrl
                        ?: "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "${app.name} by ${app.developer} — $url")
                    }
                    startActivity(Intent.createChooser(share, "Share ${app.name}"))
                }'''

new_share = '''                activeDetailApp?.let { app ->
                    val cachedUrl = StoreCatalog.getCached(app.id)?.releasePageUrl
                    val url = when {
                        app.isCommunityApp -> "https://xcluice.vercel.app/app/${app.id}"
                        !cachedUrl.isNullOrBlank() && !cachedUrl.contains("supabase.co", ignoreCase = true) -> cachedUrl
                        else -> "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
                    }
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "${app.name} by ${app.developer} — $url")
                    }
                    startActivity(Intent.createChooser(share, "Share ${app.name}"))
                }'''
if old_share in src:
    src = src.replace(old_share, new_share, 1)

# 6. Me → Studio sub-tab (Native Google Gemini App Builder)
old_me_tabs = '"me" -> if (dev != null) listOf("Console", "My Apps", "Edit Profile") else listOf("Developer Account")'
new_me_tabs = '"me" -> if (dev != null) listOf("Console", "My Apps", "Studio", "Edit Profile") else listOf("Developer Account", "Studio")'
if old_me_tabs in src:
    src = src.replace(old_me_tabs, new_me_tabs, 1)

old_render_me = '''    private fun renderMeView(animate: Boolean) {
        val dev = DeveloperServerClient.getCurrentDeveloper(this)
        if (dev == null) {
            renderDeveloperAuthView(animate)
            return
        }

        when (subTab) {
            "Edit Profile" -> renderEditProfileView(dev, animate)
            "My Apps" -> renderMyAppsList(dev, animate, standalone = true)
            else -> renderDeveloperConsoleView(dev, animate)
        }
    }'''

new_render_me = '''    private fun renderMeView(animate: Boolean) {
        if (subTab == "Studio") {
            StudioTabController.render(
                activity = this,
                container = contentContainer,
                isDark = isDark,
                onRefreshUi = { renderContent(animate = false) },
                onPublished = {
                    DeveloperServerClient.fetchCommunityCatalog {
                        updateRealUpdateBadges()
                        subTab = "My Apps"
                        renderSubTabs()
                        renderContent(animate = true)
                    }
                }
            )
            return
        }

        val dev = DeveloperServerClient.getCurrentDeveloper(this)
        if (dev == null) {
            renderDeveloperAuthView(animate)
            return
        }

        when (subTab) {
            "Edit Profile" -> renderEditProfileView(dev, animate)
            "My Apps" -> renderMyAppsList(dev, animate, standalone = true)
            else -> renderDeveloperConsoleView(dev, animate)
        }
    }'''
if old_render_me in src:
    src = src.replace(old_render_me, new_render_me, 1)

target.write_text(src, encoding="utf-8")
print("patch_store_ui.py (v1.5.0) applied cleanly to", target)
