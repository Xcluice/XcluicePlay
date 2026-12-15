package com.xcluice.play

import android.animation.LayoutTransition
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
 * 100% Native Full-Screen Claude Code / OpenCode-style Studio UI powered by:
 * - Default: Google Gemini Tasks agent (https://gemini.google.com/tasks, formerly Spark) + Gemini 4 Neon
 *   running invisibly in a full-viewport background layer behind the opaque native UI (never showing the raw website)
 * - Optional API key: Direct Gemini 4 Neon REST API (gemini-4-neon)
 * - Full native Markdown rendering (headings, bold/italic, inline code, links, lists, tables, blockquotes, copyable code cards)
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
    private var inspectorBar: View? = null
    private var dialogScroll: ScrollView? = null
    private var activeStreamTextView: TextView? = null
    private var lastAnimatedMsgIndex = -1
    private var autoOpenedOnce = false
    private var composerInput: EditText? = null
    private var welcomeAnimated = false
    private var lastStepCount = 0
    private var lastFeedSize = 0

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
        Triple(StudioIcons.Kind.SPARKLE, "Run a deep research task", "Research the best lightweight offline-first architecture for Android apps in 2026 and summarize pros and cons"),
        Triple(StudioIcons.Kind.TERMINAL, "Build & ship an Android app", "Build a sleek Pomodoro focus timer Android app with session history and smooth animations"),
        Triple(StudioIcons.Kind.LIST_CHECK, "Plan a step-by-step workflow", "Create a concrete step-by-step launch plan for an indie Android app with zero marketing budget")
    )

    private fun attachSpringPress(v: View) = Motion.press(v)

    private fun animateSlideFadeIn(v: View, delayMs: Long = 0L, dyDp: Float = 14f) {
        val d = v.resources.displayMetrics.density
        v.alpha = 0f
        v.translationY = dyDp * d
        v.scaleX = 0.92f
        v.scaleY = 0.92f
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(delayMs)
            .setDuration(420L)
            .setInterpolator(OvershootInterpolator(1.5f))
            .start()
    }

    private fun startPulseAnim(v: View, delayMs: Long = 0L) {
        Motion.loop(v, 560L, delayMs, reverse = true) {
            v.alpha = 0.28f + 0.72f * it
            v.scaleX = 0.8f + 0.3f * it
            v.scaleY = 0.8f + 0.3f * it
        }
    }

    /** Temporarily reveals the background Gemini Tasks WebView so the user can dismiss any Google prompt or sign-in gate, then return to native Studio. */
    private fun toggleBackgroundInspector(activity: Activity, isDark: Boolean, show: Boolean, onPublished: () -> Unit) {
        val frame = dialogFrame ?: return
        val ws = mainWorkspace ?: return
        if (!show) {
            inspectorBar?.let { frame.removeView(it) }
            inspectorBar = null
            ws.visibility = View.VISIBLE
            refreshFullScreen(activity, isDark, onPublished)
            return
        }
        if (inspectorBar != null) return
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val cCoral = if (isDark) 0xFFD97757.toInt() else 0xFFC56141.toInt()

        ws.visibility = View.GONE
        val backPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(cCoral)
                cornerRadius = dp(20).toFloat()
            }
            elevation = dp(8).toFloat()
            setPadding(dp(14), dp(9), dp(14), dp(9))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(12)
                marginEnd = dp(12)
            }
            addView(StudioIcons.view(activity, StudioIcons.Kind.BACK, 15, Color.WHITE))
            addView(TextView(activity).apply {
                text = "Back to Studio"
                setTextColor(Color.WHITE)
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(6), 0, 0, 0)
            })
            attachSpringPress(this)
            setOnClickListener { toggleBackgroundInspector(activity, isDark, false, onPublished) }
        }
        inspectorBar = backPill
        frame.addView(backPill)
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
            text = "Native full-screen agent workspace powered by Google Gemini Tasks (formerly Spark) & Gemini 4 Neon in the background."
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
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = if (isDark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }

        val frame = FrameLayout(activity).apply {
            setBackgroundColor(cBg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Index 0: Full-viewport background Google Gemini Tasks engine (hidden completely behind opaque native workspace)
        if (!StudioGeminiClient.isUsingDirectApi(activity)) {
            StudioGeminiClient.attachBackgroundHost(
                activity,
                frame,
                geminiMeta.cid.ifBlank { StudioGeminiClient.GEMINI_TASKS_URL }
            )
        }

        // Index 1: 100% Opaque Native Claude Code / OpenCode Workspace on top
        val workspace = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        frame.addView(workspace)

        dialogFrame = frame
        mainWorkspace = workspace
        inspectorBar = null
        fullScreenDialog = dialog
        sidebarOpen = false

        dialog.setOnDismissListener {
            haltGeneration(activity)
            composerInput = null
            welcomeAnimated = false
            StudioGeminiClient.detachBackgroundHost()
            fullScreenDialog = null
            dialogFrame = null
            mainWorkspace = null
            inspectorBar = null
            dialogScroll = null
            activeStreamTextView = null
            sidebarScrim = null
            sidebarDrawer = null
            sidebarOpen = false
        }

        dialog.setContentView(frame)
        rebuildFullScreen(activity, isDark, onPublished)
        dialog.show()
        animateSlideFadeIn(workspace, 0L, 32f)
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
            isClickable = true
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
                refreshFullScreen(activity, isDark, onPublished)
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
                text = "No past tasks yet.\nRun your first Gemini Task and it will save here automatically."
                setTextColor(cMuted)
                textSize = 12.5f
                setPadding(dp(4), dp(16), dp(4), dp(16))
            })
        } else {
            saved.forEachIndexed { idx, s ->
                val isCurrent = s.id == currentSessionId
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
                            s.messages.isNotEmpty() -> "${s.messages.size} msgs"
                            else -> "Gemini Task"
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
                            if (s.id == currentSessionId) haltGeneration(activity)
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
                        haltGeneration(activity)
                        loadSavedSession(s)
                        if (s.meta.cid.startsWith("https://")) {
                            StudioGeminiClient.loadTaskUrl(s.meta.cid)
                        }
                        toggleSidebar(activity, isDark, false, onPublished)
                        refreshFullScreen(activity, isDark, onPublished)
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

    /** Cancels whatever is generating and leaves the chat in a finished state. */
    private fun haltGeneration(context: Context) {
        if (!isGenerating) return
        StudioGeminiClient.stopActiveTask()
        isGenerating = false
        for (st in taskSteps) {
            if (st.status == "running") st.status = "error"
        }
        val last = messages.lastOrNull()
        if (last != null && !last.isUser && last.text.startsWith("Starting Google Gemini Task")) {
            last.text = "Task stopped."
        }
        saveCurrentSession(context)
    }

    /** Keeps the background engine in step with the API-key setting. */
    private fun syncEngine(activity: Activity) {
        val frame = dialogFrame ?: return
        if (StudioGeminiClient.isUsingDirectApi(activity)) {
            if (StudioGeminiClient.hasBackgroundHost()) {
                haltGeneration(activity)
                StudioGeminiClient.detachBackgroundHost()
            }
        } else if (!StudioGeminiClient.hasBackgroundHost()) {
            haltGeneration(activity)
            StudioGeminiClient.attachBackgroundHost(
                activity,
                frame,
                geminiMeta.cid.ifBlank { StudioGeminiClient.GEMINI_TASKS_URL }
            )
        }
    }

    private fun saveCurrentSession(context: Context) {
        if (messages.isEmpty()) return
        val firstUser = messages.firstOrNull { it.isUser }?.text?.trim().orEmpty()
        val title = geminiMeta.contextToken
            .replace(" - Google Gemini", "")
            .replace("Google Gemini", "")
            .trim()
            .ifBlank { firstUser.take(42).ifBlank { appName.ifBlank { "Gemini Task" } } }
        val built = buildResult
        StudioSessionStore.upsert(
            context,
            StudioSavedSession(
                id = currentSessionId,
                title = title.take(44),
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
        isInstalling = false
        activeBuildId = null
        autoFixAttempts = 0
        showCodePreview = false
        welcomeAnimated = false
        restoreApiHistory(s)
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

    private fun restoreApiHistory(s: StudioSavedSession) {
        val turns = ArrayList<Pair<String, String>>()
        var pending: String? = null
        for (m in s.messages) {
            if (m.isUser) {
                pending = m.text
            } else {
                val question = pending
                if (question != null && !m.isError) {
                    turns.add("user" to question)
                    turns.add("model" to m.text)
                }
                pending = null
            }
        }
        val code = s.latestCode
        if (!code.isNullOrBlank() && turns.isNotEmpty()) {
            val last = turns.removeAt(turns.lastIndex)
            turns.add("model" to "${last.second}\n```kotlin\n$code\n```")
        }
        StudioGeminiClient.restoreHistory(turns)
    }

    private fun startNewSession(activity: Activity) {
        haltGeneration(activity)
        welcomeAnimated = false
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

    private fun isAppBuildPrompt(text: String): Boolean {
        val low = text.lowercase()
        return low.contains("android app") ||
            low.contains("build an app") ||
            low.contains("build a ") && low.contains(" app") ||
            low.contains("create an app") ||
            low.contains("make an app") ||
            low.contains("apk") ||
            low.contains("mainactivity") ||
            !latestCode.isNullOrBlank()
    }

    private fun upsertTaskStep(label: String, status: String) {
        if (status == "running") {
            for (st in taskSteps) {
                if (st.status == "running" && !st.label.equals(label, ignoreCase = true)) {
                    st.status = "done"
                }
            }
        }
        val existing = taskSteps.indexOfFirst { it.label.equals(label, ignoreCase = true) }
        if (existing >= 0) {
            taskSteps[existing].status = status
        } else {
            taskSteps.add(StudioTaskStep(label, status))
            if (taskSteps.size > 8) taskSteps.removeAt(0)
        }
    }

    private fun rebuildFullScreen(activity: Activity, isDark: Boolean, onPublished: () -> Unit) {
        val root = mainWorkspace ?: return
        val hadFocus = composerInput?.hasFocus() == true
        val caret = composerInput?.selectionStart ?: 0
        val oldScroll = dialogScroll
        val oldY = oldScroll?.scrollY ?: 0
        val oldContent = oldScroll?.getChildAt(0)
        val wasAtBottom = oldScroll == null || oldContent == null ||
            oldY >= oldContent.height - oldScroll.height - (48 * activity.resources.displayMetrics.density).toInt()
        val grew = messages.size != lastFeedSize
        lastFeedSize = messages.size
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
        val signedIn = StudioGeminiClient.isSignedIn(activity)
        val pkg = StudioCloudBuilder.slugPackage(appName)

        // 1. PINNED COMPACT TOP BAR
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
            text = if (useDirectApi) "gemini-4-neon · direct api" else "gemini 4 neon · tasks agent"
            setTextColor(cMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
        })
        topBar.addView(projectCol)

        // Neon status pill (tappable to sign in if disconnected)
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
                background = circle(if (signedIn) cGreen else cCoral)
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) }
            })
            addView(TextView(activity).apply {
                text = if (signedIn) "Neon" else "Sign in"
                setTextColor(cText)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
            })
            attachSpringPress(this)
            setOnClickListener {
                if (!signedIn) {
                    StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                        refreshFullScreen(activity, isDark, onPublished)
                    }
                } else {
                    Toast.makeText(activity, "Gemini Tasks · Gemini 4 Neon active", Toast.LENGTH_SHORT).show()
                }
            }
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
                refreshFullScreen(activity, isDark, onPublished)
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
                showSettingsDialog(activity, isDark, onPublished) {
                    syncEngine(activity)
                    refreshFullScreen(activity, isDark, onPublished)
                }
            }
        }
        topBar.addView(settingsBtn)
        root.addView(topBar)

        root.addView(View(activity).apply {
            setBackgroundColor(cBorder)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        // 2. NATIVE AGENT FEED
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
                setPadding(dp(8), dp(20), dp(8), dp(16))
            }
            val animateWelcome = !welcomeAnimated
            val hero = OrbitHeroView(activity, cText, cCoral).apply {
                layoutParams = LinearLayout.LayoutParams(dp(128), dp(128)).apply { bottomMargin = dp(10) }
            }
            if (animateWelcome) Motion.pop(hero)
            welcomeWrap.addView(hero)

            val h1 = ShimmerTextView(activity, cText, cCoral).apply {
                text = "Gemini Tasks"
                textSize = 24f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            if (animateWelcome) animateSlideFadeIn(h1, 90L, 18f)
            welcomeWrap.addView(h1)

            val sub = TextView(activity).apply {
                setTextColor(cMuted)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(18))
            }
            val subText = "Running Google's Gemini Tasks agent (formerly Spark) on Gemini 4 Neon in the background."
            if (animateWelcome) Motion.typewriter(sub, subText, 220L) else sub.text = subText
            welcomeWrap.addView(sub)

            if (!signedIn && !useDirectApi) {
                val signInBanner = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = box(cSurface, 14, cCoral)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(14) }
                    addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 18, cCoral))
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(10), 0, dp(8), 0)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(TextView(activity).apply {
                        text = "Sign in to Google to activate Gemini Tasks"
                        setTextColor(cText)
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    col.addView(TextView(activity).apply {
                        text = "One-time sign-in using your real device session"
                        setTextColor(cMuted)
                        textSize = 11.5f
                    })
                    addView(col)
                    addView(TextView(activity).apply {
                        text = "Sign in"
                        setTextColor(Color.WHITE)
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        background = box(cCoral, 10)
                        setPadding(dp(12), dp(7), dp(12), dp(7))
                    })
                    attachSpringPress(this)
                    setOnClickListener {
                        StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                            refreshFullScreen(activity, isDark, onPublished)
                        }
                    }
                }
                if (animateWelcome) Motion.enter(signInBanner, 0, 180L)
                welcomeWrap.addView(signInBanner)
            }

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
                if (animateWelcome) Motion.enter(row, idx, 260L)
                welcomeWrap.addView(row)
            }
            welcomeAnimated = true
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
                            Motion.loop(ico, 1800L) {
                                ico.rotation = it * 360f
                                val beat = 1f + 0.25f * kotlin.math.sin(it * 4f * Math.PI).toFloat()
                                ico.scaleX = beat
                                ico.scaleY = beat
                            }
                        }
                        addView(ico)
                    }
                    agentRow.addView(badge)

                    val rightCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    if (msg.isError) {
                        rightCol.addView(TextView(activity).apply {
                            text = msg.text
                            setTextColor(cRed)
                            textSize = 13.5f
                            setLineSpacing(dp(3).toFloat(), 1f)
                        })
                        if (!useDirectApi) {
                            val inspectBtn = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                background = box(cSurface, 10, cBorder)
                                setPadding(dp(10), dp(6), dp(10), dp(6))
                                layoutParams = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT
                                ).apply { topMargin = dp(8) }
                                addView(StudioIcons.view(activity, StudioIcons.Kind.TERMINAL, 13, cCoral))
                                addView(TextView(activity).apply {
                                    text = "Inspect Page"
                                    setTextColor(cText)
                                    textSize = 12f
                                    typeface = Typeface.DEFAULT_BOLD
                                    setPadding(dp(6), 0, 0, 0)
                                })
                                attachSpringPress(this)
                                setOnClickListener {
                                    toggleBackgroundInspector(activity, isDark, true, onPublished)
                                }
                            }
                            rightCol.addView(inspectBtn)
                        }
                    } else if (isLiveThinking) {
                        val tv = TextView(activity).apply {
                            text = StudioMarkdown.formatStreaming(msg.text, isDark, cText, cMuted, cCoral, cCodeBg)
                            setTextColor(cText)
                            setLinkTextColor(cCoral)
                            textSize = 14f
                            setLineSpacing(dp(3).toFloat(), 1f)
                        }
                        activeStreamTextView = tv
                        rightCol.addView(tv)

                        rightCol.addView(WaveLoaderView(activity, cCoral).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(52), dp(18)).apply { topMargin = dp(8) }
                        })
                    } else {
                        StudioMarkdown.renderInto(
                            activity = activity,
                            parent = rightCol,
                            markdown = msg.text,
                            isDark = isDark,
                            textColor = cText,
                            mutedColor = cMuted,
                            accentColor = cCoral,
                            surfaceColor = cSurface,
                            codeBgColor = cCodeBg,
                            borderColor = cBorder
                        )
                    }
                    agentRow.addView(rightCol)
                    if (isNew) animateSlideFadeIn(agentRow, 30L, 12f)
                    feed.addView(agentRow)
                }
            }
            lastAnimatedMsgIndex = messages.lastIndex
        }

        // Live Gemini Tasks Steps Card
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
                text = "Gemini Tasks · Neon"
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
                if (stepsCard.childCount - 2 >= lastStepCount) Motion.enter(row)
            }
            feed.addView(stepsCard)
        }

        // Collapsible Kotlin Code & APK Cloud Builder Card (when Gemini returns an Android app)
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

        lastStepCount = taskSteps.size
        scroll.addView(feed)
        val stage = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        stage.addView(ParticleFieldView(activity, cText))
        scroll.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        stage.addView(scroll)
        root.addView(stage)

        if (messages.isNotEmpty()) {
            scroll.post {
                if (wasAtBottom || grew) scroll.fullScroll(View.FOCUS_DOWN) else scroll.scrollTo(0, oldY)
            }
        }

        // 3. PINNED BOTTOM COMPOSER (Claude Code / OpenCode style)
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
            hint = "Give Gemini Tasks a task..."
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
                text = if (useDirectApi) "gemini-4-neon · api" else "tasks · gemini 4 neon"
                setTextColor(cMuted)
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setPadding(dp(5), 0, 0, 0)
            })
            attachSpringPress(this)
            setOnClickListener {
                showSettingsDialog(activity, isDark, onPublished) {
                    syncEngine(activity)
                    refreshFullScreen(activity, isDark, onPublished)
                }
            }
        }
        composerFooter.addView(engineChip)
        composerFooter.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })

        val sendBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = circle(if (isGenerating) cRed else cCoral)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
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
                if (isGenerating) {
                    haltGeneration(activity)
                    upsertTaskStep("Task stopped", "error")
                    refreshFullScreen(activity, isDark, onPublished)
                    return@setOnClickListener
                }
                val txt = promptDraft.trim()
                if (txt.isBlank()) {
                    Toast.makeText(activity, "Type a task first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val arrow = getChildAt(0)
                arrow.animate()
                    .translationY(-dp(30).toFloat())
                    .alpha(0f)
                    .setDuration(180L)
                    .start()
                promptDraft = ""
                // Posted on the handler so a rebuild during the animation cannot drop the message.
                mainHandler.postDelayed({ runGeminiTask(activity, txt, isDark, onPublished) }, 180L)
            }
        }
        composerFooter.addView(sendBtn)
        composerCard.addView(composerFooter)
        val beam = BeamFrame(activity, isGenerating, cCoral, 20f)
        beam.addView(composerCard)
        composerWrap.addView(beam)
        root.addView(composerWrap)

        composerInput = promptEt
        if (hadFocus) {
            promptEt.requestFocus()
            promptEt.setSelection(caret.coerceIn(0, promptEt.text.length))
        }
    }

    private fun showSettingsDialog(activity: Activity, isDark: Boolean, onPublished: () -> Unit, onRefresh: () -> Unit) {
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
        val cRed = 0xFFEF4444.toInt()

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
            text = "Optional Gemini 4 Neon API Key (leave blank for background Google Gemini Tasks)"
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
                bottomMargin = dp(12)
            }
        }
        root.addView(keyEt)

        // Inspect background Gemini Tasks page (for checking Google prompts or onboarding gates)
        if (!StudioGeminiClient.isUsingDirectApi(activity)) {
            val inspectBgBtn = TextView(activity).apply {
                text = "Inspect Background Gemini Tasks Page"
                setTextColor(cText)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = box(cInput, 12, cBorder)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
                attachSpringPress(this)
                setOnClickListener {
                    dialog.dismiss()
                    toggleBackgroundInspector(activity, isDark, true, onPublished)
                }
            }
            root.addView(inspectBgBtn)
        }

        // Google account action button
        val signedIn = StudioGeminiClient.isSignedIn(activity)
        val authBtn = TextView(activity).apply {
            text = if (signedIn) "Sign out of Google Gemini Tasks" else "Sign in to Google Gemini Tasks"
            setTextColor(if (signedIn) cRed else cText)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = box(cInput, 12, cBorder)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
            attachSpringPress(this)
            setOnClickListener {
                dialog.dismiss()
                if (signedIn) {
                    StudioGeminiClient.signOut(activity)
                    Toast.makeText(activity, "Signed out of Google Gemini Tasks", Toast.LENGTH_SHORT).show()
                    onRefresh()
                } else {
                    StudioGeminiClient.showGoogleSignInDialog(activity, isDark) { onRefresh() }
                }
            }
        }
        root.addView(authBtn)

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
        onPublished: () -> Unit,
        isAutoFix: Boolean = false
    ) {
        if (isGenerating) return
        if (!isAutoFix) autoFixAttempts = 0
        if (!StudioGeminiClient.isUsingDirectApi(activity) && !StudioGeminiClient.isSignedIn(activity)) {
            promptDraft = userText
            StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                refreshFullScreen(activity, isDark, onPublished)
                runGeminiTask(activity, userText, isDark, onPublished)
            }
            return
        }

        val cText = if (isDark) 0xFFECEAE4.toInt() else 0xFF1C1B18.toInt()
        val cMuted = if (isDark) 0xFF8C8980.toInt() else 0xFF6B6860.toInt()
        val cCoral = if (isDark) 0xFFD97757.toInt() else 0xFFC56141.toInt()
        val cCodeBg = 0xFF090908.toInt()

        val isFollowUp = messages.isNotEmpty()
        val buildingApp = isAppBuildPrompt(userText)
        messages.add(StudioChatMsg(isUser = true, text = userText))
        val replyMsg = StudioChatMsg(isUser = false, text = "Starting Google Gemini Task (Neon)...")
        messages.add(replyMsg)
        promptDraft = ""
        isGenerating = true

        taskSteps.clear()
        taskSteps.add(StudioTaskStep("Connecting to Gemini Tasks · Neon", "running"))
        saveCurrentSession(activity)
        refreshFullScreen(activity, isDark, onPublished)

        val pkg = StudioCloudBuilder.slugPackage(appName)
        val promptToSend = if (buildingApp) {
            StudioCloudBuilder.buildAgentTaskPrompt(
                appName = appName.trim().ifBlank { "Studio App" },
                packageName = pkg,
                accentColor = accentColor,
                userRequest = userText,
                isFollowUp = isFollowUp,
                hasExistingCode = !latestCode.isNullOrBlank()
            )
        } else {
            userText
        }

        StudioGeminiClient.streamPrompt(
            activity = activity,
            prompt = promptToSend,
            meta = geminiMeta,
            onStep = { stepLabel, status ->
                upsertTaskStep(stepLabel, status)
                refreshFullScreen(activity, isDark, onPublished)
            },
            onStreamText = { partial ->
                val display = if (buildingApp && StudioCloudBuilder.extractKotlinCode(partial) != null) {
                    StudioCloudBuilder.stripCodeBlocksForChat(partial)
                } else {
                    partial
                }
                replyMsg.text = display
                val tv = activeStreamTextView
                if (tv != null) {
                    tv.text = StudioMarkdown.formatStreaming(display, isDark, cText, cMuted, cCoral, cCodeBg)
                    dialogScroll?.post { dialogScroll?.fullScroll(View.FOCUS_DOWN) }
                }
            },
            onComplete = { fullText, newMeta ->
                isGenerating = false
                geminiMeta = newMeta
                val extracted = StudioCloudBuilder.extractKotlinCode(fullText)
                replyMsg.text = if (!extracted.isNullOrBlank()) {
                    StudioCloudBuilder.stripCodeBlocksForChat(fullText)
                } else {
                    fullText
                }
                for (st in taskSteps) {
                    if (st.status == "running") st.status = "done"
                }

                if (!extracted.isNullOrBlank()) {
                    latestCode = extracted
                    buildResult = null
                    upsertTaskStep("Write MainActivity.kt (${extracted.lines().size} lines)", "done")
                    saveCurrentSession(activity)
                    if (DeveloperServerClient.getCurrentDeveloper(activity) != null) {
                        upsertTaskStep("Compile signed APK in cloud", "running")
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
            onAuthRequired = {
                isGenerating = false
                upsertTaskStep("Google sign-in required", "error")
                val idx = messages.indexOf(replyMsg)
                if (idx >= 0) {
                    messages[idx] = StudioChatMsg(
                        isUser = false,
                        text = "Sign in to your Google account to run Gemini Tasks.",
                        isError = true
                    )
                }
                refreshFullScreen(activity, isDark, onPublished)
                StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                    refreshFullScreen(activity, isDark, onPublished)
                }
            },
            onError = { err ->
                isGenerating = false
                for (st in taskSteps) {
                    if (st.status == "running") st.status = "error"
                }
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
        val sessionAtStart = currentSessionId

        StudioCloudBuilder.startBuild(
            context = activity,
            appName = appName.trim().ifBlank { "Studio App" },
            packageName = pkg,
            versionName = "1.0.0",
            accentColor = accentColor,
            mainActivityKt = code
        ) { res ->
            if (sessionAtStart != currentSessionId) return@startBuild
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
                            dialogFrame?.let { Motion.burst(it) }
                        }
                        "failure" -> {
                            isBuilding = false
                            taskSteps.lastOrNull { it.status == "running" }?.status = "error"
                            buildStatusText = "Build failed:\n${status.errorLog ?: "Compilation error"}"
                            if (autoFixAttempts < 1 && !isGenerating && !status.errorLog.isNullOrBlank()) {
                                autoFixAttempts++
                                upsertTaskStep("Auto-fixing compiler error with Gemini 4 Neon", "running")
                                refreshFullScreen(activity, isDark, onPublished)
                                runGeminiTask(
                                    activity,
                                    "Fix this Kotlin Gradle compiler error and return the complete fixed MainActivity.kt:\n${status.errorLog}",
                                    isDark,
                                    onPublished,
                                    isAutoFix = true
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
