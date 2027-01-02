package com.lalocf.wifidriver.motor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.lalocf.wifidriver.Principal
import com.lalocf.wifidriver.R
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * El bloqueo de anuncios cuando no está el adaptador. Es una VPN que solo atiende las preguntas de nombres:
 * lo demás sigue directo por el Wi-Fi o los datos del teléfono, a la misma velocidad de siempre.
 */
class FiltroService : VpnService() {
    @Volatile private var tubo: ParcelFileDescriptor? = null
    /** Las apps que pasan por aquí completas porque en esta red tienen freno o no salen. Vacío: solo se atienden los nombres. */
    @Volatile private var apps: Set<String> = emptySet()
    /** Todo el teléfono sale por la VPN de la persona, sin adaptador. */
    @Volatile private var vpn = false
    private val segundero = object : Runnable { override fun run() { if (!vpn || tubo == null) return; Vpn.segundo(); Extras.tambien(); mano.postDelayed(this, 1000) } }
    private val todo get() = vpn || apps.isNotEmpty()
    private val mano = Handler(Looper.getMainLooper()); private val ex = Executors.newFixedThreadPool(8) { Thread(it, "dns").apply { isDaemon = true } }
    private val latido = object : Runnable { override fun run() { Filtro.latido(); Horarios.revisar(); Enfoque.revisar(); mano.postDelayed(this, 10_000) } }

