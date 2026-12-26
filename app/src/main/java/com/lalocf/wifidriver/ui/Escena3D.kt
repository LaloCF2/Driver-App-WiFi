package com.lalocf.wifidriver.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Los mismos dibujos de la pantalla de Conexión, en volumen. Este archivo no usa nada de Android:
 * arma las piezas y dice dónde va cada una; Vista3D las pinta. Las medidas son las del dibujo
 * plano (300 x 272), así de frente se ven del mismo tamaño y en el mismo lugar.
 */

/** Vértices de 8 números: posición, normal y dos coordenadas. */
class Malla(val v: FloatArray, val i: ShortArray)

/** Matriz de 4x4 por columnas, como la espera OpenGL. */
class Mat4(val a: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)) {
    operator fun times(o: Mat4): Mat4 { val r = FloatArray(16); for (c in 0..3) for (f in 0..3) { var s = 0f; for (k in 0..3) s += a[k * 4 + f] * o.a[c * 4 + k]; r[c * 4 + f] = s }; return Mat4(r) }
    fun mover(x: Float, y: Float, z: Float) = this * Mat4(floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, x, y, z, 1f))
    fun escalar(x: Float, y: Float = x, z: Float = x) = this * Mat4(floatArrayOf(x, 0f, 0f, 0f, 0f, y, 0f, 0f, 0f, 0f, z, 0f, 0f, 0f, 0f, 1f))
    fun girarX(g: Float): Mat4 { val c = cos(g); val s = sin(g); return this * Mat4(floatArrayOf(1f, 0f, 0f, 0f, 0f, c, s, 0f, 0f, -s, c, 0f, 0f, 0f, 0f, 1f)) }
    fun girarY(g: Float): Mat4 { val c = cos(g); val s = sin(g); return this * Mat4(floatArrayOf(c, 0f, -s, 0f, 0f, 1f, 0f, 0f, s, 0f, c, 0f, 0f, 0f, 0f, 1f)) }
    fun girarZ(g: Float): Mat4 { val c = cos(g); val s = sin(g); return this * Mat4(floatArrayOf(c, s, 0f, 0f, -s, c, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)) }
}

private class Taller {
    val v = ArrayList<Float>(); val i = ArrayList<Short>(); val n get() = v.size / 8
    fun p(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, s: Float = 0f, t: Float = 0f): Int { val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f); for (q in floatArrayOf(x, y, z, nx / l, ny / l, nz / l, s, t)) v.add(q); return n - 1 }
    fun tri(a: Int, b: Int, c: Int) { i.add(a.toShort()); i.add(b.toShort()); i.add(c.toShort()) }
    /** Une dos anillos seguidos de [k] puntos. */
    fun coser(a: Int, b: Int, k: Int, cerrado: Boolean = true) { for (j in 0 until if (cerrado) k else k - 1) { val q = (j + 1) % k; tri(a + j, a + q, b + j); tri(b + j, a + q, b + q) } }
    fun malla() = Malla(v.toFloatArray(), i.toShortArray())
}

object Formas {
    private const val G = (PI / 180).toFloat()

    /** Caja de esquinas redondas [r] y orillas suavizadas [b]. */
    fun caja(an: Float, al: Float, fo: Float, r: Float, b: Float): Malla {
        val t = Taller(); val e = 7; val k = (e + 1) * 4
        fun anillo(dentro: Float, z: Float, lado: Float, frente: Float): Int {
            val ini = t.n; val rr = (r - dentro).coerceAtLeast(.01f)
            for (c in 0..3) for (j in 0..e) {
                val g = (c * 90f + 90f * j / e) * G; val cx = (an / 2 - r) * (if (c == 0 || c == 3) 1 else -1); val cy = (al / 2 - r) * (if (c < 2) 1 else -1)
                t.p(cx + cos(g) * rr, cy + sin(g) * rr, z, cos(g) * lado, sin(g) * lado, frente)
            }
            return ini
        }
        val m = 5; var antes = -1
        for (s in 0..m) { val g = 90f * s / m * G; val a = anillo(b * (1 - sin(g)), -fo / 2 + b * (1 - cos(g)), sin(g), -cos(g)); if (antes >= 0) t.coser(antes, a, k); antes = a }
        for (s in 0..m) { val g = 90f * s / m * G; val a = anillo(b * (1 - cos(g)), fo / 2 - b * (1 - sin(g)), cos(g), sin(g)); t.coser(antes, a, k); antes = a }
        for (lado in intArrayOf(-1, 1)) { val c = t.p(0f, 0f, lado * fo / 2, 0f, 0f, lado.toFloat()); val a = anillo(b, lado * fo / 2, 0f, lado.toFloat()); for (j in 0 until k) if (lado > 0) t.tri(c, a + j, a + (j + 1) % k) else t.tri(c, a + (j + 1) % k, a + j) }
        return t.malla()
    }

    /** Perfil girado alrededor de Y: pares (radio, altura). */
    fun torno(perfil: List<Pair<Float, Float>>, k: Int = 28): Malla {
        val t = Taller()
        for (s in perfil.indices) {
            val (r, y) = perfil[s]; val (ra, ya) = perfil[max(0, s - 1)]; val (rb, yb) = perfil[min(perfil.size - 1, s + 1)]; val nr = yb - ya; val ny = ra - rb
            for (j in 0 until k) { val g = 2 * PI.toFloat() * j / k; t.p(cos(g) * r, y, sin(g) * r, cos(g) * nr, ny, sin(g) * nr, j / k.toFloat(), s / (perfil.size - 1f)) }
            if (s > 0) t.coser(s * k, (s - 1) * k, k)
        }
        return t.malla()
    }
    fun esfera(r: Float) = torno((0..12).map { val g = (it * 15f - 90f) * G; max(cos(g) * r, .001f) to sin(g) * r }, 24)
    /** Antena: base ancha, cuerpo que se adelgaza y punta redonda. Sale del origen hacia arriba. */
    fun antena(l: Float, g: Float) = torno(listOf(.01f to -g * .9f, g * .7f to -g * .7f, g to 0f, g * 1.04f to l * .1f, g * 1.04f to l * .17f, g * .9f to l * .185f, g * .88f to l * .2f, g * .86f to l * .6f) + (0..6).map { val q = it * 15f * G; max(cos(q), .002f) * g * .8f to l - g * .8f + sin(q) * g * .8f }, 28)
    fun cilindro(r: Float, l: Float, b: Float) = torno(listOf(.01f to -l / 2, r - b to -l / 2, r - b * .3f to -l / 2 + b * .3f, r to -l / 2 + b, r to l / 2 - b, r - b * .3f to l / 2 - b * .3f, r - b to l / 2, .01f to l / 2), 28)

