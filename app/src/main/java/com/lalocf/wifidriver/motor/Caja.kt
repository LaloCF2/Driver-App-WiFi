package com.lalocf.wifidriver.motor

import android.content.Context
import android.os.SystemClock
import com.lalocf.wifidriver.red.Medir
import com.lalocf.wifidriver.red.Resultado
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import kotlin.concurrent.thread

/**
 * La caja negra: cada minuto escribe cómo iba el internet y con qué. Si va mucho más rápido de lo que suele
 * dar esa red, guarda ese momento completo para poder compararlo después, avisa, y la app deja de reconectar
 * o cambiar cosas por su cuenta mientras dure.
 */
object Caja {
    /** Un minuto. [tope] y [media] en Mbps; [ping] en ms, -1 si no se midió; [encendido] segundos que lleva el módem, 0 si no lo dice. */
    class Minuto(val t: Long, val tope: Float, val media: Float, val sube: Float, val ping: Float, val senal: Int, val canal: Int, val ancho: Int, val enlace: Int, val calor: Int, val encendido: Long, val vuelo: Boolean, val red: String) {
        fun linea() = "$t,${"%.2f,%.2f,%.2f,%.0f".format(java.util.Locale.ROOT, tope, media, sube, ping)},$senal,$canal,$ancho,$enlace,$calor,$encendido,${if (vuelo) 1 else 0},${red.replace(',', ' ').replace('\n', ' ')}\n"
        companion object { fun de(s: String): Minuto? = s.split(',', limit = 13).takeIf { it.size == 13 }?.let { v -> runCatching { Minuto(v[0].toLong(), v[1].toFloat(), v[2].toFloat(), v[3].toFloat(), v[4].toFloat(), v[5].toInt(), v[6].toInt(), v[7].toInt(), v[8].toInt(), v[9].toInt(), v[10].toLong(), v[11] == "1", v[12]) }.getOrNull() } }
    }
    private const val DIAS = 14L; private const val GUARDA = 31L; private const val LARGO = 8            // segundos seguidos que cuentan como velocidad de verdad
    private lateinit var f: File
    fun iniciar(c: Context) { if (!::f.isInitialized) f = File(c.applicationContext.filesDir, "caja.csv") }
    /** Todo lo escrito. Fuera del hilo principal. */
    @Synchronized fun leer(red: String? = null): List<Minuto> = if (!f.exists()) emptyList() else f.useLines { l -> l.mapNotNull(Minuto::de).filter { red == null || it.red == red }.toList() }
    @Synchronized private fun escribir(m: Minuto) {
        if (f.length() > 4_600_000) { val desde = m.t - GUARDA * 86_400_000; val q = f.readLines().filter { (it.substringBefore(',').toLongOrNull() ?: 0) >= desde }.takeLast(44_640); f.writeText(q.joinToString("\n", postfix = "\n")) }
        f.appendText(m.linea())
    }
    @Synchronized fun borrar() { f.delete(); Mem.pon("momentos", null as String?); Mem.p.all.keys.filter { it.startsWith("topes_") }.forEach { Mem.pon(it, null as String?) }; topes = null }

    /** Cuánto lleva encendido el Wi-Fi del módem, en segundos. Sale de un reloj que manda en sus avisos. */
    fun encendido(): Long = Motor.informacion()["router_s"]?.toLongOrNull() ?: 0

    // ---- lo que suele dar esta red ----
    private var topes: ArrayList<Float>? = null; private var deRed = ""
    private fun topes(): ArrayList<Float> { val r = Motor.estado.red; if (topes == null || r != deRed) { deRed = r; topes = ArrayList(runCatching { JSONArray(Mem.s("topes_$r") ?: "[]").let { a -> (0 until a.length()).map { a.getDouble(it).toFloat() } } }.getOrDefault(emptyList())); prueba = -1f }; return topes!! }
    private var prueba = -1f
    /** Mbps que da en un buen momento común: nueve de cada diez ratos quedan por debajo. 0 si todavía no se sabe. */
    fun normal(): Float {
        if (com.lalocf.wifidriver.BuildConfig.DEBUG && dePrueba > 0) return dePrueba
        val v = topes().sorted()
        if (prueba < 0) prueba = Resultado.guardados().filter { it.red == "Adaptador · $deRed" && System.currentTimeMillis() - it.cuando < DIAS * 86_400_000 }.map { it.bajada }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
        return maxOf(if (v.size < 6) 0f else v[(v.size * 9 / 10).coerceAtMost(v.size - 1)], prueba)
    }
    /** Solo para las pruebas: hace como que ya aprendió. */
    var dePrueba = 0f
    /** Hubo una prueba de velocidad nueva. */
    fun olvidarPrueba() { prueba = -1f }

