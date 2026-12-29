package com.lalocf.wifidriver.motor

import android.content.Context
import com.lalocf.wifidriver.red.Descarga
import com.lalocf.wifidriver.red.Descargas
import com.lalocf.wifidriver.red.Medir
import com.lalocf.wifidriver.ui.mbps
import com.lalocf.wifidriver.ui.mseg
import com.lalocf.wifidriver.ui.tamano
import com.lalocf.wifidriver.ui.tiempo
import kotlin.concurrent.thread

/**
 * Graba el internet segundo por segundo, de donde empezó a donde terminó, y lo deja en un archivo. A mano desde el
 * tablero, o sola: cuando una app se pone a descargar fuerte, y entonces el archivo lleva el nombre de esa app.
 */
object Grabacion {
    private const val MAXIMO = 1800; private const val ANTES = 15; private const val FUERTE = 200_000L; private const val QUIETO = 25_000L; private const val CALLADO = 25; private const val MINIMO = 10_000_000L
    private val COLUMNAS = listOf("bajada_mbps", "subida_mbps", "ping_ms", "senal_dbm", "enlace_mbps")
    internal class Instante(val t: Long, val v: FloatArray, val g: List<Gasto>, val bajo: Long, val subio: Long)
    class Sesion internal constructor(val id: Long, val desde: Long, val manual: Boolean, var nombre: String?, internal val uid: Int) {
        internal val v = List(5) { ArrayList<Float>() }; internal var cada = 1; internal val junta = ArrayList<FloatArray>(); internal val base = HashMap<Int, LongArray>(); internal var apps: Map<Int, LongArray> = emptyMap()
        /** Lo que la persona marcó mientras se grababa. */
        val marcas = ArrayList<Pair<Long, String>>()
        var bajo = 0L; internal set; var subio = 0L; internal set; var tope = 0f; internal set; internal var quieto = 0; internal var ultimo = desde; internal var red = ""; internal var cortes = 0
        /** Mientras se escoge el nombre: lo que llega se aparta, y solo entra si se decide seguir. */
        internal var quieta = false; internal val espera = ArrayList<Instante>()
        val segundos get() = (ultimo - desde) / 1000
    }
    @Volatile var sesion: Sesion? = null; private set
    var sola get() = Mem.b("grabaSola", true); set(v) = Mem.pon("grabaSola", v)
    /** El último ping que midió el tablero o esta grabación. */
    @Volatile var ping = Float.NaN
    private lateinit var app: Context; private val previo = ArrayDeque<Instante>(); private var seguidos = 0; private var quien = -1
    fun iniciar(c: Context) { if (!::app.isInitialized) app = c.applicationContext }

    // ---- a mano ----
    fun empezar(nombre: String? = null) { if (sesion?.manual == true) return; sesion?.let { terminar(null) }; abrir(true, -1, System.currentTimeMillis()).also { it.nombre = nombre?.takeIf { n -> n.isNotBlank() } } }
    private fun abrir(manual: Boolean, uid: Int, desde: Long): Sesion { val s = Sesion(Archivos.nuevoId(), desde, manual, null, uid); s.red = Donde.nombre(); sesion = s; Motor.anotar("grabación: empieza ${if (manual) "a mano" else "sola, ${nombreDe(uid)}"}"); medirPing(s); Motor.avisar(); return s }
    /** La que más ha bajado desde que empezó; para el nombre. */
    fun quienBaja(s: Sesion? = sesion): String? = s?.apps?.entries?.filter { it.key >= 10_000 }?.maxByOrNull { it.value[0] + it.value[1] }?.takeIf { it.value[0] + it.value[1] > 500_000 }?.let { nombreDe(it.key) }
    /** Si lo que baja es nuestro propio descargador, el nombre del archivo dice más que el de la app. */
    private fun nombreDe(uid: Int): String = if (uid == android.os.Process.myUid()) Descargas.lista.firstOrNull { it.estado == Descarga.Estado.BAJANDO }?.nombre?.takeIf { it.isNotEmpty() } ?: "WiFi Driver" else Apps.de(app, uid).nombre
    private fun medirPing(s: Sesion) = thread(name = "pingGraba") { while (sesion === s) { val p = runCatching { Medir.ping("1.1.1.1", 3, 120) { sesion === s }.mediana }.getOrNull(); ping = p ?: Float.NaN; var k = 0; while (sesion === s && k++ < 20) Thread.sleep(200) } }

