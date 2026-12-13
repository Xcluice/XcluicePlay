package com.xcluice.play

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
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
    private var accentColor = "#01875F"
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
        "#01875F" to "Emerald",
        "#0284C7" to "Ocean",
        "#4F46E5" to "Indigo",
        "#D97706" to "Amber",
        "#DC2626" to "Crimson",
        "#18181B" to "Mono"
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

        val cCard = if (isDark) 0xFF1A1F26.toInt() else 0xFFF4F6F8.toInt()
        val cElevated = if (isDark) 0xFF232A33.toInt() else 0xFFE9EEF2.toInt()
        val cBorder = if (isDark) 0xFF2D3642.toInt() else 0xFFDCE3EA.toInt()
        val cText = if (isDark) 0xFFF3F4F6.toInt() else 0xFF111827.toInt()
        val cSub = if (isDark) 0xFF9CA3AF.toInt() else 0xFF5F6368.toInt()
        val cGreen = 0xFF01875F.toInt()

        fun rounded(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable {
            return GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radiusDp).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }
        }

        // 1. Studio Hero & Google Gemini Connection Card
        val signedIn = StudioGeminiClient.isSignedIn(activity)
        val hero = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF0F172A.toInt(), 0xFF1E3A5F.toInt(), 0xFF01875F.toInt())
            ).apply { cornerRadius = dp(18).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        hero.addView(TextView(activity).apply {
            text = "XCLUICE STUDIO · AI APP BUILDER"
            setTextColor(0xFFA7F3D0.toInt())
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        })
        hero.addView(TextView(activity).apply {
            text = if (signedIn) "Google Gemini Connected" else "Build Android Apps with Gemini"
            setTextColor(Color.WHITE)
            textSize = 18.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(4))
        })
        hero.addView(TextView(activity).apply {
            text = if (signedIn)
                "Describe an app below — Gemini writes native Kotlin and our cloud compiles a signed APK."
            else
                "Sign in with Google once to power Studio natively with your Gemini account (no raw web UI)."
            setTextColor(0xFFE5E7EB.toInt())
            textSize = 12.5f
        })

        val authRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        val signInBtn = TextView(activity).apply {
            text = if (signedIn) "Reconnect Google" else "Sign in with Google Gemini"
            setTextColor(0xFF0F172A.toInt())
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(Color.WHITE, 18)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                    Toast.makeText(activity, "Google Gemini connected!", Toast.LENGTH_SHORT).show()
                    onRefreshUi()
                }
            }
        }
        authRow.addView(signInBtn)

        if (messages.isNotEmpty() || latestCode != null) {
            val resetBtn = TextView(activity).apply {
                text = "New App"
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = rounded(0x33FFFFFF, 18)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                }
                setOnClickListener {
                    messages.clear()
                    geminiMeta = StudioGeminiMeta()
                    latestCode = null
                    buildResult = null
                    activeBuildId = null
                    buildStatusText = ""
                    isBuilding = false
                    showCodePreview = false
                    onRefreshUi()
                }
            }
            authRow.addView(resetBtn)
        }
        hero.addView(authRow)

        // Model selector chips (Auto / Flash / Pro)
        val modelRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val currentModel = StudioGeminiClient.getSelectedModel(activity)
        StudioGeminiClient.models.forEach { m ->
            val sel = m.id == currentModel
            modelRow.addView(TextView(activity).apply {
                text = m.label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (sel) 0xFF0F172A.toInt() else Color.WHITE)
                background = rounded(if (sel) 0xFFA7F3D0.toInt() else 0x26FFFFFF, 14)
                setPadding(dp(12), dp(5), dp(12), dp(5))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    StudioGeminiClient.setSelectedModel(activity, m.id)
                    onRefreshUi()
                }
            })
        }
        hero.addView(modelRow)
        container.addView(hero)

        // 2. App Identity Card (App Name + Accent Color Swatches)
        val metaCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(cCard, 16, cBorder)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        metaCard.addView(TextView(activity).apply {
            text = "App Name & Icon Accent"
            setTextColor(cSub)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        val nameEt = EditText(activity).apply {
            setText(appName)
            hint = "App Name (e.g. Focus Timer)"
            setTextColor(cText)
            setHintTextColor(cSub)
            textSize = 14.5f
            setSingleLine(true)
            background = rounded(cElevated, 10)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    appName = s?.toString() ?: ""
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        metaCard.addView(nameEt)

        val swatchScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val swatchRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        accentSwatches.forEach { (hex, label) ->
            val sel = hex.equals(accentColor, ignoreCase = true)
            swatchRow.addView(TextView(activity).apply {
                text = if (sel) "✓ $label" else label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = rounded(Color.parseColor(hex), 14, if (sel) Color.WHITE else null)
                setPadding(dp(11), dp(5), dp(11), dp(5))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    accentColor = hex
                    onRefreshUi()
                }
            })
        }
        swatchScroll.addView(swatchRow)
        metaCard.addView(swatchScroll)
        container.addView(metaCard)

        // 3. Native Chat History Feed
        if (messages.isEmpty()) {
            val emptyHint = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(cCard, 16, cBorder)
                setPadding(dp(14), dp(14), dp(14), dp(14))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            }
            emptyHint.addView(TextView(activity).apply {
                text = "Try a quick idea:"
                setTextColor(cText)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
            })
            val starters = listOf(
                "A dark-mode Pomodoro study timer with 25/5 min presets and vibration alert",
                "A clean scientific calculator with history tape and emerald accent",
                "A minimalist daily habit tracker that saves streaks offline"
            )
            starters.forEach { idea ->
                emptyHint.addView(TextView(activity).apply {
                    text = "• $idea"
                    setTextColor(cSub)
                    textSize = 12.5f
                    background = rounded(cElevated, 10)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(6)
                    }
                    setOnClickListener {
                        promptDraft = idea
                        onRefreshUi()
                    }
                })
            }
            container.addView(emptyHint)
        } else {
            messages.forEach { msg ->
                val bubbleWrap = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = if (msg.isUser) Gravity.END else Gravity.START
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                }
                val bubble = TextView(activity).apply {
                    text = msg.text
                    setTextColor(if (msg.isUser) Color.WHITE else cText)
                    textSize = 13.5f
                    background = rounded(if (msg.isUser) cGreen else cCard, 14, if (msg.isUser) null else cBorder)
                    setPadding(dp(13), dp(10), dp(13), dp(10))
                }
                bubbleWrap.addView(bubble)
                container.addView(bubbleWrap)
            }
        }

        // 4. Generated Code + Cloud Build / Install / Publish Card
        val code = latestCode
        if (!code.isNullOrBlank()) {
            val buildCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(cCard, 16, cGreen)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            }
            val lineCount = code.lines().size
            val pkg = StudioCloudBuilder.slugPackage(appName)
            buildCard.addView(TextView(activity).apply {
                text = "MainActivity.kt Ready · $lineCount lines"
                setTextColor(cText)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            })
            buildCard.addView(TextView(activity).apply {
                text = "Package: $pkg"
                setTextColor(cSub)
                textSize = 11.5f
                setPadding(0, dp(2), 0, dp(8))
            })

            // Toggle code preview
            val toggleCodeBtn = TextView(activity).apply {
                text = if (showCodePreview) "Hide Kotlin Code ▲" else "Preview Kotlin Code ▼"
                setTextColor(cGreen)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(2), 0, dp(8))
                setOnClickListener {
                    showCodePreview = !showCodePreview
                    onRefreshUi()
                }
            }
            buildCard.addView(toggleCodeBtn)

            if (showCodePreview) {
                buildCard.addView(TextView(activity).apply {
                    text = code.take(2200) + if (code.length > 2200) "\n… (${code.length - 2200} more chars)" else ""
                    setTextColor(cSub)
                    textSize = 10.5f
                    typeface = Typeface.MONOSPACE
                    background = rounded(cElevated, 10)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(10)
                    }
                })
            }

            if (buildStatusText.isNotBlank()) {
                buildCard.addView(TextView(activity).apply {
                    text = buildStatusText
                    setTextColor(if (buildResult?.status == "failure") 0xFFEF4444.toInt() else cText)
                    textSize = 12.5f
                    setPadding(0, 0, 0, dp(8))
                })
            }

            // Build APK button
            val buildBtn = TextView(activity).apply {
                text = when {
                    isBuilding -> "Compiling Signed APK on Cloud…"
                    buildResult?.status == "success" -> "Rebuild Signed APK"
                    else -> "Build Signed APK"
                }
                setTextColor(Color.WHITE)
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = rounded(if (isBuilding) cSub else cGreen, 20)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                isEnabled = !isBuilding
                setOnClickListener {
                    triggerCloudBuild(activity, pkg, code, onRefreshUi)
                }
            }
            buildCard.addView(buildBtn)

            // If build failed, offer 1-tap "Fix Build Error with Gemini"
            val errLog = buildResult?.errorLog
            if (buildResult?.status == "failure" && !errLog.isNullOrBlank()) {
                val fixBtn = TextView(activity).apply {
                    text = "Fix Compiler Error with Gemini"
                    setTextColor(Color.WHITE)
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    background = rounded(0xFFD97706.toInt(), 20)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    }
                    setOnClickListener {
                        sendPromptToGemini(
                            activity,
                            "Fix this Kotlin/Gradle build error and return the complete corrected MainActivity.kt:\n$errLog",
                            onRefreshUi
                        )
                    }
                }
                buildCard.addView(fixBtn)
            }

            // If build succeeded, show Install & Test + Publish to Xcluice Play!
            val built = buildResult
            if (built != null && built.status == "success" && !built.apkDownloadUrl.isNullOrBlank()) {
                val actionRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    }
                }
                val installBtn = TextView(activity).apply {
                    text = if (isInstalling) "Installing…" else "Install & Test"
                    setTextColor(Color.WHITE)
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    background = rounded(0xFF0284C7.toInt(), 18)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                    isEnabled = !isInstalling
                    setOnClickListener {
                        isInstalling = true
                        onRefreshUi()
                        StudioCloudBuilder.downloadAndInstallApk(
                            context = activity,
                            buildId = built.buildId,
                            apkUrl = built.apkDownloadUrl,
                            versionName = "v1.0.0",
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
                    text = if (isPublishing) "Publishing…" else "Publish to Store"
                    setTextColor(Color.WHITE)
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    background = rounded(cGreen, 18)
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
                buildCard.addView(actionRow)
            }

            container.addView(buildCard)
        }

        // 5. Native Prompt Input Card
        val promptCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(cCard, 16, cBorder)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(24)
            }
        }
        val promptEt = EditText(activity).apply {
            setText(promptDraft)
            hint = if (messages.isEmpty()) "Describe the Android app you want to build..." else "Ask Gemini to add features or refine UI..."
            setTextColor(cText)
            setHintTextColor(cSub)
            textSize = 14f
            minLines = 2
            maxLines = 5
            background = rounded(cElevated, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    promptDraft = s?.toString() ?: ""
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        promptCard.addView(promptEt)

        val sendBtn = TextView(activity).apply {
            text = if (isGenerating) "Gemini is writing Kotlin…" else if (messages.isEmpty()) "Generate App with Gemini" else "Update App with Gemini"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rounded(if (isGenerating) cSub else cGreen, 20)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
            isEnabled = !isGenerating
            setOnClickListener {
                val txt = promptDraft.trim()
                if (txt.isBlank()) {
                    Toast.makeText(activity, "Describe what you want to build first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (!StudioGeminiClient.isSignedIn(activity)) {
                    StudioGeminiClient.showGoogleSignInDialog(activity, isDark) {
                        Toast.makeText(activity, "Signed in! Generating your app…", Toast.LENGTH_SHORT).show()
                        sendPromptToGemini(activity, txt, onRefreshUi)
                    }
                    return@setOnClickListener
                }
                sendPromptToGemini(activity, txt, onRefreshUi)
            }
        }
        promptCard.addView(sendBtn)
        container.addView(promptCard)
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
            context = activity,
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
                    buildStatusText = "Code updated! Tap 'Build Signed APK' to compile."
                }
                onRefreshUi()
            },
            onError = { err ->
                isGenerating = false
                replyMsg.text = "⚠ $err"
                onRefreshUi()
            }
        )
    }

    private fun triggerCloudBuild(activity: Activity, pkg: String, code: String, onRefreshUi: () -> Unit) {
        isBuilding = true
        buildResult = null
        buildStatusText = "Sending Kotlin code to Xcluice Cloud Builder…"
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
                buildStatusText = "Queued on GitHub Actions ($buildId)…"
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
            buildStatusText = "Build is taking longer than expected. Tap Rebuild or try again shortly."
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
                            buildStatusText = "Signed APK Ready ($sz)! Tap Install & Test or Publish."
                            onRefreshUi()
                        }
                        "failure" -> {
                            isBuilding = false
                            buildStatusText = "Build failed:\n${status.errorLog ?: "Compilation error"}"
                            onRefreshUi()
                        }
                        else -> {
                            buildStatusText = when (status.status) {
                                "queued" -> "Waiting for cloud runner… (${attempt * 5}s)"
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
