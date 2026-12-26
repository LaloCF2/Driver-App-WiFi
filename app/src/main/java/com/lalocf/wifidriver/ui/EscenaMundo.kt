package com.lalocf.wifidriver.ui

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Un país con el que se está hablando. [cuanto] de 0 a 1; [vivo]: hace unos segundos. */
class Pais3D(val id: String, val nombre: String, val lat: Float, val lon: Float, val cuanto: Float, val vivo: Boolean, val color: Int)

/** El mundo en puntos, con un rayo a cada país. [tierra]: por cada punto de una espiral, 0 si es mar o el número de país. */
class EscenaMundo(private val tierra: ByteArray, codigos: List<String>) : Escena() {
    private val por = HashMap<String, Int>()
    override val mallas: List<Malla>
    private val base: Int; private val arcos: Int
    init {
        val n = tierra.size; val g = PI * (3 - sqrt(5.0)); val todos = ArrayList<FloatArray>(4500); val de = HashMap<Int, ArrayList<FloatArray>>()
        for (i in 0 until n) { val k = tierra[i].toInt() and 255; if (k == 0) continue; val y = 1 - 2 * (i + .5) / n; val r = sqrt(1 - y * y); val lo = i * g; val p = floatArrayOf((r * sin(lo)).toFloat(), y.toFloat(), (r * cos(lo)).toFloat()); todos += p; de.getOrPut(k) { ArrayList() } += p }
        val m = ArrayList(Escena3D.piezasBase()); base = m.size; m += Formas.puntos(todos, .0105f); de.forEach { (k, v) -> codigos.getOrNull(k - 1)?.let { por[it] = m.size; m += Formas.puntos(v, .0135f) } }
        arcos = m.size; for (k in 1..PASOS) { val a = PI.toFloat() * k / PASOS; val alto = .08f + .24f * (a / PI.toFloat()); m += Formas.tubo((0..26).map { val t = it / 26f; val r = 1.004f + alto * sin(t * PI.toFloat()); floatArrayOf(0f, sin(a * t) * r, cos(a * t) * r) }, .0062f, 6) }
        m += Formas.torno((0..24).map { val q = (it * 7.5f - 90f) * (PI / 180).toFloat(); maxOf(cos(q), .001f) to sin(q) }, 48); mallas = m
    }
    override var giro = 0f; override var alza = .35f; override val alzas = -1.3f..1.3f
    @Volatile var zoom = 1f; @Volatile var casaLat = 23.9f; @Volatile var casaLon = -102.5f; @Volatile var elegido: String? = null
    @Volatile private var paises: List<Pais3D> = emptyList(); private val sale = HashMap<String, Float>(); private var reloj = 0f; private var entra = 0f; private var sigue = true
    fun poner(v: List<Pais3D>) { paises = v }
    fun aCasa() { giro = -casaLon * G; alza = casaLat * G * .8f }
    override fun acercar(f: Float) { zoom = (zoom * f).coerceIn(.7f, 2.4f) }
    override fun vuelta() { vGiro = 5f; suelto = 0f }
    override fun avanzar(dt: Float, quieto: Boolean): Boolean {
        reloj += dt; entra += (1 - entra) * (1 - exp(-dt * 2.5f)); val ids = paises.map { it.id }.toSet(); ids.forEach { if (it !in sale) sale[it] = 0f }; sale.keys.toList().forEach { k -> val v = sale[k]!!; val n = v + ((if (k in ids) 1f else 0f) - v) * (1 - exp(-dt * 2.2f)); if (n < .01f && k !in ids) sale.remove(k) else sale[k] = n }
        if (!tocando) { suelto += dt; giro += vGiro * dt; alza = (alza + vAlza * dt).coerceIn(alzas); val f = exp(-dt * 2f); vGiro *= f; vAlza *= f; if (!quieto && suelto > 2.5f && elegido == null) giro += dt * .10f
            elegido?.let { e -> paises.firstOrNull { it.id == e }?.let { p -> if (suelto > .3f) { val k = 1 - exp(-dt * 3f); var d = -p.lon * G - giro; while (d > PI) d -= 2 * PI.toFloat(); while (d < -PI) d += 2 * PI.toFloat(); giro += d * k; alza += (p.lat * G * .8f - alza) * k } } } }
        return true
    }
    private fun lugar(lat: Float, lon: Float, r: Float = 1f): FloatArray { val a = lat * G; val o = lon * G; return floatArrayOf(cos(a) * sin(o) * r, sin(a) * r, cos(a) * cos(o) * r) }
    private fun raiz() = Mat4().girarX(alza).girarY(giro - (1 - entra) * 1.6f).escalar(R * zoom * (.8f + .2f * entra))
    private fun en(m: Mat4, p: FloatArray) = floatArrayOf(m.a[0] * p[0] + m.a[4] * p[1] + m.a[8] * p[2], m.a[1] * p[0] + m.a[5] * p[1] + m.a[9] * p[2], m.a[2] * p[0] + m.a[6] * p[1] + m.a[10] * p[2])

