package com.lalocf.wifidriver.motor

import android.os.SystemClock
import com.lalocf.wifidriver.red.Eco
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
    /** Con cuántas empieza cada lado. Si al abrir más sigue subiendo, abre más: así no se queda en lo que da cada conexión. */
    const val HILOS = 8; const val MAXIMO = 24; const val CADA = 250L
    /** Una descarga por un camino. [alto]: lo mejor que sostuvo dos segundos. [otro]: bytes que pasaron y no eran de la prueba. */
    class Vuelta(val camino: Int, val curva: FloatArray, val prom: Float, val alto: Float, val gasto: Long, val otro: Long, val fallas: List<String>, val hilos: Int = HILOS, val deAdaptador: Float = 0f, val deTelefono: Float = 0f)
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

    /** De dónde se baja: Google y Microsoft, que casi siempre tienen copias cerca, los tres servidores de medir más cercanos y Cloudflare. Si uno no quiere, se sigue con el que sigue. */
    fun fuentes(): List<Pair<String, String>> = listOf("Google" to "https://dl.google.com/linux/direct/google-chrome-stable_current_amd64.deb", "Microsoft" to "https://update.code.visualstudio.com/latest/linux-x64/stable") + runCatching { Servidores.cercanos().take(3).map { it.nombre to "${it.baja}${if ('?' in it.baja) '&' else '?'}ckSize=100" } }.getOrDefault(emptyList()) + ("Cloudflare" to "https://speed.cloudflare.com/__down?bytes=10000000")

    /** Lo que pasó por cada camino según el driver, para saber si alguien más estaba usando el internet. */
    private fun pasado(c: Int): Long { Motor.medir(); val a = Motor.estado.bajada; val b = Motor.cuentasSuma()[0]; return when (c) { Suma.TELEFONO -> b; Suma.LOS_DOS -> a + b; else -> a } }
    /** Baja durante [ms] o hasta [tope] bytes. Fuera del hilo principal. */
    fun bajar(c: Int, ms: Long, tope: Long, de: List<Pair<String, String>>, hilos: Int = HILOS, maximo: Int = hilos, sigue: () -> Boolean = { true }, cada: (Float) -> Unit = {}): Vuelta {
        val n = AtomicLong(); val fallas = Collections.synchronizedSet(LinkedHashSet<String>()); val fuera = pasado(c); val t0 = SystemClock.elapsedRealtime(); val fin = t0 + ms; fun va() = sigue() && SystemClock.elapsedRealtime() < fin && n.get() < tope && Motor.estado.fase == Fase.EN_LINEA
        val h = ArrayList<Thread>(); val sale = Motor.estado.bajada; val salt = Motor.cuentasSuma()[0]
        fun lanza(k: Int, espera: Long) { h += thread(name = "tope$k") { Thread.sleep(espera); var q = k; while (va()) { val (nombre, u) = de[q % de.size]
            try { Web.abrir(if ('?' in u) "$u&r=${System.nanoTime()}" else u, 6000).run { try { val r = responseCode; if (r !in 200..299) throw java.io.IOException("contestó $r"); inputStream.use { i -> val b = ByteArray(65536); while (va()) { val x = i.read(b); if (x < 0) break; n.addAndGet(x.toLong()) } } } finally { disconnect() } } }
            catch (e: Exception) { if (va()) { fallas += "$nombre: ${e.message?.takeIf { "contestó" in it } ?: "no abrió"}"; q++; Thread.sleep(250) } } } } }
        repeat(hilos) { lanza(it, it * 80L) }; var etapa = 0f; var toca = t0 + 5500
        val v = ArrayList<Float>(); var a = 0L; var t = t0; val puntos = ArrayList<Pair<Long, Long>>().apply { add(0L to 0L) }
        while (va()) { Thread.sleep(CADA); val y = SystemClock.elapsedRealtime(); val x = n.get(); val m = (x - a) * 8f / 1000f / (y - t).coerceAtLeast(1); v += m; puntos += (y - t0) to x; a = x; t = y; cada(m)
            // Cada rato, si las últimas que se abrieron sirvieron, se abren más
            if (h.size < maximo && y >= toca && v.size >= 10) { val va = v.takeLast(10).average().toFloat(); if (va > etapa * 1.10f && fallas.size < 2) { etapa = va; val n0 = h.size; repeat(minOf(4, maximo - n0)) { lanza(n0 + it, it * 60L) }; toca = y + 4000 } else toca = Long.MAX_VALUE } }
        Motor.medir(); val seg = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1); val la = (Motor.estado.bajada - sale) * 8f / 1000f / seg; val lt = (Motor.cuentasSuma()[0] - salt) * 8f / 1000f / seg; val abiertas = h.size
        val plazo = SystemClock.elapsedRealtime() + 1200; h.forEach { it.join((plazo - SystemClock.elapsedRealtime()).coerceAtLeast(1)) }
        // El arranque no cuenta: las conexiones tardan en agarrar vuelo
        val total = puntos.last(); val corte = minOf(3000L, total.first / 4); val i = puntos.firstOrNull { it.first >= corte } ?: puntos[0]; val prom = if (total.first > i.first) (total.second - i.second) * 8f / 1000f / (total.first - i.first) else 0f
        val alto = if (v.size < 8) (v.maxOrNull() ?: 0f) else v.windowed(8).maxOf { it.average().toFloat() }
        return Vuelta(c, v.toFloatArray(), prom, maxOf(alto, prom), n.get(), (pasado(c) - fuera - (n.get() * 1.09f).toLong()).coerceAtLeast(0), fallas.toList(), abiertas, la, lt)
    }

    /** Ida y vuelta: el internet cambia de un momento a otro, y así a cada camino le tocan un rato bueno y uno malo. */
    val IDA_Y_VUELTA = listOf(Suma.ADAPTADOR, Suma.TELEFONO, Suma.LOS_DOS, Suma.LOS_DOS, Suma.TELEFONO, Suma.ADAPTADOR)
    /** Las vueltas del mismo camino cuentan como una. */
    private fun juntar(v: List<Vuelta>) = v.groupBy { it.camino }.map { (c, x) -> if (x.size == 1) x[0] else { fun m(f: (Vuelta) -> Float): Float { return x.map(f).average().toFloat() }; Vuelta(c, x.flatMap { it.curva.toList() }.toFloatArray(), m { it.prom }, x.maxOf { it.alto }, x.sumOf { it.gasto }, x.sumOf { it.otro }, x.flatMap { it.fallas }.distinct(), x.maxOf { it.hilos }, m { it.deAdaptador }, m { it.deTelefono }) } }

    // ---- dónde se atora ----
    /** Los paquetes se forman donde está lo más angosto. Se mide cuánto tardan en contestar el módem y un sitio de internet, en calma y con todo bajando. */
    enum class Cuello { INTERNET, AIRE }
    @Volatile var cuello: Cuello? = null; private set
    /** Milisegundos: módem en calma, módem lleno, internet en calma, internet lleno. */
    @Volatile var filas = IntArray(0); private set
    private fun ecos(ms: Long, sigue: () -> Boolean): Pair<Float?, Float?> {
        val casa = Motor.estado.ip?.let { Ip.texto(it.puerta) } ?: return null to null; val a = ArrayList<Float>(); val b = ArrayList<Float>(); val fin = SystemClock.elapsedRealtime() + ms
        val x = runCatching { Eco(casa) }.getOrNull(); val y = runCatching { Eco("1.1.1.1") }.getOrNull()
        try { while (SystemClock.elapsedRealtime() < fin && sigue()) { runCatching { x?.medir(1500) }.getOrNull()?.let { a += it }; runCatching { y?.medir(1500) }.getOrNull()?.let { b += it }; Thread.sleep(120) } } finally { x?.close(); y?.close() }
        fun medio(v: List<Float>): Float? { return if (v.size < 3) null else v.sorted()[v.size / 2] }; return medio(a) to medio(b)
    }
    private fun juzga(calma: Pair<Float?, Float?>, lleno: List<Pair<Float?, Float?>>) {
        cuello = null; filas = IntArray(0); val a0 = calma.first ?: return; val b0 = calma.second ?: return; val a = lleno.mapNotNull { it.first }.ifEmpty { return }.average().toFloat(); val b = lleno.mapNotNull { it.second }.ifEmpty { return }.average().toFloat()
        filas = intArrayOf(a0.toInt(), a.toInt(), b0.toInt(), b.toInt()); val casa = (a - a0).coerceAtLeast(0f); val todo = (b - b0).coerceAtLeast(0f)
        cuello = if (todo > 25f && casa < todo * .4f) Cuello.INTERNET else if (casa > 20f && casa >= todo * .6f) Cuello.AIRE else null
    }
    /** En palabras, con sus números. */
    fun donde(): String? { val f = filas; if (f.size < 4) return null; return when (cuello) {
        Cuello.INTERNET -> "Lo comprobé: con los dos a todo, tu módem contesta en ${f[1]} ms (en calma, ${f[0]}), pero internet pasó de ${f[2]} a ${f[3]} ms. La fila se hace después de tu módem, así que ya está saliendo todo lo que da esa línea."
        Cuello.AIRE -> "Lo comprobé: con los dos a todo, tu módem tarda ${f[1]} ms en contestar (en calma, ${f[0]}). La fila se hace en el Wi-Fi, no en tu internet: aquí sí ayuda cambiar de canal, usar 5 GHz en el teléfono o acercarse."
        null -> null } }

    /** Por [caminos], uno tras otro. [fin] llega en el hilo principal; con la lista vacía si no se pudo o se canceló. */
    fun empezar(caminos: List<Int>, seg: Int, fin: (List<Vuelta>, String) -> Unit): Boolean {
        if (corriendo || Examen.corriendo || Motor.estado.fase != Fase.EN_LINEA) return false
        corriendo = true; guardado = 0; cancelado = false; hechas.clear(); curva.clear(); avance = 0f; camino = caminos[0]; cuello = null; filas = IntArray(0); avisa()
        thread(name = "tope") {
            var mal = ""; val desde = System.currentTimeMillis()
            try {
                val de = fuentes(); val largo = caminos.size * seg * 1000f; val t = SystemClock.elapsedRealtime()
                val mira = Suma.LOS_DOS in caminos; val calma = if (mira) ecos(2500) { !cancelado } else null to null; val llenos = Collections.synchronizedList(ArrayList<Pair<Float?, Float?>>())
                for ((k, c) in caminos.withIndex()) {
                    if (cancelado) break
                    camino = c; curva.clear(); val a = hechas.firstOrNull { it.camino == Suma.ADAPTADOR }; val b = hechas.firstOrNull { it.camino == Suma.TELEFONO }; if (a != null && b != null) Suma.medido(a.prom, b.prom); Motor.enPrincipal { Suma.probar(c) }; if (c != Suma.ADAPTADOR) { var e = 0; while (Suma.red == null && e++ < 80 && !cancelado) Thread.sleep(100); if (Suma.red == null) { mal = if (Suma.conDatos) "No encontré los datos móviles. Préndelos y repite." else "No encontré el Wi-Fi del teléfono. Préndelo, conéctalo a una red y repite."; break } }
                    if (c == Suma.LOS_DOS && hechas.none { it.camino == Suma.LOS_DOS }) runCatching { Suma.compararSalidas() }
                    Thread.sleep(700); avisa(); val h = if (mira && c == Suma.LOS_DOS) thread(name = "fila") { Thread.sleep(2500); llenos += ecos(seg * 1000L - 3000) { !cancelado } } else null; val v = bajar(c, seg * 1000L, 400_000_000, de, if (c == Suma.LOS_DOS) HILOS + 4 else HILOS, if (c == Suma.LOS_DOS) MAXIMO + 8 else MAXIMO, sigue = { !cancelado }) { m -> curva += m; avance = ((SystemClock.elapsedRealtime() - t) / largo).coerceIn(k / caminos.size.toFloat(), (k + 1f) / caminos.size); avisa() }
                    h?.join(3500); if (cancelado) break; if (v.prom <= 0f) { mal = "No llegó nada por ${nombre(c)}." + (v.fallas.firstOrNull()?.let { " $it." } ?: ""); break }; hechas += v; avance = (k + 1f) / caminos.size
                }
                if (mira && !cancelado) { juzga(calma, llenos.toList()); Motor.anotar("tope: fila ${filas.joinToString()} $cuello") }
            } catch (e: Exception) { Motor.anotar("tope: $e"); mal = "Se cortó la prueba" }
            Motor.enPrincipal { Suma.probar(null); corriendo = false; val r = if (cancelado || mal.isNotEmpty()) emptyList() else juntar(hechas.toList()); if (r.isNotEmpty()) guarda(r, desde); fin(r, if (cancelado) "" else mal); alCambiar.forEach { it() } }
        }
        return true
    }
    /** El archivo que dejó la última prueba, para compartirlo. */
    @Volatile var guardado = 0L; private set
    /** Cómo estaba cada lado: sirve para saber qué lo frena. */
    private fun lados(v: List<Vuelta>): List<Pair<String, String>> { val e = Motor.estado; val t = Suma.enlace; val con = v.any { it.camino != Suma.ADAPTADOR }
        return listOfNotNull("Adaptador" to "${e.red}, canal ${canalDe(e.frecuencia)}, ${e.senal} dBm, enlace de ${e.mbps} Mbps", if (con && t != null) (if (Suma.conDatos) "Datos móviles" else "Wi-Fi del teléfono") to listOfNotNull(t.nombre ?: "sin nombre", t.canal.takeIf { it > 0 }?.let { "canal $it, ${t.banda}" }, t.senal.takeIf { it != 0 }?.let { "$it dBm" }, t.velocidadMbps.takeIf { it > 0 }?.let { "enlace de $it Mbps" }).joinToString() else null, if (con) "Salen a internet" to when (Suma.mismaSalida) { true -> "Con la misma dirección"; false -> "Con direcciones distintas"; else -> "No contestó uno de los dos" } else null, canales()?.let { "Canales" to it }, donde()?.let { "Dónde se atora" to it }) }
    /** Dos canales de 2.4 GHz que se enciman sin ser el mismo se estorban más que si lo compartieran. Null: no pasa. */
    fun canales(): String? { val a = Motor.estado.frecuencia; val b = Suma.enlace?.frecuencia ?: 0; if (Suma.conDatos || a !in 1..2999 || b !in 1..2999) return null; val x = canalDe(a); val y = canalDe(b); if (kotlin.math.abs(x - y) !in 1..4) return null
        val libre = listOf(1, 6, 11).filter { kotlin.math.abs(it - x) >= 5 }.let { l -> l.minByOrNull { kotlin.math.abs(it - y) } }; return "Tus redes usan los canales $x y $y, que se enciman y se estorban." + (if (libre != null) " Pon ${Suma.enlace?.nombre ?: "la del teléfono"} en el canal $libre." else " Pon una en el 1 y la otra en el 6 o el 11.") }
    /** Si uno de los lados casi no puso nada cuando iban juntos. */
    fun flojo(v: List<Vuelta>): String? { val d = v.firstOrNull { it.camino == Suma.LOS_DOS } ?: return null; val b = v.firstOrNull { it.camino == Suma.TELEFONO }?.prom ?: 0f; val a = v.firstOrNull { it.camino == Suma.ADAPTADOR }?.prom ?: 0f
        return if (b > 1f && d.deTelefono < b * .2f) "Yendo juntos, el Wi-Fi casi no contestó: puso ${mbps(d.deTelefono)} Mbps. Repite la prueba cuando tu internet ande mejor." else if (a > 1f && d.deAdaptador < a * .2f) "Yendo juntos, el adaptador casi no contestó: puso ${mbps(d.deAdaptador)} Mbps. Repite la prueba cuando tu internet ande mejor." else null }
    /** Sumar no puede ganar aquí, pero sí con otro internet. */
    val hacenFaltaOtros get() = !Suma.conDatos && cuello != Cuello.AIRE && (Suma.mismaSalida == true || Suma.mismoRouter())
    /** Por qué sumar no ganó. */
    fun freno(v: List<Vuelta>): String { donde()?.let { return it };  val a = v.firstOrNull { it.camino == Suma.ADAPTADOR }?.prom ?: 0f; val b = v.firstOrNull { it.camino == Suma.TELEFONO }?.prom ?: 0f; val t = Suma.enlace; return when {
        Suma.mismoRouter() -> "Los dos están en la misma red. Tu módem sí ve dos aparatos, pero reparte un solo internet y uno solo ya casi lo llena."
        Suma.mismaSalida == true -> "Son dos redes, pero salen por el mismo internet: afuera se ven con la misma dirección. Para sumar hacen falta dos internet distintos."
        minOf(a, b) < maxOf(a, b) * .25f -> "Uno de los dos es mucho más lento, así que aporta poco."
        t != null && t.frecuencia in 1..2999 && Motor.estado.frecuencia in 1..2999 -> "Son dos internet distintos, pero las dos antenas usan 2.4 GHz a centímetros una de la otra y se estorban. Conecta el teléfono a una red de 5 GHz, o separa el adaptador con un cable."
        else -> "Son dos internet distintos y aun así no subió. Repite la prueba: puede ser la hora o los servidores." } }
    private fun guarda(v: List<Vuelta>, desde: Long) {
        val red = Motor.estado.red; val datos = v.flatMap { x -> val n = if (v.size == 1) "" else "${nombre(x.camino)}: "; listOf("${n}Promedio" to "${mbps(x.prom)} Mbps", "${n}Lo más alto" to "${mbps(x.alto)} Mbps", "${n}Conexiones" to "${x.hilos}") + (if (x.camino == Suma.LOS_DOS) listOf("${n}Puso el adaptador" to "${mbps(x.deAdaptador)} Mbps", "${n}Puso el teléfono" to "${mbps(x.deTelefono)} Mbps") else emptyList()) } + lados(v) + listOfNotNull("Por" to v.joinToString(", ") { nombre(it.camino) }, "Gastó" to tamano(v.sumOf { it.gasto }), v.sumOf { it.otro }.takeIf { it > 3_000_000 }?.let { "Otro tráfico al mismo tiempo" to tamano(it) }, v.flatMap { it.fallas }.distinct().takeIf { it.isNotEmpty() }?.let { "No contestaron" to it.joinToString("; ") })
        val solo = v.firstOrNull { it.camino == Suma.ADAPTADOR }; val otro = v.firstOrNull { it.camino == Suma.TELEFONO }; if (solo != null && otro != null) Suma.medido(solo.prom, otro.prom)
        v.forEach { x -> val k = "tope_${x.camino}_$red"; if (x.alto > (Mem.s(k)?.substringBefore(',')?.toFloatOrNull() ?: 0f)) Mem.pon(k, "${x.alto},${System.currentTimeMillis()}") }
        guardado = Archivos.guardar(Archivos.VELOCIDAD, if (v.size > 1) "¿Conviene sumar? en $red" else "Tope en $red", if (v.size > 1) v.joinToString("  ") { "${nombre(it.camino).substringBefore(' ')} ${mbps(it.prom)}" } + " Mbps" else "${mbps(v[0].prom)} Mbps, hasta ${mbps(v[0].alto)}", datos, desde, System.currentTimeMillis(), red, Curva(CADA / 1000f, listOf("bajada_mbps"), listOf(v.last().curva)))
    }
    /** El mejor que se ha visto en esta red por ese camino, y cuándo. */
    fun mejor(c: Int): Pair<Float, Long>? = Mem.s("tope_${c}_${Motor.estado.red}")?.split(',')?.let { (it[0].toFloatOrNull() ?: return null) to (it.getOrNull(1)?.toLongOrNull() ?: 0) }
    /** Cuánto se gana con los dos contra el mejor de los solos, en porciento. */
    fun ganancia(v: List<Vuelta>): Int? { val dos = v.firstOrNull { it.camino == Suma.LOS_DOS } ?: return null; val solo = v.filter { it.camino != Suma.LOS_DOS }.maxOfOrNull { it.prom } ?: return null; return ((dos.prom / solo - 1) * 100).toInt() }
}
