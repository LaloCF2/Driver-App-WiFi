package com.lalocf.wifidriver.motor

import android.content.Context
import android.hardware.usb.UsbConstants
import android.os.Handler
import android.os.Looper

/**
 * Le pregunta al chip todo lo que sabe decir de sí mismo y guarda qué contestó y qué no. Solo lee: en la lista de drv.c
 * no hay ninguna orden que escriba, cambie la radio o lo ponga en modo de fábrica.
 */
object Examen {
    /** En el mismo orden que `preg` en drv.c. [rara]: el fabricante no explica qué contesta. */
    class Pregunta(val k: String, val nombre: String, val rara: Boolean = false)
    val TODAS = listOf(
        Pregunta("chip", "Qué chip es"), Pregunta("firmware", "Versión de su programa"), Pregunta("mac", "Dirección de fábrica"), Pregunta("funciones", "Lo que sabe hacer"),
        Pregunta("temperatura", "Temperatura"), Pregunta("compensa", "Ajuste por temperatura"), Pregunta("banderas", "Opciones internas"), Pregunta("boton", "Si el Wi-Fi está apagado por botón"),
        Pregunta("descanso", "Cuánto descansa"), Pregunta("enlace", "Cómo va tu enlace"), Pregunta("tasas", "Qué velocidades le funcionan"), Pregunta("reloj", "Registro del reloj"), Pregunta("pll", "Registro del oscilador"),
        Pregunta("contadores", "Contadores internos", true), Pregunta("fabrica", "Datos grabados de fábrica", true), Pregunta("filtro", "Filtro de paquetes dentro del chip", true))

    enum class Como(val dice: String) { FALTA("Sin preguntar"), SI("Contestó"), NO("No contestó"), SIN_RED("Pide estar conectado"), SALTADA("No se le preguntó"), TRABO("Trabó el chip") }
    class Respuesta(val p: Pregunta, val como: Como, val bytes: Int, val ms: Int, val hex: String) {
        private fun b(i: Int) = hex.substring(i * 2, i * 2 + 2).toInt(16)
        fun u8(i: Int) = if (i < bytes) b(i) else 0
        fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
        fun u32(i: Int): Long = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
        val hay get() = como == Como.SI && bytes > 0
        /** Los bytes tal cual, sin los ceros del final. La dirección no se copia entera: identifica al aparato. */
        val crudo: String get() = when { p.k == "mac" -> "$bytes bytes"; bytes == 0 -> "vacío"; else -> hex.chunked(2).dropLastWhile { it == "00" }.chunked(4).joinToString(" ") { it.joinToString("") }.ifEmpty { "puros ceros" } + " ($bytes bytes)" }
    }
    class Funcion(val nombre: String, val nota: String, val si: Boolean, val usa: Boolean)
    class Tasa(val mbps: Int, val gen: Int, val ancho: Int, val intentos: Int, val llega: Int)

    class Informe(val va: Boolean, val v: List<Respuesta>, private val otros: Map<String, String>, val usb: List<Pair<String, String>>, val t: Long) {
        fun r(k: String) = v.first { it.p.k == k }
        val contesto get() = v.count { it.como == Como.SI }
        val preguntadas get() = v.count { it.como == Como.SI || it.como == Como.NO || it.como == Como.TRABO }
        val trabo get() = v.firstOrNull { it.como == Como.TRABO }

        fun quien(): List<Pair<String, String>> = buildList {
            r("chip").takeIf { it.hay }?.let { add("Chip" to "AIC8800, serie %02x".format(it.u8(6))) }
            r("firmware").takeIf { it.hay }?.let { x -> val n = x.u8(0).coerceAtMost(x.bytes - 1); add("Su programa" to (1..n).map { x.u8(it).toChar() }.filter { it in ' '..'~' }.joinToString("").ifEmpty { "Sin nombre" }) }
            r("mac").takeIf { it.hay }?.let { x -> add("Dirección de fábrica" to if ((0..5).all { x.u8(it) == 0 }) "No trae" else "%02x:%02x:%02x:··:··:··".format(x.u8(0), x.u8(1), x.u8(2))) }
            r("funciones").takeIf { it.bytes >= 27 }?.let { x -> add("Versión de la radio" to "%d.%d.%d.%d".format(x.u8(3), x.u8(2), x.u8(1), x.u8(0))); add("Aparatos que puede atender" to "${x.u16(24)}"); add("Papeles a la vez" to "${x.u8(26)}") }
            addAll(usb)
        }
        fun estado(): List<Pair<String, String>> = buildList {
            r("temperatura").takeIf { it.hay }?.let { val g = it.u8(4).toByte().toInt(); if (g in -39..129 && g != 0) add("Temperatura" to "$g °C") }
            r("descanso").takeIf { it.hay }?.let { val t = it.u32(8); if (t > 0) add("Tiempo descansando" to "${((it.u32(0) + it.u32(4)) * 100 / t).coerceIn(0, 100)} %") }
            r("boton").takeIf { it.hay }?.let { add("Wi-Fi apagado por botón" to if (it.u8(0) == 0) "No" else "Sí") }
            r("enlace").takeIf { it.hay }?.let { val si = it.u32(24); val no = it.u32(20); if (si + no > 0) add("Envíos que llegaron" to "${si * 100 / (si + no)} % de ${si + no}") }
            val a = otros["antenas"]?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty(); if (a.size == 4 && a.sum() >= 50) add("Antena con la que oye" to antena(a))
        }
        private fun antena(a: List<Long>): String { val n = a.sum(); val i = a.indices.maxByOrNull { a[it] }!!; return if (a[i] < n * .9f) "Va cambiando" else listOf("No lo dice", "Siempre la primera", "Siempre la segunda", "Las dos a la vez")[i] }

