package com.lalocf.wifidriver.motor

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.concurrent.thread

/** El internet propio del teléfono, para el repetidor y para el respaldo: su Wi-Fi si tiene y, si se permite, sus datos. */
object RedTelefono {
    private var cm: ConnectivityManager? = null; private val oyentes = ArrayList<ConnectivityManager.NetworkCallback>()
    @Volatile private var wifi: Network? = null; @Volatile private var datos: Network? = null; private val piden = HashSet<String>(); private var como = ""
    val red: Network? get() = wifi ?: datos
    val conDatos get() = wifi == null && datos != null
    val alCambiar = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    /** [quien] lo necesita hasta que llame a [soltar]. */
    fun pedir(c: Context, quien: String, conDatos: Boolean, soloDatos: Boolean = false) {
        piden += quien; val k = "$conDatos $soloDatos"; if (oyentes.isNotEmpty() && k == como) return
        cerrar(); como = k; val m = c.applicationContext.getSystemService(ConnectivityManager::class.java); cm = m
        if (!soloDatos) oir(m, { wifi = it }, { wifi }, NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET)
        if (conDatos || soloDatos) oir(m, { datos = it }, { datos }, NetworkCapabilities.TRANSPORT_CELLULAR)
    }
    private fun oir(m: ConnectivityManager, pon: (Network?) -> Unit, es: () -> Network?, vararg t: Int) {
        val o = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { pon(n); avisa() }
            override fun onLost(n: Network) { if (es() == n) { pon(null); avisa() } }
            override fun onLinkPropertiesChanged(n: Network, l: android.net.LinkProperties) = avisa()
        }
        val r = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).apply { t.forEach { addTransportType(it) } }.build()
        runCatching { m.requestNetwork(r, o); oyentes += o }.onFailure { Motor.anotar("internet del teléfono: $it") }
    }
    private fun avisa() { Motor.dnsDelTelefono(dns()); Motor.enPrincipal { alCambiar.forEach { it() }; Motor.avisar() } }
    private fun cerrar() { oyentes.forEach { o -> runCatching { cm?.unregisterNetworkCallback(o) } }; oyentes.clear(); wifi = null; datos = null }
    fun soltar(quien: String) { piden -= quien; if (piden.isEmpty()) cerrar() }

    /** El DNS que escogió la persona o el de esa red, en orden de red. */
    fun dns(): Int {
        val a = Ajustes.dnsElegidos().firstOrNull()?.let { runCatching { InetAddress.getByName(it) }.getOrNull() } ?: red?.let { cm?.getLinkProperties(it)?.dnsServers?.firstOrNull { d -> d is Inet4Address } } ?: return numero(1, 1, 1, 1)
        val b = a.address; return numero(b[0].toInt(), b[1].toInt(), b[2].toInt(), b[3].toInt())
    }
    fun numero(a: Int, b: Int, c: Int, d: Int) = (a and 255) or (b and 255 shl 8) or (c and 255 shl 16) or (d and 255 shl 24)
    /** Saca el socket de la VPN, si hay, y lo amarra a esa red. */
    fun prepara(fd: Int): Boolean {
        val n = red ?: return false; runCatching { DriverService.actual?.protect(fd) }; runCatching { FiltroService.actual?.protect(fd) }
        return runCatching { ParcelFileDescriptor.fromFd(fd).use { n.bindSocket(it.fileDescriptor) } }.onFailure { Motor.anotar("internet del teléfono: $it") }.isSuccess
    }
}

/** El adaptador crea su propia red y reparte ahí el internet del teléfono: agranda la señal o la lleva a otro cuarto. */
object Repetidor {
    class Visita(val mac: String, val ip: String, val senal: Int, val dentro: Boolean, val baja: Long, val sube: Long, val segundos: Long, val quieto: Long, val nombre: String)
    private lateinit var app: Context; private val mano = Handler(Looper.getMainLooper())
    @Volatile var pedido = false; private set
    private var arranco = false; private var despierto: PowerManager.WakeLock? = null; private var desde = 0L
    @Volatile var visitas: List<Visita> = emptyList(); private set
    /** Bytes por segundo de todos juntos. */
    var bajaPs = 0L; private set; var subePs = 0L; private set; private var antes = 0L to 0L; private var t0 = 0L
    val encendido get() = Motor.estado.fase == Fase.REPARTE
    val prendidoMs get() = if (encendido) SystemClock.elapsedRealtime() - desde else 0

