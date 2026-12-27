package com.lalocf.wifidriver.motor

import com.lalocf.wifidriver.red.Medir
import com.lalocf.wifidriver.red.Resultado
import com.lalocf.wifidriver.red.Servidor
import com.lalocf.wifidriver.red.Servidores
import com.lalocf.wifidriver.red.Sondas
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Busca qué hace que el internet vaya más rápido o más lento. Cada vez que se le pide revisa un lugar
 * distinto y dice lo que encontró; al terminar con todos, empieza de nuevo. Solo mide y compara: no
 * cambia nada del módem ni se brinca el límite que ponga la compañía.
 */
object Detective {
    /** [grado]: 0 no es por aquí, 1 puede ser, 2 aquí hay algo. */
    class Pista(val lugar: Int, val titulo: String, val texto: String, val grado: Int, val datos: List<Pair<String, String>> = emptyList(), val t: Long = System.currentTimeMillis())
    private class Lugar(val nombre: String, val que: String, val f: () -> Pista)
    private val lugares = listOf(
        Lugar("El momento guardado", "Comparo el vuelo guardado con este momento", ::momento),
        Lugar("El Wi-Fi", "Mido el tramo entre el adaptador y el módem", ::wifi),
        Lugar("El tope", "Descargo con una conexión y luego con varias", ::tope),
        Lugar("El servidor", "Pruebo tres servidores distintos", ::servidor),
        Lugar("La hora", "Reviso a qué horas ha ido mejor", ::hora),
        Lugar("El tiempo encendido", "Comparo la velocidad con lo que llevaba encendido el módem", ::encendido),
        Lugar("El canal", "Reviso qué tan ocupado está y quién estorba", ::canal))
    val total get() = lugares.size
    fun nombre(i: Int) = lugares[i].nombre
    fun que(i: Int) = lugares[i].que
    /** El que toca revisar. */
    var sigue get() = Mem.n("detective", 0).coerceIn(0, lugares.lastIndex); private set(v) = Mem.pon("detective", v)
    val pistas = java.util.concurrent.CopyOnWriteArrayList<Pista>()
    @Volatile var corriendo = false; private set
    @Volatile private var vivo = false
    @Volatile var falla: String? = null; private set
    fun cancelar() { vivo = false }

    fun buscar(alTerminar: () -> Unit) {
        if (corriendo) return
        if (Motor.estado.fase != Fase.EN_LINEA) { falla = "Conecta el adaptador a tu módem para investigar."; alTerminar(); return }
        if (sigue == 0) pistas.clear()
        corriendo = true; vivo = true; falla = null; val i = sigue
        thread(name = "detective") {
            val r = runCatching { lugares[i].f() }; Motor.enPrincipal {
                corriendo = false; val p = r.getOrNull()
                if (p != null && vivo) { pistas.add(0, p); sigue = (i + 1) % lugares.size; archivar(i == 0); Motor.anotar("detective: ${p.titulo}") } else if (vivo) { falla = "No se pudo revisar: ${r.exceptionOrNull()?.message ?: "falló la medición"}. Inténtalo otra vez."; Motor.anotar("detective: ${r.exceptionOrNull()}") }
                alTerminar()
            }
        }
    }

    /** Una vuelta completa es un solo archivo, que va creciendo con cada lugar. */
    private var archivo = 0L; private var empezo = 0L
    private fun archivar(primero: Boolean) {
        if (primero || archivo == 0L) { archivo = Archivos.nuevoId(); empezo = System.currentTimeMillis() }; val v = pistas.toList().asReversed(); val f = v.filter { it.grado == 2 }
        Archivos.guardar(Archivos.CAUSA, "¿Por qué cambió la velocidad?", if (f.isEmpty()) "Nada raro en ${v.size} de ${lugares.size} lugares" else f.joinToString(". ") { it.titulo }, v.flatMap { p -> listOf(lugares[p.lugar].nombre to "${p.titulo}. ${p.texto}") + p.datos }, empezo, System.currentTimeMillis(), Motor.estado.red, null, false, archivo)
    }

