package com.danyal.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator

/**
 * Заставка: знак D рисуется штрихом, затем растворяется в вордмарке DANYAL.
 */
class SplashMarkView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private var t = 0f
    var onDone: (() -> Unit)? = null

    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(7f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    private val wordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.34f
    }

    private val dPath = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 100f)
    }

    private val bowl = Path()
    private var dLength = 0f
    private val measure = PathMeasure()

    init {
        wordPaint.typeface = try {
            resources.getFont(R.font.manrope)
        } catch (e: Exception) {
            Typeface.DEFAULT_BOLD
        }
        wordPaint.textSize = dp(30f)
        post { buildPaths() }
    }

    private fun buildPaths() {
        val h = dp(104f)
        val w = dp(56f)
        dPath.reset()
        dPath.moveTo(0f, 0f)
        dPath.lineTo(0f, h)
        bowl.reset()
        bowl.moveTo(0f, 0f)
        bowl.lineTo(w * 0.2f, 0f)
        bowl.cubicTo(
            w, 0f,
            w, h,
            w * 0.2f, h
        )
        bowl.lineTo(0f, h)
        val combined = Path().apply {
            addPath(dPath)
            addPath(bowl)
        }
        measure.setPath(combined, false)
        dLength = measure.length
        path = combined
        invalidate()
    }

    private var path = Path()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1700
        interpolator = PathInterpolator(0.22f, 0.61f, 0.24f, 1f)
        addUpdateListener {
            t = it.animatedValue as Float
            invalidate()
        }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                onDone?.invoke()
            }
        })
    }

    fun play() {
        t = 0f
        animator.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val reveal = (t / 0.42f).coerceIn(0f, 1f)
        val wordT = ((t - 0.60f) / 0.36f).coerceIn(0f, 1f)
        val markAlpha = ((0.58f - t) / 0.10f).coerceIn(0f, 1f)

        if (markAlpha > 0f) {
            val markW = dp(56f)
            val markH = dp(104f)
            val left = (width - markW) / 2f
            val top = (height - markH) / 2f

            canvas.save()
            // знак чуть уменьшается, когда уступает место вордмарку
            val scale = 1f - 0.04f * wordT
            canvas.scale(scale, scale, width / 2f, height / 2f)
            canvas.translate(left, top)

            markPaint.alpha = (255 * markAlpha).toInt()
            val partial = Path()
            measure.getSegment(0f, dLength * reveal, partial, true)
            canvas.drawPath(partial, markPaint)
            canvas.restore()
        }

        if (wordT > 0f) {
            wordPaint.alpha = (255 * wordT).toInt()
            val baseY = height / 2f - (wordPaint.descent() + wordPaint.ascent()) / 2f
            canvas.save()
            val scale = 0.94f + 0.06f * wordT
            canvas.scale(scale, scale, width / 2f, height / 2f)
            canvas.drawText("DANYAL", width / 2f, baseY, wordPaint)
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}