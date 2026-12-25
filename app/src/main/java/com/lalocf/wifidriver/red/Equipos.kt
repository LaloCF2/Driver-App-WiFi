package com.lalocf.wifidriver.red

import android.content.Context
import com.lalocf.wifidriver.motor.Motor
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class Equipo(val ip: String, val mac: String) {
    @Volatile var dns: String? = null        // nombre por NetBIOS o por el router
    @Volatile var mdns: String? = null       // nombre amistoso que el propio aparato anuncia
    @Volatile var modelo: String? = null     // modelo que anuncia (p. ej. "Chromecast", "MacBookPro")
    @Volatile var ms: Float? = null
    @Volatile var puertos: List<Int> = emptyList()
    @Volatile var tipo: String? = null
    var marca: String? = null
    /** Las direcciones inventadas por el propio aparato llevan esta marca. Lo hacen casi todos los teléfonos. */
    val privada get() = mac.substring(0, 2).toInt(16) and 2 != 0
    val orden get() = ip.split('.').fold(0L) { a, x -> a * 256 + x.toLong() }
    /** El mejor nombre que sabemos de él (sin contar la etiqueta que le puso la persona). */
    val nombre: String? get() = mdns ?: dns
}

/** De quién es una dirección física, según la lista pública de la IEEE. */
object Marcas {
    private var datos: ByteArray? = null; private lateinit var filas: IntArray
    @Synchronized fun de(c: Context, mac: String): String? {
        val b = datos ?: c.assets.open("oui.txt").use { it.readBytes() }.also { x -> datos = x; val l = ArrayList<Int>(40000); l += 0; for (i in x.indices) if (x[i] == '\n'.code.toByte()) l += i + 1; filas = l.toIntArray() }
        val k = mac.replace(":", "").take(6).uppercase(); var lo = 0; var hi = filas.size - 2
        while (lo <= hi) { val m = (lo + hi) / 2; val r = String(b, filas[m], 6).compareTo(k); if (r == 0) return String(b, filas[m] + 6, filas[m + 1] - filas[m] - 7); if (r < 0) lo = m + 1 else hi = m - 1 }
        return null
    }
}

object Equipos {
    private val PUERTOS = listOf(80, 443, 8080, 22, 445, 139, 3389, 62078, 9100, 631, 515, 554, 8554, 37777, 8008, 8009, 32400, 8096, 5000, 2049, 21, 23, 548)

    /** Pregunta quién hay en la red y luego averigua nombres, tipo y qué ofrece cada uno. Va avisando conforme los sabe. */
    fun buscar(c: Context, router: String, avance: (List<Equipo>, Boolean) -> Unit) {
        val l = Motor.equipos().lineSequence().filter { '|' in it }.map { it.split('|').let { p -> Equipo(p[0], p[1]) } }.sortedBy { it.orden }.toList()
        l.forEach { e -> if (!e.privada) e.marca = Marcas.de(c, e.mac) }
        avance(l, false)
        // Lo que los aparatos anuncian solos (Apple, Chromecast, impresoras, NAS…): una sola escucha para todos.
        val otros = Executors.newSingleThreadExecutor(); val tv = otros.submit<Map<String, Pair<String?, String?>>> { runCatching { upnp() }.getOrDefault(emptyMap()) }; otros.shutdown()
        val anuncios = runCatching { mdns() }.getOrDefault(emptyMap())
        listOf(anuncios, runCatching { tv.get(8, TimeUnit.SECONDS) }.getOrDefault(emptyMap())).forEach { x -> x.forEach { (ip, v) -> l.firstOrNull { it.ip == ip }?.let { it.mdns = it.mdns ?: v.first; it.modelo = it.modelo ?: v.second } } }
        avance(l, false)
        val ex = Executors.newFixedThreadPool(12)
        l.forEach { e -> ex.execute {
            e.ms = Medir.ping(e.ip, 3, 60).mediana
            if (e.nombre == null) e.dns = netbios(e.ip) ?: inverso(e.ip, router)
            e.puertos = puertosAbiertos(e.ip)
            e.tipo = tipo(e, e.ip == router); avance(l, false)
        } }
        ex.shutdown(); ex.awaitTermination(25, TimeUnit.SECONDS); avance(l, true)
    }

