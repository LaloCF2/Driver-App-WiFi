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

/**
 * El adaptador crea su propia red. Si está conectado a un módem recibe y reparte a la vez, y lo que se reparte es ese internet;
 * si no, o si el chip no puede con las dos cosas, reparte el del teléfono.
 */
object Repetidor {
    class Visita(val mac: String, val ip: String, val senal: Int, val dentro: Boolean, val baja: Long, val sube: Long, val segundos: Long, val quieto: Long, val nombre: String, val gastado: Long, val acabado: Boolean)
    /** Lo que puede cada aparato: velocidad y megas por día. 0: sin tope. */
    class Tope(val kbps: Int, val mb: Int)
    private lateinit var app: Context; private val mano = Handler(Looper.getMainLooper())
    @Volatile var pedido = false; private set
    /** Recibe y reparte a la vez. */
    @Volatile var junto = false; private set
    private var listo = false; private var caido = false
    private var arranco = false; private var despierto: PowerManager.WakeLock? = null; private var desde = 0L
    @Volatile var visitas: List<Visita> = emptyList(); private set
    /** Bytes por segundo de todos juntos. */
    var bajaPs = 0L; private set; var subePs = 0L; private set; private var antes = 0L to 0L; private var t0 = 0L
    val encendido get() = if (junto) pedido && listo else Motor.estado.fase == Fase.REPARTE
    val prendidoMs get() = if (encendido) SystemClock.elapsedRealtime() - desde else 0

    fun iniciar(c: Context) { if (!::app.isInitialized) app = c.applicationContext }
    var nombre: String get() = Mem.s("repNombre") ?: "Red de Lalo"; set(v) = Mem.pon("repNombre", v)
    fun clave(): String = Guardado(app).secreto("repetidor") ?: nueva().also { ponerClave(it) }
    fun ponerClave(s: String) = Guardado(app).secreto("repetidor", s)
    /** Sin letras que se confundan al leerlas. */
    fun nueva(): String { val l = "abcdefghjkmnpqrstuvwxyz23456789"; val r = java.security.SecureRandom(); return (1..10).map { l[r.nextInt(l.length)] }.joinToString("") }
    val nombreEnUso get() = if (Invitados.activa) Invitados.nombre else nombre
    fun claveEnUso() = if (Invitados.activa) Invitados.clave() else clave()
    var conDatos get() = Mem.b("repDatos", false); set(v) { Mem.pon("repDatos", v); if (pedido) RedTelefono.pedir(app, "repetidor", v) }
    /** 0: el menos lleno. */
    var canal get() = Mem.n("repCanal", 0); set(v) = Mem.pon("repCanal", v)
    /** 0: el del adaptador y, si no tiene, el del teléfono. 1 solo adaptador, 2 solo teléfono, 3 los dos. */
    var sale get() = Mem.n("repSale", 0); set(v) { Mem.pon("repSale", v); via() }
    /** Si la red del adaptador se quedó sin internet, sus invitados también se van por el teléfono. */
    fun via() { if (pedido) Motor.repartirPor(if (sale == 0 && Relevo.encendido) 2 else sale, if (Ajustes.dnsElegidos().isEmpty()) 0 else RedTelefono.dns()) }
    var vetados: Set<String> get() = Mem.lista("repVetados"); set(v) { Mem.pon("repVetados", v); Motor.vetados(v.joinToString("\n")) }

