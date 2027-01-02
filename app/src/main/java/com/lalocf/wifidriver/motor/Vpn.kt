package com.lalocf.wifidriver.motor

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.concurrent.thread

/**
 * La VPN de la persona (Proton u otra que use WireGuard), adentro de la nuestra. Android solo deja una a la vez, así que la app
 * se conecta ella misma con el archivo que da Proton: todo sale cifrado hasta su servidor, por el adaptador o por el teléfono.
 */
object Vpn {
    const val LIBRE = 0; const val VIRUS = 1; const val ANUNCIOS = 2; const val RASTREO = 3; const val TODO_JUNTO = 4
    val TIPOS = listOf("Sin filtros", "Contra virus", "Sin anuncios", "Sin rastreo", "Con todo")
    /** [puerto]: su archivo trae encendido el abrir puertos. */
    class Servidor(val id: Long, val nombre: String, val donde: String, val tipo: Int, val puerto: Boolean) { val ms get() = Mem.n("vpnMs_$id", 0); val mbps get() = Mem.n("vpnKbps_$id", 0) / 1000f }
    class Conf(val privada: ByteArray, val publica: ByteArray, val junta: ByteArray, val ip: String, val dns: String, val servidor: String, val puerto: Int, val latido: Int)
    private lateinit var app: Context
    fun iniciar(c: Context) { if (::app.isInitialized) return; app = c.applicationContext; Motor.preparaVpn = Puente::prepara; revisarTipos() }

