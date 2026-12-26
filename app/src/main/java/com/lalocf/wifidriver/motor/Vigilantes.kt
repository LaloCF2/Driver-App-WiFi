package com.lalocf.wifidriver.motor

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.lalocf.wifidriver.red.Marcas
import com.lalocf.wifidriver.red.Sondas
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.concurrent.thread

// ------------------------------------------------------------------ Calificación del día
/** Del 0 al 10 según lo que de verdad pasó: cortes, ping, paquetes perdidos, señal y velocidad contra lo normal. */
object Nota {
    class Resta(val puntos: Float, val que: String, val remedio: String)
    class DiaNota(val dia: LocalDate, val nota: Float, val restas: List<Resta>, val minutos: Int)
    private fun medio(v: List<Float>) = if (v.isEmpty()) 0f else v.sorted()[v.size / 2]

    fun de(dia: LocalDate, min: List<Caja.Minuto>, cortes: List<LongArray>, tope: Float, z: ZoneId = ZoneId.systemDefault(), ahora: Long = System.currentTimeMillis()): DiaNota? {
        val a = dia.atStartOfDay(z).toInstant().toEpochMilli(); val b = a + 86_400_000; val v = min.filter { it.t in a until b }; if (v.size < 20) return null
        val r = ArrayList<Resta>(); var caido = 0L; var veces = 0
        for (c in cortes) { val f = if (c[1] == 0L) ahora else c[1]; val x = maxOf(c[0], a); val y = minOf(f, b); if (y > x) { caido += y - x; if (c[0] >= a) veces++ } }
        val m = caido / 60_000f; if (veces > 0 || m > 1) r += Resta((m / 12f + veces * .35f).coerceIn(.3f, 5f), if (veces <= 1) "Se cayó el internet ${minutos(m)}" else "Se cayó $veces veces, ${minutos(m)} en total", "Si pasa a las mismas horas, es del proveedor. Mira «Cortes de internet».")
        val p = v.map { it.ping }.filter { it > 0 }; val pm = medio(p); if (p.size >= 5 && pm > 70) r += Resta(((pm - 70) / 60f).coerceIn(.2f, 2.5f), "El ping anduvo en ${pm.toInt()} ms", "Con descargas de fondo sube. Prende «Modo juego» o revisa «Horas buenas y malas».")
        val brincos = p.count { it > maxOf(180f, pm * 2.2f) } * 100f / p.size.coerceAtLeast(1); if (p.size >= 20 && brincos > 6) r += Resta((brincos / 14f).coerceIn(.2f, 1.6f), "El ping brincó en ${brincos.toInt()} de cada 100 minutos", "Suele ser señal floja o alguien usando todo el internet.")
        val s = medio(v.map { it.senal.toFloat() }.filter { it < 0 }); if (s < -70) r += Resta(((-70 - s) / 7f).coerceIn(.2f, 2.5f), "La señal estuvo en ${s.toInt()} dBm", "Acerca el módem o usa «¿Dónde pongo el módem?».")
        val t = v.maxOf { it.tope }; if (tope > 2 && t > 1 && t < tope * .55f) r += Resta(((1 - t / tope) * 2.6f).coerceIn(.3f, 2.2f), "Lo más rápido fue ${"%.1f".format(t)} Mbps y lo normal son ${"%.1f".format(tope)}", "«¿Por qué cambió la velocidad?» busca la causa.")
        val calor = v.count { it.calor >= 85 }; if (calor > 10) r += Resta((calor / 90f).coerceIn(.2f, 1f), "El adaptador estuvo caliente $calor min", "Dale aire o bájale la potencia en Ajustes.")
        return DiaNota(dia, (10f - r.sumOf { it.puntos.toDouble() }.toFloat()).coerceIn(0f, 10f), r.sortedByDescending { it.puntos }, v.size)
    }
    private fun minutos(m: Float) = if (m < 1) "menos de un minuto" else if (m < 90) "${m.toInt()} min" else "${(m / 60).toInt()} h ${(m % 60).toInt()} min"
    /** Los últimos días, el de hoy al final. Fuera del hilo principal. */
    fun dias(n: Int = 14): List<Pair<LocalDate, DiaNota?>> {
        val z = ZoneId.systemDefault(); val v = Caja.leer(); val c = Cortes.eventos(); val hoy = LocalDate.now(); val porDia = v.groupBy { Instant.ofEpochMilli(it.t).atZone(z).toLocalDate() }
        val topes = porDia.mapValues { x -> x.value.maxOf { it.tope } }; return (n - 1 downTo 0).map { k -> val d = hoy.minusDays(k.toLong()); d to de(d, porDia[d].orEmpty(), c, medio(topes.filter { it.key != d && it.value > 1 }.values.toList()), z) }
    }
    fun palabra(x: Float) = when { x >= 9.2f -> "Excelente"; x >= 8 -> "Muy bien"; x >= 6.5f -> "Regular"; x >= 4.5f -> "Flojo"; else -> "Mal día" }
    /** En la noche queda en la bitácora cómo estuvo el día. */
    fun cierre() { val h = java.time.LocalTime.now().hour; val hoy = LocalDate.now(); if (h < 21 || Mem.s("notaDe") == "$hoy") return; Mem.pon("notaDe", "$hoy"); thread(name = "nota") { val x = runCatching { dias(8).last().second }.getOrNull() ?: return@thread; Diario.anotar(Diario.AVISO, "Tu internet hoy: ${"%.1f".format(x.nota)} de 10" + (x.restas.firstOrNull()?.let { ". ${it.que}." } ?: ". Sin problemas.")) } }
}

