package com.lalocf.wifidriver.motor

import android.content.res.AssetManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

enum class Seguridad { ABIERTA, WPA2, WPA3, OTRA, EMPRESA }

/** [lado]: 1, el canal extra queda arriba; 3, abajo. [carga]: porcentaje del canal en uso, -1 si el router no lo dice. */
class Red(val ssid: ByteArray, val senal: Int, val frecuencia: Int, val seguridad: Seguridad, val generacion: Int = 0, val bssid: String = "",
          val ancho: Int = 20, val lado: Int = 0, val carga: Int = -1, val equipos: Int = 0, val antenas: Int = 1) {
    val canal: Int get() = canalDe(frecuencia)
    val nombre: String get() = String(ssid, Charsets.UTF_8)
    val clave: String get() = ssid.joinToString("") { "%02x".format(it) }
    val banda: String get() = if (frecuencia > 3000) "5 GHz" else "2.4 GHz"
    val compatible: Boolean get() = seguridad == Seguridad.ABIERTA || seguridad == Seguridad.WPA2

    /** De 0 a 4 */
    val barras: Int get() = when { senal >= -55 -> 4; senal >= -65 -> 3; senal >= -75 -> 2; senal >= -85 -> 1; else -> 0 }
}

fun canalDe(mhz: Int) = when { mhz == 2484 -> 14; mhz in 2400..2483 -> (mhz - 2407) / 5; mhz >= 5000 -> (mhz - 5000) / 5; else -> 0 }

/** Mismos números que `drv_state` en drv.h, más los que solo existen en la app. */
enum class Fase { APAGADO, CARGANDO, LISTO, BUSCANDO, CONECTANDO, VERIFICANDO, PIDIENDO_IP, EN_LINEA, PERDIDO, SIN_ADAPTADOR, CAMBIANDO_MODO, SIN_PERMISO, RECUPERANDO }

class Ip(val direccion: Int, val prefijo: Int, val puerta: Int, val dns1: Int, val dns2: Int, val mtu: Int) {
    fun igual(o: Ip?) = o != null && direccion == o.direccion && prefijo == o.prefijo && puerta == o.puerta && dns1 == o.dns1 && mtu == o.mtu

    companion object {
        /** Llega en orden de red, así que el primer byte en memoria es el primer número. */
        fun texto(v: Int) = "${v and 255}.${v shr 8 and 255}.${v shr 16 and 255}.${v ushr 24}"
    }
}

/** Todo lo que la pantalla necesita saber. Se lee y se cambia solo en el hilo principal. */
class Estado {
    var fase = Fase.SIN_ADAPTADOR
    var codigo = 0
    var detalle = ""
    var paso = 0
    var pasos = 10
    var queHace = ""
    var redes: List<Red> = emptyList()
    /** Todas las antenas que se escuchan, sin juntar las del mismo nombre. */
    var antenas: List<Red> = emptyList()
    var bajadaPs = 0L
    var subidaPs = 0L
    var red: String = ""
    var ip: Ip? = null
    var bajada = 0L
    var subida = 0L
    var senal = 0
    var frecuencia = 0
    var internet: String? = null
    var generacion = 0
    var ancho = 0
    var mbps = 0
    val enlace get() = if (generacion == 0) "" else "WiFi $generacion, $ancho MHz, $mbps Mbps"
}

object Motor {
    val estado = Estado()
    val trabajo = Executors.newSingleThreadExecutor { Thread(it, "motor").apply { isDaemon = true } }
    private val principal = Handler(Looper.getMainLooper())
    private val oyentes = CopyOnWriteArraySet<() -> Unit>()
    private val registro = ArrayDeque<String>()
    private val hora = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    @Volatile var encendido = false
        private set

    /** Lo pone el servicio para levantar y bajar la VPN. */
    var alCambiarRed: ((Ip?) -> Unit)? = null
    var alApagarse: (() -> Unit)? = null

    init {
        System.loadLibrary("wifidriver")
    }

    fun escuchar(f: () -> Unit) { oyentes += f }
    fun dejar(f: () -> Unit) { oyentes -= f }
    fun avisar() { if (Looper.myLooper() == Looper.getMainLooper()) oyentes.forEach { it() } else principal.post { oyentes.forEach { it() } } }
    fun enPrincipal(f: () -> Unit) { principal.post(f) }

    fun anotar(s: String) = synchronized(registro) {
        if (com.lalocf.wifidriver.BuildConfig.DEBUG && s.startsWith("copia")) android.util.Log.i("WifiDriver", s)
        registro.addLast("${hora.format(Date())}  $s")
        while (registro.size > 1500) registro.removeFirst()
    }

    fun registro(): String = synchronized(registro) { registro.joinToString("\n") }

