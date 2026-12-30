package com.lalocf.wifidriver.motor

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** «3:05 p. m.» se queda en «3:05 pm», traiga el espacio que traiga. */
fun horaCorta(s: String) = s.replace(Regex("([ap])\\.[\\s\\u00a0\\u202f]*m\\."), "$1m")

/** Mediciones seguidas: una columna por cosa medida, una cada [cada] segundos. NaN: no hubo dato. */
class Curva(val cada: Float, val columnas: List<String>, val v: List<FloatArray>) {
    val n get() = v.firstOrNull()?.size ?: 0
    fun de(c: String) = columnas.indexOf(c).let { if (it < 0) null else v[it] }
    fun json() = JSONObject().put("cada", cada.toDouble()).put("col", JSONArray(columnas)).put("v", JSONArray().apply { v.forEach { x -> put(x.joinToString(" ") { if (it.isNaN()) "-" else "%.2f".format(Locale.ROOT, it).trimEnd('0').trimEnd('.') }) } })
    companion object {
        fun de(o: JSONObject) = Curva(o.getDouble("cada").toFloat(), o.getJSONArray("col").let { a -> (0 until a.length()).map { a.getString(it) } }, o.getJSONArray("v").let { a -> (0 until a.length()).map { i -> a.getString(i).split(' ').filter { it.isNotEmpty() }.map { it.toFloatOrNull() ?: Float.NaN }.toFloatArray() } })
    }
}

/** Una investigación guardada. [solo]: la guardó la app por su cuenta. */
class Archivo(val id: Long, val tipo: String, val nombre: String, val desde: Long, val hasta: Long, val red: String, val resumen: String, val datos: List<Pair<String, String>>, val solo: Boolean, val conCurva: Boolean, val marcas: List<Pair<Long, String>> = emptyList()) {
    fun json(): JSONObject = JSONObject().put("id", id).put("t", tipo).put("n", nombre).put("d", desde).put("h", hasta).put("r", red).put("s", resumen).put("x", JSONArray().apply { datos.forEach { put(JSONArray().put(it.first).put(it.second)) } }).put("solo", solo).put("curva", conCurva).also { o -> if (marcas.isNotEmpty()) o.put("m", JSONArray().apply { marcas.forEach { put(JSONArray().put(it.first).put(it.second)) } }) }
    fun con(n: String) = Archivo(id, tipo, n, desde, hasta, red, resumen, datos, false, conCurva, marcas)
    companion object { fun de(o: JSONObject) = Archivo(o.getLong("id"), o.getString("t"), o.getString("n"), o.getLong("d"), o.getLong("h"), o.optString("r"), o.optString("s"), o.getJSONArray("x").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { x -> x.getString(0) to x.getString(1) } } }, o.optBoolean("solo"), o.optBoolean("curva"), o.optJSONArray("m")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).let { x -> x.getLong(0) to x.getString(1) } } } ?: emptyList()) }
}

/**
 * Todo lo que se investiga queda en un archivo: grabaciones del tablero, pruebas, diagnósticos y causas. El primer
 * renglón de cada uno trae lo que se ve en la lista y el segundo, si hay, las mediciones: así la lista abre rápido.
 */
object Archivos {
    const val GRABACION = "grabacion"; const val VELOCIDAD = "velocidad"; const val LENTO = "lento"; const val CAUSA = "causa"; const val PING = "ping"; const val REVISION = "revision"; const val ALCANCE = "alcance"; const val CHIP = "chip"; const val OTRO = "otro"
    val TIPOS = linkedMapOf(GRABACION to "Grabaciones", VELOCIDAD to "Pruebas de velocidad", LENTO to "Por qué va lento", CAUSA to "Causas", PING to "Brincos de ping", REVISION to "Revisiones", ALCANCE to "Alcance", CHIP to "Exámenes del chip", OTRO to "Otras")
    private const val TOPE_SOLAS = 150; private const val TOPE = 2000
    private lateinit var app: Context; private val cola = Executors.newSingleThreadExecutor { Thread(it, "archivos").apply { isDaemon = true } }
    private val carpeta get() = File(app.filesDir, "investigacion").apply { mkdirs() }
    private fun f(id: Long) = File(carpeta, "$id.json")
    val alCambiar = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    private fun avisa() = Motor.enPrincipal { alCambiar.forEach { it() } }
    fun iniciar(c: Context) { if (!::app.isInitialized) app = c.applicationContext }

