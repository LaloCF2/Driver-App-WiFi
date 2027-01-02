package com.lalocf.wifidriver.motor

import android.content.ContentValues
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import com.lalocf.wifidriver.red.Eco
import com.lalocf.wifidriver.red.Sondas
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

private fun enLinea() = Motor.estado.fase == Fase.EN_LINEA
/** Todo lo de aquí se prende y se apaga, y solo corre con el adaptador en línea. */
object Extras {
    lateinit var app: Context; private set
    fun iniciar(c: Context) { if (::app.isInitialized) return; app = c.applicationContext; Nombres.mandar(); Memoria.revisar() }
    fun revisar() { if (!::app.isInitialized) return; Puerta.revisar(); if (!enLinea()) { Partidas.revisar(); Doble.revisar() }; Movimiento.revisar(); Rebobina.revisar(); OirPing.revisar(); Cooperar.revisar() }
    fun alConectar() { revisar(); Nombres.alConectar(); Memoria.alConectar() }
    fun alIrse() { revisar(); MalInternet.quitar("se desconectó el adaptador"); Captura.parar() }
    private var n = 0
    fun segundo() { com.lalocf.wifidriver.ui.Widgets.segundo(); MalInternet.segundo(); Captura.segundo(); Doble.revisar(); Partidas.revisar(); tambien(); if (++n % 5 == 0) revisar(); if (n % 600 == 300) Memoria.aprender(); if (n % 1800 == 900) MejorCamino.semanal() }
    /** Lo que también corre con la VPN puesta sin adaptador. */
    private var m = 0
    fun tambien() { Presupuesto.segundo(); if (++m % 5 == 0) { Puerta.revisar(); Portero.segundo(); CasaLejos.revisar() } }
}

// ------------------------------------------------------------------ 117. Puerta a tu casa
/**
 * Un puerto de tu teléfono que se ve desde internet, aunque tu módem no deje abrir ninguno. Lo presta el servidor de la VPN
 * (Proton lo llama NAT-PMP) y hay que pedírselo de nuevo cada minuto; quien entra ve la dirección del servidor, no la tuya.
 */
object Puerta {
    class Uso(val nombre: String, val nota: String, val puerto: Int)
    val USOS = listOf(Uso("Minecraft Bedrock", "El de la Play Store, consolas y Windows", 19132), Uso("Minecraft Java", "El de computadora", 25565), Uso("Nube o página", "Un servidor web en este teléfono", 8080))
    var encendida get() = Mem.b("puerta", false); set(v) { Mem.pon("puerta", v); dice = ""; revisar() }
    var local get() = Mem.n("puertaLocal", 19132); set(v) { Mem.pon("puertaLocal", v.coerceIn(1, 65535)); publico = 0; vuelta++; revisar() }
    /** El puerto que dio la VPN. 0: todavía no. */
    @Volatile var publico = 0; private set
    /** Qué falta, en palabras. */
    @Volatile var dice = ""; private set
    @Volatile private var viva: Any? = null; @Volatile private var vuelta = 0
    /** Para compartir: dirección y puerto. */
    fun direccion() = Vpn.salida?.takeIf { publico > 0 }?.let { it to publico }
    val dentro get() = if (publico > 0) Motor.vpnVisitantes() else 0
    fun revisar() {
        val quiere = (encendida && Portero.esHora()) || CasaLejos.sirve; val si = quiere && Vpn.hayTubo && Vpn.puesta; val p = (if (encendida && Portero.esHora()) local else 0) * 65536L + if (CasaLejos.sirve) 1 else 0; if (p != puertos) { puertos = p; if (publico > 0) abrir() }; if (si && viva == null) { val yo = Any(); viva = yo; thread(name = "puerta") { correr(yo) } } else if (!si && viva != null) { viva = null; cerrar() }
        if (quiere && !si) dice = if (!Vpn.puesta) "Prende tu VPN: ella es la que presta el puerto." else "Conecta el adaptador a una red."
        if (encendida && !Portero.esHora()) dice = "El portero la abre a las ${Portero.hora(Portero.de)}."
    }
    private var puertos = 0L
    /** Lo de jugar va por UDP; si además se entra a la casa, eso usa TCP en el mismo número. */
    private fun abrir() { val si = encendida && Portero.esHora(); Motor.vpnPuerta(publico, if (si) local else 0, if (CasaLejos.sirve) CasaLejos.PUERTO else if (si) local else 0) }
    private fun cerrar() { publico = 0; Motor.vpnPuerta(0, 0, 0); Motor.avisar() }
    /** Regresa el puerto de afuera, o el motivo en negativo. */
    private fun pedir(s: DatagramSocket, a: InetAddress, tcp: Boolean, pide: Int): Int {
        val q = byteArrayOf(0, if (tcp) 2 else 1, 0, 0, (local shr 8).toByte(), local.toByte(), (pide shr 8).toByte(), pide.toByte(), 0, 0, 0, 60); val r = DatagramPacket(ByteArray(64), 64)
        for (k in 0..3) { s.soTimeout = 400 shl k; val bien = runCatching {
                s.send(DatagramPacket(q, q.size, a, 5351))
                do { s.receive(r) } while (r.length < 8 || (r.data[1].toInt() and 255) != 128 + q[1].toInt())
            }.isSuccess
            if (!bien) continue
            val d = r.data; fun n(i: Int): Int { return (d[i].toInt() and 255 shl 8) or (d[i + 1].toInt() and 255) }; val mal = n(2); return if (mal != 0) -mal else n(10) }
        return -100
    }
    private fun correr(yo: Any) {
        var era = 0
        while (viva === yo) {
            val v = vuelta; val p = Vpn.puerta; if (p == null || Vpn.estado().fase != 2) { dice = "Esperando a que conteste tu VPN…"; if (publico != 0) { publico = 0; Motor.vpnPuerta(0, 0, 0) }; Thread.sleep(1500); continue }
            val r = runCatching { DatagramSocket().use { s -> val a = InetAddress.getByName(p); val u = pedir(s, a, false, publico); val t = pedir(s, a, true, if (u > 0) u else publico); Motor.anotar("puerta: UDP $u, TCP $t"); if (u > 0) u else t } }.getOrDefault(-100)
            if (viva !== yo) break
            if (r > 0) { dice = ""; if (r != publico) { publico = r; abrir(); if (era != 0 && era != r && encendida) Portero.decir("Cambió tu puerto", "Ahora es $r. Toca para mandarles la invitación nueva.", "Invitación a Minecraft"); era = r }; Motor.avisar() }
            else { dice = if (r == -100) "Este servidor no presta puertos. En Proton, crea el archivo con «NAT-PMP» encendido y un servidor con flechas (P2P)." else "El servidor dijo que no (código ${-r}). Prueba con otro."; if (publico != 0) { publico = 0; Motor.vpnPuerta(0, 0, 0) }; Motor.avisar() }
            var n = if (r > 0) 90 else 40; while (viva === yo && v == vuelta && n-- > 0) Thread.sleep(500)
        }
    }
}

