package com.lalocf.wifidriver.motor

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import com.lalocf.wifidriver.red.Web
import java.io.File
import java.net.InetSocketAddress
import java.time.LocalDate
import kotlin.concurrent.thread

/** Lo que se deja pasar por el adaptador: anuncios, apps frenadas o sin internet. El trabajo lo hace filtro.c. */
object Filtro {
    const val NORMAL = 0; const val FRENO = 1; const val BLOQUEO = 2
    private const val ORIGEN = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val SEMANA = 7 * 86_400_000L

    private lateinit var p: SharedPreferences; private lateinit var app: Context; private lateinit var cm: ConnectivityManager
    private val descargada get() = File(app.filesDir, "anuncios.txt")
    @Volatile private var cargada = false; @Volatile private var bajando = false

    fun iniciar(c: Context) {
        if (::p.isInitialized) return
        app = c.applicationContext; cm = app.getSystemService(ConnectivityManager::class.java); p = app.getSharedPreferences("filtro", Context.MODE_PRIVATE)
        aplicar(); thread(name = "lista") { cargar() }
    }

    var anuncios get() = p.getBoolean("anuncios", true); set(v) { p.edit().putBoolean("anuncios", v).apply(); aplicar() }
    var sinQuic get() = p.getBoolean("sinQuic", false); set(v) { p.edit().putBoolean("sinQuic", v).apply(); aplicar() }
    /** Tope de cada app frenada, en kbps. */
    var tope get() = p.getInt("tope", 3000); set(v) { p.edit().putInt("tope", v).apply(); aplicar() }
    var permitidos: Set<String> get() = p.getStringSet("si", emptySet())!!.toSet(); set(v) { p.edit().putStringSet("si", v).apply(); aplicar() }
    var bloqueados: Set<String> get() = p.getStringSet("no", emptySet())!!.toSet(); set(v) { p.edit().putStringSet("no", v).apply(); aplicar() }
    /** De qué día es la lista en uso, en milisegundos. 0: la que viene con la app. */
    val actualizada get() = if (descargada.exists()) p.getLong("bajada", 0) else 0L

    fun modo(paquete: String) = p.getInt("m_$paquete", NORMAL)
    fun ponerModo(paquete: String, m: Int) { p.edit().apply { if (m == NORMAL) remove("m_$paquete") else putInt("m_$paquete", m) }.apply(); aplicar() }
    fun conRegla(): Map<String, Int> = p.all.filterKeys { it.startsWith("m_") }.map { it.key.substring(2) to it.value as Int }.toMap()

    /** La persona puso un DNS privado fijo en Android: los nombres van cifrados y la lista no los ve. */
    @Volatile var dnsPrivado: String? = null; private set
    fun revisarDnsPrivado() {
        if (Build.VERSION.SDK_INT < 28) return
        @Suppress("DEPRECATION") val s = cm.allNetworks.firstNotNullOfOrNull { cm.getLinkProperties(it)?.privateDnsServerName }
        if (s != dnsPrivado) { dnsPrivado = s; Motor.anotar(if (s == null) "sin DNS privado fijo" else "DNS privado fijo: el filtro de anuncios no puede ver los nombres"); aplicar() }
    }

    fun aplicar() {
        Motor.filtro(anuncios && dnsPrivado == null, true, sinQuic, tope, Process.myUid())
        Motor.excepciones(permitidos.joinToString("\n"), bloqueados.joinToString("\n"))
        val r = conRegla().mapNotNull { (k, m) -> runCatching { app.packageManager.getApplicationInfo(k, 0).uid to m }.getOrNull() }
        Motor.reglas(r.map { it.first }.toIntArray(), r.map { it.second }.toIntArray())
    }

    private fun cargar() {
        val t = SystemClock.elapsedRealtime()
        var n = runCatching { if (descargada.exists()) Motor.lista(descargada.readBytes()) else 0 }.getOrDefault(0)
        if (n < MINIMO) n = runCatching { app.assets.open("anuncios.txt").use { Motor.lista(it.readBytes()) } }.getOrDefault(0)
        cargada = true; Motor.anotar("lista de anuncios: $n sitios en ${SystemClock.elapsedRealtime() - t} ms")
    }

