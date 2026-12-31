package com.lalocf.wifidriver

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.lalocf.wifidriver.motor.Ajustes
import com.lalocf.wifidriver.motor.Motor
import com.lalocf.wifidriver.red.Descarga
import com.lalocf.wifidriver.red.Descargas
import com.lalocf.wifidriver.ui.*
import com.lalocf.wifidriver.ui.Color
import java.io.FileInputStream
import java.nio.ByteBuffer

/** Lee el archivo aunque todavía esté bajando: lo que no ha llegado lo pide y lo espera. */
private class Fuente(private val d: Descarga) : MediaDataSource() {
    private val p: ParcelFileDescriptor = Descargas.leer(d); private val c = FileInputStream(p.fileDescriptor).channel; @Volatile private var cerrado = false
    @Volatile var espera = false; private set
    override fun getSize() = d.total
    override fun readAt(pos: Long, b: ByteArray, off: Int, size: Int): Int {
        if (pos >= d.total || size == 0) return if (size == 0) 0 else -1
        while (!cerrado) {
            val h = Descargas.hasta(d, pos); if (h > pos) { espera = false; if (d.estado == Descarga.Estado.BAJANDO) { if (d.quiere < 0) Descargas.ver(d, pos) else d.quiere = pos }; return c.read(ByteBuffer.wrap(b, off, minOf(size.toLong(), h - pos).toInt()), pos) }
            espera = true; Descargas.ver(d, pos); Thread.sleep(50)
        }
        return -1
    }
    override fun close() { cerrado = true; runCatching { p.close() } }
}

