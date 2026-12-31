package com.lalocf.wifidriver.red

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.lalocf.wifidriver.motor.Caja
import com.lalocf.wifidriver.motor.Mem
import com.lalocf.wifidriver.motor.Motor
import com.lalocf.wifidriver.motor.Suma
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.time.LocalDate
import java.time.LocalTime
import kotlin.concurrent.thread

/** Un pedazo del archivo. [va] es lo ya escrito desde [ini]; [fin] no se incluye, -1 si no se sabe dónde acaba. */
class Pedazo(val ini: Long, @Volatile var fin: Long, @Volatile var va: Long = 0) { val falta get() = if (fin < 0) Long.MAX_VALUE else fin - ini - va }

class Descarga(val id: Long, val url: String) {
    enum class Estado { ESPERA, BUENA_HORA, BAJANDO, PAUSA, LISTA, FALLO }
    @Volatile var estado = Estado.ESPERA; @Volatile var nombre = ""; @Volatile var total = -1L; @Volatile var tipo = ""; @Volatile var marca = ""; @Volatile var destino = ""; @Volatile var falla = ""; @Volatile var porSegundo = 0L
    /** Con qué navegador se pidió y desde qué página: hay sitios que solo así entregan el archivo. Vacío: no viene del navegador de la app. */
    @Volatile var agente = ""; @Volatile var viene = ""
    /** El enlace era una página y no un archivo. [compartida]: llegó de otra app y falta ver qué era. */
    @Volatile var esPagina = false; @Volatile var compartida = false
    /** Cuántas conexiones van en este momento. */
    val vivos = java.util.concurrent.atomic.AtomicInteger()
    /** Hay un hilo a cargo. Al pausar y seguir rápido, el de antes tiene que acabar primero. */
    @Volatile var ocupada = false
    val pedazos = java.util.concurrent.CopyOnWriteArrayList<Pedazo>()
    val hecho get() = pedazos.sumOf { it.va }
    fun json(): JSONObject = JSONObject().put("id", id).put("u", url).put("e", estado.name).put("n", nombre).put("t", total).put("m", tipo).put("k", marca).put("d", destino).put("f", falla).put("a", agente).put("v", viene).put("w", esPagina).put("p", JSONArray().apply { pedazos.forEach { put(JSONArray().put(it.ini).put(it.fin).put(it.va)) } })
    companion object { fun de(o: JSONObject) = Descarga(o.getLong("id"), o.getString("u")).apply { estado = Estado.valueOf(o.getString("e")).let { if (it == Estado.BAJANDO) Estado.PAUSA else it }; nombre = o.optString("n"); total = o.optLong("t", -1); tipo = o.optString("m"); marca = o.optString("k"); destino = o.optString("d"); falla = o.optString("f"); agente = o.optString("a"); viene = o.optString("v"); esPagina = o.optBoolean("w"); val a = o.getJSONArray("p"); for (i in 0 until a.length()) a.getJSONArray(i).let { pedazos += Pedazo(it.getLong(0), it.getLong(1), it.getLong(2)) } } }
}

/**
 * Baja archivos con varias conexiones a la vez. Cada una trae un pedazo y lo escribe en su lugar, así que se
 * puede pausar, cerrar la app y seguir donde se quedó, si el servidor lo permite.
 */
object Descargas {
    private lateinit var app: Context; private lateinit var guardado: File
    val lista = java.util.concurrent.CopyOnWriteArrayList<Descarga>()
    var oyente: (() -> Unit)? = null
    /** 0: según lo que pese. */
    var conexiones get() = Mem.n("bajaPartes", 0); set(v) = Mem.pon("bajaPartes", v)
    /** En cuántas partes se baja: un archivo chico no alcanza a aprovechar muchas, y uno grande sí. Con dos internet hacen falta más, para que a cada lado le toquen varias. */
    fun partes(bytes: Long): Int {
        if (bytes in 0 until 2 * MINIMO) return 1
        val n = if (conexiones > 0) conexiones else when { bytes < 0 -> 1; bytes < 10L shl 20 -> 2; bytes < 40L shl 20 -> 4; bytes < 300L shl 20 -> 8; bytes < 2L shl 30 -> 12; else -> 16 }
        val dos = conexiones == 0 && bytes > 10L shl 20 && Suma.sumandoAqui(app.packageName); return minOf((if (dos) maxOf(n, 12) else n).toLong(), (bytes / MINIMO).coerceAtLeast(1)).toInt()
    }
    /** 0: solo, según lo medido. 1: de 1 a 6 am. */
    var modoHora get() = Mem.n("bajaHora", 0); set(v) = Mem.pon("bajaHora", v)
    private const val JUNTAS = 2; private const val MINIMO = 1L shl 20

