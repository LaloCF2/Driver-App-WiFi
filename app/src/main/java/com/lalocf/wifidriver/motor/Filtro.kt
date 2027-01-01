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
        aplicar(); thread(name = "lista") { cargar(); temas.forEach { t -> if (conTema(t)) runCatching { Motor.lista(t.id, archivo(t).readBytes()) } } }
    }

    // ---- listas por tema: se descargan cuando la persona las prende ----
    class Tema(val id: Int, val nombre: String, val nota: String, val origen: List<String>)
    private const val SB = "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/"
    val temas = listOf(
        Tema(1, "Sitios peligrosos", "Virus, estafas y páginas que se hacen pasar por otras.", listOf("https://raw.githubusercontent.com/DandelionSprout/adfilt/master/Alternate%20versions%20Anti-Malware%20List/AntiMalwareHosts.txt", "https://raw.githubusercontent.com/durablenapkin/scamblocklist/master/hosts.txt")),
        Tema(2, "Apuestas", "Casinos y casas de apuestas.", listOf(SB + "gambling-only/hosts")),
        Tema(3, "Contenido adulto", "Páginas para mayores de edad.", listOf(SB + "porn-only/hosts")),
        Tema(4, "Rastreo de tus aparatos", "Lo que Samsung, Windows y otras marcas de Android mandan sobre cómo los usas. Gasta internet y no te sirve.", listOf("hagezi/dns-blocklists/main/adblock/native.samsung.txt", "crazy-max/WindowsSpyBlocker/master/data/hosts/spy.txt", "Perflyst/PiHoleBlocklist/master/android-tracking.txt").map { "https://raw.githubusercontent.com/$it" }))
    val nombresListas = listOf("Anuncio o rastreador", "Peligroso", "Apuestas", "Adulto", "Rastreo", "Bloqueado por ti")
    private fun archivo(t: Tema) = File(app.filesDir, "lista-${t.id}.txt")
    fun conTema(t: Tema) = p.getBoolean("tema_${t.id}", false) && archivo(t).exists()
    fun hayListas() = anunciosYa || deLugar.second == 1 || temas.any(::conTema)
    /** [fin] recibe null si salió bien o el motivo. Llega en otro hilo. */
    fun ponerTema(t: Tema, si: Boolean, fin: (String?) -> Unit) {
        if (!si) { p.edit().putBoolean("tema_${t.id}", false).apply(); Motor.lista(t.id, ByteArray(0)); archivo(t).delete(); aplicar(); fin(null); return }
        thread(name = "lista") { val r = runCatching { bajarTema(t) }; if (r.isSuccess) { p.edit().putBoolean("tema_${t.id}", true).apply(); aplicar() }; fin(r.exceptionOrNull()?.let { it.message ?: "falló la descarga" }) }
    }
    private fun bajarTema(t: Tema) {
        val s = StringBuilder(); t.origen.forEach { u -> Web.texto(u, 20_000).lineSequence().forEach { l -> if (l.isNotEmpty() && l[0] != '#' && l[0] != '!') s.append(l).append('\n') } }
        val b = s.toString().toByteArray(); if (Motor.lista(t.id, b) < 300) throw java.io.IOException("la lista llegó incompleta")
        archivo(t).writeBytes(b)
    }
    /** El bloqueo sigue con el Wi-Fi o los datos del teléfono. */
    var sinAdaptador get() = p.getBoolean("sinAdaptador", false); set(v) { p.edit().putBoolean("sinAdaptador", v).apply(); FiltroService.ajustar(app) }

    var anuncios get() = p.getBoolean("anuncios", true); set(v) { p.edit().putBoolean("anuncios", v).apply(); aplicar() }
    /** Lo que pide el lugar mientras se está ahí: 0 como lo tenga la persona, 1 sí, 2 no. */
    private var deLugar = 0 to 0
    val anunciosYa get() = when (deLugar.first) { 1 -> true; 2 -> false; else -> anuncios }
    fun porLugar(a: Int, r: Int) {
        if (!::p.isInitialized || deLugar == a to r) return
        val era = deLugar.second; deLugar = a to r; aplicar(); val t = temas.first { it.id == 4 }
        if (r == 1 && !archivo(t).exists()) ponerTema(t, true) { p.edit().putBoolean("tema_4", false).apply(); if (it == null && deLugar.second == 1) runCatching { Motor.lista(4, archivo(t).readBytes()) } }
        else if (r != era) thread(name = "lista") { runCatching { Motor.lista(4, if (r == 1 || r == 0 && conTema(t)) archivo(t).readBytes() else ByteArray(0)) } }
    }
    var sinQuic get() = p.getBoolean("sinQuic", false); set(v) { p.edit().putBoolean("sinQuic", v).apply(); aplicar() }
    /** No manda por el aire los avisos viejos de Windows ni las búsquedas a toda la red. */
    var sinBasura get() = p.getBoolean("sinBasura", true); set(v) { p.edit().putBoolean("sinBasura", v).apply(); aplicar() }
    /** Tope de cada app frenada, en kbps. */
    var tope get() = p.getInt("tope", 3000); set(v) { p.edit().putInt("tope", v).apply(); aplicar() }
    var permitidos: Set<String> get() = p.getStringSet("si", emptySet())!!.toSet(); set(v) { p.edit().putStringSet("si", v).apply(); aplicar() }
    var bloqueados: Set<String> get() = p.getStringSet("no", emptySet())!!.toSet(); set(v) { p.edit().putStringSet("no", v).apply(); aplicar() }
    /** De qué día es la lista en uso, en milisegundos. 0: la que viene con la app. */
    val actualizada get() = if (descargada.exists()) p.getLong("bajada", 0) else 0L

    // ---- lo de cada app, por red. Abajo va el modo y arriba su tope en kbps ----
    private fun k(red: String, paquete: String) = "r2|$red|$paquete"
    private fun regla(paquete: String, red: String) = p.getInt(k(red, paquete), NORMAL)
    fun modo(paquete: String, red: String = Donde.clave) = regla(paquete, red) and 15
    /** El tope propio de esa app en kbps, o el de todas. */
    fun topeDe(paquete: String, red: String = Donde.clave) = (regla(paquete, red) shr 4).let { if (it > 0) it else tope }
    fun redesConReglas() = p.all.keys.filter { it.startsWith("r2|") }.map { it.substring(3).substringBeforeLast('|') }.distinct()
    fun copiarReglas(de: String, a: String) { val e = p.edit(); p.all.keys.filter { it.startsWith("r2|$a|") }.forEach { e.remove(it) }; conRegla(de).forEach { (q, v) -> e.putInt(k(a, q), v) }; e.apply(); cambio() }
    fun quitarReglas(red: String) { val e = p.edit(); p.all.keys.filter { it.startsWith("r2|$red|") }.forEach { e.remove(it) }; e.apply(); cambio() }
    fun revisarServicio() = FiltroService.ajustar(app)
    /** Cambió quién tiene freno sin que cambiaran las reglas guardadas. */
    fun refrescar() { if (::app.isInitialized) cambio() }
    private fun cambio() { aplicar(); FiltroService.ajustar(app) }
    /** Hasta la 0.8.0 eran para todas las redes: se quedan en la primera a la que se conecte. */
    fun mudar(red: String) {
        val v = p.all.filterKeys { it.startsWith("m_") }; if (v.isEmpty()) return
        val e = p.edit(); v.forEach { (q, m) -> e.remove(q); if (m is Int) e.putInt(k(red, q.substring(2)), m) }; e.apply(); Diario.anotar(Diario.AVISO, "Lo que tenías puesto en Tráfico por app quedó en ${Donde.nombre(red)}. Ahora cada internet guarda lo suyo.")
    }
    fun ponerModo(paquete: String, m: Int, kbps: Int = 0, red: String = Donde.clave) { if (red.isEmpty()) return; p.edit().apply { if (m == NORMAL) remove(k(red, paquete)) else putInt(k(red, paquete), m or (if (m == FRENO) kbps shl 4 else 0)) }.apply(); cambio() }
    fun conRegla(red: String = Donde.clave): Map<String, Int> = p.all.filterKeys { it.startsWith("r2|$red|") }.map { it.key.substringAfterLast('|') to it.value as Int }.toMap()
    /** Las que hoy tienen freno o no salen, contando los horarios. */
    fun controladas(): Map<String, Int> {
        // De la regla de siempre y la del horario, manda la más estricta
        val h = Horarios.activas().toMutableMap(); Enfoque.controla().forEach { (q, m) -> h[q] = m }; val v = conRegla(); return (v.keys + h.keys).associateWith { q -> val a = v[q] ?: NORMAL; val b = h[q] ?: NORMAL; if (b > a and 15) b else a }.filterValues { it != NORMAL }
    }

    /** La persona puso un DNS privado fijo en Android: los nombres van cifrados y la lista no los ve. */
    @Volatile var dnsPrivado: String? = null; private set
    fun revisarDnsPrivado() {
        if (Build.VERSION.SDK_INT < 28) return
        @Suppress("DEPRECATION") val s = cm.allNetworks.firstNotNullOfOrNull { cm.getLinkProperties(it)?.privateDnsServerName }
        if (s != dnsPrivado) { dnsPrivado = s; Motor.anotar(if (s == null) "sin DNS privado fijo" else "DNS privado fijo: el filtro de anuncios no puede ver los nombres"); aplicar() }
    }

    /** Apps a las que no se les quita ningún anuncio. */
    var libres: Set<String> get() = Mem.lista("filtroLibres"); set(v) { Mem.pon("filtroLibres", v); aplicar() }
    fun aplicar() {
        Motor.libres(libres.mapNotNull { k -> runCatching { app.packageManager.getApplicationInfo(k, 0).uid }.getOrNull() }.toIntArray())
        Motor.filtro(anunciosYa && dnsPrivado == null, true, sinQuic, sinBasura, tope, Process.myUid())
        Motor.excepciones(permitidos.joinToString("\n"), bloqueados.joinToString("\n"))
        val r = controladas().mapNotNull { (k, m) -> runCatching { app.packageManager.getApplicationInfo(k, 0).uid to m }.getOrNull() }
        Motor.reglas(r.map { it.first }.toIntArray(), r.map { it.second }.toIntArray())
    }

    private fun cargar() {
        val t = SystemClock.elapsedRealtime()
        var n = runCatching { if (descargada.exists()) Motor.lista(0, descargada.readBytes()) else 0 }.getOrDefault(0)
        if (n < MINIMO) n = runCatching { app.assets.open("anuncios.txt").use { Motor.lista(0, it.readBytes()) } }.getOrDefault(0)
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
                val b = limpia.toString().toByteArray(); val n = Motor.lista(0, b)
                if (n < MINIMO) { cargar(); throw java.io.IOException("la lista llegó incompleta") }
                val x = File(app.filesDir, "anuncios.nueva"); x.writeBytes(b); if (!x.renameTo(descargada)) throw java.io.IOException("no se pudo guardar")
                p.edit().putLong("bajada", System.currentTimeMillis()).apply(); Motor.anotar("lista de anuncios renovada: $n sitios"); temas.filter(::conTema).forEach { t -> runCatching { bajarTema(t) } }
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
    fun dueno(proto: Int, ip: ByteArray, puerto: Int, otraIp: ByteArray, otroPuerto: Int): Int {
        if (Build.VERSION.SDK_INT < 29 || !::cm.isInitialized) return -1
        return runCatching { cm.getConnectionOwnerUid(proto, InetSocketAddress(java.net.InetAddress.getByAddress(ip), puerto), InetSocketAddress(java.net.InetAddress.getByAddress(otraIp), otroPuerto)) }.getOrDefault(-1)
    }
}

/** Lo que gastó una app desde que se encendió el adaptador. */
class Gasto(val uid: Int, val subida: Long, val bajada: Long, val conexiones: Int, val porSegundo: Long, val tirados: Long, val juegoPs: Int = 0)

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
    /** Las que tienen icono en el menú, sin esta. */
    fun instaladas(c: Context): List<android.content.pm.ApplicationInfo> { @Suppress("DEPRECATION") val v = c.packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0); return v.map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }.filter { it.packageName != c.packageName } }
    fun vista(c: Context, i: android.content.pm.ApplicationInfo) = AppVista(c.packageManager.getApplicationLabel(i).toString(), i.packageName, icono(c.packageManager, i.packageName))
    private fun icono(pm: PackageManager, k: String) = runCatching { pm.getApplicationIcon(k) }.getOrNull()
}
