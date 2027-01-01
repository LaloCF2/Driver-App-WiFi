package com.lalocf.wifidriver.motor

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.lalocf.wifidriver.red.Descargas
import com.lalocf.wifidriver.red.Enlace
import com.lalocf.wifidriver.red.Enlaces
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/**
 * Por dónde sale el teléfono: por el adaptador, por su propio Wi-Fi, o por los dos a la vez, sean dos internet distintos o la misma red dos veces.
 * Android no deja juntar dos redes en una sola conexión, así que se reparten: cada nueva se va por el lado que tenga
 * lugar (suma.c), y una descarga que abre varias a la vez corre por los dos.
 */
object Suma {
    const val ADAPTADOR = 0; const val LOS_DOS = 1; const val TELEFONO = 2
    private val mano = Handler(Looper.getMainLooper())
    private var cm: ConnectivityManager? = null; private var oyente: ConnectivityManager.NetworkCallback? = null; private var candado: WifiManager.WifiLock? = null
    /** La red propia del teléfono, y cómo está. */
    @Volatile var red: Network? = null; private set
    @Volatile var enlace: Enlace? = null; private set
    @Volatile private var validada = false
    /** Las apps van directo por el Wi-Fi del teléfono y el adaptador espera de respaldo. */
    @Volatile var directo = false; private set
    /** Las apps que en este momento salen directo por el teléfono porque así se repartió. */
    @Volatile var aparte: Set<String> = emptySet(); private set
    /** Cada internet hace lo suyo, en vez de sumarse. */
    val reparte get() = camino == LOS_DOS && Reparto.encendido
    /** Lo que baja esta app sale por el teléfono: preguntarle al internet desde aquí no dice nada del adaptador. */
    val propiaFuera get() = red != null && (reparte && !cubre() && propia && Reparto.bajaTelefono)
    private fun cubre() = malas >= 2 || !validada

    /** Por dónde salen las apps. Al cambiarlo se cierra lo que iba bajando, para que cada app lo abra por el lado nuevo. */
    var camino get() = if (!Mem.b("suma", false)) ADAPTADOR else if (Mem.b("sumaSolo", false)) TELEFONO else LOS_DOS; set(v) = cambiar(v)
    val encendida get() = camino != ADAPTADOR
    /** Una prueba en curso manda sobre lo escogido, y solo para esta app. */
    @Volatile private var prueba: Int? = null
    private val ahora get() = prueba ?: camino
    var conDatos get() = Mem.b("sumaDatos", false); set(v) { Mem.pon("sumaDatos", v); parar(); aplicar() }
    /** Todas las apps, salvo bancos y [menos]; o solo las de [apps]. */
    var todas get() = Mem.b("sumaTodas", true); set(v) { Mem.pon("sumaTodas", v); pesar() }
    var apps: Set<String> get() = Mem.lista("sumaApps"); set(v) { Mem.pon("sumaApps", v); pesar() }
    var menos: Set<String> get() = Mem.lista("sumaMenos"); set(v) { Mem.pon("sumaMenos", v); pesar() }
    /** Si una app amontona sus descargas en un lado, se le cierra una para que la abra por el otro. */
    var empuja get() = Mem.b("sumaEmpuja", true); set(v) = Mem.pon("sumaEmpuja", v)
    /** Las conexiones de esta app solo se reparten mientras descarga: si no, al revisar el internet del adaptador contestaría el otro. */
    private val propia get() = Descargas.activas.isNotEmpty()
    /** Ya hay otro internet y las descargas de aquí van por los dos. */
    fun sumandoAqui(paquete: String) = ahora == LOS_DOS && !Reparto.encendido && red != null && (todas || paquete in apps)

    private var tope = 0f; private var antes = 0L; private var t = 0L
    /** Bytes por segundo del otro lado, y cuántas conexiones están pasando datos por cada uno. */
    var porSegundo = 0L; private set; var porTelefono = 0; private set; var porAdaptador = 0; private set
    val deAdaptador = Serie(120); val deTelefono = Serie(120)

