package com.lalocf.wifidriver.motor

import android.content.Context
import android.net.Network
import com.lalocf.wifidriver.red.Descarga
import com.lalocf.wifidriver.red.Descargas
import com.lalocf.wifidriver.red.Enlace
import com.lalocf.wifidriver.red.Enlaces
import com.lalocf.wifidriver.red.Marcas
import com.lalocf.wifidriver.red.Medir
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.abs

// ------------------------------------------------------------------ Canales
/** Dos redes tuyas en 2.4 GHz con canales encimados se estorban. Aquí se nota y se dice a cuál mover la que sí puedes cambiar. */
object CanalCasa {
    class Mia(val nombre: String, val canal: Int, val senal: Int, val de: String)
    /** Hay módems de la compañía que no dejan entrar a sus ajustes. */
    fun sePuede(red: String) = red !in Mem.lista("canalFijo")
    fun ponerSePuede(red: String, si: Boolean) = Mem.pon("canalFijo", Mem.lista("canalFijo").let { if (si) it - red else it + red })
    /** La del adaptador, la del teléfono y las guardadas que se oigan fuerte. Solo 2.4 GHz: en 5 no se enciman así. */
    fun mias(c: Context): List<Mia> {
        val e = Motor.estado; val v = ArrayList<Mia>(); if (e.fase == Fase.EN_LINEA && e.frecuencia in 1..2999) v += Mia(e.red, canalDe(e.frecuencia), e.senal, "La del adaptador")
        val t = Suma.enlace?.takeIf { !Suma.conDatos } ?: Enlaces.wifi(c)?.second; if (t?.nombre != null && t.frecuencia in 1..2999) v += Mia(t.nombre, t.canal, t.senal, "La del teléfono")
        val g = Guardado(c); e.antenas.filter { it.frecuencia < 3000 && it.senal > -70 && it.nombre.isNotEmpty() && g.sacar(it.clave) != null }.forEach { v += Mia(it.nombre, it.canal, it.senal, "Guardada") }
        return v.distinctBy { it.nombre }
    }
    fun enciman(a: Int, b: Int) = abs(a - b) in 1..4
    /** Las dos que se estorban, la más fuerte primero. Null: ninguna. */
    fun choque(v: List<Mia>): Pair<Mia, Mia>? = v.flatMapIndexed { i, a -> v.drop(i + 1).map { a to it } }.firstOrNull { (a, b) -> enciman(a.canal, b.canal) }
    /** De 1, 6 y 11, el que no toca a tus otras redes y tiene menos vecinos encima. */
    fun libre(para: String, v: List<Mia>, vecinos: List<Red>): Int {
        val otras = v.filter { it.nombre != para }; val nombres = v.map { it.nombre }.toSet()
        fun peso(k: Int): Int = vecinos.filter { it.frecuencia < 3000 && it.nombre !in nombres && abs(it.canal - k) < 5 }.sumOf { (it.senal + 95).coerceAtLeast(0) * (5 - abs(it.canal - k)) }
        return listOf(1, 6, 11).sortedWith(compareBy<Int> { k -> otras.count { enciman(it.canal, k) } }.thenBy { k -> otras.count { it.canal == k } }.thenBy(::peso)).first()
    }
    /** Qué hacer, en una frase. */
    fun consejo(v: List<Mia>, vecinos: List<Red>): String? {
        val (a, b) = choque(v) ?: return null; val cual = listOf(a, b).filter { sePuede(it.nombre) }
        val como = cual.firstOrNull()?.let { x -> val k = libre(x.nombre, v, vecinos); if (cual.size == 2) "Pon ${x.nombre} en el canal $k, o ${cual[1].nombre} en el ${libre(cual[1].nombre, v, vecinos)}." else "Pon ${x.nombre} en el canal $k." } ?: "Como no puedes entrar a ninguno de los dos, aléjalos uno del otro lo más que puedas."
        return "${a.nombre} está en el canal ${a.canal} y ${b.nombre} en el ${b.canal}: se enciman y se quitan velocidad. $como"
    }
    /** Cada cinco minutos, con el adaptador en línea. */
    fun revisar(c: Context) {
        val v = mias(c); val antes = v.associate { it.nombre to Mem.n("canal_${it.nombre}", 0) }; v.forEach { if (it.canal > 0 && antes[it.nombre] != it.canal) Mem.pon("canal_${it.nombre}", it.canal) }
        val (a, b) = choque(v) ?: return; val movio = listOf(a, b).firstOrNull { (antes[it.nombre] ?: 0).let { x -> x > 0 && x != it.canal } }; val otra = if (movio === a) b else a
        Avisos.canal(if (movio != null) "${movio.nombre} se movió al canal ${movio.canal}" else "Tus redes se están estorbando", (if (movio != null) "Ahora se encima con ${otra.nombre}. " else "") + (consejo(v, Motor.estado.antenas) ?: ""))
    }
}

