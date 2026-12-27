package com.jarvis.assistant.features

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.data.JarvisPreferences

/**
 * Live subtitle band on any screen (v42, user order 2026-12-26):
 * while talking, what the user says appears as text in the language
 * he spoke it (as the recognizer returns it), and what the assistant
 * says appears too, so understanding is easier. Text only from
 * speech - no screen capture, nothing read off banking/password
 * screens. Needs Display over other apps; silently no-ops without
 * it. Auto-hides a few seconds after the last line.
 */
object LiveSubtitleOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var root: LinearLayout? = null
    private var userLabel: TextView? = null
    private var userText: TextView? = null
    private var asstLabel: TextView? = null
    private var asstText: TextView? = null
    private var hideRunnable: Runnable? = null

    private fun enabled(context: Context): Boolean =
        runCatching { JarvisPreferences(context).isLiveSubtitleEnabled() }
            .getOrDefault(true)

    private fun dp(context: Context, v: Float): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v,
            context.resources.displayMetrics
        ).toInt()

    private fun ensure(context: Context): Boolean {
        if (!enabled(context)) return false
        if (!Settings.canDrawOverlays(context)) return false
        if (root != null) return true
        val ctx = context.applicationContext
        fun label(color: Int): TextView = TextView(ctx).apply {
            textSize = 11f
            setTextColor(color)
            setPadding(0, 0, 0, dp(ctx, 1f))
        }
        fun body(): TextView = TextView(ctx).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.START
        }
        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 14f), dp(ctx, 9f), dp(ctx, 14f), dp(ctx, 10f))
            background = GradientDrawable().apply {
                cornerRadius = dp(ctx, 14f).toFloat()
                setColor(0xE612161C.toInt())
                setStroke(dp(ctx, 1f), 0x6600E5FF)
            }
        }
        userLabel = label(0xFF7CFC9A.toInt()).apply { text = "You"; visibility = View.GONE }
        userText = body().apply { visibility = View.GONE }
        asstLabel = label(0xFF6FE7FF.toInt()).apply { visibility = View.GONE }
        asstText = body().apply { visibility = View.GONE }
        layout.addView(userLabel)
        layout.addView(userText)
        layout.addView(asstLabel)
        layout.addView(asstText)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            x = 0
            y = dp(ctx, 72f)
            horizontalMargin = 0.03f
        }
        return runCatching {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.addView(layout, params)
            root = layout
            true
        }.getOrDefault(false)
    }

    private fun scheduleHide(context: Context, delayMs: Long) {
        hideRunnable?.let { main.removeCallbacks(it) }
        val r = Runnable { hideNow(context) }
        hideRunnable = r
        main.postDelayed(r, delayMs)
    }

    /** User speech, partial or final, exactly as recognized. */
    fun showUser(context: Context, text: String?) {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return
        main.post {
            if (!ensure(context)) return@post
            userLabel?.text = "You"
            userLabel?.visibility = View.VISIBLE
            userText?.text = t
            userText?.visibility = View.VISIBLE
            scheduleHide(context, 5_000L)
        }
    }

    /** Assistant speech line, live as it is spoken. */
    fun showAssistant(context: Context, personaName: String, text: String?) {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return
        main.post {
            if (!ensure(context)) return@post
            asstLabel?.text = personaName.ifBlank { "Jarvis" }
            asstLabel?.visibility = View.VISIBLE
            asstText?.text = t
            asstText?.visibility = View.VISIBLE
            scheduleHide(context, 6_000L)
        }
    }

    fun hide(context: Context) {
        main.post { hideNow(context) }
    }

    private fun hideNow(context: Context) {
        hideRunnable?.let { main.removeCallbacks(it) }
        hideRunnable = null
        val view = root ?: return
        root = null
        userLabel = null; userText = null
        asstLabel = null; asstText = null
        runCatching {
            val wm = context.applicationContext
                .getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeView(view)
        }
    }
}
