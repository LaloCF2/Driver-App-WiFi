package com.lalocf.wifidriver.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Algo que se ve en el radar. [cerca]: de 0 (junto a ti) a 1 (en la orilla). [va]: más de 0 si se acerca. [medido]: la
 * distancia salió de su señal y no de adorno. [hacia]: radianes, si ya se midió de qué lado está.
 */
class Eco3D(val id: String, val nombre: String, val clase: Clase, val cerca: Float, val va: Float = 0f, val medido: Boolean = false, val hacia: Float? = null) {
    enum class Clase { ROUTER, MIO, NUEVO, OTRO, RED, AZUL, COLADO }
    companion object { /** De metros a su lugar en el radar. */ fun lugar(m: Float) = (kotlin.math.ln(1 + m) / kotlin.math.ln(41f)).coerceIn(0f, 1f) }
}

/** El adaptador en medio y, alrededor, los equipos de la red y las redes vecinas. */
class EscenaRadar : Escena() {
    override val mallas: List<Malla> = Escena3D.piezasBase() + listOf(Formas.aro(1f, .009f), Formas.torno(listOf(.01f to 0f, .92f to 0f, 1f to .1f, .92f to .24f, .01f to .24f), 28), Formas.arco(9f, 1.6f, 40f, 140f), Formas.arco(16f, 1.6f, 40f, 140f), Formas.arco(23f, 1.6f, 40f, 140f), Formas.torno(listOf(.01f to 1f, .5f to -.5f, .3f to -.62f, .01f to -.62f), 24))
    private val aro = mallas.size - 6; private val ficha = mallas.size - 5; private val arco = mallas.size - 4; private val punta = mallas.size - 1
    /** Con el giroscopio, el radar gira contigo: lo de arriba es lo que tienes enfrente. */
    @Volatile var seguir = false; @Volatile var rumbo = 0f; @Volatile var acostado = .6f; @Volatile var zoom = 1f
    /** La señal medida hacia cada lado, en dBm, y hacia dónde está el internet (radianes). */
    @Volatile var lados: FloatArray? = null; @Volatile var internet: Float? = null; @Volatile var seguro = 0f; @Volatile var gusto: Gusto? = null; @Volatile var modelo = ModeloModem.ROUTER
    private var haz = 0f; private var hazG = 0f; private val barras = FloatArray(24)
    private val modem = Escena3D(Estado3D().apply { soloModem = true; conectado = true; ondas = AdaptadorOndas.EN_LINEA; antenas = true; baja = .4f })
    override fun acercar(f: Float) { zoom = (zoom * f).coerceIn(.7f, 2.4f) }
    private fun dif(a: Float, b: Float): Float { var x = (a - b) % (2 * PI).toFloat(); if (x > PI) x -= (2 * PI).toFloat(); if (x < -PI) x += (2 * PI).toFloat(); return x }
    override var giro = .5f; override var alza = .62f; override val alzas = .12f..1.35f
    private val mini = Escena3D(Estado3D().apply { conectado = true; antenas = true; ondas = AdaptadorOndas.EN_LINEA })
    private var reloj = 0f; private var fase = 0f
    private class Vivo(var e: Eco3D, var entra: Float = 0f, var r: Float = 0f, var va: Boolean = false, var g: Float = Float.NaN) { val rastro = ArrayDeque<Float>(); var t = 0f; var paso = 0f }
    private val vivos = LinkedHashMap<String, Vivo>()
    @Volatile private var pedido: List<Eco3D>? = null; @Volatile var elegido: String? = null
    fun poner(l: List<Eco3D>) { pedido = l }
    override fun vuelta() { vGiro = 5f; suelto = 0f }