    // ---- los servidores guardados ----
    var lista: List<Servidor>
        get() = runCatching { JSONArray(Mem.s("vpnLista") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Servidor(o.getLong("i"), o.getString("n"), o.getString("d"), o.optInt("t", LIBRE), o.optBoolean("p")) } } } }.getOrDefault(emptyList())
        private set(v) = Mem.pon("vpnLista", JSONArray().apply { v.forEach { put(JSONObject().put("i", it.id).put("n", it.nombre).put("d", it.donde).put("t", it.tipo).put("p", it.puerto)) } }.toString())
    fun parece(t: String) = Regex("(?im)^\\s*\\[Interface]").containsMatchIn(t) && Regex("(?im)^\\s*PublicKey\\s*=").containsMatchIn(t)
    /** Proton apunta en comentarios lo que se escogió al crear el archivo. */
    private fun opcion(t: String, cual: String) = Regex("(?im)^\\s*#\\s*${Regex.escape(cual)}\\s*=\\s*(\\S+)").find(t)?.groupValues?.get(1)
    fun tipoDe(t: String) = when (opcion(t, "NetShield")) { "2" -> TODO_JUNTO; "1" -> VIRUS; else -> LIBRE }
    private fun abre(t: String) = opcion(t, "NAT-PMP (Port Forwarding)") == "on"
    /** Los que se guardaron antes de que la app supiera de tipos. */
    private fun revisarTipos() { if (Mem.b("vpnTipos", false)) return; thread(name = "vpnTipos") { runCatching { lista = lista.map { s -> val t = Guardado(app).secreto("vpn_${s.id}") ?: return@map s; Servidor(s.id, s.nombre, s.donde, tipoDe(t), abre(t)) } }; Mem.pon("vpnTipos", true) } }
    private fun leer(t: String): Conf {
        val m = HashMap<String, String>(); var parte = ""; t.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.forEach { l -> if (l.startsWith("[")) parte = l.lowercase() else if ('=' in l) m.putIfAbsent(parte + l.substringBefore('=').trim().lowercase(), l.substringAfter('=').trim()) }
        fun llave(k: String, falta: String) = m[k]?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }?.takeIf { it.size == 32 } ?: throw IllegalArgumentException(falta)
        val p = llave("[interface]privatekey", "Le falta su llave privada."); val q = llave("[peer]publickey", "Le falta la llave del servidor."); val j = if (m["[peer]presharedkey"] != null) llave("[peer]presharedkey", "Su llave compartida no sirve.") else ByteArray(32)
        fun v4(s: String?) = s?.split(',')?.map { it.trim().substringBefore('/') }?.firstOrNull(Presenta::esIp)
        val ip = v4(m["[interface]address"]) ?: throw IllegalArgumentException("No trae una dirección IPv4."); val e = m["[peer]endpoint"] ?: throw IllegalArgumentException("No dice a qué servidor ir."); val s = e.substringBeforeLast(':').trim('[', ']'); val n = e.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: throw IllegalArgumentException("Le falta el puerto del servidor.")
        return Conf(p, q, j, ip, v4(m["[interface]dns"]) ?: "1.1.1.1", s, n, m["[peer]persistentkeepalive"]?.toIntOrNull()?.coerceIn(0, 600) ?: 25)
    }
    /** Null si se guardó, o qué le falta. */
    fun agregar(t: String, nombre: String): String? {
        val c = runCatching { if (!parece(t)) throw IllegalArgumentException("Eso no es una configuración de WireGuard."); leer(t) }.getOrElse { return it.message ?: "No se entiende el archivo." }
        // Proton escribe el nombre del servidor en un comentario, junto a su llave
        val deAdentro = Regex("(?im)^\\s*#\\s*([A-Z]{2}(?:-[A-Z]{2,})*#?\\d*[^\\n]*)$").findAll(t).map { it.groupValues[1].trim() }.firstOrNull { it.length in 3..24 && '=' !in it }
        val n = nombre.trim().removeSuffix(".conf").take(40).ifEmpty { deAdentro ?: c.servidor }; var id = System.currentTimeMillis(); while (lista.any { it.id == id }) id++; if (lista.any { it.donde == "${c.servidor}:${c.puerto}" && it.nombre == n }) return "Ese ya lo tienes guardado."
        Guardado(app).secreto("vpn_$id", t); lista = lista + Servidor(id, n, "${c.servidor}:${c.puerto}", tipoDe(t), abre(t)); if (escogido == 0L) escogido = id; Motor.anotar("vpn: se guardó $n, ${TIPOS[tipoDe(t)]}"); return null
    }
    fun cambiar(s: Servidor, nombre: String = s.nombre, tipo: Int = s.tipo) { lista = lista.map { if (it.id == s.id) Servidor(s.id, nombre.trim().take(40).ifEmpty { s.nombre }, s.donde, tipo, s.puerto) else it }; Motor.avisar() }
    fun quitar(s: Servidor) { if (escogido == s.id) { if (puesta) apagar(); escogido = lista.firstOrNull { it.id != s.id }?.id ?: 0 }; Guardado(app).borraSecreto("vpn_${s.id}"); lista = lista.filterNot { it.id == s.id }; VpnApps.sinServidor(s.id) }
    /** Fuera del hilo principal: busca la dirección de su servidor. */
    fun conf(id: Long): Pair<Conf, String> { val c = leer(Guardado(app).secreto("vpn_$id") ?: throw IllegalArgumentException("Ya no se puede leer. Vuelve a agregarla.")); return c to if (Presenta.esIp(c.servidor)) c.servidor else InetAddress.getAllByName(c.servidor).first { it is Inet4Address }.hostAddress!! }
    fun poner(cual: Int, c: Conf, d: String, estricta: Boolean) = Motor.vpn(cual, c.privada + c.publica + c.junta, intArrayOf(Presenta.entero(c.ip), Presenta.entero(c.dns), Presenta.entero(d), c.puerto, c.latido), estricta)

    // ---- prender y apagar ----
    var escogido: Long get() = Mem.s("vpnCual")?.toLongOrNull() ?: 0; private set(v) = Mem.pon("vpnCual", "$v")
    val actual get() = lista.firstOrNull { it.id == escogido }
    /** La persona la quiere prendida. */
    var puesta get() = Mem.b("vpnPuesta", false); private set(v) = Mem.pon("vpnPuesta", v)
    /** También con el Wi-Fi o los datos del teléfono, sin adaptador. */
    var sinAdaptador get() = Mem.b("vpnSola", false); set(v) { Mem.pon("vpnSola", v); FiltroService.ajustar(app) }
    /** Si se cae, nada sale hasta que regrese. */
    var estricta get() = Mem.b("vpnEstricta", false); set(v) { Mem.pon("vpnEstricta", v); if (puesta) aplicar() }
    /** Minutos para pasarse a otro de los guardados. 0: nunca. */
    var cada get() = Mem.n("vpnCada", 0); set(v) { Mem.pon("vpnCada", v); desde = System.currentTimeMillis() }
    /** Lo que de verdad vale ahora: si manda el lugar, lo del lugar. */
    private val estrictaYa get() = Lugares.plan?.estricta ?: estricta; private val cadaYa get() = Lugares.plan?.let { if (it.modo == Lugares.TURNAR) it.cada else 0 } ?: cada
    /** Los que se pueden usar aquí: los del tipo que pide el lugar, o todos. */
    private fun candidatos() = Lugares.plan?.let(Lugares::sirven) ?: lista
    /** Los aparatos del repetidor también salen por la VPN. */
    var repetidor get() = Mem.b("vpnRepetidor", false); set(v) { Mem.pon("vpnRepetidor", v); ponerRepetidor() }
    private fun ponerRepetidor() = Motor.repartirVpn(if (!repetidor || !puesta || conf == null) 0 else if (estrictaYa) 2 else 1)
    @Volatile private var conf: Conf? = null; @Volatile var pais: String? = null; private set; @Volatile var salida: String? = null; private set; @Volatile var falla: String? = null; private set
    private var desde = 0L; private var malos = 0; private var avisada = false; private var turno = 0; private var probados = 0
    /** Con esto se arma la VPN de Android. Null: no hay otra adentro. */
    val dns get() = conf?.dns
    /** El router de la VPN: a él se le pide el puerto. */
    val puerta get() = conf?.dns
    class Estado(val fase: Int, val hace: Long, val baja: Long, val sube: Long, val ms: Long, val callado: Long)
    fun estado(cual: Int = 0) = Motor.vpnEstado(cual).let { Estado(it[0].toInt(), it[1], it[2], it[3], it[4], it[5]) }
    val lista_ get() = puesta && estado().fase == 2
    /** Hay por dónde meter el tráfico de las apps. */
    val hayTubo get() = DriverService.actual?.conTunel == true || FiltroService.conVpn
    fun encender(id: Long = escogido) { if (lista.none { it.id == id }) return; escogido = id; puesta = true; probados = 0; aplicar(); if (sinAdaptador) FiltroService.ajustar(app) }
    fun apagar() { puesta = false; Motor.anotar("vpn: apagada"); aplicar(); FiltroService.ajustar(app) }
    fun aplicar() {
        val yo = ++turno; val s = actual; malos = 0; avisada = false; pais = null; salida = null; falla = null; desde = System.currentTimeMillis()
        if (!puesta || s == null || !hayTubo) { val habia = conf != null; conf = null; Motor.vpn(0, null, null, false); ponerRepetidor(); Puente.salir("se apagó la VPN"); if (habia) DriverService.actual?.rehacerTunel(); VpnApps.aplicar(); Motor.avisar(); return }
        thread(name = "vpn") {
            val r = runCatching { conf(s.id) }
            Motor.enPrincipal {
                if (yo != turno) return@enPrincipal
                val (c, d) = r.getOrElse { falla = if (it is IllegalArgumentException) it.message else "No encontré su servidor. Revisa tu internet."; Motor.anotar("vpn: $it"); Motor.avisar(); return@enPrincipal }
                // Sumar mandaría la mitad por el Wi-Fi del teléfono, sin pasar por la VPN
                if (Suma.camino == Suma.LOS_DOS && !Reparto.encendido) Suma.camino = Suma.ADAPTADOR
                val dnsAntes = conf?.dns; conf = c; Puente.acomodar(); poner(0, c, d, estrictaYa); ponerRepetidor(); Motor.anotar("vpn: hacia ${s.nombre}"); if (dnsAntes != c.dns) DriverService.actual?.rehacerTunel() else Motor.olvidarNombres(); VpnApps.aplicar(); Motor.avisar()
            }
        }
    }
    private var vuelta = 0
    /** Cada segundo, con la VPN de Android puesta. */
    fun segundo() {
        Puente.segundo(); if (conf == null) return
        val listo = estado().fase == 2; if (listo) { if (malos > 0 && avisada) decir("Regresó tu VPN", "Ya vas otra vez por ${actual?.nombre}."); malos = 0; avisada = false; probados = 0; if (salida == null && ++vuelta % 6 == 1) mirar() } else malos++
        if (malos == 8) {
            // Con otro guardado se intenta antes de avisar
            val otros = candidatos().filter { it.id != escogido }; if (otros.isNotEmpty() && probados < minOf(3, otros.size)) { probados++; val era = actual?.nombre; val k = probados; escogido = otros[(k - 1) % otros.size].id; Motor.anotar("vpn: $era no contesta, se prueba ${actual?.nombre}"); aplicar(); return }
            if (!avisada) { avisada = true; falla = if (estrictaYa) "Nada sale hasta que regrese." else "Mientras, sigues sin ella."; decir("Tu VPN no contesta", if (estrictaYa) "Pediste que nada salga sin ella, así que no hay internet hasta que regrese." else "Sigues con internet, pero sin pasar por ella.") }
        }
        val c = cadaYa; if (listo && c > 0 && candidatos().size > 1 && System.currentTimeMillis() - desde > c * 60_000L && Juego.jugando == null && com.lalocf.wifidriver.red.Descargas.activas.isEmpty() && Motor.estado.bajadaPs < 60_000) siguiente()
    }
    private fun decir(t: String, x: String) { DriverService.actual?.avisar(t, x) ?: FiltroService.actual?.avisar(t, x) }
    /** Se pasa a otro de los guardados, al azar. */
    fun siguiente() { val o = candidatos().filter { it.id != escogido }; if (o.isEmpty()) return; escogido = o.random().id; Motor.anotar("vpn: cambia a ${actual?.nombre}"); aplicar() }
    fun faltan(): Long = if (cadaYa == 0 || conf == null) -1 else ((desde + cadaYa * 60_000L - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
    /** Con qué dirección y en qué país se ve uno desde afuera. No se guarda. */
    private fun mirar() { val yo = turno; thread(name = "vpnSalida") { val t = runCatching { com.lalocf.wifidriver.red.Web.texto("https://www.cloudflare.com/cdn-cgi/trace", 6000) }.getOrNull() ?: return@thread; if (yo == turno) { salida = Regex("(?m)^ip=(\\S+)").find(t)?.groupValues?.get(1); pais = Regex("(?m)^loc=(\\S+)").find(t)?.groupValues?.get(1)?.let { java.util.Locale("", it).getDisplayCountry(java.util.Locale("es")) }; Motor.avisar() } } }

    // ---- cuál contesta más rápido ----
    @Volatile var midiendo = false; private set
    /** El que se mide ahora y cuántos van. */
    @Volatile var mide = ""; private set; @Volatile var avance = 0f; private set; @Volatile private var alto = false
    fun dejarDeMedir() { alto = true }
    /** Saluda a cada uno dos veces y anota lo que tardó. Con [aFondo], además descarga unos segundos por él. Fuera del hilo principal. Del más rápido al más lento. */
    fun medir(cuales: List<Servidor>, aFondo: Boolean = false): List<Servidor> {
        if (midiendo || !hayTubo) return emptyList()
        midiendo = true; alto = false; val yo = android.os.Process.myUid(); try {
            cuales.forEachIndexed { k, s ->
                if (alto) return@forEachIndexed
                mide = s.nombre; avance = k / cuales.size.toFloat(); Motor.avisar(); val usado = puesta && conf != null && s.id == escogido || VpnApps.usa(s.id)
                // Dos saludos a la vez con la misma llave se pelean: al que ya se usa se le cree lo de su último saludo
                if (usado) { val e = estado(VpnApps.tunelDe(s.id)); if (e.fase == 2 && e.ms > 0) Mem.pon("vpnMs_${s.id}", e.ms.toInt()) }
                else { var mejor = 0L; val (c, d) = runCatching { conf(s.id) }.getOrNull() ?: run { Mem.pon("vpnMs_${s.id}", -1); return@forEachIndexed }
                    repeat(2) { Motor.vpn(4, null, null, false); poner(4, c, d, true); val t = SystemClock.elapsedRealtime(); while (!alto && SystemClock.elapsedRealtime() - t < 3500) { val e = estado(4); if (e.fase == 2) { if (mejor == 0L || e.ms < mejor) mejor = e.ms; break }; Thread.sleep(15) } }
                    Mem.pon("vpnMs_${s.id}", if (mejor > 0) mejor.toInt() else -1) }
                if (aFondo && !alto && Mem.n("vpnMs_${s.id}", -1) > 0) { VpnApps.conPropia(yo, if (usado) VpnApps.tunelDe(s.id) else 4); try { Mem.pon("vpnKbps_${s.id}", (Tope.bajar(Suma.ADAPTADOR, 4500, 12_000_000, FUENTES, 4, sigue = { !alto }).prom * 1000).toInt()) } finally { VpnApps.conPropia(yo, null) } }
            }
        } finally { Motor.vpn(4, null, null, false); midiendo = false; avance = 1f; mide = ""; Mem.pon("vpnMedido", "${Donde.clave}|${System.currentTimeMillis()}"); Motor.avisar() }
        return cuales.filter { it.ms > 0 }.sortedBy { it.ms }.also { v -> Motor.anotar("vpn: ${v.joinToString { "${it.nombre} ${it.ms} ms" }}") }
    }
    /** Hace algo por ese servidor sin cambiar el de todos: [f] recibe qué túnel es. Null si no contestó. Fuera del hilo principal. */
    fun <T> conTunel(s: Servidor, f: (Int) -> T): T? {
        if (midiendo || !hayTubo) return null
        if (puesta && conf != null && s.id == escogido || VpnApps.usa(s.id)) { val k = VpnApps.tunelDe(s.id); return if (estado(k).fase == 2) f(k) else null }
        midiendo = true; mide = s.nombre; try { val (c, d) = runCatching { conf(s.id) }.getOrNull() ?: return null; poner(4, c, d, true); val t = SystemClock.elapsedRealtime(); while (estado(4).fase != 2) { if (SystemClock.elapsedRealtime() - t > 4000) return null; Thread.sleep(20) }; return f(4) } finally { Motor.vpn(4, null, null, false); midiendo = false; mide = ""; Motor.avisar() }
    }
    private val FUENTES = listOf("Cloudflare" to "https://speed.cloudflare.com/__down?bytes=10000000", "Google" to "https://dl.google.com/linux/direct/google-chrome-stable_current_amd64.deb")
    /** Se queda con el más rápido de los que sirven. */
    fun alMasRapido(v: List<Servidor> = candidatos(), fin: (Servidor?) -> Unit = {}) { thread(name = "vpnRapido") { val m = medir(v).firstOrNull(); Motor.enPrincipal { if (m != null && (m.id != escogido || !puesta)) { Motor.anotar("vpn: el más rápido es ${m.nombre}"); encender(m.id) }; fin(m) } } }
    /** El que mejor anduvo la última vez, para no esperar a medir. */
    fun conocido(v: List<Servidor>) = v.filter { it.ms > 0 }.minByOrNull { it.ms } ?: v.firstOrNull { it.id == escogido } ?: v.firstOrNull()
}

/** Apps que salen por otro país, o sin VPN. Cada servidor distinto es otro túnel, y caben tres a la vez. */
object VpnApps {
    const val SIN = -1L
    private lateinit var app: Context; fun iniciar(c: Context) { if (!::app.isInitialized) app = c.applicationContext }
    var encendido get() = Mem.b("vpnApps", false); set(v) { Mem.pon("vpnApps", v); aplicar() }
    /** Paquete -> servidor, o [SIN]. */
    var mapa: Map<String, Long> get() = Mem.lista("vpnAppsDe").mapNotNull { x -> x.substringAfterLast('=').toLongOrNull()?.let { x.substringBeforeLast('=') to it } }.toMap(); private set(v) = Mem.pon("vpnAppsDe", v.map { "${it.key}=${it.value}" }.toSet())
    fun poner(paquete: String, id: Long?) { mapa = if (id == null) mapa - paquete else mapa + (paquete to id); aplicar() }
    fun sinServidor(id: Long) { if (id in mapa.values) { mapa = mapa.filterValues { it != id }; aplicar() } }
    @Volatile private var tuneles: Map<Long, Int> = emptyMap(); private var turno = 0; @Volatile private var mias: Pair<IntArray, IntArray> = IntArray(0) to IntArray(0); private var propia: Pair<Int, Int>? = null
    fun usa(id: Long) = id in tuneles
    fun tunelDe(id: Long) = if (Vpn.puesta && id == Vpn.escogido) 0 else tuneles[id] ?: 0
    val hay get() = tuneles.isNotEmpty()
    /** Los servidores que no cupieron. */
    fun sobran() = mapa.values.filter { it != SIN && !(Vpn.puesta && it == Vpn.escogido) }.distinct().drop(3)
    fun aplicar() {
        if (!::app.isInitialized) return
        val yo = ++turno; val m = if (encendido && Vpn.hayTubo) mapa else emptyMap(); val ids = m.values.filter { it != SIN && !(Vpn.puesta && it == Vpn.escogido) && Vpn.lista.any { s -> s.id == it } }.distinct().take(3); val habia = hay
        // El que ya estaba se queda en su lugar, para no cortarle a nadie
        val t = HashMap<Long, Int>(); ids.forEach { id -> tuneles[id]?.let { t[id] = it } }; ids.filter { it !in t }.forEach { id -> t[id] = (1..3).first { it !in t.values } }
        val nuevos = t.filter { tuneles[it.key] != it.value }; (1..3).filter { it !in t.values }.forEach { Motor.vpn(it, null, null, false) }; tuneles = t
        fun uid(p: String) = runCatching { app.packageManager.getApplicationInfo(p, 0).uid }.getOrNull()
        val r = m.mapNotNull { (p, id) -> uid(p)?.let { u -> u to if (id == SIN) -1 else if (Vpn.puesta && id == Vpn.escogido) 0 else t[id] ?: 0 } }.filter { it.second != 0 }.distinctBy { it.first }; mias = r.map { it.first }.toIntArray() to r.map { it.second }.toIntArray(); mandar()
        if (nuevos.isNotEmpty()) thread(name = "vpnApps") { nuevos.forEach { (id, k) -> runCatching { Vpn.conf(id) }.onSuccess { (c, d) -> if (yo == turno) Vpn.poner(k, c, d, true) }.onFailure { Motor.anotar("vpn por app: $it") } } }
        if (habia != hay) DriverService.actual?.rehacerTunel()
    }
    /** Mientras se mide un servidor, lo de esta app va por él. */
    fun conPropia(uid: Int, t: Int?) { propia = t?.let { uid to it }; mandar() }
    private fun mandar() { val p = propia; if (p == null) Motor.rutas(mias.first, mias.second) else Motor.rutas(intArrayOf(p.first) + mias.first, intArrayOf(p.second) + mias.second) }
}
