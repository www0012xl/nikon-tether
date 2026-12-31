package com.tether.d7100.ui

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.tether.d7100.util.GlDiag
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.MotionEvent
import android.view.TextureView
import android.view.VelocityTracker
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.tether.d7100.camera.LensSpec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

// =============================================================================================
// Model assets
//
// The 3D camera is NOT built from boxes or textured planes here. It is a real modelled asset:
// "Nikon D7100 SLR Camera + Nikkor 50mm 1.8D Lens" (Paul / original by swmo, CC-BY, via
// Sketchfab + Objaverse), ~182k triangles for the body and ~202k triangles for the 50mm lens,
// with the author's 20+ PBR material definitions (mottled plastic, leather grip, chrome, glass,
// red trim ...). The zoom lens is the lens assembly of "Camera Nikon D7100" (euforia.agencia,
// CC-BY). A small Python script converts those GLBs into the compact "TMSH" binary loaded below.
// The body cap (shown when no lens is recognised) is generated procedurally in world space aligned
// to the D7100 mount (../.tmp/make_bodycap.py).
// =============================================================================================

private const val REST_YAW = -24f
private const val REST_PITCH = 9f
private const val MIN_PITCH = -16f
private const val MAX_PITCH = 26f

/** Longest edge (px) of the offscreen render target. The result is upscaled with bilinear filtering. */
private const val MAX_RENDER_EDGE = 720

private const val ANIM_SWAP_MS = 1500L
private const val ANIM_DETACH_MS = 1100L
private const val ANIM_ATTACH_MS = 1300L

private class TmeshBatch(
    val vertexBuffer: FloatBuffer,
    val indexShort: ShortBuffer?,
    val indexInt: IntBuffer?,
    val indexCount: Int
) {
    var vbo = 0
    var ibo = 0
    var indexType = 0
    var uploaded = false
}

private class TmeshMaterial(
    val color: FloatArray,
    val spec: Float,
    val gloss: Float,
    val batches: List<TmeshBatch>
)

private class Tmesh(val materials: List<TmeshMaterial>, val triangles: Int)

private class LeReader(private val bb: ByteBuffer) {
    fun int(): Int = bb.int
    fun float(): Float = bb.float
    fun floats(n: Int): FloatArray {
        val a = FloatArray(n)
        // a FloatBuffer view starts at the ByteBuffer's current position, so index 0 maps there
        val dup = bb.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        dup.asFloatBuffer().get(a)
        bb.position(bb.position() + n * 4)
        return a
    }
    fun ints(n: Int): IntArray {
        val a = IntArray(n)
        val dup = bb.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        dup.asIntBuffer().get(a)
        bb.position(bb.position() + n * 4)
        return a
    }
}

