package com.lalocf.wifidriver.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Un cuadro de piso ya medido. Metros: [x] a la derecha y [y] hacia el frente de como se empezó. */
class Loseta(val x: Float, val y: Float, val lado: Float, val dbm: Float, val piso: Int = 0)
class Clavo(val id: String, val nombre: String, val x: Float, val y: Float, val clase: Clase, val piso: Int = 0) { enum class Clase { MODEM, MEJOR, LUGAR } }

/** La casa en chiquito: el piso pintado según la señal, el camino, el módem y dónde convendría ponerlo. */
class EscenaMapa : Escena() {
    override val mallas: List<Malla> = Escena3D.piezasBase() + listOf(Formas.torno(listOf(.01f to 1f, .5f to -.5f, .3f to -.62f, .01f to -.62f), 24), Formas.aro(1f, .06f), Formas.torno(listOf(.01f to 0f, 1f to 0f, 1f to 1f, .01f to 1f), 24))
    private val punta = mallas.size - 3; private val aro = mallas.size - 2; private val poste = mallas.size - 1
    override var giro = 0f; override var alza = .8f; override val alzas = .12f..1.5f
    /** Con el giroscopio el mapa gira contigo. */
    @Volatile var seguir = true; @Volatile var rumbo = 0f; @Volatile var acostado = .6f; @Volatile var yoX = 0f; @Volatile var yoY = 0f; @Volatile var modelo = ModeloModem.ROUTER; @Volatile var gusto: Gusto? = null; @Volatile var zoom = 1f
    /** El piso donde estás y cuántos hay. Los demás se ven como fantasmas arriba o abajo. */
    @Volatile var piso = 0; private var pisoVisto = 0f
    @Volatile private var suelo: List<Loseta> = emptyList(); @Volatile private var clavos: List<Clavo> = emptyList(); @Volatile private var camino: List<FloatArray> = emptyList()
    private var reloj = 0f; private var cx = 0f; private var cy = 0f; private var tam = 6f; private val sube = HashMap<Long, Float>(); private var ux = 0f; private var uy = 0f; private var gy = 0f
    private val mini = Escena3D(Estado3D().apply { soloModem = true; conectado = true; ondas = AdaptadorOndas.EN_LINEA; antenas = true; baja = .4f })
    fun poner(p: List<Loseta>, c: List<Clavo>, k: List<FloatArray>) { suelo = p; clavos = c; camino = k }
    override fun acercar(f: Float) { zoom = (zoom * f).coerceIn(.5f, 3f) }
    override fun vuelta() { vGiro = 5f; suelto = 0f }

