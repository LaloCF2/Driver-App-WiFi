package com.lalocf.wifidriver.motor

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.ParcelFileDescriptor
import android.os.SystemClock

/**
 * Cambio sin cortes. Con la VPN puesta, los sitios y los juegos hablan con el servidor de la VPN y no con tu red: si el adaptador
 * se queda sin internet, lo cifrado se va por el Wi-Fi o los datos del teléfono y la llamada o la partida ni se entera.
 */
object Puente {
    private lateinit var app: Context; private var cm: ConnectivityManager? = null
    private val redes = LinkedHashMap<Network, Boolean>()       // las del teléfono; true si es de datos
    fun iniciar(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext; val m = app.getSystemService(ConnectivityManager::class.java); cm = m
        runCatching { m.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, k: NetworkCapabilities) { synchronized(redes) { if (k.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) redes[n] = k.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) else redes.remove(n) } }
            override fun onLost(n: Network) { val era = synchronized(redes) { val x = red == n; redes.remove(n); x }; if (era && Motor.estado.fase == Fase.EN_LINEA) Motor.enPrincipal { if (porTelefono) volver("se fue el internet del teléfono") } else if (era && porTelefono) Motor.enPrincipal { acomodar(); if (red != null) Motor.vpnCamino(TELEFONO) else salir("no queda ningún internet") } }
        }) }
    }
    /** Primero el Wi-Fi o el cable; los datos, si no hay más. */
    val red: Network? get() = synchronized(redes) { redes.entries.firstOrNull { !it.value }?.key ?: redes.keys.firstOrNull() }
    val conDatos get() = synchronized(redes) { red?.let { redes[it] } == true }
    fun prepara(fd: Int): Boolean {
        val s = DriverService.actual?.takeIf { it.conTunel } ?: FiltroService.actual ?: DriverService.actual ?: return false; val n = red ?: return false
        return s.protect(fd) && runCatching { ParcelFileDescriptor.fromFd(fd).use { n.bindSocket(it.fileDescriptor) } }.isSuccess
    }
    private const val ADAPTADOR = 0; private const val TELEFONO = 1
    var encendido get() = Mem.b("sinCortes", true); set(v) { Mem.pon("sinCortes", v); if (!v && porTelefono && Motor.estado.fase == Fase.EN_LINEA) volver("se apagó") }
    @Volatile var porTelefono = false; private set
    /** El adaptador ya no está en línea, pero la VPN de Android sigue abierta para que nada se corte. */
    @Volatile var activo = false; private set
    /** La persona pidió desconectarse: no hay nada que cubrir. */
    @Volatile var adios = false
    private var desde = 0L; private var bien = 0; private var hacen = 3; private var turno = 0; private var noAntes = 0L; private var descanso = 20_000L; private var contado = false
    /** Cuántas veces salvó la conexión hoy. */
    var veces get() = Mem.n("puente_${Dia.hoy()}", 0); private set(v) = Mem.pon("puente_${Dia.hoy()}", v)

    fun puede() = encendido && !adios && Vpn.puesta && Vpn.estado().fase == 2 && red != null && (!conDatos || Presupuesto.puede) && Repetidor.pedido.not() && !Afinador.corriendo
    /** Se fue el adaptador. True: la VPN de Android se queda abierta y todo sigue por el teléfono. */
    fun aguanta(): Boolean {
        if (activo) return true
        if (!puede()) return false
        if (!porTelefono && !Motor.vpnCamino(TELEFONO)) return false
        porTelefono = true; activo = true; desde = SystemClock.elapsedRealtime(); Motor.guardarTunel(true); veces++; Motor.anotar("puente: el adaptador se fue, sigue por ${nombre()}"); Diario.anotar(Diario.ARREGLO, "El adaptador se fue y seguiste por ${nombre()} sin que se cortara nada."); Motor.avisar(); return true
    }
    fun nombre() = if (conDatos) "tus datos" else "el Wi-Fi del teléfono"
    /** El adaptador volvió a una red. */
    fun volvio() { if (!activo) return; activo = false; Motor.guardarTunel(false); desde = SystemClock.elapsedRealtime(); bien = 0; Motor.avisar() }
    fun salir(porque: String) { val era = activo; if (!activo && !porTelefono) return; Motor.anotar("puente: termina, $porque"); activo = false; porTelefono = false; Motor.guardarTunel(false); Motor.vpnCamino(if (FiltroService.conVpn) TELEFONO else ADAPTADOR); if (era) DriverService.actual?.acabarPuente(); Motor.avisar() }
    /** Antes de poner un servidor: por dónde le toca. */
    fun acomodar() { if (FiltroService.conVpn) Motor.vpnCamino(TELEFONO) else if (!porTelefono) Motor.vpnCamino(ADAPTADOR) }
    private fun volver(porque: String) { Motor.anotar("puente: regresa al adaptador, $porque"); porTelefono = false; Motor.vpnCamino(ADAPTADOR); desde = SystemClock.elapsedRealtime(); Motor.avisar() }
    /** Cada segundo, con la VPN de Android puesta. */
    fun segundo() {
        if (FiltroService.conVpn) return
        val h = SystemClock.elapsedRealtime(); val linea = Motor.estado.fase == Fase.EN_LINEA; val e = Vpn.estado()
        if (activo && conDatos && !Presupuesto.puede) { salir("se acabaron los datos de hoy"); return }
        if (activo) { if (e.fase != 2 && h - desde > 45_000) salir("la VPN dejó de contestar"); return }
        if (!linea || e.fase == 0) return
        if (!conDatos || Presupuesto.puede) Unit else if (porTelefono) { volver("se acabaron los datos de hoy"); return }
        if (!porTelefono) {
            // Mandando doble, lo que contesta por el teléfono taparía que el adaptador ya no llega: se le pregunta aparte
            if (Doble.puesto && ++turno % 2 == 0) { val a = Motor.vpnAire(); if (a > 4_000 && e.fase == 2 && h > noAntes && puede() && Motor.vpnCamino(TELEFONO)) { porTelefono = true; contado = false; hacen = 3; desde = h; bien = 0; Motor.anotar("puente: mandando doble, el adaptador dejó de llegar"); Motor.avisar(); return } }
            // Tres segundos preguntando sin que llegue nada: el adaptador sigue conectado, pero no le contestan
            if (e.fase == 2 && e.callado > 3_000 && h > noAntes && puede()) { if (!Motor.vpnCamino(TELEFONO)) return; porTelefono = true; contado = false; hacen = if (h - desde < 60_000) minOf(hacen * 2, 40) else 3; desde = h; bien = 0; Motor.anotar("puente: el adaptador no contesta, pruebo por ${nombre()}"); Motor.avisar() }
            return
        }
        if (!encendido) { volver("se apagó"); return }
        // Por aquí tampoco: entonces el problema no es el adaptador
        if (e.callado > 3_000 || e.fase != 2) { noAntes = h + descanso; descanso = minOf(descanso * 2, 300_000L); volver("por el teléfono tampoco contesta"); return }
        if (!contado && h - desde > 2_500 && e.callado < 1_000) { contado = true; descanso = 20_000; veces++; Diario.anotar(Diario.ARREGLO, "El adaptador se quedó sin internet y seguiste por ${nombre()} sin que se cortara nada."); Motor.avisar() }
        // Se le pregunta al adaptador por fuera de la VPN. Regresa cuando contesta varias veces seguidas, y más si acaba de recaer
        if (++turno % 2 == 0) { val a = Motor.vpnAire(); bien = if (a in 0..2_500) bien + 1 else 0; if (bien >= hacen) volver("ya contesta") }
    }
}
/** La fecha de hoy, para llevar cuentas por día. */
object Dia { fun hoy(): String = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date()) }
