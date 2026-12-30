package com.lalocf.wifidriver.motor

import android.content.Context
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Cómo va el camino entre el adaptador y el módem, minuto a minuto. Solo mira unos segundos y solo si ya hay tráfico: no manda
 * nada ni despierta la radio. De aquí salen el aviso de enlace malo, la gráfica por hora y la salud del adaptador.
 */
object Calidad {
    /** [llega]: de cada 100 envíos, los que llegan a la primera; -1 si casi no se mandó nada. [baja] y [sube]: velocidad del enlace en Mbps, 0 si no se vio. */
    class Rato(val t: Long, val llega: Int, val baja: Int, val sube: Int, val senal: Int, val red: String) {
        fun linea() = "$t,$llega,$baja,$sube,$senal,${red.replace(',', ' ').replace('\n', ' ')}\n"
        companion object { fun de(s: String): Rato? = s.split(',', limit = 6).takeIf { it.size == 6 }?.let { v -> runCatching { Rato(v[0].toLong(), v[1].toInt(), v[2].toInt(), v[3].toInt(), v[4].toInt(), v[5]) }.getOrNull() } }
    }
    private lateinit var f: File
    fun iniciar(c: Context) { if (!::f.isInitialized) f = File(c.applicationContext.filesDir, "calidad.csv") }
    /** Fuera del hilo principal. */
    @Synchronized fun leer(red: String? = null, desde: Long = 0): List<Rato> = if (!::f.isInitialized || !f.exists()) emptyList() else f.useLines { l -> l.mapNotNull(Rato::de).filter { it.t >= desde && (red == null || it.red == red) }.toList() }
    @Synchronized private fun escribir(r: Rato) { if (f.length() > 1_500_000) { val l = f.readLines().takeLast(15_000); f.writeText(l.joinToString("\n", postfix = "\n")) }; f.appendText(r.linea()) }

    @Volatile private var mirando = false; private var malos = 0
    /** Lo que suele dar el enlace en esta red. */
    private fun usual(red: String) = Mem.n("enlaceUsual_$red", 0)
    /** Cada minuto, en el hilo principal, con el adaptador en línea. */
    fun minuto() {
        val e = Motor.estado; if (mirando || e.fase != Fase.EN_LINEA || Perfil.ligero || e.bajadaPs + e.subidaPs < 4_000) return
        mirando = true; val red = e.red
        thread(name = "calidad") {
            try {
                Motor.mirarEnlace("calidad", true); Thread.sleep(400); val base = Cuenta.ahora(); Thread.sleep(6_000); val c = Cuenta.ahora().menos(base); if (Motor.estado.fase != Fase.EN_LINEA || Motor.estado.red != red) return@thread
                if (c.recibidos < 25 && c.mandados < 25) return@thread
                val r = Rato(System.currentTimeMillis(), if (c.mandados >= 25) c.llega ?: -1 else -1, if (c.recibidos >= 25) c.baja ?: 0 else 0, if (c.mandados >= 25) c.sube ?: 0 else 0, Motor.estado.senal, red); escribir(r); Motor.enPrincipal { revisa(r) }
            } finally { Motor.mirarEnlace("calidad", false); mirando = false }
        }
    }
    /** Solo avisa con tres ratos malos seguidos: uno suelto le pasa a cualquiera. */
    fun revisa(r: Rato): Boolean {
        val n = usual(r.red); val pierde = r.llega in 0..59; val lento = n > 0 && r.baja > 0 && r.baja < n * .5f
        if (r.baja > 0 && !lento) Mem.pon("enlaceUsual_${r.red}", if (n == 0) r.baja else ((n * 9 + r.baja) / 10f + .5f).toInt())
        if (!pierde && !lento) { malos = 0; return false }
        if (++malos != 3) return false
        Avisos.enlace(if (pierde) "Solo llegan ${r.llega} de cada 100 envíos a la primera" else "Te llega a ${r.baja} Mbps y lo normal son $n", r.senal); return true
    }
    fun olvidar() { malos = 0 }

    /** Un dato por hora de las últimas [n]: lo que llega, en porciento. NaN: no hubo con qué medir. */
    fun porHora(v: List<Rato>, n: Int = 24, dato: (Rato) -> Int?, ahora: Long = System.currentTimeMillis()): FloatArray { val h = ahora / 3_600_000; val g = v.filter { dato(it) != null }.groupBy { (h - it.t / 3_600_000).toInt() }; return FloatArray(n) { i -> g[n - 1 - i]?.mapNotNull(dato)?.sorted()?.let { it[it.size / 2].toFloat() } ?: Float.NaN } }
    fun csv(v: List<Rato>) = buildString { append("hora,llega_porciento,te_llega_a_mbps,mandas_a_mbps,senal_dbm,red\n"); val h = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT); v.forEach { append("${h.format(java.util.Date(it.t))},${if (it.llega < 0) "" else it.llega},${if (it.baja == 0) "" else it.baja},${if (it.sube == 0) "" else it.sube},${it.senal},${it.red}\n") } }
}

/** Cuántas veces se ha trabado el chip, por día. */
object Trabas {
    private fun hoy() = System.currentTimeMillis() / 86_400_000
    private fun leer(): Map<Long, Int> = Mem.s("trabas")?.split(' ')?.mapNotNull { x -> x.split(':').takeIf { it.size == 2 }?.let { (it[0].toLongOrNull() ?: return@mapNotNull null) to (it[1].toIntOrNull() ?: 0) } }?.toMap() ?: emptyMap()
    fun una() { val m = leer().filterKeys { it > hoy() - 90 }.toMutableMap(); m[hoy()] = (m[hoy()] ?: 0) + 1; Mem.pon("trabas", m.entries.joinToString(" ") { "${it.key}:${it.value}" }) }
    fun en(dias: Int) = leer().filterKeys { it > hoy() - dias }.values.sum()
}
