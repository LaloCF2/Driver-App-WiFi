package com.lalocf.wifidriver.red

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import com.lalocf.wifidriver.motor.Ajustes
import com.lalocf.wifidriver.motor.Fase
import com.lalocf.wifidriver.motor.Motor
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.abs

/** Un servidor público de LibreSpeed. */
class Servidor(val nombre: String, val base: String, val baja: String, val sube: String, val ping: String, val ip: String) { var ms = 0f }

class Resultado(val cuando: Long, val bajada: Float, val subida: Float, val ping: Float, val variacion: Float, val conCarga: Float, val servidor: String, val red: String, val proveedor: String) {
    fun json() = JSONObject().put("c", cuando).put("b", bajada.toDouble()).put("s", subida.toDouble()).put("p", ping.toDouble()).put("v", variacion.toDouble()).put("k", conCarga.toDouble()).put("n", servidor).put("r", red).put("i", proveedor)
    companion object {
        fun de(o: JSONObject) = Resultado(o.getLong("c"), o.getDouble("b").toFloat(), o.getDouble("s").toFloat(), o.getDouble("p").toFloat(), o.getDouble("v").toFloat(), o.getDouble("k").toFloat(), o.getString("n"), o.getString("r"), o.optString("i"))
        fun guardados(): List<Resultado> = runCatching { JSONArray(Ajustes.pruebas).let { a -> (0 until a.length()).map { de(a.getJSONObject(it)) } } }.getOrDefault(emptyList())
        fun guardar(l: List<Resultado>) { Ajustes.pruebas = JSONArray().apply { l.take(40).forEach { put(it.json()) } }.toString() }
    }
}

object Web {
    fun abrir(u: String, ms: Int = 6000) = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = ms; readTimeout = ms; useCaches = false; setRequestProperty("User-Agent", "WiFiDriver-Android"); setRequestProperty("Accept-Encoding", "identity") }
    fun texto(u: String, ms: Int = 8000): String = abrir(u, ms).run { try { if (responseCode !in 200..299) throw java.io.IOException("respuesta $responseCode"); inputStream.bufferedReader().readText() } finally { disconnect() } }

    /** Por dónde está saliendo el internet en este momento. */
    fun redActual(c: Context): String {
        if (Motor.estado.fase == Fase.EN_LINEA) return "Adaptador · ${Motor.estado.red}"
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val k = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "Sin conexión"
        return when { k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi del teléfono"; k.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Datos móviles"; k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Cable de red"; else -> "Otra red" }
    }
}

object Servidores {
    private const val LISTA = "https://librespeed.org/backend-servers/servers.php"
    @Volatile var todos: List<Servidor> = emptyList(); private set

    fun cargar(): List<Servidor> {
        if (todos.isNotEmpty()) return todos
        val a = JSONArray(Web.texto(LISTA))
        todos = (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i); var b = o.getString("server"); if (b.startsWith("//")) b = "https:$b"
            if (!b.startsWith("https:")) return@mapNotNull null
            if (!b.endsWith("/")) b += "/"
            Servidor(o.getString("name"), b, b + o.getString("dlURL"), b + o.getString("ulURL"), b + o.getString("pingURL"), b + o.optString("getIpURL", "getIP.php"))
        }
        return todos
    }

    /** Ordenados del más cercano al más lejano. */
    fun cercanos(): List<Servidor> {
        val l = cargar(); val ex = Executors.newFixedThreadPool(16)
        l.forEach { s -> ex.execute { s.ms = runCatching { val c = Web.abrir(s.ping, 2500); fun una(): Float { val t = System.nanoTime(); (URL(s.ping).openConnection() as HttpURLConnection).run { connectTimeout = 2500; readTimeout = 2500; useCaches = false; if (responseCode !in 200..299) throw java.io.IOException(); inputStream.use { it.readBytes() } }; return (System.nanoTime() - t) / 1e6f }; c.disconnect(); una(); minOf(una(), una()) }.getOrDefault(Float.MAX_VALUE) } }
        ex.shutdown(); ex.awaitTermination(14, TimeUnit.SECONDS)
        return l.filter { it.ms > 0 && it.ms < Float.MAX_VALUE }.sortedBy { it.ms }
    }
}

enum class Etapa { SERVIDOR, PING, BAJADA, SUBIDA, LISTA, FALLO }

