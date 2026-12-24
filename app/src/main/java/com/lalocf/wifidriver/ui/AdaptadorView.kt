package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * El adaptador, dibujado. Sin conectar es solo una silueta con las antenas
 * plegadas; al conectarlo toma cuerpo, levanta las antenas y las ondas cuentan
 * lo que hace: barren al buscar, corren al conectar y respiran cuando hay red.
 */
class AdaptadorView(c: Context) : View(c) {
    enum class Ondas { NINGUNA, BUSCAR, CONECTAR, EN_LINEA, FALLA }

    private var abierto = 0f
    private var cuerpo = 0f
    private var a1: ValueAnimator? = null
    private var a2: ValueAnimator? = null
    private var ondas = Ondas.NINGUNA
    private var cambioEn = 0L
    private var visible = false
    /** De 0 a 1: con más tráfico las ondas van más rápido. */
    var trafico = 0f
    private var fase = 0f
    private var antes = 0L

    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linea = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val r = RectF()
    private val ruta = Path()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun poner(conectado: Boolean, antenas: Boolean, o: Ondas) {
        a1 = mover(a1, abierto, if (antenas) 1f else 0f, 620, true) { abierto = it }
        a2 = mover(a2, cuerpo, if (conectado) 1f else 0f, 380, false) { cuerpo = it }
        if (o != ondas) { ondas = o; cambioEn = SystemClock.uptimeMillis() }
        postInvalidateOnAnimation()
    }

    private fun mover(viejo: ValueAnimator?, de: Float, a: Float, ms: Long, rebote: Boolean, f: (Float) -> Unit): ValueAnimator? {
        if (viejo != null && viejo.isRunning && viejo.tagFinal == a) return viejo
        viejo?.cancel()
        if (de == a) return null
        return ValueAnimator.ofFloat(de, a).apply {
            duration = ms; if (rebote && a > de) interpolator = OvershootInterpolator(1.3f)
            addUpdateListener { f(it.animatedValue as Float); invalidate() }
            tagFinal = a; start()
        }
    }
    private val finales = java.util.WeakHashMap<ValueAnimator, Float>()
    private var ValueAnimator.tagFinal: Float
        get() = finales[this] ?: -1f
        set(v) { finales[this] = v }

    override fun onVisibilityAggregated(v: Boolean) { super.onVisibilityAggregated(v); visible = v; if (v) { antes = 0; invalidate() } }

    private fun mezcla(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun m(s: Int) = ((a ushr s and 255) + ((b ushr s and 255) - (a ushr s and 255)) * k).toInt() and 255
        return m(24) shl 24 or (m(16) shl 16) or (m(8) shl 8) or m(0)
    }
    private fun conAlfa(color: Int, a: Float) = color and 0xFFFFFF or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

