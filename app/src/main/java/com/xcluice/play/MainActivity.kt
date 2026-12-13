package com.xcluice.play

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Exact 1:1 native Android recreation of the Xcluice Play Store UI (zero WebView).
 * Includes Spotlight Releases hero carousel, horizontal squircle icon shelf, Top Charts,
 * Play Protect Manage dashboard, Wishlist, full App Detail sheet, real icons, real screenshots,
 * real HTTP Range pause/resume/cancel downloads, and real Android PackageInstaller.
 */
class MainActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("xcluice_play_prefs", MODE_PRIVATE) }

    private var primaryTab = "apps" // "games" | "apps" | "manage"
    private var subTab = "For you"
    private var chartFilter = "All"
    private var searchQuery = ""
    private var isDark = false

    private val wishlist = HashSet<String>()

    private lateinit var rootContainer: LinearLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var subTabsContainer: LinearLayout
    private lateinit var bottomNavContainer: LinearLayout
    private lateinit var bellBadgeView: TextView
    private lateinit var searchEditText: EditText
    private lateinit var clearSearchBtn: TextView
    private lateinit var detailOverlay: FrameLayout
    private lateinit var detailBody: LinearLayout
    private lateinit var detailWishlistBtn: TextView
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
        prefs.getStringSet("wishlist_ids", emptySet())?.let { wishlist.addAll(it) }

        buildShell()
        DownloadManagerEngine.addListener(downloadListener)
        InstallResultReceiver.onInstallEvent = { _, _, _ ->
            mainHandler.post {
                updateRealUpdateBadges()
                renderContent()
                activeDetailApp?.let { renderDetailOverlay(it) }
            }
        }

        refreshAllReleases(force = false)
        SelfUpdater.checkForSelfUpdate(this, getGitHubToken())
    }

    override fun onResume() {
        super.onResume()
        updateRealUpdateBadges()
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

    private fun saveWishlist() {
        prefs.edit().putStringSet("wishlist_ids", HashSet(wishlist)).apply()
    }

    private fun refreshAllReleases(force: Boolean) {
        val token = getGitHubToken()
        StoreCatalog.APPS.forEach { app ->
            StoreCatalog.fetchReleaseAsync(app, token, forceRefresh = force) {
                mainHandler.post {
                    updateRealUpdateBadges()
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

    private fun getRealUpdatesList(): List<StoreApp> {
        return StoreCatalog.APPS.filter { app ->
            val pkg = ApkInstaller.resolveInstalledPackage(this, app)
            val ver = pkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
            val latest = StoreCatalog.getCached(app.id)?.versionTag
            ApkInstaller.isUpdateAvailable(ver, latest)
        }
    }

    // =========================================================================
    // EXACT PLAY STORE PALETTE (Light & OLED Dark — matching HTML 1:1)
    // =========================================================================
    private fun cBg() = if (isDark) 0xFF111316.toInt() else 0xFFFFFFFF.toInt()
    private fun cSurface() = if (isDark) 0xFF1A1D21.toInt() else 0xFFF7F9FC.toInt()
    private fun cElevated() = if (isDark) 0xFF23272D.toInt() else 0xFFEFF3F8.toInt()
    private fun cCard() = if (isDark) 0xFF1A1D21.toInt() else 0xFFFFFFFF.toInt()
    private fun cBorder() = if (isDark) 0xFF2C313A.toInt() else 0xFFE2E7EE.toInt()
    private fun cText() = if (isDark) 0xFFF1F3F4.toInt() else 0xFF1F1F1F.toInt()
    private fun cSubText() = if (isDark) 0xFFA9B0BA.toInt() else 0xFF5F6368.toInt()
    private fun cMuted() = if (isDark) 0xFF80868B.toInt() else 0xFF747775.toInt()
    private fun cPlayGreen() = if (isDark) 0xFF00A876.toInt() else 0xFF01875F.toInt()
    private fun cPlayTonal() = if (isDark) 0xFF133128.toInt() else 0xFFE6F4EA.toInt()
    private fun cPlayTonalText() = if (isDark) 0xFF7BE0B8.toInt() else 0xFF016849.toInt()
    private fun cNavPill() = if (isDark) 0xFF1C3A2F.toInt() else 0xFFD3E3FD.toInt()
    private fun cNavPillText() = if (isDark) 0xFF8AE8C2.toInt() else 0xFF041E49.toInt()
    private fun cRipple() = if (isDark) 0x3800A876.toInt() else 0x2801875F.toInt()

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun roundedBg(color: Int, radiusDp: Int, strokeColor: Int? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
    }

    private fun rippleRounded(color: Int, radiusDp: Int, strokeColor: Int? = null): Drawable {
        val content = roundedBg(color, radiusDp, strokeColor)
        val mask = roundedBg(Color.WHITE, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(cRipple()), content, mask)
    }

    private fun gradientBg(colors: IntArray, radiusDp: Int): Drawable {
        val grad = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }
        val mask = roundedBg(Color.WHITE, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), grad, mask)
    }

    // =========================================================================
    // MAIN SHELL — EXACT PLAY STORE HEADER, SUBTABS, FEED & BOTTOM NAV
    // =========================================================================
    private fun buildShell() {
        window.statusBarColor = cBg()
        window.navigationBarColor = cBg()
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (isDark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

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

        // 1. Compact Play Store Top Bar (Monochrome Play Logo + Search Pill + Real Updates Bell + M Avatar)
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
                clearSearch()
                renderSubTabs()
                renderBottomNav()
                renderContent()
            }
        }
        topBar.addView(logoView)

        // Search Pill Container
        val searchPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(cElevated(), 24)
            setPadding(dp(14), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
        }
        searchPill.addView(TextView(this).apply {
            text = "⌕"
            setTextColor(cSubText())
            textSize = 18f
            setPadding(0, 0, dp(8), dp(2))
        })
        searchEditText = EditText(this).apply {
            hint = "Search Xcluice apps & games"
            setText(searchQuery)
            setTextColor(cText())
            setHintTextColor(cSubText())
            textSize = 14f
            isSingleLine = true
            background = null
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString() ?: ""
                    clearSearchBtn.visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                    renderSubTabs()
                    renderContent()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchPill.addView(searchEditText)
        clearSearchBtn = TextView(this).apply {
            text = "✕"
            setTextColor(cSubText())
            textSize = 14f
            visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setOnClickListener { clearSearch() }
        }
        searchPill.addView(clearSearchBtn)
        topBar.addView(searchPill)

        // Real Updates Bell (Badge hidden unless real installed apps have newer GitHub Releases)
        val bellWrap = FrameLayout(this).apply {
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                marginStart = dp(4)
            }
            setOnClickListener {
                primaryTab = "manage"
                subTab = "Updates"
                clearSearch()
                renderSubTabs()
                renderBottomNav()
                renderContent()
            }
        }
        bellWrap.addView(TextView(this).apply {
            text = "🔔"
            textSize = 17f
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        bellBadgeView = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedBg(cPlayGreen(), 10)
            visibility = View.GONE
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(16), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(4)
                marginEnd = dp(3)
            }
        }
        bellWrap.addView(bellBadgeView)
        topBar.addView(bellWrap)

        // Account Avatar "M"
        val avatarGrad = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF01875F.toInt(), 0xFF0F766E.toInt())
        ).apply { cornerRadius = dp(18).toFloat() }
        val accountBtn = TextView(this).apply {
            text = "M"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = avatarGrad
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(6)
            }
            setOnClickListener { showAccountDialog() }
        }
        topBar.addView(accountBtn)
        rootContainer.addView(topBar)

        // 2. Play Store Sub-Tabs Bar with Active Underline Indicator
        val subScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(cBg())
        }
        subTabsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), 0, dp(10), 0)
        }
        subScroll.addView(subTabsContainer)
        rootContainer.addView(subScroll)

        rootContainer.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(cBorder())
        })

        // 3. Main Scrollable Store Content
        val mainScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(20))
        }
        mainScroll.addView(contentContainer)
        rootContainer.addView(mainScroll)

        // 4. Bottom Navigation Bar (Material 3 Active Tonal Pill)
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

        // 5. Full Play Store App Detail Sheet Overlay
        detailOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(cBg())
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val detailCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Sticky Detail Top Bar (Back + Bookmark + Share)
        val detailTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(cBg())
        }
        detailTopBar.addView(TextView(this).apply {
            text = "←"
            setTextColor(cText())
            textSize = 21f
            gravity = Gravity.CENTER
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { closeDetail() }
        })
        detailTopBar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        detailWishlistBtn = TextView(this).apply {
            text = "☆"
            setTextColor(cSubText())
            textSize = 20f
            gravity = Gravity.CENTER
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener {
                activeDetailApp?.let { toggleWishlist(it) }
            }
        }
        detailTopBar.addView(detailWishlistBtn)
        detailTopBar.addView(TextView(this).apply {
            text = "↗"
            setTextColor(cSubText())
            textSize = 19f
            gravity = Gravity.CENTER
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener {
                activeDetailApp?.let { app ->
                    val url = StoreCatalog.getCached(app.id)?.releasePageUrl
                        ?: "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "${app.name} by ${app.developer} — $url")
                    }
                    startActivity(Intent.createChooser(share, "Share ${app.name}"))
                }
            }
        })
        detailCol.addView(detailTopBar)
        detailCol.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(cBorder())
        })

        val detailScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        detailBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(28))
        }
        detailScroll.addView(detailBody)
        detailCol.addView(detailScroll)
        detailOverlay.addView(detailCol)
        frame.addView(detailOverlay)

        setContentView(frame)
        updateRealUpdateBadges()
        renderSubTabs()
        renderBottomNav()
        renderContent()
    }

    private fun clearSearch() {
        searchQuery = ""
        if (searchEditText.text.isNotEmpty()) searchEditText.setText("")
        clearSearchBtn.visibility = View.GONE
    }

    private fun updateRealUpdateBadges() {
        val count = getRealUpdatesList().size
        if (count > 0) {
            bellBadgeView.text = count.toString()
            bellBadgeView.visibility = View.VISIBLE
        } else {
            bellBadgeView.visibility = View.GONE
        }
        renderBottomNav()
    }

    private fun renderSubTabs() {
        subTabsContainer.removeAllViews()
        if (searchQuery.trim().isNotEmpty()) {
            subTabsContainer.addView(TextView(this).apply {
                text = "Search results for \"${searchQuery.trim()}\""
                setTextColor(cSubText())
                textSize = 12.5f
                setPadding(dp(8), dp(10), dp(8), dp(10))
            })
            return
        }

        val tabs = when (primaryTab) {
            "games" -> listOf("For you", "Top charts", "Action", "Strategy")
            "manage" -> listOf("Updates", "Installed", "Wishlist")
            else -> listOf("For you", "Top charts", "Productivity", "Tools", "Communication", "Personalization")
        }
        if (!tabs.contains(subTab)) subTab = tabs.first()

        tabs.forEach { label ->
            val active = (label == subTab)
            val tabWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = rippleRounded(Color.TRANSPARENT, 8)
                setPadding(dp(12), dp(9), dp(12), 0)
                setOnClickListener {
                    subTab = label
                    renderSubTabs()
                    renderContent()
                }
            }
            tabWrap.addView(TextView(this).apply {
                text = label
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) cPlayGreen() else cSubText())
                setPadding(0, 0, 0, dp(7))
            })
            // Play Store 3dp green underline indicator
            tabWrap.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
                background = if (active) roundedBg(cPlayGreen(), 3) else null
            })
            subTabsContainer.addView(tabWrap)
        }
    }

    private fun renderBottomNav() {
        bottomNavContainer.removeAllViews()
        val realUpdates = getRealUpdatesList().size

        val items = listOf(
            Triple("games", "Games", "🎮"),
            Triple("apps", "Apps", "⊞"),
            Triple("manage", "Manage", "↓")
        )

        items.forEach { (id, label, iconGlyph) ->
            val active = (id == primaryTab)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    primaryTab = id
                    clearSearch()
                    renderSubTabs()
                    renderBottomNav()
                    renderContent()
                }
            }

            val pillFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(32))
                background = if (active) roundedBg(cNavPill(), 16) else null
            }
            pillFrame.addView(TextView(this).apply {
                text = iconGlyph
                textSize = if (id == "games") 15f else 17f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (active) cNavPillText() else cSubText())
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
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
                        marginEnd = dp(6)
                    }
                })
            }
            col.addView(pillFrame)

            col.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) cText() else cSubText())
                setPadding(0, dp(3), 0, 0)
            })
            bottomNavContainer.addView(col)
        }
    }

    // =========================================================================
    // MAIN VIEWS (For you / Top charts / Category / Search / Manage)
    // =========================================================================
    private fun renderContent() {
        contentContainer.removeAllViews()
        val q = searchQuery.trim().lowercase()

        if (q.isNotEmpty()) {
            val matches = StoreCatalog.APPS.filter {
                it.name.lowercase().contains(q) ||
                    it.category.lowercase().contains(q) ||
                    it.summary.lowercase().contains(q) ||
                    it.tags.any { t -> t.lowercase().contains(q) }
            }
            if (matches.isEmpty()) {
                contentContainer.addView(emptyStateCard("No results for \"$searchQuery\"", "Try searching for Dieforwin, OreoGem, PexiPDF, ComputeWars, OCR, or LAN."))
            } else {
                matches.forEach { contentContainer.addView(buildAppRowCard(it)) }
            }
            return
        }

        if (primaryTab == "manage") {
            renderManageView()
            return
        }

        if (subTab == "Top charts") {
            renderTopChartsView()
            return
        }

        if (subTab != "For you") {
            val list = StoreCatalog.APPS.filter { it.tab == primaryTab && it.category == subTab }
            contentContainer.addView(sectionHeader(subTab, "Native Xcluice builds for Android 8.0+"))
            if (list.isEmpty()) {
                contentContainer.addView(emptyStateCard("No apps in $subTab", "Check another category tab above."))
            } else {
                list.forEach { contentContainer.addView(buildAppRowCard(it)) }
            }
            return
        }

        // Default "For you" Play Store Home (EXACT same sections as HTML!)
        renderForYouView()
    }

    private fun renderForYouView() {
        // 1. Spotlight Releases Hero Carousel (EXACT match to HTML gradient cards!)
        val featured = StoreCatalog.APPS.filter { it.featured && (primaryTab != "games" || it.tab == "games") }
        contentContainer.addView(sectionHeader(
            if (primaryTab == "games") "Featured Xcluice Games" else "Spotlight Releases",
            "Swipe →"
        ))
        val heroScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(18))
        }
        val heroRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        featured.forEach { app ->
            heroRow.addView(buildSpotlightHeroCard(app))
        }
        heroScroll.addView(heroRow)
        contentContainer.addView(heroScroll)

        // 2. "Recommended for you" Horizontal Squircle Icon Shelf (EXACT match to HTML!)
        val shelfApps = if (primaryTab == "games") {
            StoreCatalog.APPS.filter { it.tab == "games" }
        } else {
            StoreCatalog.APPS.filter { it.tab == "apps" }.take(10)
        }
        contentContainer.addView(sectionHeaderWithArrow(
            if (primaryTab == "games") "All Xcluice Games" else "Recommended for you",
            if (primaryTab == "games") "Native Kotlin & OpenGL ES builds" else "Signed Android 8.0+ APKs from Xcluice"
        ) {
            subTab = "Top charts"
            renderSubTabs()
            renderContent()
        })

        val shelfScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(18))
        }
        val shelfRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        shelfApps.forEach { app ->
            shelfRow.addView(buildSquircleShelfItem(app))
        }
        shelfScroll.addView(shelfRow)
        contentContainer.addView(shelfScroll)

        // 3. Games / Utilities Section
        if (primaryTab == "apps") {
            val gamesList = StoreCatalog.APPS.filter { it.tab == "games" }
            contentContainer.addView(sectionHeader("Xcluice Games", "Tap any game for screenshots, What's New & direct install"))
            gamesList.forEach { contentContainer.addView(buildAppRowCard(it)) }

            // 4. All Android Apps (22)
            contentContainer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(8)) })
            contentContainer.addView(sectionHeader("All Android Apps (${StoreCatalog.APPS.size})", "Every signed APK built by Xcluice till today"))
            StoreCatalog.APPS.forEach { contentContainer.addView(buildAppRowCard(it)) }
        } else {
            val utilsList = StoreCatalog.APPS.filter { it.tab == "apps" }.take(8)
            contentContainer.addView(sectionHeader("Essential Xcluice Utilities", "Tap any app for screenshots, What's New & direct install"))
            utilsList.forEach { contentContainer.addView(buildAppRowCard(it)) }
        }
    }

    private fun buildSpotlightHeroCard(app: StoreApp): View {
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(installedVer, live?.versionTag)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientBg(app.featuredColors, 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(dp(296), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(12)
            }
            setOnClickListener { openDetail(app) }
        }

        // Badge pill
        val badgeText = if (live != null && live.versionTag != "Private" && live.versionTag != "Offline") {
            "${app.featuredBadge} · ${live.versionTag}"
        } else {
            app.featuredBadge
        }
        card.addView(TextView(this).apply {
            text = badgeText
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(0x28FFFFFF, 12)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        })

        // Headline
        card.addView(TextView(this).apply {
            text = app.featuredHeadline
            setTextColor(Color.WHITE)
            textSize = 17.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
        })

        // Short desc
        card.addView(TextView(this).apply {
            text = app.summary
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 12f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, dp(12))
        })

        // Divider
        card.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                bottomMargin = dp(10)
            }
            setBackgroundColor(0x28FFFFFF)
        })

        // Bottom identity + Hero white action pill
        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bottomRow.addView(PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) }
            bind(resolveRealIcon(app, installedPkg), dlState, true)
        })
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        }
        infoCol.addView(TextView(this).apply {
            text = app.name
            setTextColor(Color.WHITE)
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val sizeStr = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else app.category
        infoCol.addView(TextView(this).apply {
            text = "${app.category} · $sizeStr"
            setTextColor(0xBFFFFFFF.toInt())
            textSize = 11f
            maxLines = 1
        })
        bottomRow.addView(infoCol)
        bottomRow.addView(buildHeroActionBtn(app, dlState, live, installedPkg, updateAvail))
        card.addView(bottomRow)
        return card
    }

    private fun buildHeroActionBtn(
        app: StoreApp,
        dlState: DownloadProgressState,
        live: LiveReleaseInfo?,
        installedPkg: String?,
        updateAvail: Boolean
    ): View {
        val btn = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }
        when (dlState.phase) {
            DownloadPhase.DOWNLOADING, DownloadPhase.PENDING -> {
                btn.text = if (dlState.phase == DownloadPhase.PENDING) "..." else "${dlState.percent}%"
                btn.setTextColor(Color.WHITE)
                btn.background = rippleRounded(0x33FFFFFF, 18, 0x55FFFFFF)
                btn.setOnClickListener { DownloadManagerEngine.pause(app.id) }
            }
            DownloadPhase.PAUSED -> {
                btn.text = "Resume"
                btn.setTextColor(0xFF0F172A.toInt())
                btn.background = rippleRounded(Color.WHITE, 18)
                btn.setOnClickListener { triggerDownloadAndInstall(app) }
            }
            DownloadPhase.INSTALLING -> {
                btn.text = "Installing"
                btn.setTextColor(Color.WHITE)
                btn.background = roundedBg(0x33FFFFFF, 18)
            }
            else -> when {
                updateAvail -> {
                    btn.text = "Update"
                    btn.setTextColor(0xFF064E3B.toInt())
                    btn.background = rippleRounded(Color.WHITE, 18)
                    btn.setOnClickListener { triggerDownloadAndInstall(app) }
                }
                installedPkg != null -> {
                    btn.text = "Open"
                    btn.setTextColor(Color.WHITE)
                    btn.background = rippleRounded(0x33FFFFFF, 18, 0x55FFFFFF)
                    btn.setOnClickListener { ApkInstaller.launchApp(this, installedPkg) }
                }
                else -> {
                    btn.text = if (live?.apkDownloadUrl != null) "Install" else "Open"
                    btn.setTextColor(0xFF0F172A.toInt())
                    btn.background = rippleRounded(Color.WHITE, 18)
                    btn.setOnClickListener { triggerDownloadAndInstall(app) }
                }
            }
        }
        return btn
    }

    private fun buildSquircleShelfItem(app: StoreApp): View {
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)

        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rippleRounded(Color.TRANSPARENT, 16)
            setPadding(dp(4), dp(4), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(102), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            }
            setOnClickListener { openDetail(app) }
        }

        item.addView(PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(90), dp(90)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(7)
            }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        })

        item.addView(TextView(this).apply {
            text = app.name
            setTextColor(cText())
            textSize = 12.5f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), 0, dp(2), dp(2))
        })

        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), 0)
        }
        val sizeStr = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else app.category
        subRow.addView(TextView(this).apply {
            text = sizeStr
            setTextColor(cSubText())
            textSize = 11f
            maxLines = 1
        })
        if (installedPkg != null) {
            subRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginStart = dp(5) }
                background = roundedBg(cPlayGreen(), 3)
            })
        }
        item.addView(subRow)
        return item
    }

    private fun renderTopChartsView() {
        val filters = listOf("All", "Games", "Productivity", "Tools", "Communication", "Personalization")
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(12))
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filters.forEach { f ->
            val active = (f == chartFilter)
            chipRow.addView(TextView(this).apply {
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
                    chartFilter = f
                    renderContent()
                }
            })
        }
        chipScroll.addView(chipRow)
        contentContainer.addView(chipScroll)

        val list = when (chartFilter) {
            "All" -> if (primaryTab == "games") StoreCatalog.APPS.filter { it.tab == "games" } + StoreCatalog.APPS.filter { it.tab != "games" } else StoreCatalog.APPS
            "Games" -> StoreCatalog.APPS.filter { it.tab == "games" }
            else -> StoreCatalog.APPS.filter { it.category == chartFilter }
        }

        list.forEachIndexed { idx, app ->
            contentContainer.addView(buildChartRankRow(idx + 1, app))
        }
    }

    private fun buildChartRankRow(rank: Int, app: StoreApp): View {
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(installedVer, live?.versionTag)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleRounded(Color.TRANSPARENT, 12)
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnClickListener { openDetail(app) }
        }
        row.addView(TextView(this).apply {
            text = rank.toString()
            setTextColor(cSubText())
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
        })
        row.addView(PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginEnd = dp(12) }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        }
        col.addView(TextView(this).apply {
            text = app.name
            setTextColor(cText())
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(TextView(this).apply {
            text = "${app.category} · ${app.tags.take(2).joinToString(" · ")}"
            setTextColor(cSubText())
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val sizeStr = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else "Android 8.0+"
        col.addView(TextView(this).apply {
            text = "${live?.versionTag ?: "..."} • $sizeStr"
            setTextColor(cMuted())
            textSize = 11.5f
        })
        row.addView(col)
        row.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = true))
        return row
    }

    private fun renderManageView() {
        val updates = getRealUpdatesList()
        val installed = StoreCatalog.APPS.filter { ApkInstaller.resolveInstalledPackage(this, it) != null }
        val wishListApps = StoreCatalog.APPS.filter { wishlist.contains(it.id) }

        // Play Protect Verified Banner (EXACT match to HTML!)
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(cSurface(), 16, cBorder())
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            }
        }
        banner.addView(TextView(this).apply {
            text = "✓"
            setTextColor(cPlayGreen())
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedBg(cPlayTonal(), 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
        })
        val bannerText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        bannerText.addView(TextView(this).apply {
            text = "Xcluice Play Protect"
            setTextColor(cText())
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        bannerText.addView(TextView(this).apply {
            text = "${installed.size} installed on device · Signed via release.jks"
            setTextColor(cSubText())
            textSize = 12f
        })
        banner.addView(bannerText)

        if (subTab == "Updates" && updates.isNotEmpty()) {
            banner.addView(TextView(this).apply {
                text = "Update all"
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = rippleRounded(cPlayGreen(), 18)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener {
                    updates.forEach { triggerDownloadAndInstall(it) }
                }
            })
        }
        contentContainer.addView(banner)

        when (subTab) {
            "Updates" -> {
                if (updates.isEmpty()) {
                    contentContainer.addView(emptyStateCard("All apps are up to date", "All installed Xcluice builds match the latest GitHub Releases."))
                } else {
                    updates.forEach { app ->
                        contentContainer.addView(buildUpdateCard(app))
                    }
                }
            }
            "Installed" -> {
                if (installed.isEmpty()) {
                    contentContainer.addView(emptyStateCard("No Xcluice apps installed", "Install any Xcluice app from the Games or Apps tabs."))
                } else {
                    installed.forEach { contentContainer.addView(buildAppRowCard(it)) }
                }
            }
            "Wishlist" -> {
                if (wishListApps.isEmpty()) {
                    contentContainer.addView(emptyStateCard("Your wishlist is empty", "Tap the ☆ icon on any app page to save it here."))
                } else {
                    wishListApps.forEach { contentContainer.addView(buildAppRowCard(it)) }
                }
            }
        }
    }

    private fun buildUpdateCard(app: StoreApp): View {
        val live = StoreCatalog.getCached(app.id)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cCard(), 16, cBorder())
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { openDetail(app) }
        }
        wrap.addView(buildAppRowCard(app, embedded = true))
        wrap.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
            setBackgroundColor(cBorder())
        })
        wrap.addView(TextView(this).apply {
            text = "WHAT'S NEW"
            setTextColor(cPlayGreen())
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(3))
        })
        wrap.addView(TextView(this).apply {
            text = live?.whatsNew ?: "New signed release available."
            setTextColor(cSubText())
            textSize = 12.5f
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        })
        return wrap
    }

    private fun buildAppRowCard(app: StoreApp, embedded: Boolean = false): View {
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(installedVer, live?.versionTag)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (!embedded) {
                background = rippleRounded(cCard(), 16, cBorder())
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener { openDetail(app) }
            }
        }

        card.addView(PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(12) }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        })

        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        }
        infoCol.addView(TextView(this).apply {
            text = app.name
            setTextColor(cText())
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        infoCol.addView(TextView(this).apply {
            text = "${app.category} · ${app.tags.firstOrNull() ?: "Native"}"
            setTextColor(cSubText())
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        val statusLine = when (dlState.phase) {
            DownloadPhase.PENDING -> "Connecting..."
            DownloadPhase.DOWNLOADING -> "${dlState.percent}% · ${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}"
            DownloadPhase.PAUSED -> "Paused (${dlState.percent}%)"
            DownloadPhase.INSTALLING -> "Installing..."
            DownloadPhase.ERROR -> dlState.errorMessage ?: "Download error"
            DownloadPhase.IDLE -> {
                val verLabel = live?.versionTag ?: "Checking..."
                val sizeLabel = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else "Android 8.0+"
                if (installedVer != null && updateAvail) "Update $installedVer → $verLabel"
                else if (installedVer != null) "Installed ($installedVer) • $sizeLabel"
                else "$sizeLabel • $verLabel"
            }
        }
        infoCol.addView(TextView(this).apply {
            text = statusLine
            setTextColor(if (dlState.phase == DownloadPhase.ERROR) 0xFFDC2626.toInt() else cMuted())
            textSize = 11.5f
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
            textSize = if (compact) 12f else 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(if (compact) 15 else 20), dp(if (compact) 7 else 11), dp(if (compact) 15 else 20), dp(if (compact) 7 else 11))
        }

        when (dlState.phase) {
            DownloadPhase.DOWNLOADING, DownloadPhase.PENDING -> {
                btn.text = "Pause"
                btn.setTextColor(cPlayGreen())
                btn.background = rippleRounded(cBg(), 20, cBorder())
                btn.setOnClickListener { DownloadManagerEngine.pause(app.id) }
            }
            DownloadPhase.PAUSED -> {
                btn.text = "Resume"
                btn.setTextColor(Color.WHITE)
                btn.background = rippleRounded(cPlayGreen(), 20)
                btn.setOnClickListener { triggerDownloadAndInstall(app) }
            }
            DownloadPhase.INSTALLING -> {
                btn.text = "Installing"
                btn.setTextColor(cSubText())
                btn.background = roundedBg(cElevated(), 20)
            }
            else -> when {
                updateAvail -> {
                    btn.text = "Update"
                    btn.setTextColor(Color.WHITE)
                    btn.background = rippleRounded(cPlayGreen(), 20)
                    btn.setOnClickListener { triggerDownloadAndInstall(app) }
                }
                installedPkg != null -> {
                    btn.text = "Open"
                    btn.setTextColor(cPlayTonalText())
                    btn.background = rippleRounded(cPlayTonal(), 20)
                    btn.setOnClickListener {
                        if (!ApkInstaller.launchApp(this, installedPkg)) {
                            Toast.makeText(this, "Unable to launch ${app.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                else -> {
                    btn.text = if (live?.apkDownloadUrl != null) "Install" else "Release"
                    btn.setTextColor(Color.WHITE)
                    btn.background = rippleRounded(cPlayGreen(), 20)
                    btn.setOnClickListener { triggerDownloadAndInstall(app) }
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
                Toast.makeText(this, "Add a GitHub Token in Settings (M avatar) for private repo APKs", Toast.LENGTH_LONG).show()
                showAccountDialog()
            } else {
                val url = live?.releasePageUrl ?: "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
            return
        }

        if (!ApkInstaller.canInstallPackages(this)) {
            Toast.makeText(this, "Allow 'Install unknown apps' for Xcluice Play", Toast.LENGTH_LONG).show()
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

    // =========================================================================
    // APP DETAIL SHEET (EXACT 1:1 PLAY STORE DETAIL PAGE)
    // =========================================================================
    private fun openDetail(app: StoreApp) {
        activeDetailApp = app
        updateDetailWishlistIcon(app)
        renderDetailOverlay(app)
        detailOverlay.visibility = View.VISIBLE
        detailOverlay.translationY = dp(28).toFloat()
        detailOverlay.alpha = 0f
        detailOverlay.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator())
            .start()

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

    private fun toggleWishlist(app: StoreApp) {
        if (wishlist.contains(app.id)) {
            wishlist.remove(app.id)
            Toast.makeText(this, "Removed ${app.name} from wishlist", Toast.LENGTH_SHORT).show()
        } else {
            wishlist.add(app.id)
            Toast.makeText(this, "Saved ${app.name} to wishlist", Toast.LENGTH_SHORT).show()
        }
        saveWishlist()
        updateDetailWishlistIcon(app)
        if (primaryTab == "manage" && subTab == "Wishlist") renderContent()
    }

    private fun updateDetailWishlistIcon(app: StoreApp) {
        val saved = wishlist.contains(app.id)
        detailWishlistBtn.text = if (saved) "★" else "☆"
        detailWishlistBtn.setTextColor(if (saved) cPlayGreen() else cSubText())
    }

    private fun renderDetailOverlay(app: StoreApp) {
        detailBody.removeAllViews()
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(installedVer, live?.versionTag)

        // 1. Identity Row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(18))
        }
        header.addView(PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(74), dp(74)).apply { marginEnd = dp(16) }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        })
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = app.name
            setTextColor(cText())
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(this).apply {
            text = app.developer
            setTextColor(cPlayGreen())
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2), 0, dp(2))
        })
        titleCol.addView(TextView(this).apply {
            text = if (app.isPrivate) "Signed APK • Private Repo" else "Signed APK • GitHub Releases"
            setTextColor(cSubText())
            textSize = 12f
        })
        header.addView(titleCol)
        detailBody.addView(header)

        // 2. Play Store 3-Column Metrics Strip (Release | Download size | Compatibility)
        val metricsStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(cSurface(), 16)
            setPadding(dp(8), dp(12), dp(8), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            }
        }
        val sizeStr = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else "—"
        metricsStrip.addView(metricCell(live?.versionTag ?: "...", "Release"))
        metricsStrip.addView(verticalDivider())
        metricsStrip.addView(metricCell(sizeStr, "Download size"))
        metricsStrip.addView(verticalDivider())
        metricsStrip.addView(metricCell("Android 8.0+", "Compatibility"))
        detailBody.addView(metricsStrip)

        // Live download telemetry line (only when active)
        if (dlState.phase != DownloadPhase.IDLE) {
            detailBody.addView(TextView(this).apply {
                text = when (dlState.phase) {
                    DownloadPhase.PENDING -> "Connecting to GitHub Releases..."
                    DownloadPhase.DOWNLOADING -> "Downloading ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}) · ${StoreCatalog.formatBytes(dlState.speedBytesPerSec)}/s"
                    DownloadPhase.PAUSED -> "Paused at ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)} saved)"
                    DownloadPhase.INSTALLING -> "Opening Android package installer..."
                    DownloadPhase.ERROR -> "Error: ${dlState.errorMessage}"
                    DownloadPhase.IDLE -> ""
                }
                setTextColor(if (dlState.phase == DownloadPhase.ERROR) 0xFFDC2626.toInt() else cPlayGreen())
                textSize = 12.5f
                setPadding(0, 0, 0, dp(10))
            })
        }

        // 3. Full-Width Play Pill CTA Row
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(20))
        }
        if (dlState.phase == DownloadPhase.DOWNLOADING || dlState.phase == DownloadPhase.PAUSED || dlState.phase == DownloadPhase.PENDING) {
            actionsRow.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = false).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            actionsRow.addView(TextView(this).apply {
                text = "Cancel"
                setTextColor(cSubText())
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = rippleRounded(cSurface(), 22, cBorder())
                setPadding(dp(20), dp(11), dp(20), dp(11))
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
                background = rippleRounded(cBg(), 22, cBorder())
                setPadding(dp(16), dp(11), dp(16), dp(11))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) }
                setOnClickListener { ApkInstaller.uninstallApp(this@MainActivity, installedPkg) }
            })
            actionsRow.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = false).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        } else {
            actionsRow.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = false).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        }
        detailBody.addView(actionsRow)

        // 4. Real Screenshots Gallery (zero fake mockups)
        val shotUrls = live?.screenshotUrls.orEmpty()
        if (shotUrls.isNotEmpty()) {
            val shotScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, 0, 0, dp(18))
            }
            val shotRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            shotUrls.forEach { url ->
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = roundedBg(cSurface(), 16, cBorder())
                    clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(dp(220), dp(148)).apply { marginEnd = dp(10) }
                }
                ScreenshotLoader.load(url, iv, getGitHubToken())
                shotRow.addView(iv)
            }
            shotScroll.addView(shotRow)
            detailBody.addView(shotScroll)
        }

        // 5. "What's new" Card (EXACT match to HTML!)
        val whatsNewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cSurface(), 16, cBorder())
            setPadding(dp(15), dp(14), dp(15), dp(14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(18)
            }
        }
        val wnHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        wnHeader.addView(TextView(this).apply {
            text = "What's new"
            setTextColor(cText())
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        wnHeader.addView(TextView(this).apply {
            text = live?.versionTag ?: "Loading..."
            setTextColor(cPlayTonalText())
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(cPlayTonal(), 12)
            setPadding(dp(10), dp(3), dp(10), dp(3))
        })
        whatsNewCard.addView(wnHeader)
        whatsNewCard.addView(TextView(this).apply {
            text = live?.whatsNew ?: "Loading real release notes from GitHub..."
            setTextColor(cSubText())
            textSize = 13f
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        detailBody.addView(whatsNewCard)

        // 6. "About this app" + Feature Tag Chips
        detailBody.addView(TextView(this).apply {
            text = "About this ${if (app.tab == "games") "game" else "app"}"
            setTextColor(cText())
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        })
        detailBody.addView(TextView(this).apply {
            text = app.summary
            setTextColor(cSubText())
            textSize = 13.5f
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, 0, 0, dp(12))
        })

        val tagsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(18))
        }
        val tagsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        app.tags.forEach { t ->
            tagsRow.addView(TextView(this).apply {
                text = t
                setTextColor(cSubText())
                textSize = 12f
                background = roundedBg(cBg(), 8, cBorder())
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
            })
        }
        tagsScroll.addView(tagsRow)
        detailBody.addView(tagsScroll)

        // 7. Build & Release Details Card (EXACT match to HTML!)
        val integrityCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cBg(), 16, cBorder())
            setPadding(dp(15), dp(14), dp(15), dp(14))
        }
        integrityCard.addView(TextView(this).apply {
            text = "Build & release details"
            setTextColor(cText())
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        })
        integrityCard.addView(TextView(this).apply {
            text = "✓  Signed release build with seamless in-app updates"
            setTextColor(cSubText())
            textSize = 12.5f
            setPadding(0, 0, 0, dp(6))
        })
        val ghLink = live?.releasePageUrl ?: "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
        integrityCard.addView(TextView(this).apply {
            text = "↗  Download latest release on GitHub"
            setTextColor(cPlayGreen())
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ghLink))) }
        })
        detailBody.addView(integrityCard)
    }

    private fun metricCell(value: String, label: String): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@MainActivity).apply {
                text = value
                setTextColor(cText())
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(cSubText())
                textSize = 11f
                setPadding(0, dp(2), 0, 0)
            })
        }
    }

    private fun verticalDivider(): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(28)).apply { gravity = Gravity.CENTER_VERTICAL }
            setBackgroundColor(cBorder())
        }
    }

    private fun sectionHeader(title: String, subtitle: String): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        left.addView(TextView(this).apply {
            text = title
            setTextColor(cText())
            textSize = 17.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        if (subtitle.isNotEmpty() && subtitle != "Swipe →") {
            left.addView(TextView(this).apply {
                text = subtitle
                setTextColor(cSubText())
                textSize = 12f
            })
        }
        wrap.addView(left)
        if (subtitle == "Swipe →") {
            wrap.addView(TextView(this).apply {
                text = subtitle
                setTextColor(cSubText())
                textSize = 12f
            })
        }
        return wrap
    }

    private fun sectionHeaderWithArrow(title: String, subtitle: String, onArrow: () -> Unit): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        left.addView(TextView(this).apply {
            text = title
            setTextColor(cText())
            textSize = 17.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        left.addView(TextView(this).apply {
            text = subtitle
            setTextColor(cSubText())
            textSize = 12f
        })
        wrap.addView(left)
        wrap.addView(TextView(this).apply {
            text = "→"
            setTextColor(cSubText())
            textSize = 19f
            gravity = Gravity.CENTER
            background = rippleRounded(Color.TRANSPARENT, 18)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { onArrow() }
        })
        return wrap
    }

    private fun emptyStateCard(title: String, subtitle: String): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = roundedBg(cCard(), 16, cBorder())
            setPadding(dp(20), dp(36), dp(20), dp(36))
            addView(TextView(this@MainActivity).apply {
                text = title
                setTextColor(cText())
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = subtitle
                setTextColor(cSubText())
                textSize = 12.5f
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
        }
    }

    // =========================================================================
    // ACCOUNT & APPEARANCE DIALOG (EXACT match to HTML "M" modal)
    // =========================================================================
    private fun showAccountDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        layout.addView(TextView(this).apply {
            text = "Mohammad Momin  •  xcluice@gmail.com"
            textSize = 13f
            setPadding(0, 0, 0, dp(10))
        })
        layout.addView(TextView(this).apply {
            text = "Optional GitHub Token (enables private repos OppoCaller & ComputeWars):"
            textSize = 12f
            setPadding(0, 0, 0, dp(6))
        })
        val tokenInput = EditText(this).apply {
            hint = "ghp_..."
            setText(getGitHubToken() ?: "")
            isSingleLine = true
            textSize = 13.5f
        }
        layout.addView(tokenInput)

        AlertDialog.Builder(this)
            .setTitle("Xcluice Play")
            .setView(layout)
            .setPositiveButton("Save & Refresh") { _, _ ->
                prefs.edit().putString("gh_token", tokenInput.text.toString().trim()).apply()
                refreshAllReleases(force = true)
                Toast.makeText(this, "Refreshing live GitHub Releases...", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(if (isDark) "Play Light Mode" else "OLED Dark Mode") { _, _ ->
                isDark = !isDark
                prefs.edit().putBoolean("dark_mode", isDark).apply()
                buildShell()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
