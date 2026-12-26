package com.lalocf.wifidriver.motor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/* Las cuentas del radar y del mapa. Sin nada de Android, para poder probarlas en la computadora. */

/** Cuenta pasos con el acelerómetro: cada uno es un empujón hacia arriba, y no pueden ir más juntos que 0.3 s. */
class Pasos {
    private var g = 9.8f; private var suave = 0f; private var arriba = false; private var ultimo = 0L; private var pico = 0f; private var buenos = 0
    /** [fuerza]: largo del vector en m/s². true cuando termina un paso. */
    fun mide(fuerza: Float, ms: Long): Boolean {
        g += (fuerza - g) * .02f; suave += (fuerza - g - suave) * .35f
        if (!arriba && suave > .9f && ms - ultimo > 280) { arriba = true; pico = suave }
        if (arriba) { pico = maxOf(pico, suave); if (suave < pico * .35f) { arriba = false; if (pico < 9f) { val seguido = ms - ultimo < 1600; ultimo = ms; buenos = if (seguido) buenos + 1 else 1; return buenos >= 2 || seguido } } }      // el primer empujón suelto suele ser mover la mano
        return false
    }
}

/** Hacia dónde llega mejor la señal, girando en un lugar: el cuerpo tapa lo que queda atrás. Ángulos en radianes, hacia la derecha. */
class Sectores(val n: Int = 24) {
    val v = FloatArray(n) { Float.NaN }; private val cuantas = IntArray(n)
    fun borrar() { v.fill(Float.NaN); cuantas.fill(0) }
    fun mas(rumbo: Float, dbm: Int) { val k = casilla(rumbo); if (cuantas[k] == 0) v[k] = dbm.toFloat() else v[k] += (dbm - v[k]) / minOf(cuantas[k] + 1, 12); cuantas[k]++ }
    fun casilla(r: Float) = Math.floorMod(Math.round(r / (2 * PI) * n).toInt(), n)
    /** Qué tanto de la vuelta ya se midió. */
    val vuelta get() = v.count { !it.isNaN() } / n.toFloat()
    class Hacia(val rumbo: Float, val db: Float, val seguro: Float)
    companion object {
        /** Lo que dicen dos antenas. Si coinciden queda más seguro; si se contradicen, menos. */
        fun juntar(a: Hacia?, b: Hacia?): Hacia? {
            if (a == null || b == null) return a ?: b
            val s = a.seguro * sin(a.rumbo) + b.seguro * sin(b.rumbo); val c = a.seguro * cos(a.rumbo) + b.seguro * cos(b.rumbo); val l = hypot(s, c); if (l < .02f) return if (a.seguro >= b.seguro) a else b
            val de = l / (a.seguro + b.seguro); return Hacia(atan2(s, c), maxOf(a.db, b.db), (maxOf(a.seguro, b.seguro) * (.35f + .65f * de) + .18f * minOf(a.seguro, b.seguro) * de).coerceIn(0f, 1f))
        }
    }
    /** Null si falta girar. [Hacia.seguro] de 0 a 1. */
    fun hacia(): Hacia? {
        if (vuelta < .7f) return null
        // Los huecos se llenan con los de al lado
        val x = FloatArray(n) { i -> if (!v[i].isNaN()) v[i] else { var a = 1; while (v[(i - a + n) % n].isNaN()) a++; var b = 1; while (v[(i + b) % n].isNaN()) b++; (v[(i - a + n) % n] * b + v[(i + b) % n] * a) / (a + b) } }
        val m = x.average(); var s = 0.0; var c = 0.0; for (i in 0 until n) { val g = 2 * PI * i / n; s += (x[i] - m) * sin(g); c += (x[i] - m) * cos(g) }
        val amp = 2 * hypot(s, c) / n; val rumbo = atan2(s, c); var error = 0.0; for (i in 0 until n) { val g = 2 * PI * i / n; error += (x[i] - m - amp * cos(g - rumbo)).let { it * it } }
        val ruido = sqrt(error / n).coerceAtLeast(.3); return Hacia(rumbo.toFloat(), amp.toFloat(), ((amp / ruido - .5) / 1.6).coerceIn(0.0, 1.0).toFloat() * (amp / 1.5).coerceIn(0.0, 1.0).toFloat())
    }
}

