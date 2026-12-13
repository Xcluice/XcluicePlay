package com.xcluice.play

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
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

data class StudioChatMsg(
    val isUser: Boolean,
    var text: String,
    val isError: Boolean = false
)

/**
 * Full-screen agent workspace modeled after open-source OpenCode Web & Claude Code UI:
 * - Pinned top bar with vector Back, project path, connection status dot, New Session, and Settings
 * - Full-height scrollable conversation & collapsible tool-call stream (File Write + Cloud Gradle Build)
 * - Pinned bottom floating composer with inline vector Send/Stop controls
 * - Zero unicode icon glyphs (100% crisp custom vector drawables via StudioIcons)
 */
object StudioTabController {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var appName = "My Studio App"
    private var appCategory = "Tools"
    private var accentColor = "#D97757"
    private var promptDraft = ""
    private var geminiMeta = StudioGeminiMeta()
    private val messages = ArrayList<StudioChatMsg>()
    private var latestCode: String? = null
    private var showCodePreview = false
    private var isGenerating = false

    private var activeBuildId: String? = null
    private var buildStatusText: String = ""
    private var buildResult: StudioBuildResult? = null
    private var isBuilding = false
    private var isInstalling = false
    private var isPublishing = false

    private var fullScreenDialog: Dialog? = null
    private var dialogRoot: LinearLayout? = null
    private var dialogScroll: ScrollView? = null
    private var autoOpenedOnce = false

    private val accentSwatches = listOf(
        "#D97757" to "Coral",
        "#01875F" to "Emerald",
        "#0284C7" to "Ocean",
        "#4F46E5" to "Indigo",
        "#D97706" to "Amber",
        "#18181B" to "Mono"
    )

    private val starterPrompts = listOf(
        Triple(StudioIcons.Kind.CLOCK, "Pomodoro Focus Timer", "Build a sleek Pomodoro focus timer with session stats and vibration alert"),
        Triple(StudioIcons.Kind.GRID, "Scientific Calculator", "Build a dark scientific calculator with history and haptic feedback"),
        Triple(StudioIcons.Kind.LIST_CHECK, "Daily Habit Tracker", "Build a daily habit tracker with streaks and local persistence")
    )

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

