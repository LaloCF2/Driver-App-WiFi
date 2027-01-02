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
          val ancho: Int = 20, val lado: Int = 0, val carga: Int = -1, val equipos: Int = 0, val antenas: Int = 1,
          /** Lo que anuncia el router: si sabe usar 40 MHz, si algo no lo tolera y si se baja solo a 20 por los vecinos. */
          val sabe40: Boolean = false, val noTolera40: Boolean = false, val cede: Boolean = false) {
    val canal: Int get() = canalDe(frecuencia)
    val nombre: String get() = String(ssid, Charsets.UTF_8)
    val clave: String get() = ssid.joinToString("") { "%02x".format(it) }
    val banda: String get() = if (frecuencia > 3000) "5 GHz" else "2.4 GHz"
    val compatible: Boolean get() = seguridad == Seguridad.ABIERTA || seguridad == Seguridad.WPA2 || seguridad == Seguridad.WPA3

    /** De 0 a 4 */
    val barras: Int get() = when { senal >= -55 -> 4; senal >= -65 -> 3; senal >= -75 -> 2; senal >= -85 -> 1; else -> 0 }
}

fun canalDe(mhz: Int) = when { mhz == 2484 -> 14; mhz in 2400..2483 -> (mhz - 2407) / 5; mhz >= 5000 -> (mhz - 5000) / 5; else -> 0 }

/** Mismos números que `drv_state` en drv.h, más los que solo existen en la app. */
enum class Fase { APAGADO, CARGANDO, LISTO, BUSCANDO, CONECTANDO, VERIFICANDO, PIDIENDO_IP, EN_LINEA, PERDIDO, REPARTE, SIN_ADAPTADOR, CAMBIANDO_MODO, SIN_PERMISO, RECUPERANDO }

class Ip(val direccion: Int, val prefijo: Int, val puerta: Int, val dns1: Int, val dns2: Int, val mtu: Int) {
    fun igual(o: Ip?) = o != null && direccion == o.direccion && prefijo == o.prefijo && puerta == o.puerta && dns1 == o.dns1 && mtu == o.mtu

    companion object {
        /** Llega en orden de red, así que el primer byte en memoria es el primer número. */
        fun texto(v: Int) = "${v and 255}.${v shr 8 and 255}.${v shr 16 and 255}.${v ushr 24}"
    }
}

