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
import com.lalocf.wifidriver.MainActivity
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
    private val alCambiar: () -> Unit = { if (Motor.estado.fase != ultimaFase) { ultimaFase = Motor.estado.fase; notificar() } }

    private val desconexion = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val d = dispositivo(i) ?: return
            if (d.deviceName == equipo?.deviceName) terminar(reiniciar = false, porPersona = false)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val f = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(desconexion, f, RECEIVER_NOT_EXPORTED) else registerReceiver(desconexion, f)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CANAL, "Adaptador en uso", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        Motor.escuchar(alCambiar)
        Motor.alCambiarRed = { tunel(it) }
        // Si falló, se le pide al chip que se reinicie para que el siguiente intento empiece limpio
        Motor.alApagarse = { terminar(reiniciar = Motor.estado.codigo != DESCONECTADO, porPersona = false) }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == PARAR) { terminar(reiniciar = true, porPersona = true); return START_NOT_STICKY }
        if (BuildConfig.DEBUG && i?.hasExtra(SIMULADOR) == true) {
            startForeground(1, aviso())
            Motor.fase(Fase.CARGANDO)
            Motor.trabajo.execute { Motor.encenderSimulador(i.getIntExtra(SIMULADOR, 0), assets) }
            return START_NOT_STICKY
        }
        val d = i?.let { dispositivo(it) }
        if (d == null || !Usb.manager(this).hasPermission(d)) { stopSelf(); return START_NOT_STICKY }
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, aviso(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(1, aviso())
        }.onFailure { Motor.anotar("servicio en primer plano: $it") }
        if (equipo == null) abrir(d)
        return START_NOT_STICKY
    }

    private fun abrir(d: UsbDevice) {
        equipo = d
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
            usb = con
            if (!Motor.encender(con.fileDescriptor, e, Usb.esDw(d), assets)) {
                con.close(); usb = null
                fallo()
            }
        }
    }

    private fun fallo() = Motor.enPrincipal { Motor.estado.fase = Fase.APAGADO; Motor.estado.codigo = 1; Motor.avisar(); terminar(reiniciar = false, porPersona = false) }

    private fun tunel(ip: Ip?) {
        if (ip != null && ip.igual(activa)) { probarInternet(); return }
        activa = ip
        if (ip == null) {
            despierto?.let { if (it.isHeld) it.release() }; despierto = null
            Motor.trabajo.execute { Motor.tunel(-1) }
            return
        }
        val fd = runCatching {
            Builder().setSession("WiFi Driver").setMtu(ip.mtu)
                .addAddress(direccion(ip.direccion), ip.prefijo)
                .addRoute("0.0.0.0", 0)
                .apply {
                    val dns = listOf(ip.dns1, ip.dns2).filter { it != 0 }
                    if (dns.isEmpty()) addDnsServer("1.1.1.1") else dns.forEach { addDnsServer(direccion(it)) }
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
        mano.postDelayed({ redPropia(ip)?.let { setUnderlyingNetworks(arrayOf(it)) } }, 400)
        mano.postDelayed({ probarInternet() }, 900)
    }

    private fun redPropia(ip: Ip): Network? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val mia = direccion(ip.direccion)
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
            var texto = "Conectado, pero sin salida a internet"
            for (vuelta in 1..4) {
                if (activa !== para) return@thread
                val t = SystemClock.elapsedRealtime()
                val r = runCatching {
                    val red = redPropia(para)
                    val u = URL("https://connectivitycheck.gstatic.com/generate_204")
                    ((red?.openConnection(u) ?: u.openConnection()) as HttpURLConnection).run {
                        connectTimeout = 5000; readTimeout = 5000; useCaches = false; instanceFollowRedirects = false
                        try { responseCode } finally { disconnect() }
                    }
                }
                val ms = SystemClock.elapsedRealtime() - t
                Motor.anotar("prueba de internet $vuelta: ${r.getOrNull() ?: r.exceptionOrNull()} en $ms ms")
                if (r.getOrNull() == 204) { texto = "Internet funcionando, $ms ms"; break }
                if (r.getOrNull() != null) { texto = "La red pide iniciar sesión en una página"; break }
                Thread.sleep(1500)
            }
            Motor.enPrincipal { if (activa === para) { Motor.estado.internet = texto; Motor.avisar() } }
        }
    }

    /** Android la apaga si la persona prende otra VPN. */
    override fun onRevoke() { Motor.anotar("otra VPN tomó el control"); Motor.desconectar() }

    private var terminando = false
    private fun terminar(reiniciar: Boolean, porPersona: Boolean) {
        if (terminando) return
        terminando = true
        val con = usb; usb = null; activa = null
        despierto?.let { if (it.isHeld) it.release() }; despierto = null
        if (reiniciar) Motor.apagadoEn = SystemClock.elapsedRealtime()
        Motor.trabajo.execute {
            Motor.apagar(reiniciar)
            con?.close()
            Motor.enPrincipal {
                val e = Motor.estado
                if (porPersona) { e.fase = Fase.APAGADO; e.codigo = 0 }
                else if (e.fase != Fase.APAGADO || e.codigo == DESCONECTADO) { e.fase = Fase.SIN_ADAPTADOR; e.codigo = 0 }
                e.redes = emptyList(); e.ip = null; e.internet = null
                equipo = null
                Motor.avisar()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        Motor.dejar(alCambiar)
        unregisterReceiver(desconexion)
        Motor.alCambiarRed = null; Motor.alApagarse = null
        super.onDestroy()
    }

    // ---- notificación ----
    private fun abrirApp() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    private fun aviso(): Notification {
        val e = Motor.estado
        val texto = when (e.fase) {
            Fase.EN_LINEA -> "Conectado a ${e.red}"
            Fase.CONECTANDO, Fase.VERIFICANDO, Fase.PIDIENDO_IP -> "Conectando a ${e.red}"
            Fase.PERDIDO -> "Volviendo a conectar a ${e.red}"
            Fase.CARGANDO -> "Preparando el adaptador"
            else -> "Adaptador listo"
        }
        val parar = PendingIntent.getService(this, 1, Intent(this, DriverService::class.java).setAction(PARAR), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CANAL).setSmallIcon(R.drawable.ic_antena).setContentTitle(texto).setOngoing(true)
            .setContentIntent(abrirApp()).setColor(0xFF39D353.toInt())
            .addAction(Notification.Action.Builder(null, "Apagar", parar).build()).build()
    }

    private fun notificar() { if (equipo != null && !terminando) getSystemService(NotificationManager::class.java).notify(1, aviso()) }

    companion object {
        const val CANAL = "driver"
        const val PARAR = "parar"
        const val SIMULADOR = "simulador"
        const val SIN_VPN = 100

        /** E_UNPLUGGED en drv.h */
        const val DESCONECTADO = 4

        fun direccion(v: Int): InetAddress = InetAddress.getByAddress(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v ushr 24).toByte()))

        fun dispositivo(i: Intent): UsbDevice? =
            if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(UsbManager.EXTRA_DEVICE)

        fun encender(c: Context, d: UsbDevice) {
            val i = Intent(c, DriverService::class.java).putExtra(UsbManager.EXTRA_DEVICE, d)
            c.startForegroundService(i)
        }
        fun apagar(c: Context) { runCatching { c.startService(Intent(c, DriverService::class.java).setAction(PARAR)) } }
    }
}
