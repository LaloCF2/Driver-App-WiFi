package com.lalocf.wifidriver.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.sin

/** La imagen de la cámara de atrás. No toma fotos ni guarda nada. [alCuadro]: brillo de cada punto, ancho, alto y largo de renglón. */
@SuppressLint("ViewConstructor")
class CamaraView(c: Context, private val alCuadro: ((ByteArray, Int, Int, Int) -> Unit)? = null, private val alFallar: (String) -> Unit) : TextureView(c), TextureView.SurfaceTextureListener {
    private val cm = c.getSystemService(CameraManager::class.java); private var hilo: HandlerThread? = null; private var mano: Handler? = null; private var cam: CameraDevice? = null; private var ses: CameraCaptureSession? = null; private var lector: ImageReader? = null; private var tam = Size(1280, 720); private var giroSensor = 90; private var quiere = false; private var abriendo = false
    /** Cuántos radianes caben a lo ancho de lo que se ve. */
    var campo = 1.05f; private set
    init { surfaceTextureListener = this }
    fun empezar() { quiere = true; if (isAvailable) abrir() }
    fun parar() { quiere = false; runCatching { ses?.close() }; ses = null; runCatching { cam?.close() }; cam = null; runCatching { lector?.close() }; lector = null; hilo?.quitSafely(); hilo = null; mano = null; abriendo = false }
    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { if (quiere) abrir() }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = acomodar()
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { runCatching { ses?.close(); cam?.close() }; ses = null; cam = null; abriendo = false; return true }
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
    @SuppressLint("MissingPermission") private fun abrir() {
        if (cam != null || abriendo) return
        val id = runCatching { cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: cm.cameraIdList.firstOrNull() }.getOrNull(); if (id == null) { alFallar("Este dispositivo no tiene cámara."); return }
        val q = cm.getCameraCharacteristics(id); giroSensor = q.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        tam = q.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java)?.filter { it.width <= 1920 && it.width * 9 / 16 <= it.height + 2 }?.minByOrNull { abs(it.width - 1280) + abs(it.width * 9 / 16 - it.height) * 2 } ?: tam
        largoFoco = q.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.3f; q.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.let { anchoSensor = it.width; altoSensor = it.height }
        val h = HandlerThread("camara").apply { start() }; hilo = h; val m = Handler(h.looper); mano = m; abriendo = true
        runCatching { cm.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) { abriendo = false; if (!quiere) { d.close(); return }; cam = d; sesion(d, m) }
            override fun onDisconnected(d: CameraDevice) { d.close(); cam = null; abriendo = false }
            override fun onError(d: CameraDevice, e: Int) { d.close(); cam = null; abriendo = false; post { alFallar(if (e == ERROR_CAMERA_IN_USE) "Otra app está usando la cámara." else "La cámara no abrió ($e).") } }
        }, m) }.onFailure { abriendo = false; alFallar("La cámara no abrió.") }
    }
    private var largoFoco = 4.3f; private var anchoSensor = 5.6f; private var altoSensor = 4.2f
    private fun sesion(d: CameraDevice, m: Handler) {
        val st = surfaceTexture ?: return; st.setDefaultBufferSize(tam.width, tam.height); val s = Surface(st); val todas = arrayListOf(s)
        val f = alCuadro; if (f != null) lector = ImageReader.newInstance(1280, 720, ImageFormat.YUV_420_888, 2).apply { setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.use { i -> val p = i.planes[0]; val b = ByteArray(p.buffer.remaining()); p.buffer.get(b); f(b, i.width, i.height, p.rowStride) } } }, m); todas += surface }
        @Suppress("DEPRECATION") runCatching { d.createCaptureSession(todas, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(x: CameraCaptureSession) { if (cam == null) return; ses = x; runCatching { x.setRepeatingRequest(d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { todas.forEach { addTarget(it) }; set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) }.build(), null, m) }; post { acomodar() } }
            override fun onConfigureFailed(x: CameraCaptureSession) { post { alFallar("La cámara no dio imagen.") } }
        }, m) }.onFailure { post { alFallar("La cámara no dio imagen.") } }
    }
    /** Llena el espacio sin deformar, con el teléfono en cualquier posición. */
    private fun acomodar() {
        if (width == 0 || height == 0) return
        @Suppress("DEPRECATION") val r = context.getSystemService(android.view.WindowManager::class.java).defaultDisplay.rotation; val w = width.toFloat(); val h = height.toFloat(); val m = Matrix(); val cx = w / 2; val cy = h / 2; val parado = (giroSensor + 360 - r * 90) % 180 == 90
        val iw = (if (parado) tam.height else tam.width).toFloat(); val ih = (if (parado) tam.width else tam.height).toFloat(); val k = max(w / iw, h / ih)
        // Android estira la imagen a todo el cuadro y ya la giró para la posición natural: aquí se deshace el estirón y se corrige el giro
        if (r == Surface.ROTATION_90 || r == Surface.ROTATION_270) { val v = RectF(0f, 0f, w, h); val b = RectF(0f, 0f, tam.height.toFloat(), tam.width.toFloat()); b.offset(cx - b.centerX(), cy - b.centerY()); m.setRectToRect(v, b, Matrix.ScaleToFit.FILL); m.postScale(k, k, cx, cy); m.postRotate(90f * (r - 2), cx, cy) }
        else { m.postScale(iw * k / w, ih * k / h, cx, cy); if (r == Surface.ROTATION_180) m.postRotate(180f, cx, cy) }
        setTransform(m); val lado = if (parado) altoSensor else anchoSensor; campo = (2 * atan((lado * (w / (iw * k))) / (2 * largoFoco))).coerceIn(.5f, 2.2f)
    }
}

