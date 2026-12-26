package com.lalocf.wifidriver.motor

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import com.lalocf.wifidriver.red.Web
import org.json.JSONObject
import java.util.Locale

/** En qué país está registrada cada dirección. La tabla viene en la app: no se le pregunta a nadie. */
object Paises {
    class Pais(val codigo: String, val lat: Float, val lon: Float) { val nombre: String = CORTOS[codigo] ?: Locale("", codigo).getDisplayCountry(Locale("es", "MX")).ifEmpty { codigo } }
    private var desde = IntArray(0); private var cual = ByteArray(0); @Volatile private var lista: List<Pais> = emptyList(); private val CORTOS = mapOf("US" to "Estados Unidos", "GB" to "Reino Unido", "CZ" to "Chequia")
    /** Fuera del hilo principal: son 330 mil tramos. */
    @Synchronized fun cargar(c: Context): List<Pais> {
        if (lista.isNotEmpty()) return lista
        val b = c.assets.open("ip.bin").use { it.readBytes() }; var n = 0; var i = 0; val d = IntArray(b.size / 2); val k = ByteArray(b.size / 2); var a = 0L
        while (i < b.size) { var x = 0L; var s = 0; while (true) { val v = b[i++].toInt(); x = x or ((v and 127).toLong() shl s); s += 7; if (v >= 0) break }; a += x; d[n] = a.toInt(); k[n++] = b[i++] }
        desde = d.copyOf(n); cual = k.copyOf(n)
        lista = c.assets.open("paises.txt").bufferedReader().useLines { l -> l.filter { it.count { x -> x == '|' } == 2 }.map { it.split('|').let { v -> Pais(v[0], v[1].toFloat(), v[2].toFloat()) } }.toList() }; return lista
    }
    fun de(ip: String): Pais? { val v = ip.split('.').mapNotNull { it.toIntOrNull() }; if (v.size != 4 || lista.isEmpty()) return null; return de(v[0] shl 24 or (v[1] shl 16) or (v[2] shl 8) or v[3]) }
    fun de(ip: Int): Pais? { val x = ip xor Int.MIN_VALUE; var a = 0; var b = desde.size - 1; if (b < 0) return null; while (a < b) { val m = (a + b + 1) ushr 1; if ((desde[m] xor Int.MIN_VALUE) <= x) a = m else b = m - 1 }; return lista.getOrNull((cual[a].toInt() and 255) - 1) }
    fun porCodigo(c: String) = lista.firstOrNull { it.codigo == c }

    class Trato(val pais: Pais, val baja: Long, val sube: Long, val hace: Long, val quien: List<Triple<Int, String, Long>>)
    /** Con qué países se habló en los últimos minutos, del que más al que menos. */
    fun ahora(): List<Trato> = Motor.mundo().lineSequence().mapNotNull { l -> l.split('|', limit = 6).takeIf { it.size == 6 } }.mapNotNull { v -> de(v[0])?.let { it to v } }.groupBy({ it.first }, { it.second }).map { (p, v) ->
        Trato(p, v.sumOf { it[3].toLong() }, v.sumOf { it[2].toLong() }, v.minOf { it[4].toLong() }, v.map { Triple(it[1].toInt(), it[5], it[2].toLong() + it[3].toLong()) }.sortedByDescending { it.third }) }.sortedByDescending { it.baja + it.sube }
}

/** Dónde está el teléfono, más o menos (unos 10 km). Solo con el permiso que ya dio la persona. */
object Zona {
    @SuppressLint("MissingPermission") fun leer(c: Context): Pair<Double, Double>? {
        if (c.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return guardada()
        val m = c.getSystemService(LocationManager::class.java); val l = runCatching { m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) }.maxByOrNull { it.time } }.getOrNull() ?: return guardada()
        val a = Math.round(l.latitude * 10) / 10.0; val b = Math.round(l.longitude * 10) / 10.0; Mem.pon("zona", "$a,$b"); return a to b
    }
    private fun guardada() = Mem.s("zona")?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
}

/** El clima de afuera, para el cielo del dibujo. Se pregunta a open-meteo.com con la zona redondeada, cada media hora y solo con la app abierta. */
object Clima {
    class Hoy(val grados: Float, val nubes: Float, val lluvia: Float, val nieve: Boolean, val rayos: Boolean, val codigo: Int, val cuando: Long)
    var activo get() = Mem.b("climaReal", false); set(v) { Mem.pon("climaReal", v); if (!v) hoy = null }
    @Volatile var hoy: Hoy? = null; private set
    @Volatile private var pidiendo = false; private var toca = 0L
    fun revisar(c: Context) {
        val t = System.currentTimeMillis(); if (!activo || pidiendo || t < toca) return
        pidiendo = true; toca = t + 120_000; val app = c.applicationContext
        kotlin.concurrent.thread(name = "clima") { try { val z = Zona.leer(app) ?: return@thread; hoy = leer(Web.texto("https://api.open-meteo.com/v1/forecast?latitude=${z.first}&longitude=${z.second}&current=temperature_2m,weather_code,cloud_cover,precipitation")); toca = t + 1_800_000 } catch (e: Exception) { Motor.anotar("clima: $e") } finally { pidiendo = false } }
    }
    fun leer(s: String): Hoy { val o = JSONObject(s).getJSONObject("current"); val k = o.getInt("weather_code"); val mm = o.optDouble("precipitation", 0.0).toFloat()
        val ll = when (k) { 51, 56 -> .22f; 53, 61, 80 -> .4f; 55, 57, 63, 66, 81 -> .62f; 65, 67, 82, 95, 96, 99 -> .95f; else -> 0f }
        return Hoy(o.getDouble("temperature_2m").toFloat(), maxOf(o.optDouble("cloud_cover", 0.0).toFloat() / 100f, if (k == 45 || k == 48) .9f else 0f), maxOf(ll, if (k < 45) 0f else (mm / 6f).coerceAtMost(1f)), k in 71..77 || k == 85 || k == 86, k >= 95, k, System.currentTimeMillis()) }
    fun palabra(h: Hoy) = when (h.codigo) { 0 -> "despejado"; 1, 2 -> "algo nublado"; 3 -> "nublado"; 45, 48 -> "con neblina"; in 51..57 -> "con llovizna"; in 61..67, in 80..82 -> "lloviendo"; in 71..77, 85, 86 -> "nevando"; in 95..99 -> "con tormenta"; else -> "" }
}