// ------------------------------------------------------------------ 121. Sentir movimiento
/**
 * El cuerpo tapa y rebota el Wi-Fi. Con el adaptador y el módem quietos la señal casi no cambia; cuando alguien pasa en medio brinca.
 * Solo se mira la fuerza con la que llega tu propio módem: son pistas, no pruebas.
 */
object Movimiento {
    class Paso(val cuando: Long, val fuerza: Float)
    var encendido get() = Mem.b("movimiento", false); set(v) { Mem.pon("movimiento", v); if (!v) { normal = 0f; aprendiendo = 0f }; revisar() }
    var avisar get() = Mem.b("movAvisa", true); set(v) = Mem.pon("movAvisa", v)
    /** 0 poca, 1 normal, 2 mucha. */
    var sensible get() = Mem.n("movSensible", 1); set(v) = Mem.pon("movSensible", v)
    @Volatile private var viva: Any? = null
    /** Cuánto brinca ahora y cuánto es lo normal con todo quieto, en dB. */
    @Volatile var brinca = 0f; private set; @Volatile var normal = 0f; private set
    /** De 0 a 1 mientras aprende cómo se ve tu cuarto quieto. */
    @Volatile var aprendiendo = 0f; private set
    @Volatile var ahora = false; private set; @Volatile var paquetes = 0; private set
    val serie = Serie(240); val pasos = java.util.concurrent.CopyOnWriteArrayList<Paso>()
    val umbral get() = maxOf(normal * (when (sensible) { 0 -> 3.2f; 2 -> 1.7f; else -> 2.3f }), normal + when (sensible) { 0 -> 1.8f; 2 -> .6f; else -> 1.0f })
    fun aprender() { normal = 0f; aprendiendo = .001f; quietos.clear() }
    private val quietos = ArrayList<Float>()
    fun revisar() {
        val si = encendido && enLinea(); if (si && viva == null) { val yo = Any(); viva = yo; PingParejo.revisar(); aprender(); thread(name = "movimiento") { correr(yo) } } else if (!si && viva != null) { viva = null; ahora = false; PingParejo.revisar(); Motor.avisar() }
    }
    val corre get() = viva != null
    /** Qué tanto se separan las medidas de su promedio, sin contar las raras. */
    fun brinco(v: IntArray): Float { val x = (1 until v.size step 2).map { v[it].toFloat() }.sorted(); if (x.size < 8) return Float.NaN; val k = x.size / 20; val y = x.subList(k, x.size - k); val m = y.average().toFloat(); return sqrt(y.sumOf { ((it - m) * (it - m)).toDouble() }.toFloat() / y.size) }
    private fun correr(yo: Any) {
        var seguidos = 0; var quieto = 0; var ultimo = 0L; Thread.sleep(2500)
        while (viva === yo) {
            val v = Motor.senales(2000); paquetes = v.size / 4; val b = brinco(v)
            if (!b.isNaN()) {
                brinca = b; serie.mas(b)
                if (normal == 0f) { quietos += b; aprendiendo = quietos.size / 100f; if (quietos.size >= 100) { normal = quietos.sorted()[60].coerceAtLeast(.25f); aprendiendo = 1f; Motor.anotar("movimiento: con todo quieto brinca %.2f dB".format(normal)) } }
                else {
                    if (b > umbral) { seguidos++; quieto = 0 } else { quieto++; seguidos = 0 }
                    if (seguidos >= 3 && !ahora) { ahora = true; Motor.anotar("movimiento: brinca %.1f, lo normal es %.1f".format(b, normal)); pasos.add(0, Paso(System.currentTimeMillis(), b / normal)); while (pasos.size > 60) pasos.removeAt(pasos.size - 1); if (avisar && SystemClock.elapsedRealtime() - ultimo > 60_000) { ultimo = SystemClock.elapsedRealtime(); DriverService.actual?.avisar("Algo se movió", "La señal de tu módem brincó ${"%.0f".format(b / normal)} veces lo normal. Es una pista, no una prueba.", "Sentir movimiento") }; Motor.avisar() }
                    if (ahora && quieto > 15) { ahora = false; Motor.avisar() }
                    // El cuarto cambia poco a poco: lo normal también
                    if (!ahora && b < umbral) normal = (normal * .998f + b * .002f).coerceAtLeast(.25f)
                }
            }
            Thread.sleep(200)
        }
    }
}