    // ---- cada segundo ----
    private val seg = FloatArray(LARGO); private var ns = 0; private var suma = 0f; private var topeRato = 0f; private var rato = 0L
    private var minuto = 0L; private var topeMin = 0f; private var bajaMin = 0f; private var subeMin = 0f; private var nMin = 0; @Volatile private var pingMin = -1f; @Volatile private var pidiendo = false
    private var seguidos = 0; private var ultimoRapido = 0L; private var midio = 0L; private var revisando = false
    @Volatile var volando = false; private set
    var desde = 0L; private set
    var topeVuelo = 0f; private set
    /** La persona quiere que nada cambie mientras vuela. */
    var conCandado get() = Mem.b("candado", true); set(v) = Mem.pon("candado", v)
    val candado get() = volando && conCandado
    /** Lo que está bajando, promediado en ocho segundos. */
    val ahora get() = if (ns < LARGO) 0f else (suma / LARGO).let { if (it < .005f) 0f else it }

    /** En el hilo principal, con el adaptador en línea. */
    fun segundo() {
        val e = Motor.estado; if (e.fase != Fase.EN_LINEA) return
        val t = SystemClock.elapsedRealtime(); val b = e.bajadaPs * 8 / 1e6f; val k = ns % LARGO
        if (ns >= LARGO) suma -= seg[k]; seg[k] = b; suma += b; ns = if (ns > 1_000_000) ns % LARGO + LARGO else ns + 1
        val m8 = ahora.coerceAtLeast(0f); topeMin = maxOf(topeMin, m8); bajaMin += b; subeMin += e.subidaPs * 8 / 1e6f; nMin++
        if (rato == 0L) rato = t
        if (!volando) { topeRato = maxOf(topeRato, m8); if (t - rato > 600_000) { if (topeRato > .5f) { val v = topes(); v += topeRato; while (v.size > 250) v.removeAt(0); Mem.pon("topes_$deRed", JSONArray().apply { v.forEach { put(it.toDouble()) } }.toString()) }; topeRato = 0f; rato = t } }
        val n = normal(); val rapido = n >= 1f && m8 > n * 1.5f && m8 > n + 2f
        // Las pruebas de velocidad empujan más que el uso normal: que salgan altas no quiere decir que el internet haya mejorado
        if (Tope.corriendo || Examen.corriendo) midio = t; val aprueba = midio > 0 && t - midio < 12_000
        if (!Afinador.corriendo) { seguidos = if (rapido && !aprueba) seguidos + 1 else 0; if (seguidos >= 5 && !volando) empieza(m8, n) }
        if (volando) { if (m8 > topeVuelo) topeVuelo = m8; if (m8 > n * 1.3f) ultimoRapido = t else if (t - ultimoRapido > 3_600_000) comprobar(n) }
        if (minuto == 0L) minuto = t
        if (t - minuto >= 60_000) {
            val m = Minuto(System.currentTimeMillis(), topeMin, bajaMin / nMin, subeMin / nMin, pingMin, e.senal, canalDe(e.frecuencia), e.ancho, e.mbps, Calor.grados, encendido(), volando, e.red)
            minuto = t; topeMin = 0f; bajaMin = 0f; subeMin = 0f; nMin = 0; pingMin = -1f
            thread(name = "caja") { runCatching { escribir(m) }; if (!Perfil.ligero && !pidiendo) { pidiendo = true; try { Medir.ping("1.1.1.1", 5, 200).mediana?.let { pingMin = it } } finally { pidiendo = false } } }
        }
    }
    private fun foto(mbps: Float, n: Float): JSONObject { val e = Motor.estado; val i = Motor.informacion(); return JSONObject().put("t", System.currentTimeMillis()).put("mbps", mbps.toDouble()).put("normal", n.toDouble()).put("red", e.red).put("enlace", e.mbps).put("gen", e.generacion).put("ancho", e.ancho).put("canal", canalDe(e.frecuencia)).put("senal", e.senal).put("calor", Calor.grados).put("encendido", encendido()).put("ocupado", i["ocupado"]?.toIntOrNull() ?: -1).put("equipos", i["equipos"]?.toIntOrNull() ?: -1).put("solo20", Ajustes.solo20).put("ajusteGen", Ajustes.generacion).put("potencia", Ajustes.recorte).put("mtu", Ajustes.mtu).put("dns", Ajustes.dns) }
    /** Lo mismo que se guarda en un vuelo, pero de este instante. */
    fun fotoDeAhora() = foto(topeRato.coerceAtLeast(ahora), normal())
    private fun empieza(mbps: Float, n: Float) {
        volando = true; desde = System.currentTimeMillis(); topeVuelo = mbps; ultimoRapido = SystemClock.elapsedRealtime()
        Mem.pon("momentos", JSONArray().apply { (listOf(foto(mbps, n)) + momentos()).take(40).forEach { put(it) } }.toString())
        Diario.anotar(Diario.VUELO, "Tu internet va volando: ${mbps.toInt()} Mbps, cuando lo normal son ${n.toInt()}. Guardé cómo estaba todo."); DriverService.actual?.avisarVuelo(mbps, n); Motor.avisar()
    }
    /** Una hora sin descargar nada fuerte: no se sabe si sigue rápido, así que se baja un archivo chico para ver. */
    private fun comprobar(n: Float) {
        if (revisando) return
        revisando = true; thread(name = "vuelo") { val r = Medir.bajadaCorta(4_000_000); Motor.enPrincipal { revisando = false; if (volando) { if (r != null && r > n * 1.3f) ultimoRapido = SystemClock.elapsedRealtime() else termina("volvió a lo normal") } } }
    }
    private fun termina(por: String) {
        volando = false; seguidos = 0; val min = ((System.currentTimeMillis() - desde) / 60_000).coerceAtLeast(1)
        val v = momentos(); v.firstOrNull()?.put("minutos", min)?.put("tope", topeVuelo.toDouble()); Mem.pon("momentos", JSONArray().apply { v.forEach { put(it) } }.toString())
        Diario.anotar(Diario.VUELO, "Dejó de volar después de $min min, hasta ${topeVuelo.toInt()} Mbps: $por."); Motor.avisar()
    }
    /** Se cortó o se apagó. */
    fun corte() { if (volando) termina("se cortó la conexión"); ns = 0; suma = 0f; seg.fill(0f); seguidos = 0; minuto = 0; rato = 0; topeRato = 0f; topeMin = 0f; bajaMin = 0f; subeMin = 0f; nMin = 0 }