    // ---- cambiar de camino ----
    /** Qué se está haciendo mientras se cambia, y cuánto lleva. Null: no se está cambiando. */
    @Volatile var paso: String? = null; private set
    @Volatile var avance = 0f; private set
    /** Si cada lado tuvo internet la última vez que se probó. */
    @Volatile var sirveAdaptador: Boolean? = null; private set
    @Volatile var sirveTelefono: Boolean? = null; private set
    private var cambio = 0; private var porMudar = false
    private fun cambiar(v: Int) {
        val era = camino; Mem.pon("sumaSolo", v == TELEFONO); Mem.pon("suma", v != ADAPTADOR); malas = 0; Fila.revisar()
        if (Motor.estado.fase != Fase.EN_LINEA || DriverService.actual == null) { aplicar(); return }
        val yo = ++cambio; Motor.anotar("camino: ${listOf("adaptador", "los dos", "Wi-Fi del teléfono")[v]}"); fun va(s: String?, f: Float) { if (yo == cambio) { paso = s; avance = f; Motor.enPrincipal { Motor.avisar() } } }
        va("Cerrando lo que iba por ${if (era == TELEFONO) "el Wi-Fi" else if (era == LOS_DOS) "los dos" else "el adaptador"}", .15f)
        porMudar = v == LOS_DOS; if (v == ADAPTADOR && era != ADAPTADOR) Motor.trabajo.execute { Motor.mudar(2) }
        aplicar()
        thread(name = "camino") {
            Thread.sleep(500)
            if (v != ADAPTADOR) { va(if (conDatos) "Buscando los datos móviles" else "Buscando el Wi-Fi del teléfono", .4f); var e = 0; while (yo == cambio && red == null && e++ < 100) Thread.sleep(100) }
            if (yo == cambio) { va("Probando el adaptador", .6f); sirveAdaptador = responde(false) }
            if (yo == cambio && v != ADAPTADOR) { va("Probando el ${if (conDatos) "internet" else "Wi-Fi"} del teléfono", .85f); sirveTelefono = red != null && responde(true); if (v == TELEFONO) { var e = 0; while (yo == cambio && !directo && sirveTelefono == true && e++ < 40) Thread.sleep(100) } }
            va("Listo", 1f); Thread.sleep(500); va(null, 1f)
        }
    }