        // Clean launcher card in Me -> Studio tab (plus auto-opens full-screen workspace)
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = box(cCard, 18, cBorder)
            setPadding(dp(18), dp(20), dp(18), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16)
            }
        }

        val badgeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconBadge = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cCoral, 12)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
            addView(StudioIcons.view(activity, StudioIcons.Kind.TERMINAL, 20, Color.WHITE))
        }
        badgeRow.addView(iconBadge)

        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "Xcluice Studio"
            setTextColor(cText)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(activity).apply {
            text = "${appName.ifBlank { "My Studio App" }} · ${if (StudioGeminiClient.isSignedIn(activity)) "Gemini Ready" else "Sign in required"}"
            setTextColor(if (StudioGeminiClient.isSignedIn(activity)) cGreen else cMuted)
            textSize = 12.5f
        })
        badgeRow.addView(titleCol)
        card.addView(badgeRow)

        card.addView(TextView(activity).apply {
            text = "Full-screen AI coding workspace for building, compiling, and publishing native Android APKs."
            setTextColor(cMuted)
            textSize = 13.5f
            setPadding(0, dp(12), 0, dp(16))
        })

        val openBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = box(cCoral, 14)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 16, Color.WHITE))
            addView(TextView(activity).apply {
                text = "Open Full-Screen Studio"
                setTextColor(Color.WHITE)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), 0, 0, 0)
            })
            setOnClickListener {
                openFullScreen(activity, isDark, onPublished)
            }
        }
        card.addView(openBtn)
        container.addView(card)

        // Automatically open the full-screen workspace the first time user enters Me -> Studio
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

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        dialogRoot = root
        fullScreenDialog = dialog
        dialog.setOnDismissListener {
            fullScreenDialog = null
            dialogRoot = null
            dialogScroll = null
        }

        dialog.setContentView(root)
        rebuildFullScreen(activity, isDark, onPublished)
        dialog.show()
    }

    private fun refreshFullScreen(activity: Activity, isDark: Boolean, onPublished: () -> Unit) {
        if (fullScreenDialog?.isShowing == true) {
            rebuildFullScreen(activity, isDark, onPublished)
        }
    }

    private fun rebuildFullScreen(activity: Activity, isDark: Boolean, onPublished: () -> Unit) {
        val root = dialogRoot ?: return
        root.removeAllViews()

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

        val signedIn = StudioGeminiClient.isSignedIn(activity)
        val pkg = StudioCloudBuilder.slugPackage(appName)
        val slug = pkg.substringAfterLast('.')

        // ============================================================
        // 1. PINNED TOP BAR (OpenCode / Claude Code mobile header)
        // ============================================================
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cBg)
            setPadding(dp(12), dp(12), dp(12), dp(10))
        }

        val backBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cSurface, 10, cBorder)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(10) }
            addView(StudioIcons.view(activity, StudioIcons.Kind.BACK, 18, cText))
            setOnClickListener { fullScreenDialog?.dismiss() }
        }
        topBar.addView(backBtn)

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
            text = appName.ifBlank { "My Studio App" }
            setTextColor(cText)
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setSingleLine(true)
            setPadding(dp(6), 0, 0, 0)
        })
        projectCol.addView(titleRow)
        projectCol.addView(TextView(activity).apply {
            text = "studio/$slug"
            setTextColor(cMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
        })
        topBar.addView(projectCol)

        // Connection status pill (dot View + label, zero unicode)
        val connPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(cSurface, 14, if (signedIn) cBorder else cCoral)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            addView(View(activity).apply {
                background = circle(if (signedIn) cGreen else cCoral)
                layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
            })
            addView(TextView(activity).apply {
                text = if (signedIn) "Gemini" else "Connect"
                setTextColor(if (signedIn) cText else cCoral)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
            })
            setOnClickListener {
                StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                    Toast.makeText(activity, "Google Gemini connected", Toast.LENGTH_SHORT).show()
                    refreshFullScreen(activity, isDark, onPublished)
                }
            }
        }
        topBar.addView(connPill)

        // New Session (+) icon button
        val newBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cSurface, 10, cBorder)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) }
            addView(StudioIcons.view(activity, StudioIcons.Kind.PLUS, 16, cMuted))
            setOnClickListener {
                clearSession(activity) { refreshFullScreen(activity, isDark, onPublished) }
            }
        }
        topBar.addView(newBtn)

        // Settings (Sliders) icon button
        val settingsBtn = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = box(cSurface, 10, cBorder)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            addView(StudioIcons.view(activity, StudioIcons.Kind.SLIDERS, 16, cMuted))
            setOnClickListener {
                showSettingsDialog(activity, isDark) { refreshFullScreen(activity, isDark, onPublished) }
            }
        }
        topBar.addView(settingsBtn)
        root.addView(topBar)

        // Subtle 1dp top divider
        root.addView(View(activity).apply {
            setBackgroundColor(cBorder)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        // ============================================================
        // 2. FULL-HEIGHT SCROLLABLE AGENT WORKSPACE
        // ============================================================
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            isFillViewport = true
        }
        dialogScroll = scroll

        val feed = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(20))
        }

        if (messages.isEmpty()) {
            // Centered OpenCode / Claude Mobile welcome canvas
            val welcomeWrap = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), dp(28), dp(8), dp(16))
            }

            val logoCircle = LinearLayout(activity).apply {
                gravity = Gravity.CENTER
                background = box(cSurface, 18, cBorder)
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { bottomMargin = dp(16) }
                addView(StudioIcons.view(activity, StudioIcons.Kind.SPARKLE, 26, cCoral))
            }
            welcomeWrap.addView(logoCircle)

            welcomeWrap.addView(TextView(activity).apply {
                text = "What are we building?"
                setTextColor(cText)
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            })
            welcomeWrap.addView(TextView(activity).apply {
                text = "Native Kotlin codegen, cloud Gradle build, and 1-tap APK install."
                setTextColor(cMuted)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(22))
            })

            starterPrompts.forEach { (iconKind, title, promptText) ->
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

                    setOnClickListener {
                        if (!StudioGeminiClient.isSignedIn(activity)) {
                            StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                                sendPromptToGemini(activity, promptText) {
                                    refreshFullScreen(activity, isDark, onPublished)
                                }
                            }
                        } else {
                            sendPromptToGemini(activity, promptText) {
                                refreshFullScreen(activity, isDark, onPublished)
                            }
                        }
                    }
                }
                welcomeWrap.addView(row)
            }
            feed.addView(welcomeWrap)
        } else {
            // Conversation & Agent Response Stream
            messages.forEachIndexed { idx, msg ->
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
                    feed.addView(userRow)
                } else {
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
                        addView(
                            StudioIcons.view(
                                activity,
                                if (msg.isError) StudioIcons.Kind.ALERT else StudioIcons.Kind.SPARKLE,
                                13,
                                if (msg.isError) cRed else cCoral
                            )
                        )
                    }
                    agentRow.addView(badge)

                    agentRow.addView(TextView(activity).apply {
                        text = msg.text
                        setTextColor(if (msg.isError) cRed else cText)
                        textSize = 14f
                        setLineSpacing(dp(3).toFloat(), 1f)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    feed.addView(agentRow)
                }
            }
        }

        // Collapsible Agent Tool Card: File Write + Cloud Build
        val code = latestCode
        if (!code.isNullOrBlank()) {
            val lineCount = code.lines().size
            val toolCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = box(cSurface, 14, cBorder)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }

            // Tool Header: [FileCode] MainActivity.kt · N lines [Chevron]
            val fileHeader = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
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
                toolCard.addView(codePanel)
            }

            // Build Terminal Status Row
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
                statusRow.addView(StudioIcons.view(activity, stIcon, 15, stColor))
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

            // Action Buttons (Vector Icons + Labels)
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
                    setOnClickListener {
                        triggerCloudBuild(activity, pkg, code) {
                            refreshFullScreen(activity, isDark, onPublished)
                        }
                    }
                }
                btnRow.addView(buildBtn)

                if (built?.status == "failure" && !built.errorLog.isNullOrBlank()) {
                    val fixBtn = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        background = box(cBg, 10, cCoral)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = dp(8) }
                        isEnabled = !isGenerating
                        addView(StudioIcons.view(activity, StudioIcons.Kind.WRENCH, 14, cCoral))
                        addView(TextView(activity).apply {
                            text = "Fix Error"
                            setTextColor(cCoral)
                            textSize = 12.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(dp(6), 0, 0, 0)
                        })
                        setOnClickListener {
                            sendPromptToGemini(
                                activity,
                                "Fix this Kotlin Gradle compiler error and return the complete fixed MainActivity.kt:\n${built.errorLog}"
                            ) { refreshFullScreen(activity, isDark, onPublished) }
                        }
                    }
                    btnRow.addView(fixBtn)
                }
                toolCard.addView(btnRow)
            }
            feed.addView(toolCard)
        }

        scroll.addView(feed)
        root.addView(scroll)

        // Auto-scroll to bottom when messages exist
        if (messages.isNotEmpty()) {
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }

        // ============================================================
        // 3. PINNED BOTTOM FLOATING COMPOSER (Claude / OpenCode style)
        // ============================================================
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
            hint = if (messages.isEmpty()) "Ask Studio to build an Android app..." else "Follow up or edit your app..."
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
                text = StudioGeminiClient.getEngineLabel(activity)
                setTextColor(cMuted)
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setPadding(dp(5), 0, 0, 0)
            })
            setOnClickListener {
                showSettingsDialog(activity, isDark) { refreshFullScreen(activity, isDark, onPublished) }
            }
        }
        composerFooter.addView(engineChip)

        composerFooter.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        })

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
            setOnClickListener {
                val txt = promptDraft.trim()
                if (txt.isBlank()) {
                    Toast.makeText(activity, "Type a message first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (!StudioGeminiClient.isSignedIn(activity)) {
                    StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                        sendPromptToGemini(activity, txt) {
                            refreshFullScreen(activity, isDark, onPublished)
                        }
                    }
                    return@setOnClickListener
                }
                sendPromptToGemini(activity, txt) {
                    refreshFullScreen(activity, isDark, onPublished)
                }
            }
        }
        composerFooter.addView(sendBtn)
        composerCard.addView(composerFooter)
        composerWrap.addView(composerCard)
        root.addView(composerWrap)
    }

    private fun clearSession(activity: Activity, onRefresh: () -> Unit) {
        messages.clear()
        geminiMeta = StudioGeminiMeta()
        latestCode = null
        buildResult = null
        activeBuildId = null
        buildStatusText = ""
        isBuilding = false
        showCodePreview = false
        promptDraft = ""
        StudioGeminiClient.resetSession(activity)
        onRefresh()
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
            setOnClickListener { dialog.dismiss() }
        }
        headerRow.addView(closeIcon)
        root.addView(headerRow)

        root.addView(TextView(activity).apply {
            text = "App Name"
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
            text = "Optional Gemini API Key (aistudio.google.com)"
            setTextColor(cMuted)
            textSize = 12f
            setPadding(0, dp(14), 0, dp(4))
        })
        val keyEt = EditText(activity).apply {
            setText(StudioGeminiClient.getApiKey(activity))
            hint = "Leave blank to use Google Sign-In"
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
            setOnClickListener {
                appName = nameEt.text.toString().trim().ifBlank { "My Studio App" }
                accentColor = chosenAccent
                StudioGeminiClient.setApiKey(activity, keyEt.text.toString())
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
    }

    private fun sendPromptToGemini(activity: Activity, userText: String, onRefresh: () -> Unit) {
        val isFollowUp = messages.isNotEmpty()
        messages.add(StudioChatMsg(isUser = true, text = userText))
        val replyMsg = StudioChatMsg(isUser = false, text = "Thinking...")
        messages.add(replyMsg)
        promptDraft = ""
        isGenerating = true
        onRefresh()

        val pkg = StudioCloudBuilder.slugPackage(appName)
        val fullPrompt = StudioCloudBuilder.buildSystemWrappedPrompt(
            appName = appName.trim().ifBlank { "Studio App" },
            packageName = pkg,
            accentColor = accentColor,
            userRequest = userText,
            isFollowUp = isFollowUp
        )

        var lastUiTick = 0L
        StudioGeminiClient.streamPrompt(
            activity = activity,
            prompt = fullPrompt,
            meta = geminiMeta,
            onStreamText = { partial ->
                replyMsg.text = StudioCloudBuilder.stripCodeBlocksForChat(partial)
                val now = System.currentTimeMillis()
                if (now - lastUiTick > 450L) {
                    lastUiTick = now
                    onRefresh()
                }
            },
            onComplete = { fullText, newMeta ->
                isGenerating = false
                geminiMeta = newMeta
                replyMsg.text = StudioCloudBuilder.stripCodeBlocksForChat(fullText)
                val extracted = StudioCloudBuilder.extractKotlinCode(fullText)
                if (!extracted.isNullOrBlank()) {
                    latestCode = extracted
                    buildResult = null
                    buildStatusText = "Ready to compile signed APK"
                }
                onRefresh()
            },
            onError = { err ->
                isGenerating = false
                val idx = messages.indexOf(replyMsg)
                if (idx >= 0) {
                    messages[idx] = StudioChatMsg(isUser = false, text = err, isError = true)
                }
                onRefresh()
            }
        )
    }

    private fun triggerCloudBuild(activity: Activity, pkg: String, code: String, onRefresh: () -> Unit) {
        isBuilding = true
        buildResult = null
        buildStatusText = "Uploading Kotlin to Xcluice Cloud Builder..."
        onRefresh()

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
                onRefresh()
                schedulePoll(buildId, 0, onRefresh)
            }.onFailure { err ->
                isBuilding = false
                buildStatusText = "Build failed: ${err.message ?: "Could not start cloud build"}"
                onRefresh()
            }
        }
    }

    private fun schedulePoll(buildId: String, attempt: Int, onRefresh: () -> Unit) {
        if (activeBuildId != buildId) return
        if (attempt > 45) {
            isBuilding = false
            buildStatusText = "Build timed out. Tap Build Signed APK to retry."
            onRefresh()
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
                            val sz = StoreCatalog.formatBytes(status.apkSizeBytes)
                            buildStatusText = "Signed APK ready ($sz)"
                            onRefresh()
                        }
                        "failure" -> {
                            isBuilding = false
                            buildStatusText = "Build failed:\n${status.errorLog ?: "Compilation error"}"
                            onRefresh()
                        }
                        else -> {
                            buildStatusText = when (status.status) {
                                "queued" -> "Waiting for runner... (${attempt * 5}s)"
                                "finalizing" -> "Signing & publishing APK... (${attempt * 5}s)"
                                else -> "Compiling signed APK... (${attempt * 5}s)"
                            }
                            onRefresh()
                            schedulePoll(buildId, attempt + 1, onRefresh)
                        }
                    }
                }.onFailure {
                    schedulePoll(buildId, attempt + 1, onRefresh)
                }
            }
        }, 5000L)
    }
}
