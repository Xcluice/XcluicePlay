package com.xcluice.play

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Pure-native motion graphics kit: entrances, springs, loops, particles and the intro. */
object Motion {

    private fun density(v: View) = v.resources.displayMetrics.density

    /** 3D flip-up entrance with a springy landing. */
    fun enter(v: View, index: Int = 0, baseDelay: Long = 0L) {
        val d = density(v)
        v.animate().cancel()
        v.cameraDistance = 9000f * d
        v.alpha = 0f
        v.translationY = 46f * d
        v.translationX = (if (index % 2 == 0) -18f else 18f) * d
        v.rotationX = -32f
        v.scaleX = 0.88f
        v.scaleY = 0.88f
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .translationX(0f)
            .rotationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(baseDelay + index.coerceAtMost(10) * 60L)
            .setDuration(520L)
            .setInterpolator(OvershootInterpolator(1.25f))
            .start()
    }

    /** Elastic pop with a small twist, for icons and badges. */
    fun pop(v: View, delay: Long = 0L) {
        v.animate().cancel()
        v.scaleX = 0f
        v.scaleY = 0f
        v.rotation = -45f
        v.animate()
            .scaleX(1f)
            .scaleY(1f)
            .rotation(0f)
            .setStartDelay(delay)
            .setDuration(480L)
            .setInterpolator(OvershootInterpolator(2.6f))
            .start()
    }

    /** Jump and wiggle, used by the selected bottom navigation icon. */
    fun jump(v: View) {
        val d = density(v)
        v.translationY = 9f * d
        v.scaleX = 0.5f
        v.scaleY = 1.35f
        v.rotation = -18f
        v.animate()
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .rotation(0f)
            .setDuration(520L)
            .setInterpolator(OvershootInterpolator(3f))
            .start()
    }

