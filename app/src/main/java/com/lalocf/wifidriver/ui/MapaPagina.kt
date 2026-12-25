package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import com.lalocf.wifidriver.motor.Fase
import com.lalocf.wifidriver.motor.Mem
import com.lalocf.wifidriver.motor.Motor
import com.lalocf.wifidriver.red.Enlaces
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** Un lugar de la casa. [x] y [y] van de 0 a 1 en el plano. */
class Lugar(val nombre: String, var x: Float, var y: Float, val dbm: Int)

/** Camina por la casa, marca dónde estás y el plano se va pintando según llega la señal. */
class MapaPagina(c: Context, casa: Anfitrion) : Pagina(c, "Mapa de señal", casa::cerrar) {
    private val conAdaptador get() = Motor.estado.fase == Fase.EN_LINEA
    private fun red() = if (conAdaptador) Motor.estado.red else Enlaces.leer(context).nombre ?: "Wi-Fi del teléfono"
    private var lugares = ArrayList<Lugar>(); private var clave = ""; private val plano = PlanoView(c, { x, y -> marcar(x, y) }, { ver(it) }, { guardar() }); private val nota: TextView; private val lista = c.columna(); private val mano = Handler(Looper.getMainLooper()); private var midiendo = false
    init {
        nota = parrafo("", 4); cuerpo.addView(plano, medidas(TODO, dp(360), arriba = dp(14))); cuerpo.addView(lista, medidas(TODO, JUSTO, arriba = dp(16)))
        parrafo("Imagina que el cuadro es tu casa vista desde arriba. Párate en un cuarto, toca más o menos dónde queda y espera sin moverte. Arrastra un punto para acomodarlo.", 12).textSize = 14f
    }
    override fun alMostrar() { val r = red(); clave = "mapa_$r"; lugares = runCatching { JSONArray(Mem.s(clave) ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Lugar(o.getString("n"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getInt("d")) } } } }.getOrDefault(emptyList()).let { ArrayList(it) }; nota.text = "Midiendo: $r" + if (conAdaptador) ", con el adaptador" else ", con el Wi-Fi del teléfono"; pintar() }
    override fun alOcultar() { mano.removeCallbacksAndMessages(null); midiendo = false; plano.espera = null; keepScreenOn = false }
    private fun guardar() { Mem.pon(clave, JSONArray().apply { lugares.forEach { put(JSONObject().put("n", it.nombre).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("d", it.dbm)) } }.toString()); pintar() }
    private fun senal(): Int = if (conAdaptador) { Motor.medir(); Motor.estado.senal } else Enlaces.leer(context).senal

    private fun marcar(x: Float, y: Float) {
        if (midiendo) return
        if (senal() == 0) { nota.text = "No hay Wi-Fi que medir. Conecta el adaptador o el Wi-Fi del teléfono."; return }
        val usados = lugares.map { it.nombre }
        Hoja(context, "¿Dónde estás?") { h ->
            val otro = context.campo("Otro nombre"); fun ir(n: String) { h.dismiss(); medir(n, x, y) }
            listOf("Sala", "Cocina", "Recámara", "Recámara 2", "Baño", "Comedor", "Patio", "Entrada", "Cochera").filter { it !in usados }.chunked(3).forEach { f -> addView(context.fila { f.forEach { n -> addView(context.boton(n) { ir(n) }.apply { textSize = 14f; maxLines = 1 }, medidas(0, dp(46), 1f, izq = dp(3), der = dp(3))) }; repeat(3 - f.size) { addView(View(context), medidas(0, 1, 1f)) } }, medidas(TODO, JUSTO, arriba = dp(8))) }
            addView(otro, medidas(TODO, JUSTO, arriba = dp(14))); addView(context.boton("Medir aquí", true) { ir(otro.text.toString().trim().take(18).ifEmpty { "Punto ${lugares.size + 1}" }) }, medidas(TODO, dp(52), arriba = dp(12)))
        }
    }
    /** Seis segundos quieto. Se queda la mediana, para que un brinco no cambie el resultado. */
    private fun medir(n: String, x: Float, y: Float) {
        midiendo = true; keepScreenOn = true; plano.espera = x to y; val v = ArrayList<Int>()
        fun paso(k: Int) {
            if (!midiendo) return
            senal().let { if (it < 0) v += it }; nota.text = "Midiendo $n, no te muevas… ${(12 - k) / 2 + 1}"
            if (k < 12) { mano.postDelayed({ paso(k + 1) }, 500); return }
            midiendo = false; keepScreenOn = false; plano.espera = null
            if (v.isEmpty()) { nota.text = "Se perdió la señal al medir. Inténtalo otra vez."; return }
            val d = v.sorted()[v.size / 2]; lugares.removeAll { it.nombre == n }; lugares += Lugar(n, x, y, d); guardar(); nota.text = "$n: $d dBm, ${palabra(d)}"
        }
        paso(0)
    }
    private fun ver(l: Lugar) { if (midiendo) return; Hoja(context, l.nombre) { h ->
        addView(context.texto("${l.dbm} dBm, ${palabra(l.dbm)}", 16f, colorSenal(l.dbm)), medidas(TODO, JUSTO, arriba = dp(8)))
        addView(context.boton("Medir otra vez", true) { h.dismiss(); medir(l.nombre, l.x, l.y) }, medidas(TODO, dp(52), arriba = dp(16))); addView(context.boton("Quitar") { lugares.remove(l); h.dismiss(); guardar() }, medidas(TODO, dp(50), arriba = dp(8)))
    } }
    private fun palabra(d: Int) = when { d >= -55 -> "excelente"; d >= -65 -> "muy buena"; d >= -72 -> "buena"; d >= -80 -> "regular"; else -> "mala" }
    private fun pintar() {
        plano.poner(lugares); lista.vaciar(); if (lugares.isEmpty()) return
        val o = lugares.sortedByDescending { it.dbm }
        lista.addView(context.tarjeta { o.forEach { l -> addView((context.renglon(l.nombre, "${l.dbm} dBm · ${palabra(l.dbm)}", colorSenal(l.dbm)) as LinearLayout).apply { (getChildAt(0) as TextView).setTextColor(Color.TEXTO) }) } })
        if (o.size >= 3) lista.addView(context.texto("Donde mejor llega: ${o.first().nombre}. Donde peor: ${o.last().nombre}." + if (o.last().dbm < -75) " Ahí conviene un repetidor o mover el módem hacia ese lado." else " Tu señal cubre toda la casa.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4), der = dp(4)))
        lista.addView(context.boton("Borrar el mapa") { lugares.clear(); guardar() }, medidas(TODO, dp(50), arriba = dp(12)))
    }
}

/** El plano: los puntos medidos y, entre ellos, un color calculado con los que tiene cerca. */
@SuppressLint("ViewConstructor")
class PlanoView(c: Context, private val alMarcar: (Float, Float) -> Unit, private val alTocar: (Lugar) -> Unit, private val alMover: () -> Unit) : View(c) {
    private var l: List<Lugar> = emptyList(); private var calor: Bitmap? = null; private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }; private val margen = ViewConfiguration.get(c).scaledTouchSlop
    var espera: Pair<Float, Float>? = null; set(v) { field = v; invalidate() }
    init { background = placa(Color.PIEZA, dp(18).toFloat()); clipToOutline = true; contentDescription = "Plano de tu casa. Toca donde estás para medir." }
    fun poner(x: List<Lugar>) { l = x.toList(); calcular(); invalidate() }

    private fun mezcla(a: Int, b: Int, k: Float): Int {
        fun m(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * k).toInt()
        return (m(16) shl 16) or (m(8) shl 8) or m(0) }
    private fun color(d: Float) = when { d >= -55 -> Color.BIEN and 0xFFFFFF; d >= -70 -> mezcla(Color.AMBAR, Color.BIEN, (d + 70) / 15); d >= -84 -> mezcla(Color.ROJO, Color.AMBAR, (d + 84) / 14); else -> Color.ROJO and 0xFFFFFF }
    private fun calcular() {
        if (l.isEmpty()) { calor = null; return }
        val n = 48; val b = IntArray(n * n)
        for (j in 0 until n) for (i in 0 until n) { val x = (i + .5f) / n; val y = (j + .5f) / n; var s = 0f; var w = 0f; var cerca = 9f
            for (q in l) { val d = hypot(q.x - x, q.y - y); cerca = minOf(cerca, d); val k = 1f / (d * d * d + .0008f); s += k * q.dbm; w += k }
            val a = (1 - cerca / .42f).coerceIn(0f, 1f); b[j * n + i] = color(s / w) or ((a * a * (3 - 2 * a) * 165).toInt() shl 24) }
        calor = Bitmap.createBitmap(b, n, n, Bitmap.Config.ARGB_8888)
    }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; p.alpha = 150
        val paso = dp(36).toFloat(); var x = (w % paso) / 2; while (x < w) { cv.drawLine(x, 0f, x, h, p); x += paso }; var y = (h % paso) / 2; while (y < h) { cv.drawLine(0f, y, w, y, p); y += paso }
        p.alpha = 255; p.style = Paint.Style.FILL; calor?.let { cv.drawBitmap(it, null, RectF(0f, 0f, w, h), p) }
        if (l.isEmpty() && espera == null) { t.textSize = dp(15).toFloat(); t.color = Color.SUAVE; cv.drawText("Toca aquí donde estás parado", w / 2, h / 2, t) }
        for (q in l) {
            val cx = q.x * w; val cy = q.y * h; p.color = Color.FONDO; cv.drawCircle(cx, cy, dp(9).toFloat(), p); p.color = color(q.dbm.toFloat()) or (255 shl 24); cv.drawCircle(cx, cy, dp(6).toFloat(), p)
            t.textSize = dp(13).toFloat(); val s = "${q.nombre} ${q.dbm}"; val an = t.measureText(s) / 2 + dp(7); val tx = cx.coerceIn(an + dp(2), w - an - dp(2)); val arr = if (cy < dp(44)) cy + dp(14) else cy - dp(37)
            p.color = Color.FONDO; p.alpha = 215; cv.drawRoundRect(tx - an, arr, tx + an, arr + dp(23), dp(11).toFloat(), dp(11).toFloat(), p); p.alpha = 255; t.color = Color.TEXTO; cv.drawText(s, tx, arr + dp(16), t)
        }
        espera?.let { (ex, ey) -> val f = (android.os.SystemClock.uptimeMillis() % 1100) / 1100f; p.style = Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat(); p.color = Color.VERDE; p.alpha = ((1 - f) * 255).toInt(); cv.drawCircle(ex * w, ey * h, dp(8) + dp(34) * f, p); p.alpha = 255; p.style = Paint.Style.FILL; cv.drawCircle(ex * w, ey * h, dp(6).toFloat(), p); postInvalidateOnAnimation() }
    }
    private var x0 = 0f; private var y0 = 0f; private var con: Lugar? = null; private var movio = false; private var fuera = false
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val nx = (e.x / width).coerceIn(.03f, .97f); val ny = (e.y / height).coerceIn(.03f, .97f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; movio = false; fuera = false; con = l.minByOrNull { hypot(it.x * width - e.x, it.y * height - e.y) }?.takeIf { hypot(it.x * width - e.x, it.y * height - e.y) < dp(30) }; if (con != null) parent.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> { if (hypot(e.x - x0, e.y - y0) > margen) { fuera = true; if (con != null) movio = true }; if (movio) con?.let { it.x = nx; it.y = ny; calcular(); invalidate() } }
            MotionEvent.ACTION_UP -> { val q = con; if (movio) alMover() else if (q != null) alTocar(q) else if (!fuera) alMarcar(nx, ny); con = null }
            MotionEvent.ACTION_CANCEL -> { if (movio) alMover(); con = null }
        }
        return true
    }
}
