package com.lalocf.wifidriver.motor

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Lo que guardó la caja negra, repartido en ratos iguales para dibujarlo. NaN: en ese rato no hubo dato. */
object Historia {
    enum class Lapso(val nombre: String, val pedazos: Int, val ms: Long) {
        HORA("Hora", 60, 60_000L), DIA("Día", 48, 1_800_000L), SEMANA("Semana", 56, 10_800_000L), MES("Mes", 30, 86_400_000L)
    }
    class Datos(val lapso: Lapso, val desde: Long, val rapido: FloatArray, val sube: FloatArray, val ping: FloatArray, val senal: FloatArray, val cortes: List<Int>) {
        fun hora(i: Int) = desde + i * lapso.ms
        val hay get() = (0 until lapso.pedazos).any { !rapido[it].isNaN() || !ping[it].isNaN() }
    }
    /** [atras]: 0 lo de ahora, 1 el lapso anterior. Fuera del hilo principal. */
    fun juntar(l: Lapso, atras: Int = 0, red: String? = null, ahora: Long = System.currentTimeMillis()): Datos {
        val z = ZoneId.systemDefault()
        // Los pedazos caen en horas redondas: el de las 3 pm empieza a las 3 y no a las 2:47
        val fin = if (l == Lapso.HORA) ahora / l.ms * l.ms + l.ms else { val hoy = LocalDate.now().atStartOfDay(z).toInstant().toEpochMilli(); hoy + ((ahora - hoy) / l.ms + 1) * l.ms }
        val n = l.pedazos; val desde = fin - (atras + 1L) * n * l.ms; val hasta = desde + n * l.ms
        val r = FloatArray(n) { Float.NaN }; val s = FloatArray(n) { Float.NaN }; val g = Array(n) { ArrayList<Float>() }; val k = Array(n) { ArrayList<Float>() }
        Caja.leer(red).forEach { m -> if (m.t < desde || m.t >= hasta) return@forEach; val i = ((m.t - desde) / l.ms).toInt()
            if (r[i].isNaN() || m.tope > r[i]) r[i] = m.tope; if (s[i].isNaN() || m.sube > s[i]) s[i] = m.sube; if (m.ping > 0) g[i] += m.ping; if (m.senal < 0) k[i] += m.senal.toFloat() }
        // La caja guarda un mes; de cada día suelto queda además lo mejor, aunque la caja ya lo haya soltado
        if (l == Lapso.MES && red == null) Dias.juntar().forEach { (d, x) -> val i = ((LocalDate.ofEpochDay(d).atStartOfDay(z).toInstant().toEpochMilli() - desde) / l.ms).toInt(); if (i in 0 until n && r[i].isNaN()) r[i] = x.mejor }
        fun medio(v: List<Float>) = if (v.isEmpty()) Float.NaN else v.sorted()[v.size / 2]
        val c = Cortes.eventos().mapNotNull { e -> if (e[0] in desde until hasta) ((e[0] - desde) / l.ms).toInt() else null }.distinct()
        return Datos(l, desde, r, s, FloatArray(n) { medio(g[it]) }, FloatArray(n) { medio(k[it]) }, c)
    }
    /** Lo que salta a la vista, en una frase. */
    fun frase(d: Datos): String? {
        val v = d.rapido.withIndex().filter { !it.value.isNaN() && it.value > .5f }; if (v.size < 3) return null
        val m = v.maxByOrNull { it.value }!!; val p = d.ping.withIndex().filter { !it.value.isNaN() }.maxByOrNull { it.value }; fun cuando(i: Int): String { val x = Instant.ofEpochMilli(d.hora(i)).atZone(ZoneId.systemDefault()); val f = when (d.lapso) { Lapso.MES -> "EEEE d"; Lapso.SEMANA -> "EEEE, h a"; else -> "h:mm a" }; return x.format(java.time.format.DateTimeFormatter.ofPattern(f, java.util.Locale("es", "MX"))).replace("a. m.", "am").replace("p. m.", "pm") }
        val a = if (d.lapso == Lapso.MES || d.lapso == Lapso.SEMANA) "el" else "a las"
        return "Lo más rápido fue $a ${cuando(m.index)}" + (if (p != null && p.value > 100) ", y el peor ping $a ${cuando(p.index)}." else ".")
    }
}
