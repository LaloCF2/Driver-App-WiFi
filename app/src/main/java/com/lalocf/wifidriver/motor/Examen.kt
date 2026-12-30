package com.lalocf.wifidriver.motor

import android.content.Context
import android.hardware.usb.UsbConstants
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.lalocf.wifidriver.red.Medir
import com.lalocf.wifidriver.red.Pareja
import com.lalocf.wifidriver.red.Web
import com.lalocf.wifidriver.ui.mbps
import com.lalocf.wifidriver.ui.mseg
import com.lalocf.wifidriver.ui.tamano
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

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

    enum class Como(val dice: String) { FALTA("Sin preguntar"), SI("Contestó"), NO("No contestó"), SIN_RED("Pide estar conectado"), SALTADA("No se le preguntó"), TRABO("Trabó el chip"), VACIO("Contestó vacío") }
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

    /** Lo que se midió con una descarga y una subida cortas. Negativo o cero: no se pudo. */
    class Medida(val baja: Float, val sube: Float, val ping: Float, val pierde: Float, val senal: Int, val gasto: Long)
    /** En qué aparato y cómo estaba conectado. */
    class Sitio(val equipo: String, val cable: Boolean, val red: String) { val nombre get() = "$equipo, ${if (cable) "con cable" else "sin cable"}" }

    class Informe(val va: Boolean, val v: List<Respuesta>, private val otros: Map<String, String>, val usb: List<Pair<String, String>>, val t: Long, val donde: Sitio, val cuenta: Cuenta) {
        private fun f(k: String): Float = otros[k]?.toFloatOrNull() ?: -1f
        val medida: Medida? = if ("m_senal" in otros) Medida(f("m_baja"), f("m_sube"), f("m_ping"), f("m_pierde"), f("m_senal").toInt(), otros["m_gasto"]?.toLongOrNull() ?: 0) else null
        fun r(k: String) = v.first { it.p.k == k }
        val contesto get() = v.count { it.como == Como.SI }
        val preguntadas get() = v.count { it.como == Como.SI || it.como == Como.NO || it.como == Como.TRABO || it.como == Como.VACIO }
        val trabo get() = v.firstOrNull { it.como == Como.TRABO }

        fun velocidades() = listOfNotNull(medida?.baja?.takeIf { it > 0 }?.let { "↓\u00a0${mbps(it)}\u00a0Mbps" }, medida?.sube?.takeIf { it > 0 }?.let { "↑\u00a0${mbps(it)}\u00a0Mbps" })
        /** Lo que más importa, en un renglón. */
        fun resumen() = (velocidades() + listOfNotNull(cuenta.llega?.let { "llega\u00a0$it\u00a0%" })).joinToString("  ").ifEmpty { "Contestó $contesto de $preguntadas" }
        fun medido(): List<Pair<String, String>> = buildList {
            medida?.let { m -> if (m.baja > 0) add("Bajada" to "${mbps(m.baja)} Mbps"); if (m.sube > 0) add("Subida" to "${mbps(m.sube)} Mbps"); if (m.ping > 0) add("Ping al módem" to mseg(m.ping)); if (m.pierde >= 0) add("Se pierde" to "${m.pierde.toInt()} %"); if (m.senal < 0) add("Señal" to "${m.senal} dBm") }
            cuenta.llega?.let { add("Llega al módem" to "$it %") }; cuenta.baja?.let { add("Te llega a" to "$it Mbps") }; cuenta.sube?.let { add("Mandas a" to "$it Mbps") }
        }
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
        fun tasas(): List<Tasa> { if (cuenta.tx.isNotEmpty()) return cuenta.tx.map { (k, v) -> Tasa(k.mbps, k.gen, k.ancho, v.first.toInt(), (v.second * 100 / v.first).toInt()) }.sortedByDescending { it.intentos }; val x = r("tasas"); if (x.bytes < 200) return emptyList()
            return (0..9).mapNotNull { i -> val o = 22 + i * 12; val n = x.u16(o); val c = x.u16(o + 6); val f = c shr 11 and 7; val m = c and 0x7f; val gen = when (f) { 2, 3 -> 4; 4 -> 5; in 5..7 -> 6; else -> 0 }
                if (n == 0 || gen == 0) null else Tasa(megas(gen, if (gen == 4) m and 7 else m and 15, c shr 7 and 3, c shr 9 and 3), gen, 20 shl (c shr 7 and 3).coerceAtMost(2), n, (x.u16(o + 2) * 100 / n).coerceIn(0, 100)) }.filter { it.mbps > 0 }.sortedByDescending { it.mbps } }

        fun datos(): List<Pair<String, String>> = buildList {
            add("Aparato" to donde.equipo); add("Cable" to if (donde.cable) "Con cable" else "Sin cable"); addAll(medido()); medida?.let { add("Gastó" to tamano(it.gasto)) }; otros["m_otro"]?.toLongOrNull()?.takeIf { it > 3_000_000 }?.let { add("Otro tráfico al mismo tiempo" to tamano(it)) }; otros["m_fallas"]?.takeIf { it.isNotEmpty() }?.let { add("No contestaron" to it) }
            add("Contestó" to "$contesto de $preguntadas"); addAll(quien()); addAll(estado()); funciones().let { v -> if (v.isNotEmpty()) { add("Dice que sabe" to v.filter { it.si }.joinToString(" · ") { it.nombre }); add("Dice que no sabe" to v.filter { !it.si }.joinToString(" · ") { it.nombre }.ifEmpty { "Nada de la lista" }) } }
            tasas().take(6).forEach { add("A ${it.mbps} Mbps" to "llega ${it.llega} % de ${it.intentos}") }; cuenta.rx.entries.sortedByDescending { it.value }.take(6).forEach { (k, n) -> add("Recibidos a ${k.mbps} Mbps" to "$n") }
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
    /** Descargar y subir algo para medir. Gasta datos, por eso se puede apagar. */
    var midiendo get() = Mem.b("examenMide", true); set(v) = Mem.pon("examenMide", v)
    var conCable get() = Mem.b("examenCable", false); set(v) = Mem.pon("examenCable", v)
    const val TOPE_BAJA = 30_000_000L; const val TOPE_SUBE = 10_000_000L

    enum class Etapa(val dice: String) { PREGUNTA("Preguntando"), PING("Midiendo el ping al módem"), BAJA("Descargando para medir"), SUBE("Mandando para medir") }
    @Volatile var corriendo = false; private set
    @Volatile var etapa = Etapa.PREGUNTA; private set
    /** Mbps de este momento, mientras mide. */
    @Volatile var va = 0f; private set
    /** El archivo del último examen, o 0 si todavía no se decide si se queda. */
    var guardado = 0L; private set
    private val mano = Handler(Looper.getMainLooper()); private var usb: List<Pair<String, String>> = emptyList(); private var empezo = 0L; private var visto = false; private var donde = Sitio("", false, "")
    val alCambiar = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    private fun avisa() = alCambiar.forEach { it() }
    fun puede() = Motor.encendido && Motor.estado.fase in setOf(Fase.LISTO, Fase.BUSCANDO, Fase.EN_LINEA, Fase.REPARTE)
    /** Hay uno terminado esperando a que digan si se guarda o se repite. */
    val pendiente get() = !corriendo && guardado == 0L && ultimo != null

    fun empezar(c: Context): Boolean {
        if (corriendo || Tope.corriendo || !puede()) return false
        val no = malas; var m = 0; TODAS.forEachIndexed { i, p -> if (p.k !in no && (!p.rara || raras)) m = m or (1 shl i) }
        val e = Motor.estado; donde = Sitio(Pareja.yo(), conCable, if (e.fase == Fase.EN_LINEA) e.red else "")
        usb = runCatching { delUsb(c) }.getOrDefault(emptyList()); corriendo = true; etapa = Etapa.PREGUNTA; va = 0f; visto = false; guardado = 0; empezo = System.currentTimeMillis(); Motor.examinar(m); mano.postDelayed(ronda, 200); return true
    }
    private val ronda = object : Runnable { override fun run() {
        val s = Motor.examen(); val x = leer(s, usb, empezo, donde); if (x.va) visto = true
        // La orden tarda un momento en llegar al hilo del driver: hasta verlo andar, lo que hay es de antes
        val fin = !x.va && (visto || System.currentTimeMillis() - empezo > 3000); if (!fin && System.currentTimeMillis() - empezo < 120_000) { ultimo = x; avisa(); mano.postDelayed(this, 120); return }
        ultimo = x; x.trabo?.let { Mem.pon("examenTrabo", malas + it.p.k); Motor.anotar("examen: «${it.p.nombre}» trabó el chip") }
        if (!midiendo || x.trabo != null || Motor.estado.fase != Fase.EN_LINEA) { termina(s); return }
        thread(name = "examen mide") { val mas = runCatching { mide() }.onFailure { Motor.anotar("examen: $it") }.getOrDefault(emptyList()); mano.post { termina((listOf(s.trimEnd()) + mas).joinToString("\n")) } }
    } }
    private fun termina(s: String) {
        corriendo = false; val x = leer(s, usb, empezo, donde); if (x.preguntadas == 0) { ultimo = null; avisa(); return }
        ultimo = x; guarda(s); avisa()
    }
    private fun guarda(s: String) = Mem.pon("examenActual", JSONObject().put("t", empezo).put("e", donde.equipo).put("c", donde.cable).put("r", donde.red).put("u", usb.joinToString("\t") { "${it.first}=${it.second}" }).put("s", s).put("g", guardado).toString())

    /** Se queda: pasa a Mis investigaciones y de ahí al otro aparato. */
    fun quedarse(): Long { val x = ultimo ?: return 0; if (corriendo || guardado != 0L) return guardado; guardado = Archivos.guardar(Archivos.CHIP, x.donde.nombre, x.resumen(), x.datos(), x.t, red = x.donde.red); Mem.s("examenActual")?.let { Mem.pon("examenActual", JSONObject(it).put("g", guardado).toString()) }; sincronizar(); return guardado }
    fun tirar() { if (corriendo) return; ultimo = null; guardado = 0; Mem.pon("examenActual", null as String?); avisa() }
    /** Al otro aparato, si está enlazado y a la mano. [fin] llega en el hilo principal. */
    fun sincronizar(fin: (Pair<Int, Int>?) -> Unit = {}) { if (!Pareja.enlazada) return; thread(name = "examenes") { val r = runCatching { Pareja.juntarExamenes() }.onFailure { Motor.anotar("exámenes: $it") }.getOrNull(); if (r != null && r.first >= 0) Mem.pon("examenJunta", System.currentTimeMillis().toString()); mano.post { fin(r) } } }

    // ---- medir ----
    private fun pasa(e: Etapa) { etapa = e; va = 0f; mano.post { avisa() } }
    /** Renglones que se agregan a lo que contestó el chip. */
    private fun mide(): List<String> {
        val ip = Motor.estado.ip ?: return emptyList(); val senal = java.util.Collections.synchronizedList(ArrayList<Int>()); Motor.mirarEnlace("examen", true)
        try {
            val base = Cuenta.ahora(); val gasto = AtomicLong(); pasa(Etapa.PING); val p = Medir.ping(Ip.texto(ip.puerta), 12, 100)
            val de = Tope.fuentes(); pasa(Etapa.BAJA); val v = Tope.bajar(Suma.ADAPTADOR, 9_000, TOPE_BAJA, de, 6) { m -> va = m; Motor.estado.senal.let { if (it < 0) senal += it }; mano.post { avisa() } }; val b = v.prom; gasto.addAndGet(v.gasto); pasa(Etapa.SUBE); val u = sube(6_000, TOPE_SUBE, gasto, senal); Thread.sleep(500)
            val c = Cuenta.ahora().menos(base); val s = synchronized(senal) { if (senal.isEmpty()) Motor.estado.senal else senal.sorted()[senal.size / 2] }
            return listOf("m_baja=$b", "m_sube=$u", "m_ping=${p.mediana ?: -1f}", "m_pierde=${p.perdidos}", "m_senal=$s", "m_gasto=${gasto.get()}", "m_otro=${v.otro}", "m_fallas=${v.fallas.joinToString("; ").replace("|", " ").replace("=", " ")}") + c.renglones()
        } finally { Motor.mirarEnlace("examen", false) }
    }
    /** Mbps de subida, contados al salir por el adaptador: lo que la app escribe se queda un rato en la fila del teléfono y engaña. */
    private fun sube(ms: Long, tope: Long, gasto: AtomicLong, senal: MutableList<Int>): Float {
        fun pasado(): Long { Motor.medir(); return Motor.estado.subida }
        val de = pasado(); val t0 = SystemClock.elapsedRealtime(); val fin = t0 + ms; val n = AtomicLong(); fun sigue() = SystemClock.elapsedRealtime() < fin && n.get() < tope && Motor.estado.fase == Fase.EN_LINEA
        val hilos = (1..3).map { k -> thread(name = "examen sube $k") { while (sigue()) runCatching {
            Web.abrir("https://speed.cloudflare.com/__up?bytes=4000000", 5000).run { try { requestMethod = "POST"; doOutput = true; setRequestProperty("Content-Type", "application/octet-stream"); val total = 4_000_000; setFixedLengthStreamingMode(total); val b = ByteArray(16384).also { java.util.Random().nextBytes(it) }; var queda = total; val o = outputStream; while (queda > 0 && sigue()) { val x = minOf(queda, b.size); o.write(b, 0, x); queda -= x }; if (queda == 0) { o.close(); if (responseCode !in 200..299) throw java.io.IOException("contestó $responseCode") } } finally { disconnect() } }
        }.onFailure { Motor.anotar("examen sube: ${it.message}"); Thread.sleep(300) } } }
        var n1 = 0L; var t1 = 0L; var antes = 0L; var ta = t0
        while (sigue()) { Thread.sleep(250); val x = pasado() - de; n.set(x); val t = SystemClock.elapsedRealtime(); if (t1 == 0L && t - t0 > 1200) { n1 = x; t1 = t }; va = (x - antes) * 8f / 1000f / (t - ta).coerceAtLeast(1); antes = x; ta = t; Motor.estado.senal.let { if (it < 0) senal += it }; mano.post { avisa() } }
        hilos.forEach { it.join(600) }; gasto.addAndGet(n.get()); return if (t1 > 0 && ta - t1 > 700) (antes - n1) * 8f / 1000f / (ta - t1) else if (ta > t0) antes * 8f / 1000f / (ta - t0) else 0f
    }

    /** El último examen, aunque se haya hecho otro día. */
    var ultimo: Informe? = null
        get() { if (field == null && !corriendo) field = runCatching { Mem.s("examenActual")?.let { JSONObject(it) }?.let { o -> guardado = o.optLong("g"); leer(o.getString("s"), o.getString("u").split('\t').filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=') }, o.getLong("t"), Sitio(o.getString("e"), o.getBoolean("c"), o.getString("r"))) } }.getOrNull(); return field }
        private set

    private fun leer(s: String, usb: List<Pair<String, String>>, t: Long, d: Sitio): Informe {
        val l = s.lines(); val o = l.filter { '|' !in it && '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }; val m = l.filter { it.startsWith("p|") }.map { it.split('|') }.filter { it.size == 6 }.associateBy { it[1] }
        return Informe(o["va"] == "1", TODAS.map { p -> val x = m[p.k]; if (x == null) Respuesta(p, Como.FALTA, 0, 0, "") else { val n = minOf(x[3].toInt(), x[5].length / 2); val c = Como.entries.getOrElse(x[2].toInt()) { Como.FALTA }
            // Una respuesta sin nada adentro no es una respuesta: así llega la temperatura en los firmwares que no la dan
            Respuesta(p, if (c == Como.SI && (n == 0 || p.k == "descanso" && x[5].all { it == '0' })) Como.VACIO else c, n, x[4].toInt(), x[5]) } }, o, usb, t, d, Cuenta.leer(l.filter { it.startsWith("r|") || it.startsWith("t|") }))
    }
    /** Lo que el adaptador le dice a Android al conectarse. */
    private fun delUsb(c: Context): List<Pair<String, String>> { val d = Usb.buscar(c)?.equipo ?: return emptyList(); return buildList {
        add("Identificador USB" to "%04x:%04x".format(d.vendorId, d.productId)); d.manufacturerName?.trim()?.takeIf { it.isNotEmpty() }?.let { add("Fabricante, según él" to it) }; d.productName?.trim()?.takeIf { it.isNotEmpty() }?.let { add("Nombre, según él" to it) }
        val e = (0 until d.interfaceCount).map { d.getInterface(it) }.flatMap { i -> (0 until i.endpointCount).map { i.getEndpoint(it) } }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }.maxOfOrNull { it.maxPacketSize } ?: 0
        if (e > 0) add("Conexión USB" to when { e >= 1024 -> "USB 3, 5 Gbps"; e >= 512 -> "USB 2.0, 480 Mbps"; else -> "USB lento, 12 Mbps" }); if (d.configurationCount > 0) d.getConfiguration(0).maxPower.let { if (it > 0) add("Corriente que pide" to "Hasta $it mA") }
    } }
}

/** Los exámenes guardados, de este aparato y del otro, para ponerlos juntos. */
object Pruebas {
    fun dato(a: Archivo, k: String) = a.datos.firstOrNull { it.first == k }?.second
    fun num(a: Archivo, k: String): Float? = dato(a, k)?.let { Regex("-?[0-9]+(\\.[0-9]+)?").find(it.replace(',', '.'))?.value?.toFloatOrNull() }
    fun equipo(a: Archivo) = dato(a, "Aparato"); fun cable(a: Archivo) = dato(a, "Cable") == "Con cable"
    /** Lo que se compara, y si gana lo más alto. */
    class Cosa(val k: String, val nota: String, val mas: Boolean = true)
    val COSAS = listOf(Cosa("Bajada", "Lo que de verdad descargó"), Cosa("Subida", "Lo que de verdad mandó"), Cosa("Ping al módem", "Menos es mejor", false), Cosa("Se pierde", "Menos es mejor", false), Cosa("Señal", "Mientras más cerca de 0, mejor"), Cosa("Llega al módem", "De cada 100 envíos, los que llegan a la primera"), Cosa("Te llega a", "Velocidad del enlace de bajada"), Cosa("Mandas a", "Velocidad del enlace de subida"))
    /** Qué se puede decir de verdad con estas pruebas. */
    fun veredicto(v: List<Archivo>): List<String> = buildList {
        val b = v.mapNotNull { a -> num(a, "Bajada")?.let { a to it } }.sortedByDescending { it.second }
        if (b.size < 2) { add("Falta medir la velocidad en al menos dos para compararlas."); return@buildList }
        val (g, x) = b[0]; val peor = b.last().second; add(if (peor > x * .88f) "En velocidad van casi iguales: entre ${mbps(peor)} y ${mbps(x)} Mbps." else "La más rápida fue ${g.nombre}: ${mbps(x)} Mbps. La más lenta, ${b.last().first.nombre}: ${mbps(peor)}.")
        v.filter { equipo(it) != null }.groupBy { equipo(it)!! }.forEach { (e, w) ->
            fun prom(c: Boolean): Float? { val n = w.filter { cable(it) == c }.mapNotNull { num(it, "Bajada") }; return if (n.isEmpty()) null else n.average().toFloat() }
            val con = prom(true); val sin = prom(false)
            if (con != null && sin != null && sin > 0) { val d = (con - sin) * 100 / sin; add(if (kotlin.math.abs(d) < 12) "En $e el cable casi no cambia nada." else "En $e descargó ${kotlin.math.abs(d).toInt()} % ${if (d > 0) "más rápido" else "más lento"} con cable.") } }
        if (v.map { it.red }.filter { it.isNotEmpty() }.distinct().size > 1) add("Ojo: no todas se hicieron en la misma red, así que la diferencia puede ser de la red y no del cable.")
    }
    fun texto(v: List<Archivo>) = buildString {
        append("Pruebas del adaptador\nWiFi Driver · ${v.size} pruebas juntas\n\n"); veredicto(v).forEach { append(it).append('\n') }; append('\n')
        COSAS.forEach { c -> val f = v.mapNotNull { a -> dato(a, c.k)?.let { a to it } }; if (f.isNotEmpty()) { append(c.k).append('\n'); f.forEach { (a, x) -> append("  ").append(a.nombre).append(": ").append(x).append('\n') } } }
        v.forEachIndexed { i, a -> append("\n\n==================== ${i + 1} de ${v.size} ====================\n\n").append(Archivos.texto(a)) }
    }
}
