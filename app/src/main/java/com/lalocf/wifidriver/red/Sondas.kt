package com.lalocf.wifidriver.red

import android.net.Network
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileDescriptor
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer

/** Ping de verdad (ICMP), sin abrir otro programa. */
class Eco(host: String, red: Network? = null, private val peso: Int = 64) : AutoCloseable {
    val ip: InetAddress = (red?.getAllByName(host) ?: InetAddress.getAllByName(host)).let { v -> v.firstOrNull { it is java.net.Inet4Address } ?: v.first() }
    private val fd: FileDescriptor = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP).also { if (red != null) Sondas.amarrar(it, red); Os.connect(it, ip, 0) }
    private var seq = 0

    /** Milisegundos, o null si no regresó a tiempo. */
    fun medir(espera: Int = 1000): Float? {
        seq = (seq + 1) and 0xffff
        val b = ByteBuffer.allocate(peso); b.put(8.toByte()).put(0.toByte()).putShort(0).putShort(0).putShort(seq.toShort()); while (b.hasRemaining()) b.put(0x55.toByte()); b.flip()
        val t = System.nanoTime(); Os.write(fd, b); val r = ByteBuffer.allocate(256)
        while (true) {
            val queda = espera - ((System.nanoTime() - t) / 1_000_000).toInt(); if (queda <= 0) return null
            val p = StructPollfd().also { it.fd = fd; it.events = OsConstants.POLLIN.toShort() }
            if (Os.poll(arrayOf(p), queda) <= 0) return null
            r.clear(); val n = Os.read(fd, r); r.flip()
            if (n >= 8 && r.get(0).toInt() == 0 && (r.getShort(6).toInt() and 0xffff) == seq) return (System.nanoTime() - t) / 1e6f
        }
    }
    override fun close() { runCatching { Os.close(fd) } }
}

object Sondas {
    /** Lo que tarda en abrirse una conexión: sirve donde el ping está bloqueado. */
    fun tcp(host: String, puerto: Int = 443, espera: Int = 2000, red: Network? = null): Float? = runCatching {
        val a = InetSocketAddress(red?.getByName(host) ?: InetAddress.getByName(host), puerto); Socket().use { if (red != null) { it.bind(InetSocketAddress(0)); com.lalocf.wifidriver.motor.DriverService.actual?.protect(it); red.bindSocket(it) }; val t = System.nanoTime(); it.connect(a, espera); (System.nanoTime() - t) / 1e6f }
    }.getOrNull()

    /** Hace que un socket salga por esa red aunque el adaptador esté conectado. */
    fun amarrar(fd: FileDescriptor, red: Network) = ParcelFileDescriptor.dup(fd).use { com.lalocf.wifidriver.motor.DriverService.actual?.protect(it.fd); red.bindSocket(it.fileDescriptor) }

    private val nombres = listOf("google.com", "youtube.com", "facebook.com", "whatsapp.com", "tiktok.com", "amazon.com", "roblox.com", "github.com")
    /** Pregunta [cuantos] nombres a un DNS. Regresa la mediana y cuántos contestó. */
    fun dns(servidor: String, cuantos: Int = 8): Pair<Float?, Int> {
        val v = mutableListOf<Float>()
        runCatching { DatagramSocket().use { s ->
            s.connect(InetSocketAddress(servidor, 53)); s.soTimeout = 1500
            nombres.take(cuantos).forEachIndexed { k, h ->
                val q = consulta(h, 0x4100 + k); val t = System.nanoTime()
                runCatching { s.send(DatagramPacket(q, q.size)); val r = DatagramPacket(ByteArray(1500), 1500); do s.receive(r) while (r.data[0] != q[0] || r.data[1] != q[1]); v += (System.nanoTime() - t) / 1e6f }
            }
        } }
        return (if (v.isEmpty()) null else v.sorted()[v.size / 2]) to v.size
    }
    fun consulta(h: String, id: Int): ByteArray = ByteBuffer.allocate(18 + h.length).apply {
        putShort(id.toShort()).putShort(0x0100).putShort(1).putShort(0).putShort(0).putShort(0)
        h.split('.').forEach { put(it.length.toByte()).put(it.toByteArray()) }; put(0).putShort(1).putShort(1)
    }.array()

    class Salto(val n: Int, val ip: String?, val ms: Float?, val nombre: String?)
    /** Por dónde pasan los datos hasta llegar. Usa el ping del sistema, que sí ve quién rechazó el paquete. */
    fun ruta(host: String, sigue: () -> Boolean, salto: (Salto) -> Unit) {
        val meta = InetAddress.getAllByName(host).firstOrNull { it is java.net.Inet4Address }?.hostAddress ?: return; var mudos = 0
        for (n in 1..30) {
            if (!sigue()) return
            var ip: String? = null; var ms: Float? = null
            for (k in 0..1) {
                val t = System.nanoTime(); val p = ProcessBuilder("/system/bin/ping", "-n", "-c", "1", "-W", "1", "-t", "$n", meta).redirectErrorStream(true).start()
                val s = p.inputStream.bufferedReader().readText(); p.waitFor()
                ip = Regex("(?i)from ([0-9.]+)").find(s)?.groupValues?.get(1)?.trimEnd('.')
                if (ip != null) { ms = Regex("time=([0-9.]+)").find(s)?.groupValues?.get(1)?.toFloat() ?: ((System.nanoTime() - t) / 1e6f); break }
            }
            val nombre = ip?.let { i -> runCatching { InetAddress.getByName(i).canonicalHostName.takeIf { it != i } }.getOrNull() }
            salto(Salto(n, ip, ms, nombre)); mudos = if (ip == null) mudos + 1 else 0
            if (ip == meta || mudos >= 6) return
        }
    }
}