    fun cabecera(version: String) =
        "WiFi Driver $version\n${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.DISPLAY})\nKernel ${System.getProperty("os.version")}, ${Build.SUPPORTED_ABIS.firstOrNull()}\n"

    fun fase(f: Fase, codigo: Int = 0, detalle: String = "") = enPrincipal {
        estado.fase = f; estado.codigo = codigo; estado.detalle = detalle; avisar()
    }

    /** Se llama desde [trabajo]. El descriptor tiene que seguir abierto hasta [apagar]. */
    fun encender(fd: Int, e: Extremos, dw: Boolean, archivos: AssetManager): Boolean {
        Ajustes.aplicar(); Ajustes.firmaPuesta = Ajustes.firma()
        val r = nativeStart(fd, e.entradaDatos, e.entradaOrdenes, e.salidaDatos, e.salidaOrdenes, dw, archivos)
        encendido = r == 0
        if (r != 0) anotar("no arrancó: $r")
        return r == 0
    }

    /** Solo compilaciones de prueba. */
    fun encenderSimulador(puerto: Int, archivos: AssetManager) {
        Ajustes.aplicar(); Ajustes.firmaPuesta = Ajustes.firma()
        encendido = nativeStart(puerto, -1, -1, -1, -1, false, archivos) == 0
        anotar("simulador en el puerto $puerto: $encendido")
    }

    /** Se llama desde [trabajo]. */
    fun apagar(reiniciarChip: Boolean) {
        if (!encendido) return
        nativeStop(reiniciarChip)
        encendido = false
    }

    fun buscar() = nativeScan()

    /** Con qué se está conectando, para guardarlo solo si funciona. */
    var intento: Pair<String, String>? = null
        private set

    /** [insistir]: ya se había conectado antes, así que no se rinde hasta que la persona lo cancele. */
    fun conectar(red: ByteArray, contrasena: String, insistir: Boolean = false) {
        intento = red.joinToString("") { "%02x".format(it) } to contrasena
        estado.red = String(red, Charsets.UTF_8)
        nativeConnect(red, contrasena.toByteArray(), insistir)
    }
    fun desconectar() = nativeDisconnect()
    fun tunel(fd: Int) = nativeSetTun(fd)
    fun opciones(v: IntArray, fijo: ByteArray) = nativeOptions(v, fijo)
    /** Mientras alguien mira los datos, el chip se consulta cada 2 segundos. */
    fun mirar(si: Boolean) = nativeWatch(si)
    fun informacion(): Map<String, String> = nativeInfo().lineSequence().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    /** Tarda unos segundos: fuera del hilo principal. */
    fun equipos(): String = nativeHosts() ?: ""

    fun medir() {
        if (!encendido) return
        val v = nativeStats()
        estado.bajada = v[0]; estado.subida = v[1]; estado.senal = v[2].toInt(); estado.frecuencia = v[3].toInt()
        estado.generacion = v[4].toInt(); estado.ancho = v[5].toInt(); estado.mbps = v[6].toInt()
    }

    // ---- avisos del driver: llegan en hilos de C ----
    @Suppress("unused") private fun onLog(nivel: Int, s: String) = anotar(if (nivel == 1) "ERROR $s" else s)

    @Suppress("unused") private fun onProgress(paso: Int, total: Int, que: String) = enPrincipal {
        estado.paso = paso; estado.pasos = total; estado.queHace = que; avisar()
    }

    @Suppress("unused") private fun onState(st: Int, codigo: Int, detalle: String) = enPrincipal {
        val f = Fase.entries.getOrElse(st) { Fase.APAGADO }
        estado.fase = f; estado.codigo = codigo; estado.detalle = detalle
        if (f == Fase.LISTO || f == Fase.APAGADO) { estado.ip = null; estado.internet = null; alCambiarRed?.invoke(null) }
        if (f == Fase.APAGADO) { estado.redes = emptyList(); alApagarse?.invoke() }
        avisar()
    }

    @Suppress("unused") private fun onScan(lineas: String) {
        val vistas = lineas.lineSequence().filter { it.isNotEmpty() }.mapNotNull { l ->
            val p = l.split('|')
            if (p.size < 12) return@mapNotNull null
            val ssid = p[4].chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            Red(ssid, p[2].toInt(), p[1].toInt(), Seguridad.entries.getOrElse(p[3].toInt()) { Seguridad.OTRA }, p[5].toInt(), p[0], p[6].toInt(), p[7].toInt(), p[8].toInt(), p[9].toInt(), p[10].toInt())
        }.toList()
        // Un mismo nombre puede salir de varias antenas: se muestra una vez, con la mejor que se pueda usar
        val juntas = vistas.filter { it.ssid.isNotEmpty() }.groupBy { it.clave }.values.map { g ->
            val m = g.sortedWith(compareByDescending<Red> { it.compatible }.thenByDescending { it.senal }).first()
            Red(m.ssid, m.senal, m.frecuencia, m.seguridad, g.maxOf { it.generacion }, m.bssid, m.ancho, m.lado, m.carga, m.equipos, m.antenas)
        }.sortedWith(compareByDescending<Red> { it.compatible }.thenByDescending { it.senal })
        enPrincipal { estado.redes = juntas; estado.antenas = vistas.sortedByDescending { it.senal }; avisar() }
    }