// ------------------------------------------------------------------ 122. Regresar el tiempo
/** Los últimos cinco minutos de la conexión, segundo por segundo, siempre a la mano. Si hubo lag se regresa a verlo. */
object Rebobina {
    class App(val uid: Int, val ps: Long)
    class Momento(val cuando: Long, val modem: Float?, val internet: Float?, val baja: Long, val sube: Long, val telefono: Long, val senal: Int, val apps: List<App>)
    const val CUANTOS = 300
    var encendido get() = Mem.b("rebobina", false); set(v) { Mem.pon("rebobina", v); if (!v) synchronized(v_) { v_.clear() }; revisar() }
    private val v_ = ArrayDeque<Momento>(); @Volatile private var viva: Any? = null
    fun todos(): List<Momento> = synchronized(v_) { v_.toList() }
    fun revisar() { val si = encendido && enLinea(); if (si && viva == null) { val yo = Any(); viva = yo; thread(name = "rebobina") { correr(yo) } } else if (!si) viva = null }
    private fun correr(yo: Any) {
        var a: Eco? = null; var b: Eco? = null; val puerta = Motor.estado.ip?.let { Ip.texto(it.puerta) } ?: return; var antes = emptyMap<Int, Long>()
        try { while (viva === yo) {
            val t = SystemClock.elapsedRealtime(); if (a == null) a = runCatching { Eco(puerta) }.getOrNull(); if (b == null) b = runCatching { Eco("1.1.1.1") }.getOrNull(); val m = runCatching { a?.medir(400) }.getOrNull(); val n = runCatching { b?.medir(900) }.getOrNull()
            val g = Motor.gastos(); val total = g.associate { it.uid to it.bajada + it.subida }; val apps = g.map { App(it.uid, total[it.uid]!! - (antes[it.uid] ?: total[it.uid]!!)) }.filter { it.ps > 2000 }.sortedByDescending { it.ps }.take(4); antes = total; val e = Motor.estado
            synchronized(v_) { v_.addLast(Momento(System.currentTimeMillis(), m, n, e.bajadaPs, e.subidaPs, Suma.porSegundo, e.senal, apps)); while (v_.size > CUANTOS) v_.removeFirst() }
            Thread.sleep((1000 - (SystemClock.elapsedRealtime() - t)).coerceIn(50, 1000))
        } } catch (_: InterruptedException) {} finally { a?.close(); b?.close(); if (viva === yo) viva = null }
    }
    /** Lo usual de estos cinco minutos, para comparar. */
    fun usual(v: List<Momento>, f: (Momento) -> Float?): Float? = v.mapNotNull(f).sorted().let { if (it.size < 5) null else it[it.size / 3] }
    /** Qué pasó en ese segundo, en palabras. */
    fun porque(v: List<Momento>, i: Int, nombre: (Int) -> String): String {
        val x = v.getOrNull(i) ?: return ""; val um = usual(v) { it.modem } ?: 5f; val ui = usual(v) { it.internet } ?: 40f; val cap = maxOf(v.maxOf { it.baja }, 125_000L); val grande = x.apps.firstOrNull()?.takeIf { it.ps > cap / 3 }
        val lento = x.internet == null || x.internet > ui * 1.8f + 40; val aire = x.modem == null || x.modem > um * 3 + 35
        return when {
            !lento && !aire -> "Aquí todo iba bien."
            aire && grande != null -> "${nombre(grande.uid)} estaba usando casi todo el Wi-Fi, y los demás hicieron fila."
            aire -> "El módem tardó en contestar: fue el Wi-Fi, por señal o por vecinos en tu canal (${x.senal} dBm)."
            grande != null -> "${nombre(grande.uid)} llenó tu internet en ese momento."
            x.internet == null -> "El módem contestaba, pero internet no: el corte fue de tu línea."
            else -> "El módem contestaba bien y ninguna app tuya lo llenaba: lo lento venía de tu línea o de otro aparato de la casa."
        }
    }
    /** El peor segundo, para empezar por ahí. */
    fun peor(v: List<Momento>) = v.indices.maxByOrNull { (v[it].internet ?: 1000f) + (v[it].modem ?: 1000f) } ?: 0
    fun guardar(v: List<Momento>, i: Int, nombre: (Int) -> String) = Archivos.guardar(Archivos.PING, "Lag de las ${horaCorta(java.text.SimpleDateFormat("h:mm a", java.util.Locale("es", "MX")).format(java.util.Date(v[i].cuando)))}", porque(v, i, nombre), listOf("Ping al módem" to (v[i].modem?.let { "%.0f ms".format(it) } ?: "sin respuesta"), "Ping a internet" to (v[i].internet?.let { "%.0f ms".format(it) } ?: "sin respuesta")) + v[i].apps.map { nombre(it.uid) to com.lalocf.wifidriver.ui.velocidad(it.ps) }, v.first().cuando, v.last().cuando, curva = Curva(1f, listOf("Ping a internet", "Ping al módem", "Bajada Mbps"), listOf(FloatArray(v.size) { v[it].internet ?: Float.NaN }, FloatArray(v.size) { v[it].modem ?: Float.NaN }, FloatArray(v.size) { v[it].baja * 8 / 1e6f })))
}

