package com.xcluice.play

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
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
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.hypot

class MainActivity : Activity() {

    companion object {
        private const val REQ_PICK_DEV_LOGO = 4001
        private const val REQ_PICK_APP_APK = 4002
        private const val REQ_PICK_APP_ICON = 4003
        private const val REQ_PICK_APP_SHOTS = 4004
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("xcluice_play_prefs", MODE_PRIVATE) }

    private var primaryTab = "apps"
    private var subTab = "For you"
    private var chartFilter = "All"
    private var searchQuery = ""
    private var isDark = false

    // Developer Account & Upload Publisher state
    private var devAuthMode = "register" // "register" | "login"
    private var devAuthBusy = false
    private var pendingDevLogoBitmap: Bitmap? = null
    private var devAuthUsername = ""
    private var devAuthPassword = ""
    private var devAuthCompany = ""

    private var editProfileCompany = ""
    private var editProfileLogoBitmap: Bitmap? = null
    private var editProfileBusy = false

    private var uploadSheetOpen = false
    private var uploadBusy = false
    private var uploadStatusText = ""
    private var uploadSourceMode = "apk" // "apk" | "link"
    private var uploadEditAppId: String? = null
    private var uploadUpdateMode = false
    private var uploadPreviousVersion = ""
    private var uploadName = ""
    private var uploadPackage = ""
    private var uploadVersion = "v1.0.0"
    private var uploadTab = "apps"
    private var uploadCategory = "Tools"
    private var uploadSummary = ""
    private var uploadWhatsNew = ""
    private var uploadExternalLink = ""
    private var uploadStagedApk: File? = null
    private var uploadApkSizeBytes = 0L
    private var uploadIconBitmap: Bitmap? = null
    private var uploadExistingIconUrl = ""
    private val uploadShotUris = ArrayList<Uri>()
    private val uploadExistingShotUrls = ArrayList<String>()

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
    private lateinit var uploadOverlay: FrameLayout
    private lateinit var uploadBody: LinearLayout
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
        if (savedInstanceState == null) Motion.intro(rootFrame) { renderContent(animate = true) }
        DownloadManagerEngine.addListener(downloadListener)
        InstallResultReceiver.onInstallEvent = { _, success, _ ->
            mainHandler.post {
                if (success) Motion.burst(rootFrame)
                updateRealUpdateBadges()
                renderContent(animate = false)
                activeDetailApp?.let { renderDetailOverlay(it) }
            }
        }

        // Load live developer-published apps from our custom backend server
        DeveloperServerClient.fetchCommunityCatalog { ok ->
            if (ok) {
                updateRealUpdateBadges()
                renderContent(animate = false)
            }
        }

