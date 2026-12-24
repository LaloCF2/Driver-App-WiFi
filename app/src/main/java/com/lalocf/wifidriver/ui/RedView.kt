package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.min
import kotlin.math.sin

/**
 * El dibujo de la Conexión cuando no hay adaptador: la propia red del teléfono.
 * En Wi-Fi es un abanico de ondas que respira según la señal; con cable, un
 * conector que entra a su puerto y una chispa que recorre el cable. Mismo
 * estilo y mismas animaciones suaves que el adaptador.
 */
class RedView(c: Context) : View(c) {
    enum class Clase { WIFI, CABLE }

    private var clase = Clase.WIFI
    private var nivel = 4
    private var entra = 0f                 // 0..1: el conector/las ondas apareciendo
    private var anim: ValueAnimator? = null
    private var visible = false
    private var fase = 0f
    private var antes = 0L
    var trafico = 0f

    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linea = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val r = RectF()
    private val ruta = Path()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun poner(clase: Clase, nivel: Int, trafico: Float = 0f) {
        this.nivel = nivel.coerceIn(0, 4); this.trafico = trafico
        if (clase != this.clase || entra == 0f) {
            this.clase = clase
            anim?.cancel()
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 680; interpolator = OvershootInterpolator(1.1f)
                addUpdateListener { entra = it.animatedValue as Float; invalidate() }; start()
            }
        }
        postInvalidateOnAnimation()
    }

    override fun onVisibilityAggregated(v: Boolean) { super.onVisibilityAggregated(v); visible = v; if (v) { antes = 0; invalidate() } }

    private fun conAlfa(color: Int, a: Float) = color and 0xFFFFFF or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

    override fun onDraw(cv: Canvas) {
        val ahora = SystemClock.uptimeMillis()
        if (antes == 0L) antes = ahora
        val dt = min(64L, ahora - antes) / 1000f; antes = ahora
        val quieto = !ValueAnimator.areAnimatorsEnabled()
        if (!quieto) fase += dt * (.5f + trafico * .8f)
        val u = min(width / 300f, height / 272f)
        val cx = width / 2f

        if (clase == Clase.WIFI) dibujarWifi(cv, cx, u) else dibujarCable(cv, cx, u)

        if (visible && !quieto) postInvalidateOnAnimation()
    }

    private fun dibujarWifi(cv: Canvas, cx: Float, u: Float) {
        val oy = height / 2f + 70 * u            // punto de salida de las ondas
        // Abanico de ondas, de adentro hacia afuera
        for (k in 0..3) {
            val encendida = k < nivel || (k == nivel && nivel < 4)
            val base = if (k < nivel) .9f else .16f
            // una chispa recorre los arcos hacia afuera
            val brillo = (sin((fase - k * .22f) * 6.283f) * .5f + .5f) * if (k < nivel) .35f else .12f
            val a = (base + brillo) * entra
            val radio = (28 + 44 * k) * u
            r.set(cx - radio, oy - radio, cx + radio, oy + radio)
            linea.color = conAlfa(if (encendida) Color.VERDE else Color.LINEA, a); linea.strokeWidth = (10f - k) * u
            cv.drawArc(r, 225f, 90f, false, linea)
        }
        // El puntito de la fuente
        relleno.color = conAlfa(Color.VERDE, .25f * entra); cv.drawCircle(cx, oy, 16 * u, relleno)
        relleno.color = conAlfa(Color.VERDE, entra); cv.drawCircle(cx, oy, 7 * u, relleno)
    }

    private fun dibujarCable(cv: Canvas, cx: Float, u: Float) {
        val cy = height / 2f
        // El dispositivo, a la derecha, con su puerto a la izquierda
        val an = 86 * u; val al = 128 * u
        val izq = cx + 2 * u; val der = izq + an; val arr = cy - al / 2; val aba = cy + al / 2
        r.set(izq, arr, der, aba)
        relleno.shader = null; relleno.color = 0xFF1A1E1B.toInt(); cv.drawRoundRect(r, 12 * u, 12 * u, relleno)
        linea.color = Color.LINEA; linea.strokeWidth = 1.6f * u; cv.drawRoundRect(r, 12 * u, 12 * u, linea)
        // Boca del puerto RJ45
        val py = cy; val ph = 34 * u
        r.set(izq - 3 * u, py - ph / 2, izq + 16 * u, py + ph / 2)
        relleno.color = 0xFF0C0E0D.toInt(); cv.drawRoundRect(r, 3 * u, 3 * u, relleno)
        linea.color = 0xFF333A36.toInt(); linea.strokeWidth = 1.4f * u; cv.drawRoundRect(r, 3 * u, 3 * u, linea)

        // Conector + cable que entran desde la izquierda con rebote
        val meta = izq - 2 * u
        val x = meta - (1f - entra) * 150 * u
        val ch = 30 * u; val cw = 30 * u
        // cable
        linea.color = 0xFF2C332F.toInt(); linea.strokeWidth = 13 * u
        cv.drawLine(0f, cy, x - cw + 2 * u, cy, linea)
        linea.color = conAlfa(Color.VERDE, .9f * entra * (sin(fase * 6.283f) * .5f + .5f)); linea.strokeWidth = 4f * u
        cv.drawLine(0f, cy, x - cw + 2 * u, cy, linea)        // chispa de datos por el cable
        // conector RJ45
        r.set(x - cw, cy - ch / 2, x, cy + ch / 2)
        relleno.color = 0xFF3A433D.toInt(); cv.drawRoundRect(r, 4 * u, 4 * u, relleno)
        linea.color = 0xFF55605D.toInt(); linea.strokeWidth = 1.4f * u; cv.drawRoundRect(r, 4 * u, 4 * u, linea)
        // pestañita
        ruta.reset(); ruta.moveTo(x - cw * .62f, cy + ch / 2); ruta.lineTo(x - cw * .62f, cy + ch / 2 + 7 * u); ruta.lineTo(x - cw * .42f, cy + ch / 2 + 7 * u); ruta.lineTo(x - cw * .42f, cy + ch / 2)
        relleno.color = 0xFF3A433D.toInt(); cv.drawPath(ruta, relleno)
        // puntas doradas
        relleno.color = conAlfa(0xFFB9A24A.toInt(), entra)
        for (i in 0..3) cv.drawRect(x - cw + (5 + i * 6) * u, cy - ch / 2 + 3 * u, x - cw + (7 + i * 6) * u, cy - ch / 2 + 10 * u, relleno)

        // Luz de enlace en el dispositivo
        val viva = .5f + .5f * sin(fase * 6.283f)
        relleno.color = conAlfa(Color.VERDE, .22f * entra); cv.drawCircle(der - 16 * u, arr + 16 * u, 9 * u, relleno)
        relleno.color = conAlfa(Color.VERDE, (.4f + .6f * viva) * entra); cv.drawCircle(der - 16 * u, arr + 16 * u, 3.4f * u, relleno)
    }
}
