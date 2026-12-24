package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import com.lalocf.wifidriver.motor.Red
import com.lalocf.wifidriver.motor.canalDe
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private fun alfa(c: Int, a: Float) = c and 0xFFFFFF or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

/** Línea en el tiempo. NaN deja un hueco. */
class LineaView(c: Context, private val largo: Int, private val piso: Float?, private val techo: Float?, private val minimo: Float = 1f, private val rotulo: (Float) -> String) : View(c) {
    class Trazo(val datos: FloatArray, val color: Int, val relleno: Boolean = true)
    private var trazos: List<Trazo> = emptyList()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.SUAVE; textSize = c.resources.displayMetrics.scaledDensity * 12f; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    private val ruta = Path(); private var arribaVisto = 0f
    /** Con un dato por segundo, la línea corre pareja en vez de avanzar a brincos. */
    var fluida = false; private var llego = 0L
    fun poner(vararg x: Trazo) { trazos = x.toList(); llego = android.os.SystemClock.uptimeMillis(); invalidate() }

    override fun onDraw(cv: Canvas) {
        val correr = if (fluida && android.animation.ValueAnimator.areAnimatorsEnabled()) (1f - (android.os.SystemClock.uptimeMillis() - llego) / 1000f).coerceIn(0f, 1f) else 0f
        val izq = 0f; val ancho = width.toFloat(); val der = ancho * (1 + correr / (largo - 1)); val arr = t.textSize + dp(8); val aba = height - dp(4).toFloat()
        val todos = trazos.flatMap { it.datos.asIterable() }.filter { !it.isNaN() }
        val lo = piso ?: ((todos.minOrNull() ?: 0f) - 2f); val meta = techo ?: max(redondo((todos.maxOrNull() ?: 0f) * 1.1f), minimo)
        // La escala cambia suave para que la línea no brinque
        arribaVisto = if (arribaVisto == 0f || techo != null) meta else arribaVisto + (meta - arribaVisto) * .35f
        val hi = max(arribaVisto, lo + .1f); fun y(v: Float) = aba - (v.coerceIn(lo, hi) - lo) / (hi - lo) * (aba - arr)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; p.shader = null
        for (k in 0..2) { val v = lo + (hi - lo) * k / 2; cv.drawLine(izq, y(v), ancho, y(v), p) }
        val paso = ancho / (largo - 1)
        for (s in trazos) {
            val n = s.datos.size; if (n < 2) continue
            var i = 0
            while (i < n) {
                while (i < n && s.datos[i].isNaN()) i++
                val ini = i; if (i >= n) break
                ruta.reset(); ruta.moveTo(der - (n - 1 - i) * paso, y(s.datos[i])); i++
                while (i < n && !s.datos[i].isNaN()) { ruta.lineTo(der - (n - 1 - i) * paso, y(s.datos[i])); i++ }
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND; p.color = s.color; p.shader = null; cv.drawPath(ruta, p)
                if (s.relleno) { ruta.lineTo(der - (n - i) * paso, aba); ruta.lineTo(der - (n - 1 - ini) * paso, aba); ruta.close(); p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, arr, 0f, aba, alfa(s.color, .26f), alfa(s.color, 0f), Shader.TileMode.CLAMP); cv.drawPath(ruta, p); p.shader = null }
            }
        }
        cv.drawText(rotulo(meta), 0f, t.textSize * .9f, t)
        if ((kotlin.math.abs(arribaVisto - meta) > meta * .01f && techo == null) || (correr > 0f && isShown && todos.any { it > hi * .01f })) postInvalidateOnAnimation()
    }
    private fun redondo(v: Float): Float { if (v <= 0) return 1f; val b = Math.pow(10.0, Math.floor(Math.log10(v.toDouble()))).toFloat(); return listOf(1f, 2f, 5f, 10f).first { it * b >= v } * b }
}

