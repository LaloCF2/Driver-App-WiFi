package com.lalocf.wifidriver.motor

import android.util.Base64
import com.lalocf.wifidriver.red.Equipos
import com.lalocf.wifidriver.red.Pareja
import com.lalocf.wifidriver.red.Tubo
import com.lalocf.wifidriver.red.Web
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Entrar a tu casa desde la calle. El aparato que se queda abre su puerta por la VPN y espera; el que sale le habla con la llave que
 * comparten desde «Mi otro aparato». Cada cosa de la casa aparece en el teléfono como una dirección propia que abre el navegador.
 */
object CasaLejos {
    const val PUERTO = 47816; private const val PRIMERO = 48100; private const val JUNTAS = 48; private const val CALMA = 30 * 60_000L
    /** Este aparato se queda en casa y abre para el otro. */
    var sirve get() = Mem.b("casaSirve", false); set(v) { Mem.pon("casaSirve", v); revisar(); Puerta.revisar() }
    /** Dejar la dirección, cifrada, en un servicio gratis de internet, para que el otro la encuentre aunque cambie. */
    var tablon get() = Mem.b("casaTablon", true); set(v) = Mem.pon("casaTablon", v)
    private fun llave(para: String): ByteArray? = Pareja.secreto()?.let { MessageDigest.getInstance("SHA-256").digest("WiFi Driver, $para".toByteArray() + it) }