    private var ultimo = 0L
    @Synchronized fun nuevoId(): Long { ultimo = maxOf(System.currentTimeMillis(), ultimo + 1); return ultimo }
    /** Se escribe aparte. Con un [id] de antes, lo cambia. */
    fun guardar(tipo: String, nombre: String, resumen: String, datos: List<Pair<String, String>>, desde: Long = System.currentTimeMillis(), hasta: Long = System.currentTimeMillis(), red: String = Donde.nombre(), curva: Curva? = null, solo: Boolean = false, id: Long = nuevoId(), marcas: List<Pair<Long, String>> = emptyList()): Long {
        val a = Archivo(id, tipo, nombre.trim().take(60).ifEmpty { TIPOS[tipo] ?: "Sin nombre" }, desde, hasta, red, resumen, datos, solo, curva != null && curva.n > 1, marcas)
        cola.execute { runCatching { escribir(a, if (a.conCurva) curva!!.json().toString() else null); recorta(); avisa() }.onFailure { Motor.anotar("archivos: $it") } }
        return id
    }
    private fun escribir(a: Archivo, curva: String?) { val t = File(carpeta, "${a.id}.n"); t.writeText(a.json().toString() + "\n" + (curva ?: "")); if (!t.renameTo(f(a.id))) throw java.io.IOException("no se pudo guardar") }
    private fun ids() = carpeta.list().orEmpty().mapNotNull { it.takeIf { n -> n.endsWith(".json") }?.removeSuffix(".json")?.toLongOrNull() }.sortedDescending()
    /** Las que guardó sola la app se van reemplazando; las que la persona hizo se quedan. */
    private fun recorta() { val v = ids(); if (v.size <= TOPE_SOLAS) return; v.mapNotNull(::cabeza).filter { it.solo }.drop(TOPE_SOLAS).forEach { f(it.id).delete() }; ids().drop(TOPE).forEach { f(it).delete() } }
    private fun cabeza(id: Long): Archivo? = runCatching { f(id).bufferedReader().use { Archivo.de(JSONObject(it.readLine())) } }.getOrNull()

    // ---- leer: fuera del hilo principal ----
    /** Los más nuevos primero. Espera a que termine lo que se está guardando. */
    fun todos(): List<Archivo> = cola.submit<List<Archivo>> { ids().mapNotNull(::cabeza).sortedByDescending { it.desde } }.get()
    fun leer(id: Long): Pair<Archivo, Curva?>? = cola.submit<Pair<Archivo, Curva?>?> { runCatching { f(id).readLines().let { l -> Archivo.de(JSONObject(l[0])) to l.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { Curva.de(JSONObject(it)) } } }.getOrNull() }.get()
    fun peso(): Long = carpeta.listFiles().orEmpty().sumOf { it.length() }
    fun renombrar(id: Long, n: String) = cola.execute { runCatching { val l = f(id).readLines(); escribir(Archivo.de(JSONObject(l[0])).con(n.trim().take(60)), l.getOrNull(1)?.takeIf { it.isNotEmpty() }); avisa() } }
    fun borrar(v: Collection<Long>) = cola.execute { val chip = v.filter { cabeza(it)?.tipo == CHIP }; if (chip.isNotEmpty()) borradas = (borradas + chip.map { "$it" }).sortedDescending().take(300).toSet(); v.forEach { f(it).delete() }; avisa() }
    /** Los exámenes que se borraron: para que el otro aparato también los quite y no regresen al sincronizar. */
    private var borradas get() = Mem.lista("examenBorrados"); set(v) = Mem.pon("examenBorrados", v)
    fun deTipo(t: String): List<Archivo> = todos().filter { it.tipo == t }

