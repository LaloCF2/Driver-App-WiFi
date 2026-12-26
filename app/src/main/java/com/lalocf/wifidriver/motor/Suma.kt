package com.lalocf.wifidriver.motor

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.ParcelFileDescriptor
import android.os.SystemClock

/**
 * Usa a la vez el adaptador y el internet propio del teléfono. Android no deja juntar dos redes en una sola
 * conexión, así que se reparten las conexiones: una app que abre varias a la vez va por los dos lados.
 */
object Suma {
    private var cm: ConnectivityManager? = null; private var oyente: ConnectivityManager.NetworkCallback? = null
    @Volatile var red: Network? = null; private set
    var encendida get() = Mem.b("suma", false); set(v) { Mem.pon("suma", v); aplicar() }
    var conDatos get() = Mem.b("sumaDatos", false); set(v) { Mem.pon("sumaDatos", v); parar(); aplicar() }
    var apps: Set<String> get() = Mem.lista("sumaApps"); set(v) { Mem.pon("sumaApps", v); pesar() }
    private var kbps = 0f; private var antes = 0L; private var t = 0L; var porSegundo = 0L; private set

    /** Con el adaptador en línea. */
    fun aplicar() {
        val s = DriverService.actual; if (!encendida || s == null || Motor.estado.fase != Fase.EN_LINEA) { parar(); return }
        if (oyente != null) { pesar(); return }
        val c = s.getSystemService(ConnectivityManager::class.java); cm = c; kbps = 0f
        Motor.preparaSocket = { fd -> val n = red; val d = DriverService.actual; n != null && d != null && d.protect(fd) && runCatching { ParcelFileDescriptor.fromFd(fd).use { n.bindSocket(it.fileDescriptor) } }.isSuccess }
        val o = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { red = n; Motor.anotar("suma: hay otra red, $n"); Motor.enPrincipal { pesar() } }
            override fun onLost(n: Network) { if (red == n) { red = null; Motor.anotar("suma: se fue la otra red"); Motor.enPrincipal { pesar() } } }
        }
        oyente = o; val r = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).addTransportType(if (conDatos) NetworkCapabilities.TRANSPORT_CELLULAR else NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching { c.requestNetwork(r, o) }.onFailure { Motor.anotar("suma: $it"); oyente = null; Motor.preparaSocket = null }
    }
    fun parar() { oyente?.let { o -> runCatching { cm?.unregisterNetworkCallback(o) }; Motor.preparaSocket = null }; oyente = null; red = null; Motor.sumar(IntArray(0), 1, 0) }

    /** Cada lado recibe conexiones según lo que puede. */
    private fun pesar() {
        val n = red; val s = DriverService.actual; if (n == null || s == null || !encendida) { Motor.sumar(IntArray(0), 1, 0); return }
        val dice = cm?.getNetworkCapabilities(n)?.linkDownstreamBandwidthKbps ?: 0
        val uid = apps.mapNotNull { k -> runCatching { s.packageManager.getApplicationInfo(k, 0).uid }.getOrNull() }.toIntArray()
        Motor.sumar(uid, Capacidad.baja, maxOf(kbps.toInt(), minOf(dice, 40_000), 5_000))
    }
    fun segundo() {
        if (oyente == null) { porSegundo = 0; return }
        val v = Motor.cuentasSuma(); val h = SystemClock.elapsedRealtime(); val total = v[0] + v[1]; if (t > 0 && total >= antes) porSegundo = (total - antes) * 1000 / (h - t).coerceAtLeast(1); antes = total; t = h
        kbps = maxOf(kbps * .999f, porSegundo * .008f); if (h / 1000 % 10 == 0L) pesar()
    }
    /** Las dos redes salen por el mismo router: sirve poco, porque comparten el mismo internet. */
    fun mismoRouter(): Boolean { val n = red ?: return false; val p = cm?.getLinkProperties(n)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway?.hostAddress; return p != null && p == Motor.estado.ip?.let { Ip.texto(it.puerta) } }
}
