package com.lalocf.wifidriver.red

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import com.lalocf.wifidriver.motor.canalDe
import java.net.Inet4Address

enum class Transporte { NINGUNO, WIFI, CABLE, MOVIL, OTRA }

/** Todo lo que se puede saber de la red por la que sale el teléfono cuando el adaptador no está. */
class Enlace(
    val transporte: Transporte,
    val nombre: String?,          // nombre de la red Wi-Fi; null si no se pudo leer
    val senal: Int,               // dBm, 0 si no aplica
    val velocidadMbps: Int,       // enlace negociado, 0 si no se sabe
    val frecuencia: Int,          // MHz, 0 si no aplica
    val generacion: Int,          // 4/5/6/7, 0 si no se sabe
    val ip: String?,
    val puerta: String?,
    val dns: List<String>,
    val faltaPermiso: Boolean,    // Wi-Fi sin permiso para leer el nombre
) {
    val barras: Int get() = when { senal == 0 -> 0; senal >= -55 -> 4; senal >= -65 -> 3; senal >= -75 -> 2; senal >= -85 -> 1; else -> 0 }
    val canal: Int get() = if (frecuencia > 0) canalDe(frecuencia) else 0
    val banda: String get() = if (frecuencia > 3000) "5 GHz" else if (frecuencia > 0) "2.4 GHz" else ""
}

object Enlaces {
    /** El Wi-Fi propio del teléfono, aunque las apps vayan por el adaptador. */
    @Suppress("DEPRECATION") fun wifi(c: Context): Pair<android.net.Network, Enlace>? { val cm = c.getSystemService(ConnectivityManager::class.java); return cm.allNetworks.firstOrNull { n -> cm.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true }?.let { it to leer(c, it) } }
    /** Con [cual], esa red aunque el teléfono esté saliendo por otra. */
    fun leer(c: Context, cual: android.net.Network? = null): Enlace {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val net = cual ?: cm.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        val lp = net?.let { cm.getLinkProperties(it) }
        val t = when {
            caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> Transporte.NINGUNO
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transporte.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transporte.CABLE
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transporte.MOVIL
            else -> Transporte.OTRA
        }
        val ip = lp?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        val puerta = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        val dns = lp?.dnsServers.orEmpty().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }

        var ssid: String? = null; var senal = 0; var vel = 0; var freq = 0; var gen = 0; var falta = false
        if (t == Transporte.WIFI) {
            val info = (if (Build.VERSION.SDK_INT >= 29) caps?.transportInfo as? android.net.wifi.WifiInfo else null)
                ?: @Suppress("DEPRECATION") c.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
            info?.let {
                senal = it.rssi; vel = it.linkSpeed.coerceAtLeast(0); freq = it.frequency
                // La forma nueva tapa el nombre; la de antes lo da si hay permiso
                val s = (it.ssid?.takeIf { n -> n != "<unknown ssid>" } ?: @Suppress("DEPRECATION") c.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid)?.trim('"'); ssid = if (s.isNullOrEmpty() || s == "<unknown ssid>" || s == "0x") null else s
                if (ssid == null) falta = true
                if (Build.VERSION.SDK_INT >= 30) gen = when (it.wifiStandard) { 4 -> 4; 5 -> 5; 6, 7 -> 6; 8 -> 7; else -> 0 }
            }
        }
        return Enlace(t, ssid, senal, vel, freq, gen, ip, puerta, dns, t == Transporte.WIFI && falta)
    }
}