    @Synchronized fun iniciar(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext; guardado = File(app.filesDir, "descargas.json")
        runCatching { if (guardado.exists()) JSONArray(guardado.readText()).let { a -> for (i in 0 until a.length()) lista += Descarga.de(a.getJSONObject(i)) } }.onFailure { Motor.anotar("descargas: $it") }
    }
    @Synchronized private fun guardar() { runCatching { val t = File(guardado.path + ".n"); t.writeText(JSONArray().apply { lista.forEach { put(it.json()) } }.toString()); t.renameTo(guardado) } }
    private fun avisar() { Motor.enPrincipal { oyente?.invoke() } }
    val activas get() = lista.filter { it.estado == Descarga.Estado.BAJANDO }

    /** El primer enlace que venga en un texto. */
    fun enlace(s: String?): String? = s?.let { Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE).find(it)?.value?.trimEnd('.', ',', ')', ';') }

    /** La que ya está en la lista con ese enlace y no ha terminado. */
    fun yaEsta(url: String) = lista.firstOrNull { it.url == url && it.estado != Descarga.Estado.LISTA }
    /** Un enlace que mandaron de otra app: empieza sola. */
    fun compartida(url: String): Descarga = yaEsta(url)?.also { if (it.estado != Descarga.Estado.BAJANDO) seguir(it) } ?: agregar(url, false) { compartida = true }
    fun agregar(url: String, buenaHora: Boolean, antes: Descarga.() -> Unit = {}): Descarga { val d = Descarga(System.currentTimeMillis(), url).apply(antes); if (buenaHora) d.estado = Descarga.Estado.BUENA_HORA; lista.add(0, d); guardar(); mover(); return d }
    fun pausar(d: Descarga) { d.estado = Descarga.Estado.PAUSA; guardar(); avisar(); mover() }
    fun seguir(d: Descarga) { d.falla = ""; d.esPagina = false; d.estado = Descarga.Estado.ESPERA; guardar(); mover() }
    fun aBuenaHora(d: Descarga) { d.estado = Descarga.Estado.BUENA_HORA; guardar(); avisar(); mover() }
    /** Con [archivo] también se borra lo bajado. */
    fun quitar(d: Descarga, archivo: Boolean) { val lista0 = d.estado == Descarga.Estado.LISTA; d.estado = Descarga.Estado.PAUSA; lista.remove(d); guardar(); avisar(); if (archivo || !lista0) thread { Thread.sleep(400); borrar(d) }; mover() }

    /** Echa a andar las que toquen. */
    @Synchronized fun mover() {
        while (activas.size < JUNTAS) { val d = lista.lastOrNull { it.estado == Descarga.Estado.ESPERA && !it.ocupada } ?: break; d.ocupada = true; d.estado = Descarga.Estado.BAJANDO; thread(name = "descarga") { bajar(d) } }
        if (activas.isNotEmpty()) DescargaService.prender(app); avisar()
    }

    // ---- a buena hora ----
    private var horasVistas: Array<Float?>? = null; private var horasDe = 0L
    /** Las horas en que esta red ha dado más, o la madrugada si todavía no se sabe. Lee un archivo: fuera del hilo principal. */
    fun buenasHoras(): List<Int> {
        if (modoHora == 1) return (1..5).toList()
        val hoy = LocalDate.now().toEpochDay(); if (horasVistas == null || horasDe != hoy) { horasDe = hoy; horasVistas = Caja.porHora(Caja.leer(Motor.estado.red)) }
        val v = horasVistas!!; val con = v.indices.filter { v[it] != null }; if (con.size < 8) return (1..5).toList()
        val corte = con.map { v[it]!! }.sorted()[con.size * 3 / 4]; return con.filter { v[it]!! >= corte }
    }
    val sinHistoria get() = modoHora == 0 && (horasVistas?.count { it != null } ?: 0) < 8
    fun esBuenaHora() = Caja.volando || LocalTime.now().hour in buenasHoras()
    /** Cada minuto. Las que esperan buena hora arrancan cuando llega. */
    fun minuto() { if (!::app.isInitialized || lista.none { it.estado == Descarga.Estado.BUENA_HORA }) return; thread { if (esBuenaHora()) { lista.filter { it.estado == Descarga.Estado.BUENA_HORA }.forEach { it.estado = Descarga.Estado.ESPERA }; Motor.enPrincipal { mover() } } } }

    // ---- red ----
    private class Fatal(m: String) : IOException(m)
    /** El sitio no acepta tantas conexiones a la vez. */
    private class Lleno(m: String) : IOException(m)
    /** Sigue los reenvíos a mano: Android no pasa solo de http a https. */
    private fun abrir(d: Descarga, desde: Long, hasta: Long, marca: String): HttpURLConnection {
        var u = URL(d.url)
        repeat(9) {
            val c = (u.openConnection() as HttpURLConnection).apply { connectTimeout = 12_000; readTimeout = 20_000; useCaches = false; instanceFollowRedirects = false; setRequestProperty("User-Agent", d.agente.ifEmpty { "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36" }); if (d.viene.isNotEmpty()) setRequestProperty("Referer", d.viene); if (d.agente.isNotEmpty()) runCatching { android.webkit.CookieManager.getInstance().getCookie(u.toString()) }.getOrNull()?.let { setRequestProperty("Cookie", it) }; setRequestProperty("Accept-Encoding", "identity"); setRequestProperty("Range", "bytes=$desde-${if (hasta > 0) hasta - 1 else ""}"); if (marca.isNotEmpty()) setRequestProperty("If-Range", marca) }
            when (c.responseCode) { 301, 302, 303, 307, 308 -> { val a = c.getHeaderField("Location") ?: throw Fatal("el enlace manda a ningún lado"); c.disconnect(); u = URL(u, a); if (u.protocol !in setOf("http", "https")) throw Fatal("el enlace abre otra app") } else -> return c }
        }
        throw Fatal("el enlace da vueltas sin llegar")
    }
    private fun nombreDe(c: HttpURLConnection): String {
        val d = c.getHeaderField("Content-Disposition") ?: ""
        val n = Regex("filename\\*\\s*=\\s*[^']*'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it.trim().replace("+", "%2B"), "UTF-8") }.getOrNull() }
            ?: Regex("filename\\s*=\\s*\"?([^\";]+)", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.trim()?.let { s -> if (s.any { it.code in 128..255 }) String(s.toByteArray(Charsets.ISO_8859_1)) else s }
            ?: c.url.path.substringAfterLast('/').let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }
        val limpio = n.map { if (it in "\\/:*?\"<>|" || it.code < 32) '_' else it }.joinToString("").trim().trim('.').take(120); return limpio.ifEmpty { "archivo" }
    }
    /** Pregunta qué es el archivo y lo deja listo para empezar. */
    private fun preparar(d: Descarga) {
        val c = abrir(d, 0, 1, ""); try {
            val r = c.responseCode; if (r !in 200..299) throw Fatal(when (r) { 401, 403 -> { d.esPagina = true; "el sitio no dejó bajarlo ($r). Entra con el navegador y baja desde ahí" }; 404, 410 -> "el archivo ya no está ahí"; else -> "el sitio contestó $r" })
            val tipo = c.contentType?.substringBefore(';')?.trim() ?: "application/octet-stream"
            if (tipo == "text/html" && c.getHeaderField("Content-Disposition")?.contains("attachment", true) != true) { d.esPagina = true; throw Fatal("ese enlace es una página, no un archivo. Ábrela en el navegador y baja desde ahí") }
            d.tipo = tipo; d.nombre = nombreDe(c); val rango = r == 206; d.total = if (rango) c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1 else c.contentLengthLong
            if ('.' !in d.nombre) MimeTypeMap.getSingleton().getExtensionFromMimeType(tipo)?.let { d.nombre += ".$it" }
            d.marca = c.getHeaderField("ETag")?.takeIf { !it.startsWith("W/") } ?: c.getHeaderField("Last-Modified") ?: ""
            val n = if (!rango) 1 else partes(d.total); d.pedazos.clear()
            if (d.total <= 0 || !rango) d.pedazos += Pedazo(0, if (d.total > 0) d.total else -1) else for (k in 0 until n) d.pedazos += Pedazo(d.total * k / n, d.total * (k + 1) / n)
            if (!rango) d.marca = SIN_RANGO
        } finally { c.disconnect() }
        borrar(d); d.destino = crear(d); Motor.anotar("descarga: ${d.nombre}, ${d.total} bytes, ${d.pedazos.size} conexiones"); guardar(); avisar()
    }
    private const val SIN_RANGO = "-"

    private fun bajar(d: Descarga) {
        try {
            if (d.destino.isNotEmpty() && runCatching { escribir(d).close() }.isFailure) d.destino = ""        // Android borró lo que iba, o lo borró la persona
            if (d.destino.isEmpty()) { d.pedazos.clear(); conPaciencia(d) { preparar(d) } }
            if (d.estado != Descarga.Estado.BAJANDO) return
            if (d.marca == SIN_RANGO) d.pedazos.forEach { it.va = 0 }
            escribir(d).use { p -> FileOutputStream(p.fileDescriptor).use { s ->
                val canal = s.channel; val error = arrayOfNulls<Throwable>(1); val hilos = ArrayList<Thread>()
                // Con dos internet hacen falta más: así a cada lado le tocan varias
                Suma.aplicar(); val cuantos = if (d.marca == SIN_RANGO) 1 else partes(d.total); val deInicio = minOf(cuantos, if (conexiones > 0) cuantos else 6); d.vivos.set(deInicio)
                // Se empieza con unas cuantas y se abren más mientras sirva: con un internet lento, muchas a la vez se estorban
                fun lanza(k: Int) { hilos += thread(name = "pedazo$k") { try { while (error[0] == null && d.estado == Descarga.Estado.BAJANDO) { val q = tomar(d) ?: break; try { conPaciencia(d) { traer(d, q, canal) } } finally { soltar(q) } }; d.vivos.decrementAndGet() } catch (e: Throwable) {
                    // Si las demás siguen bajando, esta se retira y lo suyo lo toma otra: hay sitios que solo dejan unas cuantas a la vez
                    if (d.vivos.decrementAndGet() > 0 && d.hecho > 0 && e is IOException && e.message?.contains("ENOSPC") != true) Motor.anotar("descarga: sigo con ${d.vivos.get()} conexiones, ${e.message}") else if (error[0] == null) error[0] = e } } }
                repeat(deInicio) { lanza(it) }; var etapa = 0f; var toca = SystemClock.elapsedRealtime() + 4000
                var antes = d.hecho; var t = SystemClock.elapsedRealtime(); var suave = 0f; var vuelta = 0
                while (hilos.any { it.isAlive }) { hilos.firstOrNull { it.isAlive }?.join(500); val h = SystemClock.elapsedRealtime(); if (h - t >= 500) { val x = (d.hecho - antes) * 1000f / (h - t); suave = if (suave == 0f) x else suave * .75f + x * .25f; d.porSegundo = suave.toLong(); antes = d.hecho; t = h; avisar(); if (++vuelta % 6 == 0) guardar()
                    if (h >= toca && hilos.size < cuantos && error[0] == null && d.vivos.get() >= hilos.size) { if (suave > etapa * 1.08f) { etapa = suave; toca = h + 3500; repeat(minOf(3, cuantos - hilos.size)) { d.vivos.incrementAndGet(); lanza(hilos.size) } } else toca = Long.MAX_VALUE } } }
                d.porSegundo = 0; error[0]?.let { throw it }
                if (d.estado != Descarga.Estado.BAJANDO) { canal.force(false); guardar(); return }
                if (d.total > 0 && d.hecho != d.total) throw IOException("llegó incompleto")
                canal.force(true)
            } }
            cerrar(d); if (d.total < 0) d.total = d.hecho; d.estado = Descarga.Estado.LISTA; Motor.anotar("descarga: terminó ${d.nombre}"); guardar(); DescargaService.lista(app, d)
        } catch (e: Throwable) {
            d.porSegundo = 0; Motor.anotar("descarga: ${d.nombre}: $e")
            if (d.estado == Descarga.Estado.BAJANDO) { d.falla = if (e is Fatal) e.message!! else if (e is IOException && e.message?.contains("ENOSPC") == true) "no hay espacio en el teléfono" else "se cortó el internet"; d.estado = Descarga.Estado.FALLO }; guardar()
        } finally { d.vivos.set(0); d.ocupada = false; Motor.enPrincipal { mover() } }
    }
    /** Repite mientras avance. Se rinde tras dos minutos sin que llegue nada. */
    private fun conPaciencia(d: Descarga, f: () -> Unit) {
        var malas = 0; var iba = d.hecho
        while (true) { try { f(); return } catch (e: Fatal) { throw e } catch (e: Lleno) { if (d.vivos.get() > 1 || ++malas > 12) throw e; Thread.sleep(2000L * malas.coerceAtMost(5)) } catch (e: IOException) { if (d.estado != Descarga.Estado.BAJANDO) return; if (e.message?.contains("ENOSPC") == true) throw e; val h = d.hecho; if (h > iba) { iba = h; malas = 0 }; if (++malas > 12) throw e; Thread.sleep(minOf(1000L * malas, 10_000)) } }
    }
    private val tomados = java.util.Collections.synchronizedSet(HashSet<Pedazo>())
    /** Un pedazo libre; si ya no hay, la mitad de lo que le falta al más atrasado. */
    @Synchronized private fun tomar(d: Descarga): Pedazo? {
        d.pedazos.firstOrNull { it !in tomados && it.falta > 0 }?.let { tomados += it; return it }
        if (d.marca == SIN_RANGO || d.total <= 0) return null
        val g = d.pedazos.filter { it.falta > 2 * MINIMO }.maxByOrNull { it.falta } ?: return null
        val medio = g.ini + g.va + g.falta / 2; val n = Pedazo(medio, g.fin); g.fin = medio; d.pedazos += n; tomados += n; return n
    }
    private fun soltar(p: Pedazo) { tomados -= p }
    private fun traer(d: Descarga, p: Pedazo, canal: java.nio.channels.FileChannel) {
        if (d.marca == SIN_RANGO) p.va = 0
        val c = abrir(d, p.ini + p.va, p.fin, if (d.marca == SIN_RANGO) "" else d.marca)
        try {
            val r = c.responseCode
            if (r == 200 && p.ini + p.va > 0) throw Fatal("el archivo cambió en el sitio. Quítalo y vuelve a empezar")
            if (r == 416 && p.fin < 0) { p.fin = p.ini + p.va; return }
            if (r !in 200..299) { if (r == 429 || r == 503) throw Lleno("respuesta $r"); if (r in setOf(500, 502, 504)) throw IOException("respuesta $r"); throw Fatal(if (r == 403 || r == 410) "el enlace ya venció. Copia uno nuevo" else "el sitio contestó $r") }
            c.inputStream.use { s -> val b = ByteArray(65536)
                while (d.estado == Descarga.Estado.BAJANDO) {
                    // [fin] puede acercarse a media descarga, si otro hilo tomó la segunda mitad
                    val cabe = p.falta; if (cabe <= 0) return
                    val n = s.read(b, 0, minOf(b.size.toLong(), cabe).toInt()); if (n < 0) { if (p.fin >= 0 && p.falta > 0) throw IOException("se cerró antes de acabar"); if (p.fin < 0) p.fin = p.ini + p.va; return }
                    synchronized(this) { val m = minOf(n.toLong(), p.falta).toInt(); val q = ByteBuffer.wrap(b, 0, m); var o = p.ini + p.va; while (q.hasRemaining()) o += canal.write(q, o); p.va += m }
                } }
        } finally { c.disconnect() }
    }

    // ---- archivo ----
    private fun crear(d: Descarga): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, d.nombre); put(MediaStore.Downloads.MIME_TYPE, d.tipo.ifEmpty { "application/octet-stream" }); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/WiFi Driver"); put(MediaStore.Downloads.IS_PENDING, 1) }
            return app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)?.toString() ?: throw IOException("no se pudo crear el archivo")
        }
        val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("no hay almacenamiento"); var f = File(dir, d.nombre); var k = 1; while (f.exists()) f = File(dir, "${d.nombre.substringBeforeLast('.')} (${k++}).${d.nombre.substringAfterLast('.', "")}".trimEnd('.')); f.createNewFile(); return Uri.fromFile(f).toString()
    }
    private fun escribir(d: Descarga): ParcelFileDescriptor { val u = Uri.parse(d.destino); return if (u.scheme == "file") ParcelFileDescriptor.open(File(u.path!!).also { if (!it.exists()) throw java.io.FileNotFoundException() }, ParcelFileDescriptor.MODE_READ_WRITE) else app.contentResolver.openFileDescriptor(u, "rw") ?: throw java.io.FileNotFoundException() }
    private fun cerrar(d: Descarga) { val u = Uri.parse(d.destino); if (Build.VERSION.SDK_INT >= 29 && u.scheme != "file") { app.contentResolver.update(u, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null); app.contentResolver.query(u, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) d.nombre = it.getString(0) } } }
    private fun borrar(d: Descarga) { if (d.destino.isEmpty()) return; val u = Uri.parse(d.destino); runCatching { if (u.scheme == "file") File(u.path!!).delete() else app.contentResolver.delete(u, null, null) }; d.destino = "" }
    /** Para abrirlo con otra app. Null en Android 9 o anterior, donde no se puede prestar el archivo. */
    fun abrirCon(d: Descarga): Intent? { val u = Uri.parse(d.destino); if (u.scheme != "content") return null; val tipo = MimeTypeMap.getSingleton().getMimeTypeFromExtension(d.nombre.substringAfterLast('.', "").lowercase()) ?: d.tipo; return Intent(Intent.ACTION_VIEW).setDataAndType(u, tipo).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK) }
}