    override fun onCreate() { super.onCreate(); actual = this; Ajustes.iniciar(this); Filtro.iniciar(this) }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == PARAR) { cerrar(); return START_NOT_STICKY }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CANAL, "Bloqueo sin adaptador", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        runCatching { if (Build.VERSION.SDK_INT >= 34) startForeground(7, aviso(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) else startForeground(7, aviso()) }.onFailure { Motor.anotar("filtro sin adaptador, primer plano: $it") }
        // Si mientras arrancaba el adaptador ya se puso en línea, abrir otra VPN lo dejaría sin internet
        if (DriverService.actual?.conTunel == true) { cerrar(); return START_NOT_STICKY }
        if (tubo == null) abrir()
        return START_STICKY
    }
    private fun abrir() {
        apps = Filtro.controladas().keys.filter { runCatching { packageManager.getApplicationInfo(it, 0) }.isSuccess }.toSet()
        vpn = quiereVpn(); if (todo) Motor.preparaSocket = { protect(it) }
        val t = runCatching { if (vpn) Builder().setSession("Tu VPN").setMtu(1400).addAddress(YO, 32).addDnsServer(DNS).addRoute("0.0.0.0", 0).apply {
            Ajustes.fuera.forEach { a -> runCatching { addDisallowedApplication(a) } }; setBlocking(true); if (Build.VERSION.SDK_INT >= 29) setMetered(false)
        }.setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, Principal::class.java), PendingIntent.FLAG_IMMUTABLE)).establish() else if (apps.isNotEmpty()) Builder().setSession("Control de apps").setMtu(1500).addAddress(YO, 32).addDnsServer(DNS).addRoute("0.0.0.0", 0).apply {
            // Solo entran las que tienen algo puesto; las demás ni pasan por aquí
            apps.forEach { a -> runCatching { addAllowedApplication(a) } }; setBlocking(true); if (Build.VERSION.SDK_INT >= 29) setMetered(false)
        }.setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, Principal::class.java), PendingIntent.FLAG_IMMUTABLE)).establish() else Builder().setSession("Bloqueo de anuncios").setMtu(1500).addAddress(YO, 32).addDnsServer(DNS).addRoute(DNS, 32).apply {
            // Los DNS cifrados más usados también entran, para contestarles que no y que las apps usen el normal
            listOf("1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4", "9.9.9.9", "149.112.112.112", "94.140.14.14", "94.140.15.15").forEach { addRoute(it, 32) }
            allowFamily(android.system.OsConstants.AF_INET6); allowBypass(); runCatching { addDisallowedApplication(packageName) }; setBlocking(true); if (Build.VERSION.SDK_INT >= 29) setMetered(false)
        }.setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, Principal::class.java), PendingIntent.FLAG_IMMUTABLE)).establish() }.onFailure { Motor.anotar("filtro sin adaptador: $it") }.getOrNull()
        if (t == null) { cerrar(); return }
        tubo = t; if (todo) { Motor.casa(Presenta.entero(YO), 32); Motor.telefono(t.fd) }; Filtro.revisarDnsPrivado(); mano.removeCallbacks(latido); mano.post(latido); Motor.anotar(if (vpn) "tu VPN sin el adaptador: encendida" else if (apps.isEmpty()) "bloqueo de anuncios sin el adaptador: encendido" else "control de ${apps.size} apps sin el adaptador: encendido"); thread(name = "filtro") { leer(t) }; if (vpn) { Vpn.aplicar(); mano.removeCallbacks(segundero); mano.postDelayed(segundero, 1000) }; Motor.avisar()
    }
    private fun leer(t: ParcelFileDescriptor) {
        val e = FileInputStream(t.fileDescriptor); val s = FileOutputStream(t.fileDescriptor); val b = ByteArray(2048)
        fun contestar(r: ByteArray) { runCatching { synchronized(s) { s.write(r) } } }
        while (tubo === t) {
            val n = runCatching { e.read(b) }.getOrDefault(-1); if (n < 0) break; if (n < 28) continue
            val r = Motor.revisarPaquete(b, n); if (r != null) { if (r.isNotEmpty()) contestar(r); continue }
            if (b[0].toInt() ushr 4 != 4) continue
            val h = (b[0].toInt() and 15) * 4; val nombre = b[9].toInt() == 17 && n >= h + 20 && b[h + 2].toInt() == 0 && b[h + 3].toInt() == 53
            if (!nombre) { if (todo) Motor.telefonoSale(b, n); continue }
            if (vpn && Motor.telefonoSale(b, n, true)) continue        // con la VPN lista, los nombres también se preguntan por ella
            val q = b.copyOf(n); ex.execute { preguntar(q.copyOfRange(h + 8, n))?.let { d -> Motor.respuestaDns(q, n, d, d.size)?.let(::contestar) } }
        }
        if (tubo === t) mano.post { cerrar() }
    }
    /** Al DNS que escogió la persona o al de la red en la que está. Si uno no contesta, al siguiente. */
    private fun preguntar(q: ByteArray): ByteArray? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val v = Ajustes.dnsElegidos().map { InetAddress.getByName(it) }.ifEmpty { cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty() }.ifEmpty { listOf(InetAddress.getByName("1.1.1.1")) }
        for (x in v.take(3)) runCatching { DatagramSocket().use { s -> protect(s); s.soTimeout = 2500; s.send(DatagramPacket(q, q.size, x, 53)); val r = DatagramPacket(ByteArray(1900), 1900); while (true) { s.receive(r); if (r.length > 11 && r.data[0] == q[0] && r.data[1] == q[1]) return r.data.copyOf(r.length) } } }
        return null
    }
    private fun soltarTubo() { val t = tubo; tubo = null; if (todo) { val era = vpn; vpn = false; Motor.telefono(-1); if (era) Vpn.aplicar(); if (DriverService.actual?.conTunel != true) Motor.preparaSocket = null }; runCatching { t?.close() } }
    private fun cerrar() { mano.removeCallbacks(latido); soltarTubo(); runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }; stopSelf(); Motor.avisar() }
    override fun onRevoke() { Motor.anotar("otra VPN tomó el lugar del bloqueo sin adaptador"); cerrar() }
    override fun onDestroy() { soltarTubo(); ex.shutdownNow(); if (actual === this) actual = null; super.onDestroy() }
    /** Un aviso suelto, cuando no está el adaptador para darlo. */
    fun avisar(t: String, x: String) { if (Perfil.callado || Avisos.callado()) return; val m = getSystemService(NotificationManager::class.java); m.createNotificationChannel(NotificationChannel("lugar", "Tu VPN", NotificationManager.IMPORTANCE_DEFAULT)); m.notify(78, Notification.Builder(this, "lugar").setSmallIcon(R.drawable.ic_escudo).setContentTitle(t).setContentText(x).setStyle(Notification.BigTextStyle().bigText(x)).setAutoCancel(true).setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, Principal::class.java), PendingIntent.FLAG_IMMUTABLE)).build()) }
    private fun aviso() = Notification.Builder(this, CANAL).setSmallIcon(R.drawable.ic_escudo).setContentTitle(if (quiereVpn()) "Tu teléfono va por ${Vpn.actual?.nombre}" else Filtro.controladas().size.let { if (it == 0) "Bloqueando anuncios" else if (it == 1) "1 app controlada en ${Donde.nombre()}" else "$it apps controladas en ${Donde.nombre()}" }).setOngoing(true).setShowWhen(false).setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, Principal::class.java), PendingIntent.FLAG_IMMUTABLE)).build()

    companion object {
        private const val CANAL = "filtro"; private const val PARAR = "parar"; private const val YO = "10.111.222.1"; private const val DNS = "10.111.222.2"
        var actual: FiltroService? = null; private set
        val encendido get() = actual?.tubo != null
        private fun quiereVpn() = Vpn.sinAdaptador && Vpn.puesta && Vpn.lista.isNotEmpty()
        val conVpn get() = actual?.let { it.tubo != null && it.vpn } == true
        val controlando get() = actual?.let { it.tubo != null && it.apps.isNotEmpty() } == true
        /** Lo prende o lo apaga según lo que toque ahora: con el adaptador en línea lo hace el propio adaptador. */
        fun ajustar(c: Context) {
            val a = c.applicationContext; val apps = Filtro.controladas().keys; val quiere = (quiereVpn() || apps.isNotEmpty() || Filtro.sinAdaptador && Filtro.hayListas()) && Donde.clave.isNotEmpty() && DriverService.actual?.conTunel != true && runCatching { prepare(a) == null }.getOrDefault(false)
            val s = actual; if (quiere && s?.tubo != null) {
                val v = apps.filter { runCatching { a.packageManager.getApplicationInfo(it, 0) }.isSuccess }.toSet(); val q = quiereVpn(); if (v == s.apps && q == s.vpn) return
                s.soltarTubo(); if (!q && v.isEmpty() && !(Filtro.sinAdaptador && Filtro.hayListas())) s.cerrar() else { s.abrir(); s.getSystemService(NotificationManager::class.java).notify(7, s.aviso()) }; return
            }
            if (quiere == encendido) return
            runCatching { if (quiere) a.startForegroundService(Intent(a, FiltroService::class.java)) else actual?.cerrar() }.onFailure { Motor.anotar("bloqueo sin adaptador: $it") }
        }
        fun soltar() { actual?.cerrar() }
    }
}

/** Al encender el teléfono o actualizar la app, el bloqueo sin adaptador vuelve solo. */
class Arranque : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) { Ajustes.iniciar(c); Filtro.iniciar(c); FiltroService.ajustar(c) } }
}
