package com.lalocf.wifidriver.motor

import android.os.SystemClock
import com.lalocf.wifidriver.red.Eco
import com.lalocf.wifidriver.red.Medir
import com.lalocf.wifidriver.red.Ping
import com.lalocf.wifidriver.red.Sondas
import com.lalocf.wifidriver.red.Web
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.abs

private fun enLinea() = Motor.estado.fase == Fase.EN_LINEA
private fun raya(x: Float) = if (x.isNaN()) 0.0 else x.toDouble()

// ------------------------------------------------------------------ 135. Resumen de la partida
/** Mientras juegas apunta el ping cada segundo; al cerrar dice cómo estuvo, a qué minuto brincó y por qué. */
object Partidas {
    class Brinco(val seg: Int, val dura: Int, val peor: Float, val porque: String)
    class Partida(val t: Long, val paquete: String, val juego: String, val segundos: Int, val ping: Float, val varia: Float, val pierde: Float, val nota: Int, val brincos: List<Brinco>, val por: String, val curva: FloatArray) {
        fun json() = JSONObject().put("t", t).put("p", paquete).put("j", juego).put("s", segundos).put("m", raya(ping)).put("v", raya(varia)).put("x", raya(pierde)).put("n", nota).put("q", por).put("b", JSONArray().apply { brincos.take(30).forEach { put(JSONObject().put("s", it.seg).put("d", it.dura).put("p", raya(it.peor)).put("c", it.porque)) } }).put("c", curva.joinToString(" ") { if (it.isNaN()) "-" else "%.0f".format(java.util.Locale.ROOT, it) })
        companion object { fun de(o: JSONObject) = Partida(o.getLong("t"), o.getString("p"), o.getString("j"), o.getInt("s"), o.getDouble("m").toFloat(), o.getDouble("v").toFloat(), o.getDouble("x").toFloat(), o.getInt("n"), o.getJSONArray("b").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { b -> Brinco(b.getInt("s"), b.getInt("d"), b.getDouble("p").toFloat(), b.getString("c")) } } }, o.optString("q"), o.getString("c").split(' ').filter { it.isNotEmpty() }.map { if (it == "-") Float.NaN else it.toFloat() }.toFloatArray()) }
    }
    class Segundo(val modem: Float?, val juego: Float?, val baja: Long, val mayor: Int, val suyo: Long)
    var encendido get() = Mem.b("partidas", true); set(v) { Mem.pon("partidas", v); revisar() }
    var avisar get() = Mem.b("partidasAvisa", true); set(v) = Mem.pon("partidasAvisa", v)
    @Volatile private var viva: Any? = null; val corre get() = viva != null; private val van = ArrayList<Segundo>(); @Volatile var de = ""; private set
    fun vivos(n: Int): List<Segundo> = synchronized(van) { van.takeLast(n) }
    val alTerminar = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    var todas: List<Partida> get() = runCatching { JSONArray(Mem.s("partidasDe") ?: "[]").let { a -> (0 until a.length()).map { Partida.de(a.getJSONObject(it)) } } }.getOrDefault(emptyList()); private set(v) = Mem.pon("partidasDe", JSONArray().apply { v.take(40).forEach { put(it.json()) } }.toString())
    fun borrar() { todas = emptyList() }
    fun revisar() {
        val k = Juego.jugando; val si = encendido && enLinea() && k != null
        if (si && viva == null) { val yo = Any(); viva = yo; val n = Juego.nombre(Extras.app) ?: k!!; de = n; val uid = runCatching { Extras.app.packageManager.getApplicationInfo(k!!, 0).uid }.getOrDefault(-1); thread(name = "partida") { correr(yo, k!!, n, uid) } } else if (!si) viva = null
    }
    private fun correr(yo: Any, k: String, n: String, uid: Int) {
        synchronized(van) { van.clear() }; val t0 = System.currentTimeMillis(); val puerta = Motor.estado.ip?.let { Ip.texto(it.puerta) }; var a: Eco? = null; var b: Eco? = null; var hacia = "1.1.1.1"; var calla = 0; var antes = Motor.gastos().associate { it.uid to it.bajada + it.subida }; val por = camino(k)
        try { while (viva === yo) {
            val t = SystemClock.elapsedRealtime(); val s = synchronized(van) { van.size }
            // El servidor del propio juego, si contesta a un ping
            if (s == 20 || s == 60) { destino(k, uid)?.let { ip -> if (hacia == "1.1.1.1") runCatching { Eco(ip).use { e -> if ((1..3).count { e.medir(700) != null } >= 2) { hacia = ip; calla = 0; b?.close(); b = null } } } } }
            if (a == null && puerta != null) a = runCatching { Eco(puerta) }.getOrNull(); if (b == null && calla < 5) b = runCatching { Eco(hacia) }.getOrNull(); val m = runCatching { a?.medir(400) }.getOrNull(); // Donde el ping está bloqueado, se mide lo que tarda en abrir una conexión
            val x = if (calla >= 5) Sondas.tcp(hacia, 443, 900) else runCatching { b?.medir(900) }.getOrNull().also { if (it != null) calla = -999_999 else if (++calla == 5) { b?.close(); b = null; synchronized(van) { van.clear() } } }
            val g = Motor.gastos(); val ahora = g.associate { it.uid to it.bajada + it.subida }; val d = ahora.mapValues { (u, v) -> v - (antes[u] ?: v) }; antes = ahora; val mas = d.filterKeys { it != uid }.maxByOrNull { it.value }
            synchronized(van) { van += Segundo(m, x, Motor.estado.bajadaPs, if ((mas?.value ?: 0) > 60_000) mas!!.key else -1, mas?.value ?: 0); if (van.size > 14_400) van.removeAt(0) }
            Thread.sleep((1000 - (SystemClock.elapsedRealtime() - t)).coerceIn(50, 1000))
        } } catch (_: InterruptedException) {} finally { a?.close(); b?.close(); if (viva === yo) viva = null }
        // El modo juego tarda 15 segundos en saber que se acabó: esos no cuentan
        val v = synchronized(van) { van.toList() }.dropLast(14); if (v.size < 60) return; if (v.count { it.juego != null } < v.size / 10) { Motor.anotar("partida: $n, no hubo con qué medirla"); return }
        val p = resumen(t0, k, n, v, por) { Apps.de(Extras.app, it).nombre }; todas = listOf(p) + todas; Motor.anotar("partida: $n, ${p.segundos} s, ${p.ping} ms, nota ${p.nota}")
        Archivos.guardar(Archivos.PING, "Partida de $n", "Nota ${p.nota} · ${"%.0f".format(p.ping)} ms · ${p.brincos.size} brincos", listOf("Duró" to com.lalocf.wifidriver.ui.tiempo(p.segundos.toLong()), "Ping" to "%.0f ms".format(p.ping), "Varía" to "%.0f ms".format(p.varia), "Se perdió" to "%.1f %%".format(p.pierde), "Por dónde" to por) + p.brincos.take(20).map { "Minuto ${it.seg / 60}:${"%02d".format(it.seg % 60)}" to "${"%.0f".format(it.peor)} ms. ${it.porque}" }, t0, t0 + v.size * 1000L, curva = Curva(1f, listOf("Ping", "Ping al módem"), listOf(FloatArray(v.size) { v[it].juego ?: Float.NaN }, FloatArray(v.size) { v[it].modem ?: Float.NaN })), solo = true)
        Motor.enPrincipal { alTerminar.forEach { it() }; if (avisar && p.segundos >= 120) Portero.decir("Tu partida de $n: ${p.nota} de 10", "${com.lalocf.wifidriver.ui.tiempo(p.segundos.toLong())}, ${"%.0f".format(p.ping)} ms" + if (p.brincos.isEmpty()) ", sin brincos." else ", ${p.brincos.size} ${if (p.brincos.size == 1) "brinco" else "brincos"}. Casi siempre: ${p.brincos.groupBy { it.porque }.maxByOrNull { it.value.size }!!.key}", "Mis partidas") }
    }
    /** La dirección con la que más habla el juego, sin contar lo de las páginas. */
    fun destino(k: String, uid: Int): String? { val d = Motor.destinos(uid).filter { it.hace < 30 && it.ip.isNotEmpty() }.maxByOrNull { it.subida }?.ip; if (d != null) Mem.pon("srvIp_$k", d); return d ?: Mem.s("srvIp_$k") }
    private fun camino(k: String): String { val m = if (VpnApps.encendido) VpnApps.mapa[k] else null; val s = if (m == VpnApps.SIN) null else Vpn.lista.firstOrNull { it.id == (m ?: if (Vpn.puesta) Vpn.escogido else 0L) }; return "${Motor.estado.red}${if (s != null) ", con ${s.nombre}" else ""}${if (Doble.puesto) ", por los dos lados" else ""}" }
    /** Las cuentas, aparte para poder probarlas. */
    fun resumen(t: Long, k: String, n: String, v: List<Segundo>, por: String, nombre: (Int) -> String): Partida {
        val x = v.mapNotNull { it.juego }.sorted(); val med = if (x.isEmpty()) 900f else x[x.size / 2]; val m = v.mapNotNull { it.modem }.sorted().let { if (it.isEmpty()) 5f else it[it.size / 2] }; val dif = v.zipWithNext().mapNotNull { (a, b) -> if (a.juego != null && b.juego != null) abs(a.juego - b.juego) else null }; val varia = if (dif.isEmpty()) 0f else dif.average().toFloat(); val pierde = v.count { it.juego == null } * 100f / v.size
        val malo = maxOf(med * 1.8f, med + 45); val b = ArrayList<Brinco>(); var i = 0
        while (i < v.size) { if ((v[i].juego ?: 999f) < malo) { i++; continue }; var f = i; var bien = 0; var j = i; while (j < v.size && bien < 3) { if ((v[j].juego ?: 999f) >= malo) { f = j; bien = 0 } else bien++; j++ }
            val r = v.subList(i, f + 1); val aire = r.count { (it.modem ?: 400f) > m * 3 + 30 }; val otra = r.filter { it.mayor >= 0 }.groupBy { it.mayor }.maxByOrNull { q -> q.value.sumOf { it.suyo } }?.key
            b += Brinco(i, f - i + 1, r.maxOf { it.juego ?: 999f }, when { otra != null -> "${nombre(otra)} estaba usando internet."; aire * 2 >= r.size -> "Fue el Wi-Fi: el módem tardó en contestar."; r.all { it.juego == null } && r.size >= 4 -> "Tu internet se cortó un momento."; else -> "Venía de tu línea o del servidor, no de tu Wi-Fi." }); i = f + 1 }
        val nota = (10 - (med / 40).coerceAtMost(4f) - (varia / 12).coerceAtMost(2.5f) - pierde.coerceAtMost(3f) - (b.size * 600f / v.size).coerceAtMost(3f) * .6f).toInt().coerceIn(1, 10); val paso = maxOf(1, v.size / 240)
        return Partida(t, k, n, v.size, med, varia, pierde, nota, b, por, v.chunked(paso).map { c -> c.mapNotNull { it.juego }.maxOrNull() ?: Float.NaN }.toFloatArray())
    }
}

