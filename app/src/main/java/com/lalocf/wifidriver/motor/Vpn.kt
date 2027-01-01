package com.lalocf.wifidriver.motor

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.concurrent.thread

/**
 * La VPN de la persona (Proton u otra que use WireGuard), adentro de la nuestra. Android solo deja una a la vez, así que la app
 * se conecta ella misma con el archivo que da Proton: todo sale cifrado por el adaptador hasta su servidor.
 */
object Vpn {
    class Servidor(val id: Long, val nombre: String, val donde: String)
    private class Conf(val privada: ByteArray, val publica: ByteArray, val junta: ByteArray, val ip: String, val dns: String, val servidor: String, val puerto: Int, val latido: Int)
    private lateinit var app: Context
    fun iniciar(c: Context) { if (!::app.isInitialized) app = c.applicationContext }

    // ---- los servidores guardados ----
    var lista: List<Servidor>
        get() = runCatching { JSONArray(Mem.s("vpnLista") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Servidor(o.getLong("i"), o.getString("n"), o.getString("d")) } } } }.getOrDefault(emptyList())
        private set(v) = Mem.pon("vpnLista", JSONArray().apply { v.forEach { put(JSONObject().put("i", it.id).put("n", it.nombre).put("d", it.donde)) } }.toString())
    fun parece(t: String) = Regex("(?im)^\\s*\\[Interface]").containsMatchIn(t) && Regex("(?im)^\\s*PublicKey\\s*=").containsMatchIn(t)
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
        val n = nombre.trim().removeSuffix(".conf").take(40).ifEmpty { deAdentro ?: c.servidor }; val id = System.currentTimeMillis(); if (lista.any { it.donde == "${c.servidor}:${c.puerto}" && it.nombre == n }) return "Ese ya lo tienes guardado."
        Guardado(app).secreto("vpn_$id", t); lista = lista + Servidor(id, n, "${c.servidor}:${c.puerto}"); if (escogido == 0L) escogido = id; Motor.anotar("vpn: se guardó $n"); return null
    }
    fun quitar(s: Servidor) { if (escogido == s.id) { if (puesta) apagar(); escogido = lista.firstOrNull { it.id != s.id }?.id ?: 0 }; Guardado(app).borraSecreto("vpn_${s.id}"); lista = lista.filterNot { it.id == s.id } }

    // ---- prender y apagar ----
    var escogido: Long get() = Mem.s("vpnCual")?.toLongOrNull() ?: 0; private set(v) = Mem.pon("vpnCual", "$v")
    val actual get() = lista.firstOrNull { it.id == escogido }
    /** La persona la quiere prendida. */
    var puesta get() = Mem.b("vpnPuesta", false); private set(v) = Mem.pon("vpnPuesta", v)
    /** Si se cae, nada sale hasta que regrese. */
    var estricta get() = Mem.b("vpnEstricta", false); set(v) { Mem.pon("vpnEstricta", v); if (puesta) aplicar() }
    /** Minutos para pasarse a otro de los guardados. 0: nunca. */
    var cada get() = Mem.n("vpnCada", 0); set(v) { Mem.pon("vpnCada", v); desde = System.currentTimeMillis() }
    @Volatile private var conf: Conf? = null; @Volatile var pais: String? = null; private set; @Volatile var salida: String? = null; private set; @Volatile var falla: String? = null; private set
    private var desde = 0L; private var malos = 0; private var avisada = false; private var turno = 0; private var probados = 0
    /** Con esto se arma la VPN de Android. Null: no hay otra adentro. */
    val dns get() = conf?.dns
    class Estado(val fase: Int, val hace: Long, val baja: Long, val sube: Long, val ms: Long)
    fun estado() = Motor.vpnEstado().let { Estado(it[0].toInt(), it[1], it[2], it[3], it[4]) }
    val lista_ get() = puesta && estado().fase == 2
    fun encender(id: Long = escogido) { if (lista.none { it.id == id }) return; escogido = id; puesta = true; probados = 0; aplicar() }
    fun apagar() { puesta = false; Motor.anotar("vpn: apagada"); aplicar() }
    /** Con el adaptador en línea. */
    fun aplicar() {
        val yo = ++turno; val s = actual; malos = 0; avisada = false; pais = null; salida = null; falla = null; desde = System.currentTimeMillis()
        if (!puesta || s == null || Motor.estado.fase != Fase.EN_LINEA) { val habia = conf != null; conf = null; Motor.vpn(null, null, false); if (habia) DriverService.actual?.rehacerTunel(); Motor.avisar(); return }
        thread(name = "vpn") {
            val r = runCatching { val c = leer(Guardado(app).secreto("vpn_${s.id}") ?: throw IllegalArgumentException("Ya no se puede leer. Vuelve a agregarla.")); c to if (Presenta.esIp(c.servidor)) c.servidor else InetAddress.getAllByName(c.servidor).first { it is Inet4Address }.hostAddress!! }
            Motor.enPrincipal {
                if (yo != turno) return@enPrincipal
                val (c, d) = r.getOrElse { falla = if (it is IllegalArgumentException) it.message else "No encontré su servidor. Revisa tu internet."; Motor.anotar("vpn: $it"); Motor.avisar(); return@enPrincipal }
                // Sumar mandaría la mitad por el Wi-Fi del teléfono, sin pasar por la VPN
                if (Suma.camino == Suma.LOS_DOS && !Reparto.encendido) Suma.camino = Suma.ADAPTADOR
                val dnsAntes = conf?.dns; conf = c; Motor.vpn(c.privada + c.publica + c.junta, intArrayOf(Presenta.entero(c.ip), Presenta.entero(c.dns), Presenta.entero(d), c.puerto, c.latido), estricta); Motor.anotar("vpn: hacia ${s.nombre}"); if (dnsAntes != c.dns) DriverService.actual?.rehacerTunel(); Motor.avisar()
            }
        }
    }
    /** Cada segundo, con el adaptador en línea. */
    private var vuelta = 0
    fun segundo() {
        if (conf == null) return
        val listo = estado().fase == 2; if (listo) { if (malos > 0 && avisada) DriverService.actual?.avisar("Regresó tu VPN", "Ya vas otra vez por ${actual?.nombre}."); malos = 0; avisada = false; probados = 0; if (salida == null && ++vuelta % 6 == 1) mirar() } else malos++
        if (malos == 14) {
            // Con otro guardado se intenta antes de avisar
            val otros = lista.filter { it.id != escogido }; if (otros.isNotEmpty() && probados < minOf(3, otros.size)) { probados++; val era = actual?.nombre; val k = probados; escogido = otros[(k - 1) % otros.size].id; Motor.anotar("vpn: $era no contesta, se prueba ${actual?.nombre}"); aplicar(); return }
            if (!avisada) { avisada = true; falla = if (estricta) "No contesta. Nada sale hasta que regrese." else "No contesta. Mientras, sigues sin ella."; DriverService.actual?.avisar("Tu VPN no contesta", if (estricta) "Pediste que nada salga sin ella, así que no hay internet hasta que regrese." else "Sigues con internet, pero sin pasar por ella.") }
        }
        val c = cada; if (listo && c > 0 && lista.size > 1 && System.currentTimeMillis() - desde > c * 60_000L && Juego.jugando == null && com.lalocf.wifidriver.red.Descargas.activas.isEmpty() && Motor.estado.bajadaPs < 60_000) siguiente()
    }
    /** Se pasa a otro de los guardados, al azar. */
    fun siguiente() { val o = lista.filter { it.id != escogido }; if (o.isEmpty()) return; escogido = o.random().id; Motor.anotar("vpn: cambia a ${actual?.nombre}"); aplicar() }
    fun faltan(): Long = if (cada == 0 || conf == null) -1 else ((desde + cada * 60_000L - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
    /** Con qué dirección y en qué país se ve uno desde afuera. No se guarda. */
    private fun mirar() { val yo = turno; thread(name = "vpnSalida") { val t = runCatching { com.lalocf.wifidriver.red.Web.texto("https://www.cloudflare.com/cdn-cgi/trace", 6000) }.getOrNull() ?: return@thread; if (yo == turno) { salida = Regex("(?m)^ip=(\\S+)").find(t)?.groupValues?.get(1); pais = Regex("(?m)^loc=(\\S+)").find(t)?.groupValues?.get(1)?.let { java.util.Locale("", it).getDisplayCountry(java.util.Locale("es")) }; Motor.avisar() } } }
}
