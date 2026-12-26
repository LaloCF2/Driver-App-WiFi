package com.lalocf.wifidriver.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** Una hora del día hecha edificio. [alto]: cuánto se usó; [vida]: cuántas ventanas prendidas; todo de 0 a 1. */
class Hora3D(val hora: Int, val alto: Float, val vida: Float, val color: Int, val corte: Boolean, val hay: Boolean)

/** Tu día como ciudad: cada edificio es una hora. */
class EscenaCiudad : Escena() {
    override val mallas: List<Malla> = Escena3D.piezasBase() + Formas.edificio()
    private val casa = mallas.size - 1
    override var giro = -.55f; override var alza = .62f; override val alzas = .15f..1.45f
    @Volatile private var horas: List<Hora3D> = emptyList(); @Volatile var ahora = -1; @Volatile var elegida = -1; @Volatile var trafico = 0f; @Volatile var zoom = 1f
    private val crece = FloatArray(24); private var reloj = 0f
    fun poner(v: List<Hora3D>, otra: Boolean) { if (otra) crece.fill(0f); horas = v }
    override fun acercar(f: Float) { zoom = (zoom * f).coerceIn(.7f, 2f) }
    override fun vuelta() { vGiro = 4f; suelto = 0f }
    override fun avanzar(dt: Float, quieto: Boolean): Boolean {
        reloj += dt; for (h in horas) { val espera = h.hora * .035f; if (reloj > espera) crece[h.hora] += (h.alto - crece[h.hora]) * (1 - exp(-dt * 3.4f)) }
        if (!tocando) { suelto += dt; giro += vGiro * dt; alza = (alza + vAlza * dt).coerceIn(alzas); val f = exp(-dt * 2.4f); vGiro *= f; vAlza *= f; if (!quieto && suelto > 3f) giro += dt * .07f }
        return true
    }
    private fun raiz() = Mat4().mover(0f, -26f, 0f).girarX(alza).girarY(giro).escalar(zoom)
    /** De izquierda a derecha y de atrás hacia adelante, como se lee. */
    private fun x(h: Int) = (h % 6 - 2.5f) * PASO; private fun z(h: Int) = (h / 6 - 1.5f) * PASO
    private fun alto(h: Hora3D) = if (h.hay) 7f + 88f * crece[h.hora] else 2.2f
    override fun piezas(): List<Pieza> {
        val l = ArrayList<Pieza>(160); val r = raiz(); l += Pieza(Escena3D.CUADRO, r.girarX(-(PI / 2).toFloat()).mover(0f, 0f, -3f).escalar(185f), Acento.color, alfa = .13f, tipo = 2); l += Pieza(casa, r.mover(0f, -3f, 0f).escalar(PASO * 6.3f, 2.4f, PASO * 4.4f), 0x141917, 0f, .7f)
        for (h in horas) { val a = alto(h); val e = h.hora == elegida; val m = r.mover(x(h.hora), 0f, z(h.hora)); val an = PASO * (if (e) .70f else .62f)
            if (h.hay) l += Pieza(casa, m.escalar(an, a, an), if (e) aclara(h.color) else h.color, (.12f + .88f * h.vida).coerceIn(0f, 1f), .5f, (a / 6.5f).coerceAtLeast(1f), 1f, 6) else l += Pieza(casa, m.escalar(an, a, an), 0x232A27, 0f, .7f)
            if (h.corte) { val s = .5f + .5f * sin(reloj * 5f + h.hora); l += Pieza(Escena3D.BOLA, m.mover(0f, a + 3f, 0f).escalar(1.8f), Escena3D.ROJO, 0f, .3f, luz = .6f + 1.6f * s); val q = m.mover(0f, a + 3f, 0f); l += Pieza(Escena3D.CUADRO, Mat4().mover(q.a[12], q.a[13], q.a[14] + 4f).escalar(16f), Escena3D.ROJO, alfa = .3f + .5f * s, tipo = 2) }
            if (h.hora == ahora || e) l += Pieza(Escena3D.CUADRO, r.mover(x(h.hora), .4f, z(h.hora)).girarX(-(PI / 2).toFloat()).escalar(PASO * .95f), if (e) 0xFFFFFF else Acento.color, alfa = (if (e) .42f else .5f + .3f * sin(reloj * 2.6f)), tipo = 2) }
        // Los coches son tus datos: hay más mientras más se esté bajando
        val n = 5 + (trafico * 16).toInt(); for (k in 0 until n) { val v = .10f + .05f * (k % 3); val t = ((reloj * v + k * .377f) % 1f) * 2 - 1; val ida = k % 2 == 0; val calle = (k % 5 - 2); val m = if (k % 3 == 0) r.mover((calle.coerceIn(-2, 2) + (if (ida) .06f else -.06f)) * PASO, .8f, t * PASO * 2.1f * (if (ida) 1 else -1)) else r.mover(t * PASO * 3f * (if (ida) 1 else -1), .8f, ((k % 3 - 1) + (if (ida) .06f else -.06f)) * PASO)
            val c = if (ida) 0xFFE2A8 else 0xFF6B5E; l += Pieza(Escena3D.BOLA, m.escalar(.9f), c, 0f, .3f, luz = 1.6f); l += Pieza(Escena3D.CUADRO, Mat4().mover(m.a[12], m.a[13], m.a[14] + 2f).escalar(6.5f), c, alfa = .55f * (1 - abs(t) * .6f), tipo = 2) }
        return l
    }
    private fun aclara(c: Int): Int { var r = 0; for (s in intArrayOf(16, 8, 0)) { val v = c shr s and 255; r = r or ((v + (255 - v) * 2 / 5) shl s) }; return r }
    fun nombre(h: Int) = "${if (h % 12 == 0) 12 else h % 12} ${if (h < 12) "am" else "pm"}"
    override fun rotulos(): List<Rotulo> { val r = raiz(); val mas = horas.filter { it.hay }.maxByOrNull { it.alto }?.hora
        return horas.filter { it.hora == elegida || it.hora == ahora || elegida < 0 && it.hora == mas || it.hora % 6 == 0 }.map { h -> val m = r.mover(x(h.hora), alto(h) + 9f, z(h.hora)); Rotulo(m.a[12], m.a[13], m.a[14], if (h.hora == ahora) "Ahora" else nombre(h.hora), if (h.hora == elegida) 0xFFFFFF else if (h.hora == ahora) Acento.color else 0xB9C4BE, "${h.hora}") } }
    /** Dónde queda cada edificio, para saber cuál se tocó. */
    fun centros(): List<Rotulo> { val r = raiz(); return horas.map { h -> val m = r.mover(x(h.hora), alto(h) * .5f, z(h.hora)); Rotulo(m.a[12], m.a[13], m.a[14], "", 0, "${h.hora}") } }
    private companion object { const val PASO = 37f }
}
