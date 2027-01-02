package com.lalocf.wifidriver.red

import android.net.Network
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * Las cuentas de las mediciones, en un solo lugar. Se usa la mediana y no el promedio: un paquete que se
 * tardó de más no debe cambiar el resultado, pero sí contar en la variación.
 */
class Ping(val v: List<Float?>) {
    private val b = v.filterNotNull()
    val mediana: Float? = if (b.isEmpty()) null else b.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }
    val minimo = b.minOrNull()
    /** Cuánto cambia de un paquete al siguiente. */
    val variacion = if (b.size < 2) 0f else b.zipWithNext { x, y -> abs(x - y) }.average().toFloat()
    val perdidos = if (v.isEmpty()) 100f else (v.size - b.size) * 100f / v.size
    /** Lo tarde que llega el peor de cada diez: lo que se siente como tirón. */
    val malo = if (b.isEmpty()) null else b.sorted()[(b.size * 9 / 10).coerceAtMost(b.size - 1)]
}

object Medir {
    /** El primero no cuenta: carga con despertar la radio y averiguar direcciones. */
    fun ping(h: String, n: Int, espera: Long, red: Network? = null, peso: Int = 64, sigue: () -> Boolean = { true }): Ping {
        val prio = android.os.Process.getThreadPriority(android.os.Process.myTid()); runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
        try {
            val v = ArrayList<Float?>(); runCatching { Eco(h, red, peso).use { e -> e.medir(1000); repeat(n) { if (!sigue() || v.size == 4 && v.all { it == null }) return@use; v += runCatching { e.medir(1000) }.getOrNull(); Thread.sleep(espera) } } }
            if (v.any { it != null }) return Ping(v)
            // Sin respuesta al ping: puede estar bloqueado, así que se mide lo que tarda en abrir una conexión
            val u = (0..minOf(n, 8)).map { if (sigue()) Sondas.tcp(h, 443, 1500, red) else null }.drop(1); return Ping(if (u.any { it != null }) u else v.ifEmpty { listOf(null) })
        } finally { runCatching { android.os.Process.setThreadPriority(prio) } }
    }
    /** Mbps de una descarga de [bytes]. Descarta el arranque. */
    fun bajadaCorta(bytes: Int, red: Network? = null): Float? = runCatching {
        val u = URL("https://speed.cloudflare.com/__down?bytes=$bytes"); ((red?.openConnection(u) ?: u.openConnection()) as HttpURLConnection).run {
            connectTimeout = 5000; readTimeout = 5000; useCaches = false
            try { inputStream.use { i -> val b = ByteArray(65536); var n = 0L; var t0 = 0L; var n0 = 0L; val ini = System.nanoTime(); val fin = ini + 12_000_000_000L; while (System.nanoTime() < fin) { val k = i.read(b); if (k < 0) break; n += k; if (t0 == 0L && (n > bytes / 5 || System.nanoTime() - ini > 3_000_000_000L)) { t0 = System.nanoTime(); n0 = n } }; if (t0 == 0L || n == n0) null else (n - n0) * 8000f / (System.nanoTime() - t0) } } finally { disconnect() }
        }
    }.getOrNull()
    /** Baja del servidor con [hilos] conexiones durante [ms] y regresa los Mbps de cada cuarto de segundo, ya sin el arranque. */
    fun tramos(s: Servidor, hilos: Int, ms: Long, sigue: () -> Boolean): List<Float> {
        val n = java.util.concurrent.atomic.AtomicLong(); val fin = android.os.SystemClock.elapsedRealtime() + ms; fun va() = sigue() && android.os.SystemClock.elapsedRealtime() < fin
        val h = (1..hilos).map { k -> kotlin.concurrent.thread(name = "tramo$k") { Thread.sleep(k * 60L); while (va()) runCatching { Web.abrir("${s.baja}${if ('?' in s.baja) '&' else '?'}ckSize=100&r=${System.nanoTime()}", 6000).run { try { inputStream.use { i -> val b = ByteArray(65536); while (va()) { val x = i.read(b); if (x < 0) break; n.addAndGet(x.toLong()) } } } finally { disconnect() } } }.onFailure { Thread.sleep(200) } } }
        val v = ArrayList<Float>(); val t0 = android.os.SystemClock.elapsedRealtime(); var t = t0; var a = 0L
        while (va()) { Thread.sleep(250); val q = android.os.SystemClock.elapsedRealtime(); val b = n.get(); if (q - t0 > 2200) v += (b - a) * 8f / 1000f / (q - t).coerceAtLeast(1); t = q; a = b }
        h.forEach { it.join(1200) }; return v
    }
    /** Mbps parejos a partir de tramos cortos: fuera lo más bajo (arranques y tropiezos) y lo más alto (ráfagas guardadas en el camino). */
    fun parejo(v: List<Float>): Float { if (v.isEmpty()) return 0f; val s = v.sorted(); val a = s.size / 4; val b = s.size - s.size / 10; return s.subList(a, maxOf(b, a + 1)).average().toFloat() }
}