        fun funciones(): List<Funcion> { val x = r("funciones"); if (x.bytes < 24) return emptyList(); val f = x.u32(20)
            return BITS.map { (b, n, o) -> Funcion(n, o, f shr b and 1 == 1L, b in USA) } }
        /** Con qué velocidades prueba al mandar y cuánto le llega de cada una, según el propio chip. */
        fun tasas(): List<Tasa> { val x = r("tasas"); if (x.bytes < 200) return emptyList()
            return (0..9).mapNotNull { i -> val o = 22 + i * 12; val n = x.u16(o); val c = x.u16(o + 6); val f = c shr 11 and 7; val m = c and 0x7f; val gen = when (f) { 2, 3 -> 4; 4 -> 5; in 5..7 -> 6; else -> 0 }
                if (n == 0 || gen == 0) null else Tasa(megas(gen, if (gen == 4) m and 7 else m and 15, c shr 7 and 3, c shr 9 and 3), gen, 20 shl (c shr 7 and 3).coerceAtMost(2), n, (x.u16(o + 2) * 100 / n).coerceIn(0, 100)) }.filter { it.mbps > 0 }.sortedByDescending { it.mbps } }

        fun datos(): List<Pair<String, String>> = buildList {
            addAll(quien()); addAll(estado()); funciones().let { v -> if (v.isNotEmpty()) { add("Dice que sabe" to v.filter { it.si }.joinToString(" · ") { it.nombre }); add("Dice que no sabe" to v.filter { !it.si }.joinToString(" · ") { it.nombre }.ifEmpty { "Nada de la lista" }) } }
            tasas().forEach { add("A ${it.mbps} Mbps" to "llega ${it.llega} % de ${it.intentos}") }
            v.forEach { add(it.p.nombre to it.como.dice + if (it.como == Como.SI) ": ${it.crudo}" else "") }; add("Paquetes por antena" to (otros["antenas"] ?: "")); add("Señal por antena, sin traducir" to (otros["rcpi"] ?: "")); add("Limpieza por antena, sin traducir" to (otros["evm"] ?: "")); add("Marca del vendedor" to (otros["vendedor"] ?: ""))
        }
    }

    /** Lo que anuncia el programa del chip, un bit por función. Es lo que dice, no lo que se haya comprobado. */
    private val BITS = listOf(
        Triple(30, "WiFi 6", "Lo que usas para ir rápido"), Triple(16, "WiFi 5 en 2.4 GHz", "Más velocidad con routers que no son WiFi 6"), Triple(20, "Protección de WPA3", "Cuida los avisos entre el router y tú"),
        Triple(4, "Dos papeles a la vez", "Recibir y repartir internet al mismo tiempo"), Triple(11, "Dos canales por turnos", "Estar en dos redes de canales distintos"), Triple(13, "Wi-Fi Direct", "Unirse con otro aparato sin módem"), Triple(14, "Wi-Fi Direct, mandando", "Ser quien arma ese enlace"),
        Triple(24, "Enlace directo en tu red", "Hablar con otro aparato sin pasar por el router (TDLS)"), Triple(23, "Red de malla", "Varios aparatos pasándose la señal"), Triple(25, "Cambio de antena", "Escoger la que oiga mejor"),
        Triple(17, "Señal dirigida, al recibir", "El router te apunta la señal"), Triple(18, "Señal dirigida, al mandar", "El adaptador le apunta al router"), Triple(21, "Turno compartido, al recibir", "El router atiende a varios a la vez (MU-MIMO)"), Triple(22, "Turno compartido, al mandar", "Atender a varios a la vez"),
        Triple(3, "Escucha sin conectarse", "Modo monitor. La app lo usa en el radar, solo con tu red"), Triple(26, "Notar paquetes que no entiende", "Sirve para medir estorbos"), Triple(5, "Detectar radares", "Solo hace falta en 5 GHz"), Triple(6, "Ahorro de energía", "La radio duerme entre paquetes"), Triple(9, "Juntar paquetes", "Manda muchos de un jalón"), Triple(19, "WAPI", "Seguridad que se usa en China"))
    private val USA = setOf(30, 16, 20, 4, 25, 17, 21, 3, 6, 9)