private fun loadTmesh(context: Context, name: String): Tmesh {
    val bytes = context.assets.open("models/$name").use { it.readBytes() }
    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val magic = ByteArray(4)
    bb.get(magic)
    require(String(magic) == "TMSH") { "bad tmesh magic for $name" }
    val lr = LeReader(bb)
    val matCount = lr.int()
    val materials = ArrayList<TmeshMaterial>(matCount)
    var totalTris = 0
    repeat(matCount) {
        val color = floatArrayOf(lr.float(), lr.float(), lr.float())
        val spec = lr.float()
        val gloss = lr.float()
        val batchCount = lr.int()
        val batches = ArrayList<TmeshBatch>(batchCount)
        repeat(batchCount) {
            val hasUv = lr.int()
            val indexCount = lr.int()
            val vCount = lr.int()
            val pos = lr.floats(vCount * 3)
            val nrm = lr.floats(vCount * 3)
            val uv = if (hasUv == 1) lr.floats(vCount * 2) else null
            val idx = lr.ints(indexCount)
            val inter = FloatArray(vCount * 8)
            for (i in 0 until vCount) {
                val o = i * 8
                inter[o] = pos[i * 3]; inter[o + 1] = pos[i * 3 + 1]; inter[o + 2] = pos[i * 3 + 2]
                inter[o + 3] = nrm[i * 3]; inter[o + 4] = nrm[i * 3 + 1]; inter[o + 5] = nrm[i * 3 + 2]
                if (uv != null) { inter[o + 6] = uv[i * 2]; inter[o + 7] = uv[i * 2 + 1] }
            }
            val vb = ByteBuffer.allocateDirect(inter.size * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            vb.put(inter).position(0)
            val useShort = vCount <= 65535
            val isb: ShortBuffer?
            val iib: IntBuffer?
            if (useShort) {
                val sb = ShortBuffer.allocate(indexCount)
                for (k in 0 until indexCount) sb.put(k, (idx[k] and 0xFFFF).toShort())
                isb = sb; iib = null
            } else {
                val ib = ByteBuffer.allocateDirect(indexCount * 4).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                ib.put(idx).position(0)
                isb = null; iib = ib
            }
            batches.add(TmeshBatch(vb, isb, iib, indexCount))
            totalTris += indexCount / 3
        }
        materials.add(TmeshMaterial(color, spec, gloss, batches))
    }
    return Tmesh(materials, totalTris)
}

/** Parsed meshes are reused across GL surface re-creations (tab switches) to avoid re-parsing assets. */
private object MeshCache {
    private val map = HashMap<String, Tmesh>()
    fun get(context: Context, name: String): Tmesh = synchronized(map) {
        map.getOrPut(name) { loadTmesh(context, name) }
    }
}

// =============================================================================================
// Shaders
// =============================================================================================

private const val VERTEX_SHADER = """
uniform mat4 uMvp;
uniform mat4 uModel;
attribute vec3 aPos;
attribute vec3 aNormal;
attribute vec2 aUv;
varying vec3 vN;
varying vec2 vUv;
void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
    vN = mat3(uModel) * aNormal;
    vUv = aUv;
}
"""

private const val FRAGMENT_SHADER = """
precision highp float;
uniform vec3 uDiff;
uniform float uSpec;
uniform float uGloss;
uniform float uUseTex;
uniform float uAlpha;
uniform sampler2D uTex;
varying vec3 vN;
varying vec2 vUv;
void main() {
    vec4 tex = vec4(1.0);
    if (uUseTex > 0.5) {
        tex = texture2D(uTex, vec2(vUv.x, 1.0 - vUv.y));
    }
    vec3 base = uDiff * tex.rgb;
    vec3 n = normalize(vN);
    vec3 v = vec3(0.0, 0.0, 1.0);
    vec3 l1 = normalize(vec3(0.40, 0.70, 0.72));
    vec3 l2 = normalize(vec3(-0.65, 0.15, 0.50));
    vec3 l3 = normalize(vec3(0.05, -0.75, 0.35));
    float d1 = max(dot(n, l1), 0.0);
    float d2 = max(dot(n, l2), 0.0);
    float d3 = max(dot(n, l3), 0.0);
    vec3 h1 = normalize(l1 + v);
    float shin = mix(10.0, 240.0, uGloss * uGloss);
    float sp = pow(max(dot(n, h1), 0.0), shin) * (0.35 + uGloss);
    float fres = pow(1.0 - max(dot(n, v), 0.0), 4.0);
    float sky = smoothstep(-0.45, 0.75, n.y);
    vec3 env = mix(vec3(0.06, 0.06, 0.07), vec3(0.88, 0.92, 0.98), sky);
    env += vec3(0.60) * smoothstep(0.55, 1.0, max(dot(n, normalize(vec3(0.3, 0.5, 0.8))), 0.0));
    float rim = pow(1.0 - max(dot(n, v), 0.0), 3.0);
    vec3 col = base * (0.44 + 0.84 * d1 + 0.36 * d2 + 0.17 * d3)
             + uSpec * (shin > 100.0 ? vec3(sp) * 1.3 : vec3(sp) * 0.5)
             + uSpec * env * (0.10 + 0.90 * fres)
             + vec3(0.085, 0.095, 0.120) * rim;
    col = pow(col, vec3(1.0 / 2.2));
    float outAlpha = uAlpha * mix(1.0, tex.a, step(0.5, uUseTex));
    gl_FragColor = vec4(col, outAlpha);
}
"""

private const val FULLSCREEN_VERTEX_SHADER = """
attribute vec2 aPos;
varying vec2 vUv;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vUv = vec2(aPos.x * 0.5 + 0.5, aPos.y * 0.5 + 0.5);
}
"""

/** Dark studio backdrop: a soft slate spotlight behind the camera falling off to near-black. */
private const val BACKDROP_FRAGMENT_SHADER = """
precision mediump float;
varying vec2 vUv;
void main() {
    // normalised -1..1; the falloff reaches `outer` on every edge/corner so the stage blends
    // seamlessly into the card behind it (no visible rectangle)
    vec2 p = (vUv - vec2(0.5, 0.47)) * 2.0;
    float d = length(p * vec2(0.90, 1.20));
    // brighter slate-grey key pool: the all-black camera needs a clearly lighter backdrop to
    // read as a silhouette (dark-on-dark merged the body into the card before)
    vec3 inner = vec3(0.390, 0.425, 0.505);
    vec3 mid = vec3(0.170, 0.190, 0.235);
    vec3 outer = vec3(0.047, 0.051, 0.063);
    float k = smoothstep(0.02, 0.95, d);
    vec3 c = mix(inner, mid, smoothstep(0.0, 0.52, k));
    c = mix(c, outer, smoothstep(0.52, 1.0, k));
    gl_FragColor = vec4(c, 1.0);
}
"""

private const val SHADOW_FRAGMENT_SHADER = """
precision mediump float;
uniform float uSx;
varying vec2 vUv;
void main() {
    vec2 p = vUv * 2.0 - 1.0;
    vec2 c = (p - vec2(0.0, -0.78)) / vec2(uSx, 0.22);
    float d = length(c);
    float a = smoothstep(1.0, 0.0, d);
    a = a * a * 0.52;
    gl_FragColor = vec4(0.015, 0.017, 0.024, a);
}
"""

private const val BLIT_VERTEX_SHADER = """
attribute vec2 aPos;
attribute vec2 aUv;
varying vec2 vUv;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vUv = aUv;
}
"""

private const val BLIT_FRAGMENT_SHADER = """
precision mediump float;
uniform sampler2D uTex;
varying vec2 vUv;
void main() {
    gl_FragColor = vec4(texture2D(uTex, vUv).rgb, 1.0);
}
"""

/**
 * GLSurfaceView replacement built on [TextureView]: the GL output is composited like a normal
 * View, so Compose transitions (slide / fade / alpha / clipping) move it together with the rest
 * of the page and sibling pages can cover it. A SurfaceView is composited on its own layer,
 * which leaves the GL frame behind during tab transitions and exposes a white box when faded.
 */
class GlTextureView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {

    var renderer: GLSurfaceView.Renderer? = null

    /**
     * One GL session per SurfaceTexture: its EGL objects live only on its own render thread.
     * Keeping them inside the session (instead of in fields on the view) is what makes a fast
     * destroy -> available cycle safe: the teardown of the old session can never reach the EGL
     * context of a freshly started one (this used to blank the 3D model after leaving live view
     * in landscape, when the surface was recreated during the orientation change).
     */
    private class GlSession {
        var thread: HandlerThread? = null
        var handler: Handler? = null
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        @Volatile var alive = true
        @Volatile var dirty = true
    }

    @Volatile private var session: GlSession? = null

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    /**
     * Safe from any thread; renders one frame on the current GL thread. If the GL session was
     * torn down (surface recreated during an orientation change etc.) but a SurfaceTexture is
     * available again, a fresh session is started so the 3D view can never stay blank.
     */
    fun requestRender() {
        val s = session
        if (s == null || !s.alive) {
            val st = surfaceTexture
            if (isAvailable && st != null) startSession(st, width, height)
            return
        }
        val h = s.handler ?: return
        s.dirty = true
        h.post { if (s.alive) render(s) }
    }

    fun onResume() {}

    fun onPause() {
        stopSession()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        GlDiag.log?.invoke("GL surface 创建 ${width}x${height}")
        startSession(surface, width, height)
    }

    private fun startSession(surface: SurfaceTexture, width: Int, height: Int) {
        stopSession()
        val s = GlSession()
        val t = HandlerThread("TetherGL")
        t.start()
        val h = Handler(t.looper)
        s.thread = t
        s.handler = h
        session = s
        h.post {
            if (!s.alive || session !== s) return@post
            initEgl(s, surface, width, height)
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        val s = session ?: return
        val h = s.handler ?: return
        if (!s.alive) return
        h.post {
            if (!s.alive || session !== s || s.surface === EGL14.EGL_NO_SURFACE) return@post
            try {
                surface.setDefaultBufferSize(width, height)
                EGL14.eglMakeCurrent(s.display, s.surface, s.surface, s.context)
                renderer?.onSurfaceChanged(null, width, height)
                s.dirty = true
                render(s)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        GlDiag.log?.invoke("GL surface 销毁（当前${if (GlDiag.active) "已激活，${GlDiag.frames} 帧" else "未激活"}）")
        stopSession()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    private fun initEgl(s: GlSession, surface: SurfaceTexture, width: Int, height: Int) {
        try {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(display, version, 0, version, 1)
            val configAttrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, count, 0)
            val config = configs[0] ?: return
            val context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            surface.setDefaultBufferSize(width, height)
            val eglSurface = EGL14.eglCreateWindowSurface(
                display, config, surface, intArrayOf(EGL14.EGL_NONE), 0
            )
            s.display = display
            s.context = context
            s.surface = eglSurface
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)
            if (!s.alive || session !== s) {
                destroyEgl(s)
                return
            }
            GlDiag.width = width
            GlDiag.height = height
            GlDiag.frames = 0
            GlDiag.sessions++
            GlDiag.active = true
            GlDiag.lastError = null
            GlDiag.log?.invoke("GL 上下文就绪 ${width}x${height}（第 ${GlDiag.sessions} 个会话）")
            renderer?.onSurfaceCreated(null, null)
            renderer?.onSurfaceChanged(null, width, height)
            s.dirty = true
            render(s)
        } catch (t: Throwable) {
            GlDiag.failures++
            GlDiag.lastError = "init:${t.message}"
            GlDiag.log?.invoke("GL 初始化失败：${t.message}")
            android.util.Log.w("Tether", "GL init failed: ${t.message}")
        }
    }

    private fun render(s: GlSession) {
        if (!s.alive || session !== s || s.surface === EGL14.EGL_NO_SURFACE || !s.dirty) return
        s.dirty = false
        try {
            EGL14.eglMakeCurrent(s.display, s.surface, s.surface, s.context)
            renderer?.onDrawFrame(null)
            EGL14.eglSwapBuffers(s.display, s.surface)
            GlDiag.frames++
            if (GlDiag.frames == 1) {
                GlDiag.log?.invoke("GL 首帧已绘制 ${GlDiag.width}x${GlDiag.height}")
            }
        } catch (t: Throwable) {
            GlDiag.failures++
            GlDiag.lastError = "frame:${t.message}"
            GlDiag.log?.invoke("GL 绘制失败：${t.message}")
            android.util.Log.w("Tether", "GL frame failed: ${t.message}")
        }
    }

    private fun stopSession() {
        val s = session ?: return
        session = null
        s.alive = false
        if (GlDiag.active) {
            GlDiag.active = false
            GlDiag.log?.invoke("GL 渲染会话关闭（本会话共绘制 ${GlDiag.frames} 帧）")
        }
        val h = s.handler
        h?.post { destroyEgl(s) }
        s.thread?.quitSafely()
    }

    /** Runs on the session's own render thread and only touches that session's EGL objects. */
    private fun destroyEgl(s: GlSession) {
        try {
            if (s.display !== EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(s.display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (s.surface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(s.display, s.surface)
                if (s.context !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(s.display, s.context)
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(s.display)
            }
        } catch (_: Throwable) {
        }
        s.display = EGL14.EGL_NO_DISPLAY
        s.surface = EGL14.EGL_NO_SURFACE
        s.context = EGL14.EGL_NO_CONTEXT
    }
}

private data class LensRequest(val key: String?, val animate: Boolean)

class Camera3DRenderer(private val context: Context) : GLSurfaceView.Renderer {

    @Volatile var yaw: Float = REST_YAW
    @Volatile var pitch: Float = REST_PITCH
    var requestRender: (() -> Unit)? = null

    /**
     * Entrance progress (0 = start, 1 = settled). Applied to the model matrix instead of a view
     * level alpha/scale: GLSurfaceView is a SurfaceView, so Compose alpha on it exposes a white
     * rectangle around the GL canvas.
     */
    @Volatile var entrance: Float = 1f

    private var program = 0
    private var aPos = 0
    private var aNormal = 0
    private var aUv = 0
    private var uMvp = 0
    private var uModel = 0
    private var uDiff = 0
    private var uSpec = 0
    private var uGloss = 0
    private var uUseTex = 0
    private var uAlpha = 0
    private var uTex = 0

    private var blitProgram = 0
    private var blPos = 0
    private var blUv = 0
    private var blTex = 0

    private var backdropProgram = 0
    private var bdPos = 0
    private var shadowProgram = 0
    private var shPos = 0
    private var shSx = 0

    private var quad: FloatBuffer? = null
    private var quadUv: FloatBuffer? = null

    // offscreen target: scene is rendered at <= MAX_RENDER_EDGE then upscaled, which keeps the
    // fragment cost low on high-density screens and software/emulated GL drivers
    private var fbo = 0
    private var fboTex = 0
    private var fboDepth = 0
    private var fbW = 0
    private var fbH = 0

    private var bodyMesh: Tmesh? = null
    private var bodyCap: Tmesh? = null
    private var bodyCapDecals: Tmesh? = null
    private var bodyDecals: Tmesh? = null
    private val lensMeshes = HashMap<String, Tmesh>()
    private val lensDecals = HashMap<String, Tmesh>()
    private var decalTexture = 0

    private var currentKey: String? = null
    private var prevKey: String? = null
    private var animStart = 0L
    private var animDurationMs = ANIM_SWAP_MS
    @Volatile private var pending: LensRequest? = null

    private var viewW = 1
    private var viewH = 1

    private val mProj = FloatArray(16)
    private val mView = FloatArray(16)
    private val mModel = FloatArray(16)
    private val rotX = FloatArray(16)
    private val rotY = FloatArray(16)
    private val mvp = FloatArray(16)
    private val tmpA = FloatArray(16)
    private val tmpC = FloatArray(16)
    private val tOff = FloatArray(16)

    fun setLens(spec: LensSpec?, animate: Boolean) {
        pending = LensRequest(spec?.id, animate)
        requestRender?.invoke()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(1f, 1f, 1f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aNormal = GLES20.glGetAttribLocation(program, "aNormal")
        aUv = GLES20.glGetAttribLocation(program, "aUv")
        uMvp = GLES20.glGetUniformLocation(program, "uMvp")
        uModel = GLES20.glGetUniformLocation(program, "uModel")
        uDiff = GLES20.glGetUniformLocation(program, "uDiff")
        uSpec = GLES20.glGetUniformLocation(program, "uSpec")
        uGloss = GLES20.glGetUniformLocation(program, "uGloss")
        uUseTex = GLES20.glGetUniformLocation(program, "uUseTex")
        uAlpha = GLES20.glGetUniformLocation(program, "uAlpha")
        uTex = GLES20.glGetUniformLocation(program, "uTex")

        blitProgram = buildProgram(BLIT_VERTEX_SHADER, BLIT_FRAGMENT_SHADER)
        blPos = GLES20.glGetAttribLocation(blitProgram, "aPos")
        blUv = GLES20.glGetAttribLocation(blitProgram, "aUv")
        blTex = GLES20.glGetUniformLocation(blitProgram, "uTex")

        backdropProgram = buildProgram(FULLSCREEN_VERTEX_SHADER, BACKDROP_FRAGMENT_SHADER)
        bdPos = GLES20.glGetAttribLocation(backdropProgram, "aPos")
        shadowProgram = buildProgram(FULLSCREEN_VERTEX_SHADER, SHADOW_FRAGMENT_SHADER)
        shPos = GLES20.glGetAttribLocation(shadowProgram, "aPos")
        shSx = GLES20.glGetUniformLocation(shadowProgram, "uSx")

        if (quad == null) {
            val q = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
            quad = ByteBuffer.allocateDirect(q.size * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().apply {
                put(q); position(0)
            }
            val qUV = floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)
            quadUv = ByteBuffer.allocateDirect(qUV.size * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().apply {
                put(qUV); position(0)
            }
        }

        // Every onSurfaceCreated means a fresh EGL context: cached meshes still carry VBO ids from
        // the previous context (e.g. after switching tabs and coming back), so always re-upload.
        bodyMesh = MeshCache.get(context, "body.tmesh").also { uploadMesh(it) }
        bodyCap = MeshCache.get(context, "bodycap.tmesh").also { uploadMesh(it) }
        bodyCapDecals = MeshCache.get(context, "decals_bodycap.tmesh").also { uploadMesh(it) }
        bodyDecals = MeshCache.get(context, "decals_body.tmesh").also { uploadMesh(it) }
        lensMeshes.clear()
        lensMeshes["18-140"] = MeshCache.get(context, "lens18.tmesh").also { uploadMesh(it) }
        lensMeshes["50-1.8"] = MeshCache.get(context, "lens50.tmesh").also { uploadMesh(it) }
        lensDecals.clear()
        lensDecals["18-140"] = MeshCache.get(context, "decals_lens18.tmesh").also { uploadMesh(it) }
        lensDecals["50-1.8"] = MeshCache.get(context, "decals_lens50.tmesh").also { uploadMesh(it) }
        decalTexture = loadDecalTexture("models/decals.png")
    }

    /** RGBA atlas holding all printed markings (white/gold/green text on transparent). */
    private fun loadDecalTexture(path: String): Int {
        return try {
            val bmp = context.assets.open(path).use { BitmapFactory.decodeStream(it) } ?: return 0
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            bmp.recycle()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            ids[0]
        } catch (_: Throwable) {
            0
        }
    }

    /** (Re)uploads vertex / index buffers into the current GL context. */
    private fun uploadMesh(mesh: Tmesh) {
        val ids = IntArray(1)
        for (mat in mesh.materials) {
            for (b in mat.batches) {
                b.uploaded = false
                b.vbo = 0
                b.ibo = 0
                try {
                    GLES20.glGenBuffers(1, ids, 0)
                    b.vbo = ids[0]
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.vbo)
                    b.vertexBuffer.position(0)
                    GLES20.glBufferData(
                        GLES20.GL_ARRAY_BUFFER,
                        b.vertexBuffer.capacity() * 4,
                        b.vertexBuffer,
                        GLES20.GL_STATIC_DRAW
                    )
                    GLES20.glGenBuffers(1, ids, 0)
                    b.ibo = ids[0]
                    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, b.ibo)
                    if (b.indexShort != null) {
                        b.indexType = GLES20.GL_UNSIGNED_SHORT
                        b.indexShort.position(0)
                        GLES20.glBufferData(
                            GLES20.GL_ELEMENT_ARRAY_BUFFER,
                            b.indexShort.capacity() * 2,
                            b.indexShort,
                            GLES20.GL_STATIC_DRAW
                        )
                    } else if (b.indexInt != null) {
                        b.indexType = GLES20.GL_UNSIGNED_INT
                        b.indexInt.position(0)
                        GLES20.glBufferData(
                            GLES20.GL_ELEMENT_ARRAY_BUFFER,
                            b.indexInt.capacity() * 4,
                            b.indexInt,
                            GLES20.GL_STATIC_DRAW
                        )
                    }
                    b.uploaded = true
                } catch (_: Throwable) {
                    b.vbo = 0; b.ibo = 0; b.uploaded = false
                }
            }
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width.coerceAtLeast(1)
        viewH = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, viewW, viewH)
        setupFbo(viewW, viewH)
    }

    private fun setupFbo(w: Int, h: Int) {
        if (fbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0)
            GLES20.glDeleteRenderbuffers(1, intArrayOf(fboDepth), 0)
            fbo = 0; fboTex = 0; fboDepth = 0
        }
        val scale = min(1f, MAX_RENDER_EDGE.toFloat() / max(w, h).toFloat())
        fbW = (w * scale).toInt().coerceAtLeast(2)
        fbH = (h * scale).toInt().coerceAtLeast(2)

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        fboTex = texIds[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, fbW, fbH, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
        )

        val rbIds = IntArray(1)
        GLES20.glGenRenderbuffers(1, rbIds, 0)
        fboDepth = rbIds[0]
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, fboDepth)
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, fbW, fbH)

        val fbIds = IntArray(1)
        GLES20.glGenFramebuffers(1, fbIds, 0)
        fbo = fbIds[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, fboTex, 0
        )
        GLES20.glFramebufferRenderbuffer(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT,
            GLES20.GL_RENDERBUFFER, fboDepth
        )
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            // fall back to direct rendering at full resolution
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0)
            GLES20.glDeleteRenderbuffers(1, intArrayOf(fboDepth), 0)
            fbo = 0; fboTex = 0; fboDepth = 0
        }
    }

    private fun applyPending() {
        val req = pending ?: return
        pending = null
        val now = android.os.SystemClock.uptimeMillis()
        val key = req.key
        if (key == null) {
            if (req.animate && currentKey != null) {
                prevKey = currentKey
                currentKey = null
                animStart = now
                animDurationMs = ANIM_DETACH_MS
            } else {
                currentKey = null
                prevKey = null
                animStart = 0L
            }
            return
        }
        if (!req.animate) {
            currentKey = key
            prevKey = null
            animStart = 0L
        } else {
            if (currentKey == key && prevKey == null) return
            prevKey = currentKey
            currentKey = key
            animStart = now
            animDurationMs = if (prevKey != null) ANIM_SWAP_MS else ANIM_ATTACH_MS
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        applyPending()
        if (program == 0 || viewW <= 0) return

        val now = android.os.SystemClock.uptimeMillis()
        val rawT = if (animStart > 0L) (now - animStart) / animDurationMs.toFloat() else 1f
        val animating = animStart > 0L && rawT < 1f
        val t = if (animStart > 0L) rawT.coerceIn(0f, 1f) else 1f

        Matrix.setRotateM(rotX, 0, pitch, 1f, 0f, 0f)
        Matrix.setRotateM(rotY, 0, yaw, 0f, 1f, 0f)
        Matrix.multiplyMM(mModel, 0, rotX, 0, rotY, 0)

        // entrance: the camera rises from below while scaling up
        val ent = entrance.coerceIn(0f, 1f)
        if (ent < 1f) {
            val sc = 0.86f + 0.14f * ent
            Matrix.scaleM(mModel, 0, sc, sc, sc)
            Matrix.translateM(mModel, 0, 0f, -(1f - ent) * 0.48f, 0f)
            requestRender?.invoke()
        }

        if (fbo != 0) {
            // 1) scene -> offscreen target
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glViewport(0, 0, fbW, fbH)
            renderScene(fbW, fbH, animating, t)

            // 2) blit the target to the screen with linear upscaling
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, viewW, viewH)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glClearColor(1f, 1f, 1f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(blitProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
            GLES20.glUniform1i(blTex, 0)
            val q = quadUv
            if (q != null) {
                q.position(0)
                GLES20.glVertexAttribPointer(blPos, 2, GLES20.GL_FLOAT, false, 16, q)
                GLES20.glEnableVertexAttribArray(blPos)
                q.position(2)
                GLES20.glVertexAttribPointer(blUv, 2, GLES20.GL_FLOAT, false, 16, q)
                GLES20.glEnableVertexAttribArray(blUv)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glDisableVertexAttribArray(blPos)
                GLES20.glDisableVertexAttribArray(blUv)
            }
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        } else {
            renderScene(viewW, viewH, animating, t)
        }

        if (animStart > 0L) {
            if (rawT >= 1f) {
                animStart = 0L
                prevKey = null
            } else {
                requestRender?.invoke()
            }
        }
    }

    private fun renderScene(w: Int, h: Int, animating: Boolean, t: Float) {
        GLES20.glClearColor(1f, 1f, 1f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        // ---- studio backdrop + soft contact shadow (2D overlay before the 3D scene)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        drawFullscreen(backdropProgram, bdPos)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        val aspect = w.toFloat() / h.toFloat()
        GLES20.glUseProgram(shadowProgram)
        GLES20.glUniform1f(shSx, (0.88f / aspect).coerceIn(0.30f, 0.70f))
        val q = quad
        if (q != null) {
            q.position(0)
            GLES20.glVertexAttribPointer(shPos, 2, GLES20.GL_FLOAT, false, 8, q)
            GLES20.glEnableVertexAttribArray(shPos)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(shPos)
        }
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)

        // ---- 3D camera
        val tanHalf = kotlin.math.tan(Math.toRadians(28.0) / 2.0).toFloat()
        // Look at the optical centre of the rig (not the mount) and pull back far enough that the
        // protruding zoom lens never gets cropped at the default left-leaning pose, in both the
        // wide landscape stage and a narrow portrait phone stage.
        val targetZ = 0.55f
        val dist = max(5.28f, 5.75f / aspect)
        Matrix.setLookAtM(mView, 0, 0f, 0.02f, targetZ + dist, 0f, 0.0f, targetZ, 0f, 1f, 0f)
        // Tight near/far planes keep the 16-bit depth buffer precise enough for the 50mm lens's
        // finely stepped front ring (a 0.4..80 range caused z-fighting speckles on its knurling).
        Matrix.perspectiveM(mProj, 0, 28f, aspect, 1.6f, 24f)

        val cur = currentKey
        val prev = prevKey
        val kick = if (animating) kotlin.math.sin(t * Math.PI.toFloat()) * 0.022f else 0f
        bodyMesh?.let { drawMesh(it, 0f, -kick, 0f, 1f) }
        if (decalTexture != 0) {
            bodyDecals?.let { drawMesh(it, 0f, -kick, 0f, 1f, textured = true) }
        }

        if (!animating) {
            if (cur != null) {
                drawLens(cur, 0f, 0f, 0f, 1f)
            } else {
                // no lens recognised: cover the mount with the body cap (plus its printed logo)
                bodyCap?.let { drawMesh(it, 0f, 0f, 0f, 1f) }
                if (decalTexture != 0) {
                    bodyCapDecals?.let { drawMesh(it, 0f, 0f, 0f, 1f, textured = true) }
                }
            }
            return
        }

        // ---- animated transition
        // body cap: fades in after a detaching lens leaves; fades out while an attaching lens arrives
        val capAlpha: Float = when {
            cur == null && prev != null -> smoothstep(0.50f, 0.94f, t)
            cur != null && prev == null -> 1f - smoothstep(0.02f, 0.30f, t)
            // swap: the cap briefly covers the open mount between the old and the new lens, so the
            // hollow throat never shows the white backdrop
            cur != null && prev != null ->
                smoothstep(0.36f, 0.56f, t) * (1f - smoothstep(0.62f, 0.88f, t))
            else -> 0f
        }
        if (capAlpha > 0.004f) {
            bodyCap?.let { drawMesh(it, 0f, 0f, 0f, capAlpha) }
            if (decalTexture != 0) {
                bodyCapDecals?.let { drawMesh(it, 0f, 0f, 0f, capAlpha, textured = true) }
            }
        }

        // old lens: drifts to the upper-right while slowly fading away
        if (prev != null) {
            val oldSpan = if (cur != null) 0.52f else 0.96f
            val p = (t / oldSpan).coerceIn(0f, 1f)
            val e = easeInOutSine(p)
            val a = 1f - smoothstep(0.16f, 0.97f, p)
            if (a > 0.004f) {
                drawLens(prev, 1.05f * e, 0.88f * e, 0.10f * e, a)
            }
        }

        // new lens: fades in from slightly upper-right/front and glides gently onto the mount
        if (cur != null) {
            val start = if (prev != null) 0.36f else 0f
            val q = ((t - start) / (1f - start)).coerceIn(0f, 1f)
            val off = 1f - easeOutCubic(q)
            val a = smoothstep(0f, 0.55f, q)
            if (a > 0.004f) {
                drawLens(cur, 0.55f * off, 0.50f * off, 0.60f * off, a)
            }
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun easeInOutSine(x: Float): Float = (-(kotlin.math.cos(Math.PI * x).toFloat() - 1f)) / 2f

    private fun easeOutCubic(x: Float): Float {
        val u = 1f - x
        return 1f - u * u * u
    }

    private fun drawFullscreen(programId: Int, posLoc: Int) {
        GLES20.glUseProgram(programId)
        val q = quad ?: return
        q.position(0)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 8, q)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
    }

    /** Draws a lens mesh followed by its printed markings so decals fade / move with the lens. */
    private fun drawLens(key: String, dx: Float, dy: Float, dz: Float, alpha: Float) {
        val mesh = lensMeshes[key] ?: return
        drawMesh(mesh, dx, dy, dz, alpha)
        if (decalTexture != 0) {
            lensDecals[key]?.let { drawMesh(it, dx, dy, dz, alpha, textured = true) }
        }
    }

    private fun drawMesh(mesh: Tmesh, dx: Float, dy: Float, dz: Float, alpha: Float, textured: Boolean = false) {
        val world: FloatArray
        if (dx == 0f && dy == 0f && dz == 0f) {
            world = mModel
        } else {
            Matrix.setIdentityM(tOff, 0)
            Matrix.translateM(tOff, 0, dx, dy, dz)
            Matrix.multiplyMM(tmpC, 0, mModel, 0, tOff, 0)
            world = tmpC
        }
        Matrix.multiplyMM(mvp, 0, mProj, 0, mView, 0)
        Matrix.multiplyMM(tmpA, 0, mvp, 0, world, 0)
        val blend = textured || alpha < 0.999f
        if (blend) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }
        if (textured) GLES20.glDepthMask(false)
        drawBatches(mesh, tmpA, world, alpha, textured)
        if (textured) GLES20.glDepthMask(true)
        if (blend) GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawBatches(mesh: Tmesh, mvpMatrix: FloatArray, modelMatrix: FloatArray, alpha: Float, textured: Boolean) {
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMatrix, 0)
        if (textured) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, decalTexture)
            GLES20.glUniform1i(uTex, 0)
            GLES20.glUniform1f(uUseTex, 1f)
        } else {
            GLES20.glUniform1f(uUseTex, 0f)
        }
        GLES20.glUniform1f(uAlpha, alpha.coerceIn(0f, 1f))
        for (mat in mesh.materials) {
            GLES20.glUniform3f(uDiff, mat.color[0], mat.color[1], mat.color[2])
            GLES20.glUniform1f(uSpec, mat.spec)
            GLES20.glUniform1f(uGloss, mat.gloss)
            for (b in mat.batches) {
                if (b.uploaded) {
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.vbo)
                    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, b.ibo)
                    GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 32, 0)
                    GLES20.glEnableVertexAttribArray(aPos)
                    GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 32, 12)
                    GLES20.glEnableVertexAttribArray(aNormal)
                    GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 32, 24)
                    GLES20.glEnableVertexAttribArray(aUv)
                    GLES20.glDrawElements(GLES20.GL_TRIANGLES, b.indexCount, b.indexType, 0)
                } else {
                    // client-side fallback if VBO creation failed
                    val vb = b.vertexBuffer
                    vb.position(0)
                    GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 32, vb)
                    GLES20.glEnableVertexAttribArray(aPos)
                    vb.position(3)
                    GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 32, vb)
                    GLES20.glEnableVertexAttribArray(aNormal)
                    vb.position(6)
                    GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 32, vb)
                    GLES20.glEnableVertexAttribArray(aUv)
                    if (b.indexShort != null) {
                        GLES20.glDrawElements(GLES20.GL_TRIANGLES, b.indexCount, GLES20.GL_UNSIGNED_SHORT, b.indexShort)
                    } else if (b.indexInt != null) {
                        GLES20.glDrawElements(GLES20.GL_TRIANGLES, b.indexCount, GLES20.GL_UNSIGNED_INT, b.indexInt)
                    }
                }
            }
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    private fun buildProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(p)
            GLES20.glDeleteProgram(p)
            throw IllegalStateException("GL program link failed: $log")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw IllegalStateException("GL shader compile failed: $log")
        }
        return s
    }
}

