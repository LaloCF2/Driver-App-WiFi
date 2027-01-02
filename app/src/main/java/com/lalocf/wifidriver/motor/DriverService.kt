package com.lalocf.wifidriver.motor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.lalocf.wifidriver.BuildConfig
import com.lalocf.wifidriver.Principal
import com.lalocf.wifidriver.R
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlin.concurrent.thread

/**
 * Mantiene vivo el driver aunque la app no esté en pantalla y reparte su
 * internet al resto del teléfono. Para eso usa la interfaz de VPN de Android:
 * es la única forma sin root de que las demás apps salgan por el adaptador.
 */
class DriverService : VpnService() {
    private var usb: UsbDeviceConnection? = null
    private var equipo: UsbDevice? = null
    private var activa: Ip? = null
    private var despierto: PowerManager.WakeLock? = null
    private val mano = Handler(Looper.getMainLooper())
    private var ultimaFase: Fase? = null
    private lateinit var guardado: Guardado
    private val alCambiar: () -> Unit = { val f = Motor.estado.fase; if (f != ultimaFase) { val antes = ultimaFase; ultimaFase = f; cambio(antes, f); notificar() } }

    /** El adaptador se está reiniciando o se espera a que vuelva a aparecer. */
    var recuperando = false
        private set
    private var espera = 0
    private var estuvoEnLinea = false
    private var laQuito = false
    private var enPrimerPlano = false
    private var simulador = 0
    val esSimulador get() = simulador > 0
    /** Cuántas veces se pidió reiniciar desde Ajustes o el afinador. */
    @Volatile var reiniciosPedidos = 0
        private set
    private val reinicios = ArrayDeque<Long>()

    private fun cambio(antes: Fase?, f: Fase) {
        if (f == Fase.LISTO && antes == Fase.CARGANDO) conectarGuardada()
        if (f == Fase.EN_LINEA) { estuvoEnLinea = true; Motor.intento?.let { (red, clave) -> guardado.poner(red, clave); guardado.ultima = red } }
        if (f == Fase.LISTO) Visitas.irse()
        if (f == Fase.EN_LINEA) { PerfilRed.alConectar(); Visitas.alConectar(Motor.estado.red); Punto.alConectar(Motor.estado.red); MejorRed.alConectar(); Presenta.alConectar(); mano.postDelayed({ if (Motor.estado.fase == Fase.EN_LINEA) Modelo.alConectar(this) }, 6000) }
        if (f == Fase.EN_LINEA) Vigilante.entro() else if (antes == Fase.EN_LINEA) Portal.olvidar()
        if (antes == Fase.EN_LINEA) Ordenes.olvidar()
        if (f == Fase.EN_LINEA || antes == Fase.EN_LINEA) Donde.pronto(if (f == Fase.EN_LINEA) 0 else 1200)
        if (antes == Fase.EN_LINEA) Caja.corte()
        if (!Afinador.corriendo && !recuperando) { if (f == Fase.EN_LINEA) com.lalocf.wifidriver.ui.Sonido.tocar(this, com.lalocf.wifidriver.ui.Sonido.CONECTAR) else if (antes == Fase.EN_LINEA) com.lalocf.wifidriver.ui.Sonido.tocar(this, com.lalocf.wifidriver.ui.Sonido.DESCONECTAR) }
        if (f == Fase.CONECTANDO) laQuito = false
        if (f == Fase.LISTO && Motor.estado.codigo == 8) {
            // Entraba con esta misma contraseña y hoy ya no: la cambiaron
            Motor.intento?.let { (red, clave) -> if (clave.isNotEmpty() && guardado.sacar(red) == clave) Vigilante.claveMala(String(red.chunked(2).map { it.toInt(16).toByte() }.toByteArray())) }; guardado.ultima = null
        }
        if (f == Fase.LISTO && Motor.estado.codigo == 12) laQuito = true
        // Terminó de repartir: regresa a la red de siempre
        if (antes == Fase.REPARTE && f == Fase.LISTO) { laQuito = false; mano.postDelayed({ if (Motor.estado.fase == Fase.LISTO && !Repetidor.pedido) conectarGuardada() }, 800) }
    }

