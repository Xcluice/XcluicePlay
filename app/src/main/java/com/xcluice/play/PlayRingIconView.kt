package com.xcluice.play

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator

class PlayRingIconView(context: Context) : View(context) {

    private var iconDrawable: Drawable? = null
    private var ringColor: Int = 0xFF01875F.toInt()
    private var trackColor: Int = 0xFFE2E7EE.toInt()

    private var phase: DownloadPhase = DownloadPhase.IDLE
    private var progressPct: Float = 0f
    private var iconScale: Float = 1f
    private var spinAngle: Float = 0f

    private var scaleAnim: ValueAnimator? = null
    private var spinAnim: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()
    private val arcRect = RectF()
    private val clipPath = Path()

    fun bind(drawable: Drawable?, state: DownloadProgressState, isDark: Boolean) {
        iconDrawable = drawable
        ringColor = if (isDark) 0xFF00A876.toInt() else 0xFF01875F.toInt()
        trackColor = if (isDark) 0xFF2C313A.toInt() else 0xFFE2E7EE.toInt()

        val active = state.phase == DownloadPhase.PENDING ||
            state.phase == DownloadPhase.DOWNLOADING ||
            state.phase == DownloadPhase.PAUSED ||
            state.phase == DownloadPhase.INSTALLING

        if (phase != state.phase) {
            phase = state.phase
            animateScale(if (active) 0.72f else 1f)
            if (state.phase == DownloadPhase.PENDING || state.phase == DownloadPhase.INSTALLING) {
                startSpin()
            } else {
                stopSpin()
            }
        }
        progressPct = state.percent.toFloat()
        invalidate()
    }

    private fun animateScale(target: Float) {
        scaleAnim?.cancel()
        scaleAnim = ValueAnimator.ofFloat(iconScale, target).apply {
            duration = 260L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                iconScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun startSpin() {
        if (spinAnim?.isRunning == true) return
        spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                spinAngle = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopSpin() {
        spinAnim?.cancel()
        spinAnim = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scaleAnim?.cancel()
        spinAnim?.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val size = minOf(w, h)
        val cx = w / 2f
        val cy = h / 2f
        val stroke = (size * 0.055f).coerceAtLeast(3f)

        val showRing = phase == DownloadPhase.PENDING ||
            phase == DownloadPhase.DOWNLOADING ||
            phase == DownloadPhase.PAUSED ||
            phase == DownloadPhase.INSTALLING

        if (showRing) {
            val pad = stroke
            arcRect.set(cx - size / 2f + pad, cy - size / 2f + pad, cx + size / 2f - pad, cy + size / 2f - pad)
            trackPaint.color = trackColor
            trackPaint.strokeWidth = stroke
            canvas.drawOval(arcRect, trackPaint)

            ringPaint.color = if (phase == DownloadPhase.PAUSED) 0xFF9CA3AF.toInt() else ringColor
            ringPaint.strokeWidth = stroke
            if (phase == DownloadPhase.PENDING || phase == DownloadPhase.INSTALLING) {
                canvas.drawArc(arcRect, -90f + spinAngle, 105f, false, ringPaint)
            } else {
                val sweep = (progressPct / 100f) * 360f
                canvas.drawArc(arcRect, -90f, sweep.coerceAtLeast(8f), false, ringPaint)
            }
        }

        val iconSize = size * 0.90f * iconScale
        val half = iconSize / 2f
        rect.set(cx - half, cy - half, cx + half, cy + half)
        val corner = if (showRing) iconSize * 0.5f else iconSize * 0.23f

        iconDrawable?.let { d ->
            val save = canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)
            canvas.clipPath(clipPath)
            d.setBounds(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
            d.draw(canvas)
            canvas.restoreToCount(save)
        }
    }
}