/** El velocímetro. La escala es logarítmica: así se distinguen 5 de 10 y también 100 de 200. */
class MedidorView(c: Context) : View(c) {
    private var visto = 0f; private var anima: ValueAnimator? = null
    var color = Color.VERDE; var titulo = "Listo"; var avance = 0f; var texto: String? = "0"
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val medio = Typeface.create("sans-serif-medium", Typeface.NORMAL); private val normal = Typeface.create("sans-serif", Typeface.NORMAL); private val r = RectF()
    private fun f(v: Float) = (ln(1 + v / 3f) / ln(1 + 300f / 3f)).coerceIn(0f, 1f)
    fun poner(v: Float) { anima?.cancel(); anima = ValueAnimator.ofFloat(visto, v).apply { duration = 260; addUpdateListener { visto = it.animatedValue as Float; invalidate() }; start() } }
    override fun onDraw(cv: Canvas) {
        val g = dp(12).toFloat(); val lado = min(width.toFloat(), height * 1.18f) - g * 2 - dp(56); val cx = width / 2f; val cy = lado / 2 + g + dp(16)
        r.set(cx - lado / 2, cy - lado / 2, cx + lado / 2, cy + lado / 2); val ini = 145f; val arco = 250f
        p.shader = null; p.strokeWidth = g; p.color = Color.PIEZA_ALTA; cv.drawArc(r, ini, arco, false, p)
        val a = f(visto) * arco; if (visto > .05f) { p.color = color; cv.drawArc(r, ini, a, false, p) }
        t.typeface = normal; t.textSize = dp(12).toFloat(); t.color = Color.SUAVE
        for (m in listOf(0, 5, 10, 25, 50, 100, 200, 300)) { val x = Math.toRadians((ini + f(m.toFloat()) * arco).toDouble()); val d = lado / 2 + g + dp(9); cv.drawText("$m", cx + (cos(x) * d).toFloat(), cy + (sin(x) * d).toFloat() + dp(4), t) }
        t.color = Color.SUAVE; t.textSize = dp(15).toFloat(); cv.drawText(titulo, cx, cy - lado * .2f, t)
        t.color = Color.TEXTO; t.typeface = medio; t.textSize = dp(54).toFloat(); cv.drawText(texto ?: mbps(visto), cx, cy + dp(16), t)
        t.typeface = normal; t.color = Color.SUAVE; t.textSize = dp(15).toFloat(); cv.drawText("Mbps", cx, cy + dp(40), t)
        cv.drawText(megabytes((visto * 125000).toLong()), cx, cy + dp(64), t)
    }
}

val PALETA = intArrayOf(0xFF6FB7FF.toInt(), 0xFFF5B83D.toInt(), 0xFFE58BD8.toInt(), 0xFF7FE0D4.toInt(), 0xFFFF9B7A.toInt(), 0xFFB3A5FF.toInt(), 0xFFD6E36A.toInt(), 0xFFC2CBC5.toInt())