    // ---- cada segundo, en el hilo principal ----
    /** [conApps]: con el adaptador se sabe de quién es cada byte; con el internet del teléfono Android no lo dice. */
    fun segundo(bajaPs: Long, subePs: Long, conApps: Boolean) {
        if (!::app.isInitialized) return
        val e = Motor.estado; val t = System.currentTimeMillis(); val g = if (conApps) Motor.gastos() else emptyList()
        val x = Instante(t, floatArrayOf(bajaPs * 8 / 1e6f, subePs * 8 / 1e6f, ping, if (e.senal < 0 && conApps) e.senal.toFloat() else Float.NaN, if (e.mbps > 0 && conApps) e.mbps.toFloat() else Float.NaN), g, bajaPs, subePs)
        previo.addLast(x); while (previo.size > ANTES) previo.removeFirst()
        val s = sesion; if (s?.quieta == true) { if (s.espera.size < 3600) s.espera += x } else if (s != null) { mete(s, x); if (!s.manual) vigila(s, g) } else if (sola && conApps && !Afinador.corriendo) busca(g)
        sesion?.let { if (!it.quieta && it.segundos > 0 && it.segundos % 60 == 0L) archivar(it, true) }
    }
    private fun busca(g: List<Gasto>) {
        val yo = android.os.Process.myUid(); val propia = Descargas.lista.any { it.estado == Descarga.Estado.BAJANDO }
        val m = g.filter { it.uid >= 10_000 && (it.uid != yo || propia) }.maxByOrNull { it.porSegundo }; if (m == null || m.porSegundo < FUERTE) { seguidos = 0; quien = -1; return }
        if (m.uid != quien) { quien = m.uid; seguidos = 0 }
        if (++seguidos < 6) return
        // Se regresa a unos segundos antes, para que el archivo tenga el arranque completo
        seguidos = 0; val t = System.currentTimeMillis(); val v = previo.filter { t - it.t < 20_000 }.let { p -> p.dropWhile { it.bajo < QUIETO && it.subio < QUIETO }.ifEmpty { p } }; val s = abrir(false, m.uid, v.first().t); s.nombre = nombreDe(m.uid); v.forEach { mete(s, it) }
    }
    private fun vigila(s: Sesion, g: List<Gasto>) { val b = g.firstOrNull { it.uid == s.uid }?.porSegundo ?: 0; s.quieto = if (b < QUIETO) s.quieto + 1 else 0; if (s.quieto >= CALLADO) terminar(null) }
    private fun mete(s: Sesion, x: Instante) {
        // Si el adaptador se cayó un rato, ese hueco también cuenta
        val falta = ((x.t - s.ultimo) / 1000 - 1).coerceIn(0, 3600); if (falta > 3 && s.v[0].isNotEmpty()) { s.cortes++; repeat(falta.toInt()) { punto(s, FloatArray(5) { Float.NaN }) } }
        s.ultimo = x.t; s.bajo += x.bajo; s.subio += x.subio; if (x.v[0] > s.tope) s.tope = x.v[0]; punto(s, x.v)
        if (x.g.isNotEmpty()) { // Al reiniciarse el adaptador, las cuentas de cada app vuelven a cero: lo que ya llevaba se conserva
            val m = HashMap(s.apps); x.g.forEach { g -> val b = s.base.getOrPut(g.uid) { longArrayOf(g.bajada, g.subida) }; val ya = m[g.uid] ?: longArrayOf(0, 0); val db = if (g.bajada >= b[0]) g.bajada - b[0] else g.bajada; val ds = if (g.subida >= b[1]) g.subida - b[1] else g.subida; b[0] = g.bajada; b[1] = g.subida; if (db + ds > 0) m[g.uid] = longArrayOf(ya[0] + db, ya[1] + ds) }; s.apps = m }
    }
    /** Una grabación larga no crece sin fin: al llenarse, cada dos puntos se vuelven uno. */
    private fun punto(s: Sesion, p: FloatArray) {
        s.junta += p; if (s.junta.size < s.cada) return
        for (k in 0..4) s.v[k] += medio(s.junta.map { it[k] }); s.junta.clear()
        if (s.v[0].size >= MAXIMO) { s.v.forEach { c -> val m = c.chunked(2).map(::medio); c.clear(); c.addAll(m) }; s.cada *= 2 }
    }
    private fun medio(v: List<Float>): Float { val b = v.filter { !it.isNaN() }; return if (b.isEmpty()) Float.NaN else b.average().toFloat() }

