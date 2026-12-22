package com.myapps.compass

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class CompassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var azimuthDegrees: Float = 0f
    private var pitchDegrees: Float = 0f
    private var rollDegrees: Float = 0f

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = Color.parseColor("#1E293B")
    }

    private val dialFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#111723")
    }

    private val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.parseColor("#334155")
    }

    private val mediumTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = Color.parseColor("#64748B")
    }

    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.2f)
        color = Color.parseColor("#E2E8F0")
    }

    private val northTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = Color.parseColor("#FF453A")
    }

    private val degreeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = dp(12f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val cardinalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textSize = dp(24f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private val northLetterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF453A")
        textSize = dp(26f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private val intercardinalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = dp(13f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val lubberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FF453A")
    }

    private val lubberLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FF453A")
    }

    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.parseColor("#253047")
    }

    private val levelBubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#30D158")
    }

    private val trianglePath = Path()

    fun updateOrientation(azimuth: Float, pitch: Float, roll: Float) {
        azimuthDegrees = azimuth
        pitchDegrees = pitch
        rollDegrees = roll
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = min(width, height) / 2f - dp(24f)
        if (maxRadius <= 0f) return

        // Dial background circle
        canvas.drawCircle(cx, cy, maxRadius, dialFillPaint)
        canvas.drawCircle(cx, cy, maxRadius, outerRingPaint)

        // Draw rotating dial
        canvas.save()
        canvas.rotate(-azimuthDegrees, cx, cy)

        val tickOuter = maxRadius - dp(6f)
        for (deg in 0 until 360 step 2) {
            val rad = Math.toRadians((deg - 90).toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()

            val (tickLen, paint) = when {
                deg == 0 -> dp(18f) to northTickPaint
                deg % 30 == 0 -> dp(14f) to majorTickPaint
                deg % 10 == 0 -> dp(9f) to mediumTickPaint
                else -> dp(5f) to minorTickPaint
            }

            val startX = cx + (tickOuter - tickLen) * cosA
            val startY = cy + (tickOuter - tickLen) * sinA
            val endX = cx + tickOuter * cosA
            val endY = cy + tickOuter * sinA
            canvas.drawLine(startX, startY, endX, endY, paint)
        }

        // Red north triangle on the dial ring
        val northTriTipY = cy - tickOuter - dp(2f)
        val northTriBaseY = cy - tickOuter + dp(8f)
        trianglePath.reset()
        trianglePath.moveTo(cx, northTriTipY)
        trianglePath.lineTo(cx - dp(5f), northTriBaseY)
        trianglePath.lineTo(cx + dp(5f), northTriBaseY)
        trianglePath.close()
        canvas.drawPath(trianglePath, lubberPaint)

        // Degree labels every 30 degrees (kept upright)
        val degreeLabelRadius = maxRadius - dp(34f)
        for (deg in 0 until 360 step 30) {
            if (deg == 0 || deg == 90 || deg == 180 || deg == 270) continue
            drawUprightText(
                canvas = canvas,
                text = deg.toString(),
                angleDeg = deg.toFloat(),
                radius = degreeLabelRadius,
                cx = cx,
                cy = cy,
                paint = degreeTextPaint
            )
        }

        // Cardinal directions (N, E, S, W) kept upright
        val cardinalRadius = maxRadius - dp(44f)
        drawUprightText(canvas, "N", 0f, cardinalRadius, cx, cy, northLetterPaint)
        drawUprightText(canvas, "E", 90f, cardinalRadius, cx, cy, cardinalPaint)
        drawUprightText(canvas, "S", 180f, cardinalRadius, cx, cy, cardinalPaint)
        drawUprightText(canvas, "W", 270f, cardinalRadius, cx, cy, cardinalPaint)

        // Intercardinal directions (NE, SE, SW, NW) kept upright
        val interRadius = maxRadius - dp(66f)
        drawUprightText(canvas, "NE", 45f, interRadius, cx, cy, intercardinalPaint)
        drawUprightText(canvas, "SE", 135f, interRadius, cx, cy, intercardinalPaint)
        drawUprightText(canvas, "SW", 225f, interRadius, cx, cy, intercardinalPaint)
        drawUprightText(canvas, "NW", 315f, interRadius, cx, cy, intercardinalPaint)

        canvas.restore()

        // Fixed center crosshair + bubble level
        val innerRingRadius = maxRadius * 0.24f
        canvas.drawCircle(cx, cy, innerRingRadius, crosshairPaint)
        canvas.drawLine(cx - innerRingRadius - dp(10f), cy, cx + innerRingRadius + dp(10f), cy, crosshairPaint)
        canvas.drawLine(cx, cy - innerRingRadius - dp(10f), cx, cy + innerRingRadius + dp(10f), crosshairPaint)

        val isLevel = abs(pitchDegrees) <= 4f && abs(rollDegrees) <= 4f
        levelBubblePaint.color = if (isLevel) {
            Color.parseColor("#30D158")
        } else {
            Color.parseColor("#64748B")
        }

        val maxOffset = innerRingRadius - dp(7f)
        val rawDx = (-rollDegrees / 45f) * maxOffset
        val rawDy = (pitchDegrees / 45f) * maxOffset
        val dist = hypot(rawDx.toDouble(), rawDy.toDouble()).toFloat()
        val scale = if (dist > maxOffset && dist > 0f) maxOffset / dist else 1f
        canvas.drawCircle(cx + rawDx * scale, cy + rawDy * scale, dp(5.5f), levelBubblePaint)

        // Fixed top heading pointer (lubber line)
        val pointerBottomY = cy - maxRadius - dp(4f)
        val pointerTopY = pointerBottomY - dp(16f)
        canvas.drawLine(cx, pointerTopY, cx, pointerBottomY + dp(8f), lubberLinePaint)

        trianglePath.reset()
        trianglePath.moveTo(cx, pointerBottomY + dp(6f))
        trianglePath.lineTo(cx - dp(6f), pointerTopY + dp(4f))
        trianglePath.lineTo(cx + dp(6f), pointerTopY + dp(4f))
        trianglePath.close()
        canvas.drawPath(trianglePath, lubberPaint)
    }

    private fun drawUprightText(
        canvas: Canvas,
        text: String,
        angleDeg: Float,
        radius: Float,
        cx: Float,
        cy: Float,
        paint: Paint
    ) {
        val rad = Math.toRadians((angleDeg - 90f).toDouble())
        val tx = cx + radius * cos(rad).toFloat()
        val ty = cy + radius * sin(rad).toFloat()

        canvas.save()
        canvas.translate(tx, ty)
        canvas.rotate(azimuthDegrees)
        val baselineOffset = (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(text, 0f, -baselineOffset, paint)
        canvas.restore()
    }
}