    fun iniciar(c: Context) { if (!::app.isInitialized) app = c.applicationContext }
    var nombre: String get() = Mem.s("repNombre") ?: "Red de Lalo"; set(v) = Mem.pon("repNombre", v)
    fun clave(): String = Guardado(app).secreto("repetidor") ?: nueva().also { ponerClave(it) }
    fun ponerClave(s: String) = Guardado(app).secreto("repetidor", s)
    /** Sin letras que se confundan al leerlas. */
    fun nueva(): String { val l = "abcdefghjkmnpqrstuvwxyz23456789"; val r = java.security.SecureRandom(); return (1..10).map { l[r.nextInt(l.length)] }.joinToString("") }
    var conDatos get() = Mem.b("repDatos", false); set(v) { Mem.pon("repDatos", v); if (pedido) RedTelefono.pedir(app, "repetidor", v) }
    /** 0: el menos lleno. */
    var canal get() = Mem.n("repCanal", 0); set(v) = Mem.pon("repCanal", v)
    var vetados: Set<String> get() = Mem.lista("repVetados"); set(v) { Mem.pon("repVetados", v); Motor.vetados(v.joinToString("\n")) }

    /** Entre 1, 6 y 11, el que menos estorben los vecinos: cuenta más el que se oye fuerte. */
    fun mejorCanal(): Int {
        val v = Motor.estado.antenas.filter { it.frecuencia < 3000 }; if (v.isEmpty()) return 6
        return listOf(1, 6, 11).minBy { c -> v.sumOf { r -> val d = kotlin.math.abs(r.canal - c); if (d > 4) 0.0 else (5 - d) / 5.0 * Math.pow(10.0, (r.senal + 95).coerceAtLeast(0) / 20.0) } }
    }
    fun canalEnUso() = if (canal > 0) canal else mejorCanal()

    /** En el hilo principal. */
    fun encender(): String? {
        val f = Motor.estado.fase; if (!Motor.encendido || f == Fase.CARGANDO || f == Fase.RECUPERANDO) return "Conecta el adaptador y espera a que esté listo."
        if (pedido) return null
        pedido = true; arranco = false; RedTelefono.pedir(app, "repetidor", conDatos); Motor.vetados(vetados.joinToString("\n")); Relevo.apagar()
        val n = nombre.toByteArray(); val k = clave(); val mhz = 2407 + 5 * canalEnUso(); Motor.trabajo.execute { Motor.repartir(n, k, mhz, RedTelefono.numero(10, 41, 7, 1)) }
        mano.postDelayed({ if (pedido && !arranco) fin() }, 15_000); return null
    }
    fun apagar() { if (pedido) Motor.desconectar() }
    fun sacar(mac: String, vetar: Boolean) { if (vetar) vetados = vetados + mac; Motor.sacar(mac) }