class Marca(val x: Float, val y: Float, val dbm: Float, val piso: Int = 0)

/**
 * Con el barómetro nota cuando se sube o se baja una escalera: cada 0.36 hPa menos son como tres metros más arriba. El clima
 * también mueve la presión, pero despacio, así que mientras no se sube la referencia lo va siguiendo.
 */
class Pisos(private val alto: Float = 2.8f) {
    var piso = 0; private set
    private var base = Float.NaN; private var suave = Float.NaN; private var desde = 0L; private var va = 0
    /** Metros sobre el piso donde se empezó. */
    val altura get() = if (base.isNaN()) 0f else (base - suave) * 8.43f
    fun reiniciar(en: Int = 0) { piso = en; base = Float.NaN; suave = Float.NaN; va = 0 }
    /** true cuando cambia de piso. */
    fun mide(hpa: Float, ms: Long): Boolean {
        if (base.isNaN()) { base = hpa + piso * alto / 8.43f; suave = hpa; return false }
        suave += (hpa - suave) * .12f; val d = altura - piso * alto; val s = if (d > alto * .62f) 1 else if (d < -alto * .62f) -1 else 0
        if (s == 0) { va = 0; if (abs(d) < .8f) base += (suave + piso * alto / 8.43f - base) * .002f; return false }
        if (s != va) { va = s; desde = ms; return false }
        if (ms - desde < 2500) return false
        piso += s; va = 0; base = suave + piso * alto / 8.43f; return true
    }
}
object Ubica {
    class Estimado(val x: Float, val y: Float, val n: Float, val p0: Float, val error: Float, val seguro: Boolean)
    private fun pierde(d: Float, n: Float) = 10 * n * log10(d)
    private fun lejos(ax: Float, ay: Float, bx: Float, by: Float) = sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by) + 1f)      // un metro de diferencia de altura

    /** Junta lo medido en cuadros, para que donde se estuvo más rato no pese de más. */
    fun cuadros(v: List<Marca>, lado: Float = .8f): List<Marca> = v.groupBy { Math.floor((it.x / lado).toDouble()).toInt() to Math.floor((it.y / lado).toDouble()).toInt() * 64 + it.piso }.values.map { g -> Marca(g.map { it.x }.average().toFloat(), g.map { it.y }.average().toFloat(), g.map { it.dbm }.sorted()[g.size / 2], g[0].piso) }

    /** Dónde parece estar el módem según cómo baja la señal al caminar. Null si se ha caminado muy poco. */
    fun modem(todo: List<Marca>): Estimado? {
        val v = cuadros(todo); if (v.size < 8) return null
        val x0 = v.minOf { it.x }; val x1 = v.maxOf { it.x }; val y0 = v.minOf { it.y }; val y1 = v.maxOf { it.y }; if (hypot(x1 - x0, y1 - y0) < 4f) return null
        fun prueba(x: Float, y: Float, n: Float): Pair<Float, Float> { var s = 0f; for (m in v) s += m.dbm + pierde(lejos(x, y, m.x, m.y), n); val p0 = s / v.size; var e = 0f; for (m in v) { val d = m.dbm - (p0 - pierde(lejos(x, y, m.x, m.y), n)); e += minOf(d * d, 100f) }; return p0 to sqrt(e / v.size) + (if (p0 > -20) (p0 + 20) * .1f else 0f) + (if (p0 < -50) (-50 - p0) * .1f else 0f) }
        var mejor: Estimado? = null; val vistos = ArrayList<Triple<Float, Float, Float>>(); var paso = maxOf(.6f, maxOf(x1 - x0, y1 - y0) / 16); val orilla = 5f
        var x = x0 - orilla; while (x <= x1 + orilla) { var y = y0 - orilla; while (y <= y1 + orilla) { var b: Estimado? = null; for (n in floatArrayOf(2f, 2.6f, 3.2f, 3.8f)) { val (p, e) = prueba(x, y, n); if (b == null || e < b.error) b = Estimado(x, y, n, p, e, false) }; vistos += Triple(x, y, b!!.error); if (mejor == null || b.error < mejor!!.error) mejor = b; y += paso }; x += paso }
        repeat(5) { val c = mejor!!; paso /= 2; for (i in -1..1) for (j in -1..1) for (d in floatArrayOf(-.2f, 0f, .2f)) { val n = (c.n + d).coerceIn(1.8f, 4.2f); val (p, e) = prueba(c.x + i * paso, c.y + j * paso, n); if (e < mejor!!.error) mejor = Estimado(c.x + i * paso, c.y + j * paso, n, p, e, false) } }
        // Seguro solo si los lugares casi igual de buenos quedan juntos
        val c = mejor!!; val cerca = vistos.filter { it.third < c.error * 1.12f + .15f }; val riega = if (cerca.isEmpty()) 0f else sqrt(cerca.sumOf { ((it.first - c.x) * (it.first - c.x) + (it.second - c.y) * (it.second - c.y)).toDouble() } / cerca.size).toFloat()
        val rango = v.maxOf { it.dbm } - v.minOf { it.dbm }
        return Estimado(c.x, c.y, c.n, c.p0, c.error, riega < 2.8f && rango > 8 && c.error < 7f)
    }

    /** [gana]: cuántos dB sube la peor zona respecto a donde está ahora. */
    class Lugar(val x: Float, val y: Float, val peor: Float, val gana: Float)
    /** De los lugares por donde se caminó, el que deja mejor la zona peor sin descuidar el promedio. */
    fun mejorLugar(todo: List<Marca>, e: Estimado): Lugar? {
        val v = cuadros(todo, 1f); if (v.size < 6) return null
        fun nota(x: Float, y: Float): Pair<Float, Float> { val s = v.map { e.p0 - pierde(lejos(x, y, it.x, it.y), e.n) }.sorted(); val peor = s[s.size / 10]; return peor * .6f + s.average().toFloat() * .4f to peor }
        // Lo que ya sabemos de cada lugar corrige al modelo: si una pared tapa, ese cuadro mide menos de lo que debería
        val ahora = nota(e.x, e.y); val b = v.map { it to nota(it.x, it.y) }.maxBy { it.second.first }
        return Lugar(b.first.x, b.first.y, b.second.second, b.second.second - ahora.second)
    }
    /** La señal en un punto cualquiera, según lo medido alrededor. NaN si queda lejos de donde se caminó. */
    fun en(v: List<Marca>, x: Float, y: Float, alcance: Float = 2.2f): Float { var s = 0f; var w = 0f; var cerca = 99f; for (m in v) { val d = hypot(m.x - x, m.y - y); cerca = minOf(cerca, d); if (d < alcance * 1.6f) { val k = 1f / (d * d + .25f); s += m.dbm * k; w += k } }; return if (cerca > alcance || w == 0f) Float.NaN else s / w }
    fun giro(a: Float): Float { var x = a; while (x > PI) x -= (2 * PI).toFloat(); while (x < -PI) x += (2 * PI).toFloat(); return x }
    /** "a tu derecha", "atrás"... para un ángulo respecto a donde se mira. */
    fun lado(a: Float): String { val g = Math.toDegrees(giro(a).toDouble()).toInt(); val m = abs(g); return when { m < 18 -> "al frente"; m > 150 -> "atrás de ti"; else -> "$m° a tu ${if (g > 0) "derecha" else "izquierda"}" } }
}