    @Suppress("unused") private fun onIp(ip: Int, prefijo: Int, puerta: Int, dns1: Int, dns2: Int, mtu: Int) {
        val nueva = Ip(ip, prefijo, puerta, dns1, dns2, mtu)
        enPrincipal { estado.ip = nueva; alCambiarRed?.invoke(nueva); avisar() }
    }

    private external fun nativeStart(fd: Int, inData: Int, inMsg: Int, outData: Int, outMsg: Int, dw: Boolean, assets: AssetManager): Int
    private external fun nativeStop(reboot: Boolean)
    private external fun nativeSetTun(fd: Int)
    private external fun nativeScan()
    private external fun nativeDisconnect()
    private external fun nativeConnect(ssid: ByteArray, pass: ByteArray, insist: Boolean)
    private external fun nativeStats(): LongArray
    private external fun nativeOptions(v: IntArray, bssid: ByteArray)
    private external fun nativeWatch(on: Boolean)
    private external fun nativeInfo(): String
    private external fun nativeHosts(): String?
    @Suppress("unused") private fun onOwner(proto: Int, ip: Int, puerto: Int, otraIp: Int, otroPuerto: Int) = Filtro.dueno(proto, ip, puerto, otraIp, otroPuerto)

    // ---- filtro ----
    fun filtro(anuncios: Boolean, dnsVisible: Boolean, sinQuic: Boolean, topeKbps: Int, uid: Int) = nativeFilter(anuncios, dnsVisible, sinQuic, topeKbps, uid)
    /** Regresa cuántos nombres quedaron. */
    fun lista(b: ByteArray) = nativeList(b)
    fun excepciones(si: String, no: String) = nativeExceptions(si.toByteArray(), no.toByteArray())
    fun reglas(uid: IntArray, modo: IntArray) = nativeRules(uid, modo)
    /** Corta las conexiones de una app; con -1, las descargas pesadas de todas. */
    fun cortar(uid: Int) = nativeCut(uid)
    fun gastos(): List<Gasto> { val v = nativeApps(); return (0 until v.size / 6).map { k -> val i = k * 6; Gasto(v[i].toInt(), v[i + 1], v[i + 2], v[i + 3].toInt(), v[i + 4], v[i + 5]) } }
    /** Preguntas, bloqueadas, nombres en la lista y conexiones cortadas. */
    fun cuentasFiltro(): LongArray = nativeFilterStats()
    fun ultimosBloqueados(): List<Triple<String, Int, Long>> = nativeBlocked().lineSequence().mapNotNull { l -> l.split('|').takeIf { it.size == 3 }?.let { Triple(it[0], it[1].toInt(), it[2].toLong()) } }.toList()
    private external fun nativeFilter(ads: Boolean, plainDns: Boolean, noQuic: Boolean, slowKbps: Int, uid: Int)
    private external fun nativeList(b: ByteArray): Int
    private external fun nativeExceptions(ok: ByteArray, bad: ByteArray)
    private external fun nativeRules(uid: IntArray, mode: IntArray)
    private external fun nativeCut(uid: Int): Int
    private external fun nativeApps(): LongArray
    private external fun nativeFilterStats(): LongArray
    private external fun nativeBlocked(): String

    private external fun nativeReboot(fd: Int, inData: Int, inMsg: Int, outData: Int, outMsg: Int): Int
    private external fun nativeResetUsb(fd: Int): Int
    private external fun nativeClearHalt(fd: Int, ep: Int): Int

    /** Se llaman desde [trabajo], con el motor apagado. */
    fun reiniciarChip(fd: Int, e: Extremos) = nativeReboot(fd, e.entradaDatos, e.entradaOrdenes, e.salidaDatos, e.salidaOrdenes)
    fun reiniciarPuerto(fd: Int) = nativeResetUsb(fd)
    fun limpiarExtremo(fd: Int, ep: Int) = nativeClearHalt(fd, ep)

    /** Cuándo se apagó a propósito: el chip se reinicia y vuelve a aparecer solo, y eso no es que lo hayan conectado. */
    @Volatile var apagadoEn = -60_000L
    fun recienApagado() = SystemClock.elapsedRealtime() - apagadoEn < 9_000
}