// =============================================================================================
// Touch: drag to orbit, fling with decay, tap to spring back to the rest pose (slightly left)
// =============================================================================================

private class SpinTouchListener(
    private val renderer: Camera3DRenderer,
    private val view: GlTextureView,
    private val onTouchActive: (Boolean) -> Unit
) : View.OnTouchListener {

    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var moved = false
    private var velocity: VelocityTracker? = null
    private var animator: ValueAnimator? = null
    private val slopPx = 8f * view.resources.displayMetrics.density

    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                onTouchActive(true)
                v.parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x; lastY = e.y
                downX = e.x; downY = e.y
                downTime = android.os.SystemClock.uptimeMillis()
                moved = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(e) }
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lastX
                val dy = e.y - lastY
                lastX = e.x; lastY = e.y
                if (!moved && hypot(e.x - downX, e.y - downY) > slopPx) moved = true
                if (moved) {
                    renderer.yaw += dx * 0.42f
                    renderer.pitch = (renderer.pitch + dy * 0.22f).coerceIn(MIN_PITCH, MAX_PITCH)
                    velocity?.addMovement(e)
                    view.requestRender()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onTouchActive(false)
                velocity?.addMovement(e)
                velocity?.computeCurrentVelocity(1000)
                val vx = velocity?.xVelocity ?: 0f
                val vy = velocity?.yVelocity ?: 0f
                velocity?.recycle()
                velocity = null
                val elapsed = android.os.SystemClock.uptimeMillis() - downTime
                if (!moved && elapsed < 280 && e.actionMasked == MotionEvent.ACTION_UP) {
                    val target = REST_YAW + Math.round((renderer.yaw - REST_YAW) / 360f) * 360f
                    animateTo(target, REST_PITCH, 560L, overshoot = true)
                } else if (moved && e.actionMasked == MotionEvent.ACTION_UP && (abs(vx) > 200f || abs(vy) > 200f)) {
                    animateTo(
                        renderer.yaw + vx * 0.11f,
                        (renderer.pitch + vy * 0.05f).coerceIn(MIN_PITCH, MAX_PITCH),
                        780L,
                        overshoot = false
                    )
                }
            }
        }
        return true
    }

    private fun animateTo(yaw: Float, pitch: Float, duration: Long, overshoot: Boolean) {
        val y0 = renderer.yaw
        val p0 = renderer.pitch
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = if (overshoot) OvershootInterpolator(1.1f) else DecelerateInterpolator(2.4f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                renderer.yaw = y0 + (yaw - y0) * f
                renderer.pitch = p0 + (pitch - p0) * f
                view.requestRender()
            }
            start()
        }
    }
}

