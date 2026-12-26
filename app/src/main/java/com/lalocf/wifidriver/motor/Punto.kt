package com.lalocf.wifidriver.motor

import com.lalocf.wifidriver.red.Descarga
import com.lalocf.wifidriver.red.Descargas
import com.lalocf.wifidriver.red.Medir
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Una red con repetidor sale con el mismo nombre desde dos aparatos. El que llega más fuerte no siempre es el más
 * rápido: el repetidor usa la misma antena para hablar con los dos lados y entrega como la mitad. Aquí se miden y gana el que dé más.
 */
object Punto {
    class Medida(val bssid: String, val mbps: Float, val senal: Int)
    class Prueba(val cuando: Long, val puntos: List<Medida>) { val mejor get() = puntos.maxByOrNull { it.mbps } }
    var activo get() = Mem.b("punto", true); set(v) { Mem.pon("punto", v); Ajustes.aplicar() }
    @Volatile var corriendo = false; private set
    private var desde = 0L; private var red = ""

    fun prueba(ssid: String): Prueba? = runCatching { Mem.s("punto_$ssid")?.let { s -> JSONObject(s).let { o -> Prueba(o.getLong("t"), o.getJSONArray("p").let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Medida(it.getString("b"), it.getDouble("m").toFloat(), it.getInt("s")) } } }) } } }.getOrNull()
    private fun guardar(ssid: String, v: List<Medida>) = Mem.pon("punto_$ssid", JSONObject().put("t", System.currentTimeMillis()).put("p", JSONArray().apply { v.forEach { put(JSONObject().put("b", it.bssid).put("m", it.mbps.toDouble()).put("s", it.senal)) } }).toString())
    @Volatile private var probando: String? = null
    /** El que se le pide al chip. Si no se ve, el chip usa cualquiera de esa red. */
    fun elegido(): String? = probando ?: if (activo) prueba(red.ifEmpty { Motor.estado.red })?.takeIf { it.puntos.size > 1 }?.mejor?.bssid else null
    fun alConectar(ssid: String) { if (corriendo) return; red = ssid; desde = System.currentTimeMillis(); Ajustes.aplicar() }
    /** Los de esa red. Si la tuya lleva contraseña, una copia abierta con el mismo nombre no cuenta: puede ser una trampa. */
    fun puntos(ssid: String): List<Red> { val v = Motor.estado.antenas.filter { it.nombre == ssid }; val conClave = v.any { it.seguridad != Seguridad.ABIERTA }; return deVerdad(v.filter { it.senal > -80 && it.compatible && (!conClave || it.seguridad != Seguridad.ABIERTA) }) }
    private fun deVerdad(v: List<Red>) = v.distinctBy { it.bssid }.sortedByDescending { it.senal }.take(3)

    /** Cada minuto, con internet y en el hilo principal. */
    fun revisar() {
        val e = Motor.estado; val t = System.currentTimeMillis()
        if (!activo || corriendo || Ajustes.fijo != null || Caja.candado || Afinador.corriendo || Juego.jugando != null || e.fase != Fase.EN_LINEA || t - desde < 50_000 || e.bajadaPs + e.subidaPs > 60_000 || Descargas.lista.any { it.estado == Descarga.Estado.BAJANDO }) return
        val v = puntos(e.red); if (v.size < 2) return
        val p = prueba(e.red); if (p != null && t - p.cuando < 7 * 86_400_000L && v.all { x -> p.puntos.any { it.bssid == x.bssid } }) return
        medir()
    }
    /** Mide cada punto de la red. Tarda unos segundos por punto y se queda en el mejor. */
    fun medir(fin: () -> Unit = {}) {
        val ssid = Motor.estado.red; val v = puntos(ssid); if (corriendo || v.size < 2) { fin(); return }
        corriendo = true; thread(name = "puntos") {
            try {
                val aqui = Motor.informacion()["bssid"]; val r = ArrayList<Medida>()
                for (x in v.sortedByDescending { it.bssid == aqui }) {
                    if (Motor.informacion()["bssid"] != x.bssid && !entrar(x.bssid)) continue
                    val a = Medir.bajadaCorta(8_000_000) ?: continue; val b = Medir.bajadaCorta(8_000_000) ?: a; r += Medida(x.bssid, maxOf(a, b), x.senal); Motor.anotar("punto ${x.bssid}: ${maxOf(a, b)} Mbps")
                }
                if (r.size < 2) return@thread
                // Para cambiar tiene que ganar claro: entre dos parejos se queda el de mejor señal
                val s = r.sortedByDescending { it.mbps }; val gana = if (s[0].mbps > s[1].mbps * 1.1f) s[0] else s.take(2).maxBy { it.senal }
                guardar(ssid, r.map { if (it === gana) Medida(it.bssid, maxOf(it.mbps, s[0].mbps), it.senal) else it })
                Diario.anotar(Diario.ARREGLO, "Tu red $ssid sale de ${r.size} aparatos. Medí los dos y me quedé en el que dio ${"%.0f".format(gana.mbps)} Mbps; el otro dio ${"%.0f".format(r.first { it !== gana }.mbps)}.".replace("los dos", if (r.size == 2) "los dos" else "todos"))
                if (Motor.informacion()["bssid"] != gana.bssid) entrar(gana.bssid)
            } finally { probando = null; corriendo = false; desde = System.currentTimeMillis(); Motor.enPrincipal { Ajustes.aplicar(); Motor.avisar(); fin() } }
        }
    }
    private fun entrar(b: String): Boolean {
        probando = b; Ajustes.aplicar(); Motor.reentrar(); Thread.sleep(1200)
        repeat(100) { if (Motor.estado.fase == Fase.EN_LINEA && Motor.estado.internet?.startsWith("Internet") == true && Motor.informacion()["bssid"] == b) { Thread.sleep(800); return true }; Thread.sleep(200) }
        return false
    }
}