    /** Tubo por una curva plana o en el espacio, con puntas redondas. */
    fun tubo(c: List<FloatArray>, r: Float, k: Int = 14): Malla {
        val t = Taller(); val n = c.size
        fun anillo(o: FloatArray, d: FloatArray, rr: Float, inclina: Float, s: Float) {
            var ux = -d[1]; var uy = d[0]; var uz = 0f; var l = sqrt(ux * ux + uy * uy); if (l < 1e-4f) { ux = 1f; uy = 0f; l = 1f }; ux /= l; uy /= l
            val wx = d[1] * uz - d[2] * uy; val wy = d[2] * ux - d[0] * uz; val wz = d[0] * uy - d[1] * ux
            for (j in 0 until k) { val g = 2 * PI.toFloat() * j / k; val a = cos(g); val b = sin(g); val nx = ux * a + wx * b; val ny = uy * a + wy * b; val nz = uz * a + wz * b
                t.p(o[0] + nx * rr, o[1] + ny * rr, o[2] + nz * rr, nx * (1 - abs(inclina)) + d[0] * inclina, ny * (1 - abs(inclina)) + d[1] * inclina, nz * (1 - abs(inclina)) + d[2] * inclina, s, j / k.toFloat()) }
        }
        fun dir(a: FloatArray, b: FloatArray): FloatArray { val x = b[0] - a[0]; val y = b[1] - a[1]; val z = b[2] - a[2]; val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f); return floatArrayOf(x / l, y / l, z / l) }
        val d0 = dir(c[0], c[1]); val d1 = dir(c[n - 2], c[n - 1]); var anillos = 0
        fun uno(o: FloatArray, d: FloatArray, rr: Float, inc: Float, s: Float) { anillo(o, d, rr, inc, s); if (anillos > 0) t.coser(anillos * k, (anillos - 1) * k, k); anillos++ }
        for (q in 4 downTo 1) { val g = q * 22.4f * G; uno(FloatArray(3) { c[0][it] - d0[it] * sin(g) * r }, d0, cos(g) * r, -sin(g), 0f) }
        for (q in 0 until n) uno(c[q], if (q == 0) d0 else if (q == n - 1) d1 else dir(c[q - 1], c[q + 1]), r, 0f, q / (n - 1f))
        for (q in 1..4) { val g = q * 22.4f * G; uno(FloatArray(3) { c[n - 1][it] + d1[it] * sin(g) * r }, d1, cos(g) * r, sin(g), 1f) }
        return t.malla()
    }
    /** Cuerpo de router: una losa que se levanta en medio y baja hacia las puntas. */
    fun lomo(an: Float, al: Float, fo: Float) = Taller().run {
        val n = 28; val k = 24
        fun alto(x: Float) = al * (.42f + .58f * (1 - x * x * x * x * .9f) * (1 - .35f * x * x))
        for (i in 0..n) { val x = i * 2f / n - 1; val h = alto(x); val f = fo / 2 * (1 - .22f * x * x * x * x)
            for (j in 0 until k) { val g = 2 * PI.toFloat() * j / k; val c = cos(g); val s = sin(g); fun q(v: Float) = (if (v < 0) -1 else 1) * Math.pow(abs(v).toDouble(), .42).toFloat()        // casi un rectángulo, con las orillas suaves
                val y = q(s); p(x * an / 2, if (y > 0) y * (h - al * .42f) else y * al * .42f, q(c) * f, x * x * x * .7f, s * abs(s) + s * .3f, c * abs(c) + c * .3f) }
            if (i > 0) coser(i * k, (i - 1) * k, k) }
        for (l in intArrayOf(0, n)) { val c = p((l * 2f / n - 1) * an / 2, 0f, 0f, if (l == 0) -1f else 1f, 0f, 0f); for (j in 0 until k) { val a = l * k + j; val b = l * k + (j + 1) % k; if (l == 0) tri(c, a, b) else tri(c, b, a) } }
        malla()
    }
    /** Caja de lado 1 parada en el suelo, con las paredes en cuadrícula para las ventanas. El techo lleva la coordenada negativa. */
    fun edificio() = Taller().run { for (k in 0..3) { val g = k * 90f * G; val nx = sin(g); val nz = cos(g); val tx = cos(g); val tz = -sin(g); val a = p(nx * .5f - tx * .5f, 0f, nz * .5f - tz * .5f, nx, 0f, nz, 0f, 0.001f); p(nx * .5f + tx * .5f, 0f, nz * .5f + tz * .5f, nx, 0f, nz, 1f, 0.001f); p(nx * .5f - tx * .5f, 1f, nz * .5f - tz * .5f, nx, 0f, nz, 0f, 1f); p(nx * .5f + tx * .5f, 1f, nz * .5f + tz * .5f, nx, 0f, nz, 1f, 1f); tri(a, a + 1, a + 2); tri(a + 2, a + 1, a + 3) }
        val t = p(-.5f, 1f, .5f, 0f, 1f, 0f, 0f, -1f); p(.5f, 1f, .5f, 0f, 1f, 0f, 0f, -1f); p(-.5f, 1f, -.5f, 0f, 1f, 0f, 0f, -1f); p(.5f, 1f, -.5f, 0f, 1f, 0f, 0f, -1f); tri(t, t + 1, t + 2); tri(t + 2, t + 1, t + 3); malla() }
    /** Puntos planos sobre una esfera de radio 1, cada uno viendo hacia afuera. */
    fun puntos(v: List<FloatArray>, r: Float, k: Int = 6) = Taller().run { for (c in v) { var ux = c[2]; var uz = -c[0]; val l = sqrt(ux * ux + uz * uz).coerceAtLeast(1e-4f); ux /= l; uz /= l; val wx = c[1] * uz; val wy = c[2] * ux - c[0] * uz; val wz = -c[1] * ux; val a = n
        for (j in 0 until k) { val g = 2 * PI.toFloat() * j / k; val x = cos(g) * r; val y = sin(g) * r; p(c[0] + ux * x + wx * y, c[1] + wy * y, c[2] + uz * x + wz * y, c[0], c[1], c[2]) }; for (j in 1 until k - 1) tri(a, a + j, a + j + 1) }; malla() }
    /** Círculo acostado, de radio [r]. */
    fun aro(r: Float, grueso: Float) = tubo((0..72).map { val g = it * 5f * G; floatArrayOf(cos(g) * r, 0f, sin(g) * r) }, grueso, 6)
    fun arco(radio: Float, grueso: Float, desde: Float = 45f, hasta: Float = 135f) = tubo((0..26).map { val g = (desde + (hasta - desde) * it / 26f) * G; floatArrayOf(cos(g) * radio, sin(g) * radio, 0f) }, grueso)
    /** Casquete de esfera de radio 1 que mira hacia arriba: una onda. */
    fun casquete(medio: Float) = Taller().run { val k = 36; for (s in 0..10) { val g = medio * s / 10 * G; for (j in 0 until k) { val q = 2 * PI.toFloat() * j / k; p(sin(g) * cos(q), cos(g), sin(g) * sin(q), sin(g) * cos(q), cos(g), sin(g) * sin(q), s / 10f, 0f) }; if (s > 0) coser(s * k, (s - 1) * k, k) }; malla() }
    fun cuadro() = Taller().run { p(-1f, -1f, 0f, 0f, 0f, 1f, 0f, 0f); p(1f, -1f, 0f, 0f, 0f, 1f, 1f, 0f); p(1f, 1f, 0f, 0f, 0f, 1f, 1f, 1f); p(-1f, 1f, 0f, 0f, 0f, 1f, 0f, 1f); tri(0, 1, 2); tri(0, 2, 3); malla() }
}

/** El color de acento, compartido por todo lo que se pinta en volumen. */
object Acento { @Volatile var color = 0x39D353; @Volatile var otro = 0x6FB7FF }

/** Texto que flota sobre algo de la escena. [id] sirve para saber qué se tocó. */
class Rotulo(val x: Float, val y: Float, val z: Float, val texto: String, val color: Int, val id: String, val tenue: Float = 1f)