    // ---- los lugares ----
    private fun n(x: Float) = if (x < 10) "%.1f".format(x) else "%.0f".format(x)
    private val fecha get() = SimpleDateFormat("EEEE d, h:mm a", Locale("es", "MX"))
    fun largo(s: Long) = when { s <= 0 -> "no lo dice"; s < 3600 -> "${s / 60} min"; s < 86400 -> "${s / 3600} h ${s % 3600 / 60} min"; else -> "${s / 86400} días ${s % 86400 / 3600} h" }

    private fun momento(): Pista {
        val m = Caja.momentos().firstOrNull { it.optString("red") == Motor.estado.red } ?: return Pista(0, "Todavía no hay un momento guardado", "La caja negra apenas está aprendiendo cómo va tu internet. La próxima vez que corra mucho más de lo normal guarda todo lo que estaba puesto y aquí te digo qué era distinto. Lo de antes de instalar esta versión no quedó registrado.", 0, listOf("Lo normal de esta red" to Caja.normal().let { if (it > 0) "${n(it)} Mbps" else "aprendiendo" }))
        Motor.mirarRouter(); Thread.sleep(2500); val a = Caja.fotoDeAhora(); val v = ArrayList<Pair<String, String>>(); val cambios = ArrayList<String>()
        fun x(k: String, nombre: String, texto: (JSONObject) -> String, distinto: (Int, Int) -> Boolean = { p, q -> p != q }) { val p = m.optInt(k, -1); val q = a.optInt(k, -1); val si = distinto(p, q); v += nombre to if (texto(m) == texto(a)) "igual, ${texto(a)}" else "${texto(m)} → ${texto(a)}"; if (si) cambios += nombre.lowercase() }
        v += "Cuándo" to fecha.format(Date(m.getLong("t"))); v += "Velocidad" to "${n(m.optDouble("tope", m.getDouble("mbps")).toFloat())} Mbps, lo normal eran ${n(m.getDouble("normal").toFloat())}"
        x("canal", "Canal", { "${it.optInt("canal")}" }); x("ancho", "Ancho", { "${it.optInt("ancho")} MHz" }); x("enlace", "Enlace", { "${it.optInt("enlace")} Mbps" }) { p, q -> abs(p - q) > maxOf(p, q) * .3f }
        x("senal", "Señal", { "${it.optInt("senal")} dBm" }) { p, q -> abs(p - q) >= 8 }; x("ocupado", "Canal ocupado", { it.optInt("ocupado").let { o -> if (o < 0) "sin dato" else "$o %" } }) { p, q -> p >= 0 && q >= 0 && abs(p - q) >= 20 }
        x("calor", "Temperatura", { "${it.optInt("calor")} °C" }) { p, q -> abs(p - q) >= 15 }
        if (listOf("solo20", "ajusteGen", "potencia", "mtu", "dns").any { m.opt(it) != a.opt(it) }) { cambios += "los ajustes de la app"; v += "Ajustes de la app" to "cambiaron" } else v += "Ajustes de la app" to "iguales"
        val e = m.optLong("encendido"); v += "Módem encendido" to "${largo(e)} → ${largo(a.optLong("encendido"))}"; val reinicio = e > 0 && a.optLong("encendido") in 1 until e; if (reinicio) cambios += "el módem se reinició"
        return if (cambios.isEmpty()) Pista(0, "Todo está igual que en ese momento", "Canal, ancho, señal y ajustes coinciden. Entonces el cambio no fue del Wi-Fi ni de la app, sino del internet que recibe el módem.", 1, v)
        else Pista(0, "Esto era distinto: ${cambios.joinToString(", ")}", "Que algo sea distinto no prueba que haya sido la causa, pero son los primeros sospechosos. Los demás lugares ayudan a descartarlos.", 2, v)
    }

