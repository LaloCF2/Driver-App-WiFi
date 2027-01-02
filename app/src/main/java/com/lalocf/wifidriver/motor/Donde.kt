package com.lalocf.wifidriver.motor

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import com.lalocf.wifidriver.red.Enlaces
import com.lalocf.wifidriver.red.Transporte

/**
 * Por cuál internet se está saliendo, con adaptador o sin él. La misma red cuenta igual de las dos formas: lo que
 * se le puso a «Casa» con el adaptador también vale cuando el teléfono entra a «Casa» con su propio Wi-Fi.
 */
object Donde {
    private lateinit var app: Context; private val mano = Handler(Looper.getMainLooper()); private var cm: ConnectivityManager? = null
    @Volatile var clave = ""; private set
    @Volatile var conAdaptador = false; private set
    /** El teléfono no tiene Wi-Fi, cable ni datos: el único internet es el del adaptador. */
    @Volatile var sinRedPropia = false; private set
    /** Falta el permiso para leer el nombre del Wi-Fi del teléfono. */
    @Volatile var sinNombre = false; private set
    val alCambiar = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    fun nombre(k: String = clave) = when { k.isEmpty() -> "Sin internet"; k == DATOS -> "Datos móviles"; k == CABLE -> "Cable de red"; k.startsWith("wifi:") -> k.substring(5); k.startsWith("puerta:") -> "Wi-Fi sin nombre"; else -> "Otra red" }
    fun deRed(ssid: String) = "wifi:$ssid"

    fun iniciar(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext; val m = app.getSystemService(ConnectivityManager::class.java); cm = m
        val pide = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        runCatching { m.registerNetworkCallback(pide, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) = pronto(); override fun onLost(n: Network) = pronto()
            override fun onLinkPropertiesChanged(n: Network, l: android.net.LinkProperties) = pronto()
        }) }
        // Al cerrarse nuestra propia VPN el Wi-Fi no cambia, pero sí cuál es la red de salida
        runCatching { m.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) = pronto(); override fun onLost(n: Network) = pronto() }) }
        // Con la app cerrada, Android la despierta al cambiar de red
        runCatching { m.registerNetworkCallback(pide, PendingIntent.getBroadcast(app, 9, Intent(app, CambioRed::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)) }
        pronto()
    }
    private val toca = Runnable { revisar() }; private var vacias = 0
    fun pronto(ms: Long = 700) { mano.removeCallbacks(toca); mano.postDelayed(toca, ms) }

    /** En el hilo principal. */
    fun revisar() {
        val m = cm ?: return; val e = Motor.estado; val on = e.fase == Fase.EN_LINEA && e.red.isNotEmpty()
        @Suppress("DEPRECATION") val sola = m.allNetworks.none { n -> m.getNetworkCapabilities(n)?.let { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) } == true }
        if (on) sinNombre = false
        val k = if (on) deRed(e.red) else deTelefono()
        // Hay red, pero Android todavía no dice por cuál se sale: pasa un instante al soltar el adaptador
        if (k.isNotEmpty()) vacias = 0 else if (!sola && ++vacias <= 5) return pronto(800)
        val otra = k != clave || on != conAdaptador; val ventana = sola != sinRedPropia
        clave = k; conAdaptador = on; sinRedPropia = sola
        if (ventana) DriverService.actual?.alCambiarVentana()
        if (!otra) return
        Motor.anotar("internet en uso: ${nombre()}${if (on) ", con el adaptador" else ""}"); if (k.isNotEmpty()) Filtro.mudar(k)
        Filtro.aplicar(); FiltroService.ajustar(app); alCambiar.forEach { it() }; Motor.avisar()
    }
    private fun deTelefono(): String {
        val x = runCatching { Enlaces.leer(app) }.getOrNull() ?: return ""; sinNombre = x.transporte == Transporte.WIFI && x.nombre == null
        return when (x.transporte) {
            Transporte.WIFI -> { val h = "huella ${x.puerta} ${x.dns.joinToString()}"; if (x.nombre != null) { if (Mem.s(h) != x.nombre) Mem.pon(h, x.nombre); deRed(x.nombre) } else Mem.s(h)?.let(::deRed) ?: "puerta:${x.puerta}" }        // en segundo plano Android no dice el nombre
            Transporte.CABLE -> CABLE; Transporte.MOVIL -> DATOS; Transporte.OTRA -> "otra"; Transporte.NINGUNO -> ""
        }
    }
    const val DATOS = "datos"; const val CABLE = "cable"
}
class CambioRed : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = Donde.pronto(300) }