// ------------------------------------------------------------------ 136. El mejor camino para cada juego
/** Prueba directo y con cada servidor de tu VPN hasta el servidor de ese juego, y recuerda cuál dio menos espera. */
object MejorCamino {
    class Via(val id: Long, val nombre: String, val ms: Float, val varia: Float, val pierde: Float) { val sirve get() = ms < 900; val nota get() = ms + varia * 2 + pierde * 8 }
    class Mejor(val cuando: Long, val hacia: String, val vias: List<Via>) { val gana get() = vias.filter { it.sirve }.minByOrNull { it.nota } }
    /** Al medir, ponerlo de una vez si de verdad gana. */
    var solo get() = Mem.b("mejorSolo", false); set(v) = Mem.pon("mejorSolo", v)
    /** Repetir cada semana lo ya medido. */
    var semana get() = Mem.b("mejorSemana", false); set(v) = Mem.pon("mejorSemana", v)
    @Volatile var midiendo = ""; private set; @Volatile var avance = 0f; private set; @Volatile private var alto = false
    fun cancelar() { alto = true }
    fun de(k: String): Mejor? = Mem.s("mejor_$k")?.let { s -> runCatching { JSONObject(s).let { o -> Mejor(o.getLong("t"), o.getString("h"), o.getJSONArray("v").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { x -> Via(x.getLong("i"), x.getString("n"), x.getDouble("m").toFloat(), x.getDouble("v").toFloat(), x.getDouble("p").toFloat()) } } }) } }.getOrNull() }
    fun puesto(k: String): Long? = if (VpnApps.encendido) VpnApps.mapa[k] else null
    fun aplicar(k: String, id: Long?) { VpnApps.poner(k, if (id == VpnApps.SIN && !Vpn.puesta) null else id); if (id != null && !VpnApps.encendido) VpnApps.encendido = true; Motor.anotar("camino: $k va por $id") }
    private val ZONAS = listOf("US" to "us-east-1", "MX" to "mx-central-1", "CA" to "ca-central-1", "BR" to "sa-east-1", "GB" to "eu-west-2", "IE" to "eu-west-1", "DE" to "eu-central-1", "FR" to "eu-west-3", "JP" to "ap-northeast-1", "KR" to "ap-northeast-2", "SG" to "ap-southeast-1", "AU" to "ap-southeast-2", "IN" to "ap-south-1").toMap()
    /** Null si empezó, o qué falta. [fin] en el hilo principal. */
    fun medir(k: String, fin: (Mejor?, String) -> Unit): String? {
        if (midiendo.isNotEmpty()) return "Ya hay una medición en marcha."; if (!enLinea()) return "Conecta el adaptador a una red."; if (Juego.jugando != null) return "Termina tu partida primero."; val ip = Mem.s("srvIp_$k") ?: return "Todavía no sé con quién habla. Juega un minuto con el adaptador conectado y regresa."
        midiendo = "Buscando su servidor"; avance = 0f; alto = false
        thread(name = "camino") { var mal = ""; val r = runCatching { hazlo(ip) }.onFailure { Motor.anotar("camino: $it"); mal = "Se cortó la medición." }.getOrNull(); val bien = r?.takeIf { !alto && it.vias.any { v -> v.sirve } }; if (bien == null && mal.isEmpty() && !alto) mal = "No contestó por ningún lado."
            if (bien != null) Mem.pon("mejor_$k", JSONObject().put("t", bien.cuando).put("h", bien.hacia).put("v", JSONArray().apply { bien.vias.forEach { put(JSONObject().put("i", it.id).put("n", it.nombre).put("m", it.ms.toDouble()).put("v", it.varia.toDouble()).put("p", it.pierde.toDouble())) } }).toString())
            midiendo = ""; Motor.enPrincipal { if (bien != null && solo) conviene(k, bien)?.let { aplicar(k, it.id) }; fin(bien, mal) } }
        return null
    }
    /** Solo si gana por algo que se note contra lo que usa ahora. */
    fun conviene(k: String, m: Mejor): Via? { val g = m.gana ?: return null; val hoy = puesto(k) ?: if (Vpn.puesta) Vpn.escogido else VpnApps.SIN; val a = m.vias.firstOrNull { it.id == hoy }; return if (g.id != hoy && (a == null || !a.sirve || (a.nota - g.nota > 6 && g.nota < a.nota * .92f))) g else null }
    private fun via(id: Long, n: String, f: (Int) -> Float?): Via { val v = (0 until 12).map { if (alto) null else { val x = f(it); Thread.sleep(60); x } }; val p = Ping(v); return Via(id, n, p.mediana ?: 999f, p.variacion, p.perdidos) }
    private fun hazlo(ip: String): Mejor {
        runCatching { Paises.cargar(Extras.app) }; val s = Vpn.lista; val total = s.size + 1f; val red = ip.substringBeforeLast('.')
        // Muchos servidores de juegos no contestan a un ping: se prueba a su vecino, y si no, al centro de datos de su país
        val h = listOf(ip, "$red.1", "$red.254").firstOrNull { x -> (0..2).count { Motor.vpnEco(-1, Presenta.entero(x), 800) != null } >= 2 }; val vias = ArrayList<Via>(); val que: String
        if (h != null) {
            que = if (h == ip) "su servidor" else "un vecino de su servidor"; val n = Presenta.entero(h); midiendo = "Directo"; vias += via(VpnApps.SIN, "Directo, sin VPN") { Motor.vpnEco(-1, n) }; avance = 1 / total
            s.forEachIndexed { i, x -> if (!alto) { midiendo = x.nombre; vias += Vpn.conTunel(x) { t -> via(x.id, x.nombre) { Motor.vpnEco(t, n) } } ?: Via(x.id, x.nombre, 999f, 0f, 100f); avance = (i + 2) / total } }
        } else {
            val c = Paises.de(ip); val z = ZONAS[c?.codigo] ?: "us-east-1"; que = "el centro de datos de ${if (c?.codigo in ZONAS) c!!.nombre else "Virginia"}"; val host = java.net.InetAddress.getByName("dynamodb.$z.amazonaws.com").hostAddress!!; val yo = android.os.Process.myUid()
            try { midiendo = "Directo"; VpnApps.conPropia(yo, -1); vias += via(VpnApps.SIN, "Directo, sin VPN") { Sondas.tcp(host, 443, 1500) }; avance = 1 / total
                s.forEachIndexed { i, x -> if (!alto) { midiendo = x.nombre; vias += Vpn.conTunel(x) { t -> VpnApps.conPropia(yo, t); via(x.id, x.nombre) { Sondas.tcp(host, 443, 1500) } } ?: Via(x.id, x.nombre, 999f, 0f, 100f); avance = (i + 2) / total } } } finally { VpnApps.conPropia(yo, null) }
        }
        return Mejor(System.currentTimeMillis(), que, vias)
    }
    fun semanal() { if (!semana || midiendo.isNotEmpty() || Juego.jugando != null || !enLinea() || Motor.estado.bajadaPs > 60_000) return; val k = Mem.p.all.keys.filter { it.startsWith("mejor_") }.map { it.removePrefix("mejor_") }.firstOrNull { (de(it)?.cuando ?: 0) < System.currentTimeMillis() - 7 * 86_400_000L } ?: return; medir(k) { _, _ -> } }
}