    private fun megas(gen: Int, mcs: Int, ancho: Int, guarda: Int): Int {
        val bits = intArrayOf(30, 60, 90, 120, 180, 240, 270, 300, 360, 400, 450, 500).getOrNull(mcs) ?: return 0; val tonos = (if (gen == 6) intArrayOf(234, 468, 980) else intArrayOf(52, 108, 234))[ancho.coerceAtMost(2)]; val t = tonos * bits
        return if (gen == 6) t * 10 / 60 / (if (guarda == 0) 136 else if (guarda == 1) 144 else 160) else if (guarda > 0) t * 10 / 60 / 36 else t / 60 / 4
    }

    // ---- hacerlo ----
    var raras get() = Mem.b("examenRaras", true); set(v) = Mem.pon("examenRaras", v)
    /** Las que ya trabaron el chip una vez no se vuelven a hacer. */
    val malas get() = Mem.lista("examenTrabo")
    fun perdonar() = Mem.pon("examenTrabo", emptySet<String>())
    @Volatile var corriendo = false; private set
    var guardado = 0L; private set
    private val mano = Handler(Looper.getMainLooper()); private var usb: List<Pair<String, String>> = emptyList(); private var empezo = 0L; private var visto = false
    val alCambiar = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    fun puede() = Motor.encendido && Motor.estado.fase in setOf(Fase.LISTO, Fase.BUSCANDO, Fase.EN_LINEA, Fase.REPARTE)

    fun empezar(c: Context): Boolean {
        if (corriendo || !puede()) return false
        val no = malas; var m = 0; TODAS.forEachIndexed { i, p -> if (p.k !in no && (!p.rara || raras)) m = m or (1 shl i) }
        usb = runCatching { delUsb(c) }.getOrDefault(emptyList()); corriendo = true; visto = false; guardado = 0; empezo = System.currentTimeMillis(); Motor.examinar(m); mano.postDelayed(ronda, 200); return true
    }
    private val ronda = object : Runnable { override fun run() {
        val s = Motor.examen(); val x = leer(s, usb, empezo); if (x.va) visto = true
        // La orden tarda un momento en llegar al hilo del driver: hasta verlo andar, lo que hay es de antes
        val fin = !x.va && (visto || System.currentTimeMillis() - empezo > 3000); if (!fin && System.currentTimeMillis() - empezo < 120_000) { ultimo = x; alCambiar.forEach { it() }; mano.postDelayed(this, 120); return }
        corriendo = false; ultimo = x; x.trabo?.let { Mem.pon("examenTrabo", malas + it.p.k); Motor.anotar("examen: «${it.p.nombre}» trabó el chip") }
        if (x.preguntadas > 0) { Mem.pon("examenCrudo", "$empezo\n${usb.joinToString("\t") { "${it.first}=${it.second}" }}\n$s"); guardado = Archivos.guardar(Archivos.CHIP, "Examen del chip", "Contestó ${x.contesto} de ${x.preguntadas}", x.datos(), empezo) }
        alCambiar.forEach { it() }
    } }
    /** El último examen, aunque se haya hecho otro día. */
    var ultimo: Informe? = null
        get() { if (field == null) field = runCatching { Mem.s("examenCrudo")?.split("\n", limit = 3)?.let { l -> leer(l[2], l[1].split('\t').filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=') }, l[0].toLong()) } }.getOrNull(); return field }
        private set

    private fun leer(s: String, usb: List<Pair<String, String>>, t: Long): Informe {
        val l = s.lines(); val o = l.filter { !it.startsWith("p|") && '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }; val m = l.filter { it.startsWith("p|") }.map { it.split('|') }.filter { it.size == 6 }.associateBy { it[1] }
        return Informe(o["va"] == "1", TODAS.map { p -> val x = m[p.k]; if (x == null) Respuesta(p, Como.FALTA, 0, 0, "") else Respuesta(p, Como.entries.getOrElse(x[2].toInt()) { Como.FALTA }, minOf(x[3].toInt(), x[5].length / 2), x[4].toInt(), x[5]) }, o, usb, t)
    }
    /** Lo que el adaptador le dice a Android al conectarse. */
    private fun delUsb(c: Context): List<Pair<String, String>> { val d = Usb.buscar(c)?.equipo ?: return emptyList(); return buildList {
        add("Identificador USB" to "%04x:%04x".format(d.vendorId, d.productId)); d.manufacturerName?.trim()?.takeIf { it.isNotEmpty() }?.let { add("Fabricante, según él" to it) }; d.productName?.trim()?.takeIf { it.isNotEmpty() }?.let { add("Nombre, según él" to it) }
        val e = (0 until d.interfaceCount).map { d.getInterface(it) }.flatMap { i -> (0 until i.endpointCount).map { i.getEndpoint(it) } }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }.maxOfOrNull { it.maxPacketSize } ?: 0
        if (e > 0) add("Conexión USB" to when { e >= 1024 -> "USB 3, 5 Gbps"; e >= 512 -> "USB 2.0, 480 Mbps"; else -> "USB lento, 12 Mbps" }); if (d.configurationCount > 0) d.getConfiguration(0).maxPower.let { if (it > 0) add("Corriente que pide" to "Hasta $it mA") }
    } }
}
