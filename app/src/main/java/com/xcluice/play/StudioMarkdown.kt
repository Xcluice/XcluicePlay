package com.xcluice.play

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Pure native Android Markdown renderer (API 26+, zero AndroidX/WebView bloat).
 * Supports headings, bold, italic, strikethrough, inline code, links, blockquotes,
 * bullet & numbered lists, horizontal rules, tables, and fenced code blocks with 1-tap Copy.
 */
object StudioMarkdown {

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSpringPress(v: View) {
        v.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80L)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(170L)
                        .setInterpolator(OvershootInterpolator(1.7f)).start()
                }
            }
            false
        }
    }

    /** Fast single-TextView Markdown formatter for live streaming chunks (no View thrashing). */
    fun formatStreaming(
        markdown: String,
        isDark: Boolean,
        textColor: Int,
        mutedColor: Int,
        accentColor: Int,
        codeBgColor: Int
    ): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val inlineCodeBg = if (isDark) 0xFF252522.toInt() else 0xFFEAE7DF.toInt()
        val lines = markdown.replace("\r\n", "\n").split("\n")
        var inCode = false

        for (i in lines.indices) {
            val raw = lines[i]
            val trimmed = raw.trim()
            if (trimmed.startsWith("```")) {
                inCode = !inCode
                if (i < lines.lastIndex) sb.append("\n")
                continue
            }
            if (inCode) {
                val start = sb.length
                sb.append(raw)
                val end = sb.length
                if (end > start) {
                    sb.setSpan(TypefaceSpan("monospace"), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(RelativeSizeSpan(0.88f), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(codeBgColor), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(0xFFD6D3CD.toInt()), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            } else {
                val headingMatch = Regex("^(#{1,4})\\s+(.+)$").find(trimmed)
                if (headingMatch != null) {
                    val level = headingMatch.groupValues[1].length
                    val start = sb.length
                    sb.append(parseInline(headingMatch.groupValues[2], accentColor, inlineCodeBg))
                    val end = sb.length
                    val scale = when (level) {
                        1 -> 1.24f
                        2 -> 1.14f
                        3 -> 1.07f
                        else -> 1.02f
                    }
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(RelativeSizeSpan(scale), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else if (trimmed.startsWith("> ")) {
                    val start = sb.length
                    sb.append("│ ")
                    sb.append(parseInline(trimmed.removePrefix("> "), accentColor, inlineCodeBg))
                    val end = sb.length
                    sb.setSpan(ForegroundColorSpan(mutedColor), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else {
                    val bulletMatch = Regex("^[-*•]\\s+(.+)$").find(trimmed)
                    if (bulletMatch != null) {
                        val bStart = sb.length
                        sb.append("•  ")
                        sb.setSpan(ForegroundColorSpan(accentColor), bStart, bStart + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.append(parseInline(bulletMatch.groupValues[1], accentColor, inlineCodeBg))
                    } else {
                        sb.append(parseInline(raw, accentColor, inlineCodeBg))
                    }
                }
            }
            if (i < lines.lastIndex) sb.append("\n")
        }
        return sb
    }

    /** Full native multi-block Markdown renderer into a LinearLayout container. */
    fun renderInto(
        activity: Activity,
        parent: LinearLayout,
        markdown: String,
        isDark: Boolean,
        textColor: Int,
        mutedColor: Int,
        accentColor: Int,
        surfaceColor: Int,
        codeBgColor: Int,
        borderColor: Int
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val inlineCodeBg = if (isDark) 0xFF252522.toInt() else 0xFFEAE7DF.toInt()

        fun box(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
            GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radiusDp).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }

        val lines = markdown.replace("\r\n", "\n").split("\n")
        var i = 0
        val paraBuf = ArrayList<String>()

        fun flushParagraph() {
            if (paraBuf.isEmpty()) return
            val joined = paraBuf.joinToString("\n").trim()
            paraBuf.clear()
            if (joined.isEmpty()) return
            parent.addView(TextView(activity).apply {
                text = parseInline(joined, accentColor, inlineCodeBg)
                setTextColor(textColor)
                setLinkTextColor(accentColor)
                textSize = 14f
                setLineSpacing(dp(3).toFloat(), 1f)
                setTextIsSelectable(true)
                movementMethod = LinkMovementMethod.getInstance()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            })
        }

        while (i < lines.size) {
            val raw = lines[i]
            val trimmed = raw.trim()

            // Blank line -> flush current paragraph
            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                continue
            }

            // Fenced code block ```lang ... ```
            if (trimmed.startsWith("```")) {
                flushParagraph()
                val lang = trimmed.removePrefix("```").trim().ifBlank { "code" }
                val codeLines = ArrayList<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size) i++ // skip closing fence
                val codeText = codeLines.joinToString("\n").trimEnd()

                val codeCard = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = box(codeBgColor, 12, borderColor)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(4)
                        bottomMargin = dp(10)
                    }
                }
                val codeHeader = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(7), dp(10), dp(7))
                }
                codeHeader.addView(TextView(activity).apply {
                    text = lang.lowercase()
                    setTextColor(mutedColor)
                    textSize = 11f
                    typeface = Typeface.MONOSPACE
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                val copyBtn = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(3), dp(6), dp(3))
                    addView(StudioIcons.view(activity, StudioIcons.Kind.COPY, 12, accentColor))
                    addView(TextView(activity).apply {
                        text = "Copy"
                        setTextColor(accentColor)
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(4), 0, 0, 0)
                    })
                    attachSpringPress(this)
                    setOnClickListener {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(lang, codeText))
                        Toast.makeText(activity, "Copied $lang snippet", Toast.LENGTH_SHORT).show()
                    }
                }
                codeHeader.addView(copyBtn)
                codeCard.addView(codeHeader)

                codeCard.addView(View(activity).apply {
                    setBackgroundColor(borderColor)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                })

                val hScroll = HorizontalScrollView(activity).apply {
                    isHorizontalScrollBarEnabled = false
                    setPadding(dp(12), dp(9), dp(12), dp(10))
                }
                hScroll.addView(TextView(activity).apply {
                    text = codeText
                    setTextColor(0xFFE2DFD9.toInt())
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setTextIsSelectable(true)
                })
                codeCard.addView(hScroll)
                parent.addView(codeCard)
                continue
            }

            // Horizontal rule --- / *** / ___
            if (Regex("^([-*_])\\1{2,}$").matches(trimmed)) {
                flushParagraph()
                parent.addView(View(activity).apply {
                    setBackgroundColor(borderColor)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(6)
                        bottomMargin = dp(10)
                    }
                })
                i++
                continue
            }

            // Headings # .. ####
            val headingMatch = Regex("^(#{1,4})\\s+(.+)$").find(trimmed)
            if (headingMatch != null) {
                flushParagraph()
                val level = headingMatch.groupValues[1].length
                val content = headingMatch.groupValues[2].trim()
                val sz = when (level) {
                    1 -> 18f
                    2 -> 16.5f
                    3 -> 15f
                    else -> 14.2f
                }
                parent.addView(TextView(activity).apply {
                    text = parseInline(content, accentColor, inlineCodeBg)
                    setTextColor(textColor)
                    setLinkTextColor(accentColor)
                    textSize = sz
                    typeface = Typeface.DEFAULT_BOLD
                    setTextIsSelectable(true)
                    movementMethod = LinkMovementMethod.getInstance()
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = if (parent.childCount > 0) dp(6) else 0
                        bottomMargin = dp(5)
                    }
                })
                i++
                continue
            }

            // Markdown table: current line has pipes and next line is | --- | --- |
            if (trimmed.contains("|") && i + 1 < lines.size &&
                Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)+\\|?$").matches(lines[i + 1].trim())
            ) {
                flushParagraph()
                val tableRows = ArrayList<List<String>>()
                fun splitCells(line: String): List<String> =
                    line.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

                tableRows.add(splitCells(trimmed))
                i += 2 // skip header + separator
                while (i < lines.size && lines[i].trim().contains("|") && lines[i].trim().isNotEmpty()) {
                    tableRows.add(splitCells(lines[i]))
                    i++
                }
                if (tableRows.isNotEmpty()) {
                    val colCount = tableRows.maxOf { it.size }.coerceAtLeast(1)
                    val hScroll = HorizontalScrollView(activity).apply {
                        isHorizontalScrollBarEnabled = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = dp(4)
                            bottomMargin = dp(10)
                        }
                    }
                    val tableBox = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = box(surfaceColor, 10, borderColor)
                    }
                    tableRows.forEachIndexed { rIdx, cells ->
                        val rowView = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            if (rIdx == 0) {
                                setBackgroundColor(if (isDark) 0xFF20201D.toInt() else 0xFFEFECE6.toInt())
                            }
                        }
                        for (c in 0 until colCount) {
                            val cellTxt = cells.getOrNull(c).orEmpty()
                            rowView.addView(TextView(activity).apply {
                                text = parseInline(cellTxt, accentColor, inlineCodeBg)
                                setTextColor(textColor)
                                textSize = 12.5f
                                typeface = if (rIdx == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                                setPadding(dp(10), dp(7), dp(10), dp(7))
                                minWidth = dp(88)
                                maxWidth = dp(210)
                            })
                        }
                        tableBox.addView(rowView)
                        if (rIdx < tableRows.lastIndex) {
                            tableBox.addView(View(activity).apply {
                                setBackgroundColor(borderColor)
                                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                            })
                        }
                    }
                    hScroll.addView(tableBox)
                    parent.addView(hScroll)
                }
                continue
            }

            // Blockquote > ...
            if (trimmed.startsWith(">")) {
                flushParagraph()
                val quoteLines = ArrayList<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines.add(lines[i].trim().removePrefix(">").trimStart())
                    i++
                }
                val qRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(2)
                        bottomMargin = dp(8)
                    }
                }
                qRow.addView(View(activity).apply {
                    background = box(accentColor, 2)
                    layoutParams = LinearLayout.LayoutParams(dp(3), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                        marginEnd = dp(10)
                    }
                })
                qRow.addView(TextView(activity).apply {
                    text = parseInline(quoteLines.joinToString("\n"), accentColor, inlineCodeBg)
                    setTextColor(mutedColor)
                    setLinkTextColor(accentColor)
                    textSize = 13.5f
                    setTypeface(null, Typeface.ITALIC)
                    setLineSpacing(dp(3).toFloat(), 1f)
                    setTextIsSelectable(true)
                    movementMethod = LinkMovementMethod.getInstance()
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                parent.addView(qRow)
                continue
            }

            // Unordered list item (- / * / •)
            val bulletMatch = Regex("^(\\s*)[-*•]\\s+(.+)$").find(raw)
            if (bulletMatch != null) {
                flushParagraph()
                val indentLevel = (bulletMatch.groupValues[1].length / 2).coerceAtMost(3)
                val itemText = bulletMatch.groupValues[2]
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(indentLevel * 14), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5) }
                }
                row.addView(TextView(activity).apply {
                    text = "•"
                    setTextColor(accentColor)
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(2), 0, dp(8), 0)
                })
                row.addView(TextView(activity).apply {
                    text = parseInline(itemText, accentColor, inlineCodeBg)
                    setTextColor(textColor)
                    setLinkTextColor(accentColor)
                    textSize = 14f
                    setLineSpacing(dp(3).toFloat(), 1f)
                    setTextIsSelectable(true)
                    movementMethod = LinkMovementMethod.getInstance()
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                parent.addView(row)
                i++
                continue
            }

            // Ordered list item (1. / 2. / ...)
            val numMatch = Regex("^(\\s*)(\\d+)\\.\\s+(.+)$").find(raw)
            if (numMatch != null) {
                flushParagraph()
                val indentLevel = (numMatch.groupValues[1].length / 2).coerceAtMost(3)
                val num = numMatch.groupValues[2]
                val itemText = numMatch.groupValues[3]
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(indentLevel * 14), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5) }
                }
                row.addView(TextView(activity).apply {
                    text = "$num."
                    setTextColor(accentColor)
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, 0, dp(7), 0)
                })
                row.addView(TextView(activity).apply {
                    text = parseInline(itemText, accentColor, inlineCodeBg)
                    setTextColor(textColor)
                    setLinkTextColor(accentColor)
                    textSize = 14f
                    setLineSpacing(dp(3).toFloat(), 1f)
                    setTextIsSelectable(true)
                    movementMethod = LinkMovementMethod.getInstance()
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                parent.addView(row)
                i++
                continue
            }

            // Normal paragraph line
            paraBuf.add(raw)
            i++
        }
        flushParagraph()
    }

    /** Parses inline Markdown: `code`, [label](url), ***bold-italic***, **bold**, *italic*, ~~strike~~. */
    fun parseInline(text: String, accentColor: Int, inlineCodeBg: Int): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val tokenRegex = Regex(
            "`([^`\\n]+)`" +
                "|\\[([^\\]\\n]+)\\]\\((https?://[^\\s)]+)\\)" +
                "|\\*\\*\\*(.+?)\\*\\*\\*" +
                "|\\*\\*(.+?)\\*\\*" +
                "|__(.+?)__" +
                "|~~(.+?)~~" +
                "|(?<!\\*)\\*([^\\*\\n]+?)\\*(?!\\*)"
        )

        var last = 0
        for (m in tokenRegex.findAll(text)) {
            if (m.range.first > last) {
                sb.append(text.substring(last, m.range.first))
            }
            val start = sb.length
            when {
                m.groups[1] != null -> {
                    // `inline code`
                    sb.append(" ")
                    sb.append(m.groups[1]!!.value)
                    sb.append(" ")
                    val end = sb.length
                    sb.setSpan(TypefaceSpan("monospace"), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(RelativeSizeSpan(0.9f), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(inlineCodeBg), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(accentColor), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                m.groups[2] != null && m.groups[3] != null -> {
                    // [label](url)
                    val label = m.groups[2]!!.value
                    val url = m.groups[3]!!.value
                    sb.append(label)
                    val end = sb.length
                    sb.setSpan(URLSpan(url), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(accentColor), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                m.groups[4] != null -> {
                    // ***bold italic***
                    sb.append(m.groups[4]!!.value)
                    sb.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                m.groups[5] != null || m.groups[6] != null -> {
                    // **bold** or __bold__
                    val inner = m.groups[5]?.value ?: m.groups[6]!!.value
                    sb.append(inner)
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                m.groups[7] != null -> {
                    // ~~strikethrough~~
                    sb.append(m.groups[7]!!.value)
                    sb.setSpan(StrikethroughSpan(), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                m.groups[8] != null -> {
                    // *italic*
                    sb.append(m.groups[8]!!.value)
                    sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            last = m.range.last + 1
        }
        if (last < text.length) {
            sb.append(text.substring(last))
        }
        return sb
    }
}