    override fun onDraw(cv: Canvas) {
        val ahora = SystemClock.uptimeMillis()
        if (antes == 0L) antes = ahora
        val dt = min(64L, ahora - antes) / 1000f; antes = ahora
        val quieto = !ValueAnimator.areAnimatorsEnabled()
        val vel = when (ondas) { Ondas.BUSCAR -> .75f; Ondas.CONECTAR -> 1.25f; Ondas.EN_LINEA -> .28f + trafico * .9f; else -> 0f }
        if (!quieto) fase += dt * vel

        val u = min(width / 300f, height / 272f)          // unidad de dibujo
        val cx = width / 2f; val base = height - 18 * u
        val an = 62 * u; val al = 104 * u                  // cuerpo
        val abajo = base - 26 * u; val arriba = abajo - al
        val izq = cx - an / 2; val der = cx + an / 2

        // Antenas: cuelgan junto al cuerpo y giran hacia arriba y afuera
        val largo = 98 * u; val grueso = 11 * u; val pivote = arriba + 12 * u
        for (lado in intArrayOf(-1, 1)) {
            val px = if (lado < 0) izq - 4 * u else der + 4 * u
            val giro = Math.toRadians((180 - 152 * abierto).toDouble())
            val tx = px + (sin(giro) * largo * lado).toFloat(); val ty = pivote - (cos(giro) * largo).toFloat()
            dibujarOndas(cv, tx, ty, u, lado)
            linea.pathEffect = null; linea.shader = null
            if (cuerpo < 1f) { linea.color = conAlfa(Color.LINEA, 1f - cuerpo); linea.strokeWidth = grueso; cv.drawLine(px, pivote, tx, ty, linea); linea.color = conAlfa(Color.FONDO, 1f - cuerpo); linea.strokeWidth = grueso - 3 * u; cv.drawLine(px, pivote, tx, ty, linea) }
            if (cuerpo > 0f) {
                linea.color = conAlfa(0xFF333A36.toInt(), cuerpo); linea.strokeWidth = grueso; cv.drawLine(px, pivote, tx, ty, linea)
                linea.color = conAlfa(0xFF4A544E.toInt(), cuerpo * .8f); linea.strokeWidth = 1.6f * u
                cv.drawLine(px - 2.6f * u, pivote, tx - 2.6f * u, ty, linea)
            }
        }

        // Conector USB
        r.set(cx - 17 * u, abajo - 4 * u, cx + 17 * u, base)
        relleno.shader = null; relleno.color = mezcla(Color.FONDO, 0xFFB9C1BB.toInt(), cuerpo); cv.drawRoundRect(r, 3 * u, 3 * u, relleno)
        linea.color = Color.LINEA; linea.strokeWidth = 1.5f * u; if (cuerpo < 1f) cv.drawRoundRect(r, 3 * u, 3 * u, linea)
        relleno.color = conAlfa(0xFF5D665F.toInt(), cuerpo)
        for (s in intArrayOf(-1, 1)) cv.drawRect(cx + s * 8 * u - 3 * u, base - 15 * u, cx + s * 8 * u + 3 * u, base - 9 * u, relleno)

        // Cuerpo
        r.set(izq, arriba, der, abajo)
        relleno.shader = LinearGradient(izq, arriba, der, abajo, mezcla(Color.FONDO, 0xFF353C38.toInt(), cuerpo), mezcla(Color.FONDO, 0xFF1A1E1B.toInt(), cuerpo), Shader.TileMode.CLAMP)
        cv.drawRoundRect(r, 9 * u, 9 * u, relleno); relleno.shader = null
        linea.color = mezcla(Color.LINEA, 0xFF465049.toInt(), cuerpo); linea.strokeWidth = 1.5f * u
        if (cuerpo < .5f) linea.pathEffect = DashPathEffect(floatArrayOf(7 * u, 6 * u), 0f)
        cv.drawRoundRect(r, 9 * u, 9 * u, linea); linea.pathEffect = null
        // La ranura curva de la tapa
        ruta.reset(); ruta.moveTo(izq, arriba + 26 * u); ruta.quadTo(cx, arriba + 16 * u, der, arriba + 26 * u)
        linea.color = conAlfa(0xFF0C0E0D.toInt(), cuerpo * .8f); linea.strokeWidth = 3 * u; cv.drawPath(ruta, linea)

        // Luz indicadora
        val viva = when (ondas) { Ondas.NINGUNA -> 0f; Ondas.FALLA -> 1f; else -> .55f + .45f * sin(fase * 6.283f) }
        val tinta = if (ondas == Ondas.FALLA) Color.ROJO else Color.VERDE
        val ly = arriba + 42 * u
        if (cuerpo > 0f) {
            relleno.color = conAlfa(tinta, viva * .22f * cuerpo); cv.drawCircle(cx, ly, 9 * u, relleno)
            relleno.color = mezcla(0xFF0C0E0D.toInt(), tinta, viva * cuerpo); cv.drawCircle(cx, ly, 3.4f * u, relleno)
        }
        // Señal impresa en verde
        linea.color = mezcla(Color.LINEA, Color.VERDE, cuerpo); linea.strokeWidth = 4 * u
        val gy = abajo - 18 * u
        for (k in 1..2) { r.set(cx - 9 * k * u, gy - 9 * k * u, cx + 9 * k * u, gy + 9 * k * u); cv.drawArc(r, 225f, 90f, false, linea) }
        relleno.color = linea.color; cv.drawCircle(cx, gy, 3 * u, relleno)

        if (visible && !quieto && vel > 0f) if (ondas == Ondas.EN_LINEA && trafico < .05f) postInvalidateDelayed(33) else postInvalidateOnAnimation()
    }

    private fun dibujarOndas(cv: Canvas, x: Float, y: Float, u: Float, lado: Int) {
        if (ondas == Ondas.NINGUNA || ondas == Ondas.FALLA) return
        val entrada = ((SystemClock.uptimeMillis() - cambioEn) / 400f).coerceIn(0f, 1f)
        linea.pathEffect = null; linea.shader = null
        for (k in 0..2) {
            val t = ((fase + k / 3f) % 1f + 1f) % 1f
            val radio = (10 + 38 * t) * u
            r.set(x - radio, y - radio, x + radio, y + radio)
            linea.color = conAlfa(Color.VERDE, (1 - t) * .85f * entrada * abierto.coerceIn(0f, 1f)); linea.strokeWidth = (3.4f - 1.8f * t) * u
            val centro = if (lado > 0) -45f else -135f
            // Al buscar, el arco va barriendo de un lado a otro
            val barrido = if (ondas == Ondas.BUSCAR) sin(fase * 3.4f + k) * 26f * lado else 0f
            cv.drawArc(r, centro - 38f + barrido, 76f, false, linea)
        }
    }
}
