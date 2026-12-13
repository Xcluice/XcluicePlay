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
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

data class StudioChatMsg(
    val isUser: Boolean,
    var text: String
)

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

    private val accentSwatches = listOf(
        "#D97757" to "Coral",
        "#01875F" to "Emerald",
        "#0284C7" to "Ocean",
        "#4F46E5" to "Indigo",
        "#D97706" to "Amber",
        "#18181B" to "Mono"
    )

    private val starterCommands = listOf(
        "Pomodoro focus timer with session history",
        "Scientific calculator with dark keypad",
        "Daily habit tracker with streaks"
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

        // Authentic Claude Code warm-obsidian / parchment terminal palette
        val cCanvas = if (isDark) 0xFF111110.toInt() else 0xFFF7F6F2.toInt()
        val cSurface = if (isDark) 0xFF1A1A18.toInt() else 0xFFFFFFFF.toInt()
        val cUserRow = if (isDark) 0xFF1D1C19.toInt() else 0xFFEFECE6.toInt()
        val cCodeBg = 0xFF0C0C0B.toInt()
        val cBorder = if (isDark) 0xFF2B2B28.toInt() else 0xFFDDDAD0.toInt()
        val cText = if (isDark) 0xFFECEAE4.toInt() else 0xFF1C1B18.toInt()
        val cMuted = if (isDark) 0xFF8C8980.toInt() else 0xFF6B6860.toInt()
        val cCoral = if (isDark) 0xFFD97757.toInt() else 0xFFC56141.toInt()
        val cGreen = if (isDark) 0xFF10B981.toInt() else 0xFF059669.toInt()
        val cRed = 0xFFEF4444.toInt()

        fun box(fill: Int, radiusDp: Int, stroke: Int? = null, strokeDp: Int = 1): GradientDrawable {
            return GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radiusDp).toFloat()
                if (stroke != null) setStroke(dp(strokeDp), stroke)
            }
        }

        val signedIn = StudioGeminiClient.isSignedIn(activity)
        val pkg = StudioCloudBuilder.slugPackage(appName)
        val slug = pkg.substringAfterLast('.')

        // Main Claude Code terminal frame
        val frame = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = box(cCanvas, 16, cBorder)
            setPadding(dp(12), dp(12), dp(12), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(20)
            }
        }

        // 1. Slim Claude Code Header Bar
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(10))
        }
        val titleStack = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleStack.addView(TextView(activity).apply {
            text = "✳ studio"
            setTextColor(cCoral)
            textSize = 14.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        })
        titleStack.addView(TextView(activity).apply {
            text = "  ~/$slug"
            setTextColor(cMuted)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
        })
        topBar.addView(titleStack)

        val connectPill = TextView(activity).apply {
            text = if (signedIn) "● connected" else "○ connect"
            setTextColor(if (signedIn) cGreen else cCoral)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            background = box(cSurface, 12, if (signedIn) cBorder else cCoral)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                    Toast.makeText(activity, "Google Gemini connected", Toast.LENGTH_SHORT).show()
                    onRefreshUi()
                }
            }
        }
        topBar.addView(connectPill)

        val gearBtn = TextView(activity).apply {
            text = "⚙"
            setTextColor(cMuted)
            textSize = 15f
            background = box(cSurface, 10, cBorder)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(6)
            }
            setOnClickListener {
                showSettingsDialog(activity, isDark, onRefreshUi)
            }
        }
        topBar.addView(gearBtn)
        frame.addView(topBar)

        // 2. Empty Welcome Box (classic Claude Code bordered welcome panel)
        if (messages.isEmpty()) {
            val welcomeBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = box(cSurface, 12, cCoral, 1)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(12)
                }
            }
            welcomeBox.addView(TextView(activity).apply {
                text = "✳ Welcome to Xcluice Studio"
                setTextColor(cText)
                textSize = 14f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            })
            welcomeBox.addView(TextView(activity).apply {
                text = "  app: ${appName.ifBlank { "My Studio App" }} ($pkg)\n  engine: ${StudioGeminiClient.getEngineLabel(activity)}\n  target: pure-native Android 8.0+ APK"
                setTextColor(cMuted)
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, dp(6), 0, 0)
            })
            frame.addView(welcomeBox)

            // Quick starter command chips
            starterCommands.forEach { cmd ->
                frame.addView(TextView(activity).apply {
                    text = "❯ $cmd"
                    setTextColor(cText)
                    textSize = 12.5f
                    typeface = Typeface.MONOSPACE
                    background = box(cSurface, 10, cBorder)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dp(7)
                    }
                    setOnClickListener {
                        promptDraft = cmd
                        if (!StudioGeminiClient.isSignedIn(activity)) {
                            StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                                sendPromptToGemini(activity, cmd, onRefreshUi)
                            }
                        } else {
                            sendPromptToGemini(activity, cmd, onRefreshUi)
                        }
                    }
                })
            }
        } else {
            // 3. Claude Code Transcript Stream
            messages.forEachIndexed { idx, msg ->
                if (msg.isUser) {
                    val userWrap = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        background = box(cUserRow, 10, cBorder)
                        setPadding(dp(10), dp(9), dp(12), dp(9))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            bottomMargin = dp(10)
                        }
                    }
                    userWrap.addView(TextView(activity).apply {
                        text = "❯ "
                        setTextColor(cCoral)
                        textSize = 13.5f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    })
                    userWrap.addView(TextView(activity).apply {
                        text = msg.text
                        setTextColor(cText)
                        textSize = 13.5f
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    frame.addView(userWrap)
                } else {
                    val isErr = msg.text.startsWith("✗") || msg.text.startsWith("⚠")
                    val dotColor = if (isErr) cRed else cCoral
                    val botRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(dp(4), dp(2), dp(4), dp(10))
                    }
                    botRow.addView(TextView(activity).apply {
                        text = "● "
                        setTextColor(dotColor)
                        textSize = 13f
                        typeface = Typeface.MONOSPACE
                    })
                    val suffix = if (isGenerating && idx == messages.lastIndex) " ▍" else ""
                    botRow.addView(TextView(activity).apply {
                        text = msg.text + suffix
                        setTextColor(if (isErr) cRed else cText)
                        textSize = 13.5f
                        setLineSpacing(dp(2).toFloat(), 1f)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    frame.addView(botRow)
                }
            }
        }

        // 4. Claude Code Tool-Use Card: Write(MainActivity.kt) + Bash(gradle assembleRelease)
        val code = latestCode
        if (!code.isNullOrBlank()) {
            val lineCount = code.lines().size
            val toolCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = box(cSurface, 12, cBorder)
                setPadding(dp(12), dp(10), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(2)
                    bottomMargin = dp(12)
                }
            }

            // Write tool header
            val writeHeader = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    showCodePreview = !showCodePreview
                    onRefreshUi()
                }
            }
            writeHeader.addView(TextView(activity).apply {
                text = "● Write(MainActivity.kt)"
                setTextColor(cGreen)
                textSize = 12.5f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            writeHeader.addView(TextView(activity).apply {
                text = if (showCodePreview) "hide ▲" else "$lineCount lines ▼"
                setTextColor(cMuted)
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
            })
            toolCard.addView(writeHeader)

            if (showCodePreview) {
                val codeBox = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = box(cCodeBg, 8, cBorder)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(8)
                    }
                }
                val copyTv = TextView(activity).apply {
                    text = "Copy Kotlin"
                    setTextColor(cCoral)
                    textSize = 11f
                    typeface = Typeface.MONOSPACE
                    gravity = Gravity.END
                    setOnClickListener {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("MainActivity.kt", code))
                        Toast.makeText(activity, "Copied MainActivity.kt", Toast.LENGTH_SHORT).show()
                    }
                }
                codeBox.addView(copyTv)
                codeBox.addView(TextView(activity).apply {
                    text = if (code.length > 5000) code.take(5000) + "\n// … ($lineCount lines)" else code
                    setTextColor(0xFFD6D3CD.toInt())
                    textSize = 10.5f
                    typeface = Typeface.MONOSPACE
                    setPadding(0, dp(4), 0, 0)
                })
                toolCard.addView(codeBox)
            }

            // Build status (Bash tool style)
            if (buildStatusText.isNotBlank()) {
                val fail = buildResult?.status == "failure" || buildStatusText.startsWith("⚠")
                val ok = buildResult?.status == "success"
                toolCard.addView(TextView(activity).apply {
                    text = "● Bash(gradle assembleRelease)"
                    setTextColor(if (fail) cRed else if (ok) cGreen else cCoral)
                    textSize = 12f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    setPadding(0, dp(10), 0, dp(2))
                })
                toolCard.addView(TextView(activity).apply {
                    text = "  └ $buildStatusText"
                    setTextColor(if (fail) cRed else cMuted)
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                })
            }

            // Build / Fix / Install / Publish controls
            val built = buildResult
            if (built?.status == "success" && !built.apkDownloadUrl.isNullOrBlank()) {
                val actionRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(10), 0, 0)
                }
                val installBtn = TextView(activity).apply {
                    text = if (isInstalling) "Installing…" else "Install APK"
                    setTextColor(Color.WHITE)
                    textSize = 12.5f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = box(cCoral, 10)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                    isEnabled = !isInstalling
                    setOnClickListener {
                        isInstalling = true
                        onRefreshUi()
                        StudioCloudBuilder.downloadAndInstallApk(
                            context = activity,
                            buildId = built.buildId,
                            apkUrl = built.apkDownloadUrl,
                            versionName = "1.0.0",
                            onStatus = { st ->
                                buildStatusText = st
                                onRefreshUi()
                            },
                            onDone = { res ->
                                isInstalling = false
                                res.onFailure { e ->
                                    Toast.makeText(activity, e.message ?: "Install failed", Toast.LENGTH_LONG).show()
                                }
                                onRefreshUi()
                            }
                        )
                    }
                }
                val publishBtn = TextView(activity).apply {
                    text = if (isPublishing) "Publishing…" else "Publish"
                    setTextColor(cText)
                    textSize = 12.5f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = box(cCanvas, 10, cBorder)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    isEnabled = !isPublishing
                    setOnClickListener {
                        isPublishing = true
                        onRefreshUi()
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
                                onRefreshUi()
                            },
                            onResult = { res ->
                                isPublishing = false
                                res.onSuccess {
                                    Toast.makeText(activity, "$appName is now live on Xcluice Play!", Toast.LENGTH_LONG).show()
                                    onPublished()
                                }.onFailure { e ->
                                    Toast.makeText(activity, e.message ?: "Publish failed", Toast.LENGTH_LONG).show()
                                }
                                onRefreshUi()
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
                val buildBtn = TextView(activity).apply {
                    text = if (isBuilding) "Building APK…" else "▶ Build Signed APK"
                    setTextColor(Color.WHITE)
                    textSize = 12.5f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = box(if (isBuilding) cMuted else cCoral, 10)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    isEnabled = !isBuilding && !isGenerating
                    setOnClickListener {
                        triggerCloudBuild(activity, pkg, code, onRefreshUi)
                    }
                }
                btnRow.addView(buildBtn)

                if (built?.status == "failure" && !built.errorLog.isNullOrBlank()) {
                    val fixBtn = TextView(activity).apply {
                        text = "Fix Error"
                        setTextColor(cCoral)
                        textSize = 12.5f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        background = box(cCanvas, 10, cCoral)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            marginStart = dp(8)
                        }
                        isEnabled = !isGenerating
                        setOnClickListener {
                            sendPromptToGemini(
                                activity,
                                "Fix this Kotlin Gradle compiler error and return the complete fixed MainActivity.kt:\n${built.errorLog}",
                                onRefreshUi
                            )
                        }
                    }
                    btnRow.addView(fixBtn)
                }
                toolCard.addView(btnRow)
            }

            frame.addView(toolCard)
        }

        // 5. Claude Code Bottom Command Input (`❯ ...` + inline `↑` send button)
        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(cSurface, 12, cBorder)
            setPadding(dp(12), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        }
        inputRow.addView(TextView(activity).apply {
            text = "❯"
            setTextColor(cCoral)
            textSize = 16f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, 0, dp(8), 0)
        })
        val promptEt = EditText(activity).apply {
            setText(promptDraft)
            hint = if (messages.isEmpty()) "Describe an Android app to build…" else "Ask Studio to edit or add a feature…"
            setTextColor(cText)
            setHintTextColor(cMuted)
            textSize = 13.5f
            background = null
            minLines = 1
            maxLines = 4
            setPadding(0, dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    promptDraft = s?.toString() ?: ""
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        inputRow.addView(promptEt)

        val sendBtn = TextView(activity).apply {
            text = if (isGenerating) "…" else "↑"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = box(if (isGenerating) cMuted else cCoral, 10)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            isEnabled = !isGenerating
            setOnClickListener {
                val txt = promptDraft.trim()
                if (txt.isBlank()) {
                    Toast.makeText(activity, "Type a prompt first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (txt.equals("/clear", ignoreCase = true)) {
                    clearSession(activity, onRefreshUi)
                    return@setOnClickListener
                }
                if (!StudioGeminiClient.isSignedIn(activity)) {
                    StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                        sendPromptToGemini(activity, txt, onRefreshUi)
                    }
                    return@setOnClickListener
                }
                sendPromptToGemini(activity, txt, onRefreshUi)
            }
        }
        inputRow.addView(sendBtn)
        frame.addView(inputRow)

        // Subtle Claude Code status footer
        frame.addView(TextView(activity).apply {
            text = "${StudioGeminiClient.getEngineLabel(activity)} · ${appName.ifBlank { "My Studio App" }} · /clear or ⚙"
            setTextColor(cMuted)
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setPadding(dp(4), dp(8), dp(4), 0)
        })

        container.addView(frame)
    }

    private fun clearSession(activity: Activity, onRefreshUi: () -> Unit) {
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
        onRefreshUi()
    }

    private fun showSettingsDialog(activity: Activity, isDark: Boolean, onRefreshUi: () -> Unit) {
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
            background = box(cBg, 16, cBorder)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        root.addView(TextView(activity).apply {
            text = "✳ Studio Configuration"
            setTextColor(cText)
            textSize = 15.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        })

        // App Name
        root.addView(TextView(activity).apply {
            text = "App Name"
            setTextColor(cMuted)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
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

        // Accent color swatches
        root.addView(TextView(activity).apply {
            text = "App Accent Color"
            setTextColor(cMuted)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(6))
        })
        var chosenAccent = accentColor
        val swatchScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val swatchRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun rebuildSwatches() {
            swatchRow.removeAllViews()
            accentSwatches.forEach { (hex, label) ->
                val sel = hex.equals(chosenAccent, ignoreCase = true)
                swatchRow.addView(TextView(activity).apply {
                    text = if (sel) "✓ $label" else label
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                    setTextColor(Color.WHITE)
                    background = box(Color.parseColor(hex), 12, if (sel) Color.WHITE else null)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(6)
                    }
                    setOnClickListener {
                        chosenAccent = hex
                        rebuildSwatches()
                    }
                })
            }
        }
        rebuildSwatches()
        swatchScroll.addView(swatchRow)
        root.addView(swatchScroll)

        // Optional Free Gemini API Key
        root.addView(TextView(activity).apply {
            text = "Optional Gemini API Key (aistudio.google.com)"
            setTextColor(cMuted)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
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

        // Action buttons
        val actionRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(TextView(activity).apply {
            text = "/clear session"
            setTextColor(cMuted)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            background = box(cInput, 10, cBorder)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                dialog.dismiss()
                clearSession(activity, onRefreshUi)
            }
        })
        actionRow.addView(TextView(activity).apply {
            text = "Save"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = box(cCoral, 10)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                appName = nameEt.text.toString().trim().ifBlank { "My Studio App" }
                accentColor = chosenAccent
                StudioGeminiClient.setApiKey(activity, keyEt.text.toString())
                dialog.dismiss()
                onRefreshUi()
            }
        })
        root.addView(actionRow)

        scroll.addView(root)
        dialog.setContentView(scroll)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun sendPromptToGemini(activity: Activity, userText: String, onRefreshUi: () -> Unit) {
        val isFollowUp = messages.isNotEmpty()
        messages.add(StudioChatMsg(isUser = true, text = userText))
        val replyMsg = StudioChatMsg(isUser = false, text = "Thinking…")
        messages.add(replyMsg)
        promptDraft = ""
        isGenerating = true
        onRefreshUi()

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
                    onRefreshUi()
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
                    buildStatusText = "Ready — tap ▶ Build Signed APK"
                }
                onRefreshUi()
            },
            onError = { err ->
                isGenerating = false
                replyMsg.text = "✗ $err"
                onRefreshUi()
            }
        )
    }

    private fun triggerCloudBuild(activity: Activity, pkg: String, code: String, onRefreshUi: () -> Unit) {
        isBuilding = true
        buildResult = null
        buildStatusText = "Uploading Kotlin to Xcluice Cloud Builder…"
        onRefreshUi()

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
                buildStatusText = "Queued ($buildId)…"
                onRefreshUi()
                schedulePoll(buildId, 0, onRefreshUi)
            }.onFailure { err ->
                isBuilding = false
                buildStatusText = "⚠ ${err.message ?: "Could not start cloud build"}"
                onRefreshUi()
            }
        }
    }

    private fun schedulePoll(buildId: String, attempt: Int, onRefreshUi: () -> Unit) {
        if (activeBuildId != buildId) return
        if (attempt > 45) {
            isBuilding = false
            buildStatusText = "Build timed out. Tap Build Signed APK to retry."
            onRefreshUi()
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
                            buildStatusText = "✓ Signed APK ready ($sz)"
                            onRefreshUi()
                        }
                        "failure" -> {
                            isBuilding = false
                            buildStatusText = "✗ Build failed:\n${status.errorLog ?: "Compilation error"}"
                            onRefreshUi()
                        }
                        else -> {
                            buildStatusText = when (status.status) {
                                "queued" -> "Waiting for runner… (${attempt * 5}s)"
                                "finalizing" -> "Signing & publishing APK… (${attempt * 5}s)"
                                else -> "Compiling signed APK… (${attempt * 5}s)"
                            }
                            onRefreshUi()
                            schedulePoll(buildId, attempt + 1, onRefreshUi)
                        }
                    }
                }.onFailure {
                    schedulePoll(buildId, attempt + 1, onRefreshUi)
                }
            }
        }, 5000L)
    }
}