    /** Lo llama [Motor] en cada cambio de fase. */
    fun fase(f: Fase) {
        if (!pedido) return
        when (f) {
            Fase.CONECTANDO -> arranco = true
            Fase.REPARTE -> { arranco = true; desde = SystemClock.elapsedRealtime(); antes = 0L to 0L; t0 = 0; Diario.anotar(Diario.AVISO, "El adaptador empezó a repartir internet en «$nombre».")
                despierto = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifidriver:repetidor").apply { setReferenceCounted(false); acquire() }; mano.removeCallbacks(late); mano.post(late) }
            else -> if (arranco) fin()
        }
    }
    private fun fin() { pedido = false; arranco = false; mano.removeCallbacks(late); despierto?.let { if (it.isHeld) it.release() }; despierto = null; visitas = emptyList(); bajaPs = 0; subePs = 0; Motor.trabajo.execute { Motor.dejarDeRepartir() }; RedTelefono.soltar("repetidor") }
    private val late = object : Runnable {
        override fun run() {
            if (!encendido) return
            val v = Motor.visitas().lineSequence().mapNotNull { l -> l.split('|').takeIf { it.size >= 9 }?.let { p -> Visita(p[0], p[1], p[2].toInt(), p[3] == "1", p[4].toLong(), p[5].toLong(), p[6].toLong(), p[7].toLong(), runCatching { String(p[8].chunked(2).map { it.toInt(16).toByte() }.toByteArray(), Charsets.UTF_8) }.getOrDefault("")) } }.toList()
            val t = SystemClock.elapsedRealtime(); val b = v.sumOf { it.baja }; val s = v.sumOf { it.sube }; if (t0 > 0 && b >= antes.first && s >= antes.second) { bajaPs = (b - antes.first) * 1000 / (t - t0); subePs = (s - antes.second) * 1000 / (t - t0) }; antes = b to s; t0 = t
            visitas = v; val vistos = Mem.lista("repVistos"); val nuevos = v.filter { it.dentro && it.segundos > 3 && it.mac !in vistos }
            if (nuevos.isNotEmpty()) { Mem.pon("repVistos", vistos + nuevos.map { it.mac }); nuevos.forEach { DriverService.actual?.avisar("${it.nombre.ifEmpty { "Un aparato" }} entró a tu red «$nombre»", "Si no lo conoces, ábrelo y sácalo.") } }
            Motor.avisar(); mano.postDelayed(this, 1000)
        }
    }
}

/**
 * Si el adaptador sigue conectado pero su red se quedó sin internet, lo de afuera sale por el teléfono y regresa solo
 * cuando vuelve. Si el adaptador se desconecta no hace falta: Android ya sigue con lo suyo.
 */
object Relevo {
    var activo get() = Mem.b("relevo", true); set(v) { Mem.pon("relevo", v); if (!v && !aMano) apagar() }
    /** Permite gastar los datos del teléfono. */
    var datos get() = Mem.b("relevoDatos", false); set(v) { Mem.pon("relevoDatos", v); if (encendido) apagar() }
    /** La persona escogió salir por los datos móviles aunque el adaptador tenga internet. */
    var aMano get() = Mem.b("fuenteDatos", false); set(v) { Mem.pon("fuenteDatos", v); if (v) encender(true) else if (encendido) apagar() }
    @Volatile var encendido = false; private set
    private var fallas = 0; private var buenas = 0; @Volatile private var ocupado = false; private val mano = Handler(Looper.getMainLooper())
    private const val EXENTA = "149.112.112.11"      // la misma que SUMA_EXENTA: siempre va por el adaptador

