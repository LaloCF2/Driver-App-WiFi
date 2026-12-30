package com.lalocf.wifidriver.motor

import android.os.SystemClock
import com.lalocf.wifidriver.red.Servidores
import com.lalocf.wifidriver.red.Web
import com.lalocf.wifidriver.ui.mbps
import com.lalocf.wifidriver.ui.tamano
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Lo más que da tu internet: muchas conexiones a varios servidores durante un buen rato, como descarga una consola.
 * También compara el adaptador, el Wi-Fi del teléfono y los dos juntos.
 */
object Tope {
    const val HILOS = 8; const val CADA = 250L
    /** Una descarga por un camino. [alto]: lo mejor que sostuvo dos segundos. [otro]: bytes que pasaron y no eran de la prueba. */
    class Vuelta(val camino: Int, val curva: FloatArray, val prom: Float, val alto: Float, val gasto: Long, val otro: Long, val fallas: List<String>)
    fun nombre(c: Int) = when (c) { Suma.LOS_DOS -> "Los dos juntos"; Suma.TELEFONO -> if (Suma.conDatos) "Datos del teléfono" else "Wi-Fi del teléfono"; else -> "Adaptador" }

    @Volatile var corriendo = false; private set
    @Volatile var camino = 0; private set
    @Volatile var avance = 0f; private set
    @Volatile private var cancelado = false
    /** Lo que va de la vuelta de ahora, en Mbps, y las que ya terminaron. */
    val curva: MutableList<Float> = Collections.synchronizedList(ArrayList()); val hechas: MutableList<Vuelta> = Collections.synchronizedList(ArrayList())
    val alCambiar = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    private fun avisa() = Motor.enPrincipal { alCambiar.forEach { it() } }
    fun cancelar() { cancelado = true }

    /** De dónde se baja: los tres servidores más cercanos y Cloudflare. Si uno no quiere, se sigue con el que sigue. */
    fun fuentes(): List<Pair<String, String>> = runCatching { Servidores.cercanos().take(3).map { it.nombre to "${it.baja}${if ('?' in it.baja) '&' else '?'}ckSize=100" } }.getOrDefault(emptyList()) + ("Cloudflare" to "https://speed.cloudflare.com/__down?bytes=25000000")

    /** Lo que pasó por cada camino según el driver, para saber si alguien más estaba usando el internet. */
    private fun pasado(c: Int): Long { Motor.medir(); val a = Motor.estado.bajada; val b = Motor.cuentasSuma()[0]; return when (c) { Suma.TELEFONO -> b; Suma.LOS_DOS -> a + b; else -> a } }
    /** Baja durante [ms] o hasta [tope] bytes. Fuera del hilo principal. */
    fun bajar(c: Int, ms: Long, tope: Long, de: List<Pair<String, String>>, hilos: Int = HILOS, sigue: () -> Boolean = { true }, cada: (Float) -> Unit = {}): Vuelta {
        val n = AtomicLong(); val fallas = Collections.synchronizedSet(LinkedHashSet<String>()); val fuera = pasado(c); val t0 = SystemClock.elapsedRealtime(); val fin = t0 + ms; fun va() = sigue() && SystemClock.elapsedRealtime() < fin && n.get() < tope && Motor.estado.fase == Fase.EN_LINEA
        val h = (0 until hilos).map { k -> thread(name = "tope$k") { Thread.sleep(k * 80L); var q = k; while (va()) { val (nombre, u) = de[q % de.size]
            try { Web.abrir("$u&r=${System.nanoTime()}", 6000).run { try { val r = responseCode; if (r !in 200..299) throw java.io.IOException("contestó $r"); inputStream.use { i -> val b = ByteArray(65536); while (va()) { val x = i.read(b); if (x < 0) break; n.addAndGet(x.toLong()) } } } finally { disconnect() } } }
            catch (e: Exception) { if (va()) { fallas += "$nombre: ${e.message?.takeIf { "contestó" in it } ?: "no abrió"}"; q++; Thread.sleep(250) } } } } }
        val v = ArrayList<Float>(); var a = 0L; var t = t0; val puntos = ArrayList<Pair<Long, Long>>().apply { add(0L to 0L) }
        while (va()) { Thread.sleep(CADA); val y = SystemClock.elapsedRealtime(); val x = n.get(); val m = (x - a) * 8f / 1000f / (y - t).coerceAtLeast(1); v += m; puntos += (y - t0) to x; a = x; t = y; cada(m) }
        h.forEach { it.join(700) }
        // El arranque no cuenta: las conexiones tardan en agarrar vuelo
        val total = puntos.last(); val corte = minOf(3000L, total.first / 4); val i = puntos.firstOrNull { it.first >= corte } ?: puntos[0]; val prom = if (total.first > i.first) (total.second - i.second) * 8f / 1000f / (total.first - i.first) else 0f
        val alto = if (v.size < 8) (v.maxOrNull() ?: 0f) else v.windowed(8).maxOf { it.average().toFloat() }
        return Vuelta(c, v.toFloatArray(), prom, maxOf(alto, prom), n.get(), (pasado(c) - fuera - (n.get() * 1.09f).toLong()).coerceAtLeast(0), fallas.toList())
    }