/** Lo que [Vista3D] sabe pintar. Todo se llama desde su hilo. */
abstract class Escena {
    abstract val mallas: List<Malla>
    var tocando = false; protected var vGiro = 0f; protected var vAlza = 0f; protected var suelto = 9f
    abstract var giro: Float; abstract var alza: Float
    protected open val alzas = -1.1f..1.1f
    fun arrastrar(dx: Float, dy: Float, dt: Float) { giro += dx; alza = (alza + dy).coerceIn(alzas); if (dt > 0) { vGiro = vGiro * .6f + dx / dt * .4f; vAlza = vAlza * .6f + dy / dt * .4f }; suelto = 0f }
    fun soltar() { tocando = false; suelto = 0f; vGiro = vGiro.coerceIn(-14f, 14f); vAlza = vAlza.coerceIn(-6f, 6f) }
    open fun vuelta() { vGiro = 11f; suelto = 0f }
    /** Pellizco con dos dedos. */
    open fun acercar(f: Float) {}
    /** true si algo se mueve y hay que seguir pintando a todo. */
    abstract fun avanzar(dt: Float, quieto: Boolean): Boolean
    abstract fun piezas(): List<Pieza>
    open fun rotulos(): List<Rotulo> = emptyList()
}

enum class Figura { ADAPTADOR, WIFI, CABLE }

/** Lo que hay que dibujar. Lo cambia la pantalla y lo lee el hilo que pinta. */
class Estado3D {
    @Volatile var figura = Figura.ADAPTADOR
    @Volatile var conectado = false; @Volatile var antenas = false; @Volatile var ondas = AdaptadorOndas.NINGUNA
    @Volatile var trafico = 0f; @Volatile var nivel = 4
    /** De 0 a 1: lo que baja y lo que sube, y qué tan buena es la señal. */
    @Volatile var baja = 0f; @Volatile var sube = 0f; @Volatile var senal = 1f
    @Volatile var grados = 0; @Volatile var jugando = false
    /** El módem al que está conectado, al lado del adaptador. */
    @Volatile var modem = false; @Volatile var volando = false
    @Volatile var modelo = ModeloModem.PORTATIL
    /** Solo el módem, sin el adaptador: para escogerlo. */
    @Volatile var soloModem = false
    /** La hora del cielo de fondo, de 0 a 24. Negativo: sin cielo. */
    @Volatile var cielo = -1f
    /** Cuántas nubes y cuánta lluvia, de 0 a 1. [nieve]: 1 cae nieve, -1 hay relámpagos. */
    @Volatile var nubes = 0f; @Volatile var lluvia = 0f; @Volatile var nieve = 0f
    /** Los colores y antenas que la persona le puso a su módem. */
    @Volatile var gusto: Gusto? = null
}
/** Un módem a tu manera. Lo que va en null se queda como viene. */
class Gusto(val cuerpo: Int? = null, val luces: Int? = null, val puntas: Int? = null, val antenas: Int? = null)
/** Los aparatos que dan el internet. Son dibujos propios, no copian a ninguna marca. */
enum class ModeloModem(val nombre: String, val nota: String) { PORTATIL("Módem portátil", "De batería, con su chip"), ROUTER("Router de dos antenas", "El blanco de casa"), REPETIDOR("Repetidor de pared", "Se enchufa y estira la señal"), TORRE("Módem de fibra", "El que pone la compañía"), GAMER("Router de cuatro antenas", "Negro, de los rápidos") }
/** Igual que AdaptadorView.Ondas, sin depender de Android. */
enum class AdaptadorOndas { NINGUNA, BUSCAR, CONECTAR, EN_LINEA, FALLA }

/** [tipo]: 0 sólida, 1 onda, 2 resplandor, 3 cable con datos, 4 barrido de radar, 5 cielo, 6 edificio, 7 planeta. [fantasma]: 1 es solo la silueta. */
class Pieza(val malla: Int, val m: Mat4, val color: Int, val metal: Float = 0f, val rugoso: Float = .5f, val luz: Float = 0f, val alfa: Float = 1f, val tipo: Int = 0, val fantasma: Float = 0f, val fase: Float = 0f)

class Escena3D(val estado: Estado3D = Estado3D()) : Escena() {
    override val mallas: List<Malla> = piezasBase()
    companion object {
    fun piezasBase(): List<Malla> = listOf(
        Formas.caja(62f, 104f, 21f, 9f, 4.5f), Formas.caja(33f, 34f, 12.5f, 2.2f, 1.2f), Formas.caja(28f, 3f, 8f, .8f, .5f), Formas.caja(6f, 6f, 1f, .8f, .3f),
        Formas.antena(98f, 5.6f), Formas.cilindro(7f, 13f, 1.6f), Formas.esfera(1f), Formas.casquete(40f), Formas.cuadro(),
        Formas.arco(9f, 2f), Formas.arco(18f, 2f), Formas.tubo((0..20).map { val x = it / 20f; floatArrayOf(-29f + 58f * x, 20f * x * (1 - x), 0f) }, 1.1f, 10),
        Formas.arco(28f, 5f), Formas.arco(72f, 4.5f), Formas.arco(116f, 4f), Formas.arco(160f, 3.5f),
        Formas.caja(86f, 128f, 34f, 12f, 5f), Formas.caja(34f, 19f, 22f, 2.5f, 1.2f), Formas.caja(31f, 30f, 25f, 3f, 2f), Formas.caja(2f, 8f, 1.2f, .4f, .3f), Formas.caja(12f, 3f, 9f, 1f, .8f),
        Formas.tubo((0..30).map { val x = it / 30f; floatArrayOf(-170f + 170f * x, -46f * (1 - x) * (1 - x), -30f * (1 - x) * (1 - x)) }, 6.4f, 18), Formas.caja(16f, 17f, 17f, 5f, 3f),
        Formas.caja(24f, 4f, 2f, 1f, .6f), Formas.caja(54f, 2.2f, 1.6f, .8f, .4f),
        Formas.caja(58f, 104f, 13f, 11f, 4.5f), Formas.caja(40f, 30f, 1.4f, 4f, .5f), Formas.caja(4.6f, 1f, .8f, .4f, .2f),
        Formas.lomo(104f, 24f, 66f), Formas.caja(56f, 104f, 20f, 13f, 6f), Formas.aro(12f, 1.7f), Formas.caja(50f, 66f, 4f, 5f, 1.6f), Formas.caja(2.6f, 9f, 14f, .8f, .6f), Formas.caja(30f, 108f, 70f, 9f, 5f), Formas.caja(98f, 14f, 60f, 10f, 5f), Formas.caja(1f, 1f, 1f, .02f, .01f),
    )
        const val CUERPO = 0; const val USB = 1; const val LENGUA = 2; const val HOYO = 3; const val ANTENA = 4; const val BISAGRA = 5; const val BOLA = 6; const val ONDA = 7; const val CUADRO = 8
        const val ICONO1 = 9; const val ICONO2 = 10; const val RANURA = 11; const val ARCO = 12; const val EQUIPO = 16; const val BOCA = 17; const val CLAVIJA = 18; const val PUNTA = 19; const val PESTANA = 20; const val CABLE = 21; const val FUNDA = 22; const val MARCA = 23; const val REJILLA = 24; const val MODEM = 25; const val PANTALLA = 26; const val BARRITA = 27; const val LOMO = 28; const val REPE = 29; const val ANILLO = 30; const val PLACA = 31; const val PATA = 32; const val TORRE = 33; const val LOSA = 34; const val CUBO = 35
        val VERDE get() = Acento.color; const val ROJO = 0xFF7A6B; const val NEGRO = 0x1C211E; const val FILO = 0x2A302C; const val METAL = 0xC3CBC5; const val HUECO = 0x050606; const val ORO = 0xD6B24A
        const val G = (PI / 180).toFloat()
    }