    // ---- terminar ----
    /** [nombre]: como le puso la persona. Null: el de la app que más bajó. En el hilo principal. */
    fun terminar(nombre: String?): Long? {
        val s = sesion ?: return null; sesion = null; seguidos = 0; quien = -1; if (nombre != null) s.nombre = nombre
        if (!s.manual) { // lo callado del final no es parte de la descarga
            val quita = s.quieto / s.cada; s.v.forEach { c -> repeat(minOf(quita, c.size - 1)) { c.removeAt(c.size - 1) } }; s.ultimo -= s.quieto * 1000L
            val suyo = s.apps[s.uid]?.let { it[0] + it[1] } ?: 0; if (suyo < MINIMO) { Archivos.borrar(listOf(s.id)); Motor.anotar("grabación: no se guarda, fueron ${tamano(suyo)}"); Motor.avisar(); return null }
        }
        archivar(s, false); Motor.anotar("grabación: termina «${s.nombre ?: quienBaja(s)}», ${s.segundos} s, ${tamano(s.bajo)}"); if (!s.manual) Diario.anotar(Diario.AVISO, "Grabé una descarga de ${s.nombre}: ${tamano(s.apps[s.uid]?.get(0) ?: s.bajo)} en ${tiempo(s.segundos)}."); Motor.avisar(); return s.id
    }
    /** La grabación termina donde se tocó «Terminar», no donde se acabó de escribir el nombre. */
    fun detener(s: Sesion) { s.quieta = true }
    fun seguir(s: Sesion) { if (sesion !== s || !s.quieta) return; s.quieta = false; s.espera.forEach { mete(s, it) }; s.espera.clear() }
    /** Señala un momento. La hora es la del toque, aunque el nombre se escriba después. */
    fun marcar(t: Long, que: String) { sesion?.marcas?.add(t to que.take(40)) }
    fun tirar() { val s = sesion ?: return; sesion = null; Archivos.borrar(listOf(s.id)); Motor.avisar() }
    private fun justo(s: Long) = if (s in 60..3599) "${s / 60} min" + (if (s % 60 > 0) " ${s % 60} s" else "") else tiempo(s)
    private fun archivar(s: Sesion, sigue: Boolean) {
        val baja = s.v[0].filter { !it.isNaN() }; if (baja.isEmpty()) return
        val activa = baja.filter { it > maxOf(.1f, s.tope * .05f) }.sorted(); val p = s.v[2].filter { !it.isNaN() && it > 0 }.sorted(); val sen = s.v[3].filter { !it.isNaN() }.sorted(); val i = Motor.informacion(); val e = Motor.estado; val apps = s.apps.entries.filter { it.key >= 0 && it.value[0] + it.value[1] > 100_000 }.sortedByDescending { it.value[0] + it.value[1] }
        val d = ArrayList<Pair<String, String>>(); d += "Duró" to justo(s.segundos); d += "Bajó" to tamano(s.bajo); d += "Subió" to tamano(s.subio); val suyo = if (s.manual) s.bajo else s.apps[s.uid]?.get(0) ?: s.bajo; val medio = if (s.segundos > 0) suyo * 8 / 1e6f / s.segundos else 0f; if (medio >= .1f) d += "Promedio" to "${mbps(medio)} Mbps"
        if (activa.isNotEmpty()) { d += "Velocidad de en medio" to "${mbps(activa[activa.size / 2])} Mbps"; d += "Lo más rápido" to "${mbps(s.tope)} Mbps"; d += "Lo más lento bajando" to "${mbps(activa[activa.size / 10])} Mbps" }
        if (Caja.normal() > 0) d += "Lo normal de esta red" to "${mbps(Caja.normal())} Mbps"
        if (p.isNotEmpty()) { d += "Ping" to mseg(p[p.size / 2]); d += "El peor ping" to mseg(p.last()) }
        if (sen.isNotEmpty()) d += "Señal" to "${sen[sen.size / 2].toInt()} dBm, de ${sen.first().toInt()} a ${sen.last().toInt()}"
        if (e.fase == Fase.EN_LINEA) { d += "Enlace" to e.enlace.ifEmpty { "sin dato" }; d += "Canal" to "${canalDe(e.frecuencia)}" + (i["ocupado"]?.toIntOrNull()?.takeIf { it >= 0 }?.let { ", ocupado al $it %" } ?: ""); if (Calor.grados > 0) d += "Temperatura del adaptador" to "${Calor.grados} °C"; if (Caja.encendido() > 0) d += "Módem encendido" to Detective.largo(Caja.encendido()) }
        if (s.cortes > 0) d += "Veces que se cortó" to "${s.cortes}"
        apps.take(8).forEach { (u, x) -> d += "Usó ${nombreDe(u)}" to "↓ ${tamano(x[0])}  ↑ ${tamano(x[1])}" }
        (if (s.manual) apps.firstOrNull()?.key else s.uid)?.let { u -> Motor.destinos(u).sortedByDescending { it.bajada }.filter { it.bajada > 1_000_000 }.take(4).forEach { d += "Bajó de ${it.sitio}" to tamano(it.bajada) } }
        val quien = quienBaja(s); val nombre = s.nombre ?: quien ?: "Grabación"
        Archivos.guardar(Archivos.GRABACION, nombre, "${tamano(suyo)} en ${justo(s.segundos)}" + (if (medio >= .1f) ", a ${mbps(medio)} Mbps" else "") + (if (sigue) ". Se seguía grabando." else ""), d, s.desde, s.ultimo, s.red, Curva(s.cada.toFloat(), COLUMNAS, s.v.map { it.toFloatArray() }), !s.manual, s.id, s.marcas.toList())
    }
    /** El servicio se apaga. Si el adaptador solo se reinicia, la grabación sigue y anota el hueco. */
    fun cerrar() { if (sesion != null) terminar(null) }
}