    /** Qué clase de aparato es, por lo que ofrece, su modelo y su fabricante. */
    private fun tipo(e: Equipo, esRouter: Boolean): String? {
        val p = e.puertos; val modelo = e.modelo?.lowercase() ?: ""; val marca = e.marca?.lowercase() ?: ""
        fun hay(vararg x: Int) = x.any { it in p }
        return when {
            esRouter -> "Router"
            hay(554, 8554, 37777) || "camera" in modelo || "cam" in marca -> "Cámara"
            hay(9100, 631, 515) || "printer" in modelo || "epson" in marca || "canon" in marca || "brother" in marca || "hp" in marca -> "Impresora"
            "playstation" in modelo || "xbox" in modelo || "nintendo" in modelo -> "Consola de videojuegos"
            listOf("tv", "bravia", "webos", "tizen", "roku", "hisense", "tcl").any { it in modelo } -> "Televisión"
            hay(8008, 8009) || "chromecast" in modelo || "cast" in modelo || "nest" in modelo -> "Chromecast o TV"
            32400 in p || "plex" in modelo -> "Servidor Plex"
            8096 in p -> "Servidor de video"
            hay(2049, 548) || "nas" in modelo || "synology" in marca || "qnap" in marca -> "Servidor de archivos (NAS)"
            62078 in p || "iphone" in modelo || "ipad" in modelo -> "iPhone o iPad"
            3389 in p || (445 in p && 139 in p) -> "Computadora Windows"
            22 in p && "apple" !in marca -> "Equipo Linux o servidor"
            "apple" in marca || "macbook" in modelo || "mac" in modelo -> "Equipo Apple"
            "amazon" in marca -> "Alexa o dispositivo Amazon"
            "roku" in marca -> "Roku"
            "sonos" in marca -> "Bocina Sonos"
            "nintendo" in marca || "sony" in marca && hay(80) -> "Consola de videojuegos"
            "espressif" in marca || "tuya" in marca || "shenzhen" in marca -> "Aparato inteligente (IoT)"
            "tp-link" in marca || "mercusys" in marca || "ubiquiti" in marca -> "Punto de acceso o repetidor"
            80 in p || 443 in p -> "Equipo con página web"
            else -> null
        }
    }

    /** Cuáles de los puertos conocidos están abiertos. Sirve para adivinar qué es y para abrir su página. */
    private fun puertosAbiertos(ip: String): List<Int> {
        val abiertos = ArrayList<Int>()
        for (puerto in PUERTOS) runCatching { Socket().use { it.connect(InetSocketAddress(ip, puerto), 280) }; abiertos += puerto }
        return abiertos
    }

    // ---- nombres ----
    private fun inverso(ip: String, router: String): String? = runCatching {
        // Se le pregunta al router: es quien sabe los nombres de su red
        val q = Sondas.consulta(ip.split('.').reversed().joinToString(".") + ".in-addr.arpa", 0x5151); q[q.size - 3] = 12
        DatagramSocket().use { s -> s.soTimeout = 1200; s.send(DatagramPacket(q, q.size, InetAddress.getByName(router), 53)); val r = DatagramPacket(ByteArray(1500), 1500); s.receive(r)
            val d = r.data; if (d[7].toInt() == 0 && d[6].toInt() == 0) return@runCatching null
            var i = q.size; while (d[i].toInt() and 0xC0 != 0xC0 && d[i].toInt() != 0) i += d[i] + 1
            i += (if (d[i].toInt() == 0) 1 else 2) + 10
            leerNombre(d, i).trimEnd('.').removeSuffix(".lan").removeSuffix(".local").removeSuffix(".home").ifEmpty { null }
        }
    }.getOrNull()

