package com.lalocf.wifidriver.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Algo que se ve en el radar. [cerca]: de 0 (junto al adaptador) a 1 (en la orilla). */
class Eco3D(val id: String, val nombre: String, val clase: Clase, val cerca: Float) { enum class Clase { ROUTER, MIO, NUEVO, OTRO, RED } }

/** El adaptador en medio y, alrededor, los equipos de la red y las redes vecinas. */
class EscenaRadar : Escena() {
    override val mallas: List<Malla> = Escena3D.piezasBase() + listOf(Formas.aro(1f, .009f), Formas.torno(listOf(.01f to 0f, .92f to 0f, 1f to .1f, .92f to .24f, .01f to .24f), 28), Formas.arco(9f, 1.6f, 40f, 140f), Formas.arco(16f, 1.6f, 40f, 140f), Formas.arco(23f, 1.6f, 40f, 140f))
    private val aro = mallas.size - 5; private val ficha = mallas.size - 4; private val arco = mallas.size - 3
    override var giro = .5f; override var alza = .62f; override val alzas = .12f..1.35f
    private val mini = Escena3D(Estado3D().apply { conectado = true; antenas = true; ondas = AdaptadorOndas.EN_LINEA })
    private var reloj = 0f; private var fase = 0f
    private class Vivo(var e: Eco3D, var entra: Float = 0f, var r: Float = 0f, var va: Boolean = false)
    private val vivos = LinkedHashMap<String, Vivo>()
    @Volatile private var pedido: List<Eco3D>? = null; @Volatile var elegido: String? = null
    fun poner(l: List<Eco3D>) { pedido = l }
    override fun vuelta() { vGiro = 5f; suelto = 0f }

    override fun avanzar(dt: Float, quieto: Boolean): Boolean {
        pedido?.let { l -> pedido = null; val ids = l.map { it.id }.toSet(); l.forEach { e -> vivos[e.id]?.let { it.e = e; it.va = false } ?: vivos.put(e.id, Vivo(e, r = e.cerca)) }; vivos.values.forEach { if (it.e.id !in ids) it.va = true } }
        mini.avanzar(dt, quieto); if (!quieto) { reloj += dt; fase += dt * .16f }
        val f = 1 - exp(-dt * 4f); val i = vivos.values.iterator(); while (i.hasNext()) { val v = i.next(); v.entra += ((if (v.va) 0f else 1f) - v.entra) * (if (quieto) 1f else f); v.r += (v.e.cerca - v.r) * (if (quieto) 1f else f); if (v.va && v.entra < .02f) i.remove() }
        if (!tocando) { suelto += dt; giro += vGiro * dt; alza = (alza + vAlza * dt).coerceIn(alzas); val k = exp(-dt * 2.4f); vGiro *= k; vAlza *= k; if (!quieto && suelto > 1.2f) giro += dt * .10f * ((suelto - 1.2f) / 2f).coerceAtMost(1f) }
        return true
    }
    private fun raiz() = Mat4().mover(0f, -26f, 0f).girarX(alza).girarY(giro)
    private fun angulo(id: String): Float { var h = -2128831035; for (c in id) h = (h xor c.code) * 16777619; return ((h ushr 8) % 3600) / 3600f * 2 * PI.toFloat() }
    /** Los que caen juntos se separan un poco. */
    private fun lugares(): List<Pair<Vivo, Float>> { val v = vivos.values.map { it to angulo(it.e.id) }.sortedBy { it.second }; val n = v.size; if (n < 2) return v; val paso = (2 * PI / n).toFloat(); return v.mapIndexed { i, (a, g) -> a to g * .35f + i * paso * .65f } }
    private fun color(c: Eco3D.Clase) = when (c) { Eco3D.Clase.ROUTER -> 0x6FB7FF; Eco3D.Clase.MIO -> Acento.color; Eco3D.Clase.NUEVO -> 0xF5B83D; Eco3D.Clase.OTRO -> 0xC2CBC5; Eco3D.Clase.RED -> 0x7C8A82 }
    private fun radio(v: Vivo) = if (v.e.clase == Eco3D.Clase.RED) 118f + 18f * v.r else 44f + 62f * v.r
    private fun altura(v: Vivo, g: Float) = if (v.e.clase == Eco3D.Clase.RED) 34f + sin(reloj * 1.1f + g * 3) * 4f else 0f

