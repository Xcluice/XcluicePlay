package com.xcluice.play

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Pure-native Lucide-style vector icon drawables (24x24 viewBox, rounded strokes, zero unicode glyphs).
 */
object StudioIcons {

    enum class Kind {
        BACK, CLOSE, SPARKLE, TERMINAL, SLIDERS, PLUS, ARROW_UP, STOP,
        FILE_CODE, COPY, CHEVRON_DOWN, CHEVRON_UP, PLAY, WRENCH,
        DOWNLOAD, UPLOAD, CHECK, ALERT, CLOCK, GRID, LIST_CHECK,
        SIDEBAR, TRASH, MESSAGE
    }

    fun view(context: Context, kind: Kind, sizeDp: Int, color: Int): ImageView {
        val px = (sizeDp * context.resources.displayMetrics.density).toInt()
        return ImageView(context).apply {
            setImageDrawable(drawable(kind, color))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(px, px)
        }
    }

    fun drawable(kind: Kind, color: Int, strokeWidthNorm: Float = 2.0f): Drawable {
        return object : Drawable() {
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                this.color = color
            }
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                this.color = color
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.width() <= 0 || b.height() <= 0) return
                val s = minOf(b.width(), b.height()) / 24f
                canvas.save()
                canvas.translate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
                canvas.scale(s, s)
                strokePaint.strokeWidth = strokeWidthNorm