// ------------------------------------------------------------------ DNS: preguntar y leer la respuesta
object Resuelve {
    /** Las direcciones IPv4 que da [servidor]. Null si no contestó; vacío si dijo que no existe. */
    fun ip(servidor: String, nombre: String, espera: Int = 2000): List<String>? = runCatching { DatagramSocket().use { s -> s.soTimeout = espera; val id = (1..0xFFFE).random(); val q = Sondas.consulta(nombre, id); s.send(DatagramPacket(q, q.size, InetAddress.getByName(servidor), 53)); val b = ByteArray(1500); val p = DatagramPacket(b, b.size)
        while (true) { s.receive(p); if (p.length > 12 && (b[0].toInt() and 255 shl 8 or (b[1].toInt() and 255)) == id) break }; leer(b, p.length) } }.getOrNull()
    fun leer(b: ByteArray, n: Int): List<String> {
        fun u(i: Int) = b[i].toInt() and 255
        fun d(i: Int) = u(i) shl 8 or u(i + 1)
        var i = 12; fun nombre() { while (i < n) { val l = u(i); if (l == 0) { i++; return }; if (l >= 192) { i += 2; return }; i += l + 1 } }
        repeat(d(4)) { nombre(); i += 4 }; val r = ArrayList<String>(); repeat(d(6)) { nombre(); if (i + 10 > n) return r; val t = d(i); val l = d(i + 8); i += 10; if (t == 1 && l == 4 && i + 4 <= n) r += "${u(i)}.${u(i + 1)}.${u(i + 2)}.${u(i + 3)}"; i += l }; return r
    }
}

// ------------------------------------------------------------------ Red gemela y vigilante del router
/** Cuida que la red sea la de siempre: nadie con el mismo nombre haciéndose pasar por ella, ni cambios raros en el router. */
object Vigilante {
    class Hallazgo(val id: String, val grave: Boolean, val titulo: String, val texto: String, val cuando: Long = System.currentTimeMillis(), val bssid: String = "")
    var activo get() = Mem.b("vigilante", true); set(v) = Mem.pon("vigilante", v)
    @Volatile var revisando = false; private set
    @Volatile var ultima = 0L; private set
    private var toca = 0L; private var barrida = 0L

    fun hallazgos(red: String): List<Hallazgo> = runCatching { JSONArray(Mem.s("raro_$red") ?: "[]").let { a -> (0 until a.length()).map { val o = a.getJSONObject(it); Hallazgo(o.getString("i"), o.getBoolean("g"), o.getString("t"), o.getString("x"), o.getLong("c"), o.optString("b")) } } }.getOrDefault(emptyList())
    private fun poner(red: String, v: List<Hallazgo>) = Mem.pon("raro_$red", JSONArray().apply { v.take(20).forEach { put(JSONObject().put("i", it.id).put("g", it.grave).put("t", it.titulo).put("x", it.texto).put("c", it.cuando).put("b", it.bssid)) } }.toString())
    @Synchronized private fun nuevo(red: String, h: Hallazgo) {
        if (h.id in Mem.lista("esta_bien_$red")) return
        val v = hallazgos(red); if (v.any { it.id == h.id }) return
        poner(red, listOf(h) + v); Diario.anotar(Diario.AVISO, h.titulo + ". " + h.texto); if (h.grave) Motor.enPrincipal { DriverService.actual?.avisar(h.titulo, h.texto) }
    }
    /** La persona dice que lo conoce: no se vuelve a avisar de eso. */
    fun estaBien(red: String, h: Hallazgo) { Mem.pon("esta_bien_$red", Mem.lista("esta_bien_$red") + h.id); if (h.bssid.isNotEmpty()) conocer(red, h.bssid); poner(red, hallazgos(red).filter { it.id != h.id }) }
    fun conocidos(red: String) = Mem.lista("puntos_$red")
    private fun conocer(red: String, b: String) { val v = conocidos(red); if (b.isNotEmpty() && b !in v) Mem.pon("puntos_$red", v + b) }
    /** Los que salen del mismo aparato solo cambian en el primer o el último número. */
    private fun hermano(a: String, b: String) = a.length == 17 && b.length == 17 && (a.substring(3, 14) == b.substring(3, 14) || a.substring(3) == b.substring(3) || a.substring(0, 14) == b.substring(0, 14))

