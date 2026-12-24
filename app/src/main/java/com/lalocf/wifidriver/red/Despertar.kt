package com.lalocf.wifidriver.red

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Wake-on-LAN: el "paquete mágico" que enciende una computadora dormida por su dirección física. */
object Despertar {
    /** [mac] como aa:bb:cc:dd:ee:ff. [broadcast] es la dirección de difusión de la red (ver [difusion]). */
    fun magico(mac: String, broadcast: String): Boolean = runCatching {
        val m = mac.split(':', '-').map { it.toInt(16).toByte() }; require(m.size == 6)
        val p = ByteArray(102); for (i in 0..5) p[i] = 0xFF.toByte(); for (i in 0..15) for (j in 0..5) p[6 + i * 6 + j] = m[j]
        DatagramSocket().use { s ->
            s.broadcast = true
            // Los dos puertos de siempre, a la difusión de la red y a la general
            for (ip in listOf(broadcast, "255.255.255.255")) for (puerto in listOf(9, 7))
                runCatching { s.send(DatagramPacket(p, p.size, InetAddress.getByName(ip), puerto)) }
        }
        true
    }.getOrDefault(false)

    /** Dirección de difusión de la red a partir de una IP y su prefijo (p. ej. 192.168.1.23 /24 -> 192.168.1.255). */
    fun difusion(ipPunteada: String, prefijo: Int): String = runCatching {
        val o = ipPunteada.split('.').map { it.toInt() }; if (o.size != 4) return "255.255.255.255"
        val ip = (o[0] shl 24) or (o[1] shl 16) or (o[2] shl 8) or o[3]
        val host = if (prefijo in 1..31) (1 shl (32 - prefijo)) - 1 else if (prefijo == 32) 0 else -1
        val b = ip or host
        "${(b ushr 24) and 0xff}.${(b ushr 16) and 0xff}.${(b ushr 8) and 0xff}.${b and 0xff}"
    }.getOrDefault("255.255.255.255")
}