// ------------------------------------------------------------------ La mejor de tus redes
/** Entra un momento a cada red guardada que esté cerca, mide lo que da y se queda en la mejor. */
object MejorRed {
    class Nota(val red: String, val mbps: Float, val ping: Float, val pierde: Float, val senal: Int) { val entro get() = mbps > 0; val puntos get() = mbps * (1 - pierde / 100f) }
    class Vuelta(val cuando: Long, val notas: List<Nota>, val quedo: String)
    var activa get() = Mem.b("mejorRed", true); set(v) = Mem.pon("mejorRed", v)
    @Volatile var corriendo = false; private set
    @Volatile var paso = ""; private set
    @Volatile var avance = 0f; private set
    @Volatile private var sigue = false; private var desde = 0L; private var malos = 0; private var pendiente = false; private var ultima = 0L
    fun cancelar() { sigue = false }
    val guardada: Vuelta? get() = runCatching { Mem.s("mejorRedVio")?.let { s -> JSONObject(s).let { o -> Vuelta(o.getLong("t"), o.getJSONArray("v").let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Nota(it.getString("r"), it.getDouble("m").toFloat(), it.getDouble("p").toFloat(), it.getDouble("x").toFloat(), it.getInt("s")) } } }, o.getString("q")) } } }.getOrNull()
    private fun guardar(v: List<Nota>, quedo: String) = Mem.pon("mejorRedVio", JSONObject().put("t", System.currentTimeMillis()).put("q", quedo).put("v", JSONArray().apply { v.forEach { put(JSONObject().put("r", it.red).put("m", it.mbps.toDouble()).put("p", it.ping.toDouble()).put("x", it.pierde.toDouble()).put("s", it.senal)) } }).toString())

    /** Las guardadas que se ven y no están marcadas para dejarlas fuera. La de ahora va primero. */
    fun candidatas(c: Context): List<Red> { val g = Guardado(c); val fuera = Mem.lista("mejorRedFuera"); val e = Motor.estado; return e.redes.filter { it.compatible && it.seguridad != Seguridad.ABIERTA && it.senal > -80 && (it.nombre == e.red || it.nombre !in fuera) && g.sacar(it.clave) != null }.sortedByDescending { it.nombre == e.red }.take(4) }
    fun entra(red: String) = red !in Mem.lista("mejorRedFuera")
    fun ponerEntra(red: String, si: Boolean) = Mem.pon("mejorRedFuera", Mem.lista("mejorRedFuera").let { if (si) it - red else it + red })
    /** La que gana, si le saca claro a la de ahora: cambiar corta la conexión, y entre dos parejas no vale la pena. */
    fun ganadora(v: List<Nota>, actual: String): Nota? { val m = v.filter { it.entro }.maxByOrNull { it.puntos } ?: return null; val a = v.firstOrNull { it.red == actual }; return if (a == null || !a.entro || m.puntos > a.puntos * 1.25f) m else a }

    fun alConectar() { if (!corriendo) { desde = System.currentTimeMillis(); malos = 0; pendiente = false } }
    /** Una descarga fue mucho más lenta de lo normal: se busca otra red cuando se desocupe. */
    fun lento() { pendiente = true }
    /** Cada minuto. [ok]: hay internet. */
    fun minuto(c: Context, ok: Boolean) {
        val e = Motor.estado; malos = if (!ok || e.senal < -80) malos + 1 else 0; val t = System.currentTimeMillis()
        if (!activa || corriendo || malos < 3 && !pendiente || t - desde < 600_000 || t - ultima < 3_600_000) return
        if (Caja.candado || Afinador.corriendo || Punto.corriendo || Tope.corriendo || Juego.jugando != null || Repetidor.pedido || Ajustes.fijo != null || Visitas.enVisita() || e.fase != Fase.EN_LINEA || ok && (e.bajadaPs + e.subidaPs > 60_000 || Descargas.lista.any { it.estado == Descarga.Estado.BAJANDO })) return
        ultima = t; val era = e.red; val por = if (!ok) "se quedó sin internet" else if (malos >= 3) "llegaba muy floja" else "iba muy lenta"; pendiente = false; malos = 0
        comparar(c) { v -> if (v != null && v.quedo != era) { val a = v.notas.firstOrNull { it.red == v.quedo }; Diario.anotar(Diario.ARREGLO, "$era $por: me pasé a ${v.quedo}" + (a?.let { ", que dio ${"%.1f".format(it.mbps)} Mbps." } ?: ".")); DriverService.actual?.avisar("Me pasé a ${v.quedo}", "$era $por.", "La mejor de tus redes") } }
    }
    /** Tarda unos veinte segundos por red. Null si no hubo con qué comparar o se canceló. */
    fun comparar(c: Context, fin: (Vuelta?) -> Unit = {}) {
        if (corriendo || Motor.estado.fase != Fase.EN_LINEA) { fin(null); return }
        corriendo = true; sigue = true; avance = 0f; val app = c.applicationContext; val era = Motor.estado.red
        thread(name = "mejorRed") {
            var r: Vuelta? = null
            try {
                paso = "Buscando tus redes"; Motor.avisar(); val antes = Motor.estado.redes; Motor.buscar(); var x = 0; while (sigue && Motor.estado.redes === antes && x++ < 45) Thread.sleep(200)
                val v = candidatas(app); if (v.size < 2 || !sigue) return@thread
                val g = Guardado(app); val notas = ArrayList<Nota>()
                for ((i, n) in v.withIndex()) {
                    if (!sigue) break
                    avance = (i + .1f) / v.size; paso = "Entrando a ${n.nombre}"; Motor.avisar()
                    if (Motor.estado.red != n.nombre && !entrar(n, g)) { notas += Nota(n.nombre, 0f, 0f, 100f, n.senal); continue }
                    avance = (i + .4f) / v.size; paso = "Midiendo ${n.nombre}"; Motor.avisar(); val p = Medir.ping("1.1.1.1", 10, 80); val a = Medir.bajadaCorta(6_000_000) ?: 0f; val b = if (sigue) Medir.bajadaCorta(6_000_000) ?: a else a
                    notas += Nota(n.nombre, maxOf(a, b), p.mediana ?: 0f, p.perdidos, Motor.estado.senal.takeIf { it < 0 } ?: n.senal); Motor.anotar("mejor red: ${n.nombre} dio ${maxOf(a, b)} Mbps, ${p.mediana} ms, ${p.perdidos} % perdidos")
                }
                val gana = (if (sigue) ganadora(notas, era)?.red else null) ?: era; avance = .95f; paso = "Quedándome en $gana"; Motor.avisar(); val n = v.first { it.nombre == gana }
                if (Motor.estado.red != gana || Motor.estado.fase != Fase.EN_LINEA) { if (!entrar(n, g) && gana != era) entrar(v.first { it.nombre == era }, g) }
                if (sigue && notas.size > 1) { r = Vuelta(System.currentTimeMillis(), notas, gana); guardar(notas, gana) }
            } catch (e: Exception) { Motor.anotar("mejor red: $e") } finally { corriendo = false; paso = ""; avance = 1f; desde = System.currentTimeMillis(); val q = r; Motor.enPrincipal { Motor.avisar(); fin(q) } }
        }
    }
    private fun entrar(n: Red, g: Guardado): Boolean {
        val k = g.sacar(n.clave) ?: return false; Motor.conectar(n.ssid, k, true); Thread.sleep(1200)
        repeat(120) { val e = Motor.estado; if (e.fase == Fase.EN_LINEA && e.red == n.nombre && e.internet?.startsWith("Internet") == true) { Thread.sleep(700); return true }; if (e.fase == Fase.LISTO && it > 15) return false; Thread.sleep(200) }
        return false
    }
}