    /** Con el adaptador en línea. */
    fun aplicar() {
        val s = DriverService.actual
        if (camino == ADAPTADOR && ahora == ADAPTADOR || s == null || Motor.estado.fase != Fase.EN_LINEA) { val era = directo || aparte.isNotEmpty(); parar(); if (era) s?.rehacerTunel(); return }
        if (oyente != null) { revisar(); pesar(); return }
        val c = s.getSystemService(ConnectivityManager::class.java); cm = c; tope = 0f
        Motor.preparaSocket = { fd -> val n = red; val d = DriverService.actual; n != null && d != null && d.protect(fd) && runCatching { ParcelFileDescriptor.fromFd(fd).use { n.bindSocket(it.fileDescriptor) } }.isSuccess }
        val o = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { red = n; validada = false; leer(); Motor.anotar("suma: hay otra red, $n"); Motor.enPrincipal { pesar(); DriverService.actual?.debajo() } }
            override fun onCapabilitiesChanged(n: Network, k: NetworkCapabilities) { if (n != red) return; val v = k.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED); if (v != validada) { validada = v; if (v) malas = 0; Motor.enPrincipal { revisar() } } }
            override fun onLinkPropertiesChanged(n: Network, l: android.net.LinkProperties) { if (n == red) leer() }
            override fun onLost(n: Network) { if (red == n) { red = null; enlace = null; validada = false; sirveTelefono = null; Motor.anotar("suma: se fue la otra red"); Motor.enPrincipal { revisar(); pesar(); DriverService.actual?.debajo() } } }
        }
        oyente = o; val r = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).addTransportType(if (conDatos) NetworkCapabilities.TRANSPORT_CELLULAR else NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching { c.requestNetwork(r, o) }.onFailure { Motor.anotar("suma: $it"); oyente = null; Motor.preparaSocket = null }
        // Como no es la red principal, Android duerme el Wi-Fi entre paquetes y se pone lento
        @Suppress("DEPRECATION") if (!conDatos) candado = runCatching { s.applicationContext.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wifidriver:suma").apply { setReferenceCounted(false); acquire() } }.getOrNull()
    }
    private fun leer() { val s = DriverService.actual ?: return; val n = red ?: return; enlace = runCatching { Enlaces.leer(s, n) }.getOrNull() }
    fun parar() {
        oyente?.let { o -> val v = Motor.cuentasSuma(); if (v[3] > 0) Motor.anotar("suma: por el otro lado pasaron ${(v[0] + v[1]) / 1000} KB en ${v[3]} conexiones"); runCatching { cm?.unregisterNetworkCallback(o) }; Motor.preparaSocket = null }
        runCatching { candado?.let { if (it.isHeld) it.release() } }; candado = null
        val habia = red != null; oyente = null; red = null; enlace = null; validada = false; directo = false; aparte = emptySet(); puesto = ""; porSegundo = 0; porTelefono = 0; porAdaptador = 0; Motor.sumar(IntArray(0), 1, 0, false); if (habia) DriverService.actual?.debajo()
    }
    /** En el hilo principal. Null: se regresa a lo escogido. */
    fun probar(c: Int?) { prueba = c; aplicar(); Fila.revisar() }

    // ---- el Wi-Fi al mando y el adaptador de respaldo ----
    private var malas = 0; private var mirando = false
    private fun revisar() {
        val bien = red != null && validada && malas < 2; val fuera = if (reparte && bien) Reparto.fuera else emptySet(); val si = bien && camino == TELEFONO
        // Si el que falla es el adaptador lo cubre [Relevo]; aquí solo se cuida el lado del teléfono
        if (reparte || aparte.isNotEmpty()) {
            if (si == directo && fuera == aparte) return
            val habia = aparte.isNotEmpty(); directo = si; aparte = fuera; Motor.anotar("reparto: ${fuera.size} apps por el teléfono"); DriverService.actual?.rehacerTunel()
            if (reparte && habia && !bien && paso == null) DriverService.actual?.avisar("${if (conDatos) "Tus datos se quedaron" else "Tu Wi-Fi se quedó"} sin internet", "El adaptador lo está cubriendo."); pesar(); Motor.avisar(); return
        }
        if (si == directo) return
        directo = si; Motor.anotar(if (si) "camino: las apps van directo por el teléfono" else "camino: el adaptador cubre al teléfono"); DriverService.actual?.rehacerTunel()
        if (camino == TELEFONO && paso == null) { val n = if (conDatos) "Tus datos" else "Tu Wi-Fi"; if (si) DriverService.actual?.avisar("Regresó ${n.replaceFirstChar(Char::lowercase)}", "Tus apps ya van otra vez por ahí.") else DriverService.actual?.avisar("$n se quedó sin internet", "El adaptador lo está cubriendo.") }
        pesar(); Motor.avisar()
    }
    /** Android tarda en notar que un Wi-Fi conectado ya no tiene internet, así que se le pregunta aparte. */
    private fun vigila() {
        if (mirando || red == null || paso != null) return
        mirando = true; thread(name = "respaldo") { val ok = responde(true) || (Thread.sleep(1500).let { responde(true) }); mirando = false; Motor.enPrincipal { sirveTelefono = ok; if (ok) malas = 0 else malas++; revisar(); pesar() } }
    }

    // ---- preguntar por un lado en particular ----
    private fun pide(host: String, ruta: String, porTelefono: Boolean): String {
        val s = Socket(); s.reuseAddress = true
        if (porTelefono) { val n = red ?: throw java.io.IOException("sin red"); if (DriverService.actual?.protect(s) != true) throw java.io.IOException("sin permiso"); n.bindSocket(s) }
        s.use {
            s.connect(InetSocketAddress(InetAddress.getAllByName(host).first { it is Inet4Address }, 443), 4000); s.soTimeout = 4000
            (((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(s, host, 443, true)) as SSLSocket).use { x ->
                x.sslParameters = x.sslParameters.apply { setEndpointIdentificationAlgorithm("HTTPS") }
                x.outputStream.write("GET $ruta HTTP/1.1\r\nHost: $host\r\nUser-Agent: WiFiDriver-Android\r\nConnection: close\r\n\r\n".toByteArray()); return x.inputStream.readBytes().decodeToString()
            }
        }
    }
    /** Cuánto tarda en contestar un lado, varias veces. Las que fallan no salen. Fuera del hilo principal. */
    fun tiempos(porTelefono: Boolean): List<Int> = (1..9).mapNotNull { val t = SystemClock.elapsedRealtime(); runCatching { pide("connectivitycheck.gstatic.com", "/generate_204", porTelefono) }.getOrNull()?.let { (SystemClock.elapsedRealtime() - t).toInt() } }.drop(1)
    private fun responde(porTelefono: Boolean) = runCatching { " 204" in pide("connectivitycheck.gstatic.com", "/generate_204", porTelefono).substringBefore('\r') }.onFailure { Motor.anotar("camino: ${if (porTelefono) "teléfono" else "adaptador"} no contesta, ${it.message}") }.getOrDefault(false)
    private fun salida(porTelefono: Boolean) = runCatching { Regex("(?m)^ip=(\\S+)").find(pide("www.cloudflare.com", "/cdn-cgi/trace", porTelefono))?.groupValues?.get(1) }.getOrNull()
    /** Los dos lados salen a internet con la misma dirección: casi seguro es el mismo internet. Null: no se sabe. No se guarda la dirección. */
    @Volatile var mismaSalida: Boolean? = null; private set
    /** Fuera del hilo principal. */
    fun compararSalidas() { val a = salida(false); val b = salida(true); mismaSalida = if (a == null || b == null) null else a == b }

    // ---- cuánto da cada lado ----
    private fun clave() = "sumaPeso_${Motor.estado.red}_${if (conDatos) "datos" else enlace?.let { it.nombre ?: it.puerta } ?: "wifi"}"
    /** Lo que se midió con cada lado solo, en Mbps. */
    fun medido(adaptador: Float, telefono: Float) { if (adaptador > 0 && telefono > 0) { Mem.pon(clave(), "${(adaptador * 1000).toInt()},${(telefono * 1000).toInt()}"); pesar() } }
    fun pesos(): Pair<Int, Int> {
        val m = Mem.s(clave())?.split(',')?.mapNotNull { it.toIntOrNull() }; val a = m?.getOrNull(0) ?: Capacidad.baja
        // Sin medir se cuentan iguales, salvo que el otro ya haya enseñado que da más
        return a.coerceAtLeast(500) to maxOf(m?.getOrNull(1) ?: a, tope.toInt()).coerceAtLeast(500)
    }
    private var puesto = ""
    private fun pesar() {
        val n = red; val s = DriverService.actual; val cubre = prueba == null && (malas >= 2 || camino == TELEFONO && !directo)
        if (n == null || s == null || ahora == ADAPTADOR || cubre) { puesto = ""; Motor.sumar(IntArray(0), 1, 0, false); return }
        if (reparte && prueba == null) {
            // Las apps apartadas ni pasan por aquí; lo de esta app sí, porque la VPN es suya
            val uid = if (propiaFuera) intArrayOf(android.os.Process.myUid()) else IntArray(0); val k = "reparto ${uid.size}"; if (k == puesto) return
            puesto = k; if (uid.isEmpty()) Motor.sumar(uid, 1, 0, false) else pesos().let { (a, b) -> Motor.sumar(uid, a, b, true) }; return
        }
        val yo = setOf(s.packageName); val menosDe = prueba == null && todas
        val quienes = if (prueba != null) yo else if (menosDe) menos + bancos(s) + (if (propia) emptySet() else yo) else if (propia) apps else apps - yo
        val uid = quienes.mapNotNull { k -> runCatching { s.packageManager.getApplicationInfo(k, 0).uid }.getOrNull() }.distinct().toIntArray(); val (a, b) = pesos(); val k = "${uid.joinToString()} $a $b $ahora $menosDe"; if (k == puesto) return
        puesto = k; Motor.sumar(uid, a, b, ahora == TELEFONO, menosDe)
        // Ya hay a dónde irse: lo que venía bajando por el adaptador se cierra y se reparte al abrirse otra vez
        if (porMudar && ahora == LOS_DOS) { porMudar = false; mano.postDelayed({ Motor.trabajo.execute { val v = Motor.mudar(1); if (v > 0) Motor.anotar("suma: $v descargas se reparten de nuevo") } }, 250) }
    }
    private var flojo = 0; private var mudo = 0L; private var empujones = 0; private var vuelta = 0; private var rx = 0L
    fun segundo() {
        deAdaptador.mas(Motor.estado.bajadaPs * 8 / 1e6f)
        if (oyente == null) { porSegundo = 0; deTelefono.mas(0f); return }
        val h = SystemClock.elapsedRealtime(); if (t > 0 && h - t in 0..399) return        // dos vueltas pegadas inflarían la cuenta
        val v = Motor.cuentasSuma(); val total = v[0] + v[1]
        // Yendo directo no pasa por la app: lo cuenta Android
        val pasa = directo || reparte && prueba == null; val x: Long = if (pasa) delTelefono() else 0L; if (pasa) { porSegundo = if (rx in 1..x) (x - rx) * 1000 / (h - t).coerceAtLeast(1) else 0 } else if (t > 0 && total >= antes) porSegundo = (total - antes) * 1000 / (h - t).coerceAtLeast(1)
        rx = x; antes = total; t = h; porTelefono = v[2].toInt(); porAdaptador = v[5].toInt()
        deTelefono.mas(porSegundo * 8 / 1e6f); if (!pasa) tope = maxOf(tope * .9995f, porSegundo * .008f); pesar()
        if (++vuelta % 10 == 0) { if (red != null) leer(); if (camino == TELEFONO || reparte || vuelta % 20 == 0) vigila(); if (reparte) revisar() }
        if (ahora != LOS_DOS || red == null || reparte && prueba == null) return
        val a = (Motor.estado.bajadaPs * .008f).toInt(); val b = (porSegundo * .008f).toInt(); val (pa, pb) = pesos(); Motor.carga(a, b)
        if (!empuja || prueba != null) return
        if (b > pb * .25f) empujones = 0
        flojo = if (a > pa * .45f && b < pb * .15f) flojo + 1 else 0
        // Cuatro veces sin que sirva es que esa app no quiere: se deja en paz unos minutos
        if (empujones >= 4 && h - mudo > 300_000) empujones = 0
        if (flojo >= 5 && h - mudo > 12_000 && empujones < 4) { flojo = 0; mudo = h; Motor.trabajo.execute { if (Motor.mudar(0) > 0) { empujones++; Motor.anotar("suma: moví una descarga al otro lado") } } }
    }
    private fun delTelefono(): Long { val i = cm?.getLinkProperties(red)?.interfaceName; return if (Build.VERSION.SDK_INT >= 31 && i != null) TrafficStats.getRxBytes(i).coerceAtLeast(0) else if (conDatos) TrafficStats.getMobileRxBytes() else (TrafficStats.getTotalRxBytes() - TrafficStats.getMobileRxBytes()).coerceAtLeast(0) }
    /** Los dos lados salen por el mismo módem. */
    fun mismoRouter(): Boolean { val p = enlace?.puerta ?: return false; return p == Motor.estado.ip?.let { Ip.texto(it.puerta) } && (enlace?.nombre == Motor.estado.red || mismaSalida == true || enlace?.nombre == null && mismaSalida != false) }

    /** Con dos internet distintos un banco vería dos direcciones y podría cerrar la sesión. */
    private val BANCOS = listOf("bbva", "bancomer", "banorte", "santander", "banamex", "citi.", "hsbc", "scotia", "banco", "bank", "inbursa", "azteca", "mercadopago", "nu.production", "nubank", "paypal", "klar", "stori", "uala", "spin", "afirme", "walletnfcrel", "samsungpay", "samsung.android.spay", "authenticator")
    private var losBancos: Set<String>? = null
    fun esBanco(p: String) = BANCOS.any { it in p.lowercase() }
    @Synchronized private fun bancos(c: Context) = losBancos ?: runCatching { c.packageManager.getInstalledApplications(0).map { it.packageName }.filter(::esBanco).toSet() }.getOrDefault(emptySet()).also { losBancos = it }
    /** Las que casi siempre descargan o pasan video con varias conexiones. */
    private val TIPICAS = listOf("com.android.vending", "com.android.providers.downloads", "com.sec.android.app.samsungapps", "com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox", "com.brave.browser", "com.microsoft.emmx", "com.opera.browser", "youtube", "netflix", "disney", "primevideo", "avod", "hbomax", "wbd.stream", "paramount", "vix", "crunchyroll", "mega.privacy", "mediafire", "com.google.android.apps.docs", "com.dropbox", "telegram", "downloader", "download.manager", "idm.internet", "com.epicgames", "xbox", "steam", "plex", "kodi", "videolan", "mxtech")
    fun conviene(i: android.content.pm.ApplicationInfo) = TIPICAS.any { it in i.packageName }
}
