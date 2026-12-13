package com.xcluice.play

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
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
import android.view.MotionEvent
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.hypot

class MainActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("xcluice_play_prefs", MODE_PRIVATE) }

    private var primaryTab = "apps"
    private var subTab = "For you"
    private var chartFilter = "All"
    private var searchQuery = ""
    private var isDark = false

    private val wishlist = HashSet<String>()
    private val lastPhaseByApp = HashMap<String, DownloadPhase>()
    private val activeRingsByApp = HashMap<String, MutableList<Pair<PlayRingIconView, Boolean>>>()
    private val activeStatusTextByApp = HashMap<String, MutableList<TextView>>()
    private val activeHeroBtnByApp = HashMap<String, TextView>()

    private lateinit var rootFrame: FrameLayout
    private lateinit var rootContainer: LinearLayout
    private lateinit var pullToRefresh: PullToRefreshLayout
    private lateinit var mainScroll: ScrollView
    private lateinit var contentContainer: LinearLayout
    private lateinit var subTabsContainer: LinearLayout
    private lateinit var bottomNavContainer: LinearLayout
    private lateinit var bellBadgeView: TextView
    private lateinit var themeToggleIcon: ImageView
    private lateinit var searchEditText: EditText
    private lateinit var clearSearchBtn: ImageView
    private lateinit var detailOverlay: FrameLayout
    private lateinit var detailBody: LinearLayout
    private lateinit var detailWishlistBtn: ImageView
    private var activeDetailApp: StoreApp? = null

    private val downloadListener: (DownloadProgressState) -> Unit = { state ->
        mainHandler.post {
            val prevPhase = lastPhaseByApp[state.appId]
            lastPhaseByApp[state.appId] = state.phase
            if (prevPhase == state.phase && state.phase == DownloadPhase.DOWNLOADING) {
                updateInPlaceDownloadProgress(state)
            } else {
                renderContent(animate = false)
                activeDetailApp?.let { renderDetailOverlay(it) }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        isDark = prefs.getBoolean("dark_mode", nightMask == Configuration.UI_MODE_NIGHT_YES)
        prefs.getStringSet("wishlist_ids", emptySet())?.let { wishlist.addAll(it) }

        StoreCatalog.preloadBundledSnapshot(this)

        buildShell(animateContent = true)
        DownloadManagerEngine.addListener(downloadListener)
        InstallResultReceiver.onInstallEvent = { _, _, _ ->
            mainHandler.post {
                updateRealUpdateBadges()
                renderContent(animate = false)
                activeDetailApp?.let { renderDetailOverlay(it) }
            }
        }

        SelfUpdater.checkForSelfUpdate(this)
    }

    override fun onResume() {
        super.onResume()
        updateRealUpdateBadges()
        renderContent(animate = false)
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

    private fun saveWishlist() {
        prefs.edit().putStringSet("wishlist_ids", HashSet(wishlist)).apply()
    }

    private fun refreshAllReleases(force: Boolean, onAllFinished: (() -> Unit)? = null) {
        val publicApps = StoreCatalog.APPS.filter { it.isPublicRelease }
        if (publicApps.isEmpty()) {
            onAllFinished?.invoke()
            return
        }
        val remaining = AtomicInteger(publicApps.size)
        val startTime = System.currentTimeMillis()
        var completed = false

        val finishOnce = {
            if (!completed) {
                completed = true
                val elapsed = System.currentTimeMillis() - startTime
                val delay = (650L - elapsed).coerceAtLeast(0L)
                mainHandler.postDelayed({
                    onAllFinished?.invoke()
                }, delay)
            }
        }

        // Safety timeout so pull-to-refresh never hangs on slow networks
        mainHandler.postDelayed({ finishOnce() }, 5500L)

        publicApps.forEach { app ->
            StoreCatalog.fetchReleaseAsync(app, forceRefresh = force) {
                mainHandler.post {
                    updateRealUpdateBadges()
                    renderContent(animate = false)
                    if (activeDetailApp?.id == app.id) {
                        renderDetailOverlay(app)
                    }
                    if (remaining.decrementAndGet() <= 0) {
                        finishOnce()
                    }
                }
            }
        }
    }

    private fun toggleThemeAnimated(anchor: View) {
        val w = rootFrame.width
        val h = rootFrame.height
        if (w <= 0 || h <= 0) {
            isDark = !isDark
            prefs.edit().putBoolean("dark_mode", isDark).apply()
            buildShell(animateContent = false)
            return
        }

        // Compute exact center of the tapped theme toggle button relative to rootFrame
        val anchorLoc = IntArray(2)
        val rootLoc = IntArray(2)
        anchor.getLocationInWindow(anchorLoc)
        rootFrame.getLocationInWindow(rootLoc)
        val cx = (anchorLoc[0] - rootLoc[0]) + anchor.width / 2
        val cy = (anchorLoc[1] - rootLoc[1]) + anchor.height / 2
        val maxRadius = hypot(maxOf(cx, w - cx).toDouble(), maxOf(cy, h - cy).toDouble()).toFloat()

        val savedScrollY = mainScroll.scrollY
        val oldBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        rootFrame.draw(Canvas(oldBitmap))

        isDark = !isDark
        prefs.edit().putBoolean("dark_mode", isDark).apply()

        buildShell(animateContent = false, restoreScrollY = savedScrollY)

        // Place old theme snapshot behind the new rootContainer, then circular-reveal the new theme from the button!
        val snapshotView = ImageView(this).apply {
            setImageBitmap(oldBitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(snapshotView, 0)

        // Spin-in animation on the new sun/moon icon
        themeToggleIcon.rotation = -140f
        themeToggleIcon.scaleX = 0.65f
        themeToggleIcon.scaleY = 0.65f
        themeToggleIcon.animate()
            .rotation(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(420L)
            .setInterpolator(OvershootInterpolator(1.6f))
            .start()

        rootContainer.post {
            try {
                val reveal = ViewAnimationUtils.createCircularReveal(rootContainer, cx, cy, 0f, maxRadius).apply {
                    duration = 420L
                    interpolator = DecelerateInterpolator(1.3f)
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            rootFrame.removeView(snapshotView)
                            oldBitmap.recycle()
                        }
                        override fun onAnimationCancel(animation: Animator) {
                            rootFrame.removeView(snapshotView)
                            oldBitmap.recycle()
                        }
                    })
                }
                reveal.start()
            } catch (_: Exception) {
                rootFrame.removeView(snapshotView)
                oldBitmap.recycle()
            }
        }
    }

    private fun updateInPlaceDownloadProgress(state: DownloadProgressState) {
        val app = StoreCatalog.APPS.firstOrNull { it.id == state.appId } ?: return
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val icon = resolveRealIcon(app, installedPkg)
        activeRingsByApp[state.appId]?.forEach { (ring, darkRing) ->
            ring.bind(icon, state, darkRing)
        }
        val text = "${state.percent}% · ${StoreCatalog.formatBytes(state.downloadedBytes)} / ${StoreCatalog.formatBytes(state.totalBytes)}"
        activeStatusTextByApp[state.appId]?.forEach { tv ->
            tv.text = text
        }
        activeHeroBtnByApp[state.appId]?.let { btn ->
            btn.text = "${state.percent}%"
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
            val live = StoreCatalog.getCached(app.id)
            ApkInstaller.isUpdateAvailable(this, app.id, ver, live?.versionTag, live?.apkDownloadUrl)
        }
    }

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

    private fun vectorIcon(resId: Int, sizeDp: Int, tint: Int): ImageView {
        return ImageView(this).apply {
            setImageResource(resId)
            setColorFilter(tint)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }
    }

    private fun attachPressSpring(view: View, scaleDown: Float = 0.965f) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(scaleDown)
                        .scaleY(scaleDown)
                        .setDuration(85L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(OvershootInterpolator(1.6f))
                        .start()
                }
            }
            false
        }
    }

    private fun animateCardEnter(view: View, index: Int) {
        val delay = (index.coerceAtMost(10) * 32L)
        view.alpha = 0f
        view.translationY = dp(16).toFloat()
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delay)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator(1.4f))
            .start()
    }

    private fun popBounce(view: View) {
        view.animate().cancel()
        view.scaleX = 0.82f
        view.scaleY = 0.82f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(280L)
            .setInterpolator(OvershootInterpolator(2.2f))
            .start()
    }

    private fun buildShell(animateContent: Boolean = true, restoreScrollY: Int = 0) {
        window.statusBarColor = cBg()
        window.navigationBarColor = cBg()
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (isDark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(cBg())
        }

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg())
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
                popBounce(this)
                primaryTab = "apps"
                subTab = "For you"
                clearSearch()
                renderSubTabs()
                renderBottomNav(animatePill = true)
                renderContent(animate = true)
            }
        }
        topBar.addView(logoView)

        val searchPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(cElevated(), 24)
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
        }
        searchPill.addView(vectorIcon(R.drawable.ic_search, 19, cSubText()).apply {
            layoutParams = LinearLayout.LayoutParams(dp(19), dp(19)).apply { marginEnd = dp(8) }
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
                    renderContent(animate = false)
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchPill.addView(searchEditText)
        clearSearchBtn = vectorIcon(R.drawable.ic_close, 18, cSubText()).apply {
            visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            setOnClickListener { clearSearch() }
        }
        searchPill.addView(clearSearchBtn)
        topBar.addView(searchPill)

        val bellWrap = FrameLayout(this).apply {
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                marginStart = dp(4)
            }
            setOnClickListener {
                popBounce(this)
                primaryTab = "manage"
                subTab = "Updates"
                clearSearch()
                renderSubTabs()
                renderBottomNav(animatePill = true)
                renderContent(animate = true)
            }
        }
        bellWrap.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_bell)
            setColorFilter(cSubText())
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)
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

        // Direct Dark / Light Theme Toggle Button (replaces M avatar — circular reveal transition on tap!)
        val themeBtnWrap = FrameLayout(this).apply {
            background = rippleRounded(cElevated(), 18, cBorder())
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginStart = dp(4)
            }
            setOnClickListener { toggleThemeAnimated(this) }
        }
        themeToggleIcon = ImageView(this).apply {
            setImageResource(if (isDark) R.drawable.ic_sun else R.drawable.ic_moon)
            setColorFilter(if (isDark) 0xFFFDE68A.toInt() else cText())
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER)
        }
        themeBtnWrap.addView(themeToggleIcon)
        attachPressSpring(themeBtnWrap, 0.90f)
        topBar.addView(themeBtnWrap)
        rootContainer.addView(topBar)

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

        // Main Scrollable Store Content wrapped in native Pull-Down-to-Refresh
        mainScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(20))
        }
        mainScroll.addView(contentContainer)

        pullToRefresh = PullToRefreshLayout(
            context = this,
            scrollView = mainScroll,
            cardColor = cCard(),
            borderColor = cBorder(),
            accentColor = cPlayGreen()
        ).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            onRefresh = {
                refreshAllReleases(force = true) {
                    pullToRefresh.setRefreshing(false)
                    Toast.makeText(this@MainActivity, "Releases refreshed", Toast.LENGTH_SHORT).show()
                }
            }
        }
        rootContainer.addView(pullToRefresh)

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
        rootFrame.addView(rootContainer)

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

        val detailTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(cBg())
        }
        val backBtn = FrameLayout(this).apply {
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { closeDetail() }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_back)
                setColorFilter(cText())
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
        }
        attachPressSpring(backBtn, 0.90f)
        detailTopBar.addView(backBtn)

        detailTopBar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        detailWishlistBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_bookmark_outline)
            setColorFilter(cSubText())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = rippleRounded(Color.TRANSPARENT, 20)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener {
                activeDetailApp?.let { toggleWishlist(it) }
            }
        }
        detailTopBar.addView(detailWishlistBtn)

        val shareBtn = FrameLayout(this).apply {
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener {
                popBounce(this)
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
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_share)
                setColorFilter(cSubText())
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            })
        }
        attachPressSpring(shareBtn, 0.90f)
        detailTopBar.addView(shareBtn)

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
        rootFrame.addView(detailOverlay)

        setContentView(rootFrame)
        updateRealUpdateBadges()
        renderSubTabs()
        renderBottomNav(animatePill = false)
        renderContent(animate = animateContent)
        if (restoreScrollY > 0) {
            mainScroll.post { mainScroll.scrollTo(0, restoreScrollY) }
        }
        activeDetailApp?.let {
            detailOverlay.visibility = View.VISIBLE
            updateDetailWishlistIcon(it, animate = false)
            renderDetailOverlay(it)
        }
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
        renderBottomNav(animatePill = false)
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
                    if (subTab != label) {
                        subTab = label
                        renderSubTabs()
                        mainScroll.scrollTo(0, 0)
                        renderContent(animate = true)
                    }
                }
            }
            tabWrap.addView(TextView(this).apply {
                text = label
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) cPlayGreen() else cSubText())
                setPadding(0, 0, 0, dp(7))
            })
            val indicator = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
                background = if (active) roundedBg(cPlayGreen(), 3) else null
            }
            if (active) {
                indicator.scaleX = 0.25f
                indicator.animate().scaleX(1f).setDuration(220L).setInterpolator(DecelerateInterpolator()).start()
            }
            tabWrap.addView(indicator)
            subTabsContainer.addView(tabWrap)
        }
    }

    private fun renderBottomNav(animatePill: Boolean) {
        bottomNavContainer.removeAllViews()
        val realUpdates = getRealUpdatesList().size

        val items = listOf(
            Triple("games", "Games", R.drawable.ic_nav_games),
            Triple("apps", "Apps", R.drawable.ic_nav_apps),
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
                        marginEnd = dp(6)
                    }
                })
            }
            col.addView(pillFrame)

            // Fixed: explicit WRAP_CONTENT + CENTER gravity so labels sit dead-center beneath each icon
            col.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) cText() else cSubText())
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            })
            bottomNavContainer.addView(col)
        }
    }

    private fun renderContent(animate: Boolean = false) {
        activeRingsByApp.clear()
        activeStatusTextByApp.clear()
        activeHeroBtnByApp.clear()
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
                matches.forEachIndexed { idx, app ->
                    val card = buildAppRowCard(app)
                    if (animate) animateCardEnter(card, idx)
                    contentContainer.addView(card)
                }
            }
            return
        }

        if (primaryTab == "manage") {
            renderManageView(animate)
            return
        }

        if (subTab == "Top charts") {
            renderTopChartsView(animate)
            return
        }

        if (subTab != "For you") {
            val list = StoreCatalog.APPS.filter { it.tab == primaryTab && it.category == subTab }
            contentContainer.addView(sectionHeader(subTab, "Native Xcluice builds for Android 8.0+"))
            if (list.isEmpty()) {
                contentContainer.addView(emptyStateCard("No apps in $subTab", "Check another category tab above."))
            } else {
                list.forEachIndexed { idx, app ->
                    val card = buildAppRowCard(app)
                    if (animate) animateCardEnter(card, idx)
                    contentContainer.addView(card)
                }
            }
            return
        }

        renderForYouView(animate)
    }

    private fun renderForYouView(animate: Boolean) {
        var animIdx = 0

        val featured = StoreCatalog.APPS.filter { it.featured && (primaryTab != "games" || it.tab == "games") }
        contentContainer.addView(sectionHeader(
            if (primaryTab == "games") "Featured Xcluice Games" else "Spotlight Releases",
            "Swipe"
        ))
        val heroScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(18))
        }
        val heroRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        featured.forEach { app ->
            val card = buildSpotlightHeroCard(app)
            if (animate) animateCardEnter(card, animIdx++)
            heroRow.addView(card)
        }
        heroScroll.addView(heroRow)
        contentContainer.addView(heroScroll)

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
            renderContent(animate = true)
        })

        val shelfScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(18))
        }
        val shelfRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        shelfApps.forEach { app ->
            val item = buildSquircleShelfItem(app)
            if (animate) animateCardEnter(item, animIdx++)
            shelfRow.addView(item)
        }
        shelfScroll.addView(shelfRow)
        contentContainer.addView(shelfScroll)

        if (primaryTab == "apps") {
            val gamesList = StoreCatalog.APPS.filter { it.tab == "games" }
            contentContainer.addView(sectionHeader("Xcluice Games", "Tap any game for screenshots, What's New & direct install"))
            gamesList.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }

            contentContainer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(8)) })
            contentContainer.addView(sectionHeader("All Android Apps (${StoreCatalog.APPS.size})", "Every signed APK built by Xcluice till today"))
            StoreCatalog.APPS.forEach { app ->
                val row = buildAppRowCard(app)
                contentContainer.addView(row)
            }
        } else {
            val utilsList = StoreCatalog.APPS.filter { it.tab == "apps" }.take(8)
            contentContainer.addView(sectionHeader("Essential Xcluice Utilities", "Tap any app for screenshots, What's New & direct install"))
            utilsList.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }
        }
    }

    private fun registerRing(appId: String, ring: PlayRingIconView, darkRing: Boolean) {
        activeRingsByApp.getOrPut(appId) { ArrayList() }.add(ring to darkRing)
    }

    private fun registerStatusText(appId: String, tv: TextView) {
        activeStatusTextByApp.getOrPut(appId) { ArrayList() }.add(tv)
    }

    private fun buildSpotlightHeroCard(app: StoreApp): View {
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(this, app.id, installedVer, live?.versionTag, live?.apkDownloadUrl)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientBg(app.featuredColors, 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(dp(296), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(12)
            }
            setOnClickListener { openDetail(app) }
        }
        attachPressSpring(card, 0.97f)

        val badgeText = if (live != null && live.versionTag != "Pending" && live.versionTag != "Offline" && live.versionTag != "Unavailable") {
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

        card.addView(TextView(this).apply {
            text = app.featuredHeadline
            setTextColor(Color.WHITE)
            textSize = 17.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
        })

        card.addView(TextView(this).apply {
            text = app.summary
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 12f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, dp(12))
        })

        card.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                bottomMargin = dp(10)
            }
            setBackgroundColor(0x28FFFFFF)
        })

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val ring = PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) }
            bind(resolveRealIcon(app, installedPkg), dlState, true)
        }
        registerRing(app.id, ring, true)
        bottomRow.addView(ring)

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
        attachPressSpring(btn, 0.93f)
        when (dlState.phase) {
            DownloadPhase.DOWNLOADING, DownloadPhase.PENDING -> {
                btn.text = if (dlState.phase == DownloadPhase.PENDING) "..." else "${dlState.percent}%"
                btn.setTextColor(Color.WHITE)
                btn.background = rippleRounded(0x33FFFFFF, 18, 0x55FFFFFF)
                btn.setOnClickListener { DownloadManagerEngine.pause(app.id) }
                activeHeroBtnByApp[app.id] = btn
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
                live?.apkDownloadUrl != null -> {
                    btn.text = "Install"
                    btn.setTextColor(0xFF0F172A.toInt())
                    btn.background = rippleRounded(Color.WHITE, 18)
                    btn.setOnClickListener { triggerDownloadAndInstall(app) }
                }
                else -> {
                    btn.text = "Get APK"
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
        attachPressSpring(item, 0.94f)

        val ring = PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(90), dp(90)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(7)
            }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        }
        registerRing(app.id, ring, isDark)
        item.addView(ring)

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
        val sizeStr = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else (live?.versionTag ?: app.category)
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

    private fun renderTopChartsView(animate: Boolean) {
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
            "All" -> if (primaryTab == "games") StoreCatalog.APPS.filter { it.tab == "games" } + StoreCatalog.APPS.filter { it.tab != "games" } else StoreCatalog.APPS
            "Games" -> StoreCatalog.APPS.filter { it.tab == "games" }
            else -> StoreCatalog.APPS.filter { it.category == chartFilter }
        }

        list.forEachIndexed { idx, app ->
            val row = buildChartRankRow(idx + 1, app)
            if (animate) animateCardEnter(row, idx)
            contentContainer.addView(row)
        }
    }

    private fun buildChartRankRow(rank: Int, app: StoreApp): View {
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(this, app.id, installedVer, live?.versionTag, live?.apkDownloadUrl)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleRounded(Color.TRANSPARENT, 12)
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnClickListener { openDetail(app) }
        }
        attachPressSpring(row, 0.98f)
        row.addView(TextView(this).apply {
            text = rank.toString()
            setTextColor(cSubText())
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
        })
        val ring = PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginEnd = dp(12) }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        }
        registerRing(app.id, ring, isDark)
        row.addView(ring)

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
        val statusTv = TextView(this).apply {
            text = if (dlState.phase == DownloadPhase.DOWNLOADING) {
                "${dlState.percent}% · ${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}"
            } else {
                "${live?.versionTag ?: "Release"} • $sizeStr"
            }
            setTextColor(cMuted())
            textSize = 11.5f
        }
        registerStatusText(app.id, statusTv)
        col.addView(statusTv)
        row.addView(col)
        row.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = true))
        return row
    }

    private fun renderManageView(animate: Boolean) {
        val updates = getRealUpdatesList()
        val installed = StoreCatalog.APPS.filter { ApkInstaller.resolveInstalledPackage(this, it) != null }
        val wishListApps = StoreCatalog.APPS.filter { wishlist.contains(it.id) }

        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(cSurface(), 16, cBorder())
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            }
        }
        val shieldCircle = FrameLayout(this).apply {
            background = roundedBg(cPlayTonal(), 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_shield_check)
                setColorFilter(cPlayGreen())
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
        }
        banner.addView(shieldCircle)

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
            text = "${installed.size} installed on device · Verified signed APKs"
            setTextColor(cSubText())
            textSize = 12f
        })
        banner.addView(bannerText)

        if (subTab == "Updates" && updates.isNotEmpty()) {
            val updateAllBtn = TextView(this).apply {
                text = "Update all"
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = rippleRounded(cPlayGreen(), 18)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { updates.forEach { triggerDownloadAndInstall(it) } }
            }
            attachPressSpring(updateAllBtn, 0.93f)
            banner.addView(updateAllBtn)
        }
        if (animate) animateCardEnter(banner, 0)
        contentContainer.addView(banner)

        when (subTab) {
            "Updates" -> {
                if (updates.isEmpty()) {
                    val empty = emptyStateCard("All apps are up to date", "Every installed Xcluice app matches its latest release.")
                    if (animate) animateCardEnter(empty, 1)
                    contentContainer.addView(empty)
                } else {
                    updates.forEachIndexed { idx, app ->
                        val card = buildUpdateCard(app)
                        if (animate) animateCardEnter(card, idx + 1)
                        contentContainer.addView(card)
                    }
                }
            }
            "Installed" -> {
                if (installed.isEmpty()) {
                    val empty = emptyStateCard("No Xcluice apps installed", "Install any Xcluice app from the Games or Apps tabs.")
                    if (animate) animateCardEnter(empty, 1)
                    contentContainer.addView(empty)
                } else {
                    installed.forEachIndexed { idx, app ->
                        val row = buildAppRowCard(app)
                        if (animate) animateCardEnter(row, idx + 1)
                        contentContainer.addView(row)
                    }
                }
            }
            "Wishlist" -> {
                if (wishListApps.isEmpty()) {
                    val empty = emptyStateCard("Your wishlist is empty", "Tap the bookmark icon on any app page to save it here.")
                    if (animate) animateCardEnter(empty, 1)
                    contentContainer.addView(empty)
                } else {
                    wishListApps.forEachIndexed { idx, app ->
                        val row = buildAppRowCard(app)
                        if (animate) animateCardEnter(row, idx + 1)
                        contentContainer.addView(row)
                    }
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
        attachPressSpring(wrap, 0.98f)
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
        val updateAvail = ApkInstaller.isUpdateAvailable(this, app.id, installedVer, live?.versionTag, live?.apkDownloadUrl)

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
        if (!embedded) attachPressSpring(card, 0.98f)

        val ring = PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(12) }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        }
        registerRing(app.id, ring, isDark)
        card.addView(ring)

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
                val verLabel = live?.versionTag ?: "Release"
                val sizeLabel = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else "Android 8.0+"
                if (installedVer != null && updateAvail) "Update $installedVer → $verLabel"
                else if (installedVer != null) "Installed ($installedVer) • $sizeLabel"
                else if (!app.isPublicRelease) "$verLabel • GitHub Release"
                else "$sizeLabel • $verLabel"
            }
        }
        val statusTv = TextView(this).apply {
            text = statusLine
            setTextColor(if (dlState.phase == DownloadPhase.ERROR) 0xFFDC2626.toInt() else cMuted())
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        registerStatusText(app.id, statusTv)
        infoCol.addView(statusTv)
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
        attachPressSpring(btn, 0.93f)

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
                !app.isPublicRelease -> {
                    btn.text = "Get APK"
                    btn.setTextColor(Color.WHITE)
                    btn.background = rippleRounded(cPlayGreen(), 20)
                    btn.setOnClickListener { triggerDownloadAndInstall(app) }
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
        if (!app.isPublicRelease) {
            val url = StoreCatalog.getCached(app.id)?.releasePageUrl
                ?: "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            return
        }
        val live = StoreCatalog.getCached(app.id)
        val apkUrl = live?.apkDownloadUrl
        if (apkUrl.isNullOrBlank()) {
            Toast.makeText(this, "Checking latest release for ${app.name}...", Toast.LENGTH_SHORT).show()
            StoreCatalog.fetchReleaseAsync(app, forceRefresh = true) { fresh ->
                mainHandler.post {
                    if (!fresh.apkDownloadUrl.isNullOrBlank()) {
                        triggerDownloadAndInstall(app)
                    } else {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fresh.releasePageUrl)))
                    }
                }
            }
            return
        }

        if (!ApkInstaller.canInstallPackages(this)) {
            Toast.makeText(this, "Allow 'Install unknown apps' for Xcluice Play", Toast.LENGTH_LONG).show()
            ApkInstaller.openInstallPermissionSettings(this)
            return
        }

        val targetTag = live.versionTag
        DownloadManagerEngine.startOrResume(
            context = this,
            appId = app.id,
            downloadUrl = apkUrl
        ) { apkFile ->
            val res = ApkInstaller.installApkInApp(this, app.id, apkFile, targetTag)
            if (res.isFailure) {
                mainHandler.post {
                    Toast.makeText(this, "Install error: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openDetail(app: StoreApp) {
        activeDetailApp = app
        updateDetailWishlistIcon(app, animate = false)
        renderDetailOverlay(app)
        detailOverlay.animate().cancel()
        detailOverlay.visibility = View.VISIBLE
        detailOverlay.translationY = dp(42).toFloat()
        detailOverlay.scaleX = 0.965f
        detailOverlay.scaleY = 0.965f
        detailOverlay.alpha = 0f
        detailOverlay.animate()
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()

        StoreCatalog.fetchReleaseAsync(app, forceRefresh = true) {
            mainHandler.post {
                if (activeDetailApp?.id == app.id) renderDetailOverlay(app)
            }
        }
    }

    private fun closeDetail() {
        activeDetailApp = null
        detailOverlay.animate().cancel()
        detailOverlay.animate()
            .translationY(dp(36).toFloat())
            .alpha(0f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                detailOverlay.visibility = View.GONE
                detailOverlay.translationY = 0f
                detailOverlay.alpha = 1f
            }
            .start()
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
        updateDetailWishlistIcon(app, animate = true)
        if (primaryTab == "manage" && subTab == "Wishlist") renderContent(animate = false)
    }

    private fun updateDetailWishlistIcon(app: StoreApp, animate: Boolean) {
        val saved = wishlist.contains(app.id)
        detailWishlistBtn.setImageResource(if (saved) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark_outline)
        detailWishlistBtn.setColorFilter(if (saved) cPlayGreen() else cSubText())
        if (animate) popBounce(detailWishlistBtn)
    }

    private fun renderDetailOverlay(app: StoreApp) {
        detailBody.removeAllViews()
        val dlState = DownloadManagerEngine.getState(app.id)
        val live = StoreCatalog.getCached(app.id)
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val installedVer = installedPkg?.let { ApkInstaller.getInstalledVersionName(this, it) }
        val updateAvail = ApkInstaller.isUpdateAvailable(this, app.id, installedVer, live?.versionTag, live?.apkDownloadUrl)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(18))
        }
        val ring = PlayRingIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(74), dp(74)).apply { marginEnd = dp(16) }
            bind(resolveRealIcon(app, installedPkg), dlState, isDark)
        }
        registerRing(app.id, ring, isDark)
        header.addView(ring)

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
            text = "Signed APK • GitHub Releases"
            setTextColor(cSubText())
            textSize = 12f
        })
        header.addView(titleCol)
        detailBody.addView(header)

        val metricsStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(cSurface(), 16)
            setPadding(dp(8), dp(12), dp(8), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            }
        }
        val sizeStr = if (live != null && live.apkSizeBytes > 0L) StoreCatalog.formatBytes(live.apkSizeBytes) else "—"
        metricsStrip.addView(metricCell(live?.versionTag ?: "—", "Release"))
        metricsStrip.addView(verticalDivider())
        metricsStrip.addView(metricCell(sizeStr, "Download size"))
        metricsStrip.addView(verticalDivider())
        metricsStrip.addView(metricCell("Android 8.0+", "Compatibility"))
        detailBody.addView(metricsStrip)

        if (dlState.phase != DownloadPhase.IDLE) {
            val teleTv = TextView(this).apply {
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
            }
            registerStatusText(app.id, teleTv)
            detailBody.addView(teleTv)
        }

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(20))
        }
        if (dlState.phase == DownloadPhase.DOWNLOADING || dlState.phase == DownloadPhase.PAUSED || dlState.phase == DownloadPhase.PENDING) {
            actionsRow.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = false).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val cancelBtn = TextView(this).apply {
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
            }
            attachPressSpring(cancelBtn, 0.94f)
            actionsRow.addView(cancelBtn)
        } else if (installedPkg != null) {
            val uninstallBtn = TextView(this).apply {
                text = "Uninstall"
                setTextColor(cPlayGreen())
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = rippleRounded(cBg(), 22, cBorder())
                setPadding(dp(16), dp(11), dp(16), dp(11))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) }
                setOnClickListener { ApkInstaller.uninstallApp(this@MainActivity, installedPkg) }
            }
            attachPressSpring(uninstallBtn, 0.94f)
            actionsRow.addView(uninstallBtn)
            actionsRow.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = false).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        } else {
            actionsRow.addView(buildActionButton(app, dlState, live, installedPkg, updateAvail, compact = false).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        }
        detailBody.addView(actionsRow)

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
                ScreenshotLoader.load(url, iv)
                shotRow.addView(iv)
            }
            shotScroll.addView(shotRow)
            detailBody.addView(shotScroll)
        }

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
            text = live?.versionTag ?: "Latest"
            setTextColor(cPlayTonalText())
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(cPlayTonal(), 12)
            setPadding(dp(10), dp(3), dp(10), dp(3))
        })
        whatsNewCard.addView(wnHeader)
        whatsNewCard.addView(TextView(this).apply {
            text = live?.whatsNew ?: "Signed release build published on GitHub Releases."
            setTextColor(cSubText())
            textSize = 13f
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        detailBody.addView(whatsNewCard)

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
            setPadding(0, 0, 0, dp(10))
        })

        val verifiedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        verifiedRow.addView(vectorIcon(R.drawable.ic_check_circle, 16, cPlayGreen()).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) }
        })
        verifiedRow.addView(TextView(this).apply {
            text = "Signed release build with seamless in-app updates"
            setTextColor(cSubText())
            textSize = 12.5f
        })
        integrityCard.addView(verifiedRow)

        val ghLink = live?.releasePageUrl ?: "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
        val linkRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleRounded(Color.TRANSPARENT, 8)
            setPadding(0, dp(4), 0, dp(4))
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ghLink))) }
        }
        linkRow.addView(vectorIcon(R.drawable.ic_open_external, 16, cPlayGreen()).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) }
        })
        linkRow.addView(TextView(this).apply {
            text = "View release page on GitHub"
            setTextColor(cPlayGreen())
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        integrityCard.addView(linkRow)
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
        if (subtitle.isNotEmpty() && subtitle != "Swipe") {
            left.addView(TextView(this).apply {
                text = subtitle
                setTextColor(cSubText())
                textSize = 12f
            })
        }
        wrap.addView(left)
        if (subtitle == "Swipe") {
            val swipeWrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            swipeWrap.addView(TextView(this).apply {
                text = "Swipe"
                setTextColor(cSubText())
                textSize = 12f
                setPadding(0, 0, dp(4), 0)
            })
            swipeWrap.addView(vectorIcon(R.drawable.ic_arrow_forward, 15, cSubText()))
            wrap.addView(swipeWrap)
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
        val arrowBtn = FrameLayout(this).apply {
            background = rippleRounded(Color.TRANSPARENT, 18)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { onArrow() }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_arrow_forward)
                setColorFilter(cSubText())
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            })
        }
        attachPressSpring(arrowBtn, 0.90f)
        wrap.addView(arrowBtn)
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
}