                when (kind) {
                    Kind.BACK -> {
                        canvas.drawLine(19f, 12f, 5f, 12f, strokePaint)
                        val p = Path().apply { moveTo(12f, 19f); lineTo(5f, 12f); lineTo(12f, 5f) }
                        canvas.drawPath(p, strokePaint)
                    }
                    Kind.CLOSE -> {
                        canvas.drawLine(18f, 6f, 6f, 18f, strokePaint)
                        canvas.drawLine(6f, 6f, 18f, 18f, strokePaint)
                    }
                    Kind.SPARKLE -> {
                        val p = Path().apply {
                            moveTo(12f, 2.5f)
                            quadTo(12f, 12f, 21.5f, 12f)
                            quadTo(12f, 12f, 12f, 21.5f)
                            quadTo(12f, 12f, 2.5f, 12f)
                            quadTo(12f, 12f, 12f, 2.5f)
                            close()
                        }
                        canvas.drawPath(p, fillPaint)
                    }
                    Kind.TERMINAL -> {
                        val r = RectF(3f, 4f, 21f, 20f)
                        canvas.drawRoundRect(r, 3f, 3f, strokePaint)
                        val p = Path().apply { moveTo(7f, 10f); lineTo(10.5f, 12.5f); lineTo(7f, 15f) }
                        canvas.drawPath(p, strokePaint)
                        canvas.drawLine(12.5f, 15f, 17f, 15f, strokePaint)
                    }
                    Kind.SLIDERS -> {
                        canvas.drawLine(4f, 7f, 20f, 7f, strokePaint)
                        canvas.drawLine(4f, 17f, 20f, 17f, strokePaint)
                        canvas.drawCircle(9f, 7f, 2.2f, fillPaint)
                        canvas.drawCircle(15f, 17f, 2.2f, fillPaint)
                    }
                    Kind.PLUS -> {
                        canvas.drawLine(12f, 5f, 12f, 19f, strokePaint)
                        canvas.drawLine(5f, 12f, 19f, 12f, strokePaint)
                    }
                    Kind.ARROW_UP -> {
                        canvas.drawLine(12f, 19f, 12f, 5f, strokePaint)
                        val p = Path().apply { moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f) }
                        canvas.drawPath(p, strokePaint)
                    }
                    Kind.STOP -> {
                        canvas.drawRoundRect(RectF(6.5f, 6.5f, 17.5f, 17.5f), 2.5f, 2.5f, fillPaint)
                    }
                    Kind.FILE_CODE -> {
                        val p = Path().apply {
                            moveTo(14f, 3f); lineTo(6f, 3f); lineTo(6f, 21f); lineTo(18f, 21f); lineTo(18f, 7f); close()
                        }
                        canvas.drawPath(p, strokePaint)
                        val c1 = Path().apply { moveTo(10.5f, 12f); lineTo(8.5f, 14f); lineTo(10.5f, 16f) }
                        val c2 = Path().apply { moveTo(13.5f, 12f); lineTo(15.5f, 14f); lineTo(13.5f, 16f) }
                        canvas.drawPath(c1, strokePaint)
                        canvas.drawPath(c2, strokePaint)
                    }
                    Kind.COPY -> {
                        canvas.drawRoundRect(RectF(9f, 9f, 20f, 20f), 2f, 2f, strokePaint)
                        val p = Path().apply {
                            moveTo(5f, 15f); lineTo(4f, 15f); lineTo(4f, 4f); lineTo(15f, 4f); lineTo(15f, 5f)
                        }
                        canvas.drawPath(p, strokePaint)
                    }
                    Kind.CHEVRON_DOWN -> {
                        val p = Path().apply { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) }
                        canvas.drawPath(p, strokePaint)
                    }
                    Kind.CHEVRON_UP -> {
                        val p = Path().apply { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) }
                        canvas.drawPath(p, strokePaint)
                    }
                    Kind.PLAY -> {
                        val p = Path().apply {
                            moveTo(7f, 5f); lineTo(19f, 12f); lineTo(7f, 19f); close()
                        }
                        canvas.drawPath(p, fillPaint)
                    }
                    Kind.WRENCH -> {
                        canvas.drawLine(5.5f, 18.5f, 14.5f, 9.5f, strokePaint)
                        canvas.drawCircle(16.5f, 7.5f, 3.5f, strokePaint)
                    }
                    Kind.DOWNLOAD -> {
                        canvas.drawLine(12f, 4f, 12f, 15f, strokePaint)
                        val p = Path().apply { moveTo(7.5f, 11f); lineTo(12f, 15.5f); lineTo(16.5f, 11f) }
                        canvas.drawPath(p, strokePaint)
                        val tray = Path().apply { moveTo(4f, 17f); lineTo(4f, 20f); lineTo(20f, 20f); lineTo(20f, 17f) }
                        canvas.drawPath(tray, strokePaint)
                    }
                    Kind.UPLOAD -> {
                        canvas.drawLine(12f, 15f, 12f, 4f, strokePaint)
                        val p = Path().apply { moveTo(7.5f, 8.5f); lineTo(12f, 4f); lineTo(16.5f, 8.5f) }
                        canvas.drawPath(p, strokePaint)
                        val tray = Path().apply { moveTo(4f, 17f); lineTo(4f, 20f); lineTo(20f, 20f); lineTo(20f, 17f) }
                        canvas.drawPath(tray, strokePaint)
                    }
                    Kind.CHECK -> {
                        val p = Path().apply { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) }
                        canvas.drawPath(p, strokePaint)
                    }
                    Kind.ALERT -> {
                        canvas.drawCircle(12f, 12f, 9f, strokePaint)
                        canvas.drawLine(12f, 7.5f, 12f, 12.5f, strokePaint)
                        canvas.drawCircle(12f, 16f, 1.1f, fillPaint)
                    }
                    Kind.CLOCK -> {
                        canvas.drawCircle(12f, 12f, 9f, strokePaint)
                        canvas.drawLine(12f, 7f, 12f, 12f, strokePaint)
                        canvas.drawLine(12f, 12f, 15.5f, 14f, strokePaint)
                    }
                    Kind.GRID -> {
                        canvas.drawRoundRect(RectF(4f, 4f, 10.5f, 10.5f), 1.5f, 1.5f, strokePaint)
                        canvas.drawRoundRect(RectF(13.5f, 4f, 20f, 10.5f), 1.5f, 1.5f, strokePaint)
                        canvas.drawRoundRect(RectF(4f, 13.5f, 10.5f, 20f), 1.5f, 1.5f, strokePaint)
                        canvas.drawRoundRect(RectF(13.5f, 13.5f, 20f, 20f), 1.5f, 1.5f, strokePaint)
                    }
                    Kind.LIST_CHECK -> {
                        val p = Path().apply { moveTo(4f, 8f); lineTo(6f, 10f); lineTo(9.5f, 6f) }
                        canvas.drawPath(p, strokePaint)
                        canvas.drawLine(12.5f, 8f, 20f, 8f, strokePaint)
                        val p2 = Path().apply { moveTo(4f, 16f); lineTo(6f, 18f); lineTo(9.5f, 14f) }
                        canvas.drawPath(p2, strokePaint)
                        canvas.drawLine(12.5f, 16f, 20f, 16f, strokePaint)
                    }
                    Kind.SIDEBAR -> {
                        canvas.drawRoundRect(RectF(3f, 4f, 21f, 20f), 2.5f, 2.5f, strokePaint)
                        canvas.drawLine(9f, 4f, 9f, 20f, strokePaint)
                    }
                    Kind.TRASH -> {
                        canvas.drawLine(4f, 7f, 20f, 7f, strokePaint)
                        canvas.drawLine(9f, 4f, 15f, 4f, strokePaint)
                        val p = Path().apply { moveTo(6f, 7f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 7f) }
                        canvas.drawPath(p, strokePaint)
                    }
                    Kind.MESSAGE -> {
                        val p = Path().apply {
                            moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 16f); lineTo(9f, 16f); lineTo(5f, 20f); lineTo(5f, 16f); lineTo(4f, 16f); close()
                        }
                        canvas.drawPath(p, strokePaint)
                    }
                }
                canvas.restore()
            }

            override fun setAlpha(alpha: Int) {
                strokePaint.alpha = alpha
                fillPaint.alpha = alpha
            }

            override fun setColorFilter(cf: ColorFilter?) {
                strokePaint.colorFilter = cf
                fillPaint.colorFilter = cf
            }

            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }
}
