package com.lalocf.wifidriver.red

import android.content.Context
import com.lalocf.wifidriver.motor.Motor
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class Equipo(val ip: String, val mac: String) {
    @Volatile var nombre: String? = null; @Volatile var ms: Float? = null; var marca: String? = null
    /** Las direcciones inventadas por el propio aparato llevan esta marca. Lo hacen casi todos los teléfonos. */
    val privada get() = mac.substring(0, 2).toInt(16) and 2 != 0
    val orden get() = ip.split('.').fold(0L) { a, x -> a * 256 + x.toLong() }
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
    /** Pregunta quién hay en la red y luego averigua nombres. Va avisando conforme los sabe. */
    fun buscar(c: Context, router: String, avance: (List<Equipo>, Boolean) -> Unit) {
        val l = Motor.equipos().lineSequence().filter { '|' in it }.map { it.split('|').let { p -> Equipo(p[0], p[1]) } }.sortedBy { it.orden }.toList()
        l.forEach { e -> if (!e.privada) e.marca = Marcas.de(c, e.mac) }
        avance(l, false); val ex = Executors.newFixedThreadPool(12)
        l.forEach { e -> ex.execute {
            e.ms = runCatching { Eco(e.ip).use { it.medir(800) } }.getOrNull()
            e.nombre = netbios(e.ip) ?: inverso(e.ip, router); avance(l, false)
        } }
        ex.shutdown(); ex.awaitTermination(20, TimeUnit.SECONDS); avance(l, true)
    }

    private fun inverso(ip: String, router: String): String? = runCatching {
        // Se le pregunta al router: es quien sabe los nombres de su red
        val q = Sondas.consulta(ip.split('.').reversed().joinToString(".") + ".in-addr.arpa", 0x5151); q[q.size - 3] = 12
        DatagramSocket().use { s -> s.soTimeout = 1200; s.send(DatagramPacket(q, q.size, InetAddress.getByName(router), 53)); val r = DatagramPacket(ByteArray(1500), 1500); s.receive(r)
            val d = r.data; if (d[7].toInt() == 0 && d[6].toInt() == 0) return@runCatching null
            var i = q.size; while (d[i].toInt() and 0xC0 != 0xC0 && d[i].toInt() != 0) i += d[i] + 1
            i += (if (d[i].toInt() == 0) 1 else 2) + 10; val s2 = StringBuilder(); var saltos = 0
            while (saltos < 10) { val n = d[i].toInt() and 0xff; if (n == 0) break; if (n and 0xC0 == 0xC0) { i = (n and 0x3f) shl 8 or (d[i + 1].toInt() and 0xff); saltos++; continue }; s2.append(String(d, i + 1, n)).append('.'); i += n + 1 }
            s2.toString().trimEnd('.').removeSuffix(".lan").removeSuffix(".local").removeSuffix(".home").ifEmpty { null }
        }
    }.getOrNull()

    /** Nombre que anuncian Windows, impresoras y servidores de archivos. */
    private fun netbios(ip: String): String? = runCatching {
        val q = ByteArray(50); q[1] = 1; q[5] = 1; q[12] = 0x20; q[13] = 'C'.code.toByte(); q[14] = 'K'.code.toByte(); for (k in 15..44) q[k] = 'A'.code.toByte(); q[47] = 0x21; q[49] = 1
        DatagramSocket().use { s -> s.soTimeout = 900; s.send(DatagramPacket(q, 50, InetAddress.getByName(ip), 137)); val r = DatagramPacket(ByteArray(1500), 1500); s.receive(r); if (r.length < 75 || r.data[56].toInt() == 0) null else String(r.data, 57, 15, Charsets.ISO_8859_1).trim { it <= ' ' }.ifEmpty { null } }
    }.getOrNull()
}
