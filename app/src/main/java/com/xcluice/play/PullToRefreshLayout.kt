package com.xcluice.play

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import kotlin.math.abs

/**
 * Pure native Android pull-down-to-refresh wrapper around a ScrollView (zero AndroidX dependency).
 */
class PullToRefreshLayout(
    context: Context,
    private val scrollView: ScrollView,
    cardColor: Int,
    borderColor: Int,
    accentColor: Int
) : FrameLayout(context) {

    var onRefresh: (() -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val triggerDistance = dp(72).toFloat()
    private val maxPullDistance = dp(116).toFloat()
    private val restingTopOffset = dp(16).toFloat()
    private val hiddenOffset = -dp(52).toFloat()

    private var startX = 0f
    private var startY = 0f
    private var isDragging = false
    private var isRefreshing = false
    private var currentPull = 0f

    private val indicatorWrap: FrameLayout
    private val refreshIcon: ImageView
    private var spinAnim: ObjectAnimator? = null

    init {
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        indicatorWrap = FrameLayout(context).apply {
            val bg = GradientDrawable().apply {
                setColor(cardColor)
                shape = GradientDrawable.OVAL
                setStroke(dp(1), borderColor)
            }
            background = bg
            elevation = dp(6).toFloat()
            translationY = hiddenOffset
            alpha = 0f
            scaleX = 0.7f
            scaleY = 0.7f
            layoutParams = LayoutParams(dp(42), dp(42), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        }

        refreshIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_refresh)
            setColorFilter(accentColor)
            layoutParams = LayoutParams(dp(22), dp(22), Gravity.CENTER)
        }
        indicatorWrap.addView(refreshIcon)
        addView(indicatorWrap)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (isRefreshing) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                isDragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - startX
                val dy = ev.y - startY
                if (scrollView.scrollY == 0 && dy > touchSlop && dy > abs(dx) * 1.3f) {
                    isDragging = true
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!isDragging || isRefreshing) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dy = (ev.y - startY).coerceAtLeast(0f)
                currentPull = (dy * 0.48f).coerceAtMost(maxPullDistance)
                val progress = (currentPull / triggerDistance).coerceIn(0f, 1.25f)
                indicatorWrap.animate().cancel()
                indicatorWrap.translationY = hiddenOffset + (currentPull * 0.95f)
                indicatorWrap.alpha = progress.coerceIn(0f, 1f)
                val scale = (0.7f + 0.3f * progress.coerceIn(0f, 1f))
                indicatorWrap.scaleX = scale
                indicatorWrap.scaleY = scale
                refreshIcon.rotation = currentPull * 2.6f
                return true
            }
            MotionEvent.ACTION_UP -> {
                isDragging = false
                if (currentPull >= triggerDistance) {
                    startRefreshing()
                } else {
                    hideIndicator()
                }
                currentPull = 0f
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                hideIndicator()
                currentPull = 0f
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun startRefreshing() {
        isRefreshing = true
        indicatorWrap.animate()
            .translationY(restingTopOffset)
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        spinAnim?.cancel()
        spinAnim = ObjectAnimator.ofFloat(refreshIcon, "rotation", refreshIcon.rotation, refreshIcon.rotation + 360f).apply {
            duration = 750L
            repeatCount = ObjectAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
        onRefresh?.invoke()
    }

    fun setRefreshing(refreshing: Boolean) {
        if (refreshing && !isRefreshing) {
            startRefreshing()
        } else if (!refreshing && isRefreshing) {
            isRefreshing = false
            spinAnim?.cancel()
            spinAnim = null
            hideIndicator()
        }
    }

    private fun hideIndicator() {
        indicatorWrap.animate()
            .translationY(hiddenOffset)
            .alpha(0f)
            .scaleX(0.65f)
            .scaleY(0.65f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()
}