    // Lo que se va moviendo
    private var abierto = 0f; private var vAbierto = 0f; private var cuerpo = 0f; private var fase = 0f; private var entrada = 0f; private var ondaViva = 0f; private var figura: Figura? = null
    private var entra = 0f; private var vEntra = 0f; private var nivel = 0f; private var antes = AdaptadorOndas.NINGUNA
    override var giro = -.42f; override var alza = .16f; private var reloj = 0f
    private var baja = 0f; private var sube = 0f; private var senal = 1f; private var calor = 0f; private var juego = 0f; private var fb = 0f; private var fs = 0f; private var golpe = 0f; private var par = 0f; private var vPar = 0f; private var vuela = 0f; private var modelo = ModeloModem.PORTATIL; private var cambia = 1f

    override fun avanzar(dt: Float, quieto: Boolean): Boolean {
        val e = estado; if (modelo != e.modelo) { modelo = e.modelo; cambia = if (quieto) 1f else 0f }; cambia += (1f - cambia) * (1 - exp(-dt * 6f)); val conModem = e.modem && e.figura == Figura.ADAPTADOR && e.ondas == AdaptadorOndas.EN_LINEA && e.conectado
        if (figura != e.figura) { figura = e.figura; entra = if (quieto) 1f else 0f; vEntra = 0f }
        fun va(x: Float, a: Float, r: Float) = if (quieto) a else x + (a - x) * (1 - exp(-dt * r))
        if (quieto) { abierto = if (e.antenas) 1f else 0f; entra = 1f } else {
            // Resortes: las antenas se pasan un poquito y regresan
            vAbierto += ((if (e.antenas) 1f else 0f) - abierto) * 95f * dt - vAbierto * 11f * dt; abierto += vAbierto * dt
            vEntra += (1f - entra) * 80f * dt - vEntra * 12f * dt; entra += vEntra * dt
            vPar += ((if (conModem) 1f else 0f) - par) * 46f * dt - vPar * 11f * dt; par += vPar * dt
        }
        if (quieto) par = if (conModem) 1f else 0f
        vuela = va(vuela, if (e.volando) 1f else 0f, 2f)
        baja = va(baja, e.baja, 2.5f); sube = va(sube, e.sube, 2.5f); senal = va(senal, e.senal, 1.5f); calor = va(calor, ((e.grados - 62) / 28f).coerceIn(0f, 1f), .8f); juego = va(juego, if (e.jugando) 1f else 0f, 3f)
        if (!quieto) { fb += dt * (.35f + baja * 1.5f); fs += dt * (.35f + sube * 1.5f); golpe = sin(reloj * 9f) * (baja + sube).coerceAtMost(1f) }
        cuerpo = va(cuerpo, if (e.conectado) 1f else 0f, 7f); nivel = va(nivel, e.nivel.toFloat(), 6f)
        val conOndas = e.ondas != AdaptadorOndas.NINGUNA && e.ondas != AdaptadorOndas.FALLA
        ondaViva = va(ondaViva, if (conOndas) 1f else 0f, 5f); if (conOndas) antes = e.ondas
        val vel = if (e.figura != Figura.ADAPTADOR) .5f + e.trafico * .8f else when (e.ondas) { AdaptadorOndas.BUSCAR -> .75f; AdaptadorOndas.CONECTAR -> 1.25f; AdaptadorOndas.EN_LINEA -> .28f + e.trafico * .9f; else -> .2f }
        if (!quieto) { fase += dt * vel; reloj += dt }
        if (!tocando) {
            suelto += dt; giro += vGiro * dt; alza = (alza + vAlza * dt).coerceIn(-1.1f, 1.1f); val f = exp(-dt * 2.6f); vGiro *= f; vAlza *= f
            // Pasado un rato regresa al frente y se mece despacio
            val k = ((suelto - 1.6f) / 1.5f).coerceIn(0f, 1f); val meta = if (quieto) -.42f else sin(reloj * .55f) * .5f; val vueltas = Math.round((giro - meta) / (2 * PI.toFloat())) * 2 * PI.toFloat()
            giro += (meta + vueltas - giro) * (1 - exp(-dt * 2.2f * k)); alza += ((if (quieto) .16f else .15f + sin(reloj * .4f) * .06f) - alza) * (1 - exp(-dt * 2.2f * k))
        }
        return tocando || abs(vGiro) > .3f || abs(vAbierto) > .02f || abs(vEntra) > .02f || abs(vPar) > .02f || abs(cuerpo - (if (e.conectado) 1f else 0f)) > .02f || (e.figura == Figura.ADAPTADOR && e.ondas != AdaptadorOndas.EN_LINEA && conOndas)
    }

    override fun piezas(): List<Pieza> {
        val e = estado; val l = ArrayList<Pieza>(64); val raiz = Mat4().mover(0f, if (e.figura == Figura.ADAPTADOR) -40f else 0f, 0f)
        if (e.cielo >= 0) { if (nubes < 0) { nubes = e.nubes; lluvia = e.lluvia }; nubes += (e.nubes - nubes) * .02f; lluvia += (e.lluvia - lluvia) * .02f; l += Pieza(CUADRO, Mat4().mover(0f, 0f, -380f).escalar(620f), 0xFFFFFF, nubes, e.cielo / 24f, lluvia, 1f, 5, e.nieve, reloj * .1f) }
        if (e.soloModem) { aparato(l, Mat4().mover(0f, -4f + sin(reloj * 1.1f) * 1.5f, 0f).girarX(alza + .1f).girarY(giro).escalar(1.25f * (.8f + .2f * cambia)), e, 1f); return l }
        when (e.figura) { Figura.ADAPTADOR -> if (par < .004f) adaptador(l, raiz, e) else juntos(l, e); Figura.WIFI -> wifi(l, raiz); Figura.CABLE -> cable(l, raiz) }
        return l
    }
    private var nubes = -1f; private var lluvia = 0f
    private fun latido() = .5f + .5f * sin(fase * 6.283f)

    /** El adaptador solo, chiquito, para ponerlo en otra escena. */
    fun miniatura(raiz: Mat4): List<Pieza> = ArrayList<Pieza>().also { adaptador(it, raiz, estado, true) }

    /** El módem solo, chiquito, para ponerlo en otra escena. */
    fun miniaturaModem(raiz: Mat4): List<Pieza> = ArrayList<Pieza>().also { aparato(it, raiz, estado, .3f) }