    // ---- el que se queda ----
    @Volatile private var oye: ServerSocket? = null; private val grupo by lazy { Executors.newCachedThreadPool { Thread(it, "casa").apply { isDaemon = true } } }; private val abiertas = AtomicInteger(); private var malos = 0; private var castigo = 0L
    val dentro get() = abiertas.get(); val escucha get() = oye != null
    /** Qué falta, o vacío. */
    val falta: String get() = when { !Pareja.enlazada -> "Primero enlaza tus dos aparatos en «Mi otro aparato»."; !Vpn.puesta -> "Prende tu VPN: ella abre la puerta."; Puerta.publico == 0 -> Puerta.dice.ifEmpty { "Abriendo la puerta…" }; else -> "" }
    @Synchronized fun revisar() {
        val si = sirve && Pareja.enlazada
        if (si && oye == null) { val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PUERTO), 32) } }.onFailure { Motor.anotar("casa: $it") }.getOrNull() ?: return; oye = s; Motor.anotar("casa: esperando al otro aparato"); thread(name = "casa") { while (!s.isClosed) { val x = runCatching { s.accept() }.getOrNull() ?: break; if (System.currentTimeMillis() < castigo || abiertas.get() >= JUNTAS) { runCatching { x.close() }; continue }; grupo.execute { atiende(x) } } } }
        else if (!si && oye != null) { runCatching { oye?.close() }; oye = null }
        if (si) publicar()
    }
    private fun atiende(s: Socket) {
        abiertas.incrementAndGet()
        try { s.soTimeout = 6000; s.tcpNoDelay = true; val k = llave("casa") ?: return; val t = Tubo(s, k, true); t.presenta()
            val q = try { t.recibe() } catch (e: Exception) { if (++malos >= 20) { malos = 0; castigo = System.currentTimeMillis() + 60_000; Motor.anotar("casa: muchos intentos sin la llave, cierro un minuto") }; return }; malos = 0
            when (q.optString("q")) { "hola" -> t.manda(JSONObject().put("n", Pareja.yo())); "lista" -> t.manda(JSONObject().put("n", Pareja.yo()).put("v", lista(q.optBoolean("busca")))); "abre" -> puente(s, t, q.optString("h"), q.optInt("p")) }
        } catch (e: Exception) { if (e !is java.io.IOException) Motor.anotar("casa: $e") } finally { runCatching { s.close() }; abiertas.decrementAndGet() }
    }
    /** Solo aparatos de la casa: nunca para salir a internet por aquí. */
    fun esDeCasa(h: String) = Presenta.esIp(h) && InetAddress.getByName(h).let { it.isSiteLocalAddress || it.isLoopbackAddress }
    private fun puente(s: Socket, t: Tubo, h: String, p: Int) {
        if (!esDeCasa(h) || p !in 1..65535 || p == PUERTO) { t.manda(JSONObject().put("mal", "Eso no es de la casa.")); return }
        val x = Socket(); try {
            // Con el Wi-Fi del propio aparato hay que salirse de la VPN; con el adaptador, ella misma deja pasar lo de la casa
            if (Motor.estado.fase != Fase.EN_LINEA && !InetAddress.getByName(h).isLoopbackAddress) { FiltroService.actual?.protect(x); Puente.red?.bindSocket(x) }
            x.tcpNoDelay = true; runCatching { x.connect(InetSocketAddress(h, p), 5000) }.onFailure { t.manda(JSONObject().put("mal", "$h no contesta en el puerto $p.")); return }
            t.manda(JSONObject().put("ok", true)); s.soTimeout = 0; pasa(s, t, x)
        } finally { runCatching { x.close() } }
    }
    /** Lleva y trae hasta que alguno cuelgue. */
    private fun pasa(s: Socket, t: Tubo, x: Socket) {
        val h = thread(name = "casaVa") { runCatching { val b = ByteArray(32768); val i = x.getInputStream(); while (true) { val n = i.read(b); if (n < 0) break; t.mandaBytes(b, n); t.empuja() }; t.mandaBytes(b, 0) }.onFailure { runCatching { s.close() } } }
        runCatching { val o = x.getOutputStream(); while (true) { val b = t.recibeBytes(); if (b.isEmpty()) break; o.write(b); o.flush() }; x.shutdownOutput() }.onFailure { runCatching { x.close() }; runCatching { s.close() } }; h.join()
    }
    private val CONOCIDOS = linkedMapOf(80 to "Página", 8080 to "Página", 443 to "Página segura", 8096 to "Jellyfin", 5000 to "Synology", 32400 to "Plex", 8123 to "Home Assistant", 8000 to "Página")
    private fun lista(busca: Boolean) = JSONArray().apply {
        fun uno(n: String, h: String, p: Int, q: String) { put(JSONObject().put("n", n).put("h", h).put("p", p).put("t", q)) }
        val g = Motor.estado.ip?.let { Ip.texto(it.puerta) } ?: Pareja.mias().firstOrNull { !it.first.startsWith("10.77.") }?.first?.let { it.substringBeforeLast('.') + ".1" }; if (g != null) uno("Tu módem", g, 80, "El que usa la casa")
        Nombres.lista.forEach { uno(it.nombre, it.ip, if (it.puerto > 0) it.puerto else 80, "Con nombre") }
        if (busca && g != null) { val fin = java.util.concurrent.CountDownLatch(1); var v: List<com.lalocf.wifidriver.red.Equipo> = emptyList(); Equipos.buscar(Extras.app, g) { q, ya -> v = q.toList(); if (ya) fin.countDown() }; fin.await(25, java.util.concurrent.TimeUnit.SECONDS); v.forEach { e -> e.puertos.filter { it in CONOCIDOS && e.ip != g }.take(3).forEach { p -> uno(Conocidos.etiqueta(e.mac) ?: e.nombre ?: e.tipo ?: e.ip, e.ip, p, CONOCIDOS[p]!!) } } }
    }

    // ---- la dirección ----
    /** Dónde está la puerta de la casa, para el otro. */
    fun direccion() = if (sirve && Puerta.publico > 0) Vpn.salida?.let { "$it:${Puerta.publico}" } else null
    private var puesta = ""; private var cuando = 0L; private var poniendo = false
    private fun tema() = llave("tablon")!!.take(14).joinToString("") { "%02x".format(it) }
    private fun sella(s: String): String { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(llave("direccion")!!, "AES")); return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP or Base64.URL_SAFE) }
    private fun abre(s: String): String? = runCatching { val b = Base64.decode(s.trim(), Base64.URL_SAFE); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, SecretKeySpec(llave("direccion")!!, "AES"), GCMParameterSpec(128, b, 0, 12)); String(c.doFinal(b, 12, b.size - 12)) }.getOrNull()
    internal var TABLON = "https://ntfy.sh"; private set
    internal fun dePrueba(x: String) { x.split(',').let { (d, t) -> TABLON = t; sabidaEl = 0; sabida = d; sabidaEl = 0 }; revisar() }
    /** El servicio guarda el mensaje medio día: se vuelve a poner antes, y cada vez que cambia. */
    private fun publicar() {
        val d = direccion() ?: return; val t = System.currentTimeMillis(); if (!tablon || poniendo || d == puesta && t - cuando < 5 * 3_600_000L) return
        if (d != puesta && t - cuando < 20_000) return; poniendo = true; cuando = t
        thread(name = "tablon") { runCatching { Web.abrir("$TABLON/wfd${tema()}", 8000).run { try { requestMethod = "POST"; doOutput = true; outputStream.use { it.write(sella("$d|$t").toByteArray()) }; if (responseCode !in 200..299) throw java.io.IOException("respuesta $responseCode") } finally { disconnect() } }; puesta = d; Motor.anotar("casa: dejé la dirección nueva, cifrada") }.onFailure { Motor.anotar("casa: no pude dejar la dirección, $it") }; poniendo = false }
    }
    /** La última que se supo. */
    var sabida: String get() = Mem.s("casaDir") ?: ""; private set(v) = Mem.pon("casaDir", v)
    var sabidaEl: Long get() = Mem.s("casaDirEl")?.toLongOrNull() ?: 0; private set(v) = Mem.pon("casaDirEl", "$v")
    fun aprender(d: String, t: Long = System.currentTimeMillis()) { if (d.isNotEmpty() && t >= sabidaEl) { sabida = d; sabidaEl = t } }
    private fun delTablon(): String? = runCatching { Web.texto("$TABLON/wfd${tema()}/json?poll=1&since=12h", 7000).lines().filter { it.startsWith("{") }.mapNotNull { JSONObject(it).optString("message").let(::abre) }.lastOrNull()?.split('|')?.let { aprender(it[0], it[1].toLong()); it[0] } }.onFailure { Motor.anotar("casa: el tablón no contestó, $it") }.getOrNull()

    // ---- el que sale ----
    class Cosa(val nombre: String, val h: String, val p: Int, val tipo: String)
    @Volatile var nombre = ""; private set; @Volatile var cosas: List<Cosa> = emptyList(); private set; @Volatile var modo = ""; private set
    val conectado get() = modo.isNotEmpty(); @Volatile private var porFuera = false
    private fun socket(d: String, fuera: Boolean): Socket { val s = Socket(); if (fuera) { (DriverService.actual ?: FiltroService.actual)?.protect(s); Puente.red?.bindSocket(s) }; s.tcpNoDelay = true; s.connect(InetSocketAddress(d.substringBefore(':'), d.substringAfter(':').toInt()), 4000); s.soTimeout = 35_000; return s }
    private fun habla(d: String, fuera: Boolean, q: JSONObject): Triple<Socket, Tubo, JSONObject> { val s = socket(d, fuera); try { val t = Tubo(s, llave("casa") ?: throw java.io.IOException("sin enlazar"), false); t.espera(); t.manda(q); return Triple(s, t, t.recibe()) } catch (e: Exception) { s.close(); throw e } }
    /** Null si entró, o qué pasó. Fuera del hilo principal. */
    fun entrar(busca: Boolean = false): String? {
        if (!Pareja.enlazada) return "Primero enlaza tus dos aparatos en «Mi otro aparato»."
        val q = JSONObject().put("q", "lista").put("busca", busca); val probadas = HashSet<String>(); var error: Exception? = null
        fun prueba(d: String, m: String): Boolean { if (d.isEmpty() || !probadas.add(d)) return false; for (f in listOf(false, true)) { if (f && (Puente.red == null || m.startsWith("En"))) continue; try { val (s, _, r) = habla(d, f, q); s.close(); nombre = r.optString("n"); porFuera = f; donde = d; modo = m; val a = r.getJSONArray("v"); cosas = (0 until a.length()).map { a.getJSONObject(it).let { o -> Cosa(o.getString("n"), o.getString("h"), o.getInt("p"), o.optString("t")) } }.distinctBy { it.h to it.p }; Motor.anotar("casa: entré, ${cosas.size} cosas"); return true } catch (e: Exception) { error = e } }; return false }
        if (Pareja.cerca() && prueba("${Pareja.ip}:$PUERTO", "En la misma red")) return null
        if (prueba(sabida, "Desde afuera")) return null; if (tablon) delTablon()?.let { if (prueba(it, "Desde afuera")) return null }
        modo = ""; Motor.anotar("casa: no entré, $error"); return if (probadas.isEmpty()) "Todavía no sé la dirección de tu casa. Junta los dos aparatos una vez en la misma red, con el otro ya listo." else if (error is javax.crypto.AEADBadTagException || error is java.io.EOFException) "Contestó alguien que no tiene tu llave. Enlaza otra vez los dos aparatos." else "Tu casa no contesta. Revisa que el otro aparato esté prendido, con su VPN conectada."
    }
    @Volatile private var donde = ""; private val locales = HashMap<String, ServerSocket>(); @Volatile private var uso = 0L
    fun salir() { modo = ""; cosas = emptyList(); synchronized(locales) { locales.values.forEach { runCatching { it.close() } }; locales.clear() } }
    /** La dirección de este teléfono que lleva a esa cosa de la casa. */
    fun enlace(c: Cosa): String {
        uso = System.currentTimeMillis(); val s = synchronized(locales) { locales.getOrPut("${c.h}:${c.p}") { val s = (PRIMERO until PRIMERO + 80).firstNotNullOf { p -> runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), p), 32); soTimeout = 60_000 } }.getOrNull() }
            thread(name = "casaLocal") { while (!s.isClosed) { val x = try { s.accept() } catch (_: java.net.SocketTimeoutException) { cuida(); continue } catch (_: java.io.IOException) { break }; grupo.execute { lleva(x, c) } } }; s } }
        return (if (c.p == 443) "https" else "http") + "://127.0.0.1:${s.localPort}"
    }
    private fun lleva(x: Socket, c: Cosa) { try { uso = System.currentTimeMillis(); val (s, t, r) = habla(donde, porFuera, JSONObject().put("q", "abre").put("h", c.h).put("p", c.p)); if (r.optBoolean("ok")) { s.soTimeout = 0; pasa(s, t, x) } else { runCatching { x.getOutputStream().write("HTTP/1.1 502 X\r\nContent-Type: text/plain; charset=utf-8\r\nConnection: close\r\n\r\n${r.optString("mal")}".toByteArray()) }; s.close() } } catch (e: Exception) { Motor.anotar("casa: $e") } finally { runCatching { x.close() } } }
    /** Media hora sin usarse: se cierra sola. */
    fun cuida() { if (conectado && synchronized(locales) { locales.isNotEmpty() } && System.currentTimeMillis() - uso > CALMA) salir() }
}