/** Cada red como una loma sobre los canales que ocupa. Las que se enciman se estorban. */
class CanalesView(c: Context) : View(c) {
    private var redes: List<Red> = emptyList(); private var mia = ""; private var cinco = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }; private val ruta = Path()
    fun poner(l: List<Red>, conectada: String, banda5: Boolean) { redes = l.filter { it.frecuencia > 3000 == banda5 }.sortedBy { it.senal }; mia = conectada; cinco = banda5; invalidate() }
    override fun onDraw(cv: Canvas) {
        val pie = dp(24).toFloat(); val izq = dp(26).toFloat(); val aba = height - pie; val arr = dp(16).toFloat()
        val lo = if (cinco) 5150f else 2399f; val hi = if (cinco) 5875f else 2485f
        fun x(m: Float) = izq + (m - lo) / (hi - lo) * (width - izq)
        fun y(d: Float) = aba - (d.coerceIn(-100f, -25f) + 100) / 75f * (aba - arr)
        t.textSize = dp(12).toFloat(); t.color = Color.SUAVE; p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA
        t.textAlign = Paint.Align.LEFT; for (d in listOf(-90, -70, -50, -30)) { cv.drawLine(izq, y(d.toFloat()), width.toFloat(), y(d.toFloat()), p); cv.drawText("$d", 0f, y(d.toFloat()) + dp(4), t) }
        t.textAlign = Paint.Align.CENTER; val canales = if (cinco) listOf(36, 44, 52, 60, 100, 112, 124, 136, 149, 157, 165) else (1..13).toList()
        for (k in canales) cv.drawText("$k", x(if (cinco) 5000f + 5 * k else 2407f + 5 * k), height - dp(6).toFloat(), t)
        val puestos = mutableListOf<RectF>(); val porSenal = redes.sortedByDescending { it.senal }
        for (r in redes) {
            val es = r.bssid == mia; val col = if (es) Color.VERDE else PALETA[porSenal.indexOf(r) % PALETA.size]
            val centro = r.frecuencia + if (r.ancho == 40) (if (r.lado == 3) -10f else 10f) else 0f; val a = r.ancho / 2f + 1
            ruta.reset(); ruta.moveTo(x(centro - a), aba); val pico = y(r.senal.toFloat())
            // Loma con los lados parados, como la forma real de la señal
            ruta.cubicTo(x(centro - a * .82f), pico, x(centro - a * .6f), pico, x(centro), pico); ruta.cubicTo(x(centro + a * .6f), pico, x(centro + a * .82f), pico, x(centro + a), aba)
            p.style = Paint.Style.FILL; p.color = alfa(col, if (es) .3f else .1f); cv.drawPath(ruta, p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(if (es) 3 else 2).toFloat(); p.color = col; cv.drawPath(ruta, p)
        }
        t.textSize = dp(12).toFloat()
        for (r in porSenal) {           // el nombre de las más fuertes, donde quepa sin tapar a otro
            val es = r.bssid == mia; val col = if (es) Color.VERDE else PALETA[porSenal.indexOf(r) % PALETA.size]; val n = r.nombre.ifEmpty { "Red oculta" }.let { if (it.length > 16) it.take(15) + "…" else it }
            val centro = x(r.frecuencia + if (r.ancho == 40) (if (r.lado == 3) -10f else 10f) else 0f); val w = t.measureText(n) / 2; val cx = centro.coerceIn(izq + w, width - w); var yy = y(r.senal.toFloat()) - dp(5)
            val caja = RectF(cx - w - dp(3), yy - t.textSize, cx + w + dp(3), yy + dp(3)); if (puestos.any { RectF.intersects(it, caja) } || yy < t.textSize) continue
            puestos += caja; t.color = col; cv.drawText(n, cx, yy, t)
        }
    }
}

/** Columnas por día: lo que bajó abajo y lo que subió encima. */
class DiasView(c: Context, private val dias: List<Triple<String, Long, Long>>) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.SUAVE; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    override fun onDraw(cv: Canvas) {
        t.textSize = dp(12).toFloat(); val aba = height - dp(22).toFloat(); val arr = dp(20).toFloat(); val m = max(1L, dias.maxOf { it.second + it.third }); val w = width / dias.size.toFloat(); val a = min(w * .62f, dp(26).toFloat())
        dias.forEachIndexed { i, (n, b, s) ->
            val cx = w * i + w / 2; val h = (aba - arr) * (b + s) / m; val hb = (aba - arr) * b / m; val rad = min(a / 3, max(h, 1f) / 2)
            p.color = if (b + s == 0L) Color.PIEZA_ALTA else PALETA[0]; cv.drawRoundRect(cx - a / 2, aba - max(h, dp(3).toFloat()), cx + a / 2, aba, rad, rad, p)
            if (hb > 1) { p.color = Color.VERDE; cv.drawRoundRect(cx - a / 2, aba - hb, cx + a / 2, aba, rad, rad, p) }
            if (dias.size <= 8 || i % 2 == dias.lastIndex % 2) cv.drawText(n, cx, height - dp(5).toFloat(), t)
        }
        t.textAlign = Paint.Align.LEFT; cv.drawText(tamano(m), 0f, t.textSize, t); t.textAlign = Paint.Align.CENTER
    }
}