    private fun capacidad() = Motor.estado.mbps * .55f
    private fun medida() = Resultado.guardados().firstOrNull { it.red.startsWith("Adaptador") }?.bajada ?: 0f
    private fun wifi(): Pista {
        val e = Motor.estado; val ip = e.ip ?: error("se perdió la conexión"); Motor.mirarRouter(); val p = Medir.ping(Ip.texto(ip.puerta), 30, 90) { vivo }; val c = capacidad(); val i = maxOf(Caja.normal(), medida())
        val d = listOf("Señal" to "${e.senal} dBm", "Enlace" to "${e.mbps} Mbps en ${e.ancho} MHz", "Aguanta de verdad" to "unos ${n(c)} Mbps", "Tu internet da" to if (i > 0) "${n(i)} Mbps" else "sin medir", "Ping al módem" to "${p.mediana?.let(::n) ?: "-"} ms, varía ${n(p.variacion)}", "Se pierde" to "${n(p.perdidos)} %")
        return if (p.perdidos > 5 || p.variacion > 25) Pista(1, "El Wi-Fi tropieza", "Se pierden o se retrasan paquetes antes de llegar al módem. Acércate, sube las antenas o cambia de canal: eso sí te puede dar más velocidad.", 2, d)
        else if (i > 0 && c > i * 2) Pista(1, "No es el Wi-Fi", "Este tramo aguanta más del doble de lo que te da tu internet, así que no es lo que te frena.", 0, d)
        else if (c in .1f..40f) Pista(1, "El Wi-Fi va justo", "El enlace da poco margen. En «20 o 40 MHz» y «Mapa de señal» puedes ver cómo subirlo.", 2, d) else Pista(1, "El Wi-Fi está bien", "La señal llega limpia y sin perder paquetes.", 0, d)
    }

