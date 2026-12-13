package com.xcluice.play

import android.animation.LayoutTransition
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.UUID

data class StudioChatMsg(
    val isUser: Boolean,
    var text: String,
    val isError: Boolean = false
)

data class StudioTaskStep(
    val label: String,
    var status: String // pending | running | done | error
)

/**
 * Full-screen Google Gemini Tasks (formerly Spark) + Neon workspace:
 * - Default mode: Runs Google's real Gemini Tasks agent (https://gemini.google.com/tasks)
 *   with automatic Neon model selection inside our full-screen animated Studio frame
 * - Direct API mode (when Gemini API key is set): Pure-native UI + Cloud APK builder using gemini-4-neon
 * - Animated slide-out Past Chats & Tasks sidebar drawer
 * - Crisp Lucide-style vector icons via StudioIcons (zero unicode) & smooth native animations everywhere
 */
object StudioTabController {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentSessionId = UUID.randomUUID().toString().take(8)
    private var appName = "My Studio App"
    private var appCategory = "Tools"
    private var accentColor = "#D97757"
    private var promptDraft = ""
    private var geminiMeta = StudioGeminiMeta()
    private val messages = ArrayList<StudioChatMsg>()
    private val taskSteps = ArrayList<StudioTaskStep>()
    private var latestCode: String? = null
    private var showCodePreview = false
    private var isGenerating = false
    private var autoFixAttempts = 0

    private var activeBuildId: String? = null
    private var buildStatusText: String = ""
    private var buildResult: StudioBuildResult? = null
    private var isBuilding = false
    private var isInstalling = false
    private var isPublishing = false

    private var fullScreenDialog: Dialog? = null
    private var dialogFrame: FrameLayout? = null
    private var mainWorkspace: LinearLayout? = null
    private var dialogScroll: ScrollView? = null
    private var activeStreamTextView: TextView? = null
    private var tasksWebView: WebView? = null
    private var currentTasksUrl: String = StudioGeminiClient.GEMINI_TASKS_URL
    private var lastAnimatedMsgIndex = -1
    private var autoOpenedOnce = false

    // Sidebar drawer state
    private var sidebarOpen = false
    private var sidebarScrim: View? = null
    private var sidebarDrawer: LinearLayout? = null

    private val accentSwatches = listOf(
        "#D97757" to "Coral",
        "#01875F" to "Emerald",
        "#0284C7" to "Ocean",
        "#4F46E5" to "Indigo",
        "#D97706" to "Amber",
        "#18181B" to "Mono"
    )