// =============================================================================================
// Compose wrapper
// =============================================================================================

/**
 * 3D studio view: real modelled body mesh + separate lens meshes (+ body cap when no lens is
 * recognised). Whenever [lensGeneration] bumps after the first composition the old lens drifts
 * out to the upper-right while fading, and the new lens fades in and settles onto the mount.
 */
@Composable
fun Camera3DView(
    lensSpec: LensSpec?,
    lensGeneration: Int,
    modifier: Modifier = Modifier,
    onTouchActive: (Boolean) -> Unit = {},
    playEntrance: Boolean = false,
    onEntranceFinished: () -> Unit = {}
) {
    val context = LocalContext.current
    val renderer = remember { Camera3DRenderer(context) }
    val glView = remember {
        GlTextureView(context).also { v ->
            v.renderer = renderer
            v.setOnTouchListener(SpinTouchListener(renderer, v) { active -> onTouchActive(active) })
        }
    }
    renderer.requestRender = { glView.requestRender() }

    DisposableEffect(glView) {
        glView.onResume()
        onDispose { glView.onPause() }
    }
    // returning from another screen / rotation: make sure the stage is still drawing
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { glView.requestRender() }

    // entrance animation: drive the renderer's model transform frame by frame (easeOutCubic)
    LaunchedEffect(Unit) {
        if (!playEntrance) {
            renderer.entrance = 1f
            onEntranceFinished()
            return@LaunchedEffect
        }
        renderer.entrance = 0f
        renderer.requestRender?.invoke()
        val start = android.os.SystemClock.uptimeMillis()
        while (true) {
            val t = ((android.os.SystemClock.uptimeMillis() - start) / 720f).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t) * (1f - t)
            renderer.entrance = eased
            renderer.requestRender?.invoke()
            if (t >= 1f) break
            kotlinx.coroutines.delay(16)
        }
        renderer.entrance = 1f
        renderer.requestRender?.invoke()
        onEntranceFinished()
    }

    var appliedGeneration by remember { mutableIntStateOf(-1) }
    LaunchedEffect(lensSpec?.id, lensGeneration) {
        val animate = appliedGeneration != -1 && appliedGeneration != lensGeneration
        renderer.setLens(lensSpec, animate)
        appliedGeneration = lensGeneration
    }

    AndroidView(factory = { glView }, modifier = modifier.fillMaxSize())
}