    private fun cercanos(k: Int): List<Servidor> = Servidores.cercanos().take(k).ifEmpty { error("ningún servidor de medición contestó") }
    /** Qué tanto brinca: 0 es una línea recta. */
    private fun brinco(v: List<Float>): Float { if (v.size < 4) return 1f; val m = v.average(); return if (m <= 0) 1f else (sqrt(v.sumOf { (it - m) * (it - m) } / v.size) / m).toFloat() }
    private fun tope(): Pista {
        val s = cercanos(1).first(); val v1 = Medir.tramos(s, 1, 8000) { vivo }; val v6 = Medir.tramos(s, 6, 9000) { vivo }; val a = Medir.parejo(v1); val b = Medir.parejo(v6); if (b <= 0f) error("no llegaron datos")
        // Se promedia de a segundo: los paquetes llegan en montoncitos y eso no cuenta como cambio
        val k = brinco(v6.chunked(4).filter { it.size == 4 }.map { it.average().toFloat() }); val c = capacidad(); val d = listOf("Con 1 conexión" to "${n(a)} Mbps", "Con 6 conexiones" to "${n(b)} Mbps", "Qué tanto cambió" to "${(k * 100).toInt()} %", "El Wi-Fi aguanta" to "unos ${n(c)} Mbps")
        return if (b > a * 1.4f && b > a + 1) Pista(2, "Con varias conexiones baja más", "Una sola conexión no llena tu internet. Baja tus archivos con Descargas, que usa varias a la vez.", 2, d)
        else if (k < .12f && c > b * 1.8f) Pista(2, "Hay un tope de ${n(b)} Mbps", "La velocidad se queda casi en línea recta aunque el Wi-Fi podría con más. Así se ve un límite puesto por la compañía. Si te prometieron más que esto, el reporte de «Tu paquete» sirve para reclamarlo.", 2, d)
        else Pista(2, "No se ve un tope fijo", "La velocidad sube y baja sola. Eso pasa cuando la antena de la compañía reparte entre mucha gente o cambia la señal del módem.", 1, d)
    }
    private fun servidor(): Pista {
        val v = cercanos(3).map { s -> s to Medir.parejo(Medir.tramos(s, 4, 6500) { vivo }) }; val m = v.maxOf { it.second }; if (m <= 0f) error("no llegaron datos")
        val d = v.map { (s, x) -> s.nombre.substringBefore('(').trim() to "${n(x)} Mbps" }
        return if (v.minOf { it.second } < m * .6f) Pista(3, "Depende del servidor", "Unos servidores te dan bastante más que otros. Si una descarga va lenta, puede ser el sitio y no tu internet: prueba otro enlace.", 2, d) else Pista(3, "No es el servidor", "Todos dan parecido, así que lo que te limita está de tu lado: el módem o la compañía.", 0, d)
    }
    private fun hh(h: Int) = "${if (h % 12 == 0) 12 else h % 12} ${if (h < 12) "am" else "pm"}"
    private fun hora(): Pista {
        val v = Caja.porHora(Caja.leer(Motor.estado.red)); val c = v.indices.filter { v[it] != null }
        if (c.size < 8) return Pista(4, "Faltan datos para comparar horas", "La caja negra lleva ${if (c.size == 1) "una hora distinta" else "${c.size} horas distintas"} con descargas. Con 8 ya puedo decirte cuáles van mejor.", 0)
        val o = c.sortedByDescending { v[it] }; val m = v[o.first()]!!; val p = v[o.last()]!!; val d = o.take(3).map { "Mejor, ${hh(it)}" to "${n(v[it]!!)} Mbps" } + o.takeLast(2).map { "Peor, ${hh(it)}" to "${n(v[it]!!)} Mbps" }
        return if (m > p * 1.5f) Pista(4, "La hora importa", "A las ${hh(o.first())} te ha dado ${n(m)} Mbps y a las ${hh(o.last())} solo ${n(p)}. Deja las descargas grandes «a buena hora».", 2, d) else Pista(4, "No es la hora", "A todas horas da parecido.", 0, d)
    }
    private fun encendido(): Pista {
        val v = Caja.leer(Motor.estado.red).filter { it.encendido > 0 && it.tope > .5f }; val g = listOf("Menos de 1 h" to (0L..3_599L), "De 1 a 4 h" to (3_600L..14_399L), "De 4 a 12 h" to (14_400L..43_199L), "Más de 12 h" to (43_200L..Long.MAX_VALUE))
        // De cada rato encendido cuenta lo mejor de cada media hora, para que un minuto flojo no lo baje
        val r = g.mapNotNull { (t, q) -> val x = v.filter { it.encendido in q }.groupBy { it.t / 1_800_000 }.values.map { w -> w.maxOf { it.tope } }; if (x.size < 3) null else Triple(t, x.sorted()[x.size / 2], x.size) }
        val ya = "Módem encendido ahora" to largo(Caja.encendido()); if (Caja.encendido() == 0L && v.isEmpty()) return Pista(5, "Tu módem no dice cuánto lleva encendido", "El reloj que manda en sus avisos viene vacío, así que esto no se puede comparar.", 0)
        if (r.size < 2) return Pista(5, "Faltan ratos para comparar", "Necesito verlo descargando recién encendido y también después de varias horas. Sigue usándolo normal y vuelve en unos días.", 0, listOf(ya))
        val mas = r.maxOf { it.second }; val m = r.first { it.second >= mas * .9f }; val p = r.minByOrNull { it.second }!!; val d = r.map { it.first to "${n(it.second)} Mbps, ${it.third} ratos" } + ya
        return if (m.second > p.second * 1.4f) Pista(5, "El tiempo encendido influye", "Encendido ${m.first.replaceFirstChar(Char::lowercase)}, tu módem ha dado ${n(m.second)} Mbps; encendido ${p.first.replaceFirstChar(Char::lowercase)}, ${n(p.second)}. Puede ser coincidencia con la hora: revisa también ese lugar.", 2, d) else Pista(5, "No depende del tiempo encendido", "Da parecido recién prendido que después de horas.", 0, d)
    }
    private fun canal(): Pista {
        Motor.mirar(true); try {
            Motor.buscar(); repeat(24) { if (vivo) Thread.sleep(500) }; val i = Motor.informacion(); val e = Motor.estado; val c = canalDe(e.frecuencia); val o = i["ocupado"]?.toIntOrNull() ?: -1
            val v = e.antenas.filter { it.bssid != i["bssid"] && it.frecuencia < 3000 && abs(it.canal - c) <= 4 && it.senal > -85 }; val mejor = listOf(1, 6, 11).minByOrNull { k -> e.antenas.filter { it.bssid != i["bssid"] && abs(it.canal - k) <= 4 }.sumOf { (it.senal + 95).coerceAtLeast(0) } }
            val d = listOf("Tu canal" to "$c", "Ocupado" to if (o < 0) "sin dato" else "$o %", "Redes encimadas" to "${v.size}", "El más libre" to "$mejor")
            return if (o > 60 || v.count { it.senal > -65 } >= 2) Pista(6, "Tu canal está lleno", "Hay vecinos usando el mismo pedazo de aire." + if (mejor != c) " El $mejor está más libre: puedes cambiarlo en la página del módem." else " Y es el más libre que hay.", 2, d) else Pista(6, "El canal está tranquilo", "Hay lugar de sobra, no es lo que te frena.", 0, d)
        } finally { Motor.mirar(false) }
    }
}