// ------------------------------------------------------------------ 123. Expediente
/** Un minuto mirando a una sola app: con quién habla, en qué países, cuánto manda y si algo va sin cifrar. Se ven los destinos, no lo que dicen. */
object Expediente {
    class Sitio(val nombre: String, val ip: String, val pais: String?, val sube: Long, val baja: Long, val claro: Long, val rastrea: Boolean)
    class Informe(val uid: Int, val app: String, val cuando: Long, val segundos: Int, val sitios: List<Sitio>, val sube: FloatArray, val baja: FloatArray) {
        val subio get() = sitios.sumOf { it.sube }; val bajo get() = sitios.sumOf { it.baja }; val claro get() = sitios.sumOf { it.claro }; val rastrean get() = sitios.filter { it.rastrea }
        val paises get() = sitios.filter { it.pais != null }.groupBy { it.pais!! }.map { (p, v) -> p to v.sumOf { it.sube + it.baja } }.sortedByDescending { it.second }
    }
    @Volatile private var turno = 0; val curvaSube = ArrayList<Float>(); val curvaBaja = ArrayList<Float>(); @Volatile var va = 0; private set; @Volatile var corre = false; private set
    fun parar() { turno++; corre = false }
    /** [fin] en el hilo principal. Con [parar] antes de tiempo no llega. */
    fun empezar(c: Context, uid: Int, app: String, dura: Int = 60, fin: (Informe) -> Unit) {
        val yo = ++turno; corre = true; va = 0; synchronized(curvaSube) { curvaSube.clear(); curvaBaja.clear() }; val cuando = System.currentTimeMillis()
        thread(name = "expediente") {
            runCatching { Paises.cargar(c) }; val antes = Motor.destinos(uid).associateBy { it.sitio + it.ip }; var s0 = antes.values.sumOf { it.subida }; var b0 = antes.values.sumOf { it.bajada }; var d = antes.values.toList()
            while (yo == turno && va < dura) { Thread.sleep(1000); d = Motor.destinos(uid); val s = d.sumOf { it.subida }; val b = d.sumOf { it.bajada }; synchronized(curvaSube) { curvaSube += ((s - s0).coerceAtLeast(0) * .008f); curvaBaja += ((b - b0).coerceAtLeast(0) * .008f) }; s0 = s; b0 = b; va++ }
            if (yo != turno) return@thread
            val v = d.mapNotNull { x -> val y = antes[x.sitio + x.ip]; val s = x.subida - (y?.subida ?: 0); val b = x.bajada - (y?.bajada ?: 0); if (s + b <= 0) null else Sitio(x.sitio, x.ip, Paises.de(x.ip)?.nombre, s, b, x.claro - (y?.claro ?: 0), x.enLista) }.sortedByDescending { it.sube + it.baja }
            val i = synchronized(curvaSube) { Informe(uid, app, cuando, va, v, curvaSube.toFloatArray(), curvaBaja.toFloatArray()) }; corre = false; Motor.enPrincipal { if (yo == turno) fin(i) }
        }
    }
    fun guardar(i: Informe) = Archivos.guardar(Archivos.OTRO, "Expediente de ${i.app}", "${i.sitios.size} sitios en ${i.paises.size} países", listOf("Mandó" to com.lalocf.wifidriver.ui.tamano(i.subio), "Recibió" to com.lalocf.wifidriver.ui.tamano(i.bajo), "Sin cifrar" to com.lalocf.wifidriver.ui.tamano(i.claro), "Rastreadores y anuncios" to "${i.rastrean.size}") + i.sitios.take(40).map { it.nombre to listOfNotNull(it.pais, "↑ ${com.lalocf.wifidriver.ui.tamano(it.sube)}", "↓ ${com.lalocf.wifidriver.ui.tamano(it.baja)}", "sin cifrar".takeIf { _ -> it.claro > 0 }, "rastrea".takeIf { _ -> it.rastrea }).joinToString(" · ") }, i.cuando, i.cuando + i.segundos * 1000L, curva = Curva(1f, listOf("Subida kbps", "Bajada kbps"), listOf(i.sube, i.baja)))
}