    override fun avanzar(dt: Float, quieto: Boolean): Boolean {
        pedido?.let { l -> pedido = null; val ids = l.map { it.id }.toSet(); l.forEach { e -> vivos[e.id]?.let { it.e = e; it.va = false } ?: vivos.put(e.id, Vivo(e, r = e.cerca)) }; vivos.values.forEach { if (it.e.id !in ids) it.va = true } }
        mini.avanzar(dt, quieto); modem.estado.modelo = modelo; modem.estado.gusto = gusto; modem.avanzar(dt, quieto); val q = 1 - exp(-dt * 5f); internet?.let { if (haz < .02f) hazG = it; hazG += dif(it, hazG) * q }; haz += ((if (internet != null) .35f + .65f * seguro else 0f) - haz) * q
        val v = lados; if (v != null) { val b = v.filter { !it.isNaN() }; val lo = (b.minOrNull() ?: -80f) - 1.5f; val hi = maxOf(b.maxOrNull() ?: -50f, lo + 6f); for (i in 0 until minOf(24, v.size)) barras[i] += ((if (v[i].isNaN()) 0f else .12f + .88f * (v[i] - lo) / (hi - lo)) - barras[i]) * q } else for (i in barras.indices) barras[i] *= 1 - q
        if (!quieto) { reloj += dt; fase += dt * .16f }
        val f = 1 - exp(-dt * 4f); val i = vivos.values.iterator(); while (i.hasNext()) { val v = i.next(); v.entra += ((if (v.va) 0f else 1f) - v.entra) * (if (quieto) 1f else f); v.r += (v.e.cerca - v.r) * (if (quieto) 1f else 1 - exp(-dt * 1.6f)); v.paso += (v.e.va.coerceIn(-1.5f, 1.5f) - v.paso) * f; v.t += dt; if (v.t > .35f) { v.t = 0f; v.rastro.addLast(v.r); while (v.rastro.size > 14) v.rastro.removeFirst() }; if (v.va && v.entra < .02f) i.remove() }
        if (!tocando) { suelto += dt; giro += vGiro * dt; alza = (alza + vAlza * dt).coerceIn(alzas); val k = exp(-dt * 2.4f); vGiro *= k; vAlza *= k; if (seguir) { if (suelto > 1.2f) { giro += dif(rumbo, giro) * (1 - exp(-dt * 9f)); alza += (.22f + acostado * 1.05f - alza) * (1 - exp(-dt * 4f)) } } else if (!quieto && suelto > 1.2f) giro += dt * .10f * ((suelto - 1.2f) / 2f).coerceAtMost(1f) }
        return true
    }
    private fun raiz() = Mat4().mover(0f, -26f, 0f).girarX(alza).girarY(giro).escalar(zoom)
    private fun angulo(id: String): Float { var h = -2128831035; for (c in id) h = (h xor c.code) * 16777619; return ((h ushr 8) % 3600) / 3600f * 2 * PI.toFloat() }
    /** Los que caen juntos se separan un poco. */
    private fun lugares(): List<Pair<Vivo, Float>> { val v = vivos.values.map { it to angulo(it.e.id) }.sortedBy { it.second }; val n = v.size; if (n < 2) return v; val paso = (2 * PI / n).toFloat(); return v.mapIndexed { i, (a, g) -> val libre = g * .35f + i * paso * .65f; val meta = a.e.hacia?.let { it - (PI / 2).toFloat() } ?: libre; a.g = if (a.g.isNaN()) meta else a.g + dif(meta, a.g) * .06f; a to a.g } }
    private fun color(c: Eco3D.Clase) = when (c) { Eco3D.Clase.ROUTER -> 0x6FB7FF; Eco3D.Clase.MIO -> Acento.color; Eco3D.Clase.NUEVO -> 0xF5B83D; Eco3D.Clase.OTRO -> 0xC2CBC5; Eco3D.Clase.RED -> 0x7C8A82; Eco3D.Clase.AZUL -> 0x5B8CFF; Eco3D.Clase.COLADO -> 0xFF5D52 }
    private fun radio(v: Vivo) = if (v.e.clase == Eco3D.Clase.RED) 118f + 18f * v.r else 44f + 62f * v.r
    private fun altura(v: Vivo, g: Float) = if (v.e.clase == Eco3D.Clase.RED) 34f + sin(reloj * 1.1f + g * 3) * 4f else 0f