    /** Los vuelos guardados, el más nuevo primero. */
    fun momentos(): List<JSONObject> = runCatching { JSONArray(Mem.s("momentos") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it) } } }.getOrDefault(emptyList())

    /** Lo mejor que dio cada hora del día, en promedio de los días medidos. Null donde no hubo descargas. */
    fun porHora(v: List<Minuto>): Array<Float?> {
        val z = java.time.ZoneId.systemDefault(); val g = HashMap<Pair<Long, Int>, Float>()
        v.forEach { m -> val d = java.time.Instant.ofEpochMilli(m.t).atZone(z); val k = d.toLocalDate().toEpochDay() to d.hour; g[k] = maxOf(g[k] ?: 0f, m.tope) }
        return Array(24) { h -> g.filter { it.key.second == h && it.value > .5f }.values.let { if (it.isEmpty()) null else it.average().toFloat() } }
    }
}

/**
 * Cuánto queda del paquete. Es un estimado con lo que pasa por el adaptador: lo que otros gasten del mismo
 * módem no se ve desde aquí, y por eso se puede corregir con lo que diga la compañía.
 */
object Paquete {
    /** Gigas del plan. 0 si no se ha puesto. */
    var gb: Float get() = Mem.n("planMb", 0) / 1024f; set(v) = Mem.pon("planMb", (v * 1024).toInt())
    /** Día en que empezó y cuántos días dura. */
    var empezo: Long get() = Mem.n("planInicio", 0).toLong(); set(v) = Mem.pon("planInicio", v.toInt())
    var dura: Int get() = Mem.n("planDias", 30); set(v) = Mem.pon("planDias", v.coerceIn(1, 366))
    /** Mbps que promete la compañía. */
    var promete: Float get() = Mem.n("planKbps", 0) / 1000f; set(v) = Mem.pon("planKbps", (v * 1000).toInt())
    val puesto get() = gb > 0
    fun inicio(): Long { val hoy = LocalDate.now().toEpochDay(); val i = empezo.takeIf { it in 1..hoy } ?: hoy; return i + (hoy - i) / dura * dura }
    fun fin() = inicio() + dura
    private fun contado() = Consumo.desde(inicio()).let { (it.first + it.second) / 1048576f }
    /** Lo que faltaba o sobraba en la cuenta la última vez que se corrigió, solo para este periodo. */
    private fun ajuste() = if (Mem.n("planAjusteDe", 0).toLong() == inicio()) Mem.n("planAjuste", 0).toFloat() else 0f
    fun corregir(quedanMb: Float) { Mem.pon("planAjusteDe", inicio().toInt()); Mem.pon("planAjuste", (gb * 1024 - quedanMb - contado()).toInt()); Mem.pon("planAviso", 0) }
    fun usados() = (contado() + ajuste()).coerceAtLeast(0f)
    fun quedan() = (gb * 1024 - usados()).coerceAtLeast(0f)
    fun dias() = (fin() - LocalDate.now().toEpochDay()).toInt().coerceAtLeast(1)
    /** Para cuántos días alcanza al paso que va. Null si apenas empezó. */
    fun alcanza(): Int? { val d = LocalDate.now().toEpochDay() - inicio(); val u = usados(); return if (d < 1 || u < 50) null else (quedan() / (u / (d + 1))).toInt() }
    /** Cada minuto: avisa una vez al 80 % y otra al acabarse. */
    fun revisar(avisar: (String, String, String?) -> Unit) {
        if (!puesto) return
        val p = usados() / (gb * 1024); val n = if (p >= 1f) 2 else if (p >= Avisos.paquete / 100f) 1 else 0; val clave = inicio().toInt(); if (Mem.n("planAvisoDe", 0) != clave) { Mem.pon("planAvisoDe", clave); Mem.pon("planAviso", 0) }
        if (n > Mem.n("planAviso", 0)) { Mem.pon("planAviso", n); avisar(if (n == 2) "Según mi cuenta, se acabó tu paquete" else "Llevas el ${Avisos.paquete} % de tu paquete", if (n == 2) "Se renueva en ${dias()} días" else "Quedan ${"%.1f".format(quedan() / 1024)} GB para ${dias()} días", "Tu paquete") }
    }
}

/** Cada red con su perfil: al conectarse se pone solo. */
object PerfilRed {
    private fun todo() = runCatching { JSONObject(Mem.s("perfilRed") ?: "{}") }.getOrDefault(JSONObject())
    /** -1 si esa red no cambia nada. */
    fun de(red: String) = todo().optInt(red, -1)
    fun poner(red: String, p: Int) = Mem.pon("perfilRed", todo().apply { if (p < 0) remove(red) else put(red, p) }.toString())
    fun alConectar() { val p = de(Motor.estado.red); if (p in Perfil.nombres.indices && p != Perfil.actual) { Perfil.actual = p; Diario.anotar(Diario.AVISO, "Entraste a ${Motor.estado.red}: puse el perfil ${Perfil.nombres[p]}.") } }
}
