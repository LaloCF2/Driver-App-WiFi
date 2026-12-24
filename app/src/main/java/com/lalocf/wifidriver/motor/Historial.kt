package com.lalocf.wifidriver.motor

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate

/** Últimos minutos del enlace, una muestra por segundo. Solo en el hilo principal. */
class Serie(private val tope: Int) {
    private val v = FloatArray(tope); private var fin = 0
    var n = 0; private set
    fun mas(x: Float) { v[fin] = x; fin = (fin + 1) % tope; if (n < tope) n++ }
    /** 0 es la más vieja de las guardadas. NaN: no hubo dato. */
    operator fun get(i: Int) = v[(fin - n + i + tope) % tope]
    fun ultimos(k: Int): FloatArray { val m = minOf(k, n); return FloatArray(m) { get(n - m + it) } }
    fun limpiar() { n = 0; fin = 0 }
}

object Historial {
    const val TOPE = 600
    val bajada = Serie(TOPE); val subida = Serie(TOPE); val senal = Serie(TOPE); val enlace = Serie(TOPE)
    fun limpiar() { bajada.limpiar(); subida.limpiar(); senal.limpiar(); enlace.limpiar() }
}

/** Datos que pasaron por el adaptador, por día. */
object Consumo {
    private lateinit var p: SharedPreferences
    private var hoy = 0L; private var b = 0L; private var s = 0L; private var sinGuardar = 0L
    fun iniciar(c: Context) { if (!::p.isInitialized) { p = c.applicationContext.getSharedPreferences("consumo", Context.MODE_PRIVATE); cargar(LocalDate.now().toEpochDay()) } }
    private fun cargar(d: Long) { hoy = d; val (x, y) = dia(d); b = x; s = y }
    private fun guardar() { p.edit().putString("$hoy", "$b,$s").apply(); sinGuardar = 0 }

    fun sumar(bajo: Long, subio: Long) {
        if (bajo <= 0 && subio <= 0) return
        val d = LocalDate.now().toEpochDay(); if (d != hoy) { guardar(); cargar(d) }
        b += bajo; s += subio; sinGuardar += bajo + subio
        if (sinGuardar > 5_000_000) guardar()
    }
    fun cerrar() { if (sinGuardar > 0) guardar() }
    fun dia(d: Long): Pair<Long, Long> = if (d == hoy && b + s > 0) b to s else p.getString("$d", null)?.split(',')?.let { it[0].toLong() to it[1].toLong() } ?: (0L to 0L)
    fun ultimos(dias: Int): List<Pair<Long, Pair<Long, Long>>> { val h = LocalDate.now().toEpochDay(); return (dias - 1 downTo 0).map { (h - it) to dia(h - it) } }
    fun desde(d: Long): Pair<Long, Long> { val h = LocalDate.now().toEpochDay(); var x = 0L; var y = 0L; for (k in d..h) dia(k).let { x += it.first; y += it.second }; return x to y }
    fun borrar() { p.edit().clear().apply(); b = 0; s = 0; sinGuardar = 0 }
}