/** La línea del tiempo: lo visto, lo que ya bajó y por dónde va. Se puede arrastrar. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class LineaVer(c: Context, private val alSoltar: (Float) -> Unit) : View(c) {
    private var va = 0f; private var tramos = emptyList<Pair<Float, Float>>(); var arrastra: Float? = null; private set; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var gordo = 0f
    fun poner(x: Float, t: List<Pair<Float, Float>>) { va = x; tramos = t; invalidate() }
    override fun onTouchEvent(e: MotionEvent): Boolean { val x = ((e.x - dp(10)) / (width - dp(20))).coerceIn(0f, 1f); when (e.actionMasked) { MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> { arrastra = x; parent.requestDisallowInterceptTouchEvent(true) }; MotionEvent.ACTION_UP -> { arrastra = null; va = x; alSoltar(x) }; MotionEvent.ACTION_CANCEL -> arrastra = null }; invalidate(); return true }
    override fun onDraw(cv: Canvas) { gordo += ((if (arrastra != null) 1f else 0f) - gordo) * .25f; val y = height / 2f; val g = dp(2) + dp(2) * gordo; val a = dp(10).toFloat(); val w = width - 2 * a; p.color = 0x44FFFFFF; cv.drawRoundRect(a, y - g, a + w, y + g, g, g, p); p.color = 0x77FFFFFF; tramos.forEach { (i, f) -> cv.drawRoundRect(a + w * i, y - g, a + w * f, y + g, g, g, p) }; val x = a + w * (arrastra ?: va); p.color = Color.VERDE; cv.drawRoundRect(a, y - g, x, y + g, g, g, p); cv.drawCircle(x, y, dp(7) + dp(3) * gordo, p); if (gordo > .01f && gordo < .99f) postInvalidateOnAnimation() }
}

/** Ver o escuchar una descarga sin esperar a que termine. */
class VerActivity : Activity() {
    private var d: Descarga? = null; private var f: Fuente? = null; private var m: MediaPlayer? = null; private var listo = false; private val mano = Handler(Looper.getMainLooper()); private var quiereAndar = true; private var ultimo = -1; private var quieto = 0; private var desde = 0
    private lateinit var marco: FrameLayout; private lateinit var tela: TextureView; private lateinit var capa: FrameLayout; private lateinit var linea: LineaVer; private lateinit var tiempo: TextView; private lateinit var boton: android.widget.ImageView; private lateinit var espera: TextView; private lateinit var nota: TextView; private var ancho = 0; private var alto = 0
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Ajustes.iniciar(this); Tema.aplicar(); Descargas.iniciar(this); d = Descargas.lista.firstOrNull { it.id == intent.getLongExtra("id", 0) }; val x = d ?: return finish(); val c = this; desde = b?.getInt("va") ?: 0
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        marco = FrameLayout(c).apply { setBackgroundColor(0xFF000000.toInt()) }; tela = TextureView(c); marco.addView(tela, FrameLayout.LayoutParams(TODO, TODO, Gravity.CENTER)); if (!Descargas.esVideo(x)) marco.addView(AuroraView(c), FrameLayout.LayoutParams(TODO, TODO))
        espera = c.texto("Abriendo…", 15f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; background = placa(0xAA000000.toInt(), dp(20).toFloat()); setPadding(dp(18), dp(10), dp(18), dp(10)) }
        linea = LineaVer(c) { q -> m?.let { if (listo) { val ms = (it.duration * q).toInt(); it.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC); ultimo = -1 } }; muestra() }; tiempo = c.texto("0:00", 14f, Color.TEXTO).apply { fontFeatureSettings = "tnum" }; nota = c.texto("", 13f, 0xCCFFFFFF.toInt()).apply { fontFeatureSettings = "tnum"; maxLines = 1 }
        boton = c.icono(R.drawable.ic_pausa, Color.VERDE_TINTA, 34).apply { setPadding(dp(20), dp(20), dp(20), dp(20)); tocable(Color.VERDE, 38) { alterna() }; contentDescription = "Pausar" }
        fun lado(ic: Int, dice: String, g: () -> Unit) = c.icono(ic, Color.TEXTO, 24).apply { setPadding(dp(13), dp(13), dp(13), dp(13)); contentDescription = dice; tocable(0x66000000, 25) { g(); muestra() } }
        fun salto(s: String, dice: String, k: Int) = c.texto(s, 16f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; contentDescription = dice; tocable(0x66000000, 29) { brinca(k) } }
        capa = FrameLayout(c).apply { setBackgroundColor(0x66000000)
            addView(c.fila { setPadding(dp(10), dp(10), dp(16), 0); addView(lado(R.drawable.ic_atras, "Regresar") { finish() }, medidas(dp(50), dp(50))); addView(c.columna { addView(c.texto(x.nombre, 16f, Color.TEXTO, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); addView(nota) }, medidas(0, JUSTO, 1f, izq = dp(8), der = dp(8))); if (Descargas.esVideo(x)) addView(lado(R.drawable.ic_recarga, "Girar la pantalla") { gira() }, medidas(dp(50), dp(50))) }, FrameLayout.LayoutParams(TODO, JUSTO, Gravity.TOP))
            addView(c.fila { gravity = Gravity.CENTER; addView(salto("−10", "Regresar 10 segundos", -10), medidas(dp(58), dp(58))); addView(boton, medidas(dp(76), dp(76), izq = dp(26), der = dp(26))); addView(salto("+10", "Adelantar 10 segundos", 10), medidas(dp(58), dp(58))) }, FrameLayout.LayoutParams(JUSTO, JUSTO, Gravity.CENTER))
            addView(c.columna { setPadding(dp(14), 0, dp(14), dp(22)); addView(tiempo, medidas(JUSTO, JUSTO, izq = dp(10))); addView(linea, medidas(TODO, dp(44))) }, FrameLayout.LayoutParams(TODO, JUSTO, Gravity.BOTTOM)) }
        marco.addView(capa, FrameLayout.LayoutParams(TODO, TODO)); marco.addView(espera, FrameLayout.LayoutParams(JUSTO, JUSTO, Gravity.CENTER).apply { topMargin = dp(96) }); setContentView(marco)
        val g = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() { override fun onDown(e: MotionEvent) = true; override fun onSingleTapConfirmed(e: MotionEvent): Boolean { if (capa.alpha > .5f) esconde.run() else muestra(); return true }; override fun onDoubleTap(e: MotionEvent): Boolean { brinca(if (e.x < marco.width / 2) -10 else 10); return true } })
        @SuppressLint("ClickableViewAccessibility") val toque = View.OnTouchListener { _, e -> g.onTouchEvent(e) }; tela.setOnTouchListener(toque); capa.setOnTouchListener(toque); marco.setOnApplyWindowInsetsListener { _, i -> @Suppress("DEPRECATION") capa.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); i }
        tela.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = abre(x, Surface(s)); override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = acomoda(); override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { m?.setSurface(null); return true }; override fun onSurfaceTextureUpdated(s: SurfaceTexture) {} }
        entero(); mano.post(late); muestra()
    }
    private fun entero() { if (Build.VERSION.SDK_INT >= 30) { window.setDecorFitsSystemWindows(false); window.insetsController?.let { it.hide(WindowInsets.Type.systemBars()); it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE } } else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION } }
    private fun abre(x: Descarga, s: Surface) {
        m?.let { it.setSurface(s); return }
        runCatching { val q = Fuente(x); f = q; m = MediaPlayer().apply { setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build()); setDataSource(q); setSurface(s); setOnVideoSizeChangedListener { _, w, h -> ancho = w; alto = h; acomoda() }
            setOnPreparedListener { listo = true; if (desde > 0) it.seekTo(desde.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC); if (quiereAndar) it.start(); Motor.anotar("ver: ${x.nombre}, ${it.duration / 1000} s") }; setOnCompletionListener { quiereAndar = false; pinta(); muestra() }
            setOnErrorListener { _, a, b -> Motor.anotar("ver: error $a $b"); listo = false; espera.visibility = View.VISIBLE; espera.text = "Este teléfono no puede reproducir ese formato"; mano.removeCallbacks(late); true }; prepareAsync() } }.onFailure { Motor.anotar("ver: $it"); espera.text = "No se pudo abrir" }
    }
    private fun acomoda() { if (ancho == 0 || alto == 0 || marco.width == 0) return; val e = minOf(marco.width.toFloat() / ancho, marco.height.toFloat() / alto); val w = (ancho * e).toInt(); val h = (alto * e).toInt(); val l = tela.layoutParams; if (l.width != w || l.height != h) marco.post { tela.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER) } }
    private fun gira() { requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
    override fun onConfigurationChanged(n: Configuration) { super.onConfigurationChanged(n); entero(); marco.post { acomoda() } }
    private fun alterna() { val p = m ?: return; if (!listo) return; quiereAndar = !quiereAndar; if (quiereAndar) p.start() else p.pause(); pinta(); muestra() }
    private fun brinca(s: Int) { val p = m ?: return; if (listo) { p.seekTo((p.currentPosition + s * 1000L).coerceIn(0, p.duration.toLong()), MediaPlayer.SEEK_CLOSEST_SYNC); ultimo = -1; muestra() } }
    private fun pinta() { boton.setImageResource(if (quiereAndar) R.drawable.ic_pausa else R.drawable.ic_tocar); boton.contentDescription = if (quiereAndar) "Pausar" else "Reproducir" }
    private val esconde = Runnable { if (quiereAndar && linea.arrastra == null) capa.animate().alpha(0f).setDuration(220).withEndAction { capa.visibility = View.INVISIBLE }.start() }
    private fun muestra() { capa.animate().cancel(); capa.visibility = View.VISIBLE; capa.animate().alpha(1f).setDuration(160).start(); mano.removeCallbacks(esconde); mano.postDelayed(esconde, 3500) }
    private fun hora(ms: Int) = (ms / 1000).let { if (it >= 3600) "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) else "%d:%02d".format(it / 60, it % 60) }
    private val late = object : Runnable { override fun run() {
        val x = d ?: return; val p = m; val t = x.total.coerceAtLeast(1).toFloat(); val tr = if (x.estado == Descarga.Estado.LISTA) listOf(0f to 1f) else x.pedazos.toList().filter { it.va > 0 }.map { it.ini / t to (it.ini + it.va) / t }
        if (p != null && listo) { val v = p.currentPosition; val dur = p.duration.coerceAtLeast(1); linea.poner(v.toFloat() / dur, tr); tiempo.text = "${hora(linea.arrastra?.let { (it * dur).toInt() } ?: v)} / ${hora(dur)}"; quieto = if (quiereAndar && v == ultimo) quieto + 1 else 0; ultimo = v } else linea.poner(0f, tr)
        val para = !listo || quieto >= 3; espera.visibility = if (para && quiereAndar) View.VISIBLE else View.GONE; if (para) espera.text = if (x.estado == Descarga.Estado.PAUSA || x.estado == Descarga.Estado.FALLO) "La descarga está detenida" else if (x.estado == Descarga.Estado.LISTA) "Abriendo…" else "Juntando lo que sigue · ${velocidad(x.porSegundo)}"
        nota.text = if (x.estado == Descarga.Estado.LISTA) "Ya bajó completo" else "Bajó ${tamano(x.hecho)} de ${tamano(x.total)} · ${velocidad(x.porSegundo)}"; mano.postDelayed(this, 350)
    } }
    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); runCatching { if (listo) b.putInt("va", m!!.currentPosition) } }
    override fun onStart() { super.onStart(); d?.let { if (it.estado in setOf(Descarga.Estado.PAUSA, Descarga.Estado.ESPERA, Descarga.Estado.BUENA_HORA)) Descargas.seguir(it) } }
    override fun onStop() { super.onStop(); runCatching { if (listo && quiereAndar && d?.let(Descargas::esVideo) == true) { quiereAndar = false; m?.pause(); pinta() } } }
    override fun onDestroy() { super.onDestroy(); mano.removeCallbacksAndMessages(null); d?.let(Descargas::dejarDeVer); val p = m; m = null; f?.close(); f = null; runCatching { p?.release() } }
    companion object { fun abrir(c: Context, d: Descarga) = c.startActivity(Intent(c, VerActivity::class.java).putExtra("id", d.id)) }
}