    // ---- exámenes del chip, iguales en los dos aparatos: fuera del hilo principal ----
    fun llevaExamenes(): JSONObject = cola.submit<JSONObject> { JSONObject().put("b", JSONArray(borradas.toList())).put("v", JSONArray().apply { ids().filter { cabeza(it)?.tipo == CHIP }.take(60).forEach { put(JSONObject().put("i", it).put("t", f(it).readText())) } }) }.get()
    /** Cuántos llegaron nuevos. */
    fun traeExamenes(o: JSONObject): Int = cola.submit<Int> {
        val b = o.optJSONArray("b") ?: JSONArray(); val fuera = (0 until minOf(b.length(), 300)).mapNotNull { b.optString(it).toLongOrNull() }.toSet(); var cambio = false
        fuera.forEach { if (cabeza(it)?.tipo == CHIP) { f(it).delete(); cambio = true } }; if (fuera.any { "$it" !in borradas }) borradas = (borradas + fuera.map { "$it" }).sortedDescending().take(300).toSet()
        val v = o.optJSONArray("v") ?: JSONArray(); var n = 0
        for (i in 0 until minOf(v.length(), 60)) runCatching { val x = v.getJSONObject(i); val id = x.getLong("i"); val t = x.getString("t"); val a = Archivo.de(JSONObject(t.substringBefore('\n'))); if (id > 0 && a.id == id && a.tipo == CHIP && t.length < 200_000 && "$id" !in borradas && !f(id).exists()) { f(id).writeText(t); n++ } }
        if (n > 0 || cambio) avisa(); n }.get()