// ------------------------------------------------------------------ Tu red dibujada
/** Por dónde pasa tu internet dentro de la casa, y cuánto tarda en cada tramo. */
object TuRed {
    /** [ms]: lo que añade el tramo. [pierde]: porciento de paquetes que no llegaron. Null: no se pudo medir. */
    class Tramo(val ms: Float?, val pierde: Float) { val grado get() = when { ms == null -> 3; pierde >= 8 -> 2; pierde >= 2 -> 1; else -> 0 } }
    class Mapa(val raiz: String, val raizMac: String, val puerta: String, val punto: String?, val puntoMac: String, val red: String?, val tel: Enlace?, val mismaRaiz: Boolean,
               val linea: Tramo, val cable: Tramo?, val aire: Tramo?, val aireTel: Tramo?, val equipos: Int, val atora: String?, val dice: String)
    @Volatile var ultimo: Mapa? = null; private set
    @Volatile var midiendo = false; private set
    private fun hermano(a: String, b: String) = a.length == 17 && b.length == 17 && (a.substring(3, 14) == b.substring(3, 14) || a.substring(3) == b.substring(3) || a.substring(0, 14) == b.substring(0, 14))
    /** [peso] sube el nivel de alarma: el aire aguanta menos retraso que la línea. */
    private fun grado(t: Tramo?, bien: Float, mal: Float): Int = if (t == null) -1 else if (t.ms == null) 3 else if (t.pierde >= 10 || t.ms > mal) 2 else if (t.pierde >= 3 || t.ms > bien) 1 else 0
    fun grados(m: Mapa): Map<String, Int> = mapOf("linea" to grado(m.linea, 70f, 160f), "cable" to grado(m.cable, 8f, 40f), "aire" to grado(m.aire, 14f, 45f), "aireTel" to grado(m.aireTel, 14f, 45f))