// ------------------------------------------------------------------ 134. ¿Alcanza para esto?
/** Mide unos segundos y dice qué se puede hacer ahora mismo, en qué calidad y por cuál lado. */
object Alcanza {
    /** Mbps que piden, y la espera, la variación y la pérdida que aguantan. */
    class Cosa(val nombre: String, val niveles: List<Pair<String, Float>>, val sube: Float = .3f, val ping: Float = 999f, val varia: Float = 999f, val pierde: Float = 10f)
    val COSAS = listOf(Cosa("Película o serie", listOf("4K" to 20f, "Full HD" to 6f, "HD" to 3.5f, "SD" to 1.5f)), Cosa("YouTube", listOf("4K" to 20f, "1440p" to 10f, "1080p" to 5.5f, "720p" to 2.8f, "480p" to 1.2f)), Cosa("Partida en línea", listOf("bien" to 1f), .4f, 110f, 25f, 2f), Cosa("Videollamada", listOf("HD" to 3f, "normal" to 1.2f), 1.2f, 220f, 45f, 3f),
        Cosa("Transmitir en vivo", listOf("bien" to 2f), 5f, 300f, 80f, 2f), Cosa("Jugar en la nube", listOf("Full HD" to 20f, "HD" to 10f), .5f, 70f, 15f, 1f), Cosa("Música y mensajes", listOf("bien" to .4f)))
    class Lado(val nombre: String, val baja: Float, val sube: Float?, val ping: Ping)
    /** [grado] 2 sí, 1 justo, 0 no. */
    class Dicho(val cosa: Cosa, val grado: Int, val nivel: String, val lado: Lado?, val porque: String)
    fun juzga(c: Cosa, l: Lado): Dicho {
        val p = l.ping; val ms = p.mediana ?: 999f; val niv = c.niveles.firstOrNull { l.baja >= it.second * 1.15f }; val justo = niv ?: c.niveles.last().takeIf { l.baja >= it.second * .85f }
        val malo = when { ms > c.ping * 1.5f -> "la espera es de ${"%.0f".format(ms)} ms"; p.variacion > c.varia * 1.6f -> "brinca mucho: ${"%.0f".format(p.variacion)} ms"; p.perdidos > c.pierde * 2 -> "se pierde el ${"%.0f".format(p.perdidos)} %"; l.sube != null && l.sube < c.sube * .7f -> "subes a ${com.lalocf.wifidriver.ui.mbps(l.sube)} Mbps y pide ${com.lalocf.wifidriver.ui.mbps(c.sube)}"; justo == null -> "pide ${com.lalocf.wifidriver.ui.mbps(c.niveles.last().second)} Mbps y hay ${com.lalocf.wifidriver.ui.mbps(l.baja)}"; else -> null }
        if (malo != null) return Dicho(c, 0, "", l, malo.replaceFirstChar(Char::uppercase) + ".")
        val medio = when { niv == null -> "va al límite"; ms > c.ping -> "${"%.0f".format(ms)} ms de espera"; p.variacion > c.varia -> "a ratos brinca"; p.perdidos > c.pierde -> "se pierde algo"; l.sube != null && l.sube < c.sube -> "la subida va justa"; else -> null }
        return Dicho(c, if (medio == null) 2 else 1, justo!!.first, l, if (medio == null) "" else medio.replaceFirstChar(Char::uppercase) + ".")
    }
    /** Si dan lo mismo, el primero, que es el adaptador: no gasta datos. Lo que pide subir bastante solo se promete del lado en el que se midió. */
    fun mejor(c: Cosa, l: List<Lado>) = l.filter { c.sube < 1f || it.sube != null }.ifEmpty { l }.map { juzga(c, it) }.sortedWith(compareByDescending<Dicho> { it.grado }.thenBy { d -> d.cosa.niveles.indexOfFirst { it.first == d.nivel } }.thenBy { if (c.ping < 200) ((it.lado!!.ping.mediana ?: 999f) / 25).toInt() else 0 }).first()
    @Volatile var corre = false; private set; @Volatile var dice = ""; private set; @Volatile var ultimo: Pair<Long, List<Lado>>? = null; private set
    @Volatile private var alto = false
    fun cancelar() { alto = true; if (Tope.corriendo) Tope.cancelar() }
    /** Null si empezó. */
    fun medir(conTelefono: Boolean, fin: (List<Lado>, String) -> Unit): String? {
        if (corre || Tope.corriendo) return "Ya hay una medición en marcha."; if (!enLinea()) return "Conecta el adaptador a una red."; val red = if (conTelefono) Puente.red else null; corre = true; dice = "Midiendo la espera"; alto = false
        thread(name = "alcanza") {
            val p1 = Medir.ping("1.1.1.1", 20, 100); val p2 = red?.let { Medir.ping("1.1.1.1", 20, 100, it) }; dice = "Midiendo la subida"; val sube = runCatching { subida() }.onFailure { Motor.anotar("alcanza: $it") }.getOrNull(); dice = "Midiendo la bajada"; if (alto) { Motor.enPrincipal { corre = false; dice = ""; fin(emptyList(), "") }; return@thread }
            Motor.enPrincipal { val si = Tope.empezar(if (red != null) listOf(Suma.ADAPTADOR, Suma.TELEFONO) else listOf(Suma.ADAPTADOR), 5) { v, mal ->
                val l = listOfNotNull(v.firstOrNull { it.camino == Suma.ADAPTADOR }?.let { Lado("Adaptador", it.prom, sube, p1) }, v.firstOrNull { it.camino == Suma.TELEFONO }?.let { Lado(if (Suma.conDatos) "Datos móviles" else "Wi-Fi del teléfono", it.prom, null, p2 ?: p1) }); corre = false; dice = ""; if (l.isNotEmpty()) ultimo = System.currentTimeMillis() to l; fin(l, mal) }; if (!si) { corre = false; dice = ""; fin(emptyList(), "No se pudo medir ahora.") } }
        }; return null
    }
    /** Lo que tarda en llegar allá, no en salir de aquí: se espera la respuesta. */
    private fun subida(): Float { val n = 1_500_000; val b = ByteArray(n).also { java.util.Random().nextBytes(it) }; val t = System.nanoTime(); Web.abrir("https://speed.cloudflare.com/__up", 15_000).run { try { requestMethod = "POST"; doOutput = true; setFixedLengthStreamingMode(n); outputStream.use { it.write(b) }; responseCode } finally { disconnect() } }; return n * 8f / ((System.nanoTime() - t) / 1000f) }
    /** Lo que esta red suele dar a esta hora, para saber si aguantará. Fuera del hilo principal. */
    fun aEstaHora(): Pair<Float, Float>? { val v = Caja.porHora(Caja.leer(Motor.estado.red)); val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY); val a = v[h] ?: return null; return a to (v[(h + 1) % 24] ?: return null) }
}