class Ip6(val direccion: java.net.InetAddress, val prefijo: Int, val dns: List<java.net.InetAddress>, val mtu: Int) { fun igual(o: Ip6?) = o != null && direccion == o.direccion && dns == o.dns && mtu == o.mtu }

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
    var ip6: Ip6? = null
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
    var alCambiarRed6: (() -> Unit)? = null
    var alApagarse: (() -> Unit)? = null

    init {
        System.loadLibrary("wifidriver")
    }

    fun escuchar(f: () -> Unit) { oyentes += f }
    fun dejar(f: () -> Unit) { oyentes -= f }
    fun avisar() { if (Looper.myLooper() == Looper.getMainLooper()) oyentes.forEach { it() } else principal.post { oyentes.forEach { it() } } }
    fun enPrincipal(f: () -> Unit) { principal.post(f) }

    fun anotar(s: String) = synchronized(registro) {
        if (com.lalocf.wifidriver.BuildConfig.DEBUG) android.util.Log.i("WifiDriver", s)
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
        estado.red = String(red, Charsets.UTF_8); Puente.adios = false; Lugares.antesDeEntrar(estado.red, contrasena.isEmpty()); Presenta.mandar(estado.red, true)
        nativeConnect(red, contrasena.toByteArray(), insistir)
    }
    /** Queda anotado quién lo pidió: si la red se suelta sin querer, el Registro lo dice. */
    fun desconectar() { anotar("desconectar, pedido por " + Throwable().stackTrace.drop(1).take(2).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }); Puente.adios = true; nativeDisconnect() }
    fun tunel(fd: Int) = nativeSetTun(fd)
    /** La dirección con la que se armó la VPN de Android: es la que ven las apps, aunque el adaptador cambie de red. */
    fun casa(ip: Int, prefijo: Int) = nativeHome(ip, prefijo)
    private external fun nativeHome(ip: Int, prefix: Int)
    /** Al apagar el adaptador se queda la VPN de Android, porque las apps siguen por Proton con el internet del teléfono. */
    fun guardarTunel(si: Boolean) = nativeKeep(si)
    private external fun nativeKeep(on: Boolean)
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
        estado.fase = f; estado.codigo = codigo; estado.detalle = detalle; Repetidor.fase(f)
        if (f == Fase.LISTO || f == Fase.APAGADO || f == Fase.REPARTE) { estado.ip = null; estado.ip6 = null; estado.internet = null; alCambiarRed?.invoke(null) }
        if (f == Fase.APAGADO) { estado.redes = emptyList(); alApagarse?.invoke() }
        avisar()
    }

    @Suppress("unused") private fun onScan(lineas: String) {
        val vistas = lineas.lineSequence().filter { it.isNotEmpty() }.mapNotNull { l ->
            val p = l.split('|')
            if (p.size < 12) return@mapNotNull null
            val ssid = p[4].chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            Red(ssid, p[2].toInt(), p[1].toInt(), Seguridad.entries.getOrElse(p[3].toInt()) { Seguridad.OTRA }, p[5].toInt(), p[0], p[6].toInt(), p[7].toInt(), p[8].toInt(), p[9].toInt(), p[10].toInt(), p.getOrNull(12) == "1", p.getOrNull(13) == "1", p.getOrNull(14) == "1")
        }.toList()
        // Un mismo nombre puede salir de varias antenas: se muestra una vez, con la mejor que se pueda usar
        val juntas = vistas.filter { it.ssid.isNotEmpty() }.groupBy { it.clave }.values.map { g ->
            val m = g.sortedWith(compareByDescending<Red> { it.compatible }.thenByDescending { it.senal }).first()
            Red(m.ssid, m.senal, m.frecuencia, m.seguridad, g.maxOf { it.generacion }, m.bssid, m.ancho, m.lado, m.carga, m.equipos, m.antenas, m.sabe40, m.noTolera40, m.cede)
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
    private external fun nativeExam(which: Int)
    private external fun nativeExamState(): String?
    private external fun nativeLink(on: Boolean)
    private external fun nativeLinkState(): String?
    /** Junta a qué velocidad va cada paquete mientras alguien lo mira. */
    @Synchronized fun mirarEnlace(quien: String, si: Boolean) { if (si) miran += quien else miran -= quien; nativeLink(miran.isNotEmpty()) }
    private val miran = HashSet<String>()
    fun enlace(): String = nativeLinkState() ?: ""
    /** [cuales]: un bit por pregunta de [Examen.TODAS]. */
    fun examinar(cuales: Int) = nativeExam(cuales)
    fun examen(): String = nativeExamState() ?: ""
    @Suppress("unused") private fun onOwner(proto: Int, ip: ByteArray, puerto: Int, otraIp: ByteArray, otroPuerto: Int) = Filtro.dueno(proto, ip, puerto, otraIp, otroPuerto)
    /** Lo pone [Suma]: saca el socket de la VPN y lo amarra al internet del teléfono. */
    @Volatile var preparaSocket: ((Int) -> Boolean)? = null
    @Suppress("unused") private fun onSocket(fd: Int): Boolean {
        // El repetidor y el respaldo escogen su internet; si no están, manda la suma
        if (Repetidor.pedido || Relevo.encendido) return RedTelefono.prepara(fd)
        return preparaSocket?.invoke(fd) ?: RedTelefono.prepara(fd)
    }
    @Suppress("unused") private fun onIp6(ip: ByteArray, prefijo: Int, dns: ByteArray, mtu: Int) {
        val n = if (prefijo == 0) null else Ip6(java.net.InetAddress.getByAddress(ip), prefijo, (0 until dns.size / 16).map { java.net.InetAddress.getByAddress(dns.copyOfRange(it * 16, it * 16 + 16)) }, mtu)
        enPrincipal { if (n?.igual(estado.ip6) != true && !(n == null && estado.ip6 == null)) { estado.ip6 = n; alCambiarRed6?.invoke(); avisar() } }
    }

    // ---- filtro ----
    fun filtro(anuncios: Boolean, dnsVisible: Boolean, sinQuic: Boolean, sinBasura: Boolean, topeKbps: Int, uid: Int) = nativeFilter(anuncios, dnsVisible, sinQuic, sinBasura, topeKbps, uid)
    /** Regresa cuántos nombres quedaron. */
    fun lista(cual: Int, b: ByteArray) = nativeList(cual, b)
    fun excepciones(si: String, no: String) = nativeExceptions(si.toByteArray(), no.toByteArray())
    fun reglas(uid: IntArray, modo: IntArray) = nativeRules(uid, modo)
    /** Corta las conexiones de una app; con -1, las descargas pesadas de todas. */
    fun cortar(uid: Int) = nativeCut(uid)
    fun gastos(): List<Gasto> { val v = nativeApps(); return (0 until v.size / 7).map { k -> val i = k * 7; Gasto(v[i].toInt(), v[i + 1], v[i + 2], v[i + 3].toInt(), v[i + 4], v[i + 5], v[i + 6].toInt()) } }
    /** Preguntas, bloqueadas, nombres en la lista y conexiones cortadas. */
    fun cuentasFiltro(): LongArray = nativeFilterStats()
    class Bloqueado(val sitio: String, val veces: Int, val hace: Long, val lista: Int)
    fun ultimosBloqueados(): List<Bloqueado> = nativeBlocked().lineSequence().mapNotNull { l -> l.split('|').takeIf { it.size == 4 }?.let { Bloqueado(it[0], it[1].toInt(), it[2].toLong(), it[3].toInt()) } }.toList()
    /** Con quién ha hablado una app desde que se encendió el adaptador. */
    class Destino(val sitio: String, val subida: Long, val bajada: Long, val hace: Long, val enLista: Boolean, val claro: Long = 0, val ip: String = "")
    fun destinos(uid: Int): List<Destino> = nativeDests(uid).lineSequence().mapNotNull { l -> l.split('|').takeIf { it.size == 7 }?.let { Destino(it[0], it[1].toLong(), it[2].toLong(), it[3].toLong(), it[4] == "1", it[5].toLong(), it[6]) } }.toList()
    /** Mientras se juega, todo lo que no sea de [uid] comparte [kbps]. 0: sin tope. */
    /** Con quién habla cada app en este rato: ip, app, bytes y nombre. */
    fun mundo(): String = nativeWorld()
    fun juego(uid: IntArray, kbps: Int) = nativeGame(uid, kbps)
    fun fila(baja: Int, sube: Int) = nativeShape(baja, sube)
    /** Qué apps usan también el internet del teléfono y cuánto pesa cada lado. */
    fun sumar(uid: IntArray, adaptador: Int, telefono: Int, soloTelefono: Boolean, todasMenos: Boolean = false) = nativeShare(uid, adaptador, telefono, (if (soloTelefono) 1 else 0) or (if (todasMenos) 2 else 0))
    /** A cuánto va cada lado, en kbps: las conexiones nuevas se van al que tenga lugar. */
    fun carga(adaptador: Int, telefono: Int) = nativeShareLoad(adaptador, telefono)
    /** Cierra descargas para que la app las abra por otro lado. 0: una amontonada en el adaptador; 1: todas las del adaptador; 2: las del teléfono. */
    fun mudar(como: Int): Int = nativeShareMove(como)
    /** Por el otro lado: bajada, subida, abiertas, atendidas y regresadas al adaptador. Al final, las que están pasando datos por el adaptador. */
    fun cuentasSuma(): LongArray = nativeShareStats()
    fun mirarRouter() = nativePeek()
    // ---- repetidor, respaldo y oído ----
    /** Crea una red propia con el adaptador. [junto]: sin soltar la red a la que está conectado, en su mismo canal. [aparte]: cada quien solo ve internet.
     *  [sale]: 0 por el adaptador y si no tiene, por el teléfono; 1 solo adaptador; 2 solo teléfono; 3 los dos. */
    fun repartir(ssid: ByteArray, clave: String, mhz: Int, ip: Int, junto: Boolean, aparte: Boolean, sale: Int) = nativeShareNet(ssid, clave.toByteArray(), mhz, ip, (if (junto) 1 else 0) or (if (aparte) 2 else 0), sale)
    /** 0 apagado, 1 solo reparte, 2 recibe y reparte, -1 el chip no pudo hacer las dos cosas. */
    fun comoReparte() = nativeShareState()
    /** [dns]: a quién le preguntan los nombres por el adaptador, en orden de red. 0: el del módem. */
    fun repartirPor(sale: Int, dns: Int) = nativeShareWay(sale, dns)
    fun topes(s: String) = nativeShareCaps(s.toByteArray())
    /** Ping parejo: cada [ms] sin tráfico va un paquete chiquito. 0: no. */
    fun latido(ms: Int) = nativeBeat(ms)
    /** A quién del repetidor se atiende primero y cuánto se reparten los demás mientras. Vacío: a nadie. */
    fun primero(mac: String, kbps: Int) = nativeSharePriority(if (mac.length != 17) null else mac.split(':').map { it.toInt(16).toByte() }.toByteArray(), kbps)
    /** Si ahora mismo los demás están cediendo. */
    fun ceden() = nativeShareYields()
    private external fun nativeSharePriority(mac: ByteArray?, kbps: Int)
    private external fun nativeShareYields(): Boolean
    fun dejarDeRepartir() = nativeShareEnd()
    fun sacar(mac: String) = nativeShareKick(mac.split(':').map { it.toInt(16).toByte() }.toByteArray())
    fun vetados(macs: String) = nativeShareBlock(macs.toByteArray())
    /** mac|ip|señal|adentro|bajada|subida|segundos|ms quieto|nombre en hex|gastado del tope|1 si se lo acabó */
    fun visitas(): String = nativeShareList()
    fun dnsDelTelefono(ip: Int) = nativeDns(ip)
    fun respaldar(si: Boolean) = nativeBackup(si)
    /** 0 no, 1 abre el filtro, 2 además pone la interfaz de escucha. */
    fun oir(nivel: Int) = nativeHear(nivel)
    /** mac|señal|ms|cuántas */
    fun oidos(): String = nativeHeard()
    private external fun nativeShareNet(ssid: ByteArray, pass: ByteArray, freq: Int, ip: Int, mode: Int, way: Int)
    private external fun nativeShareState(): Int
    private external fun nativeShareWay(way: Int, dns: Int)
    private external fun nativeShareCaps(b: ByteArray)
    private external fun nativeBeat(ms: Int)
    private external fun nativeShareEnd()
    private external fun nativeShareKick(mac: ByteArray)
    private external fun nativeShareBlock(b: ByteArray)
    private external fun nativeShareList(): String
    private external fun nativeDns(ip: Int)
    private external fun nativeBackup(on: Boolean)
    private external fun nativeHear(level: Int)
    private external fun nativeHeard(): String
    /** Con qué MAC, qué IP y qué nombre se entra a la red. Vale desde la siguiente vez que entre. */
    fun presentar(mac: ByteArray, id: ByteArray, nombre: ByteArray, fija: IntArray) = nativeNet(mac, id, nombre, fija)
    private external fun nativeNet(mac: ByteArray, id: ByteArray, name: ByteArray, fixed: IntArray)
    /** La VPN de la persona, adentro de la nuestra. [llaves] null: se quita. */
    /** Hay varias: 0 es la de todos, de 1 a 3 las de apps escogidas y 4 la de medir. */
    fun vpn(cual: Int, llaves: ByteArray?, v: IntArray?, estricta: Boolean) = nativeVpn(cual, llaves ?: ByteArray(0), v ?: IntArray(5), estricta)
    fun vpnEstado(cual: Int = 0): LongArray = nativeVpnState(cual)
    /** Lo cifrado sale por el adaptador (0) o por el internet del teléfono (1), sin que nada se corte. Falso: no se pudo. */
    fun vpnCamino(via: Int) = nativeVpnPath(via) == 0
    fun vpnPuerta(afuera: Int, udp: Int, tcp: Int) = nativeVpnDoor(afuera, udp, tcp)
    /** Direcciones que no pueden entrar por la puerta. */
    fun vpnFuera(ips: IntArray) = nativeVpnBlock(ips)
    /** Primera línea: cuántas veces tocaron los de afuera. Luego ip|protocolo|puerto|desde hace|quieto|entró|salió. */
    fun vpnVisitas(): String = nativeVpnVisits()
    /** Lo mismo por los dos lados. 0 no, 1 juegos y llamadas, 2 todo. */
    fun vpnDoble(modo: Int) = nativeVpnTwice(modo) == 0
    /** Bytes por el teléfono, llegaron por el adaptador, por el teléfono, cuántos se mandaron doble, modo. */
    fun vpnCuentas(): LongArray = nativeVpnCounts()
    /** Un ping por ese túnel, o directo con -1. Milisegundos o null. Fuera del hilo principal. */
    fun vpnEco(cual: Int, ip: Int, espera: Int = 900): Float? { val k = synchronized(this) { turnoEco = (turnoEco + 1) and 31; turnoEco }; if (!nativeVpnEcho(cual, ip, k)) return null; var n = 0; while (n++ < espera / 5) { Thread.sleep(5); val m = nativeVpnEchoMs(k); if (m >= 0) return m / 10f }; return null }
    private var turnoEco = 0
    private external fun nativeVpnBlock(ips: IntArray)
    private external fun nativeVpnVisits(): String
    private external fun nativeVpnTwice(how: Int): Int
    private external fun nativeVpnCounts(): LongArray
    private external fun nativeVpnEcho(which: Int, ip: Int, k: Int): Boolean
    private external fun nativeVpnEchoMs(k: Int): Int
    fun vpnVisitantes() = nativeVpnGuests()
    /** Los aparatos del repetidor: 0 sin VPN, 1 por la VPN, 2 solo por la VPN. */
    fun repartirVpn(como: Int) = nativeShareVpn(como)
    @Volatile var preparaVpn: ((Int) -> Boolean)? = null
    @Suppress("unused") private fun onSocketVpn(fd: Int): Boolean = preparaVpn?.invoke(fd) ?: false
    private external fun nativeVpn(which: Int, keys: ByteArray, v: IntArray, strict: Boolean)
    private external fun nativeVpnState(which: Int): LongArray
    private external fun nativeVpnPath(via: Int): Int
    /** Pregunta por el adaptador, por fuera de la VPN, si ya hay internet. Milisegundos desde que contestó, o -1. */
    fun vpnAire(): Int = nativeVpnAir()
    private external fun nativeVpnAir(): Int
    private external fun nativeVpnDoor(out: Int, udp: Int, tcp: Int)
    private external fun nativeVpnGuests(): Int
    private external fun nativeShareVpn(how: Int)
    /** Por cuál VPN sale cada app; -1, sin ninguna. */
    fun rutas(uid: IntArray, cual: IntArray) = nativeRoutes(uid, cual)
    private external fun nativeRoutes(uid: IntArray, which: IntArray)
    /** Mal internet a propósito: retraso, brinco, pérdida por mil, bajada y subida en kbps, cada cuántos segundos se corta y cuánto dura. */
    fun malo(uid: IntArray, v: IntArray) = nativeBad(uid, v)
    fun cuentasMalo(): LongArray = nativeBadStats()
    private external fun nativeBad(uid: IntArray, v: IntArray)
    private external fun nativeBadStats(): LongArray
    /** Guarda los paquetes de una app (-1, todas) en ese archivo. Con fd -1 se cierra. */
    fun capturar(fd: Int, uid: Int, tope: Long) = nativeCapture(fd, uid, tope)
    fun cuentasCaptura(): LongArray = nativeCaptureStats()
    private external fun nativeCapture(fd: Int, uid: Int, max: Long)
    private external fun nativeCaptureStats(): LongArray
    fun nombres(s: String) = nativeNames(s.toByteArray())
    private external fun nativeNames(b: ByteArray)
    fun recordar(si: Boolean) = nativeRemember(si)
    fun olvidarNombres() = nativeForget()
    fun cuentasNombres(): LongArray = nativeRememberStats()
    private external fun nativeRemember(on: Boolean)
    private external fun nativeForget()
    private external fun nativeRememberStats(): LongArray
    /** La señal de cada paquete de los últimos [ms]: pares de hace cuánto y dBm. */
    fun senales(ms: Int): IntArray = nativeSignals(ms)
    private external fun nativeSignals(ago: Int): IntArray
    /** Cuál de los dos internet tiene la fila llena. */
    fun apretados(adaptador: Boolean, telefono: Boolean) = nativeTight(adaptador, telefono)
    private external fun nativeTight(adapter: Boolean, phone: Boolean)
    /** Apps a las que no se les bloquea nada. */
    fun libres(uid: IntArray) = nativeFree(uid)
    private external fun nativeFree(uid: IntArray)
    fun reentrar() = nativeRejoin()
    fun enfriar(db: Int) = nativeCool(db)
    /** Las conexiones de las apps se atienden aquí y salen con una ventana grande. Solo hace falta si el adaptador es el único internet. */
    @Volatile var acelerado = false; private set
    fun acelerar(si: Boolean) { if (si != acelerado) { acelerado = si; nativeFast(si); anotar(if (si) "acelerador de conexiones: encendido" else "acelerador de conexiones: apagado") } }
    private external fun nativeFast(on: Boolean)
    /** Con cuántos bytes de ventana empieza una conexión ahora mismo. Se mide, no se supone. */
    fun ventana() = nativeWindow()
    private external fun nativeWindow(): Int
    /** Sin adaptador: las apps con freno pasan por el descriptor [fd]. -1 lo termina. */
    fun telefono(fd: Int) = nativePhone(fd)
    /** [solo]: nada más si va por la VPN. Falso: no se atendió. */
    fun telefonoSale(p: ByteArray, n: Int, solo: Boolean = false) = nativePhoneOut(p, n, solo)
    private external fun nativePhone(fd: Int)
    private external fun nativePhoneOut(p: ByteArray, n: Int, only: Boolean): Boolean
    fun revisarPaquete(p: ByteArray, n: Int): ByteArray? = nativeCheck(p, n)
    fun respuestaDns(pregunta: ByteArray, n: Int, d: ByteArray, dn: Int): ByteArray? = nativeAnswer(pregunta, n, d, dn)
    private external fun nativeDests(uid: Int): String
    private external fun nativeWorld(): String
    private external fun nativeGame(uid: IntArray, kbps: Int)
    private external fun nativeShape(down: Int, up: Int)
    private external fun nativeShare(uid: IntArray, adapter: Int, phone: Int, how: Int)
    private external fun nativeShareLoad(adapter: Int, phone: Int)
    private external fun nativeShareMove(how: Int): Int
    private external fun nativeShareStats(): LongArray
    private external fun nativePeek()
    private external fun nativeRejoin()
    private external fun nativeCool(db: Int)
    private external fun nativeCheck(p: ByteArray, n: Int): ByteArray?
    private external fun nativeAnswer(q: ByteArray, qn: Int, d: ByteArray, dn: Int): ByteArray?
    private external fun nativeFilter(ads: Boolean, plainDns: Boolean, noQuic: Boolean, noJunk: Boolean, slowKbps: Int, uid: Int)
    private external fun nativeList(which: Int, b: ByteArray): Int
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
