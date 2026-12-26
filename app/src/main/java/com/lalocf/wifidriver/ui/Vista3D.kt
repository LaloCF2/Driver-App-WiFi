package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer
import android.view.MotionEvent
import android.view.TextureView
import android.view.ViewConfiguration
import com.lalocf.wifidriver.motor.Motor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/**
 * Pinta una [Escena] con OpenGL. Se gira con el dedo hacia los lados y con un toque da una vuelta;
 * deslizar hacia arriba o abajo sigue moviendo la pantalla. Todo lo de OpenGL pasa en su propio
 * hilo y solo mientras se ve. Si el equipo no puede, avisa con [alFallar] para regresar al plano.
 */
@SuppressLint("ViewConstructor")
class Vista3D(c: Context, private val escena: Escena = Escena3D(), private val alFallar: () -> Unit) : TextureView(c), TextureView.SurfaceTextureListener {
    val estado get() = (escena as Escena3D).estado
    /** Dónde quedó cada rótulo en la pantalla: x, y y qué tan al frente está. Llega en el hilo del dibujo. */
    class Punto(val r: Rotulo, val x: Float, val y: Float, val z: Float)
    @Volatile var alRotular: ((List<Punto>) -> Unit)? = null
    /** Un toque sin arrastrar. Si no hay quien lo atienda, el dibujo da una vuelta. */
    var alTocar: ((Float, Float) -> Unit)? = null
    fun vuelta() { mano.post { escena.vuelta() } }
    private val hilo = HandlerThread("dibujo3d").apply { start() }; private val mano = Handler(hilo.looper)
    @Volatile private var visible = false; @Volatile private var enPantalla = true