    /** Al entrar a la red y luego cada media hora. */
    fun revisar(c: Context, ya: Boolean = false, fin: () -> Unit = {}) {
        val e = Motor.estado; val ip = e.ip; val red = e.red; val t = SystemClock.elapsedRealtime()
        if (e.fase != Fase.EN_LINEA || ip == null || red.isEmpty() || revisando || !ya && (!activo || t < toca || Juego.jugando != null)) { fin(); return }
        revisando = true; toca = t + if (Perfil.ligero) 5_400_000 else 1_800_000; val app = c.applicationContext
        thread(name = "vigilante") { try { runCatching { router(app, red, ip) }.onFailure { Motor.anotar("vigilante: $it") }; runCatching { gemelas(app, red, ya) } } finally { revisando = false; ultima = System.currentTimeMillis(); Motor.enPrincipal { fin(); Motor.avisar() } } }
    }
    fun entro() { toca = SystemClock.elapsedRealtime() + 25_000 }
    /** La contraseña de siempre dejó de servir. */
    fun claveMala(red: String) { if (red.isNotEmpty()) nuevo(red, Hallazgo("clave_${LocalDate.now()}", true, "Cambió la contraseña de «$red»", "La que estaba guardada ya no entra. Si no la cambiaste tú, pregunta en tu casa quién lo hizo.")) }

    private fun router(c: Context, red: String, ip: Ip) {
        val i = Motor.informacion(); val puerta = i["puerta_mac"].orEmpty(); val punto = i["bssid"].orEmpty(); val dns = listOf(ip.dns1, ip.dns2).filter { it != 0 }.map { Ip.texto(it) }
        val seg = Motor.estado.antenas.firstOrNull { it.bssid == punto }?.seguridad?.name ?: ""; val antes = runCatching { JSONObject(Mem.s("router_$red") ?: "") }.getOrNull(); val r = Ip.texto(ip.puerta)
        if (antes != null) {
            val p = antes.optString("puerta"); if (puerta.isNotEmpty() && p.isNotEmpty() && p != puerta) nuevo(red, Hallazgo("puerta_$puerta", true, "Cambió el router de «$red»", "Antes contestaba ${Marcas.de(c, p) ?: "un aparato"} ($p) y ahora ${Marcas.de(c, puerta) ?: "otro"} ($puerta). Si cambiaste de módem es normal; si no, alguien podría estar en medio."))
            val d = antes.optString("dns"); val n = dns.joinToString(", "); if (d.isNotEmpty() && n.isNotEmpty() && d != n) nuevo(red, Hallazgo("dns_$n", true, "El router cambió de DNS", "Antes mandaba $d y ahora $n. El DNS decide a dónde te lleva cada página: si no lo cambiaste tú, entra al router y revísalo."))
            val s = antes.optString("seg"); if (s.isNotEmpty() && seg.isNotEmpty() && s != seg) nuevo(red, Hallazgo("seg_$seg", seg == "ABIERTA", "Cambió la seguridad de «$red»", "Antes era ${nombre(s)} y ahora ${nombre(seg)}."))
        }
        conocer(red, punto); Mem.pon("router_$red", JSONObject().put("puerta", puerta.ifEmpty { antes?.optString("puerta") ?: "" }).put("dns", dns.joinToString(", ").ifEmpty { antes?.optString("dns") ?: "" }).put("seg", seg.ifEmpty { antes?.optString("seg") ?: "" }).toString())
        // Nombres que siempre apuntan a lo mismo en todo el mundo: si el DNS del router dice otra cosa, está mandando a otro lado
        val s = dns.firstOrNull() ?: r; var malos = 0; var vistos = 0; var a = ""
        for ((n, ok) in FIJOS) { val v = Resuelve.ip(s, n) ?: continue; if (v.isEmpty()) continue; vistos++; if (v.none { it in ok }) { malos++; a = "$n lo manda a ${v[0]}" } }
        if (vistos >= 2 && malos == vistos) nuevo(red, Hallazgo("secuestro_$s", true, "El DNS de tu router da direcciones falsas", "$a. Usa el DNS de Cloudflare en Ajustes mientras revisas el router.")) else if (malos == 0 && vistos > 0) Mem.pon("dnsBien_$red", System.currentTimeMillis().toString())
        val abiertos = listOf(23 to "Telnet", 2323 to "Telnet").filter { Sondas.tcp(r, it.first, 500) != null }; if (abiertos.isNotEmpty()) nuevo(red, Hallazgo("telnet", false, "Tu router tiene Telnet abierto", "Es una puerta vieja sin candado. Si su página deja apagarlo, apágalo."))
    }
    fun nombre(s: String) = when (s) { "ABIERTA" -> "abierta, sin contraseña"; "WPA2" -> "WPA2"; "WPA3" -> "WPA3"; "EMPRESA" -> "de empresa"; else -> "de otro tipo" }