    /** Nombre que anuncian Windows, impresoras y servidores de archivos. */
    private fun netbios(ip: String): String? = runCatching {
        val q = ByteArray(50); q[1] = 1; q[5] = 1; q[12] = 0x20; q[13] = 'C'.code.toByte(); q[14] = 'K'.code.toByte(); for (k in 15..44) q[k] = 'A'.code.toByte(); q[47] = 0x21; q[49] = 1
        DatagramSocket().use { s -> s.soTimeout = 900; s.send(DatagramPacket(q, 50, InetAddress.getByName(ip), 137)); val r = DatagramPacket(ByteArray(1500), 1500); s.receive(r); if (r.length < 75 || r.data[56].toInt() == 0) null else String(r.data, 57, 15, Charsets.ISO_8859_1).trim { it <= ' ' }.ifEmpty { null } }
    }.getOrNull()

    /**
     * Escucha los anuncios mDNS (Bonjour) de la red: así se enteran los teléfonos de las impresoras, los
     * Chromecast y las bocinas. Cada aparato contesta por sí mismo, así que lo que diga es de quien lo manda.
     */
    private fun mdns(): Map<String, Pair<String?, String?>> {
        val servicios = listOf("_device-info._tcp.local", "_companion-link._tcp.local", "_airplay._tcp.local", "_raop._tcp.local", "_googlecast._tcp.local", "_androidtvremote2._tcp.local", "_spotify-connect._tcp.local", "_printer._tcp.local", "_ipp._tcp.local", "_ipps._tcp.local", "_smb._tcp.local", "_http._tcp.local", "_workstation._tcp.local", "_sftp-ssh._tcp.local", "_ssh._tcp.local", "_homekit._tcp.local", "_hap._tcp.local", "_matter._tcp.local", "_nvstream._tcp.local", "_adb-tls-connect._tcp.local", "_sleep-proxy._udp.local")
        val grupo = InetAddress.getByName("224.0.0.251"); val res = HashMap<String, Anuncio>()
        runCatching {
            MulticastSocket(5353).use { s ->
                s.soTimeout = 300; runCatching { s.joinGroup(grupo) }; val buf = ByteArray(9000)
                // Dos vueltas: por Wi-Fi los avisos a todos se pierden seguido
                repeat(2) {
                    servicios.forEach { srv -> runCatching { val q = preguntaMdns(srv); s.send(DatagramPacket(q, q.size, grupo, 5353)) }; Thread.sleep(8) }
                    val fin = System.currentTimeMillis() + 1700
                    while (System.currentTimeMillis() < fin) { val r = DatagramPacket(buf, buf.size); if (runCatching { s.receive(r) }.isSuccess) r.address.hostAddress?.let { ip -> runCatching { leerRespuestaMdns(r.data, r.length, res.getOrPut(ip) { Anuncio() }) } } }
                }
                runCatching { s.leaveGroup(grupo) }
            }
        }
        return res.mapValues { (_, a) -> (a.amistoso ?: a.instancia ?: a.host) to a.modelo }
    }
    private class Anuncio { var amistoso: String? = null; var instancia: String? = null; var host: String? = null; var modelo: String? = null }