    private fun adaptador(l: ArrayList<Pieza>, raiz: Mat4, e: Estado3D, mini: Boolean = false) {
        // Gira alrededor del centro del cuerpo, un poco más arriba para que las antenas no se salgan
        val b = raiz.mover(0f, 24f, 0f).girarX(alza).girarY(giro).mover(0f, -24f, 0f); val f = 1f - cuerpo
        if (!mini && cuerpo > .05f && ondaViva > .05f) l += Pieza(CUADRO, raiz.mover(0f, 24f, -60f).escalar(170f + 14f * golpe), VERDE, alfa = (.10f + .10f * (baja + sube) * .5f + .06f * juego) * ondaViva * cuerpo, tipo = 2)
        if (!mini && calor > .02f) l += Pieza(CUADRO, b.mover(0f, -30f, 16f).escalar(62f), if (calor > .7f) ROJO else 0xF5A03D, alfa = calor * .34f * cuerpo, tipo = 2)
        l += Pieza(CUERPO, b, NEGRO, 0f, .38f, fantasma = f)
        l += Pieza(USB, b.mover(0f, -63f, 0f), METAL, 1f, .26f, fantasma = f); l += Pieza(LENGUA, b.mover(0f, -79.4f, 0f).escalar(1f, .7f, 1.05f), HUECO, 0f, .8f, alfa = cuerpo)
        for (z in intArrayOf(-1, 1)) for (s in intArrayOf(-1, 1)) l += Pieza(HOYO, b.mover(s * 8f, -66f, z * 6f), HUECO, 0f, .8f, alfa = cuerpo)
        for (z in intArrayOf(-1, 1)) l += Pieza(RANURA, b.mover(0f, 26f, z * 10.4f), HUECO, 0f, .5f, alfa = cuerpo)
        // Luz y señal, por delante
        val falla = e.ondas == AdaptadorOndas.FALLA; val viva = if (falla) 1f else if (ondaViva > .02f) (.55f + .45f * sin(fase * 6.283f)) * ondaViva else 0f; val tinta = if (falla || calor > .85f) ROJO else if (calor > .55f) 0xF5B83D else VERDE
        l += Pieza(BOLA, b.mover(0f, 10f, 9.7f).escalar(3.6f, 3.6f, 2f), if (viva > .02f) tinta else 0x101412, 0f, .2f, luz = viva * 2.2f, alfa = cuerpo)
        if (viva > .02f) l += Pieza(CUADRO, b.mover(0f, 10f, 12.6f).escalar(15f), tinta, alfa = viva * .55f * cuerpo, tipo = 2)
        l += Pieza(ICONO1, b.mover(0f, -34f, 10.3f).escalar(1f, 1f, .55f), VERDE, 0f, .35f, luz = .75f * cuerpo, fantasma = f); l += Pieza(ICONO2, b.mover(0f, -34f, 10.3f).escalar(1f, 1f, .55f), VERDE, 0f, .35f, luz = .75f * cuerpo, fantasma = f)
        l += Pieza(BOLA, b.mover(0f, -34f, 10.3f).escalar(3.2f, 3.2f, 1.4f), VERDE, 0f, .35f, luz = .75f * cuerpo, fantasma = f)
        // Por detrás, la placa de datos
        for (k in 0..2) l += Pieza(MARCA, b.mover(0f, 8f - k * 9f, -10.4f).escalar(1.4f - k * .25f, .6f, .6f), FILO, 0f, .55f, alfa = cuerpo)
        // Antenas
        for (s in intArrayOf(-1, 1)) {
            val p = b.mover(s * 35f, 40f, 0f); l += Pieza(BISAGRA, p.girarX(90 * G), FILO, 0f, .42f, fantasma = f)
            // Con tráfico tiemblan apenas; con poca señal se abren, como buscando
            val a = p.girarZ(-s * (180 - 152 * abierto + (1 - senal) * 16 * abierto + golpe * 1.1f * s + sin(reloj * .9f + s) * 1.2f * abierto) * G); l += Pieza(ANTENA, a, NEGRO, 0f, .44f, fantasma = f)
            if (ondaViva > .01f && abierto > .05f) for (k in 0..2) {
                val t = ((fase + k / 3f) % 1f + 1f) % 1f; val barre = if (antes == AdaptadorOndas.BUSCAR) sin(fase * 3.4f + k) * 26f * s * G else 0f
                l += Pieza(ONDA, a.mover(0f, 98f, 0f).girarZ(-s * 17 * G - barre).escalar((10 + 38 * t) * (.62f + .38f * senal)), VERDE, alfa = (1 - t) * .95f * (.45f + .55f * senal) * ondaViva * abierto.coerceIn(0f, 1f) * cuerpo, tipo = 1)
            }
            // Los datos corren por las antenas: por la izquierda baja y por la derecha sube
            if (!mini && ondaViva > .3f && cuerpo > .9f) { val v = if (s < 0) baja else sube; if (v > .015f) for (k in 0..2) { val q = (((if (s < 0) -fb else fs) + k / 3f) % 1f + 1f) % 1f; val luz = sin(q * 3.1416f); l += Pieza(CUADRO, a.mover(0f, 4f + 90f * q, 6.5f).escalar(9f + 7f * v), if (s < 0) VERDE else Acento.otro, alfa = luz * (.35f + .65f * v), tipo = 2) } }
        }
    }

    /** Los dos en la misma mesa: giran juntos y los datos cruzan de uno a otro. */
    private fun juntos(l: ArrayList<Pieza>, e: Estado3D) {
        val q = par.coerceIn(0f, 1.15f); val ch = 1f - .34f * q; val lado = 58f * q
        l += Pieza(CUADRO, Mat4().mover(0f, -14f, -90f).escalar(175f), VERDE, alfa = (.07f + .07f * (baja + sube) + .10f * vuela * (.6f + .4f * latido())) * q.coerceAtMost(1f), tipo = 2)
        // Cada uno gira en su lugar, no alrededor del centro: así ninguno tapa al otro
        adaptador(l, Mat4().mover(-lado, -40f + 10f * q, 0f).escalar(ch), e)
        val base = Mat4().mover(lado + (1 - q.coerceAtMost(1f)) * 150f, -34f + sin(reloj * 1.1f) * 1.6f, 0f).girarX(alza).girarY(giro * .9f + .25f); val a = q.coerceIn(0f, 1f)
        aparato(l, if (modelo == ModeloModem.PORTATIL) base else base.escalar(.84f * (.7f + .3f * cambia)), e, a)
        // Lo que baja va del módem al adaptador por arriba; lo que sube regresa por abajo
        fun cruza(v: Float, fase: Float, col: Int, vuelta: Boolean) { val n = 3 + (v * 6 + vuela * 3).toInt(); for (k in 0 until n) { val t = ((fase * .8f + k / n.toFloat()) % 1f + 1f) % 1f; val u = if (vuelta) t else 1f - t; val x = -lado * .62f + (lado * 1.30f) * u; val y = (if (vuelta) -46f else 26f) + sin(u * 3.1416f) * (if (vuelta) -16f else 30f); val luz = sin(t * 3.1416f); val m = Mat4().mover(x, y, 14f + 10f * luz)
            l += Pieza(CUADRO, m.escalar(5f + 8f * v + 3f * luz), col, alfa = luz * (.30f + .70f * v.coerceAtLeast(vuela * .8f)) * a, tipo = 2); l += Pieza(BOLA, m.escalar(.9f + 1.5f * v * luz), col, 0f, .3f, luz = 1.4f, alfa = 1f) } }
        if (a > .6f) { cruza(baja, fb, VERDE, false); cruza(sube, fs, Acento.otro, true) }
    }

