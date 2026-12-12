package com.danyal.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * Монохромный орб: тонкое кольцо, насечки по кругу, дуга состояния.
 * Никаких градиентных «шариков» — только линия, точка и пустота.
 */
class OrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class State { IDLE, BUSY, SUCCESS, ERROR }

    private var state = State.IDLE
    private var progress = 0f
    private var breathe = 0f
    private var spin = 0f
    private var enter = 1f

    private val white = Color.parseColor("#FFFFFF")
    private val soft = Color.parseColor("#E6E6E6")
    private val mute = Color.parseColor("#6E6E6E")
    private val hair = Color.parseColor("#232323")
    private val tick = Color.parseColor("#5E5E5E")

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ticks = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeWidth = dp(1f)
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    private val oval = RectF()

    private val breatheAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 3400
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = LinearInterpolator()
        addUpdateListener {
            breathe = it.animatedValue as Float
            if (state == State.IDLE) invalidate()
        }
    }

    private val spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1500
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            spin = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        isClickable = false
        isFocusable = false
    }

    fun setState(newState: State, newProgress: Float = 0f) {
        state = newState
        progress = newProgress.coerceIn(0f, 1f)
        when (newState) {
            State.IDLE -> {
                if (spinAnim.isStarted) spinAnim.cancel()
                spin = 0f
                if (!breatheAnim.isStarted) breatheAnim.start()
            }
            State.BUSY -> {
                if (breatheAnim.isStarted) breatheAnim.cancel()
                if (!spinAnim.isStarted) spinAnim.start()
            }
            State.SUCCESS, State.ERROR -> {
                if (spinAnim.isStarted) spinAnim.cancel()
                if (breatheAnim.isStarted) breatheAnim.cancel()
                spin = 0f
            }
        }
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            addUpdateListener {
                enter = it.animatedValue as Float
                invalidate()
            }
        }.start()
        invalidate()
    }

    fun setProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        if (state == State.BUSY) invalidate()
    }

    override fun onDetachedFromWindow() {
        breatheAnim.cancel()
        spinAnim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - dp(22f)

        // мягкое свечение только в рабочем состоянии — очень слабое
        if (state == State.SUCCESS) {
            glow.shader = RadialGradient(
                cx, cy, r * 1.05f,
                intArrayOf(Color.argb(16, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 1.05f, glow)
        }

        // насечки: 96 шт, у работающего состояния светятся
        val activeAlpha = when (state) {
            State.SUCCESS -> 0.55f
            State.BUSY -> 0.30f
            State.ERROR -> 0.20f
            State.IDLE -> 0.44f + 0.18f * breathe
        }
        ticks.color = tick
        ticks.alpha = (255 * activeAlpha).toInt()
        val tickR0 = r + dp(7f)
        val tickR1 = tickR0 + dp(5f)
        for (i in 0 until 96) {
            val a = Math.toRadians((i * 360.0 / 96.0))
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            canvas.drawLine(
                cx + c * tickR0, cy + s * tickR0,
                cx + c * tickR1, cy + s * tickR1,
                ticks
            )
        }

        oval.set(cx - r, cy - r, cx + r, cy + r)

        // базовое кольцо
        ring.color = hair
        ring.strokeWidth = dp(1f)
        ring.alpha = 255
        canvas.drawArc(oval, 0f, 360f, false, ring)

        ring.strokeWidth = dp(2f)
        when (state) {
            State.IDLE -> {
                ring.color = soft
                ring.alpha = (110 + 70 * breathe).toInt()
                canvas.drawArc(oval, -90f, 360f, false, ring)
            }
            State.BUSY -> {
                ring.color = Color.parseColor("#3A3A3A")
                ring.alpha = 255
                canvas.drawArc(oval, 0f, 360f, false, ring)
                ring.color = white
                if (progress > 0f) {
                    canvas.drawArc(oval, -90f, 360f * progress, false, ring)
                } else {
                    canvas.drawArc(oval, spin - 90f, 64f, false, ring)
                }
            }
            State.SUCCESS -> {
                ring.color = white
                ring.alpha = (200 + 55 * enter).toInt()
                canvas.drawArc(oval, -90f, 360f, false, ring)
                ring.strokeWidth = dp(1f)
                ring.alpha = 90
                oval.set(cx - r * 0.9f, cy - r * 0.9f, cx + r * 0.9f, cy + r * 0.9f)
                canvas.drawArc(oval, 0f, 360f, false, ring)
                oval.set(cx - r, cy - r, cx + r, cy + r)
            }
            State.ERROR -> {
                ring.color = mute
                ring.alpha = 235
                var start = -90f
                repeat(8) {
                    canvas.drawArc(oval, start, 26f, false, ring)
                    start += 45f
                }
            }
        }

        // точка только в ошибке: в остальных состояниях центр занят подписью
        if (state == State.ERROR) {
            dot.color = mute
            dot.alpha = 200
            canvas.drawCircle(cx, cy, dp(2.6f), dot)
        }
    }
}