// ------------------------------------------------------------------ 124. Captura
/** Los paquetes de una app tuya, en un archivo que abre Wireshark en la computadora. */
object Captura {
    @Volatile var nombre = ""; private set; @Volatile var de = ""; private set; private var desde = 0L; const val TOPE = 50_000_000L
    val corre get() = nombre.isNotEmpty(); val segundos get() = (SystemClock.elapsedRealtime() - desde) / 1000
    /** Null si empezó, o qué pasó. [uid] -1: todas las apps. */
    fun empezar(uid: Int, app: String): String? {
        if (corre) return "Ya hay una en marcha."; if (!enLinea()) return "Conecta el adaptador a una red."
        val n = "captura ${app.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim()} ${java.text.SimpleDateFormat("yyyy-MM-dd HH-mm-ss", java.util.Locale.US).format(java.util.Date())}.pcap"
        val f = runCatching { if (Build.VERSION.SDK_INT >= 29) { val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, n); put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream"); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/WiFi Driver") }; val r = Extras.app.contentResolver; r.openFileDescriptor(r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!, "w")!!.detachFd() } else ParcelFileDescriptor.open(File(File(Extras.app.getExternalFilesDir(null), "WiFi Driver").apply { mkdirs() }, n), ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY).detachFd() }.getOrElse { Motor.anotar("captura: $it"); return "No se pudo crear el archivo." }
        Motor.capturar(f, uid, TOPE); nombre = n; de = app; desde = SystemClock.elapsedRealtime(); Motor.anotar("captura: $app"); return null
    }
    fun parar(): LongArray? { if (!corre) return null; val v = Motor.cuentasCaptura(); Motor.capturar(-1, 0, 0); Motor.anotar("captura: ${v[0]} paquetes"); nombre = ""; return v }
    fun segundo() { if (corre && Motor.cuentasCaptura()[2] == 1L) { parar(); DriverService.actual?.avisar("Se llenó la captura", "Llegó a 50 MB y se guardó en Descargas.") } }
}

// ------------------------------------------------------------------ 125. Mal internet a propósito
object MalInternet {
    class Receta(val nombre: String, val nota: String, val v: IntArray)     // retraso, brinco, pérdida por mil, bajada, subida, se corta cada, dura
    val RECETAS = listOf(Receta("Datos con mala señal", "3G lejos de la antena", intArrayOf(220, 120, 25, 1500, 500, 0, 0)), Receta("Wi-Fi de plaza", "Mucha gente a la vez", intArrayOf(90, 250, 15, 2500, 800, 0, 0)), Receta("Muy lento", "Como el internet de hace años", intArrayOf(400, 100, 10, 250, 120, 0, 0)),
        Receta("Mucho lag", "Buena velocidad, ping de 300", intArrayOf(300, 40, 0, 0, 0, 0, 0)), Receta("Se corta a cada rato", "Bien 20 segundos y 4 sin nada", intArrayOf(40, 20, 0, 0, 0, 20, 4)), Receta("Satélite", "Lejísimos, pero parejo", intArrayOf(620, 30, 5, 20000, 3000, 0, 0)))
    var apps: Set<String> get() = Mem.lista("malApps"); set(v) { Mem.pon("malApps", v); if (activo) mandar() }
    var v: IntArray get() = Mem.s("malV")?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 7 }?.toIntArray() ?: RECETAS[0].v; set(x) { Mem.pon("malV", x.joinToString(",")); if (activo) mandar() }
    @Volatile var activo = false; private set; private var hasta = 0L
    /** Para no dejarlo puesto sin querer. */
    const val DURA = 30 * 60_000L
    val queda get() = ((hasta - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0)
    /** Null si se puso, o qué falta. */
    fun poner(): String? { if (!enLinea()) return "Conecta el adaptador a una red."; if (apps.isEmpty()) return "Escoge al menos una app."; activo = true; hasta = SystemClock.elapsedRealtime() + DURA; mandar(); Motor.anotar("mal internet: ${v.joinToString()} en ${apps.size} apps"); return null }
    private fun mandar() { val u = apps.mapNotNull { k -> runCatching { Extras.app.packageManager.getApplicationInfo(k, 0).uid }.getOrNull() }.toIntArray(); Motor.malo(u, v) }
    fun quitar(porque: String = "la persona") { if (!activo) return; activo = false; Motor.malo(IntArray(0), IntArray(7)); Motor.anotar("mal internet: se quitó, $porque"); Motor.avisar() }
    fun segundo() { if (activo && queda == 0L) { quitar("pasó media hora"); DriverService.actual?.avisar("Ya quité el mal internet", "Llevaba media hora puesto. Tus apps van normal otra vez.") } }
}

