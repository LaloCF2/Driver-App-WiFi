package com.lalocf.wifidriver.motor

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock

/** Lo que la persona sabe de los equipos de su red: cómo los llama, cuáles son suyos y cuándo aparecieron. */
object Conocidos {
    private lateinit var p: SharedPreferences
    fun iniciar(c: Context) { if (!::p.isInitialized) p = c.applicationContext.getSharedPreferences("conocidos", Context.MODE_PRIVATE) }
    private fun k(mac: String) = mac.replace(":", "").lowercase()

    fun etiqueta(mac: String): String? = p.getString("n_${k(mac)}", null)
    fun etiquetar(mac: String, n: String?) = p.edit().apply { if (n.isNullOrBlank()) remove("n_${k(mac)}") else putString("n_${k(mac)}", n.trim().take(40)) }.apply()
    fun mio(mac: String) = p.getBoolean("mio_${k(mac)}", false)
    fun ponerMio(mac: String, b: Boolean) = p.edit().putBoolean("mio_${k(mac)}", b).apply()

    /** true si nunca lo habíamos visto. */
    fun nuevo(mac: String) = !p.contains("v_${k(mac)}")
    fun registrar(mac: String) { val kk = "v_${k(mac)}"; if (!p.contains(kk)) p.edit().putLong(kk, System.currentTimeMillis() / 1000).apply() }
    fun visto(mac: String): Long = p.getLong("v_${k(mac)}", 0)

    /** La primera búsqueda no marca nada como nuevo: se registran todos en silencio. */
    fun hayHistoria() = p.getBoolean("hist", false)
    fun marcarHistoria() { if (!hayHistoria()) p.edit().putBoolean("hist", true).apply() }

    /** Direcciones físicas de los equipos marcados como míos, para despertarlos. */
    fun mios(): List<String> = p.all.keys.filter { it.startsWith("mio_") && p.getBoolean(it, false) }.map { it.substring(4).chunked(2).joinToString(":") }

    /** Nombres y cuáles son míos, para el otro aparato. */
    fun lleva() = org.json.JSONObject().apply { p.all.forEach { (k, v) -> if (k.startsWith("n_") && v is String) put(k, v) else if (k.startsWith("mio_") && v == true) put(k, true) } }
    fun trae(o: org.json.JSONObject): Int { var n = 0; val e = p.edit(); for (k in o.keys()) { if (p.contains(k)) continue; if (k.startsWith("n_")) { e.putString(k, o.getString(k).take(40)); n++ } else if (k.startsWith("mio_")) e.putBoolean(k, true) }; e.apply(); return n }
    fun olvidar(mac: String) { val x = k(mac); p.edit().remove("n_$x").remove("mio_$x").remove("v_$x").apply() }
}

/**
 * Decide qué equipos ameritan un aviso. Recuerda los de cada red aunque se apague la app; la primera
 * hora en una red solo aprende, porque los teléfonos dormidos tardan en aparecer.
 */
object Guardian {
    private const val APRENDE = 3_600_000L
    private lateinit var p: SharedPreferences
    fun iniciar(c: Context) { if (!::p.isInitialized) p = c.applicationContext.getSharedPreferences("guardian", Context.MODE_PRIVATE) }

    /** Los que no se habían visto nunca en esta red y la persona no conoce. */
    fun revisar(red: String, macs: List<String>, ahora: Long = System.currentTimeMillis()): List<String> {
        if (red.isEmpty() || macs.isEmpty()) return emptyList()
        val desde = p.getLong("t_$red", 0); val vistos = p.getStringSet("v_$red", emptySet())!!; val faltan = macs.filter { it !in vistos }
        if (faltan.isNotEmpty() || desde == 0L) p.edit().putStringSet("v_$red", vistos + faltan).putLong("t_$red", if (desde == 0L) ahora else desde).apply()
        if (desde == 0L || ahora - desde < APRENDE) return emptyList()
        return faltan.filter { !Conocidos.mio(it) && Conocidos.etiqueta(it) == null && Conocidos.nuevo(it) }
    }
}

/** Lleva la cuenta de cuándo se cae el internet y por cuánto, aunque la app no esté en pantalla. */
object Cortes {
    private lateinit var p: SharedPreferences
    private val eventos = ArrayDeque<LongArray>()   // [inicio, fin] en milisegundos de reloj; fin 0 = sigue caído
    var caido = false; private set
    private var marca = 0L                           // elapsedRealtime del último conteo; 0 = sin vigilar

    fun iniciar(c: Context) { if (!::p.isInitialized) { p = c.applicationContext.getSharedPreferences("cortes", Context.MODE_PRIVATE); cargar() } }
    fun vigilando() = marca != 0L

    @Synchronized fun empezar() { if (marca == 0L) marca = SystemClock.elapsedRealtime() }
    @Synchronized fun pausar() {
        acumular(); marca = 0L
        if (caido) { caido = false; eventos.lastOrNull()?.let { if (it[1] == 0L) { it[1] = System.currentTimeMillis(); guardar() } } }
    }

    /** El servicio lo llama tras cada revisión del internet. */
    @Synchronized fun reporte(bueno: Boolean) {
        acumular()
        if (!bueno && !caido) { caido = true; eventos.addLast(longArrayOf(System.currentTimeMillis(), 0)); while (eventos.size > 60) eventos.removeFirst(); guardar(); Avisos.internet(true, 0) }
        else if (bueno && caido) { caido = false; val u = eventos.lastOrNull(); u?.let { it[1] = System.currentTimeMillis() }; guardar(); Avisos.internet(false, u?.let { it[1] - it[0] } ?: 0) }
    }

    private fun acumular() {
        if (marca == 0L) return
        val n = SystemClock.elapsedRealtime(); val d = ((n - marca) / 1000).coerceAtLeast(0); marca = n
        if (d > 0) { val clave = if (caido) "abajo" else "arriba"; p.edit().putLong(clave, p.getLong(clave, 0) + d).apply() }
    }

    @Synchronized fun arriba(): Long { acumular(); return p.getLong("arriba", 0) }
    @Synchronized fun abajo(): Long { acumular(); return p.getLong("abajo", 0) }
    @Synchronized fun eventos(): List<LongArray> { acumular(); return eventos.toList().asReversed() }
    @Synchronized fun borrar() { eventos.clear(); p.edit().clear().apply(); caido = false; if (marca != 0L) marca = SystemClock.elapsedRealtime() }

    private fun cargar() {
        p.getString("ev", null)?.split(';')?.forEach { val x = it.split(','); if (x.size == 2) runCatching { eventos.addLast(longArrayOf(x[0].toLong(), x[1].toLong())) } }
        caido = eventos.lastOrNull()?.let { it[1] == 0L } ?: false
    }
    private fun guardar() { p.edit().putString("ev", eventos.joinToString(";") { "${it[0]},${it[1]}" }).apply() }
}
