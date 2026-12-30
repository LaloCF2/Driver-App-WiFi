package com.lalocf.wifidriver.motor

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.ParcelFileDescriptor
import android.os.SystemClock

/**
 * Usa a la vez el adaptador y el internet propio del teléfono, sean dos internet distintos o la misma red dos veces.
 * Android no deja juntar dos redes en una sola conexión, así que se reparten las conexiones: cada nueva se va por el lado
 * menos cargado (suma.c), y una descarga que abre varias a la vez corre por los dos.
 */
object Suma {
    const val ADAPTADOR = 0; const val LOS_DOS = 1; const val TELEFONO = 2
    private var cm: ConnectivityManager? = null; private var oyente: ConnectivityManager.NetworkCallback? = null
    @Volatile var red: Network? = null; private set
    /** Por dónde salen las apps escogidas. */
    var camino get() = if (!Mem.b("suma", false)) ADAPTADOR else if (Mem.b("sumaSolo", false)) TELEFONO else LOS_DOS; set(v) { Mem.pon("sumaSolo", v == TELEFONO); Mem.pon("suma", v != ADAPTADOR); aplicar() }
    val encendida get() = camino != ADAPTADOR
    /** Una prueba en curso manda sobre lo escogido, y solo para esta app. */
    @Volatile private var prueba: Int? = null
    private val ahora get() = prueba ?: camino
    var conDatos get() = Mem.b("sumaDatos", false); set(v) { Mem.pon("sumaDatos", v); parar(); aplicar() }
    var apps: Set<String> get() = Mem.lista("sumaApps"); set(v) { Mem.pon("sumaApps", v); pesar() }
    /** Las conexiones de esta app solo se reparten mientras descarga: si no, al revisar el internet del adaptador contestaría el otro. */
    private val propia get() = com.lalocf.wifidriver.red.Descargas.activas.isNotEmpty()
    /** Ya hay otro internet y las descargas de aquí van por los dos. */
    fun sumandoAqui(paquete: String) = ahora == LOS_DOS && red != null && paquete in apps

    private var tope = 0f; private var antes = 0L; private var t = 0L
    /** Bytes por segundo del otro lado, y cuántas conexiones están pasando datos por cada uno. */
    var porSegundo = 0L; private set; var porTelefono = 0; private set; var porAdaptador = 0; private set
    val deAdaptador = Serie(120); val deTelefono = Serie(120)

    /** Con el adaptador en línea. */
    fun aplicar() {
        val s = DriverService.actual; if (ahora == ADAPTADOR || s == null || Motor.estado.fase != Fase.EN_LINEA) { parar(); return }
        if (oyente != null) { pesar(); return }
        val c = s.getSystemService(ConnectivityManager::class.java); cm = c; tope = 0f
        Motor.preparaSocket = { fd -> val n = red; val d = DriverService.actual; n != null && d != null && d.protect(fd) && runCatching { ParcelFileDescriptor.fromFd(fd).use { n.bindSocket(it.fileDescriptor) } }.isSuccess }
        val o = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { red = n; Motor.anotar("suma: hay otra red, $n"); Motor.enPrincipal { pesar() } }
            override fun onLost(n: Network) { if (red == n) { red = null; Motor.anotar("suma: se fue la otra red"); Motor.enPrincipal { pesar() } } }
        }
        oyente = o; val r = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).addTransportType(if (conDatos) NetworkCapabilities.TRANSPORT_CELLULAR else NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching { c.requestNetwork(r, o) }.onFailure { Motor.anotar("suma: $it"); oyente = null; Motor.preparaSocket = null }
    }
    fun parar() { oyente?.let { o -> val v = Motor.cuentasSuma(); if (v[3] > 0) Motor.anotar("suma: por el otro lado pasaron ${(v[0] + v[1]) / 1000} KB en ${v[3]} conexiones"); runCatching { cm?.unregisterNetworkCallback(o) }; Motor.preparaSocket = null }; oyente = null; red = null; porSegundo = 0; porTelefono = 0; porAdaptador = 0; Motor.sumar(IntArray(0), 1, 0, false) }
    /** En el hilo principal. Null: se regresa a lo escogido. */
    fun probar(c: Int?) { prueba = c; aplicar() }

    // ---- cuánto da cada lado ----
    private fun clave() = "sumaPeso_${Motor.estado.red}_${if (conDatos) "datos" else "wifi"}"
    /** Lo que se midió con cada lado solo, en Mbps. */
    fun medido(adaptador: Float, telefono: Float) { if (adaptador > 0 && telefono > 0) { Mem.pon(clave(), "${(adaptador * 1000).toInt()},${(telefono * 1000).toInt()}"); pesar() } }
    fun pesos(): Pair<Int, Int> {
        val m = Mem.s(clave())?.split(',')?.mapNotNull { it.toIntOrNull() }; val a = m?.getOrNull(0) ?: Capacidad.baja
        // Sin medir se cuentan iguales, salvo que el otro ya haya enseñado que da más
        return a.coerceAtLeast(500) to maxOf(m?.getOrNull(1) ?: a, tope.toInt()).coerceAtLeast(500)
    }
    private var puesto = ""
    private fun pesar() {
        val n = red; val s = DriverService.actual; if (n == null || s == null || ahora == ADAPTADOR) { puesto = ""; Motor.sumar(IntArray(0), 1, 0, false); return }
        val quienes = if (prueba != null) setOf(s.packageName) else if (propia) apps else apps - s.packageName
        val uid = quienes.mapNotNull { k -> runCatching { s.packageManager.getApplicationInfo(k, 0).uid }.getOrNull() }.distinct().toIntArray(); val (a, b) = pesos(); val k = "${uid.joinToString()} $a $b $ahora"; if (k == puesto) return
        puesto = k; Motor.sumar(uid, a, b, ahora == TELEFONO)
    }
    fun segundo() {
        deAdaptador.mas(Motor.estado.bajadaPs * 8 / 1e6f)
        if (oyente == null) { porSegundo = 0; deTelefono.mas(0f); return }
        val v = Motor.cuentasSuma(); val h = SystemClock.elapsedRealtime(); val total = v[0] + v[1]; if (t > 0 && total >= antes) porSegundo = (total - antes) * 1000 / (h - t).coerceAtLeast(1); antes = total; t = h; porTelefono = v[2].toInt(); porAdaptador = v[5].toInt()
        deTelefono.mas(porSegundo * 8 / 1e6f); tope = maxOf(tope * .9995f, porSegundo * .008f); pesar()
    }
    /** Los dos lados salen por el mismo módem. */
    fun mismoRouter(): Boolean { val n = red ?: return false; val p = cm?.getLinkProperties(n)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway?.hostAddress; return p != null && p == Motor.estado.ip?.let { Ip.texto(it.puerta) } }

    /** Las que casi siempre descargan o pasan video con varias conexiones. */
    private val TIPICAS = listOf("com.android.vending", "com.android.providers.downloads", "com.sec.android.app.samsungapps", "com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox", "com.brave.browser", "com.microsoft.emmx", "com.opera.browser", "youtube", "netflix", "disney", "primevideo", "avod", "hbomax", "wbd.stream", "paramount", "vix", "crunchyroll", "mega.privacy", "mediafire", "com.google.android.apps.docs", "com.dropbox", "telegram", "downloader", "download.manager", "idm.internet", "com.epicgames", "xbox", "steam", "plex", "kodi", "videolan", "mxtech")
    fun conviene(i: android.content.pm.ApplicationInfo) = TIPICAS.any { it in i.packageName }
}