    // ---- topes ----
    private fun hoy() = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
    fun tope(mac: String): Tope? = Mem.lista("repTopes").firstOrNull { it.startsWith(mac) }?.split(' ')?.let { Tope(it[1].toInt(), it[2].toInt()) }
    fun ponerTope(mac: String, kbps: Int, mb: Int) { val o = Mem.lista("repTopes").filterNot { it.startsWith(mac) }.toSet(); Mem.pon("repTopes", if (kbps == 0 && mb == 0) o else o + "$mac $kbps $mb"); mandarTopes() }
    fun perdonarGasto(mac: String) { Mem.pon("repGastado", Mem.lista("repGastado").filterNot { it.startsWith(mac) }.toSet()); mandarTopes(mac) }
    /** [cero]: a quién se le borra lo gastado; "*", a todos. */
    private fun mandarTopes(cero: String? = null) {
        val g = Mem.lista("repGastado").associate { it.substringBefore(' ') to it.substringAfter(' ') }
        val l = Mem.lista("repTopes").map { t -> val m = t.substringBefore(' '); "$t ${if (cero == m || cero == "*") "-1" else g[m] ?: "0"}" } + (if (Invitados.activa && Invitados.kbps > 0) listOf("ff:ff:ff:ff:ff:ff ${Invitados.kbps} 0 0") else emptyList())
        Motor.topes(l.joinToString("\n"))
    }
    private var guardoGasto = 0L
    private fun gastos(v: List<Visita>, t: Long) {
        if (Mem.s("repDia") != hoy()) { Mem.pon("repDia", hoy()); Mem.pon("repGastado", emptySet()); mandarTopes("*"); return }
        if (t - guardoGasto < 20_000) return; guardoGasto = t; val con = Mem.lista("repTopes").map { it.substringBefore(' ') }.toSet(); val ya = v.filter { it.mac in con && it.gastado > 0 }; if (ya.isEmpty()) return
        val m = ya.map { it.mac }.toSet(); Mem.pon("repGastado", Mem.lista("repGastado").filterNot { it.substringBefore(' ') in m }.toSet() + ya.map { "${it.mac} ${it.gastado}" })
    }

    /** Entre 1, 6 y 11, el que menos estorben los vecinos: cuenta más el que se oye fuerte. */
    fun mejorCanal(): Int {
        val v = Motor.estado.antenas.filter { it.frecuencia < 3000 }; if (v.isEmpty()) return 6
        return listOf(1, 6, 11).minBy { c -> v.sumOf { r -> val d = kotlin.math.abs(r.canal - c); if (d > 4) 0.0 else (5 - d) / 5.0 * Math.pow(10.0, (r.senal + 95).coerceAtLeast(0) / 20.0) } }
    }
    fun canalEnUso() = if (canal > 0) canal else mejorCanal()
    /** Si ahora mismo se puede recibir y repartir a la vez. */
    val puedeJunto get() = Motor.estado.fase == Fase.EN_LINEA && Motor.estado.frecuencia in 1..2999 && sale != 2

