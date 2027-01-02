package com.lalocf.wifidriver.red

import android.content.Context
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Build
import android.util.Base64
import com.lalocf.wifidriver.motor.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Lo que viaja entre el teléfono y la tablet. Todo va cifrado con una llave que solo tienen los dos: el que contesta manda
 * primero un número al azar que entra en la cuenta, así nadie puede repetir un mensaje viejo.
 */
class Tubo(private val s: Socket, private val llave: ByteArray, private val servidor: Boolean) : AutoCloseable {
    private val e = DataInputStream(s.getInputStream().buffered()); private val o = DataOutputStream(s.getOutputStream().buffered()); private var reto = ByteArray(0)
    fun presenta() { reto = ByteArray(16).also { AZAR.nextBytes(it) }; o.write(reto); o.flush() }
    fun espera() { reto = ByteArray(16).also { e.readFully(it) } }
    private fun atado(mio: Boolean) = "WFDP1".toByteArray() + reto + byteArrayOf(if (servidor == mio) 1 else 2, 0)
    fun manda(j: JSONObject) { val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(llave, "AES")); updateAAD(atado(true)) }; val x = ByteArrayOutputStream().also { b -> DeflaterOutputStream(b, Deflater(6)).use { it.write(j.toString().toByteArray()) } }.toByteArray(); val b = c.iv + c.doFinal(x); o.writeInt(b.size); o.write(b); o.flush() }
    fun recibe(): JSONObject { val k = e.readInt(); if (k !in 28..TOPE) throw java.io.IOException("tamaño"); val b = ByteArray(k).also { e.readFully(it) }; val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(llave, "AES"), GCMParameterSpec(128, b, 0, 12)); updateAAD(atado(false)) }
        val x = InflaterInputStream(c.doFinal(b, 12, k - 12).inputStream()).use { i -> val r = ByteArrayOutputStream(); val q = ByteArray(16384); while (true) { val m = i.read(q); if (m < 0) break; r.write(q, 0, m); if (r.size() > TOPE * 4) throw java.io.IOException("muy grande") }; r.toByteArray() }; return JSONObject(String(x)) }
    /** Un pedazo de archivo, cifrado y con su número para que no se pueda repetir ni cambiar de lugar. Vacío: se acabó. */
    private var va = 0L; private var viene = 0L
    private fun numero(n: Long) = java.nio.ByteBuffer.allocate(9).put(7).putLong(n).array()
    fun mandaBytes(b: ByteArray, n: Int) { val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(llave, "AES")); updateAAD(atado(true)); updateAAD(numero(va++)) }; val x = c.doFinal(b, 0, n); o.writeInt(c.iv.size + x.size); o.write(c.iv); o.write(x); if (n == 0) o.flush() }
    fun empuja() = o.flush()
    fun recibeBytes(): ByteArray { val k = e.readInt(); if (k !in 28..TOPE) throw java.io.IOException("tamaño"); val b = ByteArray(k).also { e.readFully(it) }; val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(llave, "AES"), GCMParameterSpec(128, b, 0, 12)); updateAAD(atado(false)); updateAAD(numero(viene++)) }; return c.doFinal(b, 12, k - 12) }
    override fun close() { runCatching { s.close() } }
    companion object { const val TOPE = 6_000_000; val AZAR = SecureRandom() }
}

/** El otro aparato de la misma persona: se enlazan una vez con un código y de ahí se encuentran solos en la misma red. */
object Pareja {
    const val PUERTO = 47815; private const val MARCA = "WFDP1:"
    private lateinit var app: Context; private val quienes = HashSet<String>(); @Volatile private var oye: ServerSocket? = null; private val grupo by lazy { Executors.newCachedThreadPool() }
    @Volatile var codigo: String? = null; private set; private var vence = 0L; @Volatile private var llaveCodigo: ByteArray? = null; private var fallos = 0
    @Volatile var ip = ""; private set
    val alEnlazar = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    fun iniciar(c: Context) { if (!::app.isInitialized) app = c.applicationContext }

