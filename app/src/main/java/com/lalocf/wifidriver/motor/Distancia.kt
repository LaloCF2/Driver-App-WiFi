package com.lalocf.wifidriver.motor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/* De decibeles a metros. Sin nada de Android, para poder probarlo en la computadora. */

/** [a1]: con cuántos dBm llega algo a un metro. [cada]: cuánto baja cada vez que se aleja diez veces más. */
class Caida(val a1: Float, val cada: Float) { fun metros(dbm: Float) = 10f.pow((a1 - dbm) / cada).coerceIn(.15f, 80f) }

/** Una distancia y qué tanto se le puede creer: [duda] es el margen en «décimas de diez veces», así 0.2 es más o menos la mitad o el doble. */
class Medida(val metros: Float, val duda: Float) { val de get() = metros * 10f.pow(-duda); val a get() = metros * 10f.pow(duda) }

object Distancia {
    val WIFI = Caida(-38f, 27f); val AZUL = Caida(-59f, 24f)
    /** Sin calibrar, el puro modelo del aparato mueve varios dB; calibrado queda lo que cambian el cuerpo y las paredes. */
    fun duda(r: Caida, calibrado: Boolean, hace: Long) = (if (calibrado) 3.8f else 6.5f) / r.cada + (hace / 1000f * .012f).coerceAtMost(.25f)
    /** Junta lo que oyó cada antena. Pesa más la que tiene menos duda. */
    fun juntar(v: List<Medida>): Medida? { if (v.isEmpty()) return null; var s = 0f; var w = 0f; for (m in v) { val k = 1 / (m.duda * m.duda); s += log10(m.metros) * k; w += k }
        val x = s / w; val riega = if (v.size < 2) 0f else sqrt(v.sumOf { val d = log10(it.metros) - x; (d * d / (it.duda * it.duda)).toDouble() }.toFloat() / w)       // si no se ponen de acuerdo, la duda crece
        return Medida(10f.pow(x), maxOf(sqrt(1 / w), riega)) }

    /** Con lo medido a un metro y, si se quiso, a otra distancia, saca la regla de esa casa. */
    fun calibrar(uno: Float, metros: Float?, otro: Float?, base: Caida): Caida = if (metros == null || otro == null || metros < 2f) Caida(uno, base.cada) else Caida(uno, ((uno - otro) / log10(metros)).coerceIn(16f, 45f))
    /** El valor de en medio de muchas lecturas, y si salieron parejas. */
    fun centro(v: List<Float>): Pair<Float, Float>? { if (v.size < 6) return null; val s = v.sorted(); val m = s[s.size / 2]; return m to s.map { abs(it - m) }.sorted()[s.size / 2] * 1.48f }

    /** Dónde está algo visto desde dos lugares: [r] metros desde mí y [g] radianes respecto a la línea que va hacia el otro aparato. [duda] de [g], en radianes. */
    class Punto(val r: Float, val g: Float, val duda: Float)
    /** [base]: metros entre los dos aparatos. Las distancias casi nunca cuadran exactas: se busca el punto que menos las contradice. */
    fun dos(base: Float, mia: Medida, suya: Medida): Punto {
        fun mal(r: Float, g: Float): Float { val d = sqrt((r * r + base * base - 2 * r * base * cos(g)).coerceAtLeast(.02f)); val a = (log10(r) - log10(mia.metros)) / mia.duda; val b = (log10(d) - log10(suya.metros)) / suya.duda; return a * a + b * b }
        var mejor = Float.MAX_VALUE; var br = mia.metros; var bg = 0f; val N = 36; val peso = FloatArray(N + 1)
        for (j in 0..N) { val g = (PI * j / N).toFloat(); var m = Float.MAX_VALUE; for (i in -14..14) { val r = mia.metros * 10f.pow(mia.duda * i / 6f); val e = mal(r, g); if (e < m) m = e; if (e < mejor) { mejor = e; br = r; bg = g } }; peso[j] = m }
        var w = 0.0; var s = 0.0; var c = 0.0; for (j in 0..N) { val k = Math.exp(-(peso[j] - mejor) / 2.0); val g = PI * j / N; w += k; s += k * g; c += k * g * g }; val med = s / w
        return Punto(br, (bg * .4f + med.toFloat() * .6f), sqrt((c / w - med * med).coerceAtLeast(.0)).toFloat())
    }
}

/** Sigue una distancia en el tiempo: una lectura rara no la mueve, varias seguidas sí. Nadie camina más rápido que unos metros por segundo. */
class Seguidor {
    private var x = Float.NaN; private var p = 1f; private var t = 0L; private var racha = 0
    val metros: Float? get() = if (x.isNaN()) null else 10f.pow(x)
    /** El margen de lo que se muestra. [fija]: lo que no se quita por más que se mida. */
    fun medida(fija: Float) = metros?.let { Medida(it, sqrt(p + fija * fija)) }
    fun mas(m: Medida, ms: Long) {
        val z = log10(m.metros); if (x.isNaN() || ms - t > 20_000) { x = z; p = m.duda * m.duda; t = ms; racha = 0; return }
        val dt = ((ms - t) / 1000f).coerceIn(.05f, 10f); t = ms; p += (.035f + .05f / (10f.pow(x) + 1f)) * dt * .5f      // de cerca, un paso cambia mucho más la distancia
        val r = m.duda * m.duda * 3.2f; val d = z - x; val lejos = abs(d) > 2.2f * sqrt(p + r); racha = if (lejos) racha + 1 else 0
        val k = p / (p + r) * (if (lejos && racha < 3) .25f else 1f); x += d * k; p *= 1 - k
    }
    fun olvida() { x = Float.NaN; racha = 0 }
}