    /** Por [caminos], uno tras otro. [fin] llega en el hilo principal; con la lista vacía si no se pudo o se canceló. */
    fun empezar(caminos: List<Int>, seg: Int, fin: (List<Vuelta>, String) -> Unit): Boolean {
        if (corriendo || Examen.corriendo || Motor.estado.fase != Fase.EN_LINEA) return false
        corriendo = true; cancelado = false; hechas.clear(); curva.clear(); avance = 0f; camino = caminos[0]; avisa()
        thread(name = "tope") {
            var mal = ""; val desde = System.currentTimeMillis()
            try {
                val de = fuentes(); val largo = caminos.size * seg * 1000f; val t = SystemClock.elapsedRealtime()
                for ((k, c) in caminos.withIndex()) {
                    if (cancelado) break
                    camino = c; curva.clear(); val a = hechas.firstOrNull { it.camino == Suma.ADAPTADOR }; val b = hechas.firstOrNull { it.camino == Suma.TELEFONO }; if (a != null && b != null) Suma.medido(a.prom, b.prom); Motor.enPrincipal { Suma.probar(c) }; if (c != Suma.ADAPTADOR) { var e = 0; while (Suma.red == null && e++ < 80 && !cancelado) Thread.sleep(100); if (Suma.red == null) { mal = if (Suma.conDatos) "No encontré los datos móviles. Préndelos y repite." else "No encontré el Wi-Fi del teléfono. Préndelo, conéctalo a una red y repite."; break } }
                    Thread.sleep(700); avisa(); val v = bajar(c, seg * 1000L, 400_000_000, de, sigue = { !cancelado }) { m -> curva += m; avance = ((SystemClock.elapsedRealtime() - t) / largo).coerceIn(k / caminos.size.toFloat(), (k + 1f) / caminos.size); avisa() }
                    if (cancelado) break; if (v.prom <= 0f) { mal = "No llegó nada por ${nombre(c)}." + (v.fallas.firstOrNull()?.let { " $it." } ?: ""); break }; hechas += v; avance = (k + 1f) / caminos.size
                }
            } catch (e: Exception) { Motor.anotar("tope: $e"); mal = "Se cortó la prueba" }
            Motor.enPrincipal { Suma.probar(null); corriendo = false; val r = if (cancelado || mal.isNotEmpty()) emptyList() else hechas.toList(); if (r.isNotEmpty()) guarda(r, desde); fin(r, if (cancelado) "" else mal); alCambiar.forEach { it() } }
        }
        return true
    }
    private fun guarda(v: List<Vuelta>, desde: Long) {
        val red = Motor.estado.red; val datos = v.flatMap { x -> val n = if (v.size == 1) "" else "${nombre(x.camino)}: "; listOf("${n}Promedio" to "${mbps(x.prom)} Mbps", "${n}Lo más alto" to "${mbps(x.alto)} Mbps") } + listOfNotNull("Por" to v.joinToString(", ") { nombre(it.camino) }, "Gastó" to tamano(v.sumOf { it.gasto }), v.sumOf { it.otro }.takeIf { it > 3_000_000 }?.let { "Otro tráfico al mismo tiempo" to tamano(it) }, v.flatMap { it.fallas }.distinct().takeIf { it.isNotEmpty() }?.let { "No contestaron" to it.joinToString("; ") })
        val solo = v.firstOrNull { it.camino == Suma.ADAPTADOR }; val otro = v.firstOrNull { it.camino == Suma.TELEFONO }; if (solo != null && otro != null) Suma.medido(solo.prom, otro.prom)
        v.forEach { x -> val k = "tope_${x.camino}_$red"; if (x.alto > (Mem.s(k)?.substringBefore(',')?.toFloatOrNull() ?: 0f)) Mem.pon(k, "${x.alto},${System.currentTimeMillis()}") }
        Archivos.guardar(Archivos.VELOCIDAD, if (v.size > 1) "¿Conviene sumar? en $red" else "Tope en $red", if (v.size > 1) v.joinToString("  ") { "${nombre(it.camino).substringBefore(' ')} ${mbps(it.prom)}" } + " Mbps" else "${mbps(v[0].prom)} Mbps, hasta ${mbps(v[0].alto)}", datos, desde, System.currentTimeMillis(), red, Curva(CADA / 1000f, listOf("bajada_mbps"), listOf(v.last().curva)))
    }
    /** El mejor que se ha visto en esta red por ese camino, y cuándo. */
    fun mejor(c: Int): Pair<Float, Long>? = Mem.s("tope_${c}_${Motor.estado.red}")?.split(',')?.let { (it[0].toFloatOrNull() ?: return null) to (it.getOrNull(1)?.toLongOrNull() ?: 0) }
    /** Cuánto se gana con los dos contra el mejor de los solos, en porciento. */
    fun ganancia(v: List<Vuelta>): Int? { val dos = v.firstOrNull { it.camino == Suma.LOS_DOS } ?: return null; val solo = v.filter { it.camino != Suma.LOS_DOS }.maxOfOrNull { it.prom } ?: return null; return ((dos.prom / solo - 1) * 100).toInt() }
}