    val nombre: String? get() = Mem.s("parejaNombre")
    fun yo(): String = android.provider.Settings.Global.getString(app.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL
    private fun llave(): ByteArray? = Guardado(app).secreto("pareja")?.let { Base64.decode(it, Base64.NO_WRAP) }
    val enlazada get() = nombre != null
    /** Para sacar otras llaves de ella. */
    internal fun secreto() = llave()
    /** El otro está en la misma red y contesta. */
    fun cerca(): Boolean { if (ip.isEmpty()) ip = Mem.s("parejaIp") ?: ""; return ip.isNotEmpty() && mias().any { it.first.substringBeforeLast('.') == ip.substringBeforeLast('.') } && abre(ip, 500) }
    internal fun dePrueba() { if (!enlazada) guarda(Base64.encodeToString(ByteArray(32) { it.toByte() }, Base64.NO_WRAP), "Tablet de prueba", "") }
    fun separar() { Guardado(app).borraSecreto("pareja"); Mem.pon("parejaNombre", null as String?); Mem.pon("parejaIp", null as String?); ip = ""; revisar(); Motor.anotar("se separaron los dos aparatos") }

    // ---- código ----
    fun nuevoCodigo(): String { val l = "abcdefghjkmnpqrstuvwxyz23456789"; val c = (1..12).map { l[Tubo.AZAR.nextInt(l.length)] }.joinToString(""); codigo = c; vence = System.currentTimeMillis() + 600_000; fallos = 0; llaveCodigo = null; thread { llaveCodigo = deCodigo(c) }; revisar(); return c }
    fun olvidaCodigo() { codigo = null; llaveCodigo = null; revisar() }
    fun paraQr() = MARCA + codigo + ":" + mias().joinToString(",") { it.first }
    private fun deCodigo(c: String) = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(c.toCharArray(), "wifidriver-pareja".toByteArray(), 120_000, 256)).encoded
    fun limpia(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    /** Con lo leído del QR o lo que se escribió. Null si salió bien o qué falló. Fuera del hilo principal. */
    fun enlazar(texto: String): String? {
        val (c, d) = if (texto.startsWith(MARCA)) texto.removePrefix(MARCA).split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" }.split(',').filter { x -> x.isNotEmpty() } } else limpia(texto) to emptyList(); if (c.length != 12) return "El código lleva 12 letras y números."
        if (mias().isEmpty()) return "Conecta los dos a la misma red."
        val k = deCodigo(c); val donde = d.firstOrNull { abre(it) } ?: encuentra(emptyList()) { prueba(it, k) } ?: return "No encontré al otro. Ten su código abierto y que los dos estén en la misma red."
        return runCatching { val r = pide(donde, k, JSONObject().put("q", "enlace").put("n", yo())); val l = r.getString("l"); guarda(l, r.getString("n"), donde); null }.getOrElse { Motor.anotar("enlace: $it"); "El código no coincide o ya venció." }
    }
    private fun guarda(l: String, n: String, d: String) { Guardado(app).secreto("pareja", l); Mem.pon("parejaNombre", n.take(40)); Mem.pon("parejaIp", d); ip = d; codigo = null; llaveCodigo = null; Motor.anotar("enlazado con $n"); revisar(); Motor.enPrincipal { alEnlazar.forEach { it() } } }

    // ---- escuchar ----
    /** Alguien necesita que este aparato conteste: la app abierta o el adaptador andando. */
    fun atender(quien: String, si: Boolean) { if (si) quienes += quien else quienes -= quien; revisar() }
    @Synchronized private fun revisar() {
        val si = quienes.isNotEmpty() && (codigo != null || enlazada)
        if (si && oye == null) { val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PUERTO), 8) } }.onFailure { Motor.anotar("pareja: $it") }.getOrNull() ?: return; oye = s; thread(name = "pareja") { while (!s.isClosed) { val x = runCatching { s.accept() }.getOrNull() ?: break; if (x.inetAddress?.let { it.isSiteLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress } != true) { x.close(); continue }; grupo.execute { contesta(x) } } } }
        else if (!si && oye != null) { runCatching { oye?.close() }; oye = null }
    }
    private fun contesta(s: Socket) { runCatching { s.use { x -> x.soTimeout = 8000; val quien = x.inetAddress.hostAddress ?: ""; val tipo = x.getInputStream().read(); val k = when (tipo) { 1 -> llave(); 2 -> if (codigo != null && System.currentTimeMillis() < vence && fallos < 20) llaveCodigo else null; else -> null } ?: return
        Tubo(x, k, true).use { t -> t.presenta(); val q = try { t.recibe() } catch (e: javax.crypto.AEADBadTagException) { if (tipo == 2) fallos++; throw e }
            if (tipo == 2) { if (q.optString("q") == "hola") { t.manda(JSONObject().put("n", yo())); return }; if (q.optString("q") != "enlace") return; val l = Base64.encodeToString(ByteArray(32).also { Tubo.AZAR.nextBytes(it) }, Base64.NO_WRAP); Guardado(app).secreto("pareja", l); t.manda(JSONObject().put("l", l).put("n", yo())); guarda(l, q.getString("n"), quien); return }
            if (ip != quien) { ip = quien; Mem.pon("parejaIp", quien) }; if (q.optString("q") == "archivo") { t.manda(JSONObject().put("ok", true)); Descargas.mandar(q.getLong("id"), q.optLong("desde")) { b, n -> t.mandaBytes(b, n) }; t.mandaBytes(ByteArray(0), 0) } else t.manda(atiende(q)) } } }.onFailure { if (it !is java.io.EOFException && it !is java.net.SocketException) Motor.anotar("pareja: $it") } }

    // ---- preguntar ----
    private fun abre(d: String, ms: Int = 700) = runCatching { Socket().use { it.connect(InetSocketAddress(d, PUERTO), ms) }; true }.getOrDefault(false)
    private fun prueba(d: String, k: ByteArray) = runCatching { pide(d, k, JSONObject().put("q", "hola"), 1500); true }.getOrDefault(false)
    private fun pide(d: String, k: ByteArray, q: JSONObject, ms: Int = 5000, tipo: Int = 2): JSONObject = Socket().use { s -> s.connect(InetSocketAddress(d, PUERTO), minOf(ms, 2500)); s.soTimeout = ms; s.getOutputStream().write(tipo); Tubo(s, k, false).use { t -> t.espera(); t.manda(q); t.recibe() } }
    private fun pide(d: String, q: JSONObject, ms: Int = 5000) = pide(d, llave() ?: throw java.io.IOException("sin enlazar"), q, ms, 1)
    /** Las direcciones de este aparato en la red de la casa. */
    fun mias(): List<Pair<String, Int>> = runCatching { NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { n -> n.interfaceAddresses.mapNotNull { a -> (a.address as? Inet4Address)?.takeIf { it.isSiteLocalAddress }?.let { (it.hostAddress ?: "") to a.networkPrefixLength.toInt() } } } }.getOrDefault(emptyList()).distinctBy { it.first }
    /** Toca a cada dirección de la red a ver quién contesta. Un segundo o dos. */
    private fun encuentra(antes: List<String>, sirve: (String) -> Boolean): String? {
        antes.firstOrNull { it.isNotEmpty() && abre(it) && sirve(it) }?.let { return it }
        val yo = mias(); val v = yo.filter { it.second >= 20 }.flatMap { (a, _) -> val b = a.substringBeforeLast('.'); (1..254).map { "$b.$it" } }.distinct() - yo.map { it.first }.toSet() - antes.toSet(); val p = Executors.newFixedThreadPool(48); val hay = java.util.concurrent.ConcurrentLinkedQueue<String>()
        try { v.forEach { d -> p.execute { if (abre(d, 450)) hay += d } }; p.shutdown(); p.awaitTermination(12, TimeUnit.SECONDS) } finally { p.shutdownNow() }; return hay.firstOrNull(sirve)
    }
    @Volatile private var buscado = 0L
    /** Le pregunta algo al otro. Null si no está a la mano. Fuera del hilo principal. */
    fun habla(q: JSONObject, ms: Int = 5000): JSONObject? {
        if (!enlazada) return null; if (ip.isEmpty()) ip = Mem.s("parejaIp") ?: ""
        if (ip.isNotEmpty()) runCatching { return pide(ip, q, ms) }
        val t = System.currentTimeMillis(); if (t - buscado < 20_000) return null; buscado = t
        val k = llave() ?: return null; val d = encuentra(listOf(ip)) { runCatching { pide(it, k, JSONObject().put("q", "hola"), 1500, 1); true }.getOrDefault(false) } ?: return null; ip = d; Mem.pon("parejaIp", d); return runCatching { pide(d, q, ms) }.getOrNull()
    }
    fun buscarYa() { buscado = 0 }
    /** Si el otro ya bajó ese mismo archivo, con qué número lo tiene. No espera: si no contesta pronto, se baja de internet. */
    fun tiene(d: Descarga): Long? { if (ip.isEmpty()) ip = Mem.s("parejaIp") ?: ""; if (ip.isEmpty()) return null; return pide(ip, JSONObject().put("q", "tienes").put("u", d.url).put("n", d.nombre).put("t", d.total).put("k", d.marca), 2500).takeIf { it.optBoolean("si") }?.getLong("id") }
    /** [f] recibe cada pedazo y dice si sigue. */
    fun traeArchivo(id: Long, desde: Long, f: (ByteArray, Int) -> Boolean) = Socket().use { s -> s.connect(InetSocketAddress(ip, PUERTO), 2500); s.soTimeout = 10_000; s.getOutputStream().write(1); Tubo(s, llave() ?: throw java.io.IOException("sin enlazar"), false).use { t -> t.espera(); t.manda(JSONObject().put("q", "archivo").put("id", id).put("desde", desde)); if (!t.recibe().optBoolean("ok")) throw java.io.IOException("no lo dio"); while (true) { val b = t.recibeBytes(); if (b.isEmpty() || !f(b, b.size)) break } } }

    // ---- lo que contesta este aparato ----
    fun estado(): JSONObject { val e = Motor.estado; val on = e.fase == Fase.EN_LINEA; val x = if (on) null else runCatching { Enlaces.leer(app) }.getOrNull(); return JSONObject().put("n", yo()).put("v", com.lalocf.wifidriver.BuildConfig.VERSION_NAME).put("fase", e.fase.name).put("red", if (on || e.fase == Fase.REPARTE) (if (on) e.red else Repetidor.nombre) else x?.nombre ?: Donde.nombre()).put("por", if (on) "Adaptador" else Donde.nombre().let { if (Donde.clave.startsWith("wifi:")) "Su Wi-Fi" else it }).put("baja", if (on) e.bajadaPs else 0).put("sube", if (on) e.subidaPs else 0).put("senal", if (on) e.senal else x?.senal ?: 0)
        .put("perfil", Perfil.actual).put("anuncios", Filtro.anuncios).put("juego", Juego.nombre(app) ?: "").put("net", e.internet ?: "").put("pila", app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("cargando", app.getSystemService(BatteryManager::class.java).isCharging).put("grados", if (on) Calor.grados else 0) }
    private fun atiende(q: JSONObject): JSONObject = when (q.optString("q")) {
        "casa" -> JSONObject().put("ok", true).put("dir", CasaLejos.direccion() ?: ""); "hola" -> JSONObject().put("n", yo()); "estado" -> estado(); "radar" -> Dos.contesta(app)
        "junta" -> { val mio = lleva(); val r = trae(q.getJSONObject("d")); JSONObject().put("d", mio).put("r", r) }
        "examenes" -> { val mio = Archivos.llevaExamenes(); val n = Archivos.traeExamenes(q.getJSONObject("d")); JSONObject().put("d", mio).put("n", n) }
        "medir" -> JSONObject().put("mbps", (Medir.bajadaCorta(8_000_000) ?: -1f).toDouble()).put("ping", (Medir.ping("1.1.1.1", 8, 120).mediana ?: -1f).toDouble())
        "tienes" -> Descargas.igual(q.optString("u"), q.optString("n"), q.optLong("t", -1), q.optString("k")).let { d -> JSONObject().put("si", d != null && q.optLong("t", -1) > 0).put("id", d?.id ?: 0) }
        "baja" -> { val u = q.optString("u"); val si = u.startsWith("http"); if (si) Motor.enPrincipal { if (Descargas.yaEsta(u) == null) Descargas.agregar(u, false) { agente = q.optString("a"); viene = q.optString("v") } }; JSONObject().put("ok", si) }
        "orden" -> { val h = q.optString("h"); Diario.anotar(Diario.AVISO, "Desde $nombre: ${when (h) { "perfil" -> "perfil ${Perfil.nombres.getOrNull(q.optInt("x"))}"; "anuncios" -> if (q.optBoolean("x")) "prendió el bloqueo de anuncios" else "apagó el bloqueo de anuncios"; "suena" -> "lo hizo sonar"; "reentra" -> "volvió a entrar a la red"; "corta" -> "desconectó el adaptador"; else -> h }}.")
            Motor.enPrincipal { when (h) { "perfil" -> q.optInt("x").let { if (it in Perfil.nombres.indices) Perfil.actual = it }; "anuncios" -> { Filtro.anuncios = q.optBoolean("x"); Filtro.aplicar() }; "suena" -> suena(); "reentra" -> Motor.reentrar(); "corta" -> Motor.desconectar() } }; JSONObject().put("ok", true) }
        else -> JSONObject().put("ok", false)
    }
    private fun suena() { runCatching { val r = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)); r.audioAttributes = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build(); r.play(); android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ runCatching { r.stop() } }, 9000) } }

    // ---- sincronizar ----
    private val IGUALES = listOf("perfilRed", "horarios"); private val PREFIJOS = listOf("modelo_", "gusto_", "nom_", "puntos_")
    /** Todo lo que vale la pena tener igual en los dos. */
    fun lleva(): JSONObject { val g = Guardado(app); val o = JSONObject(); CasaLejos.direccion()?.let { o.put("casa", it) }
        o.put("claves", JSONArray().apply { g.todas().forEach { (r, c) -> put(JSONObject().put("r", r).put("c", c).put("t", g.cuando(r))) } }).put("conocidos", Conocidos.lleva()).put("ordenes", Mem.s("ordenes") ?: "[]")
        o.put("examenes", Archivos.llevaExamenes()); o.put("ajustes", JSONObject().apply { IGUALES.forEach { k -> Mem.s(k)?.let { put(k, it) } }; Mem.p.all.forEach { (k, v) -> if (PREFIJOS.any { k.startsWith(it) } && v is String) put(k, v) } }).put("mapas", JSONArray().apply { com.lalocf.wifidriver.ui.Mapas.todos(app).forEach { put(JSONObject(it.texto())) } }); return o }
    /** Agrega lo que aquí falta; lo que ya está aquí no se toca, salvo una contraseña más nueva. Devuelve qué llegó. */
    fun trae(o: JSONObject): String { o.optString("casa").let { if (it.isNotEmpty()) CasaLejos.aprender(it) }; val g = Guardado(app); var claves = 0; var mapas = 0; var reglas = 0
        o.optJSONArray("claves")?.let { a -> for (i in 0 until a.length()) { val x = a.getJSONObject(i); val r = x.getString("r"); val c = x.getString("c"); val t = x.optLong("t"); val aqui = g.sacar(r); if (r.length % 2 == 0 && r.all { it in "0123456789abcdef" } && aqui != c && (if (aqui == null) t >= g.borrada(r) else t > g.cuando(r))) { g.poner(r, c, t); claves++ } } }
        val nombres = o.optJSONObject("conocidos")?.let { Conocidos.trae(it) } ?: 0
        o.optString("ordenes").takeIf { it.length > 2 }?.let { s -> runCatching { val mias = JSONArray(Mem.s("ordenes") ?: "[]"); val ids = (0 until mias.length()).map { mias.getJSONObject(it).getLong("i") }.toSet(); val a = JSONArray(s); for (i in 0 until a.length()) a.getJSONObject(i).let { if (it.getLong("i") !in ids) { mias.put(it); reglas++ } }; if (reglas > 0) Mem.pon("ordenes", mias.toString()) } }
        o.optJSONObject("ajustes")?.let { a -> for (k in a.keys()) { if (k !in IGUALES && PREFIJOS.none { k.startsWith(it) }) continue; if (Mem.p.all[k] == null) Mem.pon(k, a.getString(k)) else if (k == "perfilRed") runCatching { val m = JSONObject(Mem.s(k)!!); val s = JSONObject(a.getString(k)); s.keys().forEach { if (!m.has(it)) m.put(it, s.get(it)) }; Mem.pon(k, m.toString()) } } }
        o.optJSONArray("mapas")?.let { a -> val hay = com.lalocf.wifidriver.ui.Mapas.todos(app).associateBy { it.id }; for (i in 0 until minOf(a.length(), 40)) runCatching { val m = com.lalocf.wifidriver.ui.Mapa.leer(a.getJSONObject(i)); if ((hay[m.id]?.marcas?.size ?: -1) < m.marcas.size) { com.lalocf.wifidriver.ui.Mapas.guardar(app, m); mapas++ } } }
        val examenes = o.optJSONObject("examenes")?.let { Archivos.traeExamenes(it) } ?: 0
        val v = listOfNotNull(if (examenes > 0) "$examenes prueba${if (examenes == 1) "" else "s"} del chip" else null, if (claves > 0) "$claves contraseña${if (claves == 1) "" else "s"}" else null, if (nombres > 0) "$nombres nombre${if (nombres == 1) "" else "s"}" else null, if (reglas > 0) "$reglas regla${if (reglas == 1) "" else "s"}" else null, if (mapas > 0) "$mapas mapa${if (mapas == 1) "" else "s"}" else null)
        Mem.pon("parejaJunta", System.currentTimeMillis().toString()); Motor.enPrincipal { Horarios.revisar(); Motor.avisar() }; return v.joinToString(", ") }
    /** Los dos quedan con lo de los dos. Qué llegó a cada quien, o null si no contestó. Fuera del hilo principal. */
    fun juntar(): Pair<String, String>? { val r = habla(JSONObject().put("q", "junta").put("d", lleva()), 25_000) ?: return null; val a = trae(r.getJSONObject("d")); return a to r.optString("r") }
    /** Solo los exámenes del chip. Cuántos llegaron aquí y cuántos allá; null si no contestó; -1 si el otro tiene una versión que no sabe. Fuera del hilo principal. */
    fun juntarExamenes(): Pair<Int, Int>? { val r = habla(JSONObject().put("q", "examenes").put("d", Archivos.llevaExamenes()), 15_000) ?: return null; val d = r.optJSONObject("d") ?: return -1 to -1; return Archivos.traeExamenes(d) to r.optInt("n") }
    /** Con la app abierta, cada hora si el otro está a la mano. */
    fun solo() { if (!enlazada || !Mem.b("parejaSola", true) || System.currentTimeMillis() - (Mem.s("parejaJunta")?.toLongOrNull() ?: 0) < 3_600_000) return; thread(name = "juntar") { runCatching { juntar()?.let { (a, b) -> if (a.isNotEmpty() || b.isNotEmpty()) Diario.anotar(Diario.ARREGLO, "Quedaron iguales este aparato y $nombre: ${listOf(a, b).filter { it.isNotEmpty() }.joinToString("; ")}.") } } } }
    fun huella(): String = llave()?.let { MessageDigest.getInstance("SHA-256").digest(it).take(3).joinToString(" ") { b -> "%02X".format(b) } } ?: ""
}