    override fun piezas(): List<Pieza> {
        val l = ArrayList<Pieza>(160); val m = raiz(); val z = zoom * entra
        l += Pieza(Escena3D.CUADRO, Mat4().mover(0f, 0f, -120f).escalar(205f * z), Acento.otro, alfa = .20f, tipo = 2); l += Pieza(mallas.size - 1, m.escalar(.992f), 0x12222B, 0f, .42f, tipo = 7); l += Pieza(base, m.escalar(1.002f), 0x4A6E68, 0f, .9f, luz = .14f)
        val casa = lugar(casaLat, casaLon)
        for (p in paises) {
            val s = sale[p.id] ?: 0f; if (s < .02f) continue; val late = .5f + .5f * sin(reloj * 3f + p.lon); val fuerte = p.id == elegido; val d = lugar(p.lat, p.lon)
            por[p.id]?.let { l += Pieza(it, m.escalar(1.006f), p.color, 0f, .6f, luz = s * (.25f + .9f * p.cuanto + if (fuerte) .5f + .4f * late else 0f)) }
            val q = en(m, lugar(p.lat, p.lon, 1.01f)); if (q[2] > 0) { val g = (9f + 16f * p.cuanto + 4f * late * (if (p.vivo) 1f else 0f)) * s * zoom; l += Pieza(Escena3D.CUADRO, Mat4().mover(q[0], q[1], q[2] + 3f).escalar(g), p.color, alfa = .75f * s, tipo = 2) }
            // El rayo: sale de casa y termina en el país
            val c = (casa[0] * d[0] + casa[1] * d[1] + casa[2] * d[2]).coerceIn(-1f, 1f); val a = acos(c); if (a < .05f) continue
            val k = Math.round(a / PI.toFloat() * PASOS).coerceIn(1, PASOS); val y = FloatArray(3) { d[it] - casa[it] * c }; val n = sqrt(y[0] * y[0] + y[1] * y[1] + y[2] * y[2]).coerceAtLeast(1e-4f); for (i in 0..2) y[i] /= n
            val x = floatArrayOf(y[1] * casa[2] - y[2] * casa[1], y[2] * casa[0] - y[0] * casa[2], y[0] * casa[1] - y[1] * casa[0])
            l += Pieza(arcos + k - 1, m * Mat4(floatArrayOf(x[0], x[1], x[2], 0f, y[0], y[1], y[2], 0f, casa[0], casa[1], casa[2], 0f, 0f, 0f, 0f, 1f)), p.color, 0f, .5f, luz = (if (p.vivo) .8f + p.cuanto else .12f) * s, tipo = 3, fase = -(reloj * (.25f + .5f * p.cuanto) + p.lon * .1f) % 5f)
        }
        val h = en(m, lugar(casaLat, casaLon, 1.015f)); l += Pieza(Escena3D.BOLA, Mat4().mover(h[0], h[1], h[2]).escalar(3f * z), Acento.color, 0f, .3f, luz = 1.6f); if (h[2] > 0) for (q in 0..1) { val t = (reloj * .5f + q * .5f) % 1f; l += Pieza(Escena3D.CUADRO, Mat4().mover(h[0], h[1], h[2] + 3f).escalar((10f + 24f * t) * z), Acento.color, alfa = (1 - t) * .8f, tipo = 2) }
        return l
    }
    override fun rotulos(): List<Rotulo> { val m = raiz(); val r = ArrayList<Rotulo>(); val h = en(m, lugar(casaLat, casaLon, 1.05f)); if (h[2] > 20) r += Rotulo(h[0], h[1] - 15f, h[2], "Tú", Acento.color, "casa")
        paises.sortedByDescending { if (it.id == elegido) 2f else it.cuanto }.take(7).forEach { p -> val q = en(m, lugar(p.lat, p.lon, 1.05f)); if (q[2] > 25) r += Rotulo(q[0], q[1] + 9f, q[2], p.nombre, if (p.id == elegido) 0xFFFFFF else p.color, p.id) }; return r }
    private companion object { const val R = 108f; const val PASOS = 60; const val G = (PI / 180).toFloat() }
}