    /** El módem: gira en su lugar y sus luces siguen al tráfico. */
    private fun oscuro(c: Int, k: Float): Int { var r = 0; for (s in intArrayOf(16, 8, 0)) r = r or (((c shr s and 255) * k).toInt() shl s); return r }
    private fun aparato(l: ArrayList<Pieza>, b: Mat4, e: Estado3D, a: Float) {
        val hay = (baja + sube).coerceAtMost(1f); val g = e.gusto; val VERDE = g?.luces ?: Escena3D.VERDE; val blanco = g?.cuerpo ?: 0xE3E8E5; val gris = g?.cuerpo?.let { oscuro(it, .72f) } ?: 0xAEB8B2
        fun luz(m: Mat4, k: Int, r: Float = 1.7f) { val s = sin((fb + fs) * 6f - k * 1.1f) * .5f + .5f; l += Pieza(BOLA, m.escalar(r, r, r * .6f), if (vuela > .5f) 0xF5B83D else VERDE, 0f, .3f, luz = .5f + 1.5f * s * hay + .5f * vuela) }
        // Las ondas salen de las antenas igual que en el adaptador
        fun ondas(m: Mat4, k0: Float) { if (a > .5f) for (k in 0..1) { val t = ((fase + k / 2f + k0) % 1f + 1f) % 1f; l += Pieza(ONDA, m.escalar(8 + 26 * t), VERDE, alfa = (1 - t) * .7f * (.35f + .65f * senal) * a, tipo = 1) } }
        /** Las que la persona pidió, repartidas por atrás. */
        fun antenas(c: Mat4, n: Int, ancho: Float, y: Float, z: Float, k: Float) { for (i in 0 until n) { val x = if (n == 1) 0f else (i / (n - 1f) - .5f); val p = c.mover(x * ancho, y, z).girarZ(-x * 26 * G); l += Pieza(BISAGRA, p.girarX(90 * G).escalar(k), gris, 0f, .4f); l += Pieza(ANTENA, p.escalar(k, k * .95f, k), g?.puntas ?: oscuro(blanco, .8f), 0f, .4f); if (i == 0 || i == n - 1) ondas(p.mover(0f, 92f * k, 0f), x * .4f) } }
        when (modelo) {
            ModeloModem.PORTATIL -> {
                if ((g?.antenas ?: 0) > 0) antenas(b, g!!.antenas!!, 40f, 48f, 0f, .34f)
                l += Pieza(MODEM, b, g?.cuerpo ?: 0x20262A, 0f, .30f); l += Pieza(PANTALLA, b.mover(0f, 24f, 6.4f), HUECO, 0f, .12f)
                // En la pantallita, las barras de señal y una luz que corre cuando hay datos
                val barras = (1 + senal * 3.99f).toInt().coerceIn(1, 4); for (k in 0..3) l += Pieza(BARRITA, b.mover(-12f + k * 8f, 17f + k * 1.6f, 7.3f).escalar(1f, 3.4f + k * 3.2f, 1f), if (k < barras) VERDE else FILO, 0f, .4f, luz = if (k < barras) .9f else 0f)
                for (k in 0..2) { val s = sin((fb + fs) * 6f - k * 1.1f) * .5f + .5f; l += Pieza(BOLA, b.mover(-10f + k * 10f, -34f, 6.4f).escalar(2.1f, 2.1f, 1f), if (vuela > .5f) 0xF5B83D else VERDE, 0f, .3f, luz = .35f + 1.6f * s * (baja + sube).coerceAtMost(1f) + .5f * vuela) }
                for (z in intArrayOf(-1, 1)) l += Pieza(RANURA, b.mover(0f, -50f, z * 3f).escalar(.5f, .1f, .8f), HUECO, 0f, .5f)
            }
            ModeloModem.ROUTER -> {
                val c = b.mover(0f, -34f, 0f); l += Pieza(LOMO, c, blanco, 0f, .32f); l += Pieza(PLACA, c.mover(0f, -8.5f, 4f).girarX(90 * G).escalar(1.85f, .86f, .9f), 0x343B38, 0f, .6f)
                for (k in -8..8) l += Pieza(CUBO, c.mover(k * 4.4f, -7f, 33.4f).escalar(2.4f, 3f, 1f), HUECO, 0f, .7f)
                for (k in 0..3) luz(c.mover(-9f + k * 6f, 12.6f, 17f), k, 1.5f)
                if (g?.antenas != null) antenas(c, g.antenas, 80f, 4f, -24f, .92f) else for (s in intArrayOf(-1, 1)) { val p = c.mover(s * 40f, 4f, -24f).girarZ(-s * 7 * G); l += Pieza(BISAGRA, p.girarX(90 * G), gris, 0f, .4f); l += Pieza(ANTENA, p.escalar(1f, .92f, 1f), g?.puntas ?: 0xC9D1CC, 0f, .38f); ondas(p.mover(0f, 90f, 0f), s * .2f) }
            }
            ModeloModem.REPETIDOR -> {
                if ((g?.antenas ?: 0) > 0) antenas(b, g!!.antenas!!, 50f, 40f, 0f, .4f)
                val c = b.mover(0f, -4f, 0f); l += Pieza(PLACA, c.mover(0f, -14f, -19f), 0x59635E, 0f, .55f); for (s in intArrayOf(-1, 1)) l += Pieza(PATA, c.mover(s * 6f, -14f, -13f), METAL, 1f, .3f)
                l += Pieza(REPE, c.girarX(-.05f), blanco, 0f, .30f); val f = c.girarX(-.05f).mover(0f, -24f, 10.2f); val s = sin((fb + fs) * 6f) * .5f + .5f
                l += Pieza(ANILLO, f.girarX(90 * G), VERDE, 0f, .3f, luz = .8f + 1.2f * s * hay + .6f * vuela); l += Pieza(CUADRO, f.mover(0f, 0f, 2f).escalar(27f), VERDE, alfa = (.18f + .3f * s * hay) * a, tipo = 2)
                l += Pieza(ICONO1, f.mover(0f, -3f, 0f).escalar(.6f, .6f, .4f), gris, 0f, .4f); l += Pieza(BOLA, f.mover(0f, -3f, 0f).escalar(1.8f, 1.8f, .8f), gris, 0f, .4f)
                val barras = (1 + senal * 3.99f).toInt().coerceIn(1, 4); for (k in 0..3) l += Pieza(CUBO, f.mover(-6f + k * 4f, 24f + k * 1.1f, 0f).escalar(2.2f, 3f + k * 2.2f, .8f), if (k < barras) VERDE else gris, 0f, .4f, luz = if (k < barras) .7f else 0f)
                ondas(c.mover(0f, 46f, 0f), 0f)
            }
            ModeloModem.TORRE -> {
                if ((g?.antenas ?: 0) > 0) antenas(b, g!!.antenas!!, 26f, 56f, -10f, .34f)
                val c = b.mover(0f, 4f, 0f); l += Pieza(TORRE, c, g?.cuerpo ?: 0xD9DFDB, 0f, .34f); l += Pieza(LOSA, c.mover(0f, -56f, 0f).escalar(.56f, .5f, 1.1f), gris, 0f, .4f)
                for (k in 0..4) luz(c.mover(0f, 36f - k * 11f, 35.2f), k, 1.6f); for (k in 0..6) for (s in intArrayOf(-1, 1)) l += Pieza(CUBO, c.mover(s * 15f, 30f - k * 8f, -4f).escalar(.8f, 2f, 40f), g?.cuerpo?.let { oscuro(it, .6f) } ?: 0x8D9791, 0f, .6f); ondas(c.mover(0f, 50f, 0f), 0f)
            }
            ModeloModem.GAMER -> {
                val c = b.mover(0f, -36f, 0f); l += Pieza(LOSA, c.escalar(1.1f, 1.1f, 1f), g?.cuerpo ?: 0x1A1F22, .1f, .34f)
                for (s in intArrayOf(-1, 1)) l += Pieza(CUBO, c.mover(s * 22f, 8f, 4f).girarY(s * .45f).escalar(34f, 1.2f, 2f), VERDE, 0f, .3f, luz = .8f + hay); for (k in 0..3) luz(c.mover(-9f + k * 6f, 1f, 30.6f), k, 1.3f)
                if (g?.antenas != null) antenas(c, g.antenas, 88f, 4f, -26f, .84f) else for (s in intArrayOf(-1, 1)) for (z in intArrayOf(-1, 1)) { val p = c.mover(s * (if (z < 0) 38f else 50f), 4f, if (z < 0) -26f else 6f).girarZ(-s * (if (z < 0) 6 else 20) * G); l += Pieza(BISAGRA, p.girarX(90 * G), FILO, 0f, .4f); l += Pieza(ANTENA, p.escalar(.95f, .84f, .95f), g?.puntas ?: 0x1C2225, 0f, .4f); if (z < 0) ondas(p.mover(0f, 82f, 0f), s * .2f) }
            }
        }
    }

