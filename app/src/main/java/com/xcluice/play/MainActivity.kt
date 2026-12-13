package com.xcluice.play

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("xcluice_play_prefs", MODE_PRIVATE) }

    private var primaryTab = "apps"
    private var subTab = "For you"
    private var searchQuery = ""
    private var isDark = false

    private lateinit var rootContainer: LinearLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var subTabsContainer: LinearLayout
    private lateinit var bottomNavContainer: LinearLayout
    private lateinit var detailOverlay: FrameLayout
    private lateinit var detailBody: LinearLayout
    private var activeDetailApp: StoreApp? = null

    private val downloadListener: (DownloadProgressState) -> Unit = { _ ->
        mainHandler.post {
            renderContent()
            activeDetailApp?.let { renderDetailOverlay(it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        isDark = prefs.getBoolean("dark_mode", nightMask == Configuration.UI_MODE_NIGHT_YES)

        buildShell()
        DownloadManagerEngine.addListener(downloadListener)
        InstallResultReceiver.onInstallEvent = { _, _, _ ->
            mainHandler.post {
                renderContent()
                activeDetailApp?.let { renderDetailOverlay(it) }
            }
        }

        refreshAllReleases(force = false)
        SelfUpdater.checkForSelfUpdate(this, getGitHubToken())
    }

    override fun onResume() {
        super.onResume()
        renderContent()
        activeDetailApp?.let { renderDetailOverlay(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        DownloadManagerEngine.removeListener(downloadListener)
    }

    override fun onBackPressed() {
        if (detailOverlay.visibility == View.VISIBLE) {
            closeDetail()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun getGitHubToken(): String? = prefs.getString("gh_token", null)

    private fun refreshAllReleases(force: Boolean) {
        val token = getGitHubToken()
        StoreCatalog.APPS.forEach { app ->
            StoreCatalog.fetchReleaseAsync(app, token, forceRefresh = force) {
                mainHandler.post {
                    renderContent()
                    if (activeDetailApp?.id == app.id) {
                        renderDetailOverlay(app)
                    }
                }
            }
        }
    }

    private fun resolveRealIcon(app: StoreApp, installedPkg: String?): Drawable? {
        if (installedPkg != null) {
            try {
                return packageManager.getApplicationIcon(installedPkg)
            } catch (_: Exception) {}
        }
        return try {
            resources.getDrawable(app.iconRes, theme)
        } catch (_: Exception) {
            null
        }
    }

    private fun cBg() = if (isDark) 0xFF111316.toInt() else 0xFFFFFFFF.toInt()
    private fun cSurface() = if (isDark) 0xFF1A1D21.toInt() else 0xFFF5F7FA.toInt()
    private fun cElevated() = if (isDark) 0xFF23272D.toInt() else 0xFFEFF3F8.toInt()
    private fun cBorder() = if (isDark) 0xFF2C313A.toInt() else 0xFFE2E7EE.toInt()
    private fun cText() = if (isDark) 0xFFF1F3F4.toInt() else 0xFF1F1F1F.toInt()
    private fun cSubText() = if (isDark) 0xFFA9B0BA.toInt() else 0xFF5F6368.toInt()
    private fun cPlayGreen() = if (isDark) 0xFF00A876.toInt() else 0xFF01875F.toInt()
    private fun cPlayTonal() = if (isDark) 0xFF133128.toInt() else 0xFFE6F4EA.toInt()
    private fun cPlayTonalText() = if (isDark) 0xFF7BE0B8.toInt() else 0xFF016849.toInt()

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun pillBg(color: Int, radiusDp: Int, strokeColor: Int? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
    }

    private fun buildShell() {
        window.statusBarColor = cBg()
        window.navigationBarColor = cBg()

        val frame = FrameLayout(this).apply {
            setBackgroundColor(cBg())
        }

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
            setBackgroundColor(cBg())
        }

        val logoView = ImageView(this).apply {
            setImageResource(R.drawable.ic_play_monochrome)
            if (isDark) setColorFilter(0xFFF4F4F5.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginEnd = dp(10)
            }
            setOnClickListener {
                primaryTab = "apps"
                subTab = "For you"
                renderSubTabs()
                renderBottomNav()
                renderContent()
            }
        }
        topBar.addView(logoView)

        val searchBox = EditText(this).apply {
            hint = "Search Xcluice apps & games"
            setTextColor(cText())
            setHintTextColor(cSubText())
            textSize = 14f
            isSingleLine = true
            background = pillBg(cElevated(), 24)
            setPadding(dp(16), dp(9), dp(16), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString() ?: ""
                    renderContent()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        topBar.addView(searchBox)

        val settingsBtn = TextView(this).apply {
            text = "M"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillBg(0xFF18181B.toInt(), 20, cBorder())
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginStart = dp(10)
            }
            setOnClickListener { showSettingsDialog() }
        }
        topBar.addView(settingsBtn)
        rootContainer.addView(topBar)

        val subScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(cBg())
        }
        subTabsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(2), dp(10), dp(2))
        }
        subScroll.addView(subTabsContainer)
        rootContainer.addView(subScroll)

        rootContainer.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(cBorder())
        })

        val mainScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(16))
        }
        mainScroll.addView(contentContainer)
        rootContainer.addView(mainScroll)

        rootContainer.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(cBorder())
        })

        bottomNavContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(cBg())
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        rootContainer.addView(bottomNavContainer)
        frame.addView(rootContainer)

        detailOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(cBg())
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val detailScroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        detailBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(24))
        }
        detailScroll.addView(detailBody)
        detailOverlay.addView(detailScroll)
        frame.addView(detailOverlay)

        setContentView(frame)
        renderSubTabs()
        renderBottomNav()
        renderContent()
    }

    private fun renderSubTabs() {
        subTabsContainer.removeAllViews()
        val tabs = when (primaryTab) {
            "games" -> listOf("For you", "Action", "Strategy")
            "manage" -> listOf("Updates", "Installed")
            else -> listOf("For you", "Productivity", "Tools", "Communication", "Personalization")
        }
        if (!tabs.contains(subTab)) subTab = tabs.first()

        tabs.forEach { label ->
            val active = (label == subTab)
            val btn = TextView(this).apply {
                text = label
                textSize = 13.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) cPlayGreen() else cSubText())
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener {
                    subTab = label
                    renderSubTabs()
                    renderContent()
                }
            }
            subTabsContainer.addView(btn)
        }
    }

    private fun renderBottomNav() {
        bottomNavContainer.removeAllViews()
        val realUpdatesCount = StoreCatalog.APPS.count { app ->
            val pkg = ApkInstaller.resolveInstalledPackage(this, app)
            val installedVer = pkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
            val latest = StoreCatalog.getCached(app.id)?.versionTag
            ApkInstaller.isUpdateAvailable(installedVer, latest)
        }

        val items = listOf(
            Triple("games", "Games", ""),
            Triple("apps", "Apps", ""),
            Triple("manage", "Manage", if (realUpdatesCount > 0) " ($realUpdatesCount)" else "")
        )

        items.forEach { (id, label, badge) ->
            val active = (id == primaryTab)
            val pill = TextView(this).apply {
                text = "$label$badge"
                textSize = 13f
                gravity = Gravity.CENTER
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) cPlayTonalText() else cSubText())
                background = if (active) pillBg(cPlayTonal(), 20) else null
                setPadding(dp(18), dp(8), dp(18), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
                setOnClickListener {
                    primaryTab = id
                    renderSubTabs()
                    renderBottomNav()
                    renderContent()
                }
            }
            bottomNavContainer.addView(pill)
        }
    }

    private fun renderContent() {
        contentContainer.removeAllViews()
        renderBottomNav()

        val q = searchQuery.trim().lowercase()
        val filtered = if (q.isNotEmpty()) {
            StoreCatalog.APPS.filter {
                it.name.lowercase().contains(q) ||
                    it.category.lowercase().contains(q) ||
                    it.summary.lowercase().contains(q) ||
                    it.tags.any { t -> t.lowercase().contains(q) }
            }
        } else if (primaryTab == "manage") {
            if (subTab == "Updates") {
                StoreCatalog.APPS.filter { app ->
                    val pkg = ApkInstaller.resolveInstalledPackage(this, app)
                    val ver = pkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
                    val latest = StoreCatalog.getCached(app.id)?.versionTag
                    ApkInstaller.isUpdateAvailable(ver, latest)
                }
            } else {
                StoreCatalog.APPS.filter { ApkInstaller.resolveInstalledPackage(this, it) != null }
            }
        } else {
            val byTab = StoreCatalog.APPS.filter { it.tab == primaryTab }
            if (subTab == "For you") byTab else byTab.filter { it.category == subTab }
        }

        if (filtered.isEmpty()) {
            val emptyMsg = when {
                q.isNotEmpty() -> "No Xcluice apps match \"$searchQuery\"."
                primaryTab == "manage" && subTab == "Updates" -> "All installed Xcluice apps are up to date."
                primaryTab == "manage" -> "No Xcluice apps detected on this device yet."
                else -> "No apps in this category."
            }
            contentContainer.addView(TextView(this).apply {
                text = emptyMsg
                setTextColor(cSubText())
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(48), dp(16), dp(48))
            })
            return
        }

        filtered.forEach { app ->
            contentContainer.addView(buildAppRowCard(app))
        }
    }

    private fun buildAppRowCard(app: StoreApp): View {
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(installedVer, live?.versionTag)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg(cSurface(), 16, cBorder())
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { openDetail(app) }
        }

        val iconView = PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                marginEnd = dp(12)
            }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        }
        card.addView(iconView)

        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        infoCol.addView(TextView(this).apply {
            text = app.name
            setTextColor(cText())
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        val metaText = when (dlState.phase) {
            DownloadPhase.PENDING -> "Connecting to GitHub..."
            DownloadPhase.DOWNLOADING -> "${dlState.percent}% · ${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}"
            DownloadPhase.PAUSED -> "Paused (${dlState.percent}%)"
            DownloadPhase.INSTALLING -> "Installing package..."
            DownloadPhase.ERROR -> dlState.errorMessage ?: "Download error"
            DownloadPhase.IDLE -> {
                val verLabel = live?.versionTag ?: "Checking..."
                val sizeLabel = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else app.category
                if (installedVer != null && updateAvail) "Update $installedVer → $verLabel"
                else if (installedVer != null) "Installed ($installedVer)"
                else "$verLabel · $sizeLabel"
            }
        }

        infoCol.addView(TextView(this).apply {
            text = metaText
            setTextColor(if (dlState.phase == DownloadPhase.ERROR) 0xFFDC2626.toInt() else cSubText())
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(infoCol)
        card.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = true))
        return card
    }

    private fun buildActionButton(
        app: StoreApp,
        dlState: DownloadProgressState,
        live: LiveReleaseInfo?,
        installedPkg: String?,
        updateAvail: Boolean,
        compact: Boolean
    ): View {
        val btn = TextView(this).apply {
            textSize = if (compact) 12.5f else 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(if (compact) 14 else 20), dp(if (compact) 8 else 11), dp(if (compact) 14 else 20), dp(if (compact) 8 else 11))
        }

        when (dlState.phase) {
            DownloadPhase.DOWNLOADING, DownloadPhase.PENDING -> {
                btn.text = "Pause"
                btn.setTextColor(cPlayGreen())
                btn.background = pillBg(cBg(), 20, cBorder())
                btn.setOnClickListener { DownloadManagerEngine.pause(app.id) }
            }
            DownloadPhase.PAUSED -> {
                btn.text = "Resume"
                btn.setTextColor(Color.WHITE)
                btn.background = pillBg(cPlayGreen(), 20)
                btn.setOnClickListener { triggerDownloadAndInstall(app) }
            }
            DownloadPhase.INSTALLING -> {
                btn.text = "Installing"
                btn.setTextColor(cSubText())
                btn.background = pillBg(cElevated(), 20)
            }
            else -> {
                when {
                    updateAvail -> {
                        btn.text = "Update"
                        btn.setTextColor(Color.WHITE)
                        btn.background = pillBg(cPlayGreen(), 20)
                        btn.setOnClickListener { triggerDownloadAndInstall(app) }
                    }
                    installedPkg != null -> {
                        btn.text = "Open"
                        btn.setTextColor(cPlayTonalText())
                        btn.background = pillBg(cPlayTonal(), 20)
                        btn.setOnClickListener {
                            if (!ApkInstaller.launchApp(this, installedPkg)) {
                                Toast.makeText(this, "Unable to launch ${app.name}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    else -> {
                        btn.text = if (live?.apkDownloadUrl != null) "Install" else "Release"
                        btn.setTextColor(Color.WHITE)
                        btn.background = pillBg(cPlayGreen(), 20)
                        btn.setOnClickListener { triggerDownloadAndInstall(app) }
                    }
                }
            }
        }
        return btn
    }

    private fun triggerDownloadAndInstall(app: StoreApp) {
        val live = StoreCatalog.getCached(app.id)
        val apkUrl = live?.apkDownloadUrl
        if (apkUrl.isNullOrBlank()) {
            if (app.isPrivate && getGitHubToken().isNullOrBlank()) {
                Toast.makeText(this, "Add GitHub Token in Settings for private repo APKs", Toast.LENGTH_LONG).show()
                showSettingsDialog()
            } else {
                val url = live?.releasePageUrl ?: "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
            return
        }

        if (!ApkInstaller.canInstallPackages(this)) {
            Toast.makeText(this, "Enable 'Install unknown apps' for Xcluice Play", Toast.LENGTH_LONG).show()
            ApkInstaller.openInstallPermissionSettings(this)
            return
        }

        DownloadManagerEngine.startOrResume(
            context = this,
            appId = app.id,
            downloadUrl = apkUrl,
            githubToken = getGitHubToken()
        ) { apkFile ->
            val res = ApkInstaller.installApkInApp(this, app.id, apkFile)
            if (res.isFailure) {
                mainHandler.post {
                    Toast.makeText(this, "Install error: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openDetail(app: StoreApp) {
        activeDetailApp = app
        detailOverlay.visibility = View.VISIBLE
        renderDetailOverlay(app)
        StoreCatalog.fetchReleaseAsync(app, getGitHubToken(), forceRefresh = true) {
            mainHandler.post {
                if (activeDetailApp?.id == app.id) renderDetailOverlay(app)
            }
        }
    }

    private fun closeDetail() {
        activeDetailApp = null
        detailOverlay.visibility = View.GONE
    }

    private fun renderDetailOverlay(app: StoreApp) {
        detailBody.removeAllViews()
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(installedVer, live?.versionTag)

        val backBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        backBar.addView(TextView(this).apply {
            text = "← Back"
            setTextColor(cText())
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(6), dp(14), dp(6))
            setOnClickListener { closeDetail() }
        })
        detailBody.addView(backBar)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        header.addView(PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginEnd = dp(14) }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        })
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = app.name
            setTextColor(cText())
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(this).apply {
            text = app.developer
            setTextColor(cPlayGreen())
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(this).apply {
            val sizeStr = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else "Fetching size..."
            text = "${live?.versionTag ?: "..."}  •  $sizeStr  •  Android 8.0+"
            setTextColor(cSubText())
            textSize = 12f
        })
        header.addView(titleCol)
        detailBody.addView(header)

        if (dlState.phase != DownloadPhase.IDLE) {
            detailBody.addView(TextView(this).apply {
                text = when (dlState.phase) {
                    DownloadPhase.PENDING -> "Connecting to GitHub Releases..."
                    DownloadPhase.DOWNLOADING -> "Downloading ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}) · ${StoreCatalog.formatBytes(dlState.speedBytesPerSec)}/s"
                    DownloadPhase.PAUSED -> "Download paused at ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)})"
                    DownloadPhase.INSTALLING -> "Opening Android package installer..."
                    DownloadPhase.ERROR -> "Error: ${dlState.errorMessage}"
                    DownloadPhase.IDLE -> ""
                }
                setTextColor(if (dlState.phase == DownloadPhase.ERROR) 0xFFDC2626.toInt() else cPlayGreen())
                textSize = 12.5f
                setPadding(0, 0, 0, dp(10))
            })
        }

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(18))
        }
        val mainBtn = buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = false).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        actionsRow.addView(mainBtn)

        if (dlState.phase == DownloadPhase.DOWNLOADING || dlState.phase == DownloadPhase.PAUSED || dlState.phase == DownloadPhase.PENDING) {
            actionsRow.addView(TextView(this).apply {
                text = "Cancel"
                setTextColor(cSubText())
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = pillBg(cSurface(), 20, cBorder())
                setPadding(dp(18), dp(11), dp(18), dp(11))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(10)
                }
                setOnClickListener { DownloadManagerEngine.cancel(this@MainActivity, app.id) }
            })
        } else if (installedPkg != null) {
            actionsRow.addView(TextView(this).apply {
                text = "Uninstall"
                setTextColor(cPlayGreen())
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = pillBg(cBg(), 20, cBorder())
                setPadding(dp(18), dp(11), dp(18), dp(11))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(10)
                }
                setOnClickListener { ApkInstaller.uninstallApp(this@MainActivity, installedPkg) }
            })
        }
        detailBody.addView(actionsRow)

        val shotUrls = live?.screenshotUrls.orEmpty()
        if (shotUrls.isNotEmpty()) {
            detailBody.addView(sectionHeading("Screenshots"))
            val shotScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, 0, 0, dp(16))
            }
            val shotRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            shotUrls.forEach { url ->
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = pillBg(cSurface(), 14, cBorder())
                    clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(dp(200), dp(320)).apply {
                        marginEnd = dp(10)
                    }
                }
                ScreenshotLoader.load(url, iv, getGitHubToken())
                shotRow.addView(iv)
            }
            shotScroll.addView(shotRow)
            detailBody.addView(shotScroll)
        }

        val whatsNewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBg(cSurface(), 16, cBorder())
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            }
        }
        whatsNewCard.addView(TextView(this).apply {
            text = "What's new  (${live?.versionTag ?: "Loading..."})"
            setTextColor(cText())
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        })
        whatsNewCard.addView(TextView(this).apply {
            text = live?.whatsNew ?: "Loading release notes from GitHub..."
            setTextColor(cSubText())
            textSize = 13.5f
        })
        detailBody.addView(whatsNewCard)

        detailBody.addView(sectionHeading("About this app"))
        detailBody.addView(TextView(this).apply {
            text = app.summary
            setTextColor(cSubText())
            textSize = 13.5f
            setPadding(0, 0, 0, dp(12))
        })

        val ghLink = live?.releasePageUrl ?: "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
        detailBody.addView(TextView(this).apply {
            text = "View on GitHub Releases ↗"
            setTextColor(cPlayGreen())
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(12))
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ghLink))) }
        })
    }

    private fun sectionHeading(title: String): TextView {
        return TextView(this).apply {
            text = title
            setTextColor(cText())
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
    }

    private fun showSettingsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val tokenInput = EditText(this).apply {
            hint = "Optional GitHub Token (for private repos)"
            setText(getGitHubToken() ?: "")
            isSingleLine = true
            textSize = 13.5f
        }
        layout.addView(TextView(this).apply {
            text = "GitHub Token (enables OppoCaller & ComputeWars)"
            textSize = 12.5f
            setPadding(0, 0, 0, dp(6))
        })
        layout.addView(tokenInput)

        AlertDialog.Builder(this)
            .setTitle("Xcluice Play Settings")
            .setView(layout)
            .setPositiveButton("Save & Refresh") { _, _ ->
                prefs.edit().putString("gh_token", tokenInput.text.toString().trim()).apply()
                refreshAllReleases(force = true)
                Toast.makeText(this, "Refreshing live GitHub Releases...", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(if (isDark) "Switch to Light" else "Switch to Dark") { _, _ ->
                isDark = !isDark
                prefs.edit().putBoolean("dark_mode", isDark).apply()
                buildShell()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
