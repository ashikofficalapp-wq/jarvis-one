package com.jarvis.assistant.service

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import com.jarvis.assistant.ui.home.DuoMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sin

/**
 * Small round floating face (72dp) shown ONLY outside the app while talking.
 * Same effect as the main screen (Jarvis Two shader from DuoCharacters:
 * hair/clothes sway, shimmer, scan-reveal; face/neck frozen), for both
 * the boy and the girl. Duo: both together inside the small circle,
 * boy left, girl right, very close. Solo: only the one being talked to.
 * Small voice bars on the black part under the hoodie move with the voice.
 * Hidden inside the app and hidden when the conversation ends.
 * Needs the draw-over-apps permission (Settings -> floating window).
 */
class FloatingFace(private val context: Context) {

    private val appContext = context.applicationContext
    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var root: FrameLayout? = null
    private var glView: GLSurfaceView? = null
    private var bars: VoiceBarsView? = null
    private var renderer: FloatingRenderer? = null
    private var params: WindowManager.LayoutParams? = null

    @Volatile var audioLevel: Float = 0f
        set(value) {
            field = value
            renderer?.audioLevel = value
            bars?.audioLevel = value
        }

    fun canShow(): Boolean = Settings.canDrawOverlays(appContext)

    /** Show (or switch solo/duo). No-op without overlay permission. */
    fun show(mode: DuoMode) {
        handler.post {
            if (!canShow()) return@post
            val existing = root
            if (existing != null) {
                renderer?.mode = mode
                return@post
            }
            val density = appContext.resources.displayMetrics.density
            val sizePx = (72 * density).toInt()

            val r = FloatingRenderer(appContext).apply {
                this.mode = mode
                this.audioLevel = this@FloatingFace.audioLevel
            }
            val gl = GLSurfaceView(appContext).apply {
                setEGLContextClientVersion(2)
                setEGLConfigChooser(8, 8, 8, 8, 0, 0)
                holder.setFormat(PixelFormat.TRANSLUCENT)
                setZOrderOnTop(true)
                setRenderer(r)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            }
            val voiceBars = VoiceBarsView(appContext).apply {
                audioLevel = this@FloatingFace.audioLevel
            }
            val container = FrameLayout(appContext).apply {
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: Outline) {
                        outline.setOval(0, 0, v.width, v.height)
                    }
                }
                setBackgroundColor(0xFF000000.toInt())
                addView(gl, FrameLayout.LayoutParams(sizePx, sizePx))
                // Voice bars low on the circle, on the black part under the hoodie.
                val barW = (34 * density).toInt()
                val barH = (14 * density).toInt()
                addView(
                    voiceBars,
                    FrameLayout.LayoutParams(barW, barH).apply {
                        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                        bottomMargin = (7 * density).toInt()
                    }
                )
            }

            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val lp = WindowManager.LayoutParams(
                sizePx, sizePx, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 24
                y = 160
            }
            attachDrag(container, lp)
            runCatching { windowManager.addView(container, lp) }
                .onSuccess {
                    root = container
                    glView = gl
                    bars = voiceBars
                    renderer = r
                    params = lp
                    gl.onResume()
                }
        }
    }

    fun hide() {
        handler.post {
            glView?.onPause()
            root?.let { runCatching { windowManager.removeView(it) } }
            root = null
            glView = null
            bars = null
            renderer = null
            params = null
        }
    }

    private fun attachDrag(view: View, lp: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = lp.x; startY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    // Gravity is TOP|END, so x grows leftwards.
                    lp.x = startX - (event.rawX - downX).toInt()
                    lp.y = startY + (event.rawY - downY).toInt()
                    runCatching { windowManager.updateViewLayout(v, lp) }
                    true
                }
                else -> false
            }
        }
    }

    /** Five thin white bars that move with the voice level. */
    private class VoiceBarsView(context: Context) : View(context) {
        @Volatile var audioLevel: Float = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        init {
            // Bars sit inside the picture, on the black part under the
            // hoodie, and follow the theme colour automatically:
            // dark theme -> white bars, light theme -> black bars.
            val dark = context.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
                .getBoolean("dark_theme", true)
            paint.color = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        private val startMs = System.currentTimeMillis()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val level = audioLevel.coerceIn(0f, 1f)
            val t = (System.currentTimeMillis() - startMs) / 1000.0
            val count = 5
            val barW = width * 0.09f
            val gap = width * 0.11f
            val totalW = count * barW + (count - 1) * gap
            var x = (width - totalW) / 2f
            val cy = height / 2f
            for (i in 0 until count) {
                val wave = 0.35f + 0.65f * kotlin.math.abs(sin(t * 6.0 + i * 1.1)).toFloat()
                val h = height * (0.18f + 0.82f * level * wave)
                canvas.drawRoundRect(x, cy - h / 2f, x + barW, cy + h / 2f, barW / 2f, barW / 2f, paint)
                x += barW + gap
            }
            postInvalidateOnAnimation()
        }
    }

    /**
     * Same Jarvis Two shader as DuoCharacters on the main screen:
     * strand sway, shimmer, scan-reveal; face/neck frozen via A[3].
     */
    private class FloatingRenderer(private val context: Context) : GLSurfaceView.Renderer {
        @Volatile var mode: DuoMode = DuoMode.SOLO_BOY
        @Volatile var audioLevel: Float = 0f

        private var program = 0
        private var boyTex = 0
        private var girlTex = 0
        private var startNs = System.nanoTime()
        private var lastMode: DuoMode? = null
        private var scanStartNs = System.nanoTime()

        private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
            }

        // Vertex shader: same as DuoCharacters (Jarvis Two + scale/offset).
        private val vs = """
            attribute vec2 p; varying vec2 v; uniform vec3 tr;
            void main(){ v = vec2(p.x*.5+.5, .5-p.y*.5);
              gl_Position = vec4(p*tr.x + tr.yz, 0., 1.); }
        """.trimIndent()

        // Fragment shader: exact Jarvis Two effect code, same as DuoCharacters.
        private val fs = """
            precision highp float;
            varying vec2 v; uniform sampler2D tx; uniform float t,amp,al,rv,sg; uniform vec4 A[3];
            float ss(float a,float b,float x){x=clamp((x-a)/(b-a),0.,1.);return x*x*(3.-2.*x);}
            void main(){vec2 u=(v-.5)/.94+.5;if(u.x<0.||u.x>1.||u.y<0.||u.y>1.){gl_FragColor=vec4(0.);return;}
            float w=1.;for(int i=0;i<3;i++){w=min(w,ss(1.,2.,length((u-A[i].xy)/A[i].zw)));}
            float g=.65+.35*sin(t*.55+u.x*3.);
            vec2 d=vec2(sin(t*1.5+u.y*9.+u.x*6.)*.6+sin(t*2.4+u.y*19.-u.x*8.)*.4,sin(t*1.2+u.x*10.+u.y*5.)*.4)*amp*g*w;
            vec4 c=texture2D(tx,clamp(u-d,0.,1.));
            float sh=.5+.5*sin(u.y*13.-t*2.2+u.x*6.);
            float band=exp(-pow((u.y-rv+.05)/.035,2.))*step(rv,1.12);
            c=clamp(c*(1.+w*sg*sh*sh+band*2.2),0.,1.);
            float e=ss(0.,.08,u.x)*ss(0.,.08,1.-u.x)*ss(0.,.08,u.y)*ss(0.,.12,1.-u.y);
            gl_FragColor=c*(al*e*(1.-ss(rv-.12,rv,u.y)));}
        """.trimIndent()

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            program = buildProgram(vs, fs)
            boyTex = loadTexture("jarvis_boy.webp")
            girlTex = loadTexture("nova_girl.webp")
            startNs = System.nanoTime()
            scanStartNs = startNs
            lastMode = null
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            GLES20.glViewport(0, 0, width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            val now = System.nanoTime()
            if (mode != lastMode) {
                lastMode = mode
                scanStartNs = now
            }
            val t = (now - startNs) / 1e9f
            val scan = ((now - scanStartNs) / 1e9f / 1.2f).coerceIn(0f, 1.3f) * 1.3f - 0.1f
            val amp = 0.004f + audioLevel.coerceIn(0f, 1f) * 0.006f
            val sg = 0.25f + audioLevel.coerceIn(0f, 1f) * 0.45f

            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glUseProgram(program)

            when (mode) {
                DuoMode.DUO -> {
                    // Both inside the small circle: boy left, girl right, very close.
                    draw(girlTex, t, amp, sg, scan, scale = 0.62f, ox = 0.30f, oy = 0f, alpha = 1f)
                    draw(boyTex, t, amp, sg, scan, scale = 0.62f, ox = -0.30f, oy = 0f, alpha = 1f)
                }
                DuoMode.SOLO_BOY ->
                    draw(boyTex, t, amp, sg, scan, scale = 0.95f, ox = 0f, oy = 0f, alpha = 1f)
                DuoMode.SOLO_GIRL ->
                    draw(girlTex, t, amp, sg, scan, scale = 0.95f, ox = 0f, oy = 0f, alpha = 1f)
            }
        }

        private fun draw(tex: Int, t: Float, amp: Float, sg: Float, rv: Float,
                         scale: Float, ox: Float, oy: Float, alpha: Float) {
            if (alpha <= 0.01f || scale <= 0.01f) return
            val pLoc = GLES20.glGetAttribLocation(program, "p")
            GLES20.glEnableVertexAttribArray(pLoc)
            GLES20.glVertexAttribPointer(pLoc, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "tr"), scale, ox, oy)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "t"), t)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "amp"), amp)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "al"), alpha)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "rv"), rv)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "sg"), sg)
            // Frozen face/neck ellipses, same as DuoCharacters.
            val a = floatArrayOf(
                0.50f, 0.34f, 0.20f, 0.26f,
                0.50f, 0.62f, 0.16f, 0.20f,
                0.50f, 0.50f, 0.30f, 0.45f
            )
            GLES20.glUniform4fv(GLES20.glGetUniformLocation(program, "A"), 3, a, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "tx"), 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(pLoc)
        }

        private fun buildProgram(vs: String, fs: String): Int {
            fun shader(type: Int, src: String): Int {
                val s = GLES20.glCreateShader(type)
                GLES20.glShaderSource(s, src)
                GLES20.glCompileShader(s)
                return s
            }
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(p)
            return p
        }

        private fun loadTexture(asset: String): Int {
            val bmp = context.assets.open(asset).use { BitmapFactory.decodeStream(it) }
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()
            return ids[0]
        }
    }
}