    override fun avanzar(dt: Float, quieto: Boolean): Boolean {
        reloj += dt; mini.estado.modelo = modelo; mini.estado.gusto = gusto; mini.avanzar(dt, quieto); val f = 1 - exp(-dt * 7f); val g = 1 - exp(-dt * 3f)
        val xs = suelo.map { it.x } + clavos.map { it.x } + yoX; val ys = suelo.map { it.y } + clavos.map { it.y } + yoY; val w = maxOf(xs.max() - xs.min(), ys.max() - ys.min(), 4f) + 1.5f
        tam += (w - tam) * g; cx += ((xs.max() + xs.min()) / 2 - cx) * g; cy += ((ys.max() + ys.min()) / 2 - cy) * g; ux += (yoX - ux) * f; uy += (yoY - uy) * f; gy += dif(rumbo, gy) * f; pisoVisto += (piso - pisoVisto) * g
        if (!tocando) {
            suelto += dt; giro += vGiro * dt; alza = (alza + vAlza * dt).coerceIn(alzas); val k = exp(-dt * 2.4f); vGiro *= k; vAlza *= k
            if (seguir && suelto > 1.4f) { giro += dif(rumbo, giro) * f; alza += (.35f + acostado * .95f - alza) * g } else if (!seguir && !quieto && suelto > 2.5f) giro += dt * .09f
        }
        for (p in suelo) { val k = clave(p); val a = sube[k] ?: 0f; if (a < 1f) sube[k] = if (quieto) 1f else a + (1f - a) * (1 - exp(-dt * 5f)) }
        return true
    }
    private fun dif(a: Float, b: Float): Float { var x = (a - b) % (2 * PI).toFloat(); if (x > PI) x -= (2 * PI).toFloat(); if (x < -PI) x += (2 * PI).toFloat(); return x }
    private fun alza(p: Int) = (p - pisoVisto) * 74f * zoom.coerceAtMost(1.3f)
    private fun clave(p: Loseta) = (p.piso.toLong() shl 58) xor (Math.round(p.x * 10).toLong() shl 32) xor (Math.round(p.y * 10).toLong() and 0xffffffffL)
    private fun k() = 205f / tam * zoom
    private fun raiz() = Mat4().mover(0f, -18f, 0f).girarX(alza).girarY(giro)
    /** De metros a la escena. */
    private fun lugar(x: Float, y: Float) = floatArrayOf((x - cx) * k(), -(y - cy) * k())
    /** De verde a rojo, igual que en el resto de la app. */
    private fun tinte(d: Float): Int { val t = ((d + 82) / 32f).coerceIn(0f, 1f); return if (t < .5f) mezcla(0xFF6B5E, 0xF5B83D, t * 2) else mezcla(0xF5B83D, 0x39D353, t * 2 - 1) }
    private fun mezcla(a: Int, b: Int, q: Float): Int { var r = 0; for (s in intArrayOf(16, 8, 0)) r = r or (((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * q).toInt() shl s); return r }
    private fun alto(d: Float) = 3f + ((d + 88) / 45f).coerceIn(0f, 1f) * 20f

    override fun piezas(): List<Pieza> {
        val l = ArrayList<Pieza>(420); val r = raiz(); val s = k(); val base = r.girarX(-(PI / 2).toFloat())
        l += Pieza(Escena3D.CUADRO, base.mover(0f, 0f, -2f).escalar(150f * zoom.coerceAtMost(1.4f)), Acento.color, alfa = .13f, tipo = 2)
        for (p in suelo) { val (x, z) = lugar(p.x, p.y).let { it[0] to it[1] }; val a = sube[clave(p)] ?: 0f; val aqui = p.piso == piso; val h = (if (aqui) alto(p.dbm) else 3.5f) * a; val c = tinte(p.dbm); val lado = p.lado * s * .93f; val ola = .10f + .10f * sin(reloj * 1.6f - (x + z) * .03f); l += Pieza(Escena3D.CUBO, r.mover(x, h / 2 - 2f + alza(p.piso), z).escalar(lado * (.6f + .4f * a) * (if (aqui) 1f else .82f), h, lado * (.6f + .4f * a) * (if (aqui) 1f else .82f)), c, 0f, .55f, luz = if (aqui) .16f + ola else .02f, fantasma = if (aqui) 0f else .55f) }
        camino.takeLast(90).forEachIndexed { i, q -> val (x, z) = lugar(q[0], q[1]).let { it[0] to it[1] }; if (i % 2 == 0) l += Pieza(Escena3D.BOLA, r.mover(x, 25f, z).escalar(1.1f), 0xDDE7E0, 0f, .4f, luz = .35f, alfa = 1f) }
        for (c in clavos) { val (x, z) = lugar(c.x, c.y).let { it[0] to it[1] }; val r = raiz().mover(0f, alza(c.piso), 0f)
            when (c.clase) {
                Clavo.Clase.MODEM -> { l += mini.miniaturaModem(r.mover(x, 44f + sin(reloj * 1.3f) * 1.5f, z).girarY(-giro + sin(reloj * .5f) * .5f).escalar(.34f)); l += Pieza(poste, r.mover(x, 0f, z).escalar(.7f, 26f, .7f), 0xC9D1CC, 0f, .4f, luz = .2f); for (q in 0..2) { val t = (reloj * .35f + q / 3f) % 1f; l += Pieza(Escena3D.CUADRO, r.mover(x, 27f, z).girarX(-(PI / 2).toFloat()).escalar(14f + 62f * t), Acento.otro, alfa = .30f * (1 - t), tipo = 2) } }
                Clavo.Clase.MEJOR -> { val b = 1f + .12f * sin(reloj * 3f); l += Pieza(poste, r.mover(x, 0f, z).escalar(1.6f, 70f, 1.6f), Acento.color, 0f, .3f, luz = 1.2f); l += Pieza(punta, r.mover(x, 64f + 4f * sin(reloj * 3f), z).girarX(PI.toFloat()).escalar(9f * b), Acento.color, 0f, .3f, luz = .9f); for (q in 0..1) { val t = (reloj * .6f + q / 2f) % 1f; l += Pieza(aro, r.mover(x, 27f, z).escalar(8f + 22f * t), Acento.color, 0f, .4f, luz = 1.4f * (1 - t)) } }
                Clavo.Clase.LUGAR -> { l += Pieza(poste, r.mover(x, 0f, z).escalar(.8f, 40f, .8f), 0xDDE7E0, 0f, .4f, luz = .3f); l += Pieza(Escena3D.BOLA, r.mover(x, 42f, z).escalar(5f), 0xF5B83D, 0f, .3f, luz = .5f) }
            } }
        // Tú: la flecha apunta a donde miras
        val (x, z) = lugar(ux, uy).let { it[0] to it[1] }; val y = r.mover(x, 32f + sin(reloj * 2.4f) * 1.2f, z).girarY(-gy); l += Pieza(punta, y.girarX(-(PI / 2).toFloat()).escalar(9f, 11f, 5f), 0xFFFFFF, 0f, .25f, luz = .55f); l += Pieza(Escena3D.CUADRO, r.mover(x, 26.5f, z).girarX(-(PI / 2).toFloat()).escalar(20f), 0xFFFFFF, alfa = .35f + .15f * sin(reloj * 2.4f), tipo = 2)
        return l
    }
    override fun rotulos(): List<Rotulo> { val r = raiz(); return clavos.map { c -> val (x, z) = lugar(c.x, c.y).let { it[0] to it[1] }; val m = r.mover(x, when (c.clase) { Clavo.Clase.MODEM -> 64f; Clavo.Clase.MEJOR -> 82f; else -> 52f } + alza(c.piso), z); Rotulo(m.a[12], m.a[13], m.a[14], c.nombre, if (c.clase == Clavo.Clase.MEJOR) Acento.color else 0xEDF3EE, c.id) } }
}