    override fun piezas(): List<Pieza> {
        val l = ArrayList<Pieza>(120); val r = raiz(); val piso = r.girarX(-(PI / 2).toFloat())
        l += Pieza(Escena3D.CUADRO, piso.escalar(138f, 138f, 1f), Acento.color, alfa = .16f, tipo = 2); l += Pieza(Escena3D.CUADRO, piso.escalar(134f, 134f, 1f), Acento.color, alfa = .9f, tipo = 4, fase = fase)
        for (m in floatArrayOf(2f, 8f, 25f, 0f)) { val k = if (m == 0f) 133f else 44f + 62f * Eco3D.lugar(m); l += Pieza(aro, r.escalar(k, 60f, k), 0x3A4740, 0f, .6f, luz = if (m == 0f) .5f else .32f) }
        l += mini.miniatura(r.mover(0f, 27f, 0f).escalar(.36f))
        // Alrededor del centro, qué tanto llega de cada lado
        for (i in barras.indices) if (barras[i] > .03f) { val t = (2 * PI * i / barras.size).toFloat(); val h = 3f + 17f * barras[i]; val c = if (barras[i] > .75f) Acento.color else if (barras[i] > .4f) 0xF5B83D else 0xFF7A6B; l += Pieza(Escena3D.CUBO, r.mover(sin(t) * 33f, h / 2, -cos(t) * 33f).girarY(-t).escalar(6.4f, h, 3.2f), c, 0f, .4f, luz = .25f + .5f * barras[i]) }
        if (haz > .02f) {
            val d = r.girarY(-hazG); for (k in 0..6) { val t = (k / 7f + reloj * .22f) % 1f; l += Pieza(punta, d.mover(0f, 9f, -46f - 74f * t).girarX(-(PI / 2).toFloat()).escalar(5.5f * haz, 8f * haz, 2.2f), Acento.color, 0f, .3f, luz = .5f + 1.3f * sin(t * 3.1416f)) }
            l += Pieza(Escena3D.CUADRO, d.mover(0f, 1f, -84f).girarX(-(PI / 2).toFloat()).escalar(26f, 74f, 1f), Acento.color, alfa = .30f * haz, tipo = 2); l += modem.miniaturaModem(d.mover(0f, 30f + sin(reloj * 1.2f) * 1.5f, -132f).girarY(hazG - giro + sin(reloj * .5f) * .4f).escalar(.40f * haz)); l += Pieza(Escena3D.CUADRO, d.mover(0f, 30f, -136f).girarY(hazG - giro).escalar(46f), Acento.color, alfa = .35f * haz, tipo = 2)
        }
        for ((v, g) in lugares()) {
            val q = radio(v); val x = cos(g) * q; val z = sin(g) * q; val c = color(v.e.clase); val e = v.entra; val pasa = barrido(g); val toca = if (elegido == v.e.id) 1f else 0f
            if (v.e.clase == Eco3D.Clase.RED) {
                val h = altura(v, g); val m = r.mover(x, h, z).girarY(-giro).girarX(-alza * .7f).escalar(e * (.62f + .1f * toca)); val fuerza = 1 - v.r
                for (k in 0..2) { val si = fuerza > k * .3f; l += Pieza(arco + k, m, if (si) 0xA3B5AA else 0x2C332F, 0f, .4f, luz = (if (si) .12f else 0f) + pasa * .5f) }
                l += Pieza(Escena3D.BOLA, m.escalar(3f), 0xA3B5AA, 0f, .4f, luz = .1f + pasa * .5f)
            } else {
                val t = (if (v.e.clase == Eco3D.Clase.ROUTER) 9.5f else 7f) * e * (1 + .25f * toca); l += Pieza(ficha, r.mover(x, 0f, z).escalar(t, t, t), 0x1C211E, .2f, .4f, luz = .05f); l += Pieza(Escena3D.BOLA, r.mover(x, t * (1.15f + .10f * sin(reloj * 1.7f + g * 5)), z).escalar(t * .66f), c, .1f, .28f, luz = .16f + pasa * .9f + toca * .4f)
                val ojo = if (v.e.clase == Eco3D.Clase.COLADO) .35f + .35f * sin(reloj * 5f) else 0f
                l += Pieza(Escena3D.CUADRO, r.mover(x, .6f, z).girarX(-(PI / 2).toFloat()).escalar(17f * e + 7 * pasa + 16f * ojo), c, alfa = (.30f + .5f * pasa + .3f * toca + ojo) * e, tipo = 2)
                // Por dónde venía y para dónde va
                if (v.e.medido) v.rastro.forEachIndexed { i, rr -> val d = kotlin.math.abs(rr - v.r); if (d > .015f) { val w = 44f + 62f * rr; l += Pieza(Escena3D.BOLA, r.mover(cos(g) * w, 1.5f, sin(g) * w).escalar(1.2f + .12f * i), c, 0f, .4f, luz = .1f + .05f * i) } }
                val p = kotlin.math.abs(v.paso); if (p > .25f) for (k in 0..2) { val t = (reloj * .9f + k / 3f) % 1f; val s = if (v.paso > 0) -1f else 1f; val w = q + s * (12f + 22f * t); l += Pieza(punta, r.girarY(-g - (PI / 2).toFloat()).mover(0f, 5f, -w).girarX(if (v.paso > 0) (PI / 2).toFloat() else -(PI / 2).toFloat()).escalar(3.6f * e, 5f * e, 1.8f), c, 0f, .3f, luz = (p * .9f).coerceAtMost(1f) * sin(t * 3.1416f)) }
            }
        }
        return l
    }
    private companion object { val ANILLOS = floatArrayOf(2f, 8f, 25f) }
    /** Se enciende cuando el barrido le pasa por encima y se apaga despacio. */
    private fun barrido(g: Float): Float { val a = (-g / (2 * PI.toFloat()) + fase) % 1f; val x = ((a % 1f) + 1f) % 1f; return if (x > .5f) ((x - .5f) * 2).let { it * it * it * it } else 0f }
    override fun rotulos(): List<Rotulo> { val r = raiz(); val yo = if (haz > .3f) listOf(r.girarY(-hazG).mover(0f, 58f, -132f).let { Rotulo(it.a[12], it.a[13], it.a[14], "Tu internet", Acento.color, "internet", haz) }) else emptyList(); val metros = ANILLOS.map { m -> val k = 44f + 62f * Eco3D.lugar(m); r.girarY(-giro).mover(0f, 1f, k).let { Rotulo(it.a[12], it.a[13], it.a[14], "${m.toInt()} m", 0x7C8A82, "m$m", .7f) } }; return yo + metros + lugares().map { (v, g) -> val q = radio(v); val red = v.e.clase == Eco3D.Clase.RED; val t = if (v.e.clase == Eco3D.Clase.ROUTER) 9.5f else 7f
        // Arriba de cada cosa tal como se ve, no arriba en la escena: así el nombre no la tapa al inclinar el radar
        val m = r.mover(cos(g) * q, if (red) altura(v, g) else t * 1.2f, sin(g) * q).girarY(-giro).girarX(-alza * (if (red) .7f else 1f)).mover(0f, if (red) 19f else t * .66f + 4f, 0f); Rotulo(m.a[12], m.a[13], m.a[14], v.e.nombre, if (red) 0xA3AFA6 else 0xEDF3EE, v.e.id, v.entra) } }
}