    private fun conectarGuardada() {
        val volver = recuperando && estuvoEnLinea; recuperando = false
        if (laQuito) { Motor.buscar(); return }     // la persona se había desconectado a propósito
        val u = guardado.ultima; val clave = if (guardado.autoconectar && u != null) guardado.sacar(u) else null
        if (u != null && clave != null && prepare(this) == null) Motor.conectar(u.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), clave, volver)
        else Motor.buscar()
    }

    private val desconexion = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val d = dispositivo(i) ?: return
            if (d.deviceName == equipo?.deviceName) desenchufado()
        }
    }

    override fun onCreate() {
        super.onCreate()
        actual = this; guardado = Guardado(this); Ajustes.iniciar(this); com.lalocf.wifidriver.ui.Tema.aplicar(); Consumo.iniciar(this); Caja.iniciar(this); com.lalocf.wifidriver.red.Descargas.iniciar(this); Adaptador.iniciar(this); Conocidos.iniciar(this); Cortes.iniciar(this); Guardian.iniciar(this); Filtro.iniciar(this); Juego.iniciar(this); Reparto.iniciar(this); Vpn.iniciar(this); VpnApps.iniciar(this); Puente.iniciar(this); Lugares.iniciar(this); if (Reparto.encendido) Reparto.calcular()
        val f = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(desconexion, f, RECEIVER_NOT_EXPORTED) else registerReceiver(desconexion, f)
        getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel(CANAL, "Adaptador en uso", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            createNotificationChannel(NotificationChannel(VIGILADOS, "Equipos que vigilas y tu paquete", NotificationManager.IMPORTANCE_DEFAULT))
            createNotificationChannel(NotificationChannel(VUELO, "Tu internet va volando", NotificationManager.IMPORTANCE_DEFAULT))
            createNotificationChannel(NotificationChannel(INTRUSOS, "Equipos nuevos en la red", NotificationManager.IMPORTANCE_DEFAULT))
        }
        com.lalocf.wifidriver.red.Pareja.atender("servicio", true)
        Motor.escuchar(alCambiar)
        Motor.alCambiarRed = { tunel(it) }
        Motor.alCambiarRed6 = { if (activa != null) { Medico.nueva(); rehacerTunel() } }
        Motor.alApagarse = { seApago() }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == PARAR) { terminar(reiniciar = true, porPersona = true); return START_NOT_STICKY }
        if (i?.action == INVERTIR) { if (enPrimerPlano) Reparto.invertir() else stopSelf(); return START_NOT_STICKY }
        if (BuildConfig.DEBUG && i?.hasExtra(SIMULADOR) == true) {
            startForeground(1, aviso()); enPrimerPlano = true; simulador = i.getIntExtra(SIMULADOR, 0)
            abrirSimulador()
            return START_NOT_STICKY
        }
        val d = i?.let { dispositivo(it) }
        if (d == null || !Usb.manager(this).hasPermission(d)) { stopSelf(); return START_NOT_STICKY }
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, aviso(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(1, aviso())
            enPrimerPlano = true
        }.onFailure { Motor.anotar("servicio en primer plano: $it") }
        abrir(d)
        return START_NOT_STICKY
    }

    private fun abrirSimulador() { Tragona.reinicio(); Motor.fase(Fase.CARGANDO); Motor.trabajo.execute { Motor.encenderSimulador(simulador, assets) } }

    /** Mismo número mientras no lo desconecten ni se reinicie el teléfono. */
    private fun marca(d: UsbDevice) = "${android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0)}:${d.deviceName}"

    private fun abrir(d: UsbDevice) {
        if (equipo != null || terminando) return
        espera++
        if (guardado.sucio == marca(d)) {
            guardado.sucio = null; recuperando = true; val yo = espera
            Motor.anotar("el adaptador se quedó encendido de otra vez: se reinicia primero"); Motor.fase(Fase.RECUPERANDO)
            Motor.trabajo.execute { conPuerto(d) { con, e -> Motor.reiniciarChip(con.fileDescriptor, e) }; Motor.enPrincipal { esperarRegreso(d.deviceName, yo, 0, false) } }
            return
        }
        equipo = d; Tragona.reinicio()
        Motor.estado.red = ""
        Motor.fase(Fase.CARGANDO)
        Motor.trabajo.execute {
            Motor.anotar(Usb.describir(d))
            val e = Usb.extremos(d)
            val con = if (e != null) Usb.manager(this).openDevice(d) else null
            if (e == null || con == null || !con.claimInterface(e.interfaz, true)) {
                Motor.anotar("no se pudo abrir: extremos=${e != null} conexión=${con != null}")
                con?.close()
                fallo()
                return@execute
            }
            usb = con; guardado.sucio = marca(d)
            if (!Motor.encender(con.fileDescriptor, e, Usb.esDw(d), assets)) {
                con.close(); usb = null
                fallo()
            }
        }
    }

    private fun fallo() = Motor.enPrincipal { Motor.estado.fase = Fase.APAGADO; Motor.estado.codigo = 1; seApago(); Motor.avisar() }

    val conTunel get() = activa != null
    /** Android escoge la ventana de cada conexión según la red propia del teléfono; sin ninguna, la deja chiquita. */
    private var ventanaVista = 0
    private fun ventana() { val v = Motor.ventana(); if (v != ventanaVista) { ventanaVista = v; Motor.anotar("ventana de Android: ${v / 1024} KB") }; Motor.acelerar(Mem.b("acelera", true) && v in 1 until 200_000) }
    fun alCambiarVentana() { val antes = Motor.acelerado; ventana(); if (antes != Motor.acelerado && Motor.estado.ip6 != null) rehacerTunel() }
    fun refrescarAviso() = notificar()
    /** La dirección con la que se armó la VPN de Android. Si el adaptador vuelve con otra, esta se queda y se traduce. */
    private var dirTubo = 0
    private fun tunel(ip: Ip?, misma: Boolean = false) {
        if (activa != null && !misma) {
            if (ip == null && Puente.aguanta()) { cubierto(); return }
            if (ip != null && Puente.activo) { Motor.anotar("puente: el adaptador volvió con ${Ip.texto(ip.direccion)}"); activa = ip; Puente.volvio(); debajo(); probarInternet(); Suma.aplicar(); Fila.revisar(); Extras.alConectar(); notificar(); return }
        }
        if (ip != null && ip.igual(activa)) { probarInternet(); return }
        activa = ip
        if (ip == null) {
            despierto?.let { if (it.isHeld) it.release() }; despierto = null
            Motor.trabajo.execute { Motor.tunel(-1) }; Suma.parar(); Fila.parar(); Relevo.apagar(); Oido.parar(); Extras.alIrse()
            mano.postDelayed({ if (activa == null) FiltroService.ajustar(this) }, 1500)
            return
        }
        if (!misma) Medico.nueva()
        FiltroService.soltar(); ventana(); val seis = Motor.estado.ip6?.takeIf { Ajustes.ipv6 && Vpn.dns == null && !VpnApps.hay && !Medico.sin6 && !Motor.acelerado && !Relevo.encendido }
        val fd = runCatching {
            Builder().setSession("WiFi Driver").setMtu((if (Ajustes.mtu > 0) minOf(Ajustes.mtu, 1500) else ip.mtu).let { m -> if (Vpn.dns != null || VpnApps.hay) minOf(m - 80, 1420) else m }.let { m -> if (seis != null) minOf(m, seis.mtu).coerceAtLeast(1280) else m })
                .addAddress(direccion(ip.direccion), ip.prefijo).also { dirTubo = ip.direccion; Motor.casa(ip.direccion, ip.prefijo) }
                .addRoute("0.0.0.0", 0)
                .apply {
                    if (seis != null) { addAddress(seis.direccion, seis.prefijo); addRoute("::", 0) }
                    val propios = Vpn.dns?.let { listOf(it) } ?: if (Portal.pagina != null) emptyList() else Medico.dnsPrestado?.let { listOf(it) } ?: Ajustes.dnsElegidos(); val dns = listOf(ip.dns1, ip.dns2).filter { it != 0 }
                    if (propios.isNotEmpty()) propios.forEach { addDnsServer(it) } else if (dns.isEmpty()) addDnsServer("1.1.1.1") else dns.forEach { addDnsServer(direccion(it)) }
                    if (propios.isEmpty() && seis != null) seis.dns.take(1).forEach { d -> runCatching { addDnsServer(d) } }
                    // Con el Wi-Fi del teléfono al mando, las demás apps van directo por él y el adaptador se queda listo de respaldo
                    if (Suma.directo) addAllowedApplication(packageName) else (Ajustes.fuera + Suma.aparte).forEach { runCatching { addDisallowedApplication(it) } }
                    if (Build.VERSION.SDK_INT >= 29) setMetered(false)
                }
                .setConfigureIntent(abrirApp())
                .establish()
        }.onFailure { Motor.anotar("la VPN no arrancó: $it") }.getOrNull()
        if (fd == null) {
            Motor.anotar("Android no dio permiso para compartir el internet del adaptador")
            activa = null
            Motor.desconectar()
            Motor.fase(Fase.LISTO, SIN_VPN)
            return
        }
        despierto = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifidriver:red").apply { setReferenceCounted(false); acquire() }
        val n = fd.detachFd()
        Motor.trabajo.execute { Motor.tunel(n) }
        // Sin esto hay apps que creen que no hay red cuando el Wi-Fi y los datos están apagados
        mano.postDelayed({ debajo(); Filtro.revisarDnsPrivado() }, 400)
        mano.postDelayed({ probarInternet() }, 900)
        mano.removeCallbacks(bitacora); mano.postDelayed(bitacora, 30_000)
        mano.removeCallbacks(segundero); mano.post(segundero)
        Cortes.empezar(); mano.removeCallbacks(vigia); mano.postDelayed(vigia, 60_000)
        mano.removeCallbacks(ronda); mano.postDelayed(ronda, 40_000)
        if (seis != null) Medico.revisar6()
        if (!misma) { Reparto.alConectar(Motor.estado.red); Motor.olvidarNombres(); if (Vpn.dns == null) mano.postDelayed({ if (activa != null) { if (Vpn.puesta) Vpn.aplicar() else VpnApps.aplicar() } }, 1500) }; Suma.aplicar(); Horarios.revisar(); Fila.revisar(); if (!misma) Extras.alConectar()
    }

    /** Cambió el DNS, el MTU o las apps: se hace de nuevo la VPN y el Wi-Fi ni se entera. */
    fun rehacerTunel() { val ip = activa ?: return; activa = null; tunel(ip, true) }

    /** Para que tomen efecto los ajustes que el chip solo lee al arrancar. */
    fun reiniciarPorAjustes() { reiniciosPedidos++; if (equipo != null || simulador > 0) { Motor.anotar("reinicio pedido desde Ajustes"); recuperar(); reinicios.clear() } }

    private var mb = 0L; private var ms = 0L; private var mt = 0L; private var vuelta = 0; private var latidos = 0
    private val segundero = object : Runnable {
        override fun run() {
            if (activa == null) { mt = 0; Consumo.cerrar(); Records.soltar(); return }
            Motor.medir(); Filtro.latido(); val e = Motor.estado; val t = SystemClock.elapsedRealtime()
            if (mt > 0 && e.bajada >= mb && e.subida >= ms) {
                val d = (t - mt).coerceAtLeast(1); e.bajadaPs = (e.bajada - mb) * 1000 / d; e.subidaPs = (e.subida - ms) * 1000 / d; Consumo.sumar(e.bajada - mb, e.subida - ms)
                Historial.bajada.mas(e.bajadaPs * 8 / 1e6f); Historial.subida.mas(e.subidaPs * 8 / 1e6f); Historial.senal.mas(if (e.senal < 0) e.senal.toFloat() else Float.NaN); Historial.enlace.mas(e.mbps.toFloat()); Records.segundo(e.bajadaPs, e.subidaPs)
            }
            mb = e.bajada; ms = e.subida; mt = t; latidos++
            Capacidad.ver(e.bajadaPs, e.subidaPs); Caja.segundo(); Juego.segundo(); Grabacion.segundo(e.bajadaPs, e.subidaPs, true); if (Grabacion.sesion?.manual == false) Avisos.descarga(Caja.ahora) else Avisos.sinDescarga(); PingParejo.revisar(); Suma.segundo(); Vpn.segundo(); Extras.segundo(); if (latidos % 20 == 0) { Ordenes.revisar(this@DriverService, ::avisarVigilado); Tragona.revisar(this@DriverService, ::avisarVigilado) }
            if (latidos % 5 == 0) alCambiarVentana()
            if (latidos % 10 == 0) { Relevo.revisar(e.bajadaPs < 2000); Calor.revisar(); Horarios.revisar(); Enfoque.revisar(); Fila.revisar() }
            if (Ajustes.velocidadEnAviso && ++vuelta % 2 == 0 && getSystemService(PowerManager::class.java).isInteractive) notificar()
            mano.postDelayed(this, 1000)
        }
    }

    /** Una línea de vez en cuando, para saber cómo iba el enlace si algo falla después. */
    private val bitacora = object : Runnable {
        override fun run() {
            if (activa == null) return
            val e = Motor.estado
            Motor.anotar("enlace: ${e.senal} dBm, ${e.enlace.ifEmpty { "sin datos" }}, ${e.bajada / 1_000_000} MB abajo, ${e.subida / 1_000_000} MB arriba")
            Filtro.revisarDnsPrivado(); mano.postDelayed(this, 180_000)
        }
    }

    /** Qué redes hay debajo de la VPN. Al sumar va primero el Wi-Fi, y así Android enseña su dibujo junto a la llave. */
    fun debajo() { val ip = activa ?: return; val v = listOfNotNull(if (Puente.activo) Puente.red else null, Suma.red.takeIf { Suma.camino == Suma.LOS_DOS }, redPropia(ip)); if (v.isNotEmpty()) runCatching { setUnderlyingNetworks(v.toTypedArray()) }.onFailure { Motor.anotar("redes de abajo: $it") } }
    private fun redPropia(ip: Ip): Network? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val mia = direccion(if (dirTubo != 0) dirTubo else ip.direccion)
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
                cm.getLinkProperties(n)?.linkAddresses?.any { it.address == mia } == true
        }
    }

    private fun probarInternet() {
        val para = activa ?: return
        Motor.estado.internet = "Probando el internet…"; Motor.avisar()
        thread(name = "prueba") {
            var texto = "Conectado, pero sin salida a internet"; var adonde: String? = null
            for (vuelta in 1..4) {
                if (activa !== para) return@thread
                val t = SystemClock.elapsedRealtime()
                val r = runCatching {
                    val red = redPropia(para)
                    val u = URL("https://connectivitycheck.gstatic.com/generate_204")
                    ((red?.openConnection(u) ?: u.openConnection()) as HttpURLConnection).run {
                        connectTimeout = 5000; readTimeout = 5000; useCaches = false; instanceFollowRedirects = false
                        try { val k = responseCode; if (k != 204) adonde = getHeaderField("Location"); k } finally { disconnect() }
                    }
                }.recoverCatching { x ->
                    // Las redes de plaza no pueden falsificar la página segura, pero sí la otra
                    val red = redPropia(para); val u = URL(Portal.PRUEBA)
                    ((red?.openConnection(u) ?: u.openConnection()) as HttpURLConnection).run { connectTimeout = 4000; readTimeout = 4000; useCaches = false; instanceFollowRedirects = false; try { val k = responseCode; if (k == 204 || k >= 400) throw x; adonde = getHeaderField("Location"); k } finally { disconnect() } }
                }
                val ms = SystemClock.elapsedRealtime() - t
                Motor.anotar("prueba de internet $vuelta: ${r.getOrNull() ?: r.exceptionOrNull()} en $ms ms")
                if (r.getOrNull() == 204) { texto = "Internet funcionando, $ms ms"; break }
                if (r.getOrNull() != null) { texto = "La red pide iniciar sesión en una página"; if (activa === para) Portal.hay(adonde); break }
                Thread.sleep(1500)
            }
            val hayNet = texto.startsWith("Internet funcionando"); if (hayNet) Portal.listo()
            Motor.enPrincipal { if (activa === para) { Motor.estado.internet = texto; Cortes.reporte(hayNet); if (hayNet) Filtro.renovarSiToca(); Motor.avisar() } }
        }
    }

    /** Android la apaga si la persona prende otra VPN. */
    override fun onRevoke() { Motor.anotar("otra VPN tomó el control"); Motor.desconectar() }

    // ---- recuperación ----
    private fun conPuerto(d: UsbDevice, f: (UsbDeviceConnection, Extremos) -> Int) {
        val e = Usb.extremos(d); val con = if (e != null) runCatching { Usb.manager(this).openDevice(d) }.getOrNull() else null
        if (e == null || con == null) { Motor.anotar("no se pudo abrir para reiniciar"); return }
        try { con.claimInterface(e.interfaz, true); Motor.anotar("reinicio del adaptador: ${f(con, e)}") } finally { con.close() }
    }

    private fun cubierto() { Suma.parar(); Fila.parar(); Relevo.apagar(); Oido.parar(); Extras.alIrse(); debajo(); notificar() }
    /** Ya no hay quien sostenga la VPN: se cierra, y si tampoco hay adaptador se acaba el servicio. */
    fun acabarPuente() { if (Motor.estado.fase == Fase.EN_LINEA || activa == null) return; Motor.trabajo.execute { Motor.tunel(-1) }; if (equipo == null && simulador == 0 && !recuperando) { soltar(); terminar(false, false) } else tunel(null) }
    private fun soltar(aunque: Boolean = false) { if (!aunque && activa != null && Puente.aguanta()) { Repetidor.cayo(); cubierto(); return }; if (activa != null) mano.post { Extras.alIrse() }; activa = null; Repetidor.cayo(); despierto?.let { if (it.isHeld) it.release() }; despierto = null; mano.removeCallbacks(vigia); mano.removeCallbacks(ronda); Cortes.pausar(); Suma.parar(); Fila.parar(); Relevo.apagar(); Oido.parar(); Calor.olvidar(); mano.postDelayed({ if (activa == null) FiltroService.ajustar(this) }, 2500) }

    /** Guardián: cada rato mira quién hay en la red y avisa si aparece un equipo que no se había visto. */
    private val ronda = object : Runnable {
        override fun run() {
            if (activa == null) return
            if ((Ajustes.avisarEquipos || Asistencia.encendido) && !Visitas.enVisita() && !Afinador.corriendo && !Silencio.hay) Motor.trabajo.execute {
                val macs = Motor.equipos().lineSequence().filter { '|' in it }.map { it.substringAfter('|') }.toList()
                Asistencia.apuntar(macs); if (Ajustes.avisarEquipos) Motor.enPrincipal { if (activa != null) Guardian.revisar(Motor.estado.red, macs).let { if (it.isNotEmpty()) avisarIntrusos(it) } }
            }
            mano.postDelayed(this, 300_000)
        }
    }
    fun avisarVuelo(mbps: Float, normal: Float) { if (Perfil.callado || Avisos.callado()) return; getSystemService(NotificationManager::class.java).notify(77, Notification.Builder(this, VUELO).setSmallIcon(R.drawable.ic_cohete).setContentTitle("¡Va volando! ${mbps.toInt()} Mbps").setContentText("Lo normal son ${normal.toInt()}. No le muevas al módem: ya guardé cómo está todo.").setAutoCancel(true).setContentIntent(abrirApp()).setColor(com.lalocf.wifidriver.ui.Color.VERDE).build()) }
    private var nAviso = 100
    private fun avisarVigilado(titulo: String, texto: String, lleva: String? = null) {
        if (Perfil.callado || Avisos.callado()) return
        getSystemService(NotificationManager::class.java).notify(nAviso++ % 20 + 100, Notification.Builder(this, VIGILADOS).setSmallIcon(R.drawable.ic_equipos).setContentTitle(titulo).setContentText(texto).setStyle(Notification.BigTextStyle().bigText(texto)).setAutoCancel(true).setContentIntent(if (lleva == null) abrirApp() else abrirEn(lleva)).setColor(com.lalocf.wifidriver.ui.Color.VERDE).build())
    }
    /** [lleva]: la herramienta que se abre al tocar el aviso. */
    fun avisar(titulo: String, texto: String, lleva: String? = null) = avisarVigilado(titulo, texto, lleva)
    private fun avisarIntrusos(nuevos: List<String>) {
        if (Perfil.callado || Avisos.callado()) return
        val titulo = if (nuevos.size == 1) "Un equipo nuevo se conectó a tu red" else "${nuevos.size} equipos nuevos se conectaron a tu red"
        val n = Notification.Builder(this, INTRUSOS).setSmallIcon(R.drawable.ic_equipos).setContentTitle(titulo).setContentText("Toca para ver quién es").setAutoCancel(true).setContentIntent(abrirApp()).setColor(0xFFF5B83D.toInt()).build()
        getSystemService(NotificationManager::class.java).notify(2, n)
    }

    /** Revisa el internet cada minuto y le avisa a [Cortes], para saber cuándo y por cuánto se cayó. */
    private val vigia = object : Runnable {
        override fun run() {
            val para = activa ?: return
            thread(name = "vigia") { val ok = if (Suma.propiaFuera) com.lalocf.wifidriver.red.Sondas.dns("1.1.1.1", 3).second > 0 else chequeo204(para) || (activa === para && chequeo204(para)); Motor.enPrincipal { if (activa === para) { Cortes.reporte(ok && (!Relevo.encendido || Relevo.aMano)); Medico.internet(ok); Avisos.minuto(); Presenta.minuto(); MejorRed.minuto(this@DriverService, ok); Calidad.minuto(); Archivos.revisarCopia(); Regreso.minuto(this@DriverService, ok); if (ok) { Ancho.revisar(); Horas.revisar(); Vigilante.revisar(this@DriverService); Nota.cierre() }; Vigilados.revisar(::avisarVigilado); if (ok) { Punto.revisar(); Madrugada.revisar(this@DriverService) }; Paquete.revisar(::avisarVigilado); com.lalocf.wifidriver.red.Descargas.minuto() } } }
            mano.postDelayed(this, if (Cortes.caido) 20_000 else if (Perfil.ligero) 120_000 else 60_000)      // caído se pregunta más seguido, para avisar pronto que regresó
        }
    }
    private fun chequeo204(para: Ip): Boolean = runCatching {
        val red = redPropia(para); val u = URL("https://connectivitycheck.gstatic.com/generate_204")
        ((red?.openConnection(u) ?: u.openConnection()) as HttpURLConnection).run { connectTimeout = 4000; readTimeout = 4000; useCaches = false; instanceFollowRedirects = false; try { responseCode == 204 } finally { disconnect() } }
    }.getOrDefault(false)

    /** El driver se detuvo solo. */
    private fun seApago() {
        if (terminando) return
        val viejo = equipo?.deviceName
        when (Motor.estado.codigo) {
            3 -> terminar(reiniciar = true, porPersona = false)
            // Un corte de USB también se reporta así aunque siga enchufado
            DESCONECTADO -> mano.postDelayed({ if (equipo != null) { if (Usb.buscar(this)?.equipo?.deviceName == viejo) recuperar() else desenchufado() } else if (simulador > 0) { if (recuperando) recuperar() else terminar(false, false) } }, 500)
            else -> recuperar()
        }
    }

    /**
     * Hace lo mismo que quitarlo y volverlo a poner: le pide al chip que se reinicie, si no hace
     * caso reinicia el puerto USB, y cuando vuelve a aparecer lo arranca y se conecta a la misma red.
     */
    private fun recuperar() {
        val t = SystemClock.elapsedRealtime(); reinicios.removeAll { t - it > 600_000 }
        if (reinicios.size >= 3) { Motor.anotar("ya se reinició 3 veces en 10 minutos: se deja apagado"); terminar(reiniciar = true, porPersona = false); return }
        reinicios.addLast(t); Trabas.una(); recuperando = true; val yo = ++espera; val viejo = equipo?.deviceName
        Motor.anotar("reiniciando el adaptador (${reinicios.size} de 3), código ${Motor.estado.codigo}")
        val con = usb; usb = null; equipo = null; soltar()
        Motor.estado.apply { fase = Fase.RECUPERANDO; codigo = 0; ip = null; internet = null }; Motor.avisar()
        Motor.trabajo.execute { Motor.apagar(true); con?.close(); guardado.sucio = null; Motor.enPrincipal { esperarRegreso(viejo, yo, 0, false) } }
    }

    /** Lo quitaron, o le faltó corriente un momento. Se le da un rato por si vuelve. */
    private fun desenchufado() {
        if (terminando || equipo == null) return
        Motor.anotar("el adaptador se desconectó del USB"); recuperando = true; val yo = ++espera
        val con = usb; usb = null; equipo = null; soltar()
        Motor.estado.apply { fase = Fase.SIN_ADAPTADOR; codigo = 0; ip = null; internet = null; redes = emptyList() }; Motor.avisar()
        Motor.trabajo.execute { Motor.apagar(false); con?.close(); guardado.sucio = null; Motor.enPrincipal { esperarRegreso(null, yo, 0, true) } }
    }

    private fun esperarRegreso(viejo: String?, yo: Int, t: Int, puertoListo: Boolean) {
        if (yo != espera || terminando) return
        if (simulador > 0) { mano.postDelayed({ if (yo == espera) abrirSimulador() }, 6000); return }
        val h = Usb.buscar(this); var listo = puertoListo; var nombre = viejo
        if (h == null) { nombre = null; if (t >= 20_000) { terminar(reiniciar = false, porPersona = false); return } }
        else if (h.equipo.deviceName != viejo) {
            Motor.anotar("el adaptador volvió a los $t ms"); Adaptador.revisar(false)
            // Si falta el permiso se espera un rato a que la persona conteste
            mano.postDelayed({ if (yo == espera && equipo == null) terminar(reiniciar = false, porPersona = false) }, 120_000)
            return
        }
        else if (t >= 10_000) { Motor.anotar("no se reinició: se intenta arrancar así"); abrir(h.equipo); return }
        else if (t >= 5_000 && !listo) { listo = true; Motor.trabajo.execute { conPuerto(h.equipo) { con, _ -> Motor.reiniciarPuerto(con.fileDescriptor) } } }
        mano.postDelayed({ esperarRegreso(nombre, yo, t + 250, listo) }, 250)
    }

    private var terminando = false
    private fun terminar(reiniciar: Boolean, porPersona: Boolean) {
        if (terminando) return
        // El adaptador ya no volvió, pero todo sigue por la VPN con el internet del teléfono: el servicio se queda
        if (!porPersona && Puente.activo) { recuperando = false; espera++; val con = usb; usb = null; equipo = null; Motor.trabajo.execute { Motor.apagar(reiniciar); con?.close(); guardado.sucio = null }; Motor.estado.apply { fase = if (Usb.buscar(this@DriverService) != null) Fase.APAGADO else Fase.SIN_ADAPTADOR; codigo = 0; redes = emptyList(); this.ip = null; internet = null }; Motor.avisar(); notificar(); return }
        if (porPersona) { Puente.adios = true; Puente.salir("la persona apagó") }
        terminando = true; recuperando = false; espera++; Repetidor.cerrar()
        val con = usb; usb = null; soltar(true)
        if (reiniciar) Motor.apagadoEn = SystemClock.elapsedRealtime()
        Motor.trabajo.execute {
            Motor.apagar(reiniciar)
            con?.close(); guardado.sucio = null
            Motor.enPrincipal {
                val e = Motor.estado
                if (porPersona) { e.fase = Fase.APAGADO; e.codigo = 0 }
                else if (e.fase != Fase.APAGADO || e.codigo == DESCONECTADO) { e.fase = if (Usb.buscar(this) != null) Fase.APAGADO else Fase.SIN_ADAPTADOR; e.codigo = 0 }
                e.redes = emptyList(); e.ip = null; e.internet = null
                equipo = null
                Motor.avisar()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        com.lalocf.wifidriver.red.Pareja.atender("servicio", false); Grabacion.cerrar(); Avisos.olvidar()
        Motor.dejar(alCambiar)
        unregisterReceiver(desconexion)
        Motor.alCambiarRed = null; Motor.alCambiarRed6 = null; Motor.alApagarse = null; Motor.preparaSocket = null; Suma.parar(); Fila.parar(); val app = applicationContext; mano.postDelayed({ FiltroService.ajustar(app) }, 500); if (actual === this) actual = null
        super.onDestroy()
    }

    // ---- notificación ----
    private fun abrirEn(t: String) = PendingIntent.getActivity(this, 1000 + (t.hashCode() and 0xffff), Intent(this, Principal::class.java).setAction(Principal.LLEVA).putExtra("lleva", t).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun abrirApp() = PendingIntent.getActivity(this, 0, Intent(this, Principal::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    private fun aviso(): Notification {
        val e = Motor.estado
        val texto = if (Puente.activo) "Sigues por ${Vpn.actual?.nombre ?: "tu VPN"} con ${Puente.nombre()}" else when (e.fase) {
            Fase.EN_LINEA -> Juego.nombre(this)?.let { "Jugando $it, lo demás cede" } ?: "Conectado a ${e.red}"
            Fase.CONECTANDO, Fase.VERIFICANDO, Fase.PIDIENDO_IP -> "Conectando a ${e.red}"
            Fase.REPARTE -> "Repartiendo internet en «${Repetidor.nombreEnUso}»"
            Fase.PERDIDO -> "Volviendo a conectar a ${e.red}"
            Fase.CARGANDO, Fase.CAMBIANDO_MODO -> "Preparando el adaptador"
            Fase.RECUPERANDO -> "Reiniciando el adaptador"
            Fase.SIN_ADAPTADOR -> "Esperando al adaptador"
            Fase.SIN_PERMISO -> "Toca para dar permiso al adaptador"
            else -> "Adaptador listo"
        }
        val parar = PendingIntent.getService(this, 1, Intent(this, DriverService::class.java).setAction(PARAR), PendingIntent.FLAG_IMMUTABLE)
        val datos = if (e.fase == Fase.EN_LINEA && Ajustes.velocidadEnAviso && mt > 0) "Bajada ${com.lalocf.wifidriver.ui.velocidad(e.bajadaPs)}  ·  Subida ${com.lalocf.wifidriver.ui.velocidad(e.subidaPs)}" else null
        return Notification.Builder(this, CANAL).setSmallIcon(R.drawable.ic_antena).setContentTitle(texto).setContentText(datos).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentIntent(abrirApp()).setColor(com.lalocf.wifidriver.ui.Color.VERDE).setSubText(if (Perfil.actual == Perfil.NORMAL) null else Perfil.nombres[Perfil.actual])
            .addAction(Notification.Action.Builder(null, "Apagar", parar).build()).apply { if (e.fase == Fase.EN_LINEA && Suma.reparte) addAction(Notification.Action.Builder(null, "Invertir internet", PendingIntent.getService(this@DriverService, 2, Intent(this@DriverService, DriverService::class.java).setAction(INVERTIR), PendingIntent.FLAG_IMMUTABLE)).build()) }.build()
    }

    private fun notificar() { if (enPrimerPlano && !terminando) getSystemService(NotificationManager::class.java).notify(1, aviso()) }

    companion object {
        const val CANAL = "driver"
        const val INTRUSOS = "intrusos"
        const val VIGILADOS = "vigilados"
        const val VUELO = "vuelo"
        const val PARAR = "parar"
        const val INVERTIR = "invertir"
        const val SIMULADOR = "simulador"
        const val SIN_VPN = 100

        /** El servicio que está corriendo, si hay. */
        var actual: DriverService? = null
            private set

        /** E_UNPLUGGED en drv.h */
        const val DESCONECTADO = 4

        fun direccion(v: Int): InetAddress = InetAddress.getByAddress(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v ushr 24).toByte()))

        fun dispositivo(i: Intent): UsbDevice? =
            if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(UsbManager.EXTRA_DEVICE)

        fun encender(c: Context, d: UsbDevice) {
            // Ya en marcha se le entrega directo: desde segundo plano Android no deja volver a iniciarlo
            actual?.let { if (it.enPrimerPlano && !it.terminando) { it.abrir(d); return } }
            val i = Intent(c, DriverService::class.java).putExtra(UsbManager.EXTRA_DEVICE, d)
            c.startForegroundService(i)
        }
        fun apagar(c: Context) { runCatching { c.startService(Intent(c, DriverService::class.java).setAction(PARAR)) } }
    }
}