/** Mide como las páginas de velocidad: varias descargas a la vez, descartando el arranque. */
class PruebaVelocidad(private val fijo: Servidor?, private val red: String, private val aviso: (Etapa, Float, Float) -> Unit, private val fin: (Resultado?, String) -> Unit, private val rapida: Boolean = false) {
    @Volatile private var sigue = true
    private val trazo = LinkedHashMap<Etapa, ArrayList<Float>>(); private val gasto = AtomicLong(); private val desde = System.currentTimeMillis()
    /** Lo que gastó la prueba, en bytes. */
    val gastado get() = gasto.get()
    fun cancelar() { sigue = false }

    fun empezar() = thread(name = "velocidad") {
        try {
            aviso(Etapa.SERVIDOR, 0f, 0f)
            val s = fijo ?: Servidores.cercanos().firstOrNull() ?: throw java.io.IOException("ningún servidor contestó")
            aviso(Etapa.PING, 0f, 0f)
            val prov = runCatching { proveedor(s) }.getOrDefault("")
            val v = pings(s, if (rapida) 10 else 20); if (v.isEmpty()) throw java.io.IOException("el servidor no contestó")
            val ping = v.sorted()[v.size / 2]; val vari = v.zipWithNext { a, b -> abs(a - b) }.average().toFloat().let { if (it.isNaN()) 0f else it }
            val carga = java.util.Collections.synchronizedList(mutableListOf<Float>())
            val baja = medir(Etapa.BAJADA, 6, s, carga, if (rapida) 6_000 else 11_000); val sube = if (sigue) medir(Etapa.SUBIDA, 4, s, carga, if (rapida) 5_000 else 11_000) else 0f
            if (!sigue) { fin(null, ""); return@thread }
            if (baja <= 0f) throw java.io.IOException("no llegaron datos")
            val con = synchronized(carga) { if (carga.isEmpty()) ping else carga.sorted()[carga.size / 2] }
            val r = Resultado(System.currentTimeMillis(), baja, sube, ping, vari, con, s.nombre, red, prov)
            Resultado.guardar(listOf(r) + Resultado.guardados()); com.lalocf.wifidriver.motor.Caja.olvidarPrueba(); com.lalocf.wifidriver.motor.Visitas.prueba(r); runCatching { archivar(r) }; aviso(Etapa.LISTA, sube, 1f); fin(r, "")
        } catch (e: Exception) { Motor.anotar("prueba de velocidad: $e"); aviso(Etapa.FALLO, 0f, 0f); fin(null, if (sigue) e.message ?: "falló la conexión" else "") }
    }

    /** La prueba completa, con lo que dio cada momento, queda en un archivo. */
    private fun archivar(r: Resultado) {
        val b = trazo[Etapa.BAJADA].orEmpty(); val s = trazo[Etapa.SUBIDA].orEmpty(); val hueco = { n: Int -> List(n) { Float.NaN } }
        val u = com.lalocf.wifidriver.motor.Curva(.2f, listOf("bajada_mbps", "subida_mbps"), listOf((b + hueco(s.size)).toFloatArray(), (hueco(b.size) + s).toFloatArray())); fun n(x: Float) = com.lalocf.wifidriver.ui.mbps(x) + " Mbps"
        fun m(x: Float) = com.lalocf.wifidriver.ui.mseg(x)
        com.lalocf.wifidriver.motor.Archivos.guardar(com.lalocf.wifidriver.motor.Archivos.VELOCIDAD, "Prueba en ${r.red.substringAfter("Adaptador · ")}", "↓ ${n(r.bajada)}  ↑ ${n(r.subida)}  ping ${m(r.ping)}",
            listOf("Bajada" to n(r.bajada), "Subida" to n(r.subida), "Ping" to m(r.ping), "Variación del ping" to m(r.variacion), "Ping mientras descargas" to m(r.conCarga), "Servidor" to r.servidor, "Tu internet" to r.proveedor, "Se midió por" to r.red, "Tipo" to if (rapida) "Rápida" else "Completa", "Gastó" to com.lalocf.wifidriver.ui.tamano(gastado)).filter { it.second.isNotEmpty() }, desde, System.currentTimeMillis(), r.red.substringAfter("Adaptador · "), u)
    }

    /** Solo lo necesario para comparar: bajada, subida y ping con carga. Null si no llegó nada. */
    fun corta(s: Servidor): FloatArray? {
        val carga = java.util.Collections.synchronizedList(mutableListOf<Float>()); val b = medir(Etapa.BAJADA, 6, s, carga, 8_000); if (!sigue || b <= 0f) return null
        val con = synchronized(carga) { if (carga.isEmpty()) 0f else carga.sorted()[carga.size / 2] }
        val u = medir(Etapa.SUBIDA, 4, s, carga, 6_000); return if (sigue) floatArrayOf(b, u, con) else null
    }

