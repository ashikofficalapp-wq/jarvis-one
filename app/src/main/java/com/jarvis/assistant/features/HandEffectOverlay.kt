package com.jarvis.assistant.features

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Jarvis click HUD effect overlay (v38, user order; hand
 * control removed same night at his word).
 * One full-screen, non-touchable overlay on any screen:
 * - Jarvis click: animated hand glides to the exact click point,
 *   pinches, and a ripple shows where Jarvis clicked.
 * Needs Display over other apps; silently no-ops without it so
 * clicks themselves never break.
 */
object HandEffectOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var view: EffectView? = null
    private var appContext: Context? = null

    private fun ensure(context: Context): EffectView? {
        if (!Settings.canDrawOverlays(context)) return null
        appContext = context.applicationContext
        view?.let { return it }
        val ctx = context.applicationContext
        val v = EffectView(ctx)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        return runCatching {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE)
                as WindowManager
            wm.addView(v, params)
            view = v
            v
        }.getOrNull()
    }


    /** Jarvis is clicking at pixel x/y: hand glides there + pinch ripple. */
    fun jarvisClick(context: Context, x: Float, y: Float) {
        if (x <= 0f || y <= 0f) return
        main.post { ensure(context)?.jarvisClick(x, y) }
    }

    /** Jarvis click on a node: effect at the node's centre. */
    fun jarvisClickNode(context: Context, node: AccessibilityNodeInfo?) {
        node ?: return
        val r = Rect()
        runCatching { node.getBoundsInScreen(r) }
        if (r.width() <= 0 || r.height() <= 0) return
        jarvisClick(context, r.centerX().toFloat(), r.centerY().toFloat())
    }

    /** Jarvis swipe/scroll: hand glides along the swipe path. */
    fun jarvisSwipe(context: Context, x1: Float, y1: Float, x2: Float, y2: Float) {
        main.post { ensure(context)?.jarvisSwipe(x1, y1, x2, y2) }
    }

    private class EffectView(context: Context) : View(context) {
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF00E5FF.toInt(); style = Paint.Style.STROKE
            strokeWidth = 5f; strokeCap = Paint.Cap.ROUND
            setShadowLayer(18f, 0f, 0f, 0xFF00E5FF.toInt())
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x6600E5FF; style = Paint.Style.FILL
            setShadowLayer(16f, 0f, 0f, 0xFF00E5FF.toInt())
        }
        private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.FILL
        }

        // Jarvis click animation
        private var animStart = 0L
        private var fromX = 0f; private var fromY = 0f
        private var toX = 0f; private var toY = 0f
        private var swipeMode = false
        private var lastJarvisX = -1f; private var lastJarvisY = -1f

        fun jarvisClick(x: Float, y: Float) {
            fromX = if (lastJarvisX > 0) lastJarvisX else x
            fromY = if (lastJarvisY > 0) lastJarvisY + 220f else y + 220f
            toX = x; toY = y; swipeMode = false
            animStart = System.currentTimeMillis()
            lastJarvisX = x; lastJarvisY = y
            invalidate()
        }

        fun jarvisSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
            fromX = x1; fromY = y1; toX = x2; toY = y2
            swipeMode = true
            animStart = System.currentTimeMillis()
            lastJarvisX = x2; lastJarvisY = y2
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val now = System.currentTimeMillis()
            val elapsed = now - animStart
            val total = if (swipeMode) 700L else 950L
            if (animStart > 0 && elapsed < total) {
                drawJarvisHand(canvas, elapsed)
                postInvalidateDelayed(16L)
            }
        }

        /** Original blue HUD: rotating arc rings, ticks, target-lock brackets. */
        private fun drawHudRings(
            canvas: Canvas, x: Float, y: Float,
            scale: Float, locked: Boolean
        ) {
            val now = System.currentTimeMillis()
            val rot = (now % 3600L) / 10f // degrees, slow spin
            val r1 = 46f * scale; val r2 = 62f * scale; val r3 = 78f * scale
            val rect = android.graphics.RectF(x - r2, y - r2, x + r2, y + r2)
            // Outer segmented ring rotating one way
            for (k in 0 until 6) {
                canvas.drawArc(rect, rot + k * 60f, 38f, false, glow)
            }
            // Inner ring rotating the other way
            val rect1 = android.graphics.RectF(x - r1, y - r1, x + r1, y + r1)
            for (k in 0 until 4) {
                canvas.drawArc(rect1, -rot * 1.4f + k * 90f, 55f, false, glow)
            }
            canvas.drawCircle(x, y, r3, glow)
            // Tick marks around outer ring
            for (k in 0 until 24) {
                val a = Math.toRadians((k * 15f + rot * 0.5f).toDouble())
                val inner = if (k % 6 == 0) r3 - 14f else r3 - 8f
                canvas.drawLine(
                    x + (cos(a) * inner).toFloat(), y + (sin(a) * inner).toFloat(),
                    x + (cos(a) * r3).toFloat(), y + (sin(a) * r3).toFloat(), glow
                )
            }
            // Target-lock corner brackets (close in when locked/pinch)
            val b = if (locked) 54f * scale else 92f * scale
            val len = 26f * scale
            for ((sx, sy) in listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)) {
                canvas.drawLine(x + sx * b, y + sy * b, x + sx * (b - len), y + sy * b, glow)
                canvas.drawLine(x + sx * b, y + sy * b, x + sx * b, y + sy * (b - len), glow)
            }
            // Crosshair
            canvas.drawLine(x - 20f, y, x - 9f, y, glow)
            canvas.drawLine(x + 9f, y, x + 20f, y, glow)
            canvas.drawLine(x, y - 20f, x, y - 9f, glow)
            canvas.drawLine(x, y + 9f, x, y + 20f, glow)
            canvas.drawCircle(x, y, 5f, core)
        }

        private fun drawJarvisHand(canvas: Canvas, elapsed: Long) {
            val glideMs = if (swipeMode) 480L else 380L
            val t = (elapsed.toFloat() / glideMs).coerceIn(0f, 1f)
            val ease = 1f - (1f - t) * (1f - t) // ease-out
            val x = fromX + (toX - fromX) * ease
            val y = fromY + (toY - fromY) * ease
            // Trail along glide
            for (k in 1..6) {
                val tt = (ease - k * 0.05f).coerceAtLeast(0f)
                fill.alpha = 90 - k * 12
                canvas.drawCircle(
                    fromX + (toX - fromX) * tt,
                    fromY + (toY - fromY) * tt, 12f - k, fill
                )
            }
            fill.alpha = 0x66
            val pinching = elapsed >= glideMs
            drawHand(canvas, x, y, pinching, 1.15f)
            // Target lock: HUD rings shrink onto the exact point.
            val lockScale = if (pinching) 0.72f else 1.25f - 0.45f * ease
            drawHudRings(canvas, x, y, lockScale, pinching)
            if (pinching && !swipeMode) {
                // Click ripple rings expanding from exact point
                val rt = ((elapsed - glideMs).toFloat() / 500f).coerceIn(0f, 1f)
                for (ring in 0..1) {
                    val rr = 30f + rt * 90f + ring * 34f
                    glow.alpha = ((1f - rt) * 255).toInt().coerceIn(0, 255)
                    canvas.drawCircle(toX, toY, rr, glow)
                }
                glow.alpha = 255
            }
        }

        /** Glowing stylised hand: palm + fingers; pinch closes thumb/index. */
        private fun drawHand(
            canvas: Canvas, cx: Float, cy: Float,
            pinch: Boolean, scale: Float
        ) {
            val s = scale
            // Palm below-right of the point (fingertip at cx,cy)
            val palmX = cx + 34f * s; val palmY = cy + 58f * s
            canvas.drawCircle(palmX, palmY, 30f * s, fill)
            canvas.drawCircle(palmX, palmY, 30f * s, glow)
            // Index finger to the point
            canvas.drawLine(palmX - 14f * s, palmY - 22f * s, cx, cy, glow)
            canvas.drawCircle(cx, cy, 9f * s, fill)
            // Other fingers fanned, curling when pinch
            val curl = if (pinch) 0.45f else 1f
            val angles = doubleArrayOf(-1.15, -0.75, -0.38, 0.05)
            val lengths = floatArrayOf(52f, 60f, 54f, 42f)
            for (i in angles.indices) {
                val a = angles[i]
                val len = lengths[i] * s * curl
                val fx = palmX + (sin(a) * len).toFloat()
                val fy = palmY - (cos(a) * len).toFloat()
                canvas.drawLine(palmX, palmY - 18f * s, fx, fy, glow)
                canvas.drawCircle(fx, fy, 8f * s, fill)
            }
            // Thumb: reaches index tip when pinch
            val thumbX = if (pinch) cx + 10f * s else palmX - 42f * s
            val thumbY = if (pinch) cy + 12f * s else palmY - 6f * s
            canvas.drawLine(palmX - 24f * s, palmY + 6f * s, thumbX, thumbY, glow)
            canvas.drawCircle(thumbX, thumbY, 9f * s, fill)
            // Wrist trail down
            val path = Path().apply {
                moveTo(palmX, palmY + 26f * s)
                lineTo(palmX + 16f * s, palmY + 78f * s)
            }
            canvas.drawPath(path, glow)
            if (hypot(cx - palmX, cy - palmY) < 1f) return
        }
    }
}