    /** Con el adaptador en línea, cada diez segundos. Si algo está bajando no hay nada que preguntar. */
    fun revisar(quieto: Boolean) {
        if (Motor.estado.fase != Fase.EN_LINEA || Afinador.corriendo) return
        if (aMano) { if (!encendido) encender(true); return }
        if (!activo || ocupado || (!encendido && !quieto)) return
        ocupado = true; thread(name = "relevo") {
            val ok = porElAdaptador() || (!encendido && porElAdaptador()); ocupado = false
            Motor.enPrincipal { if (ok) { fallas = 0; if (encendido && ++buenas >= 2) { apagar(); Diario.anotar(Diario.ARREGLO, "Regresó el internet del adaptador y volví a él."); DriverService.actual?.avisar("Regresó tu internet", "Ya estás otra vez con el adaptador.") } } else { buenas = 0; if (!encendido && ++fallas >= 2) encender(false) } }
        }
    }
    /** Una pregunta de nombres que el relevo nunca toca. */
    private fun porElAdaptador() = runCatching { DatagramSocket().use { s ->
        val q = byteArrayOf(7, 7, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 3, 'd'.code.toByte(), 'n'.code.toByte(), 's'.code.toByte(), 5) + "quad9".toByteArray() + byteArrayOf(3) + "net".toByteArray() + byteArrayOf(0, 0, 1, 0, 1)
        s.soTimeout = 2500; s.send(DatagramPacket(q, q.size, InetAddress.getByName(EXENTA), 53)); val r = DatagramPacket(ByteArray(600), 600); s.receive(r); r.length > 11
    } }.getOrDefault(false)
    private fun encender(solo: Boolean) {
        val s = DriverService.actual ?: return; if (encendido || Repetidor.pedido) return
        RedTelefono.pedir(s, "relevo", datos || solo, solo); mano.removeCallbacks(espera); intentos = 0; mano.post(espera)
    }
    private var intentos = 0
    private val espera = object : Runnable { override fun run() {
        if (Motor.estado.fase != Fase.EN_LINEA) { RedTelefono.soltar("relevo"); return }
        if (RedTelefono.red == null) { if (++intentos < 20) mano.postDelayed(this, 500) else { RedTelefono.soltar("relevo"); fallas = 0; if (aMano) Motor.anotar("los datos móviles no están disponibles") }; return }
        encendido = true; buenas = 0; Motor.dnsDelTelefono(RedTelefono.dns()); Motor.respaldar(true); if (Motor.estado.ip6 != null) DriverService.actual?.rehacerTunel()
        val con = if (RedTelefono.conDatos) "tus datos móviles" else "el Wi-Fi del teléfono"; Motor.anotar("relevo encendido con $con")
        if (!aMano) { Diario.anotar(Diario.ARREGLO, "La red del adaptador se quedó sin internet: seguí con $con."); DriverService.actual?.avisar("Tu red se quedó sin internet", "Seguí con $con. Regreso solo cuando vuelva.") }
        Motor.avisar()
    } }
    fun apagar() { mano.removeCallbacks(espera); fallas = 0; buenas = 0; if (!encendido) { RedTelefono.soltar("relevo"); return }; encendido = false; Motor.respaldar(false); RedTelefono.soltar("relevo"); Motor.anotar("relevo apagado"); if (Motor.estado.ip6 != null) DriverService.actual?.rehacerTunel(); Motor.avisar() }
}

/** Lo que el adaptador alcanza a oír de los aparatos de su misma red: quién habla y con cuánta fuerza llega, nunca qué dice. */
object Oido {
    class Eco(val mac: String, val senal: Int, val hace: Long, val veces: Int)
    enum class Estado { APAGADO, PROBANDO, OYENDO, NO_PUEDE }
    @Volatile var estado = Estado.APAGADO; private set
    private val mano = Handler(Looper.getMainLooper()); private var t0 = 0L; private var nivel = 0
    fun leer(): List<Eco> = when { Repetidor.encendido -> Repetidor.visitas.filter { it.dentro && it.senal < 0 }.map { Eco(it.mac, it.senal, it.quieto, 9) }
        estado == Estado.APAGADO || estado == Estado.NO_PUEDE -> emptyList()
        else -> Motor.oidos().lineSequence().mapNotNull { l -> l.split('|').takeIf { it.size == 4 }?.let { Eco(it[0], it[1].toInt(), it[2].toLong(), it[3].toInt()) } }.toList() }
    fun empezar() { if (Repetidor.encendido) { estado = Estado.OYENDO; return }; if (Motor.estado.fase != Fase.EN_LINEA || estado == Estado.PROBANDO || estado == Estado.OYENDO) return; estado = Estado.PROBANDO; nivel = 1; t0 = SystemClock.elapsedRealtime(); Motor.oir(1); mano.removeCallbacks(ve); mano.postDelayed(ve, 1500) }
    fun parar() { mano.removeCallbacks(ve); if (estado == Estado.PROBANDO || estado == Estado.OYENDO) { if (!Repetidor.encendido) Motor.oir(0) }; estado = Estado.APAGADO }
    private val ve = object : Runnable { override fun run() {
        if (Motor.estado.fase != Fase.EN_LINEA) { if (nivel == 2) Mem.pon("oidoSolo1", true); estado = Estado.APAGADO; return }       // si al escuchar más se cayó, la próxima vez no se intenta
        if (Motor.oidos().isNotEmpty()) { estado = Estado.OYENDO; mano.postDelayed(this, 5000); return }
        val t = SystemClock.elapsedRealtime() - t0
        if (nivel == 1 && t > 6000) { if (Mem.b("oidoSolo1", false)) { no(); return }; nivel = 2; Motor.oir(2) } else if (t > 15_000) { no(); return }
        mano.postDelayed(this, 1500)
    } }
    private fun no() { Motor.oir(0); estado = Estado.NO_PUEDE; Motor.anotar("no se oye a otros aparatos con este adaptador") }
}