    /** Con internet por el adaptador y la lista vieja, la renueva sola. */
    fun renovarSiToca() { if (anuncios && System.currentTimeMillis() - maxOf(p.getLong("bajada", 0), p.getLong("intento", 0)) > SEMANA) actualizar {} }
    /** [fin] recibe null si salió bien o el motivo. Llega en otro hilo. */
    fun actualizar(fin: (String?) -> Unit) {
        if (bajando) return
        bajando = true; p.edit().putLong("intento", System.currentTimeMillis()).apply()
        thread(name = "lista") {
            val r = runCatching {
                val s = Web.texto(ORIGEN, 20_000); val limpia = StringBuilder(s.length)
                s.lineSequence().forEach { if (it.startsWith("0.0.0.0 ")) limpia.append(it, 8, it.length).append('\n') }
                val b = limpia.toString().toByteArray(); val n = Motor.lista(b)
                if (n < MINIMO) { cargar(); throw java.io.IOException("la lista llegó incompleta") }
                val x = File(app.filesDir, "anuncios.nueva"); x.writeBytes(b); if (!x.renameTo(descargada)) throw java.io.IOException("no se pudo guardar")
                p.edit().putLong("bajada", System.currentTimeMillis()).apply(); Motor.anotar("lista de anuncios renovada: $n sitios")
            }
            bajando = false; fin(r.exceptionOrNull()?.let { it.message ?: "falló la descarga" })
        }
    }
    private const val MINIMO = 10_000

    // ---- cuenta por día ----
    private var vistos = 0L
    fun latido() {
        val n = Motor.cuentasFiltro()[1]; val d = n - vistos; vistos = n
        if (d > 0) { val k = "d_${LocalDate.now().toEpochDay()}"; p.edit().putLong(k, p.getLong(k, 0) + d).apply() }
    }
    fun bloqueadosEn(dias: Int): Long { val h = LocalDate.now().toEpochDay(); return (0 until dias).sumOf { p.getLong("d_${h - it}", 0) } }

    /** De qué app es una conexión. Android lo contesta desde la versión 10, y solo a la VPN que está en uso. */
    fun dueno(proto: Int, ip: Int, puerto: Int, otraIp: Int, otroPuerto: Int): Int {
        if (Build.VERSION.SDK_INT < 29 || !::cm.isInitialized) return -1
        return runCatching { cm.getConnectionOwnerUid(proto, InetSocketAddress(DriverService.direccion(ip), puerto), InetSocketAddress(DriverService.direccion(otraIp), otroPuerto)) }.getOrDefault(-1)
    }
}

/** Lo que gastó una app desde que se encendió el adaptador. */
class Gasto(val uid: Int, val subida: Long, val bajada: Long, val conexiones: Int, val porSegundo: Long, val tirados: Long)

/** Nombre e icono de quien usa la red. Se consulta fuera del hilo principal la primera vez. */
class AppVista(val nombre: String, val paquete: String?, val icono: Drawable?)
object Apps {
    private val vistas = java.util.concurrent.ConcurrentHashMap<Int, AppVista>()
    fun de(c: Context, uid: Int): AppVista = vistas.getOrPut(uid) {
        val pm = c.packageManager
        when {
            uid == Process.myUid() -> AppVista("WiFi Driver", null, icono(pm, c.packageName))
            uid < 0 -> AppVista("Sin identificar", null, null)
            uid < 10_000 -> AppVista("Sistema de Android", null, null)
            else -> {
                val k = runCatching { pm.getPackagesForUid(uid) }.getOrNull().orEmpty(); val a = k.firstNotNullOfOrNull { x -> runCatching { pm.getApplicationInfo(x, 0) }.getOrNull() }
                AppVista(a?.let { pm.getApplicationLabel(it).toString() } ?: k.firstOrNull() ?: "App del sistema", a?.packageName, a?.let { icono(pm, it.packageName) })
            }
        }
    }
    private fun icono(pm: PackageManager, k: String) = runCatching { pm.getApplicationIcon(k) }.getOrNull()
}