    private fun pings(s: Servidor, n: Int): List<Float> = (0..n).mapNotNull { i ->
        if (!sigue) return@mapNotNull null
        val t = System.nanoTime(); val ok = runCatching { Web.abrir(s.ping, 3000).run { val c = responseCode; inputStream.use { it.readBytes() }; c in 200..299 } }.getOrDefault(false)
        if (ok && i > 0) (System.nanoTime() - t) / 1e6f else null         // el primero incluye abrir la conexión
    }

    /** Mbps promedio después del arranque. */
    private fun medir(e: Etapa, hilos: Int, s: Servidor, carga: MutableList<Float>, dura: Long = 11_000): Float {
        val propios = AtomicLong(); val fin = SystemClock.elapsedRealtime() + dura; val uid = Process.myUid(); val vivo = java.util.concurrent.atomic.AtomicBoolean(true)
        val h = (1..hilos).map { k -> thread(name = "medir$k") {
            Thread.sleep(k * 120L)
            while (vivo.get() && sigue && SystemClock.elapsedRealtime() < fin) runCatching {
                if (e == Etapa.BAJADA) Web.abrir("${s.baja}${if ('?' in s.baja) '&' else '?'}ckSize=100&r=${System.nanoTime()}", 8000).run {
                    try { inputStream.use { i -> val b = ByteArray(65536); while (vivo.get() && sigue && SystemClock.elapsedRealtime() < fin) { val n = i.read(b); if (n < 0) break; propios.addAndGet(n.toLong()) } } } finally { disconnect() }
                } else Web.abrir("${s.sube}?r=${System.nanoTime()}", 8000).run {
                    try {
                        requestMethod = "POST"; doOutput = true; setRequestProperty("Content-Type", "application/octet-stream"); val total = 20_000_000; setFixedLengthStreamingMode(total)
                        val b = ByteArray(16384).also { java.util.Random().nextBytes(it) }; var queda = total
                        val o = outputStream; while (queda > 0 && vivo.get() && sigue && SystemClock.elapsedRealtime() < fin) { val n = minOf(queda, b.size); o.write(b, 0, n); queda -= n; propios.addAndGet(n.toLong()) }
                        if (queda == 0) { o.close(); responseCode }
                    } finally { disconnect() }
                }
            }.onFailure { Thread.sleep(200) }
        } }
        val otro = thread(name = "pingcarga") { Thread.sleep(2500); while (vivo.get() && sigue) { carga += pings(s, 1); Thread.sleep(250) } }
        // Al subir, lo que la app ya escribió puede seguir esperando en el teléfono: cuenta lo que de verdad salió
        fun cuenta(): Long = if (e == Etapa.SUBIDA) TrafficStats.getUidTxBytes(uid).let { if (it > 0) it else propios.get() } else propios.get()
        val t0 = SystemClock.elapsedRealtime(); var ta = t0; var ba = cuenta(); val inicio = ba; var tb = 0L; var b0 = 0L; var suave = 0f; val tramos = ArrayList<Float>()
        while (sigue && SystemClock.elapsedRealtime() < fin) {
            Thread.sleep(200); val t = SystemClock.elapsedRealtime(); val b = cuenta()
            val x = (b - ba) * 8f / 1000f / (t - ta).coerceAtLeast(1); trazo.getOrPut(e) { ArrayList() } += x; ta = t; ba = b; suave = if (suave == 0f) x else suave * .7f + x * .3f
            if (tb > 0) tramos += x; if (tb == 0L && t - t0 > 2500) { tb = t; b0 = b }
            aviso(e, if (tb > 0 && t > tb + 1500) (b - b0) * 8f / 1000f / (t - tb) * .5f + suave * .5f else suave, (t - t0) / dura.toFloat())
        }
        vivo.set(false); val r = if (tramos.size >= 12) Medir.parejo(tramos) else if (tb == 0L || ta <= tb) suave else (ba - b0) * 8f / 1000f / (ta - tb)
        gasto.addAndGet(ba - inicio); h.forEach { it.join(1500) }; otro.join(1500); return r
    }

    private fun proveedor(s: Servidor): String {
        val o = JSONObject(Web.texto("${s.ip}${if ('?' in s.ip) '&' else '?'}isp=true", 5000)); return o.optString("processedString")
    }
}