// ------------------------------------------------------------------ 126. Oír tu ping
/** Un sonido cortito cuando sube el ping, para no quitar la vista del juego. Más agudo entre peor está. */
object OirPing {
    var encendido get() = Mem.b("oirPing", false); set(v) { Mem.pon("oirPing", v); revisar() }
    /** Solo mientras se juega. */
    var jugando get() = Mem.b("oirJugando", false); set(v) { Mem.pon("oirJugando", v); revisar() }
    var conAudifonos get() = Mem.b("oirAudifonos", false); set(v) = Mem.pon("oirAudifonos", v)
    /** Desde cuántos milisegundos suena. */
    var desde get() = Mem.n("oirDesde", 120); set(v) = Mem.pon("oirDesde", v)
    var volumen get() = Mem.n("oirVolumen", 1); set(v) = Mem.pon("oirVolumen", v)
    @Volatile private var viva: Any? = null; @Volatile var ms: Float? = null; private set; @Volatile var suena = false; private set
    fun revisar() { val si = encendido && enLinea() && (!jugando || Juego.jugando != null); if (si && viva == null) { val yo = Any(); viva = yo; thread(name = "oirPing") { correr(yo) } } else if (!si) { viva = null; suena = false } }
    private fun audifonos(): Boolean { val m = Extras.app.getSystemService(AudioManager::class.java); return m.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 22, 26) } }        // 22: audífonos USB; 26: Bluetooth de bajo consumo
    private fun correr(yo: Any) {
        var eco: Eco? = null; var mudos = 0; var ultimo = 0L
        try { while (viva === yo) {
            if (eco == null) eco = runCatching { Eco("1.1.1.1") }.getOrNull(); val x = runCatching { eco?.medir(900) }.getOrNull(); ms = x; if (x == null) { if (++mudos % 8 == 0) { eco?.close(); eco = null } } else mudos = 0
            val d = desde; val mal = (x ?: 999f) >= d && (x != null || mudos >= 2); suena = mal; val t = SystemClock.elapsedRealtime()
            // Muy seguido cansa: entre peor está, más seguido suena
            if (mal && t - ultimo > (if (x == null || x > d * 2.5f) 900 else 1800)) { ultimo = t; tono(x ?: (d * 4f), d) }
            Thread.sleep(450)
        } } catch (_: InterruptedException) {} finally { eco?.close(); if (viva === yo) viva = null; suena = false }
    }
    /** [x]: el ping que hay que contar con sonido. */
    fun tono(x: Float, d: Int = desde, probar: Boolean = false) {
        if (conAudifonos && !probar && !audifonos()) return
        val hz = 44100; val f = (440f * (x / d).coerceIn(1f, 4f).let { 1f + (it - 1f) / 3f }); val g = when (volumen) { 0 -> .08f; 2 -> .34f; else -> .18f }; val b = ShortArray(hz / 7) { i -> val t = i / hz.toFloat(); val w = 2 * PI.toFloat() * f * t; ((sin(w) + .25f * sin(2 * w)) * minOf(t / .006f, 1f) * exp(-t * 26f) * minOf((hz / 7 - i) / 300f, 1f) * g * 32767).toInt().coerceIn(-32768, 32767).toShort() }
        thread(name = "tono") { runCatching { val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(b.size * 2).build(); t.write(b, 0, b.size); t.play(); Thread.sleep(260); t.release() } }
    }
}