        SelfUpdater.checkForSelfUpdate(this)
        handleDeepLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    /** Opens the app page for links like xcluice.vercel.app/app/<id> or xcluice.com/io/<name>. */
    private fun handleDeepLink(intent: Intent?, retried: Boolean = false) {
        val uri = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW) return
        val key = uri.pathSegments.lastOrNull()?.lowercase()?.trim().orEmpty()
        val isRoot = uri.pathSegments.isEmpty() || key in setOf("app", "apps", "io", "play", "store", "games")
        if (isRoot) {
            if (key == "games") {
                primaryTab = "games"
                subTab = "For you"
                renderSubTabs()
                renderBottomNav(animatePill = true)
                renderContent(animate = true)
            }
            return
        }
        fun norm(v: String) = v.lowercase().replace(Regex("[^a-z0-9.]"), "")
        val wanted = norm(key)
        val match = StoreCatalog.allApps().firstOrNull { a ->
            norm(a.id) == wanted || norm(a.name) == wanted || norm(a.repoName) == wanted ||
                a.candidatePackages.any { norm(it) == wanted }
        }
        if (match != null) {
            intent.data = null
            mainHandler.post { openDetail(match) }
        } else if (!retried) {
            // Community apps load from the server, so wait for them once before giving up.
            DeveloperServerClient.fetchCommunityCatalog {
                mainHandler.post {
                    updateRealUpdateBadges()
                    renderContent(animate = false)
                    handleDeepLink(intent, retried = true)
                }
            }
        } else {
            intent.data = null
            Toast.makeText(this, "That app isn't on Xcluice Play yet", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStart() {
        super.onStart()
        PendingInstalls.appInForeground = true
    }

    override fun onStop() {
        PendingInstalls.appInForeground = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // Open any installer screen that was blocked while we were in the background and clear stuck installs
        PendingInstalls.resume(this)
        updateRealUpdateBadges()
        renderContent(animate = false)
        activeDetailApp?.let { renderDetailOverlay(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        DownloadManagerEngine.removeListener(downloadListener)
    }

    override fun onBackPressed() {
        if (uploadSheetOpen) {
            if (!uploadBusy) closeUploadSheet()
            return
        }
        if (detailOverlay.visibility == View.VISIBLE) {
            closeDetail()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return

        when (requestCode) {
            REQ_PICK_DEV_LOGO -> {
                val uri = data.data ?: return
                val bmp = DeveloperServerClient.decodeScaledBitmap(this, uri, 360)
                if (bmp != null) {
                    if (DeveloperServerClient.getCurrentDeveloper(this) != null && subTab == "Edit Profile") {
                        editProfileLogoBitmap = bmp
                    } else {
                        pendingDevLogoBitmap = bmp
                    }
                    renderContent(animate = false)
                }
            }
            REQ_PICK_APP_APK -> {
                val uri = data.data ?: return
                uploadStatusText = "Reading APK package info..."
                renderUploadOverlay()
                DeveloperServerClient.parsePickedApk(this, uri) { res ->
                    res.onSuccess { meta ->
                        uploadStagedApk = meta.stagedFile
                        uploadApkSizeBytes = meta.fileSizeBytes
                        if (uploadName.isBlank()) uploadName = meta.appName
                        if (meta.packageName.isNotBlank()) uploadPackage = meta.packageName
                        if (meta.versionName.isNotBlank()) uploadVersion = meta.versionName
                        if (meta.iconBitmap != null && uploadIconBitmap == null) {
                            uploadIconBitmap = meta.iconBitmap
                        }
                        uploadStatusText = ""
                        Toast.makeText(this, "Loaded ${meta.appName} (${StoreCatalog.formatBytes(meta.fileSizeBytes)})", Toast.LENGTH_SHORT).show()
                        renderUploadOverlay()
                    }.onFailure { err ->
                        uploadStatusText = ""
                        Toast.makeText(this, err.message ?: "Could not read APK", Toast.LENGTH_LONG).show()
                        renderUploadOverlay()
                    }
                }
            }
            REQ_PICK_APP_ICON -> {
                val uri = data.data ?: return
                val bmp = DeveloperServerClient.decodeScaledBitmap(this, uri, 256)
                if (bmp != null) {
                    uploadIconBitmap = bmp
                    renderUploadOverlay()
                }
            }
            REQ_PICK_APP_SHOTS -> {
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        if (uploadShotUris.size >= 4) break
                        clip.getItemAt(i).uri?.let { uploadShotUris.add(it) }
                    }
                } else {
                    data.data?.let { if (uploadShotUris.size < 4) uploadShotUris.add(it) }
                }
                renderUploadOverlay()
            }
        }
    }

    private fun saveWishlist() {
        prefs.edit().putStringSet("wishlist_ids", HashSet(wishlist)).apply()
    }

    private fun refreshAllReleases(force: Boolean, onAllFinished: (() -> Unit)? = null) {
        if (force) {
            StoreCatalog.syncManifestAsync(userInitiated = true) {
                mainHandler.post {
                    updateRealUpdateBadges()
                    renderContent(animate = false)
                }
            }
        }
        DeveloperServerClient.fetchCommunityCatalog {
            mainHandler.post {
                updateRealUpdateBadges()
                renderContent(animate = false)
            }
        }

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

        mainHandler.postDelayed({ finishOnce() }, 5500L)

        publicApps.forEach { app ->
            StoreCatalog.fetchReleaseAsync(app, forceRefresh = force, userInitiated = force) {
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

        val snapshotView = ImageView(this).apply {
            setImageBitmap(oldBitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(snapshotView, 0)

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
        val app = StoreCatalog.allApps().firstOrNull { it.id == state.appId } ?: return
        val installedPkg = ApkInstaller.resolveInstalledPackage(this, app)
        val icon = resolveRealIcon(app, installedPkg)
        activeRingsByApp[state.appId]?.forEach { (ring, darkRing) ->
            ring.bind(icon, state, darkRing)
        }
        val text = if (state.isSmartUpdate && state.savedPercent > 0) {
            "Smart Update · ${state.percent}% · ${StoreCatalog.formatBytes(state.downloadedBytes)} / ${StoreCatalog.formatBytes(state.totalBytes)} (saved ${state.savedPercent}%)"
        } else {
            "${state.percent}% · ${StoreCatalog.formatBytes(state.downloadedBytes)} / ${StoreCatalog.formatBytes(state.totalBytes)}"
        }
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
        if (!app.remoteIconUrl.isNullOrBlank()) {
            val cached = ScreenshotLoader.getCached(app.remoteIconUrl)
            if (cached != null) return BitmapDrawable(resources, cached)
            ScreenshotLoader.loadBitmap(app.remoteIconUrl) { bmp ->
                val dr = BitmapDrawable(resources, bmp)
                val st = DownloadManagerEngine.getState(app.id)
                activeRingsByApp[app.id]?.forEach { (ring, darkRing) ->
                    ring.bind(dr, st, darkRing)
                }
            }
        }
        return try {
            resources.getDrawable(app.iconRes, theme)
        } catch (_: Exception) {
            null
        }
    }

    private fun getRealUpdatesList(): List<StoreApp> {
        return StoreCatalog.allApps().filter { app ->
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

    private fun animateCardEnter(view: View, index: Int) = Motion.enter(view, index)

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
                    Toast.makeText(this@MainActivity, "Store & releases refreshed", Toast.LENGTH_SHORT).show()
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
            setPadding(dp(6), dp(6), dp(6), dp(8))
        }
        rootContainer.addView(bottomNavContainer)
        rootFrame.addView(rootContainer)

        // Detail Overlay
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
        detailTopBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        detailWishlistBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_bookmark_outline)
            setColorFilter(cSubText())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = rippleRounded(Color.TRANSPARENT, 20)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { activeDetailApp?.let { toggleWishlist(it) } }
        }
        detailTopBar.addView(detailWishlistBtn)

        val shareBtn = FrameLayout(this).apply {
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener {
                popBounce(this)
                activeDetailApp?.let { app ->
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

        // Upload App Publisher Overlay
        uploadOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(cBg())
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val uploadCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val uploadTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(14), dp(6))
            setBackgroundColor(cBg())
        }
        val uploadBackBtn = FrameLayout(this).apply {
            background = rippleRounded(Color.TRANSPARENT, 20)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { if (!uploadBusy) closeUploadSheet() }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_back)
                setColorFilter(cText())
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
        }
        attachPressSpring(uploadBackBtn, 0.90f)
        uploadTopBar.addView(uploadBackBtn)
        uploadTopBar.addView(TextView(this).apply {
            text = "Publish App"
            setTextColor(cText())
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, 0, 0)
        })
        uploadCol.addView(uploadTopBar)
        uploadCol.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(cBorder())
        })
        val uploadScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        uploadBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(32))
        }
        uploadScroll.addView(uploadBody)
        uploadCol.addView(uploadScroll)
        uploadOverlay.addView(uploadCol)
        rootFrame.addView(uploadOverlay)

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
        if (uploadSheetOpen) {
            uploadOverlay.visibility = View.VISIBLE
            renderUploadOverlay()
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

        val dev = DeveloperServerClient.getCurrentDeveloper(this)
        val tabs = when (primaryTab) {
            "games" -> listOf("For you", "Top charts", "Action", "Strategy")
            "me" -> if (dev != null) listOf("Console", "My Apps", "Edit Profile") else listOf("Developer Account")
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
                        if (label == "Edit Profile") {
                            editProfileCompany = DeveloperServerClient.getCurrentDeveloper(this@MainActivity)?.companyName ?: ""
                            editProfileLogoBitmap = null
                        }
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

        class NavTabItem(val id: String, val label: String, val outlineRes: Int, val filledRes: Int)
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
                if (active && animatePill) Motion.jump(this)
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
                setTextColor(if (active) (if (isDark) cNavPillText() else cText()) else cSubText())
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
            val matches = StoreCatalog.allApps().filter {
                it.name.lowercase().contains(q) ||
                    it.developer.lowercase().contains(q) ||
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

        if (primaryTab == "me") {
            renderMeView(animate)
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
            val list = StoreCatalog.allApps().filter { it.tab == primaryTab && it.category == subTab }
            contentContainer.addView(sectionHeader(subTab, "Native builds for Android 8.0+"))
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

    // ==================== ME TAB (DEVELOPER ACCOUNT & APP PUBLISHER) ====================

    private fun renderMeView(animate: Boolean) {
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
    }

    private fun renderDeveloperAuthView(animate: Boolean) {
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientBg(intArrayOf(0xFF16222A.toInt(), 0xFF274046.toInt(), 0xFF01875F.toInt()), 18)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            }
        }
        hero.addView(TextView(this).apply {
            text = "DEVELOPER CONSOLE"
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(0x28FFFFFF, 12)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        })
        hero.addView(TextView(this).apply {
            text = "Publish Your Apps on Xcluice Play"
            setTextColor(Color.WHITE)
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
        })
        hero.addView(TextView(this).apply {
            text = "Create your developer account, set your company name & logo, and upload signed APKs or GitHub releases live to every user."
            setTextColor(0xD8FFFFFF.toInt())
            textSize = 12.5f
            setPadding(0, dp(5), 0, 0)
        })
        if (animate) animateCardEnter(hero, 0)
        contentContainer.addView(hero)

        // Mode toggle: Create Account | Sign In
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(cElevated(), 14)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        listOf("register" to "Create Account", "login" to "Sign In").forEach { (mode, label) ->
            val active = devAuthMode == mode
            val tabBtn = TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (active) cText() else cSubText())
                background = if (active) roundedBg(cCard(), 11, cBorder()) else null
                setPadding(dp(10), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (devAuthMode != mode && !devAuthBusy) {
                        devAuthMode = mode
                        renderContent(animate = false)
                    }
                }
            }
            toggleRow.addView(tabBtn)
        }
        contentContainer.addView(toggleRow)

        val formCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cCard(), 16, cBorder())
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        if (devAuthMode == "register") {
            // Company Logo Picker
            val logoRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(14))
            }
            val logoPreview = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = roundedBg(cElevated(), 30, cBorder())
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(14) }
                if (pendingDevLogoBitmap != null) {
                    setImageBitmap(pendingDevLogoBitmap)
                } else {
                    setImageResource(R.drawable.ic_nav_me)
                    setColorFilter(cSubText())
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                }
                setOnClickListener { pickImage(REQ_PICK_DEV_LOGO) }
            }
            logoRow.addView(logoPreview)

            val logoTextCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            logoTextCol.addView(TextView(this).apply {
                text = "Company / Studio Logo"
                setTextColor(cText())
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            })
            logoTextCol.addView(TextView(this).apply {
                text = if (pendingDevLogoBitmap != null) "Logo selected — tap to change" else "Tap to choose logo from gallery"
                setTextColor(cSubText())
                textSize = 12f
            })
            logoRow.addView(logoTextCol)

            val pickLogoBtn = TextView(this).apply {
                text = "Pick Logo"
                setTextColor(cPlayGreen())
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = rippleRounded(cPlayTonal(), 14)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener { pickImage(REQ_PICK_DEV_LOGO) }
            }
            logoRow.addView(pickLogoBtn)
            formCard.addView(logoRow)

            formCard.addView(fieldLabel("Company / Studio Name"))
            formCard.addView(styledInput("e.g. Xcluice Labs", devAuthCompany) { devAuthCompany = it })
        }

        formCard.addView(fieldLabel("Developer Username or Email"))
        formCard.addView(styledInput("e.g. momin or dev@studio.com", devAuthUsername) { devAuthUsername = it })

        formCard.addView(fieldLabel("Password"))
        formCard.addView(styledInput("At least 6 characters", devAuthPassword, isPassword = true) { devAuthPassword = it })

        val submitBtn = TextView(this).apply {
            text = when {
                devAuthBusy -> "Please wait..."
                devAuthMode == "register" -> "Create Developer Account"
                else -> "Sign In to Console"
            }
            setTextColor(Color.WHITE)
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rippleRounded(if (devAuthBusy) cMuted() else cPlayGreen(), 22)
            setPadding(dp(18), dp(13), dp(18), dp(13))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
            setOnClickListener {
                if (devAuthBusy) return@setOnClickListener
                if (devAuthMode == "register") {
                    if (devAuthCompany.trim().isBlank() || devAuthUsername.trim().isBlank() || devAuthPassword.length < 6) {
                        Toast.makeText(this@MainActivity, "Enter company name, username, and 6+ char password", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    devAuthBusy = true
                    renderContent(animate = false)
                    DeveloperServerClient.register(
                        context = this@MainActivity,
                        username = devAuthUsername,
                        password = devAuthPassword,
                        companyName = devAuthCompany,
                        logoBitmap = pendingDevLogoBitmap
                    ) { res ->
                        devAuthBusy = false
                        res.onSuccess {
                            pendingDevLogoBitmap = null
                            devAuthPassword = ""
                            subTab = "Console"
                            Toast.makeText(this@MainActivity, "Developer account ready!", Toast.LENGTH_SHORT).show()
                            renderSubTabs()
                            renderContent(animate = true)
                        }.onFailure { err ->
                            Toast.makeText(this@MainActivity, err.message ?: "Could not register", Toast.LENGTH_LONG).show()
                            renderContent(animate = false)
                        }
                    }
                } else {
                    if (devAuthUsername.trim().isBlank() || devAuthPassword.isBlank()) {
                        Toast.makeText(this@MainActivity, "Enter your username/email and password", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    devAuthBusy = true
                    renderContent(animate = false)
                    DeveloperServerClient.login(this@MainActivity, devAuthUsername, devAuthPassword) { res ->
                        devAuthBusy = false
                        res.onSuccess {
                            devAuthPassword = ""
                            subTab = "Console"
                            Toast.makeText(this@MainActivity, "Welcome back, ${it.companyName}!", Toast.LENGTH_SHORT).show()
                            renderSubTabs()
                            renderContent(animate = true)
                        }.onFailure { err ->
                            Toast.makeText(this@MainActivity, err.message ?: "Sign in failed", Toast.LENGTH_LONG).show()
                            renderContent(animate = false)
                        }
                    }
                }
            }
        }
        attachPressSpring(submitBtn, 0.96f)
        formCard.addView(submitBtn)
        if (animate) animateCardEnter(formCard, 1)
        contentContainer.addView(formCard)
    }

    private fun renderDeveloperConsoleView(dev: DeveloperAccount, animate: Boolean) {
        val myApps = StoreCatalog.communityApps.filter { it.ownerId == dev.userId }

        // Developer Profile Hero Card (saved Spotlight gradient: Midnight Navy -> Sky Steel)
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientBg(intArrayOf(0xFF0F172A.toInt(), 0xFF1E3A5F.toInt(), 0xFF0284C7.toInt()), 18)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val logoView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundedBg(0x28FFFFFF, 28)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(14) }
            if (dev.logoUrl.isNotBlank()) {
                ScreenshotLoader.load(dev.logoUrl, this)
            } else {
                setImageResource(R.drawable.ic_nav_me)
                setColorFilter(Color.WHITE)
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
        }
        topRow.addView(logoView)

        val devInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        devInfo.addView(TextView(this).apply {
            text = dev.companyName.ifBlank { dev.username }
            setTextColor(Color.WHITE)
            textSize = 18.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        devInfo.addView(TextView(this).apply {
            text = "@${dev.username} · ${myApps.size} published"
            setTextColor(0xD0FFFFFF.toInt())
            textSize = 12f
        })
        topRow.addView(devInfo)

        val logoutBtn = FrameLayout(this).apply {
            background = rippleRounded(0x28FFFFFF, 18)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener {
                DeveloperServerClient.signOut(this@MainActivity)
                Toast.makeText(this@MainActivity, "Signed out", Toast.LENGTH_SHORT).show()
                renderSubTabs()
                renderContent(animate = true)
            }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_logout)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            })
        }
        attachPressSpring(logoutBtn, 0.90f)
        topRow.addView(logoutBtn)
        hero.addView(topRow)

        hero.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(14)
                bottomMargin = dp(12)
            }
            setBackgroundColor(0x28FFFFFF)
        })

        val heroActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val uploadPrimaryBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rippleRounded(Color.WHITE, 20)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
            setOnClickListener { openUploadSheet(null) }
            addView(vectorIcon(R.drawable.ic_upload, 17, 0xFF0F172A.toInt()).apply {
                layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) }
            })
            addView(TextView(this@MainActivity).apply {
                text = "Upload App"
                setTextColor(0xFF0F172A.toInt())
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
            })
        }
        attachPressSpring(uploadPrimaryBtn, 0.94f)
        heroActions.addView(uploadPrimaryBtn)

        val editProfBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rippleRounded(0x28FFFFFF, 20, 0x44FFFFFF)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                editProfileCompany = dev.companyName
                editProfileLogoBitmap = null
                subTab = "Edit Profile"
                renderSubTabs()
                renderContent(animate = true)
            }
            addView(vectorIcon(R.drawable.ic_edit, 16, Color.WHITE).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
            })
            addView(TextView(this@MainActivity).apply {
                text = "Profile"
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
            })
        }
        attachPressSpring(editProfBtn, 0.94f)
        heroActions.addView(editProfBtn)
        hero.addView(heroActions)

        if (animate) animateCardEnter(hero, 0)
        contentContainer.addView(hero)

        renderMyAppsList(dev, animate, standalone = false)
    }

    private fun renderMyAppsList(dev: DeveloperAccount, animate: Boolean, standalone: Boolean) {
        val myApps = StoreCatalog.communityApps.filter { it.ownerId == dev.userId }
        contentContainer.addView(sectionHeader(
            "My Published Apps (${myApps.size})",
            "Live on Xcluice Play for all users"
        ))

        if (standalone) {
            val addBtn = TextView(this).apply {
                text = "+ Upload New App"
                setTextColor(Color.WHITE)
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = rippleRounded(cPlayGreen(), 20)
                setPadding(dp(16), dp(11), dp(16), dp(11))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
                setOnClickListener { openUploadSheet(null) }
            }
            attachPressSpring(addBtn, 0.96f)
            contentContainer.addView(addBtn)
        }

        if (myApps.isEmpty()) {
            val empty = emptyStateCard(
                "No apps published yet",
                "Tap Upload App above to publish an APK from your phone or link a GitHub repository."
            )
            if (animate) animateCardEnter(empty, 1)
            contentContainer.addView(empty)
            return
        }

        myApps.forEachIndexed { idx, app ->
            val live = StoreCatalog.getCached(app.id)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(cCard(), 16, cBorder())
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
                setOnClickListener { openDetail(app, it) }
            }
            attachPressSpring(card, 0.98f)
            card.addView(buildAppRowCard(app, embedded = true))

            card.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(8)
                }
                setBackgroundColor(cBorder())
            })

            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            bar.addView(TextView(this).apply {
                text = "${live?.versionTag ?: "v1.0.0"} · ${app.category}"
                setTextColor(cSubText())
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })

            val updateBtn = TextView(this).apply {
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
            bar.addView(editBtn)

            val delBtn = FrameLayout(this).apply {
                background = rippleRounded(cSurface(), 14, cBorder())
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(30))
                setOnClickListener { confirmDeleteApp(app) }
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_delete)
                    setColorFilter(0xFFDC2626.toInt())
                    layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
                })
            }
            bar.addView(delBtn)
            card.addView(bar)

            if (animate) animateCardEnter(card, idx + 1)
            contentContainer.addView(card)
        }
    }

    private fun renderEditProfileView(dev: DeveloperAccount, animate: Boolean) {
        if (editProfileCompany.isBlank()) editProfileCompany = dev.companyName
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cCard(), 16, cBorder())
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        card.addView(TextView(this).apply {
            text = "Developer Identity"
            setTextColor(cText())
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(14))
        })

        val logoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        val logoPreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundedBg(cElevated(), 32, cBorder())
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(14) }
            when {
                editProfileLogoBitmap != null -> setImageBitmap(editProfileLogoBitmap)
                dev.logoUrl.isNotBlank() -> ScreenshotLoader.load(dev.logoUrl, this)
                else -> {
                    setImageResource(R.drawable.ic_nav_me)
                    setColorFilter(cSubText())
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                }
            }
            setOnClickListener { pickImage(REQ_PICK_DEV_LOGO) }
        }
        logoRow.addView(logoPreview)

        val changeLogoBtn = TextView(this).apply {
            text = "Change Company Logo"
            setTextColor(cPlayGreen())
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            background = rippleRounded(cPlayTonal(), 16)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            setOnClickListener { pickImage(REQ_PICK_DEV_LOGO) }
        }
        logoRow.addView(changeLogoBtn)
        card.addView(logoRow)

        card.addView(fieldLabel("Company / Studio Name"))
        card.addView(styledInput("Company name", editProfileCompany) { editProfileCompany = it })

        val saveBtn = TextView(this).apply {
            text = if (editProfileBusy) "Saving..." else "Save Developer Profile"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rippleRounded(if (editProfileBusy) cMuted() else cPlayGreen(), 22)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
            setOnClickListener {
                if (editProfileBusy) return@setOnClickListener
                if (editProfileCompany.trim().isBlank()) {
                    Toast.makeText(this@MainActivity, "Company name cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                editProfileBusy = true
                renderContent(animate = false)
                DeveloperServerClient.updateProfile(this@MainActivity, editProfileCompany, editProfileLogoBitmap) { res ->
                    editProfileBusy = false
                    res.onSuccess {
                        editProfileLogoBitmap = null
                        Toast.makeText(this@MainActivity, "Developer profile updated!", Toast.LENGTH_SHORT).show()
                        DeveloperServerClient.fetchCommunityCatalog {
                            subTab = "Console"
                            renderSubTabs()
                            renderContent(animate = true)
                        }
                    }.onFailure { err ->
                        Toast.makeText(this@MainActivity, err.message ?: "Update failed", Toast.LENGTH_LONG).show()
                        renderContent(animate = false)
                    }
                }
            }
        }
        attachPressSpring(saveBtn, 0.96f)
        card.addView(saveBtn)
        if (animate) animateCardEnter(card, 0)
        contentContainer.addView(card)
    }

    private fun confirmDeleteApp(app: StoreApp) {
        AlertDialog.Builder(this)
            .setTitle("Remove ${app.name}?")
            .setMessage("This removes ${app.name} from the live Xcluice Play catalog.")
            .setPositiveButton("Remove") { _, _ ->
                DeveloperServerClient.deleteApp(this, app.id) { res ->
                    res.onSuccess {
                        Toast.makeText(this, "Removed ${app.name}", Toast.LENGTH_SHORT).show()
                        DeveloperServerClient.fetchCommunityCatalog {
                            renderContent(animate = false)
                        }
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "Could not remove app", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ==================== UPLOAD APP OVERLAY SHEET ====================

    private fun openUploadSheet(editingApp: StoreApp?, isReleaseUpdate: Boolean = false) {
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
        }

        renderUploadOverlay()
        uploadOverlay.animate().cancel()
        uploadOverlay.visibility = View.VISIBLE
        uploadOverlay.translationY = dp(46).toFloat()
        uploadOverlay.alpha = 0f
        uploadOverlay.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator(1.4f))
            .start()
    }

    private fun closeUploadSheet() {
        uploadSheetOpen = false
        uploadStagedApk?.let { if (it.exists()) it.delete() }
        uploadStagedApk = null
        uploadOverlay.animate().cancel()
        uploadOverlay.animate()
            .translationY(dp(36).toFloat())
            .alpha(0f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                uploadOverlay.visibility = View.GONE
                uploadOverlay.translationY = 0f
                uploadOverlay.alpha = 1f
            }
            .start()
    }

    private fun renderUploadOverlay() {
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
                text = "Current live: $uploadPreviousVersion  →  New: $uploadVersion\nPick the new .apk below; the old release file on the server is deleted automatically."
                setTextColor(cText())
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
            })
            uploadBody.addView(banner)
        }

        // Source Mode Toggle: Upload APK from Phone | GitHub / Direct URL
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(cElevated(), 14)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        listOf("apk" to "Upload APK File", "link" to "GitHub / Direct URL").forEach { (m, label) ->
            val active = uploadSourceMode == m
            modeRow.addView(TextView(this).apply {
                text = label
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (active) cText() else cSubText())
                background = if (active) roundedBg(cCard(), 11, cBorder()) else null
                setPadding(dp(8), dp(9), dp(8), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (!uploadBusy && uploadSourceMode != m) {
                        uploadSourceMode = m
                        renderUploadOverlay()
                    }
                }
            })
        }
        uploadBody.addView(modeRow)

        if (uploadSourceMode == "apk") {
            val apkCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rippleRounded(cSurface(), 16, cBorder())
                setPadding(dp(14), dp(14), dp(14), dp(14))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14)
                }
                setOnClickListener { if (!uploadBusy) pickApkFile() }
            }
            apkCard.addView(FrameLayout(this).apply {
                background = roundedBg(cPlayTonal(), 14)
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_upload)
                    setColorFilter(cPlayGreen())
                    layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
                })
            })
            val apkCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            apkCol.addView(TextView(this).apply {
                text = if (uploadStagedApk != null) "APK Ready (${StoreCatalog.formatBytes(uploadApkSizeBytes)})" else "Choose .apk from Phone"
                setTextColor(cText())
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            })
            apkCol.addView(TextView(this).apply {
                text = if (uploadStagedApk != null) {
                    "Auto-read: ${uploadPackage.ifBlank { "APK loaded" }} · $uploadVersion"
                } else {
                    "Auto-fills app name, package, version & icon"
                }
                setTextColor(cSubText())
                textSize = 12f
            })
            apkCard.addView(apkCol)
            uploadBody.addView(apkCard)
        } else {
            uploadBody.addView(fieldLabel("GitHub Repo (owner/repo) or Direct .apk URL"))
            uploadBody.addView(styledInput("e.g. Xcluice/MyApp or https://.../app.apk", uploadExternalLink) { uploadExternalLink = it })
        }

        // App Icon Row
        val iconRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(14))
        }
        val iconPrev = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundedBg(cElevated(), 16, cBorder())
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(12) }
            when {
                uploadIconBitmap != null -> setImageBitmap(uploadIconBitmap)
                uploadExistingIconUrl.isNotBlank() -> ScreenshotLoader.load(uploadExistingIconUrl, this)
                else -> {
                    setImageResource(R.drawable.ic_play_monochrome)
                    setColorFilter(cSubText())
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                }
            }
            setOnClickListener { if (!uploadBusy) pickImage(REQ_PICK_APP_ICON) }
        }
        iconRow.addView(iconPrev)
        val iconTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        iconTextCol.addView(TextView(this).apply {
            text = "App Icon"
            setTextColor(cText())
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        })
        iconTextCol.addView(TextView(this).apply {
            text = if (uploadIconBitmap != null) "Icon ready — tap to replace" else "Optional custom icon from gallery"
            setTextColor(cSubText())
            textSize = 12f
        })
        iconRow.addView(iconTextCol)
        iconRow.addView(TextView(this).apply {
            text = "Pick Icon"
            setTextColor(cPlayGreen())
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            background = rippleRounded(cPlayTonal(), 14)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener { if (!uploadBusy) pickImage(REQ_PICK_APP_ICON) }
        })
        uploadBody.addView(iconRow)

        uploadBody.addView(fieldLabel("App Name"))
        uploadBody.addView(styledInput("e.g. HyperNotes", uploadName) { uploadName = it })

        uploadBody.addView(fieldLabel("Package Name"))
        uploadBody.addView(styledInput("e.g. com.studio.hypernotes", uploadPackage) { uploadPackage = it })

        uploadBody.addView(fieldLabel("Version"))
        uploadBody.addView(styledInput("e.g. v1.0.0", uploadVersion) { uploadVersion = it })

        // Tab & Category Picker
        uploadBody.addView(fieldLabel("Store Section"))
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        listOf("apps" to "Apps", "games" to "Games").forEach { (t, lbl) ->
            val active = uploadTab == t
            tabRow.addView(TextView(this).apply {
                text = lbl
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) cPlayTonalText() else cSubText())
                background = rippleRounded(if (active) cPlayTonal() else cBg(), 12, if (active) null else cBorder())
                setPadding(dp(16), dp(8), dp(16), dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    if (!uploadBusy) {
                        uploadTab = t
                        uploadCategory = if (t == "games") "Action" else "Tools"
                        renderUploadOverlay()
                    }
                }
            })
        }
        uploadBody.addView(tabRow)

        uploadBody.addView(fieldLabel("Category"))
        val cats = if (uploadTab == "games") listOf("Action", "Strategy") else listOf("Tools", "Productivity", "Communication", "Personalization")
        val catScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(12))
        }
        val catRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cats.forEach { cat ->
            val active = uploadCategory == cat
            catRow.addView(TextView(this).apply {
                text = cat
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) cPlayTonalText() else cSubText())
                background = rippleRounded(if (active) cPlayTonal() else cBg(), 10, if (active) null else cBorder())
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    if (!uploadBusy) {
                        uploadCategory = cat
                        renderUploadOverlay()
                    }
                }
            })
        }
        catScroll.addView(catRow)
        uploadBody.addView(catScroll)

        uploadBody.addView(fieldLabel("Description"))
        uploadBody.addView(styledInput("What does your app do?", uploadSummary, multiLine = true) { uploadSummary = it })

        uploadBody.addView(fieldLabel("What's New"))
        uploadBody.addView(styledInput("Initial release highlights...", uploadWhatsNew, multiLine = true) { uploadWhatsNew = it })

        // Screenshots Picker
        val shotsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        shotsHeader.addView(TextView(this).apply {
            text = "Screenshots (${uploadExistingShotUrls.size + uploadShotUris.size}/4)"
            setTextColor(cText())
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        shotsHeader.addView(TextView(this).apply {
            text = "+ Add Screenshots"
            setTextColor(cPlayGreen())
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            background = rippleRounded(cPlayTonal(), 14)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { if (!uploadBusy) pickScreenshots() }
        })
        uploadBody.addView(shotsHeader)

        if (uploadShotUris.isNotEmpty() || uploadExistingShotUrls.isNotEmpty()) {
            val sScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, 0, 0, dp(14))
            }
            val sRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            uploadExistingShotUrls.forEach { url ->
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = roundedBg(cSurface(), 12, cBorder())
                    clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(dp(110), dp(74)).apply { marginEnd = dp(8) }
                }
                ScreenshotLoader.load(url, iv)
                sRow.addView(iv)
            }
            uploadShotUris.forEach { uri ->
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = roundedBg(cSurface(), 12, cBorder())
                    clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(dp(110), dp(74)).apply { marginEnd = dp(8) }
                    setImageURI(uri)
                }
                sRow.addView(iv)
            }
            sScroll.addView(sRow)
            uploadBody.addView(sScroll)
        }

        if (uploadStatusText.isNotBlank()) {
            uploadBody.addView(TextView(this).apply {
                text = uploadStatusText
                setTextColor(cPlayGreen())
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(2), 0, dp(8))
            })
        }

        val publishBtn = TextView(this).apply {
            text = if (uploadBusy) uploadStatusText.ifBlank { "Publishing..." } else if (uploadUpdateMode) "Publish Update & Replace Old Release" else if (uploadEditAppId != null) "Save & Update Listing" else "Publish to Xcluice Play"
            setTextColor(Color.WHITE)
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rippleRounded(if (uploadBusy) cMuted() else cPlayGreen(), 22)
            setPadding(dp(18), dp(13), dp(18), dp(13))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
            setOnClickListener { submitPublishApp() }
        }
        attachPressSpring(publishBtn, 0.96f)
        uploadBody.addView(publishBtn)
    }

    private fun submitPublishApp() {
        if (uploadBusy) return
        if (uploadName.trim().isBlank()) {
            Toast.makeText(this, "Enter an app name", Toast.LENGTH_SHORT).show()
            return
        }
        if (uploadUpdateMode && uploadSourceMode == "apk" && uploadStagedApk == null) {
            Toast.makeText(this, "Choose the new .apk file from your phone to publish this update", Toast.LENGTH_SHORT).show()
            return
        }
        if (uploadSourceMode == "apk" && uploadStagedApk == null && uploadExternalLink.isBlank()) {
            Toast.makeText(this, "Choose an .apk file from your phone first", Toast.LENGTH_SHORT).show()
            return
        }
        if (uploadSourceMode == "link" && uploadExternalLink.trim().isBlank()) {
            Toast.makeText(this, "Enter a GitHub repo or direct APK URL", Toast.LENGTH_SHORT).show()
            return
        }

        uploadBusy = true
        uploadStatusText = "Preparing upload..."
        renderUploadOverlay()

        val input = PublishAppInput(
            existingId = uploadEditAppId,
            name = uploadName,
            packageName = uploadPackage,
            versionName = uploadVersion,
            tab = uploadTab,
            category = uploadCategory,
            summary = uploadSummary,
            whatsNew = uploadWhatsNew,
            stagedApkFile = if (uploadSourceMode == "apk") uploadStagedApk else null,
            externalApkOrRepo = if (uploadSourceMode == "link") uploadExternalLink else uploadExternalLink,
            iconBitmap = uploadIconBitmap,
            existingIconUrl = uploadExistingIconUrl,
            screenshotUris = uploadShotUris.toList(),
            existingScreenshotUrls = uploadExistingShotUrls.toList()
        )

        DeveloperServerClient.publishApp(
            context = this,
            input = input,
            onStatus = { status ->
                uploadStatusText = status
                renderUploadOverlay()
            },
            onResult = { res ->
                uploadBusy = false
                res.onSuccess {
                    Toast.makeText(this, if (uploadUpdateMode) "${uploadName.trim()} updated to $uploadVersion (old release removed)!" else "${uploadName.trim()} published live to Xcluice Play!", Toast.LENGTH_LONG).show()
                    Motion.burst(rootFrame)
                    closeUploadSheet()
                    DeveloperServerClient.fetchCommunityCatalog {
                        updateRealUpdateBadges()
                        renderContent(animate = true)
                    }
                }.onFailure { err ->
                    uploadStatusText = ""
                    Toast.makeText(this, err.message ?: "Publish failed", Toast.LENGTH_LONG).show()
                    renderUploadOverlay()
                }
            }
        )
    }

    @Suppress("DEPRECATION")
    private fun pickImage(requestCode: Int) {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(Intent.createChooser(intent, "Select image"), requestCode)
    }

    @Suppress("DEPRECATION")
    private fun pickScreenshots() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(Intent.createChooser(intent, "Select up to 4 screenshots"), REQ_PICK_APP_SHOTS)
    }

    @Suppress("DEPRECATION")
    private fun pickApkFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
        }
        startActivityForResult(intent, REQ_PICK_APP_APK)
    }

    private fun fieldLabel(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(cSubText())
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(2), 0, 0, dp(5))
        }
    }

    private fun styledInput(
        hintText: String,
        initial: String,
        isPassword: Boolean = false,
        multiLine: Boolean = false,
        onChange: (String) -> Unit
    ): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(initial)
            setTextColor(cText())
            setHintTextColor(cMuted())
            textSize = 14f
            background = roundedBg(cSurface(), 12, cBorder())
            setPadding(dp(12), dp(11), dp(12), dp(11))
            if (isPassword) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                isSingleLine = true
            } else if (multiLine) {
                minLines = 3
                gravity = Gravity.TOP or Gravity.START
            } else {
                isSingleLine = true
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    onChange(s?.toString() ?: "")
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
    }

    // ==================== STORE VIEWS ====================

    private fun renderForYouView(animate: Boolean) {
        var animIdx = 0
        val all = StoreCatalog.allApps()

        val featured = StoreCatalog.featuredApps(primaryTab)
        if (featured.isNotEmpty()) {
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
        }

        // Community Developer Releases Shelf (appears live whenever any developer uploads an app!)
        val community = StoreCatalog.communityShelf().filter { it.tab == primaryTab }
        if (community.isNotEmpty()) {
            contentContainer.addView(sectionHeader(
                "Developer Releases",
                "Uploaded directly via Xcluice Play Developer Console"
            ))
            community.forEach { app ->
                val row = buildAppRowCard(app)
                if (animate) animateCardEnter(row, animIdx++)
                contentContainer.addView(row)
            }
            contentContainer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(8)) })
        }

        val shelfApps = if (primaryTab == "games") {
            all.filter { it.tab == "games" }
        } else {
            all.filter { it.tab == "apps" }.take(10)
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
            setOnClickListener { openDetail(app, it) }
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
            setOnClickListener { openDetail(app, it) }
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

        val list = if (chartFilter == "All") tabApps else tabApps.filter { it.category == chartFilter }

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
            setOnClickListener { openDetail(app, it) }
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
            text = "${app.developer} · ${app.category}"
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
        val all = StoreCatalog.allApps()
        val updates = getRealUpdatesList()
        val installed = all.filter { ApkInstaller.resolveInstalledPackage(this, it) != null }
        val wishListApps = all.filter { wishlist.contains(it.id) }

        if (subTab == "Updates" && updates.isNotEmpty()) {
            val updateAllBtn = TextView(this).apply {
                text = "Update all (${updates.size})"
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = rippleRounded(cPlayGreen(), 20)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14)
                    gravity = Gravity.END
                }
                setOnClickListener { updates.forEach { triggerDownloadAndInstall(it) } }
            }
            attachPressSpring(updateAllBtn, 0.93f)
            if (animate) animateCardEnter(updateAllBtn, 0)
            contentContainer.addView(updateAllBtn)
        }

        when (subTab) {
            "Updates" -> {
                if (updates.isEmpty()) {
                    val empty = emptyStateCard("All apps are up to date", "Every installed app matches its latest release.")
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
                    val empty = emptyStateCard("No apps installed", "Install any app from the Games or Apps tabs.")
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
            setOnClickListener { openDetail(app, it) }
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
                setOnClickListener { openDetail(app, it) }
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
            text = if (app.isCommunityApp) "${app.developer} · ${app.category}" else "${app.category} · ${app.tags.firstOrNull() ?: "Native"}"
            setTextColor(cSubText())
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        val statusLine = when (dlState.phase) {
            DownloadPhase.PENDING -> dlState.statusDetail ?: "Connecting..."
            DownloadPhase.DOWNLOADING -> if (dlState.isSmartUpdate && dlState.savedPercent > 0) {
                "Smart Update · ${dlState.percent}% · ${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)} (saved ${dlState.savedPercent}%)"
            } else {
                "${dlState.percent}% · ${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}"
            }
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

    private var detailRevealX = 0
    private var detailRevealY = 0
    private var detailOpenedAt = 0L

    private fun openDetail(app: StoreApp, anchor: View? = null) {
        activeDetailApp = app
        updateDetailWishlistIcon(app, animate = false)
        renderDetailOverlay(app)

        val w = rootFrame.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = rootFrame.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        if (anchor != null && anchor.isAttachedToWindow) {
            val a = IntArray(2)
            val r = IntArray(2)
            anchor.getLocationInWindow(a)
            rootFrame.getLocationInWindow(r)
            detailRevealX = a[0] - r[0] + anchor.width / 2
            detailRevealY = a[1] - r[1] + anchor.height / 2
        } else {
            detailRevealX = w / 2
            detailRevealY = h
        }
        detailOpenedAt = System.currentTimeMillis()

        detailOverlay.animate().cancel()
        detailOverlay.translationY = 0f
        detailOverlay.scaleX = 1f
        detailOverlay.scaleY = 1f
        detailOverlay.alpha = 0f
        detailOverlay.visibility = View.VISIBLE
        detailOverlay.post {
            detailOverlay.alpha = 1f
            try {
                val maxR = hypot(
                    maxOf(detailRevealX, w - detailRevealX).toDouble(),
                    maxOf(detailRevealY, h - detailRevealY).toDouble()
                ).toFloat()
                ViewAnimationUtils.createCircularReveal(detailOverlay, detailRevealX, detailRevealY, 0f, maxR).apply {
                    duration = 420L
                    interpolator = DecelerateInterpolator(1.6f)
                    start()
                }
            } catch (_: Exception) {
                detailOverlay.alpha = 1f
            }
            animateDetailContent()
        }

        StoreCatalog.fetchReleaseAsync(app, forceRefresh = true) {
            // Re-render only after the entrance finishes, otherwise the content flickers mid-animation.
            val wait = (700L - (System.currentTimeMillis() - detailOpenedAt)).coerceAtLeast(0L)
            mainHandler.postDelayed({
                if (activeDetailApp?.id == app.id) renderDetailOverlay(app)
            }, wait)
        }
    }

    /** Sections rise in one after another; the first block (icon and title) springs in. */
    private fun animateDetailContent() {
        for (i in 0 until detailBody.childCount) {
            val v = detailBody.getChildAt(i)
            v.alpha = 0f
            v.translationY = dp(26).toFloat()
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(140L + i * 60L)
                .setDuration(420L)
                .setInterpolator(if (i == 0) OvershootInterpolator(1.4f) else DecelerateInterpolator(2f))
                .start()
        }
    }

    private fun closeDetail() {
        activeDetailApp = null
        detailOverlay.animate().cancel()
        val finish = {
            detailOverlay.visibility = View.GONE
            detailOverlay.translationY = 0f
            detailOverlay.alpha = 1f
        }
        try {
            val w = rootFrame.width
            val h = rootFrame.height
            val maxR = hypot(
                maxOf(detailRevealX, w - detailRevealX).toDouble(),
                maxOf(detailRevealY, h - detailRevealY).toDouble()
            ).toFloat()
            ViewAnimationUtils.createCircularReveal(detailOverlay, detailRevealX, detailRevealY, maxR, 0f).apply {
                duration = 320L
                interpolator = AccelerateInterpolator(1.2f)
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = finish()
                })
                start()
            }
        } catch (_: Exception) {
            finish()
        }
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

        // Developer row with optional company logo
        val devRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        if (!app.developerLogoUrl.isNullOrBlank()) {
            val devLogo = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = roundedBg(cSurface(), 9)
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
            }
            ScreenshotLoader.load(app.developerLogoUrl, devLogo)
            devRow.addView(devLogo)
        }
        devRow.addView(TextView(this).apply {
            text = app.developer
            setTextColor(cPlayGreen())
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(devRow)

        titleCol.addView(TextView(this).apply {
            text = if (app.isCommunityApp) "Published via Xcluice Developer Console" else "Signed APK • GitHub Releases"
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
                    DownloadPhase.PENDING -> dlState.statusDetail ?: "Connecting..."
                    DownloadPhase.DOWNLOADING -> if (dlState.isSmartUpdate && dlState.savedPercent > 0) {
                        "Smart Update ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)} · saved ${dlState.savedPercent}%) · ${StoreCatalog.formatBytes(dlState.speedBytesPerSec)}/s"
                    } else {
                        "Downloading ${dlState.percent}% (${StoreCatalog.formatBytes(dlState.downloadedBytes)} / ${StoreCatalog.formatBytes(dlState.totalBytes)}) · ${StoreCatalog.formatBytes(dlState.speedBytesPerSec)}/s"
                    }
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
            text = live?.whatsNew ?: "Signed release build published on Xcluice Play."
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
            text = "Auto-deletes temporary APK file right after install"
            setTextColor(cSubText())
            textSize = 12.5f
        })
        integrityCard.addView(verifiedRow)

        val releaseLink = live?.releasePageUrl ?: if (app.repoOwner.isNotBlank() && app.repoName.isNotBlank()) {
            "https://github.com/${app.repoOwner}/${app.repoName}/releases/latest"
        } else ""
        if (releaseLink.isNotBlank()) {
            val linkRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rippleRounded(Color.TRANSPARENT, 8)
                setPadding(0, dp(4), 0, dp(4))
                setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(releaseLink))) }
            }
            linkRow.addView(vectorIcon(R.drawable.ic_open_external, 16, cPlayGreen()).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) }
            })
            linkRow.addView(TextView(this).apply {
                text = if (releaseLink.contains("github.com")) "View release page on GitHub" else "Open direct download link"
                setTextColor(cPlayGreen())
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
            })
            integrityCard.addView(linkRow)
        }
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
