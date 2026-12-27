package com.jarvis.assistant.ui.home

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sin

enum class DuoMode { SOLO_BOY, SOLO_GIRL, DUO }

/**
 * Jarvis Two character effect, same shader as Jarvis Two:
 * hair + clothes strands sway, light shimmer travels along strands,
 * scan-reveal on start and on switch. Face/neck stay frozen.
 * Duo: second character emerges from inside the first, same size, no zoom.
 * Solo switch: called one zooms in, previous zooms out, same place.
 */
@Composable
fun DuoCharacters(mode: DuoMode, audioLevel: Float, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val renderer = remember { DuoRenderer(context) }
    renderer.mode = mode
    renderer.audioLevel = audioLevel
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            GLSurfaceView(ctx).apply {
                setEGLContextClientVersion(2)
                setEGLConfigChooser(8, 8, 8, 8, 0, 0)
                holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
                setZOrderOnTop(true)
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            }
        }
    )
}

private class DuoRenderer(private val context: Context) : GLSurfaceView.Renderer {
    @Volatile var mode: DuoMode = DuoMode.DUO
    @Volatile var audioLevel: Float = 0f

    private var program = 0
    private var boyTex = 0
    private var girlTex = 0
    private var startNs = System.nanoTime()
    private var lastMode: DuoMode? = null
    private var modeStartNs = System.nanoTime()
    private var scanStartNs = System.nanoTime()

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
        }

    // Vertex shader: same as Jarvis Two, plus scale/offset for duo/solo moves.
    private val vs = """
        attribute vec2 p; varying vec2 v; uniform vec3 tr;
        void main(){ v = vec2(p.x*.5+.5, .5-p.y*.5);
          gl_Position = vec4(p*tr.x + tr.yz, 0., 1.); }
    """.trimIndent()

    // Fragment shader: exact Jarvis Two effect code.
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
            modeStartNs = now
            scanStartNs = now
        }
        val t = (now - startNs) / 1e9f
        val mt = ((now - modeStartNs) / 1e9f).coerceIn(0f, 1f)
        val e = mt * mt * (3f - 2f * mt)
        val scan = ((now - scanStartNs) / 1e9f / 1.2f).coerceIn(0f, 1.3f) * 1.3f - 0.1f
        val amp = 0.004f + audioLevel.coerceIn(0f, 1f) * 0.006f
        val sg = 0.25f + audioLevel.coerceIn(0f, 1f) * 0.45f

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(program)

        when (mode) {
            DuoMode.DUO -> {
                // Boy left, girl right, very close. Girl emerges from inside boy:
                // starts at boy's place, same size, separates out. No zoom.
                draw(girlTex, t, amp, sg, scan, scale = 0.62f, ox = -0.30f + 0.60f * e, oy = 0f, alpha = e)
                draw(boyTex, t, amp, sg, scan, scale = 0.62f, ox = -0.30f, oy = 0f, alpha = 1f)
            }
            DuoMode.SOLO_BOY -> {
                // Zoom in same place; girl zooms out and hides.
                draw(girlTex, t, amp, sg, scan, scale = 0.85f * (1f - e), ox = 0f, oy = 0f, alpha = 1f - e)
                draw(boyTex, t, amp, sg, scan, scale = 0.85f * (0.1f + 0.9f * e), ox = 0f, oy = 0f, alpha = e)
            }
            DuoMode.SOLO_GIRL -> {
                draw(boyTex, t, amp, sg, scan, scale = 0.85f * (1f - e), ox = 0f, oy = 0f, alpha = 1f - e)
                draw(girlTex, t, amp, sg, scan, scale = 0.85f * (0.1f + 0.9f * e), ox = 0f, oy = 0f, alpha = e)
            }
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
        // Frozen face/neck ellipses (same idea as Jarvis Two A[3]).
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