    /** Fuera del hilo principal. Unos cinco segundos. */
    fun mirar(c: Context): Mapa? {
        if (midiendo) return null
        midiendo = true; try {
            val e = Motor.estado; val on = e.fase == Fase.EN_LINEA && e.ip != null; val w = Enlaces.wifi(c); if (!on && w == null) return null
            fun marca(m: String) = Marcas.de(c, m)?.split(' ', ',')?.firstOrNull { it.length > 1 }
            val puerta = if (on) Ip.texto(e.ip!!.puerta) else w?.second?.puerta ?: return null; val i = if (on) Motor.informacion() else emptyMap(); val bssid = i["bssid"].orEmpty(); val pm = i["puerta_mac"].orEmpty()
            val hosts = if (on) Motor.equipos().lineSequence().filter { '|' in it }.map { it.substringBefore('|') to it.substringAfter('|') }.toList() else emptyList()
            val hayPunto = on && bssid.isNotEmpty() && pm.isNotEmpty() && !hermano(bssid, pm); val puntoIp = if (hayPunto) hosts.firstOrNull { (d, m) -> d != puerta && hermano(m, bssid) }?.first else null
            val telMismo = w != null && w.second.puerta == puerta
            // Quién es el de la raíz: si el teléfono está en su misma casa por otra red, seguramente es la del módem
            val raiz = Conocidos.etiqueta(pm) ?: (if (!on) w?.second?.nombre else if (!hayPunto) e.red else w?.second?.nombre?.takeIf { telMismo && it != e.red }) ?: marca(pm)?.let { "Módem $it" } ?: "Tu módem"
            fun tramo(t: com.lalocf.wifidriver.red.Ping, menos: Float = 0f, yaPierde: Float = 0f) = Tramo(t.mediana?.let { (it - menos).coerceAtLeast(.1f) }, (t.perdidos - yaPierde).coerceAtLeast(0f))
            var aire: Tramo? = null; var cable: Tramo? = null; val linea: Tramo
            if (on) {
                val g = Medir.ping(puerta, 14, 70); val p = puntoIp?.let { Medir.ping(it, 14, 70) }?.takeIf { it.mediana != null }; val f = Medir.ping("1.1.1.1", 14, 70)
                if (p != null) { aire = tramo(p); cable = tramo(g, p.mediana ?: 0f, p.perdidos) } else aire = tramo(g); linea = tramo(f, g.mediana ?: 0f, g.perdidos)
            } else { val g = Medir.ping(puerta, 14, 70); val f = Medir.ping("1.1.1.1", 14, 70); linea = tramo(f, g.mediana ?: 0f, g.perdidos) }
            val aireTel = if (w == null) null else (w.second.puerta ?: puerta).let { d -> tramo(Medir.ping(d, 12, 70, if (on) w.first else null)) }
            val punto = if (hayPunto) Conocidos.etiqueta(bssid) ?: e.red else null; val donde = mapOf("linea" to "la línea de la compañía", "cable" to "el cable entre $raiz y ${punto ?: "el punto"}", "aire" to "el Wi-Fi entre ${punto ?: raiz} y el adaptador", "aireTel" to "el Wi-Fi del teléfono")
            var m = Mapa(raiz, pm, puerta, punto, bssid, if (on) e.red else null, w?.second, telMismo || !on, linea, cable, aire, aireTel, hosts.count { (d, x) -> d != puerta && d != puntoIp && !hermano(x, bssid) }, null, "")
            val gr = grados(m); val peor = gr.filter { it.value in 1..3 }.maxByOrNull { if (it.value == 3) 5 else it.value }
            val dice = when { peor == null -> "Todo va bien: ningún tramo se atora."; peor.value == 3 -> if (peor.key == "linea") "Tu casa está bien, pero no hay salida a internet. Eso es de la compañía." else "No contestó ${donde[peor.key]}."; peor.value == 2 -> "Se atora en ${donde[peor.key]}."; else -> "Va un poco cargado ${donde[peor.key]}, pero aguanta." }
            m = Mapa(m.raiz, m.raizMac, m.puerta, m.punto, m.puntoMac, m.red, m.tel, m.mismaRaiz, m.linea, m.cable, m.aire, m.aireTel, m.equipos, peor?.key, dice); ultimo = m; return m
        } catch (x: Exception) { Motor.anotar("tu red: $x"); return null } finally { midiendo = false }
    }
}