    /** Televisiones, consolas, routers y bocinas que hablan UPnP: dan nombre, marca y modelo en un archivo. */
    private fun upnp(): Map<String, Pair<String?, String?>> {
        val lugares = HashMap<String, String>()
        runCatching { DatagramSocket().use { s ->
            s.soTimeout = 300; val g = InetAddress.getByName("239.255.255.250")
            repeat(2) { listOf("upnp:rootdevice", "ssdp:all").forEach { st -> val q = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: $st\r\n\r\n".toByteArray(); runCatching { s.send(DatagramPacket(q, q.size, g, 1900)) } }
                val fin = System.currentTimeMillis() + 1500; while (System.currentTimeMillis() < fin) { val r = DatagramPacket(ByteArray(2048), 2048); if (runCatching { s.receive(r) }.isSuccess) Regex("(?im)^location:\\s*(http\\S+)").find(String(r.data, 0, r.length))?.let { m -> r.address.hostAddress?.let { ip -> if (ip in m.groupValues[1]) lugares.putIfAbsent(ip, m.groupValues[1]) } } } }
        } }
        val res = java.util.concurrent.ConcurrentHashMap<String, Pair<String?, String?>>(); val ex = Executors.newFixedThreadPool(6)
        lugares.forEach { (ip, u) -> ex.execute { runCatching { val x = Web.texto(u, 1500).take(60_000)
            fun e(t: String) = Regex("<$t>\\s*([^<]{1,80}?)\\s*</$t>").find(x)?.groupValues?.get(1)?.replace("&amp;", "&")?.replace("&apos;", "'")?.replace("&quot;", "\"")
            val modelo = listOfNotNull(e("manufacturer"), e("modelName") ?: e("modelNumber")).distinct().joinToString(" ").ifEmpty { null }; res[ip] = e("friendlyName")?.substringBefore(" (")?.ifEmpty { null } to modelo } } }
        ex.shutdown(); ex.awaitTermination(4, TimeUnit.SECONDS); return res
    }

    private fun preguntaMdns(nombre: String): ByteArray {
        val partes = nombre.split('.'); val b = java.io.ByteArrayOutputStream()
        b.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))         // una pregunta
        partes.forEach { b.write(it.length); b.write(it.toByteArray()) }; b.write(0)
        b.write(byteArrayOf(0, 12, 0, 1))                                 // PTR, clase IN
        return b.toByteArray()
    }

    /** Recorre todas las respuestas de un aparato y se queda con el nombre más humano y el modelo. */
    private fun leerRespuestaMdns(d: ByteArray, largo: Int, a: Anuncio) {
        if (largo < 12 || d[2].toInt() and 0x80 == 0) return                  // las preguntas de otros no dicen nada
        fun u(i: Int) = (d[i].toInt() and 0xff) shl 8 or (d[i + 1].toInt() and 0xff)
        val total = u(6) + u(8) + u(10); var i = 12; repeat(u(4)) { i = finNombre(d, i) + 4 }
        repeat(total) {
            if (i + 10 > largo) return
            val nombre = leerNombre(d, i); i = finNombre(d, i); val tipo = u(i); val len = u(i + 8); val datos = i + 10; i = datos + len; if (i > largo) return
            when (tipo) {
                1 -> if (a.host == null) a.host = nombre.removeSuffix(".local").ifEmpty { null }
                12 -> { val inst = leerNombre(d, datos); val s = inst.indexOf("._"); if (s > 0 && !inst.startsWith("_")) { val n = inst.substring(0, s).substringAfter('@'); val feo = Regex("(?i)^([0-9a-f]{12,}|[0-9a-f-]{32,}|.*[0-9a-f]{20,}.*)$").matches(n); if (!feo && (a.instancia?.length ?: 99) > n.length) a.instancia = n } }
                16 -> { var j = datos; while (j < datos + len) { val n = d[j].toInt() and 0xff; if (n == 0 || j + 1 + n > datos + len) break; val t = String(d, j + 1, n); j += n + 1
                    val c = t.substringBefore('=').lowercase(); val v = t.substringAfter('=', "").trim(); if (v.isEmpty()) continue
                    when (c) { "fn" -> a.amistoso = v; "md", "model", "ty", "usb_mdl", "am" -> if (a.modelo == null || c == "md" || c == "ty") a.modelo = v } } }
            }
        }
    }

    /** Lee un nombre de DNS con sus "saltos" (compresión) y lo devuelve con puntos. */
    private fun leerNombre(d: ByteArray, inicio: Int): String {
        val s = StringBuilder(); var i = inicio; var saltos = 0
        while (saltos < 20) {
            val n = d[i].toInt() and 0xff
            if (n == 0) break
            if (n and 0xC0 == 0xC0) { i = (n and 0x3f) shl 8 or (d[i + 1].toInt() and 0xff); saltos++; continue }
            if (i + 1 + n > d.size) break
            s.append(String(d, i + 1, n)).append('.'); i += n + 1
        }
        return s.toString().trimEnd('.')
    }

    /** Dónde termina un nombre dentro del paquete (para seguir leyendo lo que va después). */
    private fun finNombre(d: ByteArray, inicio: Int): Int {
        var i = inicio
        while (i < d.size) { val n = d[i].toInt() and 0xff; if (n == 0) return i + 1; if (n and 0xC0 == 0xC0) return i + 2; i += n + 1 }
        return i
    }
}