    private fun wifi(l: ArrayList<Pieza>, raiz: Mat4) {
        val b = raiz.mover(0f, -70f, 0f).mover(0f, 78f, 0f).girarX(alza * .8f).girarY(giro).mover(0f, -78f, 0f)
        l += Pieza(CUADRO, raiz.mover(0f, -10f, -70f).escalar(170f), VERDE, alfa = .09f * entra.coerceIn(0f, 1f), tipo = 2)
        for (k in 0..3) {
            val si = (nivel - k).coerceIn(0f, 1f); val brillo = sin((fase - k * .22f) * 6.283f) * .5f + .5f; val sale = ((entra * 1.9f - k * .22f)).coerceIn(0f, 1.05f)
            if (sale > .01f) l += Pieza(ARCO + k, b.mover(0f, 0f, (1 - sale) * -40f).escalar(sale), if (si > .5f) VERDE else FILO, 0f, .3f, luz = si * (.28f + brillo * .55f))
        }
        l += Pieza(BOLA, b.escalar(9.5f * entra.coerceAtLeast(.01f)), VERDE, 0f, .25f, luz = .55f + latido() * .6f); l += Pieza(CUADRO, b.mover(0f, 0f, 4f).girarY(-giro).escalar(30f), VERDE, alfa = .4f * entra.coerceIn(0f, 1f), tipo = 2)
    }

    private fun cable(l: ArrayList<Pieza>, raiz: Mat4) {
        val b = raiz.mover(8f, 0f, 0f).girarX(alza).girarY(giro * .75f + .30f); val x = 2f - (1f - entra) * 150f
        l += Pieza(CUADRO, raiz.mover(20f, 0f, -90f).escalar(170f), VERDE, alfa = .08f, tipo = 2)
        val eq = b.mover(45f, 0f, 0f); l += Pieza(EQUIPO, eq, NEGRO, 0f, .38f)
        l += Pieza(BOCA, eq.mover(-43f, 0f, 0f).girarZ(90 * G).girarX(90 * G).escalar(1f, 1.6f, .18f).girarX(0f), HUECO, 0f, .7f)
        for (k in 0..3) l += Pieza(REJILLA, eq.mover(0f, -30f - k * 7f, 17f), HUECO, 0f, .7f)
        l += Pieza(BOLA, eq.mover(27f, 48f, 16.4f).escalar(3.6f, 3.6f, 2f), VERDE, 0f, .2f, luz = .6f + latido() * 1.6f); l += Pieza(CUADRO, eq.mover(27f, 48f, 19.5f).escalar(15f), VERDE, alfa = .2f + .35f * latido(), tipo = 2)
        val c = b.mover(x, 0f, 0f); l += Pieza(CLAVIJA, c.mover(-13f, 0f, 0f), 0x55605D, 0f, .18f)
        for (k in 0..5) l += Pieza(PUNTA, c.mover(-6f, 14.9f, (k - 2.5f) * 3.6f).girarZ(90 * G), ORO, 1f, .25f)
        l += Pieza(PESTANA, c.mover(-16f, -17.5f, 0f).girarZ(.16f), 0x55605D, 0f, .25f); l += Pieza(FUNDA, c.mover(-33f, 0f, 0f), FILO, 0f, .5f)
        l += Pieza(CABLE, c.mover(-36f, 0f, 0f), 0x2C332F, 0f, .5f, luz = entra.coerceIn(0f, 1f), tipo = 3, fase = fase)
    }
}