    @SuppressLint("ClickableViewAccessibility")
    fun press(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.93f).scaleY(0.93f)
                    .setStartDelay(0L).setDuration(90L)
                    .setInterpolator(DecelerateInterpolator()).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f)
                    .setStartDelay(0L).setDuration(320L)
                    .setInterpolator(OvershootInterpolator(3.2f)).start()
            }
            false
        }
    }

    /** Infinite animator that only runs while the view is on screen, so rebuilt views never leak it. */
    fun loop(v: View, durationMs: Long, delayMs: Long = 0L, reverse: Boolean = false, onFrame: (Float) -> Unit) {
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            startDelay = delayMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = if (reverse) ValueAnimator.REVERSE else ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { onFrame(it.animatedValue as Float) }
        }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = anim.start()
            override fun onViewDetachedFromWindow(view: View) = anim.cancel()
        })
        if (v.isAttachedToWindow) anim.start()
    }

    fun typewriter(tv: TextView, full: String, delayMs: Long = 0L) {
        // Keep the final text for measuring so the layout does not jump while typing.
        tv.text = full
        val span = android.text.SpannableString(full)
        val hidden = android.text.style.ForegroundColorSpan(Color.TRANSPARENT)
        val anim = ValueAnimator.ofInt(0, full.length).apply {
            duration = (full.length * 22L).coerceIn(300L, 1600L)
            startDelay = delayMs
            interpolator = LinearInterpolator()
            addUpdateListener {
                val n = it.animatedValue as Int
                span.removeSpan(hidden)
                span.setSpan(hidden, n, full.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                tv.text = span
            }
        }
        span.setSpan(hidden, 0, full.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        tv.text = span
        anim.start()
    }

    /** Confetti burst drawn over [host]; removes itself when done. Muted colours, no neon. */
    fun burst(host: ViewGroup) {
        val view = ConfettiView(host.context)
        host.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.start { host.removeView(view) }
    }

    fun intro(root: FrameLayout, onDone: () -> Unit) {
        val view = IntroView(root.context)
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.start {
            root.removeView(view)
            onDone()
        }
    }
}

class ConfettiView(context: Context) : View(context) {
    private class Piece(val angle: Float, val speed: Float, val size: Float, val color: Int, val spin: Float, val round: Boolean)

    private val palette = intArrayOf(
        0xFFD97757.toInt(), 0xFFE8B86D.toInt(), 0xFF5FA88A.toInt(),
        0xFF6E8FB5.toInt(), 0xFFECEAE4.toInt(), 0xFF8C8980.toInt()
    )
    private val rnd = Random()
    private val pieces = List(130) {
        Piece(
            angle = (-PI / 2 + (rnd.nextFloat() - 0.5f) * PI * 1.25).toFloat(),
            speed = 0.45f + rnd.nextFloat() * 0.95f,
            size = 4f + rnd.nextFloat() * 7f,
            color = palette[rnd.nextInt(palette.size)],
            spin = rnd.nextFloat() * 900f - 450f,
            round = rnd.nextInt(4) == 0
        )
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    private var anim: ValueAnimator? = null

    fun start(onDone: () -> Unit) {
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1700L
            interpolator = LinearInterpolator()
            addUpdateListener {
                t = it.animatedValue as Float
                invalidate()
                if (t >= 1f) post(onDone)
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        anim?.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val ox = width / 2f
        val oy = height * 0.62f
        for (p in pieces) {
            val x = ox + cos(p.angle) * p.speed * width * 0.95f * t
            val y = oy + sin(p.angle) * p.speed * height * 0.85f * t + height * 0.75f * t * t
            paint.color = p.color
            paint.alpha = ((1f - t * t) * 255).toInt().coerceIn(0, 255)
            val s = p.size * d
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(p.spin * t)
            if (p.round) canvas.drawCircle(0f, 0f, s / 2f, paint)
            else canvas.drawRect(-s / 2f, -s / 5f, s / 2f, s / 5f, paint)
            canvas.restore()
        }
    }
}

/** Cold-start motion graphic: ring draws itself, play mark springs in, name rises, then it lifts away. */
class IntroView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val overshoot = OvershootInterpolator(2.2f)
    private val name = "Xcluice Play"
    private var t = 0f
    private var anim: ValueAnimator? = null

    init {
        isClickable = true
    }

    fun start(onDone: () -> Unit) {
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1900L
            interpolator = LinearInterpolator()
            addUpdateListener {
                t = it.animatedValue as Float
                val out = seg(0.82f, 1f)
                alpha = 1f - out
                scaleX = 1f + out * 0.18f
                scaleY = 1f + out * 0.18f
                invalidate()
                if (t >= 1f) post(onDone)
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        anim?.cancel()
    }

    private fun seg(a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFF0E0E0D.toInt())
        val cx = width / 2f
        val cy = height / 2f - 30f * d
        val r = 52f * d

        // Ripples
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * d
        for (i in 0 until 3) {
            val p = seg(0.18f + i * 0.1f, 0.68f + i * 0.1f)
            if (p > 0f && p < 1f) {
                paint.color = Color.WHITE
                paint.alpha = ((1f - p) * 90).toInt()
                canvas.drawCircle(cx, cy, r + p * 150f * d, paint)
            }
        }

        // Ring draws itself
        paint.color = 0xFFECEAE4.toInt()
        paint.alpha = 255
        paint.strokeWidth = 3f * d
        paint.strokeCap = Paint.Cap.ROUND
        rect.set(cx - r, cy - r, cx + r, cy + r)
        val sweep = DecelerateInterpolator(1.8f).getInterpolation(seg(0f, 0.42f))
        canvas.drawArc(rect, -90f + 180f * sweep, 360f * sweep, false, paint)

        // Play mark
        val s = overshoot.getInterpolation(seg(0.2f, 0.55f))
        if (s > 0f) {
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(s, s)
            canvas.rotate((1f - s) * -120f)
            path.reset()
            path.moveTo(-14f * d, -22f * d)
            path.lineTo(24f * d, 0f)
            path.lineTo(-14f * d, 22f * d)
            path.close()
            paint.style = Paint.Style.FILL_AND_STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = 6f * d
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        // Letters rise one by one
        paint.style = Paint.Style.FILL
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = 24f * d
        var x = cx - paint.measureText(name) / 2f
        val base = cy + r + 52f * d
        for (i in name.indices) {
            val ch = name[i].toString()
            val p = seg(0.35f + i * 0.025f, 0.55f + i * 0.025f)
            paint.alpha = (p * 255).toInt()
            canvas.drawText(ch, x, base + (1f - overshoot.getInterpolation(p)) * 22f * d, paint)
            x += paint.measureText(ch)
        }
    }
}

/** Slow drifting constellation behind the Studio workspace. */
class ParticleFieldView(context: Context, private val tint: Int) : View(context) {
    private class Dot(val x: Float, val y: Float, val dx: Int, val dy: Int, val r: Float)

    private val rnd = Random(7L)
    private val dots = List(28) {
        Dot(rnd.nextFloat(), rnd.nextFloat(), rnd.nextInt(5) - 2, rnd.nextInt(5) - 2, 1f + rnd.nextFloat() * 1.8f)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val px = FloatArray(28)
    private val py = FloatArray(28)
    private var phase = 0f

    init {
        Motion.loop(this, 60_000L) {
            phase = it
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        dots.forEachIndexed { i, dot ->
            // Whole-number speeds make the loop seamless.
            px[i] = (((dot.x + dot.dx * phase) % 1f) + 1f) % 1f * w
            py[i] = (((dot.y + dot.dy * phase) % 1f) + 1f) % 1f * h
        }
        paint.color = tint
        paint.strokeWidth = 1f * d
        val link = 96f * d
        for (i in dots.indices) {
            for (j in i + 1 until dots.size) {
                val ax = px[i] - px[j]
                val ay = py[i] - py[j]
                val dist = kotlin.math.sqrt(ax * ax + ay * ay)
                if (dist < link) {
                    paint.alpha = ((1f - dist / link) * 34).toInt()
                    canvas.drawLine(px[i], py[i], px[j], py[j], paint)
                }
            }
            paint.alpha = 55
            canvas.drawCircle(px[i], py[i], dots[i].r * d, paint)
        }
    }
}

/** Studio hero: a breathing four-point spark with tilted orbits circling it. */
class OrbitHeroView(context: Context, private val ink: Int, private val accent: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private var phase = 0f

    init {
        Motion.loop(this, 7000L) {
            phase = it
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - 6f * d
        val turn = (phase * 2 * PI).toFloat()

        for (i in 0 until 3) {
            canvas.save()
            canvas.rotate(i * 60f + phase * 360f * (if (i == 1) -1 else 1), cx, cy)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.2f * d
            paint.color = ink
            paint.alpha = 55
            rect.set(cx - r, cy - r * 0.38f, cx + r, cy + r * 0.38f)
            canvas.drawOval(rect, paint)
            val a = turn * (i + 2) + i * 2f
            paint.style = Paint.Style.FILL
            paint.color = if (i == 0) accent else ink
            canvas.drawCircle(cx + cos(a) * r, cy + sin(a) * r * 0.38f, 3.2f * d, paint)
            canvas.restore()
        }

        val s = r * 0.42f * (1f + 0.12f * sin(turn * 4))
        canvas.save()
        canvas.rotate(sin(turn * 2) * 45f, cx, cy)
        path.reset()
        path.moveTo(cx, cy - s)
        path.quadTo(cx, cy, cx + s, cy)
        path.quadTo(cx, cy, cx, cy + s)
        path.quadTo(cx, cy, cx - s, cy)
        path.quadTo(cx, cy, cx, cy - s)
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = accent
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}

/** Equaliser-style "thinking" indicator. */
class WaveLoaderView(context: Context, private val color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var phase = 0f

    init {
        Motion.loop(this, 1000L) {
            phase = it
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val bars = 7
        val w = width / (bars * 2f - 1f)
        paint.color = color
        for (i in 0 until bars) {
            val wave = (sin((phase * 2 * PI - i * 0.75)).toFloat() + 1f) / 2f
            val h = height * (0.22f + 0.78f * wave)
            paint.alpha = (110 + 145 * wave).toInt()
            rect.set(i * w * 2, (height - h) / 2f, i * w * 2 + w, (height + h) / 2f)
            canvas.drawRoundRect(rect, w / 2f, w / 2f, paint)
        }
    }
}

/** Text with a light sweep passing through it. */
class ShimmerTextView(context: Context, private val base: Int, private val shine: Int) : TextView(context) {
    private val matrixShift = Matrix()
    private var gradient: LinearGradient? = null

    init {
        setTextColor(base)
        Motion.loop(this, 2400L) {
            val g = gradient ?: return@loop
            matrixShift.setTranslate(width * (it * 2f - 0.5f), 0f)
            g.setLocalMatrix(matrixShift)
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0) return
        gradient = LinearGradient(
            -w / 3f, 0f, w / 3f, 0f,
            intArrayOf(base, shine, base), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        ).also { paint.shader = it }
    }
}

/** Frame whose border gets a travelling beam while [active]. */
class BeamFrame(context: Context, private val active: Boolean, private val color: Int, radiusDp: Float) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val radius = radiusDp * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * d
    }
    private val rect = RectF()
    private val matrixSpin = Matrix()
    private var sweep: SweepGradient? = null
    private var angle = 0f

    init {
        if (active) Motion.loop(this, 1600L) {
            angle = it * 360f
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val clear = color and 0x00FFFFFF
        sweep = SweepGradient(w / 2f, h / 2f, intArrayOf(clear, clear, color, clear), floatArrayOf(0f, 0.55f, 0.85f, 1f))
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val g = sweep ?: return
        if (!active) return
        matrixSpin.setRotate(angle, width / 2f, height / 2f)
        g.setLocalMatrix(matrixSpin)
        paint.shader = g
        rect.set(d, d, width - d, height - d)
        canvas.drawRoundRect(rect, radius, radius, paint)
    }
}