    init { isOpaque = false; surfaceTextureListener = this; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    // ---- toques ----
    private var x0 = 0f; private var y0 = 0f; private var ux = 0f; private var uy = 0f; private var ut = 0L; private var gira = false; private var quieto = false
    private val pellizco = android.view.ScaleGestureDetector(c, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: android.view.ScaleGestureDetector): Boolean { val f = d.scaleFactor; mano.post { escena.acercar(f) }; return true } }); private var dos = false
    private val margen = ViewConfiguration.get(c).scaledTouchSlop
    @SuppressLint("ClickableViewAccessibility")     // es un adorno: lo que se puede hacer está en los botones
    override fun onTouchEvent(e: MotionEvent): Boolean {
        pellizco.onTouchEvent(e); if (e.pointerCount > 1) { if (!dos) { dos = true; parent.requestDisallowInterceptTouchEvent(true); if (gira) { gira = false; mano.post { escena.soltar() } } }; quieto = false; return true }
        if (dos) { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL || e.actionMasked == MotionEvent.ACTION_DOWN) dos = false; if (e.actionMasked != MotionEvent.ACTION_DOWN) return true }
        val k = 4.6f / width.coerceAtLeast(1)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; ux = e.x; uy = e.y; ut = e.eventTime; gira = false; quieto = true }
            MotionEvent.ACTION_MOVE -> {
                if (!gira && abs(e.x - x0) > margen && abs(e.x - x0) > abs(e.y - y0)) { gira = true; parent.requestDisallowInterceptTouchEvent(true); ux = e.x; uy = e.y; mano.post { escena.tocando = true } }
                if (abs(e.x - x0) > margen || abs(e.y - y0) > margen) quieto = false
                if (gira) { val dx = (e.x - ux) * k; val dy = (e.y - uy) * k; val dt = (e.eventTime - ut).coerceAtLeast(1) / 1000f; ux = e.x; uy = e.y; ut = e.eventTime; mano.post { escena.arrastrar(dx, dy, dt) } }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (gira) mano.post { escena.soltar() } else if (quieto && e.actionMasked == MotionEvent.ACTION_UP) alTocar?.invoke(e.x, e.y) ?: vuelta(); gira = false }
        }
        return true
    }

    // ---- cuándo pintar ----
    override fun onVisibilityAggregated(v: Boolean) { super.onVisibilityAggregated(v); visible = v; if (v) mano.post { seguir() } }
    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { mano.post { if (gl.abrir(s, w, h)) seguir() else post { alFallar() } } }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) { mano.post { gl.ancho = w; gl.alto = h } }
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { val l = CountDownLatch(1); if (mano.post { gl.cerrar(); l.countDown() }) l.await(1, TimeUnit.SECONDS); return true }
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) { enPantalla = getGlobalVisibleRect(visto) }
    private val visto = Rect()
    fun cerrar() { mano.post { gl.cerrar() }; hilo.quitSafely() }

    /** Dónde cae en la pantalla un punto de la escena. */
    fun donde(r: Rotulo) = gl.donde(r)
    private var pedido = false; private var antes = 0L; private var salta = 0
    private fun seguir() { if (!pedido && visible && gl.lista) { pedido = true; Choreographer.getInstance().postFrameCallback(cuadro) } }
    private val cuadro = Choreographer.FrameCallback { t ->
        pedido = false
        if (!visible || !gl.lista) { antes = 0; return@FrameCallback }
        // En reposo basta con la mitad de los cuadros, y fuera de la vista con uno de cada tanto
        if (salta > 0) { salta--; seguir(); return@FrameCallback }
        val dt = if (antes == 0L) .016f else ((t - antes) / 1e9f).coerceIn(.001f, .06f); antes = t; val sinAnimar = !ValueAnimator.areAnimatorsEnabled()
        val vivo = escena.avanzar(dt, sinAnimar); alRotular?.invoke(escena.rotulos().map { gl.donde(it) }); if (!gl.pintar(escena.piezas())) { gl.cerrar(); post { alFallar() }; return@FrameCallback }
        salta = if (!enPantalla) 20 else if (vivo) 0 else 1
        seguir()
    }

    private val gl = Pintor()
    private inner class Pintor {
        private var d: EGLDisplay = EGL14.EGL_NO_DISPLAY; private var cx: EGLContext = EGL14.EGL_NO_CONTEXT; private var su: EGLSurface = EGL14.EGL_NO_SURFACE
        private var prog = 0; private var uM = 0; private var uV = 0; private var uO = 0; private var uC = 0; private var uA = 0; private var uQ = 0; private var uE = 0; private var buf = IntArray(0); private var cuantos = IntArray(0)
        @Volatile var ancho = 1; @Volatile var alto = 1; var lista = false; private set

        fun abrir(s: SurfaceTexture, w: Int, h: Int): Boolean = runCatching {
            cerrar(); ancho = w; alto = h; d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val v = IntArray(2); check(EGL14.eglInitialize(d, v, 0, v, 1)) { "EGL" }
            fun busca(muestras: Int): EGLConfig? { val r = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
                val a = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_SAMPLE_BUFFERS, if (muestras > 0) 1 else 0, EGL14.EGL_SAMPLES, muestras, EGL14.EGL_NONE)
                return if (EGL14.eglChooseConfig(d, a, 0, r, 0, 1, n, 0) && n[0] > 0) r[0] else null }
            val cfg = busca(4) ?: busca(2) ?: busca(0) ?: error("sin configuración")
            cx = EGL14.eglCreateContext(d, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0); check(cx != EGL14.EGL_NO_CONTEXT) { "contexto" }
            su = EGL14.eglCreateWindowSurface(d, cfg, s, intArrayOf(EGL14.EGL_NONE), 0); check(su != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(d, su, su, cx)) { "superficie" }
            preparar(); lista = true
        }.onFailure { Motor.anotar("la vista 3D no arrancó: $it"); cerrar() }.isSuccess

        private fun sombra(tipo: Int, codigo: String) = GLES20.glCreateShader(tipo).also { GLES20.glShaderSource(it, codigo); GLES20.glCompileShader(it); val r = IntArray(1); GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, r, 0); check(r[0] != 0) { "sombra: ${GLES20.glGetShaderInfoLog(it)}" } }
        private fun preparar() {
            prog = GLES20.glCreateProgram(); GLES20.glAttachShader(prog, sombra(GLES20.GL_VERTEX_SHADER, Sombras.VERTICE)); GLES20.glAttachShader(prog, sombra(GLES20.GL_FRAGMENT_SHADER, Sombras.PIXEL))
            listOf("aP", "aN", "aU").forEachIndexed { i, n -> GLES20.glBindAttribLocation(prog, i, n); GLES20.glEnableVertexAttribArray(i) }
            GLES20.glLinkProgram(prog); val r = IntArray(1); GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, r, 0); check(r[0] != 0) { "programa: ${GLES20.glGetProgramInfoLog(prog)}" }; GLES20.glUseProgram(prog)
            fun u(n: String) = GLES20.glGetUniformLocation(prog, n)
            uM = u("uM"); uV = u("uV"); uO = u("uO"); uC = u("uC"); uA = u("uA"); uQ = u("uQ"); uE = u("uE")
            val m = escena.mallas; buf = IntArray(m.size * 2); cuantos = IntArray(m.size) { m[it].i.size }; GLES20.glGenBuffers(buf.size, buf, 0)
            m.forEachIndexed { k, x ->
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buf[k * 2]); GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, x.v.size * 4, ByteBuffer.allocateDirect(x.v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(x.v).apply { position(0) }, GLES20.GL_STATIC_DRAW)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buf[k * 2 + 1]); GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, x.i.size * 2, ByteBuffer.allocateDirect(x.i.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().put(x.i).apply { position(0) }, GLES20.GL_STATIC_DRAW)
            }
            GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }

        private val lineal = FloatArray(256) { (it / 255f).pow(2.2f) }; private val vista = FloatArray(16)
        fun pintar(l: List<Pieza>): Boolean {
            GLES20.glViewport(0, 0, ancho, alto); GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glDepthMask(true); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            // Misma escala que el dibujo plano: 300 x 272 unidades en el plano del centro
            val f = min(ancho / 300f, alto / 272f); val lejos = 620f; val a = 200f; val b = 1200f; vista.fill(0f)
            vista[0] = lejos / (ancho / f / 2); vista[5] = lejos / (alto / f / 2); vista[10] = -(b + a) / (b - a); vista[11] = -1f; vista[14] = (b + a) / (b - a) * lejos - 2 * b * a / (b - a); vista[15] = lejos
            GLES20.glUniformMatrix4fv(uV, 1, false, vista, 0); GLES20.glUniform3f(uO, 0f, 0f, lejos); Acento.color.let { GLES20.glUniform3f(uA, lineal[it shr 16 and 255], lineal[it shr 8 and 255], lineal[it and 255]) }
            for (p in l) if (!capa(p) && p.alfa > .01f) una(p)
            GLES20.glDepthMask(false); for (p in l) if (capa(p) && p.alfa > .004f) una(p)
            return EGL14.eglSwapBuffers(d, su) || EGL14.eglGetError() != EGL14.EGL_CONTEXT_LOST
        }
        /** Lo que se transparenta va al final y no tapa. */
        private fun capa(p: Pieza) = p.tipo == 1 || p.tipo == 2 || p.tipo == 4 || p.tipo == 5
        fun donde(r: Rotulo): Punto { val f = min(ancho / 300f, alto / 272f); val k = f * 620f / (620f - r.z); return Punto(r, ancho / 2f + r.x * k, alto / 2f - r.y * k, r.z) }
        private fun una(p: Pieza) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buf[p.malla * 2]); GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buf[p.malla * 2 + 1])
            GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 32, 0); GLES20.glVertexAttribPointer(1, 3, GLES20.GL_FLOAT, false, 32, 12); GLES20.glVertexAttribPointer(2, 2, GLES20.GL_FLOAT, false, 32, 24)
            GLES20.glUniformMatrix4fv(uM, 1, false, p.m.a, 0); GLES20.glUniform3f(uC, lineal[p.color shr 16 and 255], lineal[p.color shr 8 and 255], lineal[p.color and 255])
            GLES20.glUniform4f(uQ, p.metal, p.rugoso, p.luz, p.alfa); GLES20.glUniform4f(uE, p.tipo.toFloat(), p.fantasma, p.fase % 5f, 0f)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, cuantos[p.malla], GLES20.GL_UNSIGNED_SHORT, 0)
        }
        fun cerrar() {
            lista = false; if (d == EGL14.EGL_NO_DISPLAY) return
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); if (su != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(d, su); if (cx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(d, cx)
            su = EGL14.EGL_NO_SURFACE; cx = EGL14.EGL_NO_CONTEXT; d = EGL14.EGL_NO_DISPLAY
        }
    }
}
