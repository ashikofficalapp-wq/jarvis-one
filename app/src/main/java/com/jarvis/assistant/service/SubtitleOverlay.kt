package com.jarvis.assistant.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Live subtitle on any screen, outside the app: only small text, no box,
 * no background. User line yellow, Jarvis line white, both ~11sp.
 * Uses the same draw-over-apps permission as FloatingFace.
 * Not touchable, never takes focus. Hidden when the talk ends.
 */
class SubtitleOverlay(private val context: Context) {

    private val appContext = context.applicationContext
    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var root: LinearLayout? = null
    private var userView: TextView? = null
    private var jarvisView: TextView? = null

    fun canShow(): Boolean = Settings.canDrawOverlays(appContext)

    fun show(userText: String, jarvisText: String) {
        if (userText.isBlank() && jarvisText.isBlank()) {
            hide()
            return
        }
        if (!canShow()) return
        val layout = root ?: build().also { root = it }
        userView?.text = if (userText.isBlank()) "" else "তুমি: $userText"
        jarvisView?.text = jarvisText
        if (layout.parent == null) {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dp(90)
            }
            runCatching { windowManager.addView(layout, params) }
        }
    }

    fun hide() {
        val layout = root ?: return
        if (layout.parent != null) {
            runCatching { windowManager.removeView(layout) }
        }
    }

    private fun build(): LinearLayout {
        val layout = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), 0, dp(24), 0)
        }
        userView = smallText(Color.YELLOW)
        jarvisView = smallText(Color.WHITE)
        layout.addView(userView)
        layout.addView(jarvisView)
        return layout
    }

    private fun smallText(color: Int): TextView = TextView(appContext).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        gravity = Gravity.CENTER
        // Slight shadow only, so the text stays readable on any screen.
        // No box, no background.
        setShadowLayer(3f, 0f, 1f, Color.BLACK)
    }

    private fun dp(value: Int): Int =
        (value * appContext.resources.displayMetrics.density).toInt()
}