object Sombras {
    const val VERTICE = """
attribute vec3 aP; attribute vec3 aN; attribute vec2 aU;
uniform mat4 uM; uniform mat4 uV;
varying vec3 vP; varying vec3 vN; varying vec2 vU;
void main() { vec4 p = uM * vec4(aP, 1.0); vP = p.xyz; vN = mat3(uM[0].xyz, uM[1].xyz, uM[2].xyz) * aN; vU = aU; gl_Position = uV * p; }
"""
    /* Un estudio de fotos inventado: caja de luz arriba a la izquierda, tira a la derecha y un filo verde por detrás */
    const val PIXEL = """
precision highp float;
varying vec3 vP; varying vec3 vN; varying vec2 vU;
uniform vec3 uO; uniform vec3 uC; uniform vec3 uA; uniform vec4 uQ; uniform vec4 uE;
vec3 estudio(vec3 d, float r) {
  float k = .06 + r * .75;
  vec3 c = mix(vec3(.012, .015, .014), vec3(.085, .10, .095), smoothstep(-.7, 1., d.y));
  c += vec3(.30, .33, .32) * smoothstep(-.25, 1., d.z) * (.55 + .45 * smoothstep(-.5, .5, d.y + d.x * .35));
  c += vec3(1.55, 1.62, 1.58) * smoothstep(.80 - k, .86 + k * .25, dot(d, normalize(vec3(-.55, .62, .60)))) * (1. - r * .55);
  c += vec3(.75, .85, .82) * smoothstep(.17 + k * .6, .02, abs(d.x - .80)) * smoothstep(-.75, .1, d.y + .3) * step(-.45, d.z) * (1. - r * .6);
  c += uA * .62 * smoothstep(.55 - k, 1., dot(d, normalize(vec3(-.75, -.25, -.62)))) * (1. - r * .4);
  return c;
}
void main() {
  vec3 v = normalize(uO - vP);
  if (uE.x > 4.5 && uE.x < 5.5) {
    vec2 p = vP.xy * 620. / (620. - vP.z) / vec2(150., 136.); float h = uQ.y * 24.; float t = uE.z;
    float dia = smoothstep(5.6, 8., h) * (1. - smoothstep(17.6, 19.8, h)), sol = exp(-pow((h - 6.6) * .8, 2.)) + exp(-pow((h - 18.8) * .8, 2.));
    float y = clamp(p.y * .5 + .5, 0., 1.); vec3 c = mix(mix(vec3(.045, .075, .16), vec3(.012, .016, .05), y), mix(vec3(.34, .52, .66), vec3(.07, .20, .42), y), dia);
    c += vec3(.80, .27, .06) * sol * pow(1. - y, 1.7) + vec3(.22, .05, .20) * sol * (1. - abs(y - .5) * 1.6) * .7;
    vec2 w = p * vec2(17., 15.), g = floor(w), f = fract(w); float r = fract(sin(dot(g, vec2(127.1, 311.7))) * 43758.5); vec2 o = vec2(fract(r * 91.7), fract(r * 37.3)) * .7 + .15;
    c += vec3(.85, .92, 1.) * step(.66, r) * smoothstep(.09, .0, length(f - o)) * (.45 + .55 * sin(t * 40. * r + r * 60.)) * (1. - dia) * (.35 + .65 * y);
    float a = (h - 6.2) / 12.6 * 3.14159, n = mod(h + 5.2, 24.) / 12. * 3.14159; vec2 e = vec2(-cos(a) * .82, sin(a) * .78 - .02), m = vec2(-cos(n) * .8, sin(n) * .74); vec2 k = vec2(1.10, 1.);
    float ds = length((p - e) * k); c += (vec3(1.9, 1.5, .85) * smoothstep(.085, .07, ds) + vec3(.9, .55, .25) * exp(-ds * 5.5) * .55) * step(0., a) * step(a, 3.3) * max(dia, sol);
    float dm = length((p - m) * k), s2 = length((p - m - vec2(.035, .02)) * k); c += (vec3(.82, .87, .95) * smoothstep(.07, .06, dm) * smoothstep(.055, .075, s2) + vec3(.25, .32, .5) * exp(-dm * 7.) * .45) * (1. - dia);
    float nb = sin(p.x * 5. + t * 3. + sin(p.y * 9. + t)) * sin(p.y * 13. - t * 2. + p.x * 2.) + .5 * sin(p.x * 13. - t * 4.) * sin(p.y * 21.); c += vec3(.55, .60, .65) * smoothstep(.35, 1.4, nb) * (dia * .35 + sol * .18) * smoothstep(-.1, .5, p.y);
    // El clima de verdad: nubes que tapan, lluvia, nieve y relámpagos
    float nu = uQ.x, ll = uQ.z, ni = uE.y;
    if (nu > .01) { float a1 = sin(p.x * 3.1 + t * 2. + sin(p.y * 5. - t)) + sin(p.x * 6.7 - t * 3. + p.y * 4.) * .6 + sin(p.x * 13. + t * 5. + sin(p.y * 17.) * 1.4) * .3 + sin(p.y * 7. + p.x * 2.) * .5; float ma = smoothstep(1.1 - nu * 2.4, 2. - nu * 2.2, a1) * smoothstep(-1., .3, p.y + nu * .7); vec3 gr = mix(vec3(.05, .06, .085), mix(vec3(.62, .66, .70), vec3(.24, .27, .31), min(1., ll * 1.4)), dia) * (.85 + .25 * p.y) + vec3(.5, .2, .1) * sol * .4; c = mix(c, gr, ma * (.45 + .5 * nu)); }
    if (ll > .01 && ni < .5) for (int i = 0; i < 3; i++) { float z = float(i); vec2 q = vec2(p.x + p.y * .10, p.y) * vec2(26. + z * 13., 3.4 + z * 1.6); float cx = floor(q.x), rr = fract(sin(cx * 91.7 + z * 17.) * 4371.3); float y0 = fract(q.y + t * (16. + z * 5.) + rr * 7.); c += vec3(.62, .74, .88) * step(1. - ll * .75, fract(rr * 33.1)) * smoothstep(.12, 0., abs(fract(q.x) - .5)) * smoothstep(0., .1, y0) * smoothstep(.42, .1, y0) * (.42 - z * .09); }
    if (ni > .5) for (int i = 0; i < 3; i++) { float z = float(i); vec2 q = p * (7. + z * 5.) + vec2(sin(t * 5. + z * 2. + p.y * 3.) * .5, t * (9. - z * 2.)); vec2 g2 = floor(q); float rr = fract(sin(dot(g2, vec2(12.7, 78.2)) + z) * 4358.5); c += vec3(.9, .95, 1.) * step(.45, rr) * smoothstep(.16, .05, length(fract(q) - .5 - (vec2(rr, fract(rr * 7.)) - .5) * .5)) * (.7 - z * .15); }
    if (ni < -.5) { float g3 = floor(t * 10.), rr = fract(sin(g3 * 7.13) * 4375.5); c += vec3(.75, .80, 1.) * step(.90, rr) * fract(-t * 10.) * (.6 + p.y * .4); }
    float v = uQ.w * smoothstep(1., .42, pow(pow(abs(p.x), 3.) + pow(abs(p.y), 3.), 1. / 3.)); c = c / (1. + c * .5) + (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - .5) * .012; gl_FragColor = vec4(max(c, 0.) * v, v); return; }
  if (uE.x > 3.5 && uE.x < 4.5) { vec2 q = vU * 2. - 1.; float d = length(q), g = fract(atan(q.y, q.x) / 6.28318 + uE.z); float a = (pow(g, 7.) * .55 + smoothstep(.985, 1., g) * .5) * smoothstep(1., .96, d) * smoothstep(.05, .2, d) * uQ.w; vec3 c = pow(uC, vec3(1. / 2.2)); gl_FragColor = vec4(c * a, a * .4); return; }
  if (uE.x > 1.5 && uE.x < 2.5) { float q = length(vU * 2. - 1.); float a = pow(max(0., 1. - q), 2.2) * uQ.w; a = max(0., a + (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - .5) * .012 * step(.001, a)); gl_FragColor = vec4(uC * a, a * .25); return; }
  vec3 n = normalize(vN); if (dot(n, v) < 0.) n = -n;
  float nv = max(dot(n, v), 0.);
  if (uE.x > 6.5) {     // el planeta: mar oscuro, luz de lado y un filo de atmósfera
    float d = max(dot(n, normalize(vec3(-.45, .55, .75))), 0.), b = pow(1. - nv, 3.); vec3 c = uC * (.35 + 1.1 * d) + vec3(.10, .32, .55) * b * (.35 + .9 * d) + vec3(.5) * pow(max(dot(reflect(-v, n), normalize(vec3(-.4, .5, .8))), 0.), 26.) * .22; c = pow(c / (1. + c * .22), vec3(1. / 2.2)); gl_FragColor = vec4(c, 1.); return; }
  if (uE.x > .5 && uE.x < 1.5) { float a = (.10 + .95 * pow(1. - nv, 1.9)) * smoothstep(1., .72, vU.x) * uQ.w; vec3 c = pow(uC, vec3(1. / 2.2)); gl_FragColor = vec4(c * a, a * .5); return; }
  float ed = step(5.5, uE.x), met = uQ.x * (1. - ed); float r = uQ.y; vec3 f0 = mix(vec3(.045), uC, met);
  vec3 luz = vec3(.16, .18, .17) * (.6 + .4 * n.y) + vec3(1.25, 1.28, 1.25) * max(dot(n, normalize(vec3(-.45, .65, .62))), 0.) + vec3(.30, .34, .33) * max(dot(n, normalize(vec3(.8, .1, .5))), 0.);
  vec3 fr = f0 + (max(vec3(1. - r), f0) - f0) * pow(1. - nv, 5.);
  vec3 c = uC * luz * (1. - met) + estudio(reflect(-v, n), r) * fr * (1.35 - met * .35) + uC * uQ.z * (uE.x > 2.5 ? 0. : 1.);
  // Edificio: ventanas que se prenden según lo que pasó a esa hora
  if (ed > .5) { c = uC * luz * .10 + estudio(reflect(-v, n), .5) * fr * .5; if (vU.y > 0.) { vec2 w = vec2(vU.x * 4., vU.y * uQ.z), f = fract(w); float q = fract(sin(dot(floor(w) + floor(vP.xz * .02), vec2(27.1, 91.7))) * 4375.5); float ve = smoothstep(.16, .26, f.x) * smoothstep(.84, .74, f.x) * smoothstep(.2, .32, f.y) * smoothstep(.85, .72, f.y); c += (step(1. - uQ.x, q) * mix(uC, vec3(1., .82, .5), .25) * (1.1 + .5 * q) + .018) * ve; } else c += uC * .10; }
  if (uE.x > 2.5 && uE.x < 3.5) { float p = fract(vU.x * 2.4 - uE.z * 1.2); c += uA * .95 * pow(smoothstep(.0, .5, p) * smoothstep(1., .5, p), 5.) * uQ.z * 1.4; }
  c = pow(c / (1. + c * .22), vec3(1. / 2.2)); float a = uQ.w;
  if (uE.y > .003) { float s = pow(1. - nv, 1.6); vec3 g = mix(vec3(.20, .235, .215), vec3(.34, .42, .37), s); float ga = .10 + .75 * s; c = mix(c * a, g * ga, uE.y); a = mix(a, ga, uE.y); gl_FragColor = vec4(c, a); return; }
  gl_FragColor = vec4(c * a, a);
}
"""
}