    private fun gemelas(c: Context, red: String, ya: Boolean) {
        val t = SystemClock.elapsedRealtime(); val e = Motor.estado
        if (ya || t - barrida > 1_500_000 && e.bajadaPs + e.subidaPs < 60_000 && !Silencio.hay) { barrida = t; Motor.buscar(); Thread.sleep(4500) }
        val v = e.antenas.filter { it.nombre == red }.map { Visto(it.bssid, it.seguridad == Seguridad.ABIERTA, it.senal, it.canal) } + delTelefono(c, red)
        for (x in raras(v, conocidos(red), Motor.informacion()["bssid"].orEmpty())) { val marca = Marcas.de(c, x.bssid)
            if (x.abierta) nuevo(red, Hallazgo("gemela_${x.bssid}", true, "Hay una red falsa con tu nombre", "Otra «$red» sin contraseña, en el canal ${x.canal} a ${x.senal} dBm${marca?.let { ", de $it" } ?: ""}. No te conectes a ella: es el truco para robar claves.", bssid = x.bssid))
            else nuevo(red, Hallazgo("otra_${x.bssid}", false, "Apareció otra antena con tu nombre", "«$red» también sale de ${marca ?: "un aparato que no conozco"} (${x.bssid}), canal ${x.canal}. Si pusiste un repetidor es normal.", bssid = x.bssid)) }
        // La primera vez se aprenden las que ya estaban
        if (Mem.s("puntosDesde_$red") == null) Mem.pon("puntosDesde_$red", "si")
    }
    class Visto(val bssid: String, val abierta: Boolean, val senal: Int, val canal: Int)
    /** De las que llevan tu nombre, las que no son tuyas. Las abiertas siempre son raras si la tuya lleva contraseña. */
    fun raras(v: List<Visto>, mios: Set<String>, punto: String): List<Visto> {
        val mia = v.firstOrNull { it.bssid == punto }; if (mia?.abierta == true) return emptyList()
        return v.distinctBy { it.bssid }.filter { x -> x.bssid != punto && x.bssid.isNotEmpty() && (x.abierta && x.bssid !in mios || x.bssid !in mios && !hermano(x.bssid, punto) && mios.none { hermano(it, x.bssid) }) }
    }
    @Suppress("DEPRECATION") private fun delTelefono(c: Context, red: String): List<Visto> = if (c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) emptyList() else runCatching { c.getSystemService(WifiManager::class.java).scanResults.filter { it.SSID == red }.map { Visto(it.BSSID, !Regex("WPA|RSN|SAE|WEP|EAP").containsMatchIn(it.capabilities), it.level, canalDe(it.frequency)) } }.getOrDefault(emptyList())
    private val FIJOS = listOf("one.one.one.one" to setOf("1.1.1.1", "1.0.0.1"), "dns.google" to setOf("8.8.8.8", "8.8.4.4"), "dns.quad9.net" to setOf("9.9.9.9", "149.112.112.112"))
}

// ------------------------------------------------------------------ Redes que piden entrar en una página
/** Plazas, hoteles y cafés: la red conecta, pero no hay internet hasta aceptar en su página. */
object Portal {
    /** La página a abrir, o null si no hace falta. */
    @Volatile var pagina: String? = null; private set
    const val PRUEBA = "http://connectivitycheck.gstatic.com/generate_204"
    fun hay(a: String?) { val antes = pagina; pagina = a ?: PRUEBA; if (antes == null) { Motor.anotar("la red pide entrar en una página"); Motor.enPrincipal { DriverService.actual?.rehacerTunel(); DriverService.actual?.avisar("Esta red pide que entres", "Toca para abrir su página") } } }
    fun listo() { if (pagina != null) { pagina = null; Motor.anotar("ya dejó pasar la página de la red"); Motor.enPrincipal { DriverService.actual?.rehacerTunel(); Motor.avisar() } } }
    fun olvidar() { pagina = null }
    /** true si ya hay internet de verdad. Fuera del hilo principal. */
    fun libre(): Boolean = runCatching { (URL(PRUEBA).openConnection() as HttpURLConnection).run { connectTimeout = 4000; readTimeout = 4000; useCaches = false; instanceFollowRedirects = false; try { responseCode == 204 } finally { disconnect() } } }.getOrDefault(false)
}