    private val starterTasks = listOf(
        Triple(StudioIcons.Kind.TERMINAL, "Build & ship an Android app", "Build a sleek Pomodoro focus timer app with session history and haptic feedback"),
        Triple(StudioIcons.Kind.LIST_CHECK, "Plan a project architecture", "Create a step-by-step architecture plan for an offline-first notes app on Android"),
        Triple(StudioIcons.Kind.GRID, "Build a Scientific Calculator", "Build a dark scientific calculator app with expression history and animations")
    )

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSpringPress(v: View) {
        v.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(85L)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(180L)
                        .setInterpolator(OvershootInterpolator(1.8f)).start()
                }
            }
            false
        }
    }

    private fun animateSlideFadeIn(v: View, delayMs: Long = 0L, dyDp: Float = 14f) {
        val d = v.resources.displayMetrics.density
        v.alpha = 0f
        v.translationY = dyDp * d
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delayMs)
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator(2.0f))
            .start()
    }

    private fun startPulseAnim(v: View, delayMs: Long = 0L) {
        ObjectAnimator.ofFloat(v, View.ALPHA, 0.28f, 1.0f).apply {
            duration = 560L
            startDelay = delayMs
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun isGoogleHost(host: String): Boolean {
        return host.endsWith("google.com") || host.endsWith("gstatic.com") ||
            host.endsWith("googleusercontent.com") || host.endsWith("googleapis.com") ||
            host.endsWith("gemini.google")
    }

    fun render(
        activity: Activity,
        container: LinearLayout,
        isDark: Boolean,
        onRefreshUi: () -> Unit,
        onPublished: () -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val cCard = if (isDark) 0xFF161614.toInt() else 0xFFFFFFFF.toInt()
        val cBorder = if (isDark) 0xFF2A2A27.toInt() else 0xFFDDDAD0.toInt()
        val cText = if (isDark) 0xFFECEAE4.toInt() else 0xFF1C1B18.toInt()
        val cMuted = if (isDark) 0xFF8C8980.toInt() else 0xFF6B6860.toInt()
        val cCoral = if (isDark) 0xFFD97757.toInt() else 0xFFC56141.toInt()
        val cGreen = if (isDark) 0xFF10B981.toInt() else 0xFF059669.toInt()

        fun box(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
            GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radiusDp).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }

        val savedCount = StudioSessionStore.loadAll(activity).size

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = box(cCard, 18, cBorder)
            setPadding(dp(18), dp(20), dp(18), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        val badgeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconBadge = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cCoral, 12)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
            addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 20, Color.WHITE))
        }
        badgeRow.addView(iconBadge)

        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "Gemini Tasks · Neon"
            setTextColor(cText)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(activity).apply {
            val base = StudioGeminiClient.getEngineLabel(activity)
            text = if (savedCount > 0) "$base · $savedCount saved" else base
            setTextColor(cGreen)
            textSize = 12.5f
        })
        badgeRow.addView(titleCol)
        card.addView(badgeRow)

        card.addView(TextView(activity).apply {
            text = "Full-screen Google Gemini Tasks agent (formerly Spark) running on Gemini 4 Neon with a past chats sidebar."
            setTextColor(cMuted)
            textSize = 13.5f
            setPadding(0, dp(12), 0, dp(16))
        })

        val openBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = box(cCoral, 14)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            addView(StudioIcons.view(activity, StudioIcons.Kind.TERMINAL, 16, Color.WHITE))
            addView(TextView(activity).apply {
                text = "Open Gemini Tasks Studio"
                setTextColor(Color.WHITE)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), 0, 0, 0)
            })
            attachSpringPress(this)
            setOnClickListener { openFullScreen(activity, isDark, onPublished) }
        }
        card.addView(openBtn)
        animateSlideFadeIn(card, 0L, 12f)
        container.addView(card)

        if (!autoOpenedOnce && fullScreenDialog?.isShowing != true) {
            autoOpenedOnce = true
            mainHandler.post {
                if (!activity.isFinishing) {
                    openFullScreen(activity, isDark, onPublished)
                }
            }
        }
    }

    fun openFullScreen(activity: Activity, isDark: Boolean, onPublished: () -> Unit) {
        if (fullScreenDialog?.isShowing == true) {
            rebuildFullScreen(activity, isDark, onPublished)
            return
        }

        val cBg = if (isDark) 0xFF0E0E0D.toInt() else 0xFFF7F6F2.toInt()
        val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = cBg
            navigationBarColor = cBg
        }

        val frame = FrameLayout(activity).apply {
            setBackgroundColor(cBg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val workspace = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        frame.addView(workspace)

        dialogFrame = frame
        mainWorkspace = workspace
        fullScreenDialog = dialog
        sidebarOpen = false

        dialog.setOnDismissListener {
            try {
                tasksWebView?.destroy()
            } catch (_: Exception) {
            }
            tasksWebView = null
            fullScreenDialog = null
            dialogFrame = null
            mainWorkspace = null
            dialogScroll = null
            activeStreamTextView = null
            sidebarScrim = null
            sidebarDrawer = null
            sidebarOpen = false
        }

        dialog.setContentView(frame)
        rebuildFullScreen(activity, isDark, onPublished)
        dialog.show()
        animateSlideFadeIn(frame, 0L, 36f)
    }

    private fun refreshFullScreen(activity: Activity, isDark: Boolean, onPublished: () -> Unit) {
        if (fullScreenDialog?.isShowing == true) {
            rebuildFullScreen(activity, isDark, onPublished)
        }
    }

    private fun toggleSidebar(activity: Activity, isDark: Boolean, open: Boolean, onPublished: () -> Unit) {
        val frame = dialogFrame ?: return
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val drawerW = (activity.resources.displayMetrics.widthPixels * 0.78f).toInt().coerceAtMost(dp(310))

        if (!open) {
            sidebarOpen = false
            sidebarScrim?.animate()?.alpha(0f)?.setDuration(180L)?.withEndAction {
                frame.removeView(sidebarScrim)
                sidebarScrim = null
            }?.start()
            sidebarDrawer?.animate()?.translationX(-drawerW.toFloat())?.setDuration(200L)
                ?.setInterpolator(DecelerateInterpolator(2.0f))?.withEndAction {
                    frame.removeView(sidebarDrawer)
                    sidebarDrawer = null
                }?.start()
            return
        }

        if (sidebarOpen) return
        sidebarOpen = true

        val cDrawer = if (isDark) 0xFF131311.toInt() else 0xFFF2F0EA.toInt()
        val cSurface = if (isDark) 0xFF1C1C19.toInt() else 0xFFFFFFFF.toInt()
        val cBorder = if (isDark) 0xFF2B2B27.toInt() else 0xFFDDDAD0.toInt()
        val cText = if (isDark) 0xFFECEAE4.toInt() else 0xFF1C1B18.toInt()
        val cMuted = if (isDark) 0xFF8C8980.toInt() else 0xFF6B6860.toInt()
        val cCoral = if (isDark) 0xFFD97757.toInt() else 0xFFC56141.toInt()
        val cGreen = if (isDark) 0xFF10B981.toInt() else 0xFF059669.toInt()

        fun box(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
            GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radiusDp).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }

        val scrim = View(activity).apply {
            setBackgroundColor(0x99000000.toInt())
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { toggleSidebar(activity, isDark, false, onPublished) }
        }

        val drawer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cDrawer)
            elevation = dp(12).toFloat()
            translationX = -drawerW.toFloat()
            layoutParams = FrameLayout.LayoutParams(drawerW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
            setPadding(dp(14), dp(14), dp(14), dp(16))
        }

        val dHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(14))
        }
        dHeader.addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 16, cCoral))
        dHeader.addView(TextView(activity).apply {
            text = "Past Chats & Tasks"
            setTextColor(cText)
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val closeDrawerBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cSurface, 10, cBorder)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            addView(StudioIcons.view(activity, StudioIcons.Kind.CLOSE, 16, cMuted))
            attachSpringPress(this)
            setOnClickListener { toggleSidebar(activity, isDark, false, onPublished) }
        }
        dHeader.addView(closeDrawerBtn)
        drawer.addView(dHeader)

        val newTaskBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = box(cCoral, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
            addView(StudioIcons.view(activity, StudioIcons.Kind.PLUS, 15, Color.WHITE))
            addView(TextView(activity).apply {
                text = "New Gemini Task"
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(7), 0, 0, 0)
            })
            attachSpringPress(this)
            setOnClickListener {
                startNewSession(activity)
                toggleSidebar(activity, isDark, false, onPublished)
                if (!StudioGeminiClient.isUsingDirectApi(activity)) {
                    currentTasksUrl = StudioGeminiClient.GEMINI_TASKS_URL
                    tasksWebView?.loadUrl(currentTasksUrl)
                } else {
                    refreshFullScreen(activity, isDark, onPublished)
                }
            }
        }
        drawer.addView(newTaskBtn)

        val listScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        val listCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val saved = StudioSessionStore.loadAll(activity)

        if (saved.isEmpty()) {
            listCol.addView(TextView(activity).apply {
                text = "No past tasks yet.\nStart a Gemini Task and it will appear here automatically."
                setTextColor(cMuted)
                textSize = 12.5f
                setPadding(dp(4), dp(16), dp(4), dp(16))
            })
        } else {
            saved.forEachIndexed { idx, s ->
                val isCurrent = s.id == currentSessionId || (s.meta.cid.startsWith("https://") && s.meta.cid == currentTasksUrl)
                val item = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = box(if (isCurrent) cSurface else Color.TRANSPARENT, 12, if (isCurrent) cCoral else null)
                    setPadding(dp(10), dp(10), dp(8), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }

                    val hasApk = !s.apkDownloadUrl.isNullOrBlank()
                    val isWebTask = s.meta.cid.startsWith("https://")
                    val icoKind = when {
                        hasApk || !s.latestCode.isNullOrBlank() -> StudioIcons.Kind.TERMINAL
                        isWebTask -> StudioIcons.Kind.SPARKLE
                        else -> StudioIcons.Kind.MESSAGE
                    }
                    addView(StudioIcons.view(activity, icoKind, 15, if (hasApk) cGreen else if (isCurrent) cCoral else cMuted))

                    val metaCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(10), 0, dp(6), 0)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    metaCol.addView(TextView(activity).apply {
                        text = s.title
                        setTextColor(cText)
                        textSize = 13f
                        typeface = if (isCurrent) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        maxLines = 1
                    })
                    metaCol.addView(TextView(activity).apply {
                        val timeStr = StudioSessionStore.formatRelativeTime(s.updatedAt)
                        val tag = when {
                            hasApk -> "APK ready"
                            isWebTask -> "Gemini Task"
                            else -> "${s.messages.size} msgs"
                        }
                        text = "$tag · $timeStr"
                        setTextColor(if (hasApk) cGreen else cMuted)
                        textSize = 11f
                    })
                    addView(metaCol)

                    val delBtn = LinearLayout(activity).apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        addView(StudioIcons.view(activity, StudioIcons.Kind.TRASH, 14, cMuted))
                        attachSpringPress(this)
                        setOnClickListener {
                            StudioSessionStore.delete(activity, s.id)
                            if (s.id == currentSessionId) startNewSession(activity)
                            toggleSidebar(activity, isDark, false, onPublished)
                            mainHandler.postDelayed({
                                toggleSidebar(activity, isDark, true, onPublished)
                            }, 210L)
                        }
                    }
                    addView(delBtn)

                    attachSpringPress(this)
                    setOnClickListener {
                        toggleSidebar(activity, isDark, false, onPublished)
                        if (s.meta.cid.startsWith("https://") && !StudioGeminiClient.isUsingDirectApi(activity)) {
                            currentSessionId = s.id
                            currentTasksUrl = s.meta.cid
                            tasksWebView?.loadUrl(currentTasksUrl)
                        } else {
                            loadSavedSession(s)
                            refreshFullScreen(activity, isDark, onPublished)
                        }
                    }
                }
                animateSlideFadeIn(item, idx * 25L, 8f)
                listCol.addView(item)
            }
        }
        listScroll.addView(listCol)
        drawer.addView(listScroll)

        val exitBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(cSurface, 12, cBorder)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            addView(StudioIcons.view(activity, StudioIcons.Kind.BACK, 15, cMuted))
            addView(TextView(activity).apply {
                text = "Back to Xcluice Play"
                setTextColor(cText)
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), 0, 0, 0)
            })
            attachSpringPress(this)
            setOnClickListener {
                toggleSidebar(activity, isDark, false, onPublished)
                fullScreenDialog?.dismiss()
            }
        }
        drawer.addView(exitBtn)

        sidebarScrim = scrim
        sidebarDrawer = drawer
        frame.addView(scrim)
        frame.addView(drawer)

        scrim.animate().alpha(1f).setDuration(200L).start()
        drawer.animate().translationX(0f).setDuration(240L)
            .setInterpolator(DecelerateInterpolator(2.2f)).start()
    }

    private fun saveWebTaskToHistory(context: Context, url: String, pageTitle: String?) {
        if (!url.contains("gemini.google.com/")) return
        val cleanUrl = url.substringBefore("#")
        if (cleanUrl == StudioGeminiClient.GEMINI_TASKS_URL || cleanUrl.endsWith("/app") || cleanUrl.endsWith("/tasks/")) return
        val slug = cleanUrl.substringAfterLast("/").take(12)
        if (slug.isBlank()) return
        val title = pageTitle?.replace(" - Google Gemini", "")?.replace("Google Gemini", "")?.trim()
            .takeIf { !it.isNullOrBlank() } ?: "Gemini Task $slug"
        StudioSessionStore.upsert(
            context,
            StudioSavedSession(
                id = "web_$slug",
                title = title.take(44),
                appName = appName,
                accentColor = accentColor,
                updatedAt = System.currentTimeMillis(),
                messages = emptyList(),
                meta = StudioGeminiMeta(cid = cleanUrl)
            )
        )
    }

    private fun saveCurrentSession(context: Context) {
        if (messages.isEmpty()) return
        val firstUser = messages.firstOrNull { it.isUser }?.text?.trim().orEmpty()
        val title = firstUser.take(42).ifBlank { appName.ifBlank { "Gemini Task" } }
        val built = buildResult
        StudioSessionStore.upsert(
            context,
            StudioSavedSession(
                id = currentSessionId,
                title = title,
                appName = appName,
                accentColor = accentColor,
                updatedAt = System.currentTimeMillis(),
                messages = messages.map { it.copy() },
                meta = geminiMeta,
                latestCode = latestCode,
                apkDownloadUrl = built?.apkDownloadUrl,
                apkSizeBytes = built?.apkSizeBytes ?: 0L,
                buildId = built?.buildId
            )
        )
    }

    private fun loadSavedSession(s: StudioSavedSession) {
        currentSessionId = s.id
        appName = s.appName
        accentColor = s.accentColor
        messages.clear()
        messages.addAll(s.messages.map { it.copy() })
        lastAnimatedMsgIndex = messages.lastIndex
        geminiMeta = s.meta
        latestCode = s.latestCode
        taskSteps.clear()
        isGenerating = false
        isBuilding = false
        showCodePreview = false
        if (!s.apkDownloadUrl.isNullOrBlank()) {
            buildResult = StudioBuildResult(
                buildId = s.buildId ?: s.id,
                status = "success",
                apkDownloadUrl = s.apkDownloadUrl,
                apkSizeBytes = s.apkSizeBytes
            )
            buildStatusText = "Signed APK ready (${StoreCatalog.formatBytes(s.apkSizeBytes)})"
        } else {
            buildResult = null
            buildStatusText = if (!s.latestCode.isNullOrBlank()) "Ready to compile signed APK" else ""
        }
    }

    private fun startNewSession(activity: Activity) {
        currentSessionId = UUID.randomUUID().toString().take(8)
        messages.clear()
        taskSteps.clear()
        lastAnimatedMsgIndex = -1
        geminiMeta = StudioGeminiMeta()
        latestCode = null
        buildResult = null
        activeBuildId = null
        buildStatusText = ""
        isBuilding = false
        isGenerating = false
        autoFixAttempts = 0
        showCodePreview = false
        promptDraft = ""
        StudioGeminiClient.resetSession(activity)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun rebuildFullScreen(activity: Activity, isDark: Boolean, onPublished: () -> Unit) {
        val root = mainWorkspace ?: return
        root.removeAllViews()
        activeStreamTextView = null

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val cBg = if (isDark) 0xFF0E0E0D.toInt() else 0xFFF7F6F2.toInt()
        val cSurface = if (isDark) 0xFF171715.toInt() else 0xFFFFFFFF.toInt()
        val cElevated = if (isDark) 0xFF20201D.toInt() else 0xFFEFECE6.toInt()
        val cCodeBg = 0xFF090908.toInt()
        val cBorder = if (isDark) 0xFF2B2B27.toInt() else 0xFFDDDAD0.toInt()
        val cText = if (isDark) 0xFFECEAE4.toInt() else 0xFF1C1B18.toInt()
        val cMuted = if (isDark) 0xFF8C8980.toInt() else 0xFF6B6860.toInt()
        val cCoral = if (isDark) 0xFFD97757.toInt() else 0xFFC56141.toInt()
        val cGreen = if (isDark) 0xFF10B981.toInt() else 0xFF059669.toInt()
        val cRed = 0xFFEF4444.toInt()

        fun box(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
            GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radiusDp).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }

        fun circle(fill: Int, stroke: Int? = null): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
                if (stroke != null) setStroke(dp(1), stroke)
            }

        val useDirectApi = StudioGeminiClient.isUsingDirectApi(activity)

        // 1. PINNED COMPACT TOP BAR (Sidebar + Gemini Tasks / Neon + New Task + Settings)
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cBg)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val sidebarBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cSurface, 10, cBorder)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
            addView(StudioIcons.view(activity, StudioIcons.Kind.SIDEBAR, 16, cText))
            attachSpringPress(this)
            setOnClickListener { toggleSidebar(activity, isDark, true, onPublished) }
        }
        topBar.addView(sidebarBtn)

        val projectCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 13, cCoral))
        titleRow.addView(TextView(activity).apply {
            text = "Gemini Tasks"
            setTextColor(cText)
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setSingleLine(true)
            setPadding(dp(6), 0, 0, 0)
        })
        projectCol.addView(titleRow)
        projectCol.addView(TextView(activity).apply {
            text = if (useDirectApi) "gemini-4-neon · direct api" else "gemini 4 neon · agent"
            setTextColor(cMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
        })
        topBar.addView(projectCol)

        // Neon model badge pill
        val neonPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(cSurface, 14, cBorder)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            addView(View(activity).apply {
                background = circle(cGreen)
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) }
            })
            addView(TextView(activity).apply {
                text = "Neon"
                setTextColor(cText)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
            })
        }
        topBar.addView(neonPill)

        val newBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cSurface, 10, cBorder)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) }
            addView(StudioIcons.view(activity, StudioIcons.Kind.PLUS, 16, cMuted))
            attachSpringPress(this)
            setOnClickListener {
                startNewSession(activity)
                if (!useDirectApi) {
                    currentTasksUrl = StudioGeminiClient.GEMINI_TASKS_URL
                    tasksWebView?.loadUrl(currentTasksUrl)
                } else {
                    refreshFullScreen(activity, isDark, onPublished)
                }
            }
        }
        topBar.addView(newBtn)

        val settingsBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cSurface, 10, cBorder)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            addView(StudioIcons.view(activity, StudioIcons.Kind.SLIDERS, 16, cMuted))
            attachSpringPress(this)
            setOnClickListener {
                showSettingsDialog(activity, isDark) { refreshFullScreen(activity, isDark, onPublished) }
            }
        }
        topBar.addView(settingsBtn)
        root.addView(topBar)

        root.addView(View(activity).apply {
            setBackgroundColor(cBorder)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        // ============================================================
        // MODE A (DEFAULT): REAL GOOGLE GEMINI TASKS (SPARK) + AUTO NEON
        // ============================================================
        if (!useDirectApi) {
            val webHost = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                setBackgroundColor(cBg)
            }

            // Animated thin loading bar
            val loadTrack = FrameLayout(activity).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2.5f.toInt().coerceAtLeast(2)))
                setBackgroundColor(Color.TRANSPARENT)
            }
            val loadBar = View(activity).apply {
                setBackgroundColor(cCoral)
                layoutParams = FrameLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.MATCH_PARENT)
            }
            loadTrack.addView(loadBar)
            val barAnim = ObjectAnimator.ofFloat(
                loadBar,
                View.TRANSLATION_X,
                -dp(120).toFloat(),
                activity.resources.displayMetrics.widthPixels.toFloat()
            ).apply {
                duration = 1050L
                repeatCount = ValueAnimator.INFINITE
                start()
            }

            val ua = StudioGeminiClient.getDeviceUserAgent(activity)
            val wv = WebView(activity).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(cBg)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.userAgentString = ua
                settings.setSupportMultipleWindows(false)
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                        val u = req?.url ?: return false
                        val scheme = u.scheme.orEmpty()
                        if ((scheme == "http" || scheme == "https") && isGoogleHost(u.host.orEmpty())) return false
                        try {
                            activity.startActivity(Intent(Intent.ACTION_VIEW, u))
                        } catch (_: Exception) {
                        }
                        return true
                    }

                    override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                        loadTrack.visibility = View.VISIBLE
                        if (!barAnim.isRunning) barAnim.start()
                    }

                    override fun onPageFinished(v: WebView?, url: String?) {
                        loadTrack.visibility = View.GONE
                        val u = url.orEmpty()
                        if (u.contains("gemini.google.com") && !u.contains("accounts.google.com")) {
                            StudioGeminiClient.markWebSignedIn(activity)
                            currentTasksUrl = u
                            saveWebTaskToHistory(activity, u, v?.title)
                            // Clean touch highlights & automatically prefer Neon model if model picker is visible
                            v?.evaluateJavascript(
                                """
                                (function(){
                                  try {
                                    if (!document.getElementById('xcluice-polish')) {
                                      var st = document.createElement('style');
                                      st.id = 'xcluice-polish';
                                      st.innerHTML = '*{-webkit-tap-highlight-color:transparent !important;}';
                                      document.head.appendChild(st);
                                    }
                                    // Prefer Task toggle + Neon model when present
                                    setTimeout(function() {
                                      var btns = document.querySelectorAll('button, [role="button"], [role="tab"]');
                                      for (var i = 0; i < btns.length; i++) {
                                        var txt = (btns[i].innerText || '').trim();
                                        if (txt === 'Task' || txt === 'Tasks') {
                                          var sel = btns[i].getAttribute('aria-selected') || btns[i].getAttribute('aria-pressed');
                                          if (sel === 'false') btns[i].click();
                                        }
                                      }
                                      if (!window.__xcluiceNeonTried) {
                                        window.__xcluiceNeonTried = true;
                                        var all = document.querySelectorAll('button, [role="button"]');
                                        for (var j = 0; j < all.length; j++) {
                                          var t = (all[j].innerText || '').toLowerCase();
                                          if ((t.indexOf('hydrogen') !== -1 || t.indexOf('flash') !== -1 || t.indexOf('fast') !== -1) && t.indexOf('neon') === -1 && t.length < 36) {
                                            all[j].click();
                                            setTimeout(function() {
                                              var opts = document.querySelectorAll('[role="menuitem"], [role="option"], button');
                                              for (var k = 0; k < opts.length; k++) {
                                                if ((opts[k].innerText || '').toLowerCase().indexOf('neon') !== -1) {
                                                  opts[k].click();
                                                  break;
                                                }
                                              }
                                            }, 350);
                                            break;
                                          }
                                        }
                                      }
                                    }, 900);
                                  } catch(e){}
                                })();
                                """.trimIndent(),
                                null
                            )
                        }
                    }

                    override fun doUpdateVisitedHistory(v: WebView?, url: String?, isReload: Boolean) {
                        val u = url.orEmpty()
                        if (u.contains("gemini.google.com/")) {
                            currentTasksUrl = u
                            saveWebTaskToHistory(activity, u, v?.title)
                        }
                    }
                }
                loadUrl(currentTasksUrl)
            }

            tasksWebView = wv
            webHost.addView(wv)
            webHost.addView(loadTrack)
            root.addView(webHost)
            return
        }

        // ============================================================
        // MODE B (OPTIONAL API KEY): DIRECT GEMINI 4 NEON NATIVE UI
        // ============================================================
        val pkg = StudioCloudBuilder.slugPackage(appName)
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            isFillViewport = true
        }
        dialogScroll = scroll

        val feed = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(20))
            layoutTransition = LayoutTransition().apply {
                enableTransitionType(LayoutTransition.CHANGING)
                setDuration(200L)
            }
        }

        if (messages.isEmpty()) {
            val welcomeWrap = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), dp(24), dp(8), dp(16))
            }
            val logoCircle = LinearLayout(activity).apply {
                gravity = Gravity.CENTER
                background = box(cSurface, 18, cBorder)
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { bottomMargin = dp(16) }
                addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 26, cCoral))
            }
            animateSlideFadeIn(logoCircle, 0L, 12f)
            welcomeWrap.addView(logoCircle)

            val h1 = TextView(activity).apply {
                text = "Gemini 4 Neon"
                setTextColor(cText)
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            animateSlideFadeIn(h1, 40L, 12f)
            welcomeWrap.addView(h1)

            val sub = TextView(activity).apply {
                text = "Direct Neon API mode — plan, code, or autonomously build signed Android APKs."
                setTextColor(cMuted)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(22))
            }
            animateSlideFadeIn(sub, 75L, 10f)
            welcomeWrap.addView(sub)

            starterTasks.forEachIndexed { idx, (iconKind, title, promptText) ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = box(cSurface, 14, cBorder)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(9) }

                    val icoWrap = LinearLayout(activity).apply {
                        gravity = Gravity.CENTER
                        background = box(cElevated, 10)
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) }
                        addView(StudioIcons.view(activity, iconKind, 17, cCoral))
                    }
                    addView(icoWrap)

                    val textCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    textCol.addView(TextView(activity).apply {
                        text = title
                        setTextColor(cText)
                        textSize = 13.5f
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    textCol.addView(TextView(activity).apply {
                        text = promptText
                        setTextColor(cMuted)
                        textSize = 11.5f
                        maxLines = 1
                    })
                    addView(textCol)

                    attachSpringPress(this)
                    setOnClickListener { runGeminiTask(activity, promptText, isDark, onPublished) }
                }
                animateSlideFadeIn(row, 100L + idx * 55L, 14f)
                welcomeWrap.addView(row)
            }
            feed.addView(welcomeWrap)
        } else {
            messages.forEachIndexed { idx, msg ->
                val isNew = idx > lastAnimatedMsgIndex
                if (msg.isUser) {
                    val userRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(14) }
                    }
                    userRow.addView(TextView(activity).apply {
                        text = msg.text
                        setTextColor(cText)
                        textSize = 14f
                        background = box(cElevated, 16, cBorder)
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        maxWidth = (activity.resources.displayMetrics.widthPixels * 0.82f).toInt()
                    })
                    if (isNew) animateSlideFadeIn(userRow, 0L, 12f)
                    feed.addView(userRow)
                } else {
                    val isLiveThinking = isGenerating && idx == messages.lastIndex
                    val agentRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(14) }
                    }
                    val badge = LinearLayout(activity).apply {
                        gravity = Gravity.CENTER
                        background = circle(cSurface, if (msg.isError) cRed else cBorder)
                        layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                            marginEnd = dp(10)
                            topMargin = dp(2)
                        }
                        val ico = StudioIcons.view(
                            activity,
                            if (msg.isError) StudioIcons.Kind.ALERT else StudioIcons.Kind.SPARKLE,
                            13,
                            if (msg.isError) cRed else cCoral
                        )
                        if (isLiveThinking) {
                            ObjectAnimator.ofFloat(ico, View.ROTATION, 0f, 360f).apply {
                                duration = 1800L
                                repeatCount = ValueAnimator.INFINITE
                                start()
                            }
                        }
                        addView(ico)
                    }
                    agentRow.addView(badge)

                    val rightCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val tv = TextView(activity).apply {
                        text = msg.text
                        setTextColor(if (msg.isError) cRed else cText)
                        textSize = 14f
                        setLineSpacing(dp(3).toFloat(), 1f)
                    }
                    if (isLiveThinking) activeStreamTextView = tv
                    rightCol.addView(tv)

                    if (isLiveThinking) {
                        val dotsRow = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, dp(8), 0, 0)
                        }
                        for (k in 0 until 3) {
                            val dot = View(activity).apply {
                                background = circle(cCoral)
                                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) }
                            }
                            startPulseAnim(dot, k * 160L)
                            dotsRow.addView(dot)
                        }
                        rightCol.addView(dotsRow)
                    }
                    agentRow.addView(rightCol)
                    if (isNew) animateSlideFadeIn(agentRow, 30L, 12f)
                    feed.addView(agentRow)
                }
            }
            lastAnimatedMsgIndex = messages.lastIndex
        }

        if (taskSteps.isNotEmpty()) {
            val stepsCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = box(cSurface, 14, cBorder)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(6))
            }
            header.addView(StudioIcons.view(activity, StudioIcons.Kind.LIST_CHECK, 14, cCoral))
            header.addView(TextView(activity).apply {
                text = "Agent Tasks"
                setTextColor(cMuted)
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setPadding(dp(7), 0, 0, 0)
            })
            stepsCard.addView(header)

            taskSteps.forEach { st ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val (ico, col) = when (st.status) {
                    "done" -> StudioIcons.Kind.CHECK to cGreen
                    "error" -> StudioIcons.Kind.ALERT to cRed
                    "running" -> StudioIcons.Kind.SPARKLE to cCoral
                    else -> StudioIcons.Kind.CLOCK to cMuted
                }
                val icoV = StudioIcons.view(activity, ico, 13, col)
                if (st.status == "running") startPulseAnim(icoV)
                row.addView(icoV)
                row.addView(TextView(activity).apply {
                    text = st.label
                    setTextColor(if (st.status == "error") cRed else if (st.status == "pending") cMuted else cText)
                    textSize = 12.5f
                    setPadding(dp(8), 0, 0, 0)
                })
                stepsCard.addView(row)
            }
            feed.addView(stepsCard)
        }

        val code = latestCode
        if (!code.isNullOrBlank()) {
            val lineCount = code.lines().size
            val toolCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = box(cSurface, 14, cBorder)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutTransition = LayoutTransition().apply { setDuration(200L) }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            val fileHeader = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                attachSpringPress(this)
                setOnClickListener {
                    showCodePreview = !showCodePreview
                    refreshFullScreen(activity, isDark, onPublished)
                }
            }
            fileHeader.addView(StudioIcons.view(activity, StudioIcons.Kind.FILE_CODE, 16, cGreen))
            fileHeader.addView(TextView(activity).apply {
                text = "MainActivity.kt"
                setTextColor(cText)
                textSize = 13f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setPadding(dp(8), 0, dp(8), 0)
            })
            fileHeader.addView(TextView(activity).apply {
                text = "$lineCount lines"
                setTextColor(cMuted)
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            fileHeader.addView(
                StudioIcons.view(
                    activity,
                    if (showCodePreview) StudioIcons.Kind.CHEVRON_UP else StudioIcons.Kind.CHEVRON_DOWN,
                    16,
                    cMuted
                )
            )
            toolCard.addView(fileHeader)

            if (showCodePreview) {
                val codePanel = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = box(cCodeBg, 10, cBorder)
                    setPadding(dp(10), dp(8), dp(10), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                val copyRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    attachSpringPress(this)
                    setOnClickListener {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("MainActivity.kt", code))
                        Toast.makeText(activity, "Copied Kotlin source", Toast.LENGTH_SHORT).show()
                    }
                }
                copyRow.addView(StudioIcons.view(activity, StudioIcons.Kind.COPY, 13, cCoral))
                copyRow.addView(TextView(activity).apply {
                    text = "Copy"
                    setTextColor(cCoral)
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(5), 0, 0, 0)
                })
                codePanel.addView(copyRow)
                codePanel.addView(TextView(activity).apply {
                    text = if (code.length > 5000) code.take(5000) + "\n// ... ($lineCount lines)" else code
                    setTextColor(0xFFD6D3CD.toInt())
                    textSize = 10.5f
                    typeface = Typeface.MONOSPACE
                    setPadding(0, dp(6), 0, 0)
                })
                animateSlideFadeIn(codePanel, 0L, 8f)
                toolCard.addView(codePanel)
            }

            if (buildStatusText.isNotBlank()) {
                val fail = buildResult?.status == "failure" || buildStatusText.startsWith("Build failed")
                val ok = buildResult?.status == "success"
                val statusRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = box(cBg, 10, cBorder)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                val stIcon = when {
                    ok -> StudioIcons.Kind.CHECK
                    fail -> StudioIcons.Kind.ALERT
                    else -> StudioIcons.Kind.TERMINAL
                }
                val stColor = when {
                    ok -> cGreen
                    fail -> cRed
                    else -> cCoral
                }
                val iconV = StudioIcons.view(activity, stIcon, 15, stColor)
                if (isBuilding) startPulseAnim(iconV)
                statusRow.addView(iconV)
                statusRow.addView(TextView(activity).apply {
                    text = buildStatusText
                    setTextColor(if (fail) cRed else cText)
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(8), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                toolCard.addView(statusRow)
            }

            val built = buildResult
            if (built?.status == "success" && !built.apkDownloadUrl.isNullOrBlank()) {
                val actionRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(10), 0, 0)
                }
                val installBtn = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = box(cCoral, 10)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                    isEnabled = !isInstalling
                    addView(StudioIcons.view(activity, StudioIcons.Kind.DOWNLOAD, 15, Color.WHITE))
                    addView(TextView(activity).apply {
                        text = if (isInstalling) "Installing..." else "Install APK"
                        setTextColor(Color.WHITE)
                        textSize = 12.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(6), 0, 0, 0)
                    })
                    attachSpringPress(this)
                    setOnClickListener {
                        isInstalling = true
                        refreshFullScreen(activity, isDark, onPublished)
                        StudioCloudBuilder.downloadAndInstallApk(
                            context = activity,
                            buildId = built.buildId,
                            apkUrl = built.apkDownloadUrl,
                            versionName = "1.0.0",
                            onStatus = { st ->
                                buildStatusText = st
                                refreshFullScreen(activity, isDark, onPublished)
                            },
                            onDone = { res ->
                                isInstalling = false
                                res.onFailure { e ->
                                    Toast.makeText(activity, e.message ?: "Install failed", Toast.LENGTH_LONG).show()
                                }
                                refreshFullScreen(activity, isDark, onPublished)
                            }
                        )
                    }
                }
                val publishBtn = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = box(cBg, 10, cBorder)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    isEnabled = !isPublishing
                    addView(StudioIcons.view(activity, StudioIcons.Kind.UPLOAD, 15, cText))
                    addView(TextView(activity).apply {
                        text = if (isPublishing) "Publishing..." else "Publish"
                        setTextColor(cText)
                        textSize = 12.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(6), 0, 0, 0)
                    })
                    attachSpringPress(this)
                    setOnClickListener {
                        isPublishing = true
                        refreshFullScreen(activity, isDark, onPublished)
                        val input = PublishAppInput(
                            name = appName.trim().ifBlank { "Studio App" },
                            packageName = pkg,
                            versionName = "v1.0.0",
                            tab = "apps",
                            category = appCategory,
                            summary = "Built natively with Xcluice Play Studio.",
                            whatsNew = "Initial release built with Xcluice Play Studio.",
                            externalApkOrRepo = built.apkDownloadUrl
                        )
                        DeveloperServerClient.publishApp(
                            context = activity,
                            input = input,
                            onStatus = { st ->
                                buildStatusText = st
                                refreshFullScreen(activity, isDark, onPublished)
                            },
                            onResult = { res ->
                                isPublishing = false
                                res.onSuccess {
                                    Toast.makeText(activity, "$appName is now live on Xcluice Play!", Toast.LENGTH_LONG).show()
                                    fullScreenDialog?.dismiss()
                                    onPublished()
                                }.onFailure { e ->
                                    Toast.makeText(activity, e.message ?: "Publish failed", Toast.LENGTH_LONG).show()
                                }
                                refreshFullScreen(activity, isDark, onPublished)
                            }
                        )
                    }
                }
                actionRow.addView(installBtn)
                actionRow.addView(publishBtn)
                toolCard.addView(actionRow)
            } else {
                val btnRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(10), 0, 0)
                }
                val buildBtn = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = box(if (isBuilding) cMuted else cCoral, 10)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    isEnabled = !isBuilding && !isGenerating
                    addView(StudioIcons.view(activity, StudioIcons.Kind.PLAY, 14, Color.WHITE))
                    addView(TextView(activity).apply {
                        text = if (isBuilding) "Building APK..." else "Build Signed APK"
                        setTextColor(Color.WHITE)
                        textSize = 12.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(7), 0, 0, 0)
                    })
                    attachSpringPress(this)
                    setOnClickListener { triggerCloudBuild(activity, pkg, code, isDark, onPublished) }
                }
                btnRow.addView(buildBtn)
                toolCard.addView(btnRow)
            }
            feed.addView(toolCard)
        }

        scroll.addView(feed)
        root.addView(scroll)

        if (messages.isNotEmpty()) {
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }

        val composerWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
        val composerCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = box(cSurface, 20, cBorder)
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }

        val promptEt = EditText(activity).apply {
            setText(promptDraft)
            setSelection(promptDraft.length)
            hint = "Ask Gemini 4 Neon..."
            setTextColor(cText)
            setHintTextColor(cMuted)
            textSize = 14.5f
            background = null
            minLines = 1
            maxLines = 4
            setPadding(dp(2), dp(4), dp(4), dp(8))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    promptDraft = s?.toString() ?: ""
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        composerCard.addView(promptEt)

        val composerFooter = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val engineChip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(cElevated, 12)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 12, cCoral))
            addView(TextView(activity).apply {
                text = "gemini-4-neon"
                setTextColor(cMuted)
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setPadding(dp(5), 0, 0, 0)
            })
            attachSpringPress(this)
            setOnClickListener {
                showSettingsDialog(activity, isDark) { refreshFullScreen(activity, isDark, onPublished) }
            }
        }
        composerFooter.addView(engineChip)
        composerFooter.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })

        val sendBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = circle(if (isGenerating) cMuted else cCoral)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            isEnabled = !isGenerating
            addView(
                StudioIcons.view(
                    activity,
                    if (isGenerating) StudioIcons.Kind.STOP else StudioIcons.Kind.ARROW_UP,
                    17,
                    Color.WHITE
                )
            )
            attachSpringPress(this)
            setOnClickListener {
                val txt = promptDraft.trim()
                if (txt.isBlank()) {
                    Toast.makeText(activity, "Type a task first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                runGeminiTask(activity, txt, isDark, onPublished)
            }
        }
        composerFooter.addView(sendBtn)
        composerCard.addView(composerFooter)
        composerWrap.addView(composerCard)
        root.addView(composerWrap)
    }

    private fun showSettingsDialog(activity: Activity, isDark: Boolean, onRefresh: () -> Unit) {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val cBg = if (isDark) 0xFF141413.toInt() else 0xFFF7F6F2.toInt()
        val cInput = if (isDark) 0xFF1F1F1D.toInt() else 0xFFFFFFFF.toInt()
        val cBorder = if (isDark) 0xFF2D2D2A.toInt() else 0xFFDDDAD0.toInt()
        val cText = if (isDark) 0xFFECEAE4.toInt() else 0xFF1C1B18.toInt()
        val cMuted = if (isDark) 0xFF8C8980.toInt() else 0xFF6B6860.toInt()
        val cCoral = 0xFFD97757.toInt()

        fun box(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
            GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radiusDp).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }

        val scroll = ScrollView(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = box(cBg, 18, cBorder)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        headerRow.addView(StudioIcons.view(activity, StudioIcons.Kind.SLIDERS, 18, cCoral))
        headerRow.addView(TextView(activity).apply {
            text = "Studio Settings"
            setTextColor(cText)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val closeIcon = StudioIcons.view(activity, StudioIcons.Kind.CLOSE, 18, cMuted).apply {
            attachSpringPress(this)
            setOnClickListener { dialog.dismiss() }
        }
        headerRow.addView(closeIcon)
        root.addView(headerRow)

        root.addView(TextView(activity).apply {
            text = "App Name (for APK builds)"
            setTextColor(cMuted)
            textSize = 12f
        })
        val nameEt = EditText(activity).apply {
            setText(appName)
            hint = "My Studio App"
            setTextColor(cText)
            setHintTextColor(cMuted)
            textSize = 14f
            setSingleLine(true)
            background = box(cInput, 10, cBorder)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
                bottomMargin = dp(12)
            }
        }
        root.addView(nameEt)

        root.addView(TextView(activity).apply {
            text = "Accent Color"
            setTextColor(cMuted)
            textSize = 12f
            setPadding(0, 0, 0, dp(6))
        })
        var chosenAccent = accentColor
        val swatchScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val swatchRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun rebuildSwatches() {
            swatchRow.removeAllViews()
            accentSwatches.forEach { (hex, label) ->
                val sel = hex.equals(chosenAccent, ignoreCase = true)
                val pill = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = box(Color.parseColor(hex), 12, if (sel) Color.WHITE else null)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6)
                    }
                    if (sel) addView(StudioIcons.view(activity, StudioIcons.Kind.CHECK, 12, Color.WHITE))
                    addView(TextView(activity).apply {
                        text = label
                        textSize = 11.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        if (sel) setPadding(dp(4), 0, 0, 0)
                    })
                    attachSpringPress(this)
                    setOnClickListener {
                        chosenAccent = hex
                        rebuildSwatches()
                    }
                }
                swatchRow.addView(pill)
            }
        }
        rebuildSwatches()
        swatchScroll.addView(swatchRow)
        root.addView(swatchScroll)

        root.addView(TextView(activity).apply {
            text = "Optional Gemini 4 Neon API Key (leave blank for Google Gemini Tasks agent)"
            setTextColor(cMuted)
            textSize = 12f
            setPadding(0, dp(14), 0, dp(4))
        })
        val keyEt = EditText(activity).apply {
            setText(StudioGeminiClient.getApiKey(activity))
            hint = "Leave blank to use Google Gemini Tasks"
            setTextColor(cText)
            setHintTextColor(cMuted)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
            background = box(cInput, 10, cBorder)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        root.addView(keyEt)

        val saveBtn = TextView(activity).apply {
            text = "Save Settings"
            setTextColor(Color.WHITE)
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = box(cCoral, 12)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            attachSpringPress(this)
            setOnClickListener {
                appName = nameEt.text.toString().trim().ifBlank { "My Studio App" }
                accentColor = chosenAccent
                StudioGeminiClient.setApiKey(activity, keyEt.text.toString())
                saveCurrentSession(activity)
                dialog.dismiss()
                onRefresh()
            }
        }
        root.addView(saveBtn)

        scroll.addView(root)
        dialog.setContentView(scroll)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()

        root.alpha = 0f
        root.scaleX = 0.93f
        root.scaleY = 0.93f
        root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200L)
            .setInterpolator(DecelerateInterpolator(2.0f)).start()
    }

    private fun runGeminiTask(
        activity: Activity,
        userText: String,
        isDark: Boolean,
        onPublished: () -> Unit
    ) {
        val isFollowUp = messages.isNotEmpty()
        messages.add(StudioChatMsg(isUser = true, text = userText))
        val replyMsg = StudioChatMsg(isUser = false, text = "Running Gemini 4 Neon...")
        messages.add(replyMsg)
        promptDraft = ""
        isGenerating = true

        taskSteps.clear()
        taskSteps.add(StudioTaskStep("Run Gemini 4 Neon task", "running"))
        saveCurrentSession(activity)
        refreshFullScreen(activity, isDark, onPublished)

        val pkg = StudioCloudBuilder.slugPackage(appName)
        val fullPrompt = StudioCloudBuilder.buildAgentTaskPrompt(
            appName = appName.trim().ifBlank { "Studio App" },
            packageName = pkg,
            accentColor = accentColor,
            userRequest = userText,
            isFollowUp = isFollowUp,
            hasExistingCode = !latestCode.isNullOrBlank()
        )

        StudioGeminiClient.streamPrompt(
            activity = activity,
            prompt = fullPrompt,
            meta = geminiMeta,
            onStreamText = { partial ->
                val display = StudioCloudBuilder.stripCodeBlocksForChat(partial)
                replyMsg.text = display
                val tv = activeStreamTextView
                if (tv != null) {
                    tv.text = display
                    dialogScroll?.post { dialogScroll?.fullScroll(View.FOCUS_DOWN) }
                }
            },
            onComplete = { fullText, newMeta ->
                isGenerating = false
                geminiMeta = newMeta
                replyMsg.text = StudioCloudBuilder.stripCodeBlocksForChat(fullText)
                if (taskSteps.isNotEmpty()) taskSteps[0].status = "done"

                val extracted = StudioCloudBuilder.extractKotlinCode(fullText)
                if (!extracted.isNullOrBlank()) {
                    latestCode = extracted
                    buildResult = null
                    taskSteps.add(StudioTaskStep("Write MainActivity.kt (${extracted.lines().size} lines)", "done"))
                    saveCurrentSession(activity)
                    if (DeveloperServerClient.getCurrentDeveloper(activity) != null) {
                        taskSteps.add(StudioTaskStep("Compile signed APK in cloud", "running"))
                        refreshFullScreen(activity, isDark, onPublished)
                        triggerCloudBuild(activity, pkg, extracted, isDark, onPublished)
                        return@streamPrompt
                    } else {
                        buildStatusText = "Ready — tap Build Signed APK"
                    }
                }
                saveCurrentSession(activity)
                refreshFullScreen(activity, isDark, onPublished)
            },
            onError = { err ->
                isGenerating = false
                if (taskSteps.isNotEmpty()) taskSteps[0].status = "error"
                val idx = messages.indexOf(replyMsg)
                if (idx >= 0) {
                    messages[idx] = StudioChatMsg(isUser = false, text = err, isError = true)
                }
                saveCurrentSession(activity)
                refreshFullScreen(activity, isDark, onPublished)
            }
        )
    }

    private fun triggerCloudBuild(
        activity: Activity,
        pkg: String,
        code: String,
        isDark: Boolean,
        onPublished: () -> Unit
    ) {
        isBuilding = true
        buildResult = null
        buildStatusText = "Uploading Kotlin to Xcluice Cloud Builder..."
        refreshFullScreen(activity, isDark, onPublished)

        StudioCloudBuilder.startBuild(
            context = activity,
            appName = appName.trim().ifBlank { "Studio App" },
            packageName = pkg,
            versionName = "1.0.0",
            accentColor = accentColor,
            mainActivityKt = code
        ) { res ->
            res.onSuccess { buildId ->
                activeBuildId = buildId
                buildStatusText = "Queued ($buildId)..."
                refreshFullScreen(activity, isDark, onPublished)
                schedulePoll(activity, buildId, 0, isDark, onPublished)
            }.onFailure { err ->
                isBuilding = false
                buildStatusText = "Build failed: ${err.message ?: "Could not start cloud build"}"
                taskSteps.lastOrNull { it.status == "running" }?.status = "error"
                refreshFullScreen(activity, isDark, onPublished)
            }
        }
    }

    private fun schedulePoll(
        activity: Activity,
        buildId: String,
        attempt: Int,
        isDark: Boolean,
        onPublished: () -> Unit
    ) {
        if (activeBuildId != buildId) return
        if (attempt > 45) {
            isBuilding = false
            buildStatusText = "Build timed out. Tap Build Signed APK to retry."
            taskSteps.lastOrNull { it.status == "running" }?.status = "error"
            refreshFullScreen(activity, isDark, onPublished)
            return
        }
        mainHandler.postDelayed({
            if (activeBuildId != buildId) return@postDelayed
            StudioCloudBuilder.pollBuildStatus(buildId) { res ->
                res.onSuccess { status ->
                    buildResult = status
                    when (status.status) {
                        "success" -> {
                            isBuilding = false
                            autoFixAttempts = 0
                            val sz = StoreCatalog.formatBytes(status.apkSizeBytes)
                            buildStatusText = "Signed APK ready ($sz)"
                            taskSteps.lastOrNull { it.status == "running" }?.status = "done"
                            saveCurrentSession(activity)
                            refreshFullScreen(activity, isDark, onPublished)
                        }
                        "failure" -> {
                            isBuilding = false
                            taskSteps.lastOrNull { it.status == "running" }?.status = "error"
                            buildStatusText = "Build failed:\n${status.errorLog ?: "Compilation error"}"
                            if (autoFixAttempts < 1 && !status.errorLog.isNullOrBlank()) {
                                autoFixAttempts++
                                taskSteps.add(StudioTaskStep("Auto-fixing compiler error with Gemini 4 Neon", "running"))
                                refreshFullScreen(activity, isDark, onPublished)
                                runGeminiTask(
                                    activity,
                                    "Fix this Kotlin Gradle compiler error and return the complete fixed MainActivity.kt:\n${status.errorLog}",
                                    isDark,
                                    onPublished
                                )
                            } else {
                                refreshFullScreen(activity, isDark, onPublished)
                            }
                        }
                        else -> {
                            buildStatusText = when (status.status) {
                                "queued" -> "Waiting for runner... (${attempt * 5}s)"
                                "finalizing" -> "Signing & publishing APK... (${attempt * 5}s)"
                                else -> "Compiling signed APK... (${attempt * 5}s)"
                            }
                            refreshFullScreen(activity, isDark, onPublished)
                            schedulePoll(activity, buildId, attempt + 1, isDark, onPublished)
                        }
                    }
                }.onFailure {
                    schedulePoll(activity, buildId, attempt + 1, isDark, onPublished)
                }
            }
        }, 5000L)
    }
}