// ------------------------------------------------------------------ 127. Nombres de tu casa
/** Escribes nube.casa en vez de una dirección con números. Si el aparato cambia de dirección, el nombre lo sigue. */
object Nombres {
    /** [mac] vacía: la dirección es fija. ip 127.0.0.1: este teléfono. */
    class Nombre(val nombre: String, val ip: String, val mac: String, val puerto: Int)
    var encendido get() = Mem.b("nombres", true); set(v) { Mem.pon("nombres", v); mandar() }
    var lista: List<Nombre> get() = Mem.lista("nombresDe").mapNotNull { x -> x.split('|').takeIf { it.size == 4 }?.let { Nombre(it[0], it[1], it[2], it[3].toIntOrNull() ?: 0) } }.sortedBy { it.nombre }; private set(v) { Mem.pon("nombresDe", v.map { "${it.nombre}|${it.ip}|${it.mac}|${it.puerto}" }.toSet()); mandar() }
    fun limpio(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").removeSuffix(".casa").replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(40).let { if (it.isEmpty()) "" else "$it.casa" }
    /** Null si se guardó, o qué falta. */
    fun poner(nombre: String, ip: String, mac: String, puerto: Int): String? { val n = limpio(nombre); if (n.isEmpty()) return "Ponle un nombre, como nube."; if (n == "modem.casa") return "Ese ya es el de tu módem."; if (!Presenta.esIp(ip)) return "Falta su dirección, como 10.0.0.20."; if (puerto !in 0..65535) return "El puerto va de 1 a 65535."; lista = lista.filter { it.nombre != n } + Nombre(n, ip, mac, puerto); return null }
    fun quitar(n: Nombre) { lista = lista.filter { it.nombre != n.nombre } }
    fun mandar() { if (!encendido) { Motor.nombres(""); return }; val g = Motor.estado.ip?.let { Ip.texto(it.puerta) }; Motor.nombres((listOfNotNull(g?.let { "modem.casa|$it|0" }) + lista.map { "${it.nombre}|${it.ip}|${it.puerto}" }).joinToString("\n")) }
    /** Al entrar a la red se busca en qué dirección quedó cada aparato. */
    fun alConectar() { mandar(); if (encendido && lista.any { it.mac.isNotEmpty() }) thread(name = "nombres") { Thread.sleep(5000); if (!enLinea()) return@thread; val v = Motor.equipos().lineSequence().filter { '|' in it }.associate { it.substringAfter('|').lowercase() to it.substringBefore('|') }; val n = lista.map { x -> v[x.mac.lowercase()]?.let { Nombre(x.nombre, it, x.mac, x.puerto) } ?: x }; Motor.enPrincipal { if (n.zip(lista).any { (a, b) -> a.ip != b.ip }) lista = n } } }
    /** Para abrirlo en el navegador. */
    fun enlace(n: Nombre) = if (n.ip == "127.0.0.1") "http://127.0.0.1:${if (n.puerto > 0) n.puerto else 80}" else "http://${n.nombre}"
}

// ------------------------------------------------------------------ 128. Páginas que abren antes
/** Recuerda a qué dirección va cada nombre. Los que usas seguido se contestan al instante y se renuevan aparte. */
object Memoria {
    var encendida get() = Mem.b("memoria", true); set(v) { Mem.pon("memoria", v); revisar() }
    fun revisar() = Motor.recordar(encendida)
    private val visitados: List<String> get() = Mem.s("memoriaDe")?.split(',')?.filter { '.' in it } ?: emptyList()
    val cuantos get() = visitados.size
    /** Los sitios con los que más se habló, para tenerlos listos la próxima vez. */
    fun aprender() { if (!encendida || !enLinea()) return; val v = Motor.mundo().lineSequence().mapNotNull { l -> l.split('|').getOrNull(5)?.takeIf { '.' in it && it.any(Char::isLetter) && !it.endsWith(".casa") } }.distinct().take(25).toList(); Mem.pon("memoriaDe", (v + visitados).distinct().take(60).joinToString(",")) }
    fun olvidar() { Mem.pon("memoriaDe", null as String?); Motor.olvidarNombres() }
    fun alConectar() { if (!encendida || visitados.isEmpty()) return; thread(name = "memoria") { Thread.sleep(3500); if (!enLinea()) return@thread; val x = Executors.newFixedThreadPool(4); visitados.take(40).forEach { h -> x.execute { if (enLinea()) runCatching { InetAddress.getByName(h) } } }; x.shutdown() } }
}

// ------------------------------------------------------------------ Que los dos cooperen
/**
 * Con los dos internet en uso, mide a cada rato cuánto tarda en contestar cada lado. Si uno hace fila, lo nuevo se va por el otro y lo
 * pesado baja el paso; cuando se despeja, vuelve a subir. Así aprende cuánto aguanta cada uno sin tener que llenarlo.
 */
object Cooperar {
    var encendido get() = Mem.b("cooperar", true); set(v) { Mem.pon("cooperar", v); revisar() }
    /** Frenar lo pesado cuando se forma fila, para que los videos no se paren. */
    var cuida get() = Mem.b("coopCuida", true); set(v) { Mem.pon("coopCuida", v); if (!v && tope > 0) { tope = 0; if (!Fila.activa) Motor.fila(0, 0) } }
    /** Guardar cuánto dio cada lado, para repartir mejor la próxima vez. */
    var aprende get() = Mem.b("coopAprende", true); set(v) = Mem.pon("coopAprende", v)
    /** 0: todo lo que dé; 1: parejo; 2: sin nada de espera. */
    var firme get() = Mem.n("coopFirme", 1); set(v) = Mem.pon("coopFirme", v)
    @Volatile private var viva: Any? = null; val corre get() = viva != null
    class Lado { @Volatile var ms: Float? = null; @Volatile var base = 0f; @Volatile var lleno = false; @Volatile var cabe = 0f; val quieto = ArrayDeque<Float>(); private var v1 = 0f; private var v2 = 0f
        /** [va]: kbps que pasan ahora. */
        fun ver(x: Float?, va: Float) {
            // Un brinco de un instante no dice cuánto cabe: cuenta lo que se sostuvo tres vueltas
            val dura = minOf(va, v1, v2); v2 = v1; v1 = va; ms = x; if (x != null) { if (va < cabe * .3f || quieto.size < 5) { quieto.addLast(x); if (quieto.size > 40) quieto.removeFirst() }; base = quieto.sorted()[quieto.size / 4] }
            val tarda = x ?: 900f; lleno = base > 0 && va > 600 && tarda > base * (when (firme) { 0 -> 2.6f; 2 -> 1.4f; else -> 1.8f }) + (when (firme) { 0 -> 110; 2 -> 22; else -> 45 })
            // Con fila formada, lo que pasa es justo lo que cabe; sin fila, cabe al menos lo que pasa
            if (lleno) cabe = if (cabe <= 0) va else cabe * .7f + va * .3f else if (dura > cabe) cabe = dura
        } }
    @Volatile var adaptador = Lado(); private set; @Volatile var telefono = Lado(); private set
    /** Lo que se le deja al adaptador para no tapar al otro, en kbps. 0: sin tope. */
    @Volatile var tope = 0; private set
    fun revisar() {
        val si = encendido && enLinea() && Suma.camino == Suma.LOS_DOS && Suma.red != null && !Tope.corriendo && !Afinador.corriendo
        if (si && viva == null) { val yo = Any(); viva = yo; adaptador = Lado(); telefono = Lado(); Suma.pesos().let { (a, b) -> adaptador.cabe = a * .6f; telefono.cabe = b * .6f }; thread(name = "cooperar") { correr(yo) } } else if (!si && viva != null) { viva = null; soltar() }
    }
    private fun soltar() { Motor.apretados(false, false); if (tope > 0) { tope = 0; if (!Fila.activa) Motor.fila(0, 0) } }
    /** Milisegundos de una pregunta chiquita por el internet del teléfono. */
    private fun porTelefono(): Float? { val n = Suma.red ?: return null; return runCatching { DatagramSocket().use { s -> if (DriverService.actual?.protect(s) != true) return null; n.bindSocket(s); s.soTimeout = 900; val q = Sondas.consulta("www.google.com", (SystemClock.elapsedRealtime().toInt() and 0x7fff)); val t = System.nanoTime(); s.send(DatagramPacket(q, q.size, InetAddress.getByName("8.8.8.8"), 53)); val r = DatagramPacket(ByteArray(1500), 1500); do s.receive(r) while (r.data[0] != q[0] || r.data[1] != q[1]); (System.nanoTime() - t) / 1e6f } }.getOrNull() }
    private fun correr(yo: Any) {
        var eco: Eco? = null; var k = 0; var mudos = 0; runCatching { Suma.compararSalidas() }
        try { while (viva === yo) {
            val a = adaptador; val t = telefono; if (eco == null) eco = runCatching { Eco("8.8.8.8") }.getOrNull(); val va = Motor.estado.bajadaPs * .008f; val vt = Suma.porSegundo * .008f
            val x = runCatching { eco?.medir(900) }.getOrNull(); if (x == null && ++mudos % 6 == 0) { eco?.close(); eco = null } else if (x != null) mudos = 0
            a.ver(x, va); t.ver(porTelefono(), vt); if (viva !== yo) break
            Motor.apretados(a.lleno, t.lleno)
            // El tope solo hace falta si hay a quién cuidar: lo del otro lado en la misma línea, o lo que pide respuesta rápida por el adaptador
            val misma = Suma.mismaSalida == true; val frena = cuida && ((a.lleno && va > 1500) || (misma && t.lleno && vt > 300 && va > 1500))
            if (!Fila.activa) { val n = if (frena) (minOf(if (tope > 0) tope.toFloat() else va, va * 1.05f) * .9f).toInt().coerceAtLeast(1500) else if (tope > 0) (tope * 1.06f).toInt() + 100 else 0; val m = if (n > maxOf(a.cabe * 1.4f, 4000f)) 0 else n; if (m != tope) { tope = m; Motor.fila(m, if (m == 0) 0 else Capacidad.sube) } }
            if (++k % 40 == 0 && aprende && a.cabe > 1500 && t.cabe > 1500) Suma.medido(a.cabe / 1000f, t.cabe / 1000f)
            Thread.sleep(if (va + vt > 800) 700 else 2000)
        } } catch (_: InterruptedException) {} finally { eco?.close(); if (viva === yo) viva = null; soltar() }
    }
    /** Juntos, cada uno da al menos tres cuartos de lo que da solo. */
    fun sostienen(solo1: Float, solo2: Float, junto1: Float, junto2: Float) = solo1 > .5f && solo2 > .5f && junto1 >= solo1 * .75f && junto2 >= solo2 * .75f
    /** Cómo va, en palabras. */
    fun dice(): String { val a = adaptador; val t = telefono; val w = if (Suma.conDatos) "tus datos" else "el Wi-Fi"; return when { Tope.corriendo -> "Midiendo cada lado solo y luego juntos."; !corre -> if (encendido) "Empieza cuando uses los dos." else "Apagado: cada lado se llena por su cuenta."; a.lleno && t.lleno -> if (Suma.mismaSalida == true) "Los dos están llenos: es la misma línea y ya da todo lo que tiene." else "Los dos van a todo lo que dan."; a.lleno -> "El adaptador va lleno: lo nuevo se va por $w."; t.lleno -> "${w.replaceFirstChar(Char::uppercase)} va lleno: lo nuevo se va por el adaptador."; tope > 0 -> "Freno un poco lo pesado para que lo demás no se trabe."; else -> "Van parejos, sin hacer fila." } }
}