// ------------------------------------------------------------------ Ver la señal con la cámara
/** Pinta encima de lo que ve la cámara con cuánta fuerza llega el internet de cada lado. */
@SuppressLint("ViewConstructor")
class SenalCamaraPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Ver la señal", casa::cerrar, tope = 4000) {
    private val marco = FrameLayout(c); private val cam = CamaraView(c) { aviso(it) }; private val capa = CapaSenal(c); private val texto = c.texto("", 17f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.12f); background = placa(0xCC0C0E0D.toInt(), dp(20).toFloat()); setPadding(dp(18), dp(12), dp(18), dp(12)) }
    private val aire = Aire(c); private val lados = Sectores(30); private val rumbo: Rumbo = Rumbo(c, { mira() }); private var viva = false; private var ultima = 0L; private var gente: List<Presente> = emptyList(); private val deCada = HashMap<String, Sectores>()
    init { cuerpo.setPadding(0, 0, 0, 0); marco.addView(cam, FrameLayout.LayoutParams(TODO, TODO)); marco.addView(capa, FrameLayout.LayoutParams(TODO, TODO)); marco.addView(texto, FrameLayout.LayoutParams(JUSTO, JUSTO, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(16), 0, dp(16), dp(20)) }); cuerpo.addView(marco, medidas(TODO, 0, 1f)); marco.contentDescription = "Cámara con la señal pintada encima"
        cabeza.addView(c.icono(R.drawable.ic_antes, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Volver a medir"; tocable(0, 24) { lados.borrar(); deCada.clear(); capa.hacia = null } }, medidas(dp(48), dp(48), der = dp(8))) }
    private fun aviso(s: String) { texto.text = s }
    override fun alMostrar() { viva = true; keepScreenOn = true; rumbo.empezar(); aire.empezar(); Azul.empezar(context); Oido.empezar(); if (!rumbo.hay) aviso("Este dispositivo no tiene giroscopio, así que no puede saber a dónde apunta."); casa.permisos(Manifest.permission.CAMERA) { ok -> if (ok) { if (viva) cam.empezar() } else aviso("Sin la cámara se ve solo la señal. Puedes dar el permiso en Ajustes de Android.") }; post(late) }
    override fun alOcultar() { viva = false; keepScreenOn = false; cam.parar(); rumbo.parar(); aire.parar(); Azul.parar(); Oido.parar(); removeCallbacks(late) }
    private val late = object : Runnable { override fun run() { if (!viva) return; gente = Presencia.juntar(context, emptyList()); postDelayed(this, 1000) } }
    private fun mira() {
        capa.rumbo = rumbo.rumbo; capa.acostado = rumbo.acostado; capa.campo = cam.campo; capa.postInvalidateOnAnimation(); val t = android.os.SystemClock.elapsedRealtime(); if (t - ultima < 150) return
        ultima = t; val s = aire.senal(); gente.filter { it.senal < 0 }.forEach { p -> deCada.getOrPut(p.id) { Sectores() }.mas(rumbo.rumbo, p.senal) }
        capa.otros = gente.mapNotNull { p -> deCada[p.id]?.hacia()?.takeIf { it.seguro > .45f }?.let { Triple(Presencia.nombre(p), it.rumbo, p.enRed) } }.take(8)
        if (s == 0) { capa.lados = null; aviso("Conecta el adaptador o el Wi-Fi para ver su señal"); return }
        lados.mas(rumbo.rumbo, s); capa.lados = lados.v.copyOf(); val h = lados.hacia(); if (h != null && h.seguro >= .35f) { if (capa.hacia == null) vibrarSuave(context); capa.hacia = h.rumbo } else capa.hacia = null
        val m = when { h == null -> "Da una vuelta despacio: ${(lados.vuelta * 100).toInt()} %\n$s dBm aquí"; h.seguro < .35f -> "Llega casi igual de todos lados\n$s dBm aquí"; else -> "Tu internet está ${Ubica.lado(Ubica.giro(h.rumbo - rumbo.rumbo))}\n$s dBm aquí" }; if (texto.text.toString() != m) texto.text = m
    }
}
@SuppressLint("ViewConstructor")
class CapaSenal(c: Context) : View(c) {
    @Volatile var rumbo = 0f; @Volatile var acostado = 0f; @Volatile var campo = 1.05f; @Volatile var lados: FloatArray? = null; @Volatile var hacia: Float? = null; @Volatile var otros: List<Triple<String, Float, Boolean>> = emptyList()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }; private val f = Path()
    private fun tinte(k: Float): Int { fun z(a: Int, b: Int, q: Float): Int { var r = 0; for (s in intArrayOf(16, 8, 0)) r = r or (((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * q).toInt() shl s); return r }; return if (k < .5f) z(0xFF5D52, 0xF5B83D, k * 2) else z(0xF5B83D, 0x39D353, k * 2 - 1) }
    private fun x(az: Float) = width / 2f + Ubica.giro(az - rumbo) / campo * width
    override fun onDraw(cv: Canvas) {
        val reloj = android.os.SystemClock.uptimeMillis() / 1000f; val alto = height.toFloat(); val medio = alto * .46f - acostado * alto * .85f; val v = lados
        if (v != null) { val ok = v.filter { !it.isNaN() }; if (ok.isNotEmpty()) { val lo = ok.min() - 1.5f; val hi = maxOf(ok.max(), lo + 6f); val an = width * (2 * PI.toFloat() / v.size) / campo
            for (i in v.indices) { if (v[i].isNaN()) continue; val cx = x((2 * PI * i / v.size).toFloat()); if (cx < -an || cx > width + an) continue; val k = (v[i] - lo) / (hi - lo); val c = tinte(k)
                // Puntos que flotan: más grandes y más juntos donde llega más
                val filas = 5 + (k * 4).toInt(); for (a in 0 until filas) for (b in 0..2) { val fx = cx + (b - 1) * an * .33f + sin(reloj * 1.3f + a * 1.7f + i) * an * .05f; val fy = medio + (a - (filas - 1) / 2f) * alto * .095f + sin(reloj * 1.7f + b * 2f + i * .8f) * dp(6); val r = dp(3) + dp(9) * k * (.75f + .25f * sin(reloj * 2.2f + a + b + i)); p.color = c or (60 shl 24); cv.drawCircle(fx, fy, r * 2.1f, p); p.color = c or (210 shl 24); cv.drawCircle(fx, fy, r, p) } } } }
        for ((n, az, red) in otros) letrero(cv, n, x(az), medio + alto * .20f, if (red) 0xEDF3EE else 0x8FB0FF, false)
        val h = hacia ?: run { postInvalidateDelayed(33); return }; val g = Ubica.giro(h - rumbo); val hx = x(h)
        if (abs(g) < campo * .46f) { for (q in 0..2) { val k = (reloj * .6f + q / 3f) % 1f; p.style = Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat(); p.color = 0x39D353 or (((1 - k) * 220).toInt() shl 24); cv.drawCircle(hx, medio, dp(26) + dp(70) * k, p) }; p.style = Paint.Style.FILL; letrero(cv, "Tu internet", hx, medio - dp(54), Color.VERDE and 0xFFFFFF, true) }
        else { val der = g > 0; val ox = if (der) width - dp(44).toFloat() else dp(44).toFloat(); val d = if (der) 1 else -1; val e = dp(5) * sin(reloj * 5f); f.reset(); f.moveTo(ox + d * (dp(20) + e), medio); f.lineTo(ox - d * (dp(12) - e), medio - dp(24)); f.lineTo(ox - d * (dp(12) - e), medio + dp(24)); f.close(); p.color = Color.VERDE; cv.drawPath(f, p) }
        postInvalidateDelayed(16)
    }
    private fun letrero(cv: Canvas, s: String, x: Float, y: Float, c: Int, fuerte: Boolean) { t.textSize = resources.displayMetrics.scaledDensity * if (fuerte) 17f else 13f; val an = t.measureText(s) / 2 + dp(12); if (x < -an || x > width + an) return; p.color = 0xCC0C0E0D.toInt(); cv.drawRoundRect(x - an, y - t.textSize - dp(6), x + an, y + dp(9), dp(14).toFloat(), dp(14).toFloat(), p); t.color = c or (255 shl 24); cv.drawText(s, x, y, t) }
}

// ------------------------------------------------------------------ Entrar con QR
/** Lee el QR de una red y conecta el adaptador. */
@SuppressLint("ViewConstructor")
class LectorQrPagina(c: Context, private val casa: Anfitrion, private val seguido: ((String) -> String?)? = null, private val alLeer: ((String) -> Boolean)? = null) : Pagina(c, if (alLeer == null && seguido == null) "Entrar con QR" else "Escanear código", casa::cerrar, tope = 4000) {
    private val lector = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)) }; @Volatile private var listo = false; private var viva = false; private var saltos = 0
    private val cam = CamaraView(c, ::cuadro) { texto(it) }; private val pie = c.texto("Apunta al código", 17f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; background = placa(0xCC0C0E0D.toInt(), dp(20).toFloat()); setPadding(dp(18), dp(12), dp(18), dp(12)) }
    private fun texto(s: String) { pie.text = s }
    init {
        cuerpo.setPadding(0, 0, 0, 0); val m = FrameLayout(c); m.addView(cam, FrameLayout.LayoutParams(TODO, TODO)); m.addView(MarcoView(c), FrameLayout.LayoutParams(TODO, TODO)); m.addView(pie, FrameLayout.LayoutParams(JUSTO, JUSTO, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(16), 0, dp(16), dp(24)) }); cuerpo.addView(m, medidas(TODO, 0, 1f))
    }
    override fun alMostrar() { viva = true; listo = false; casa.permisos(Manifest.permission.CAMERA) { ok -> if (ok) { if (viva) cam.empezar() } else texto("Hace falta tu permiso para usar la cámara") } }
    override fun alOcultar() { viva = false; cam.parar() }
    private fun cuadro(b: ByteArray, w: Int, h: Int, r: Int) {
        if (listo || seguido == null && saltos++ % 2 == 1) return
        val s = runCatching { lector.decodeWithState(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(b, r, h, 0, 0, w, h, false)))).text }.getOrNull(); lector.reset(); if (s != null) { listo = true; post { leido(s) } }
    }
    private fun leido(s: String) {
        if (!viva) return
        // Varios códigos que se turnan: se sigue leyendo hasta que quien los junta diga que ya
        if (seguido != null) { val d = seguido.invoke(s); if (d != null) { texto(d); listo = false }; return }
        vibrarSuave(context); if (alLeer != null) { if (!alLeer.invoke(s)) { texto("Ese código no es de la otra app"); postDelayed({ listo = false }, 1500) }; return }
        val w = QrRed.leer(s); if (w == null) { texto(if (s.startsWith("http")) "Es una página, no una red" else "Ese código no es de una red Wi-Fi"); postDelayed({ listo = false }, 1800); return }
        if (w.empresa) { texto("«${w.nombre}» pide usuario y contraseña de empresa. El adaptador no maneja esas redes"); postDelayed({ listo = false }, 3000); return }
        Hoja(context, "Conectar a «${w.nombre}»") { h -> addView(context.texto(if (Motor.encendido) "El adaptador entra con la contraseña del código y la guarda." else "Conecta el adaptador primero. Mientras, puedo guardar la contraseña para usarla después.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6)))
            addView(context.boton(if (Motor.encendido) "Conectar" else "Guardar", true) { h.dismiss(); val ssid = w.nombre.toByteArray(); if (!Motor.encendido) { Guardado(context).poner(ssid.joinToString("") { "%02x".format(it) }, w.clave); Toast.makeText(context, "Guardada", Toast.LENGTH_SHORT).show(); casa.cerrar() } else casa.pedirVpn { ok -> if (ok) { Motor.conectar(ssid, w.clave); casa.cerrar() } } }, medidas(TODO, dp(52), arriba = dp(16))); h.setOnDismissListener { listo = false } }
    }
}
@SuppressLint("ViewConstructor")
private class MarcoView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = dp(5).toFloat(); color = Color.VERDE }
    override fun onDraw(cv: Canvas) { val k = 1f + .025f * sin(android.os.SystemClock.uptimeMillis() / 320f); val r = minOf(width, height) * .34f * k; val x = width / 2f; val y = height * .45f; val l = r * .38f; for (a in intArrayOf(-1, 1)) for (b in intArrayOf(-1, 1)) { cv.drawLine(x + a * r, y + b * r, x + a * (r - l), y + b * r, p); cv.drawLine(x + a * r, y + b * r, x + a * r, y + b * (r - l), p) }; postInvalidateDelayed(33) }
}
/** Lo que trae el QR de una red: WIFI:T:WPA;S:nombre;P:clave;; con \ antes de ; , : " y \. */
class QrRed(val nombre: String, val clave: String, val empresa: Boolean) {
    companion object { fun leer(s: String): QrRed? {
        if (!s.startsWith("WIFI:", true)) return null
        val v = HashMap<String, String>(); var k: String? = null; val b = StringBuilder(); var i = 5
        while (i < s.length) { val c = s[i]; when { c == '\\' && i + 1 < s.length -> { b.append(s[++i]) }; c == ':' && k == null -> { k = b.toString().uppercase(); b.clear() }; c == ';' -> { k?.let { v[it] = b.toString() }; k = null; b.clear() }; else -> b.append(c) }; i++ }
        val n = v["S"]?.removeSurrounding("\"")?.ifEmpty { null } ?: return null; return QrRed(n, if (v["T"].equals("nopass", true)) "" else v["P"] ?: "", "E" in v || v["T"]?.contains("EAP", true) == true)
    } }
}