    // ---- para llevar ----
    private val MX = Locale("es", "MX")
    fun fecha(t: Long): String = horaCorta(SimpleDateFormat("d 'de' MMMM 'de' yyyy, h:mm:ss a", MX).format(Date(t)))
    fun texto(a: Archivo) = buildString {
        append(a.nombre).append('\n').append(TIPOS[a.tipo] ?: "Investigación").append(" · WiFi Driver\n\n"); append("Empezó: ").append(fecha(a.desde)).append('\n'); if (a.hasta - a.desde > 1000) append("Terminó: ").append(fecha(a.hasta)).append('\n'); if (a.red.isNotEmpty()) append("Red: ").append(a.red).append('\n')
        if (a.resumen.isNotEmpty()) append('\n').append(a.resumen).append('\n'); if (a.datos.isNotEmpty()) append('\n'); a.datos.forEach { (k, v) -> append(k).append(": ").append(v).append('\n') }
        if (a.marcas.isNotEmpty()) { append("\nMomentos marcados\n"); a.marcas.forEach { (t, m) -> append(fecha(t)).append(": ").append(m).append('\n') } }
    }
    /** Para abrirlo en Excel o en Hojas de cálculo: una fila por medición, con su hora. */
    fun csv(a: Archivo, c: Curva): String { val h = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT); return buildString { val con = a.marcas.isNotEmpty(); append("hora,").append(c.columnas.joinToString(",")).append(if (con) ",marca\n" else "\n"); for (i in 0 until c.n) { append(h.format(Date(a.desde + (i * c.cada * 1000).toLong()))); c.v.forEach { x -> append(','); x.getOrElse(i) { Float.NaN }.let { if (!it.isNaN()) append("%.2f".format(Locale.ROOT, it)) } }; if (con) { val t0 = a.desde + (i * c.cada * 1000).toLong(); val t1 = t0 + (c.cada * 1000).toLong(); append(',').append(a.marcas.filter { it.first in t0 until t1 }.joinToString(" / ") { it.second.replace(',', ' ').replace('"', ' ') }) }; append('\n') } } }
    fun nombreDe(a: Archivo) = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date(a.desde)) + " " + a.nombre.map { if (it.isLetterOrDigit() || it in " -_.") it else ' ' }.joinToString("").replace(Regex(" +"), " ").trim().ifEmpty { "sin nombre" }
    /** Todo en un ZIP que se abre en cualquier lado, con la historia por minuto. No lleva contraseñas. Fuera del hilo principal. */
    fun zip(salida: java.io.OutputStream) = cola.submit { ZipOutputStream(salida.buffered()).use { z ->
        val vistos = HashSet<String>(); fun pon(n: String, s: ByteArray) { var q = n; var k = 2; while (!vistos.add(q)) q = n.substringBeforeLast('.') + " (${k++})." + n.substringAfterLast('.'); z.putNextEntry(ZipEntry(q)); z.write(s); z.closeEntry() }
        ids().forEach { id -> runCatching { val l = f(id).readLines(); val a = Archivo.de(JSONObject(l[0])); val d = TIPOS[a.tipo] ?: "Otras"; pon("$d/${nombreDe(a)}.txt", texto(a).toByteArray()); l.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { pon("$d/${nombreDe(a)}.csv", csv(a, Curva.de(JSONObject(it))).toByteArray()) } } }
        pon("Historia por minuto.csv", buildString { append("hora,lo_mas_rapido_mbps,bajada_mbps,subida_mbps,ping_ms,senal_dbm,canal,ancho_mhz,enlace_mbps,temperatura_c,modem_encendido_s,red\n"); val h = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT); Caja.leer().forEach { m -> append(h.format(Date(m.t))).append(",${"%.2f,%.2f,%.2f".format(Locale.ROOT, m.tope, m.media, m.sube)},${if (m.ping < 0) "" else "%.0f".format(Locale.ROOT, m.ping)},${m.senal},${m.canal},${m.ancho},${m.enlace},${m.calor},${m.encendido},${m.red.replace(',', ' ')}\n") } }.toByteArray())
        pon("Enlace con el módem.csv", Calidad.csv(Calidad.leer()).toByteArray())
        pon("Lo que hizo la app.txt", Diario.notas().joinToString("\n") { "${fecha(it.cuando)}  ${it.texto}" }.toByteArray())
    } }.get()

    // ---- copia de seguridad ----
    /** Para la copia completa. Primero las más nuevas, hasta 14 MB. */
    fun lleva(): JSONArray = cola.submit<JSONArray> { var queda = 14_000_000L; JSONArray().apply { ids().forEach { id -> val x = f(id); if (x.length() <= queda) { queda -= x.length(); put(JSONObject().put("i", id).put("t", x.readText())) } } } }.get()
    fun trae(a: JSONArray): Int = cola.submit<Int> { var n = 0; for (i in 0 until minOf(a.length(), TOPE)) runCatching { val o = a.getJSONObject(i); val id = o.getLong("i"); val t = o.getString("t"); Archivo.de(JSONObject(t.substringBefore('\n'))); if (id > 0 && !f(id).exists()) { f(id).writeText(t); n++; if ("$id" in borradas) borradas = borradas - "$id" } }; avisa(); n }.get()

    /** Una copia en Descargas/WiFi Driver, que se queda aunque se quite la app. Siempre es el mismo archivo. */
    var copiaSola get() = Mem.b("archivosCopia", true); set(v) = Mem.pon("archivosCopia", v)
    const val COPIA = "Investigaciones de WiFi Driver.zip"
    val ultimaCopia get() = Mem.s("archivosCopiaT")?.toLongOrNull() ?: 0L
    fun enDescargas(): Boolean = runCatching {
        val r = app.contentResolver
        if (Build.VERSION.SDK_INT >= 29) {
            val donde = MediaStore.Downloads.EXTERNAL_CONTENT_URI; val ya = r.query(donde, arrayOf(MediaStore.Downloads._ID), "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?", arrayOf(COPIA, "Download/WiFi Driver/"), null)?.use { if (it.moveToFirst()) ContentUris.withAppendedId(donde, it.getLong(0)) else null }
            // Se arma completa antes de tocar la de antes: si algo falla, la vieja sigue ahí
            val t = File(app.cacheDir, "investigaciones.zip"); t.outputStream().use { zip(it) }
            val u = ya ?: r.insert(donde, ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, COPIA); put(MediaStore.Downloads.MIME_TYPE, "application/zip"); put(MediaStore.Downloads.RELATIVE_PATH, "Download/WiFi Driver") }) ?: return false
            r.openOutputStream(u, "wt")!!.use { o -> t.inputStream().use { it.copyTo(o) } }; t.delete()
        } else { val d = File(app.getExternalFilesDir(null), "WiFi Driver").apply { mkdirs() }; File(d, COPIA).outputStream().use { zip(it) } }
        Mem.pon("archivosCopiaT", System.currentTimeMillis().toString()); Motor.anotar("copia de las investigaciones en Descargas"); true
    }.onFailure { Motor.anotar("copia de las investigaciones: $it") }.getOrDefault(false)
    /** Una vez al día, si hay algo nuevo. */
    fun revisarCopia() { if (!copiaSola || System.currentTimeMillis() - ultimaCopia < 24 * 3_600_000L) return; kotlin.concurrent.thread(name = "copiaArchivos") { val n = ids().firstOrNull() ?: return@thread; if (n > ultimaCopia) enDescargas() } }
}
