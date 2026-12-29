package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.lalocf.wifidriver.motor.Mem

/** Una gráfica que se recorre con el dedo. NaN deja un hueco; con [columnas] cada rato es una barra. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class GraficaView(c: Context, private val alTocar: (Int?) -> Unit = {}) : View(c) {
    class Traza(val datos: FloatArray, val color: Int, val relleno: Boolean = true)
    private var trazas: List<Traza> = emptyList(); private var columnas = false; private var piso: Float? = 0f; private var rotulo: (Float) -> String = { "" }; private var abajo: (Int) -> String? = { null }; private var marcas: List<Int> = emptyList(); private var notas: List<Pair<Int, String>> = emptyList()
    private var entra = 1f; private var sel = -1; private var anima: ValueAnimator? = null; private val ruta = Path(); private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = c.resources.displayMetrics.scaledDensity * 12f; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    private val n get() = trazas.firstOrNull()?.datos?.size ?: 0
    /** [pie]: qué se escribe debajo de cada punto, o null. [cortes]: ratos en los que se fue el internet. */
    fun poner(v: List<Traza>, columnas: Boolean = false, piso: Float? = 0f, cortes: List<Int> = emptyList(), notas: List<Pair<Int, String>> = emptyList(), rotulo: (Float) -> String, pie: (Int) -> String?) {
        trazas = v; this.columnas = columnas; this.piso = piso; marcas = cortes; this.notas = notas; this.rotulo = rotulo; abajo = pie; sel = -1; alTocar(null); anima?.cancel()
        if (ValueAnimator.areAnimatorsEnabled()) anima = ValueAnimator.ofFloat(0f, 1f).apply { duration = 560; interpolator = android.view.animation.DecelerateInterpolator(2f); addUpdateListener { entra = it.animatedValue as Float; invalidate() }; start() } else { entra = 1f; invalidate() }
    }
    private fun alfa(c: Int, a: Int) = c and 0xFFFFFF or (a shl 24)
    private fun x(i: Int) = if (columnas) (i + .5f) * width / n else if (n < 2) width / 2f else i * width / (n - 1f)
    override fun onDraw(cv: Canvas) {
        if (n == 0) return
        val arr = t.textSize + dp(12); val aba = height - t.textSize - dp(12); val todos = trazas.flatMap { it.datos.filter { v -> !v.isNaN() } }; if (todos.isEmpty()) return
        val hi = todos.max().let { if (piso != null) redondo(it * 1.05f) else it + 4 }; val lo = piso ?: (todos.min() - 4); fun y(v: Float) = aba - ((v - lo) / (hi - lo).coerceAtLeast(.01f)).coerceIn(0f, 1f) * (aba - arr) * entra
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; for (k in 0..2) { val q = arr + (aba - arr) * k / 2; cv.drawLine(0f, q, width.toFloat(), q, p) }
        t.color = Color.SUAVE; t.textAlign = Paint.Align.LEFT; cv.drawText(rotulo(hi), 0f, arr - dp(5), t); if (piso == null) cv.drawText(rotulo(lo), 0f, aba - dp(5), t)
        // Los cortes van primero, como una franja: se ve de un vistazo si el hueco fue por eso
        p.style = Paint.Style.FILL; val paso = width.toFloat() / n; marcas.forEach { i -> p.color = alfa(Color.ROJO, 46); cv.drawRect(x(i) - paso / 2, arr, x(i) + paso / 2, aba, p); p.color = Color.ROJO; cv.drawCircle(x(i), arr, dp(3).toFloat(), p) }
        if (columnas) { val a = (paso * .62f).coerceAtLeast(2f); trazas.forEachIndexed { k, s -> s.datos.forEachIndexed { i, v -> if (v.isNaN()) return@forEachIndexed; val r = minOf(a / 2, dp(6).toFloat()); val w = a / trazas.size; val iz = x(i) - a / 2 + k * w; p.color = if (sel < 0 || sel == i) s.color else alfa(s.color, 90); cv.drawRoundRect(iz, minOf(y(v), aba - dp(2)), iz + w - (if (trazas.size > 1) dp(1) else 0), aba, r, r, p) } } }
        else trazas.forEach { s -> var i = 0; while (i < n) {
            while (i < n && s.datos[i].isNaN()) i++; if (i >= n) break; val ini = i; ruta.reset(); ruta.moveTo(x(i), y(s.datos[i])); i++; while (i < n && !s.datos[i].isNaN()) { ruta.lineTo(x(i), y(s.datos[i])); i++ }
            if (i - ini == 1) { p.style = Paint.Style.FILL; p.color = s.color; cv.drawCircle(x(ini), y(s.datos[ini]), dp(3).toFloat(), p); continue }       // un dato suelto entre dos huecos
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND; p.color = s.color; cv.drawPath(ruta, p)
            if (s.relleno) { ruta.lineTo(x(i - 1), aba); ruta.lineTo(x(ini), aba); ruta.close(); p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, arr, 0f, aba, alfa(s.color, 66), alfa(s.color, 0), Shader.TileMode.CLAMP); cv.drawPath(ruta, p); p.shader = null }
        } }
        // Los momentos marcados, numerados como en la lista
        notas.forEachIndexed { k, (i, _) -> val q = x(i.coerceIn(0, n - 1)); p.shader = null; p.style = Paint.Style.FILL; p.color = Color.AMBAR; cv.drawRect(q - 1, arr, q + 1, aba, p); val r = dp(9).toFloat(); val cx = q.coerceIn(r, width - r); cv.drawCircle(cx, arr + r, r, p); t.color = Color.FONDO; t.textAlign = Paint.Align.CENTER; cv.drawText("${k + 1}", cx, arr + r + t.textSize * .36f, t) }
        var libre = -1f; for (i in 0 until n) { val s = abajo(i) ?: continue; val w = t.measureText(s); val cx = x(i).coerceIn(w / 2, width - w / 2); if (cx - w / 2 < libre) continue; t.textAlign = Paint.Align.CENTER; t.color = Color.SUAVE; cv.drawText(s, cx, height - dp(3).toFloat(), t); libre = cx + w / 2 + dp(10) }
        if (sel in 0 until n) { if (!columnas) { p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.SUAVE; cv.drawLine(x(sel), arr, x(sel), aba, p); trazas.forEach { s -> s.datos[sel].let { v -> if (!v.isNaN()) { p.style = Paint.Style.FILL; p.color = Color.PIEZA; cv.drawCircle(x(sel), y(v), dp(6).toFloat(), p); p.color = s.color; cv.drawCircle(x(sel), y(v), dp(4).toFloat(), p) } } } } }
    }
    private fun redondo(v: Float): Float { if (v <= 0) return 1f; val b = Math.pow(10.0, Math.floor(Math.log10(v.toDouble()))).toFloat(); return listOf(1f, 1.5f, 2f, 3f, 4f, 5f, 7.5f, 10f).first { it * b >= v * .999f } * b }
    private var x0 = 0f; private var y0 = 0f; private var mia = false
    /** De lado recorre la gráfica; de arriba a abajo sigue moviendo la página. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (n == 0) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; mia = false; escoge(e.x) }
            MotionEvent.ACTION_MOVE -> { if (!mia && kotlin.math.abs(e.x - x0) > dp(8) && kotlin.math.abs(e.x - x0) > kotlin.math.abs(e.y - y0)) { mia = true; parent.requestDisallowInterceptTouchEvent(true) }; escoge(e.x) }
            MotionEvent.ACTION_UP -> performClick()
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    private fun escoge(q: Float) { val i = (if (columnas) q * n / width else q / width * (n - 1) + .5f).toInt().coerceIn(0, n - 1); if (i == sel) return; sel = i; if (Mem.b("vibrarConectar", true)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); alTocar(i); invalidate() }
}

/** El camino del teléfono a internet, con el tramo que falla en rojo. */
@SuppressLint("ViewConstructor")
class CaminoView(c: Context, private val nombres: List<String>) : View(c) {
    private var grado = IntArray(nombres.size); private var va = -1; private var listo = false; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = c.resources.displayMetrics.scaledDensity * 12.5f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    /** Mientras revisa, [en] dice por qué tramo va. */
    fun revisando(en: Int) { va = en; listo = false; invalidate() }
    fun poner(g: List<Int>) { grado = g.toIntArray(); va = -1; listo = true; invalidate() }
    fun vacio() { va = -1; listo = false; invalidate() }
    private fun col(g: Int) = when (g) { 2 -> Color.ROJO; 1 -> Color.AMBAR; else -> Color.BIEN }
    override fun onDraw(cv: Canvas) {
        val n = nombres.size; val an = width / n.toFloat(); val y = height * .4f; val ms = android.os.SystemClock.uptimeMillis(); val r = dp(9).toFloat()
        fun x(i: Int) = an * (i + .5f)
        for (i in 0 until n - 1) { p.style = Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat(); p.strokeCap = Paint.Cap.ROUND; val g = if (listo) maxOf(grado[i + 1], 0) else 0; p.color = if (!listo) Color.LINEA else if (g == 2) col(2) else Color.LINEA; cv.drawLine(x(i) + r * 1.8f, y, x(i + 1) - r * 1.8f, y, p)
            // Un paquetito va y viene por donde ya se revisó
            if (va > i || listo) { val q = ((ms + i * 260) % 1500) / 1500f; val largo = x(i + 1) - x(i) - r * 3.6f; val tope = if (listo && grado[i + 1] == 2) .5f else 1f; if (q < tope) { p.style = Paint.Style.FILL; p.color = if (listo) col(grado[i + 1]) else Color.VERDE; cv.drawCircle(x(i) + r * 1.8f + largo * q, y, dp(3).toFloat(), p) } } }
        for (i in 0 until n) { val g = if (listo) grado[i] else -1; val k = if (listo) col(g) else if (i < va) Color.VERDE else if (i == va) Color.TEXTO else Color.LINEA; p.style = Paint.Style.FILL
            if (i == va || g == 2) { val l = .5f + .5f * kotlin.math.sin(ms / 260.0).toFloat(); p.color = k and 0xFFFFFF or ((40 + 50 * l).toInt() shl 24); cv.drawCircle(x(i), y, r * (1.5f + .5f * l), p) }
            p.color = k; cv.drawCircle(x(i), y, r, p); t.color = if (g == 2) Color.ROJO else if (g == 1) Color.AMBAR else if (i == va) Color.TEXTO else Color.SUAVE; cv.drawText(nombres[i], x(i), y + r + dp(24), t) }
        if (isShown && (va >= 0 || listo) && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation()
    }
}