    override fun piezas(): List<Pieza> {
        val l = ArrayList<Pieza>(120); val r = raiz(); val piso = r.girarX(-(PI / 2).toFloat())
        l += Pieza(Escena3D.CUADRO, piso.escalar(138f, 138f, 1f), Acento.color, alfa = .16f, tipo = 2); l += Pieza(Escena3D.CUADRO, piso.escalar(134f, 134f, 1f), Acento.color, alfa = .9f, tipo = 4, fase = fase)
        for (k in 1..3) l += Pieza(aro, r.escalar(44.5f * k, 60f, 44.5f * k), 0x3A4740, 0f, .6f, luz = .5f)
        l += mini.miniatura(r.mover(0f, 27f, 0f).escalar(.36f))
        for ((v, g) in lugares()) {
            val q = radio(v); val x = cos(g) * q; val z = sin(g) * q; val c = color(v.e.clase); val e = v.entra; val pasa = barrido(g); val toca = if (elegido == v.e.id) 1f else 0f
            if (v.e.clase == Eco3D.Clase.RED) {
                val h = altura(v, g); val m = r.mover(x, h, z).girarY(-giro).girarX(-alza * .7f).escalar(e * (.62f + .1f * toca)); val fuerza = 1 - v.r
                for (k in 0..2) { val si = fuerza > k * .3f; l += Pieza(arco + k, m, if (si) 0xA3B5AA else 0x2C332F, 0f, .4f, luz = (if (si) .12f else 0f) + pasa * .5f) }
                l += Pieza(Escena3D.BOLA, m.escalar(3f), 0xA3B5AA, 0f, .4f, luz = .1f + pasa * .5f)
            } else {
                val t = (if (v.e.clase == Eco3D.Clase.ROUTER) 9.5f else 7f) * e * (1 + .25f * toca); l += Pieza(ficha, r.mover(x, 0f, z).escalar(t, t, t), 0x1C211E, .2f, .4f, luz = .05f); l += Pieza(Escena3D.BOLA, r.mover(x, t * (1.15f + .10f * sin(reloj * 1.7f + g * 5)), z).escalar(t * .66f), c, .1f, .28f, luz = .16f + pasa * .9f + toca * .4f)
                l += Pieza(Escena3D.CUADRO, r.mover(x, .6f, z).girarX(-(PI / 2).toFloat()).escalar(17f * e + 7 * pasa), c, alfa = (.30f + .5f * pasa + .3f * toca) * e, tipo = 2)
            }
        }
        return l
    }
    /** Se enciende cuando el barrido le pasa por encima y se apaga despacio. */
    private fun barrido(g: Float): Float { val a = (-g / (2 * PI.toFloat()) + fase) % 1f; val x = ((a % 1f) + 1f) % 1f; return if (x > .5f) ((x - .5f) * 2).let { it * it * it * it } else 0f }
    override fun rotulos(): List<Rotulo> { val r = raiz(); return lugares().map { (v, g) -> val q = radio(v); val red = v.e.clase == Eco3D.Clase.RED; val t = if (v.e.clase == Eco3D.Clase.ROUTER) 9.5f else 7f
        // Arriba de cada cosa tal como se ve, no arriba en la escena: así el nombre no la tapa al inclinar el radar
        val m = r.mover(cos(g) * q, if (red) altura(v, g) else t * 1.2f, sin(g) * q).girarY(-giro).girarX(-alza * (if (red) .7f else 1f)).mover(0f, if (red) 19f else t * .66f + 4f, 0f); Rotulo(m.a[12], m.a[13], m.a[14], v.e.nombre, if (red) 0xA3AFA6 else 0xEDF3EE, v.e.id, v.entra) } }
}