// ------------------------------------------------------------------ Metal
/** El magnetómetro nota fierros, motores y bocinas: justo lo que tapa la señal del Wi-Fi. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class MetalPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "¿Hay metal estorbando?", casa, 200) {
    private val rumbo = Rumbo(c, {}); private val cifra = c.texto("—", 54f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }; private val dice = c.texto("", 18f, Color.SUAVE, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.12f); minLines = 2 }; private val serie = Serie(150); private val linea = LineaView(c, 150, 0f, 200f) { "%.0f µT".format(it) }; private var vibro = 0L
    init { cuerpo.addView(cifra, medidas(TODO, JUSTO, arriba = dp(20))); cuerpo.addView(dice, medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(18))); tarjeta { setPadding(dp(14), dp(12), dp(14), dp(12)); addView(linea, medidas(TODO, dp(170))) }
        seccion("Cómo se usa"); parrafo("Pasa el teléfono despacio alrededor de donde está el módem o el adaptador, a unos 10 cm. Si el número sube mucho, ahí hay fierro, un motor o una bocina: aléjalo medio metro. La Tierra sola da de 25 a 65."); if (!rumbo.conIman) dice.text = "Este dispositivo no tiene magnetómetro." }
    override fun alMostrar() { super.alMostrar(); rumbo.empezar() }
    override fun alOcultar() { super.alOcultar(); rumbo.parar() }
    override fun latido() { val x = rumbo.campo; if (x <= 0f) return; serie.mas(x); linea.poner(LineaView.Trazo(serie.ultimos(150), Color.VERDE)); cifra.text = "${x.toInt()} µT"; val col = if (x < 75) Color.BIEN else if (x < 130) Color.AMBAR else Color.ROJO; cifra.setTextColor(col); dice.text = if (x < 75) "Despejado, no hay metal cerca" else if (x < 130) "Hay algo de metal cerca" else "Mucho metal o un imán: muévelo de aquí"; val t = android.os.SystemClock.elapsedRealtime(); if (x > 130 && t - vibro > 900) { vibro = t; vibrarSuave(context) } }
}