    /** En el hilo principal. */
    fun encender(): String? {
        val f = Motor.estado.fase; if (!Motor.encendido || f == Fase.CARGANDO || f == Fase.RECUPERANDO) return "Conecta el adaptador y espera a que esté listo."
        if (pedido) return null
        pedido = true; arranco = false; caido = false; lanzar(puedeJunto); return null
    }
    private var pide = 0
    private fun lanzar(dos: Boolean) {
        junto = dos; listo = false; RedTelefono.pedir(app, "repetidor", conDatos); Motor.vetados(vetados.joinToString("\n")); if (!dos) Relevo.apagar(); if (Mem.s("repDia") != hoy()) { Mem.pon("repDia", hoy()); Mem.pon("repGastado", emptySet()) }; mandarTopes(); Prioridad.mandar()
        val n = nombreEnUso.toByteArray(); val k = claveEnUso(); val mhz = 2407 + 5 * canalEnUso(); val aparte = Invitados.activa; val s = sale; val yo = ++pide; Motor.trabajo.execute { Motor.repartir(n, k, mhz, RedTelefono.numero(10, 41, 7, 1), dos, aparte, s); Motor.enPrincipal { via() } }
        if (dos) { mano.removeCallbacks(mira); intentos = 0; mano.postDelayed(mira, 400) } else mano.postDelayed({ if (pedido && !arranco && yo == pide) fin() }, 15_000)
        Motor.avisar()
    }
    private var intentos = 0
    /** Recibiendo y repartiendo la fase no cambia: se le pregunta al chip cómo le fue. */
    private val mira = object : Runnable { override fun run() {
        if (!pedido || !junto || listo) return
        when (Motor.comoReparte()) {
            2 -> { listo = true; empezo(if (sale == 1 || RedTelefono.red == null) "el internet de «${Motor.estado.red}»" else "internet") }
            -1 -> noPudo()
            else -> if (++intentos < 30) mano.postDelayed(this, 400) else noPudo()
        }
    } }
    private fun noPudo() {
        Motor.anotar("el chip no pudo recibir y repartir a la vez"); if (RedTelefono.red != null && Motor.estado.fase == Fase.EN_LINEA) { DriverService.actual?.avisar("Reparto el internet del teléfono", "El adaptador no pudo recibir y repartir a la vez, así que ahora solo reparte."); lanzar(false) }
        else { DriverService.actual?.avisar("No se pudo prender tu red", "El adaptador no pudo recibir y repartir a la vez. Conecta el Wi-Fi del teléfono y vuelve a intentar."); fin() }
    }
    private fun empezo(que: String) {
        desde = SystemClock.elapsedRealtime(); antes = 0L to 0L; t0 = 0; if (despierto == null) { Diario.anotar(Diario.AVISO, "El adaptador empezó a repartir $que en «$nombreEnUso».")
            despierto = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifidriver:repetidor").apply { setReferenceCounted(false); acquire() } }; mano.removeCallbacks(late); mano.post(late); Motor.avisar()
    }
    fun apagar() { if (!pedido) return; Invitados.termino(); if (junto) { fin(); Motor.avisar() } else Motor.desconectar() }
    fun sacar(mac: String, vetar: Boolean) { if (vetar) vetados = vetados + mac; Motor.sacar(mac) }

    /** Lo llama [Motor] en cada cambio de fase. */
    fun fase(f: Fase) {
        if (!pedido) return
        if (junto) {        // si el chip se reinicia, la red propia se levanta otra vez en cuanto haya internet
            if (f == Fase.APAGADO) { listo = false; caido = true; visitas = emptyList(); val yo = ++pide; mano.postDelayed({ if (pedido && junto && caido && yo == pide) fin() }, 180_000) }
            else if (f == Fase.EN_LINEA && caido) { caido = false; lanzar(puedeJunto) }
            return
        }
        when (f) {
            Fase.CONECTANDO -> arranco = true
            Fase.REPARTE -> { arranco = true; empezo("internet") }
            else -> if (arranco) fin()
        }
    }
    /** El adaptador se reinicia o lo quitaron: la red propia se cayó con él. */
    fun cayo() { if (pedido && junto) fase(Fase.APAGADO) }
    fun cerrar() { if (pedido) fin() }
    private fun fin() { pedido = false; arranco = false; junto = false; listo = false; caido = false; mano.removeCallbacks(late); mano.removeCallbacks(mira); despierto?.let { if (it.isHeld) it.release() }; despierto = null; visitas = emptyList(); bajaPs = 0; subePs = 0; Motor.trabajo.execute { Motor.dejarDeRepartir() }; RedTelefono.soltar("repetidor"); Invitados.termino() }
    private val late = object : Runnable {
        override fun run() {
            if (!encendido) return
            val v = Motor.visitas().lineSequence().mapNotNull { l -> l.split('|').takeIf { it.size >= 11 }?.let { p -> Visita(p[0], p[1], p[2].toInt(), p[3] == "1", p[4].toLong(), p[5].toLong(), p[6].toLong(), p[7].toLong(), runCatching { String(p[8].chunked(2).map { it.toInt(16).toByte() }.toByteArray(), Charsets.UTF_8) }.getOrDefault(""), p[9].toLong(), p[10] == "1") } }.toList()
            val t = SystemClock.elapsedRealtime(); val b = v.sumOf { it.baja }; val s = v.sumOf { it.sube }; if (t0 > 0 && b >= antes.first && s >= antes.second) { bajaPs = (b - antes.first) * 1000 / (t - t0); subePs = (s - antes.second) * 1000 / (t - t0) }; antes = b to s; t0 = t
            v.filter { it.acabado && visitas.any { x -> x.mac == it.mac && !x.acabado } }.forEach { DriverService.actual?.avisar("${it.nombre.ifEmpty { "Un aparato" }} se acabó sus megas", "Si quieres darle más, toca su nombre en el repetidor.") }
            visitas = v; gastos(v, t); Prioridad.revisar(); val vistos = Mem.lista("repVistos"); val nuevos = v.filter { it.dentro && it.segundos > 3 && it.mac !in vistos }
            if (nuevos.isNotEmpty()) { Mem.pon("repVistos", vistos + nuevos.map { it.mac }); nuevos.forEach { DriverService.actual?.avisar("${it.nombre.ifEmpty { "Un aparato" }} entró a tu red «$nombreEnUso»", "Si no lo conoces, ábrelo y sácalo.") } }
            if (Invitados.activa && Invitados.vencida()) { Diario.anotar(Diario.AVISO, "Se acabó el tiempo de la red de invitados."); DriverService.actual?.avisar("Se cerró la red de invitados", "Su contraseña ya no sirve."); apagar(); return }
            Motor.avisar(); mano.postDelayed(this, 1000)
        }
    }
}

/** Una red con contraseña que se vence sola. Quien entra solo ve internet: ni tus aparatos ni tu módem. */
object Invitados {
    @Volatile var activa = false; private set
    var nombre: String get() = Mem.s("invNombre") ?: "Invitados"; set(v) = Mem.pon("invNombre", v)
    /** Tope para cada invitado. */
    var kbps get() = Mem.n("invKbps", 0); set(v) = Mem.pon("invKbps", v)
    private var clave = ""; private var vence = 0L
    fun clave() = clave
    /** [minutos]: 0, hasta que la persona la apague; -1, hasta las 12 de la noche. */
    fun abrir(minutos: Int): String? {
        if (Repetidor.pedido) return "Apaga primero tu red para prender la de invitados."
        clave = Repetidor.nueva(); vence = when (minutos) { 0 -> 0L; -1 -> java.util.Calendar.getInstance().apply { add(java.util.Calendar.DATE, 1); set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0) }.timeInMillis; else -> System.currentTimeMillis() + minutos * 60_000L }
        activa = true; return Repetidor.encender()?.also { activa = false }
    }
    fun vencida() = vence > 0 && System.currentTimeMillis() >= vence
    /** Cuánto le queda, en segundos; -1 si no se vence. */
    fun queda() = if (vence == 0L) -1 else ((vence - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
    fun alargar(minutos: Int) { if (vence > 0) vence += minutos * 60_000L }
    internal fun termino() { activa = false; clave = ""; vence = 0 }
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
        if (Motor.estado.fase != Fase.EN_LINEA || Afinador.corriendo || Suma.directo || Vpn.puesta && Vpn.estricta) return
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
        val s = DriverService.actual ?: return; if (encendido || (Repetidor.pedido && !Repetidor.junto)) return
        RedTelefono.pedir(s, "relevo", datos || solo, solo); mano.removeCallbacks(espera); intentos = 0; mano.post(espera)
    }
    private var intentos = 0
    private val espera = object : Runnable { override fun run() {
        if (Motor.estado.fase != Fase.EN_LINEA) { RedTelefono.soltar("relevo"); return }
        if (RedTelefono.red == null) { if (++intentos < 20) mano.postDelayed(this, 500) else { RedTelefono.soltar("relevo"); fallas = 0; if (aMano) Motor.anotar("los datos móviles no están disponibles") }; return }
        encendido = true; buenas = 0; Motor.dnsDelTelefono(RedTelefono.dns()); Motor.respaldar(true); Repetidor.via(); if (Motor.estado.ip6 != null) DriverService.actual?.rehacerTunel()
        val con = if (RedTelefono.conDatos) "tus datos móviles" else "el Wi-Fi del teléfono"; Motor.anotar("relevo encendido con $con")
        if (!aMano) { Diario.anotar(Diario.ARREGLO, "La red del adaptador se quedó sin internet: seguí con $con."); DriverService.actual?.avisar("Tu red se quedó sin internet", "Seguí con $con. Regreso solo cuando vuelva.") }
        Motor.avisar()
    } }
    fun apagar() { mano.removeCallbacks(espera); fallas = 0; buenas = 0; if (!encendido) { RedTelefono.soltar("relevo"); return }; encendido = false; Motor.respaldar(false); Repetidor.via(); RedTelefono.soltar("relevo"); Motor.anotar("relevo apagado"); if (Motor.estado.ip6 != null) DriverService.actual?.rehacerTunel(); Motor.avisar() }
}

/** Lo que el adaptador alcanza a oír de los aparatos de su misma red: quién habla y con cuánta fuerza llega, nunca qué dice. */
object Oido {
    class Eco(val mac: String, val senal: Int, val hace: Long, val veces: Int)
    enum class Estado { APAGADO, PROBANDO, OYENDO, NO_PUEDE }
    @Volatile var estado = Estado.APAGADO; private set
    private val mano = Handler(Looper.getMainLooper()); private var t0 = 0L; private var nivel = 0
    fun leer(): List<Eco> = when { Repetidor.encendido && !Repetidor.junto -> deVisitas()
        estado == Estado.APAGADO || estado == Estado.NO_PUEDE -> deVisitas()
        else -> Motor.oidos().lineSequence().mapNotNull { l -> l.split('|').takeIf { it.size == 4 }?.let { Eco(it[0], it[1].toInt(), it[2].toLong(), it[3].toInt()) } }.toList() + deVisitas() }
    private fun deVisitas() = Repetidor.visitas.filter { it.dentro && it.senal < 0 }.map { Eco(it.mac, it.senal, it.quieto, 9) }
    fun empezar() { if (Repetidor.encendido && !Repetidor.junto) { estado = Estado.OYENDO; return }; if (Motor.estado.fase != Fase.EN_LINEA || estado == Estado.PROBANDO || estado == Estado.OYENDO) return; estado = Estado.PROBANDO; nivel = 1; t0 = SystemClock.elapsedRealtime(); Motor.oir(1); mano.removeCallbacks(ve); mano.postDelayed(ve, 1500) }
    fun parar() { mano.removeCallbacks(ve); if (estado == Estado.PROBANDO || estado == Estado.OYENDO) { if (!Repetidor.encendido || Repetidor.junto) Motor.oir(0) }; estado = Estado.APAGADO }
    private val ve = object : Runnable { override fun run() {
        if (Motor.estado.fase != Fase.EN_LINEA) { if (nivel == 2) Mem.pon("oidoSolo1", true); estado = Estado.APAGADO; return }       // si al escuchar más se cayó, la próxima vez no se intenta
        if (Motor.oidos().isNotEmpty()) { estado = Estado.OYENDO; mano.postDelayed(this, 5000); return }
        val t = SystemClock.elapsedRealtime() - t0
        if (nivel == 1 && t > 6000) { if (Mem.b("oidoSolo1", false)) { no(); return }; nivel = 2; Motor.oir(2) } else if (t > 15_000) { no(); return }
        mano.postDelayed(this, 1500)
    } }
    private fun no() { Motor.oir(0); estado = Estado.NO_PUEDE; Motor.anotar("no se oye a otros aparatos con este adaptador") }
}
