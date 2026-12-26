package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Un recorrido guardado: de qué red es, en qué casa y qué se midió en cada piso. */
class Mapa(val id: Long, var red: String, var nombre: String, var lat: Double, var lon: Double, val marcas: List<Marca>, val pruebas: List<Prueba>) {
    class Prueba(val n: String, val x: Float, val y: Float, val piso: Int, val mbps: Float, val ping: Float)
    val pisos get() = marcas.map { it.piso }.distinct().sorted()
    /** La señal de en medio y la de los peores rincones. */
    val media get() = marcas.map { it.dbm }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
    val peor get() = marcas.map { it.dbm }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 10] }
    fun texto(): String = JSONObject().put("i", id).put("r", red).put("s", nombre).put("la", lat).put("lo", lon).put("v", JSONArray().apply { marcas.take(4000).forEach { put(JSONArray().put((it.x * 100).toInt()).put((it.y * 100).toInt()).put(it.dbm.toInt()).put(it.piso)) } })
        .put("p", JSONArray().apply { pruebas.forEach { put(JSONObject().put("n", it.n).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("f", it.piso).put("m", it.mbps.toDouble()).put("g", it.ping.toDouble())) } }).toString()
    companion object {
        fun leer(o: JSONObject) = Mapa(o.getLong("i"), o.getString("r"), o.optString("s"), o.optDouble("la", 0.0), o.optDouble("lo", 0.0), o.getJSONArray("v").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { m -> Marca(m.getInt(0) / 100f, m.getInt(1) / 100f, m.getInt(2).toFloat(), m.optInt(3)) } } },
            o.getJSONArray("p").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { q -> Prueba(q.getString("n"), q.getDouble("x").toFloat(), q.getDouble("y").toFloat(), q.optInt("f"), q.getDouble("m").toFloat(), q.getDouble("g").toFloat()) } } })
        fun nombrePiso(k: Int) = when { k == 0 -> "Planta baja"; k > 0 -> "Piso $k"; else -> "Sótano" + if (k < -1) " ${-k}" else "" }
    }
}
/** Todos los mapas, cada uno en su archivo. Cada módem lleva los suyos. */
object Mapas {
    const val TOPE = 24
    private fun dir(c: Context) = File(c.filesDir, "mapas").apply { mkdirs() }
    fun todos(c: Context): List<Mapa> {
        // Los de la versión 0.9.0 vivían en los ajustes
        Mem.s("mapas3d")?.let { v -> runCatching { JSONArray(v).let { a -> for (i in 0 until a.length()) guardar(c, Mapa.leer(a.getJSONObject(i))) } }; Mem.pon("mapas3d", null) }
        return dir(c).listFiles().orEmpty().mapNotNull { f -> runCatching { Mapa.leer(JSONObject(f.readText())) }.getOrNull() }.sortedByDescending { it.id }
    }
    fun guardar(c: Context, m: Mapa) { val t = File(dir(c), "${m.id}.tmp"); t.writeText(m.texto()); t.renameTo(File(dir(c), "${m.id}.json")); dir(c).listFiles().orEmpty().filter { it.name.endsWith(".json") }.sortedByDescending { it.name }.drop(TOPE).forEach { it.delete() } }
    fun borrar(c: Context, id: Long) { File(dir(c), "$id.json").delete() }
}

/** Caminas por la casa y se arma el mapa: el giroscopio dice hacia dónde vas, el acelerómetro cuenta los pasos y el barómetro nota las escaleras. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class MapaCasaPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "¿Dónde pongo el módem?", casa::cerrar, ancha = true) {
    private val escena = EscenaMapa(); private val vista = Vista3D(c, escena) { nota.text = "Este dispositivo no pudo mostrar el 3D." }; private val nombres = Rotulos(c); private val marco = FrameLayout(c); private val nota = c.texto("", 16f, Color.TEXTO).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f); minLines = 2 }; private val sub = c.texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }; private val boton: TextView; private val datos = c.columna(); private val pisosVista = c.fila { gravity = Gravity.CENTER }
    private val aire = Aire(c); private val pisos = Pisos(); private val rumbo: Rumbo = Rumbo(c, { gira() }, { paso() }, { presion(it) }); private var base = 0f; private fun gira() { escena.rumbo = giro(); escena.acostado = rumbo.acostado }; private fun giro(): Float = Ubica.giro(rumbo.rumbo - base)
    private val marcas = CopyOnWriteArrayList<Marca>(); private val camino = CopyOnWriteArrayList<FloatArray>(); private val pruebas = ArrayList<Mapa.Prueba>(); private var x = 0f; private var y = 0f; private var caminando = false; private var pasos = 0; private var est: Ubica.Estimado? = null; private var enPiso = 0; private var mejor: Ubica.Lugar? = null; private var cual = 0L; private var red = ""; private var alias = ""; private var lat = 0.0; private var lon = 0.0; private var viva = false; private var cuenta = false; private var viejo = false
    init {
        cabeza.addView(c.icono(R.drawable.ic_puntos, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Opciones del mapa"; tocable(0, 24) { opciones() } }, medidas(dp(48), dp(48), der = dp(8)))
        marco.addView(vista, FrameLayout.LayoutParams(TODO, TODO)); marco.addView(nombres, FrameLayout.LayoutParams(TODO, TODO)); vista.alRotular = { nombres.puntos = it; nombres.postInvalidateOnAnimation() }; marco.contentDescription = "Mapa de tu casa en 3D pintado según la señal"
        cuerpo.addView(marco, medidas(TODO, dp(440))); cuerpo.addView(pisosVista, medidas(TODO, JUSTO)); cuerpo.addView(nota, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4)))
        boton = c.boton("Empezar a caminar", true) { if (caminando) alto() else { if (viejo && aire.senal() != 0) { limpiar(); cual = 0L }; empieza() } }; cuerpo.addView(boton, medidas(TODO, dp(54), arriba = dp(14))); cuerpo.addView(c.fila { addView(c.boton("Probar aquí") { probar() }, medidas(0, dp(50), 1f, der = dp(5))); addView(c.boton("Mis mapas") { lista() }, medidas(0, dp(50), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(8)))
        cuerpo.addView(datos, medidas(TODO, JUSTO, arriba = dp(14)))
        seccion("Cómo se usa"); parrafo("1. Ponte en un cuarto con el teléfono al frente, como si leyeras, y toca «Empezar a caminar».\n2. Recorre toda la casa despacio, también las orillas. El piso se va pintando: verde llega bien, rojo llega mal.\n3. Si subes una escalera, " + (if (rumbo.conBarometro) "lo noto solo y empiezo a pintar el otro piso." else "toca «Subí un piso» en los tres puntitos.") + "\n4. Te digo dónde parece estar el módem y dónde convendría ponerlo.\n5. Si es portátil, llévalo a ese lugar y a otros, y en cada uno toca «Probar aquí»: así se ve dónde agarra más internet de la compañía.")
        parrafo("Cada módem guarda sus propios mapas. Al conectarte a otro empieza uno nuevo, y al regresar vuelve el suyo. Adentro de la casa el GPS falla por varios metros, así que el mapa se arma con tus pasos: es un cálculo, no una medida exacta.", 12).textSize = 14f
    }
    private fun largo() = floatArrayOf(.52f, .64f, .76f)[Mem.n("paso", 1).coerceIn(0, 2)]
    override fun alMostrar() { viva = true; escena.seguir = Mem.b("mapaSigue", true); val r = aire.red() ?: ""; if (r != red || cual == 0L && marcas.isEmpty()) { limpiar(); red = r; cual = 0L; cargar() }; escena.modelo = Modelo.de(red); escena.gusto = Modelo.gusto(red); if (!rumbo.hay) nota.text = "Este dispositivo no tiene los sensores para saber hacia dónde caminas. Usa «Mapa de señal», donde marcas los cuartos con el dedo."; rumbo.empezar(); aire.empezar(); lee(); pintar() }
    override fun alOcultar() { viva = false; if (caminando) alto(); rumbo.parar(); aire.parar(); keepScreenOn = false }
    /** Cuatro lecturas por segundo, cada una en el lugar donde se está. */
    private fun lee() { if (!viva) return; val d = aire.senal(); if (caminando && d < 0 && marcas.size < 9000) marcas += Marca(x, y, d.toFloat(), pisos.piso); val s = if (d == 0) "Sin señal que medir. Conecta el adaptador o el Wi-Fi" else "$d dBm en ${red.ifEmpty { "tu red" }}" + (if (pasos > 0) " · $pasos pasos" else "") + if (rumbo.campo > 110) " · hay metal junto" else ""
        if (sub.text.toString() != s && (caminando || !rumbo.falso || sub.text.isEmpty())) sub.text = s
        sub.setTextColor(if (d == 0) Color.AMBAR else colorSenal(d)); if (caminando && !cuenta) { cuenta = true; postDelayed({ cuenta = false; piensa() }, 1500) }; postDelayed({ lee() }, 250) }
    private fun paso() { post { if (!caminando) return@post; val g = giro(); x += sin(g) * largo(); y += cos(g) * largo(); pasos++; camino += floatArrayOf(x, y); escena.yoX = x; escena.yoY = y } }
    private fun presion(p: Float) { if (caminando && pisos.mide(p, android.os.SystemClock.elapsedRealtime())) otroPiso() }
    private fun otroPiso() { escena.piso = pisos.piso; camino.clear(); vibrarSuave(context); Motor.anotar("mapa: ${Mapa.nombrePiso(pisos.piso)}"); Toast.makeText(context, Mapa.nombrePiso(pisos.piso), Toast.LENGTH_SHORT).show(); piensa() }
    private fun empieza() { if (aire.senal() == 0) { Toast.makeText(context, "Conecta el adaptador o el Wi-Fi para poder medir", Toast.LENGTH_SHORT).show(); return }; if (marcas.isEmpty()) { base = rumbo.rumbo; x = 0f; y = 0f; pisos.reiniciar(); escena.piso = 0; if (cual == 0L) { cual = System.currentTimeMillis(); ubicar() } } else pisos.reiniciar(pisos.piso); caminando = true; Falso.anda = true; keepScreenOn = true; boton.text = "Terminar"; nota.text = "Camina despacio por toda la casa. No apuntes el teléfono a otro lado al caminar." }
    private fun alto() { caminando = false; keepScreenOn = false; boton.text = "Seguir caminando"; piensa(); guardar() }
    private fun limpiar() { caminando = false; keepScreenOn = false; marcas.clear(); camino.clear(); pruebas.clear(); est = null; mejor = null; x = 0f; y = 0f; pasos = 0; pisos.reiniciar(); escena.piso = 0; escena.yoX = 0f; escena.yoY = 0f; alias = ""; viejo = false; boton.text = "Empezar a caminar" }
    /** Las cuentas van aparte para no trabar el dibujo. El módem se busca en el piso donde llega con más fuerza. */
    private fun piensa() { val v = marcas.toList(); thread {
        val f = v.groupBy { it.piso }.maxByOrNull { (_, l) -> l.map { it.dbm }.sorted().let { s -> s.takeLast((s.size / 8).coerceAtLeast(1)).average() } }?.key ?: 0; val l = v.filter { it.piso == f }; val e = Ubica.modem(l); val m = if (e?.seguro == true) Ubica.mejorLugar(l, e) else null; post { est = e; enPiso = f; mejor = m; pintar() } } }
    private fun pintar() {
        val todo = Ubica.cuadros(marcas.toList(), .8f); val c = ArrayList<Clavo>(); val e = est; val hay = todo.map { it.piso }.distinct().sorted()
        if (todo.isNotEmpty()) { val an = maxOf(todo.maxOf { it.x } - todo.minOf { it.x }, todo.maxOf { it.y } - todo.minOf { it.y }); val lado = maxOf(.8f, an / 17); val l = ArrayList<Loseta>()
            for (f in hay.sortedBy { kotlin.math.abs(it - escena.piso) }) { val v = todo.filter { it.piso == f }; val x0 = Math.floor((v.minOf { it.x } / lado).toDouble()).toInt() - 1; val x1 = Math.ceil((v.maxOf { it.x } / lado).toDouble()).toInt() + 1; val y0 = Math.floor((v.minOf { it.y } / lado).toDouble()).toInt() - 1; val y1 = Math.ceil((v.maxOf { it.y } / lado).toDouble()).toInt() + 1
                for (i in x0..x1) for (j in y0..y1) { val d = Ubica.en(v, i * lado, j * lado, maxOf(1.2f, lado * 1.1f)); if (!d.isNaN() && l.size < 560) l += Loseta(i * lado, j * lado, lado, d, f) } }
            if (e?.seguro == true) c += Clavo("modem", "Tu módem", e.x, e.y, Clavo.Clase.MODEM, enPiso); mejor?.takeIf { it.gana > 2.5f }?.let { c += Clavo("mejor", "Ponlo aquí", it.x, it.y, Clavo.Clase.MEJOR, enPiso) }; pruebas.forEachIndexed { i, p -> c += Clavo("p$i", "${p.n} ${mbps(p.mbps)}", p.x, p.y, Clavo.Clase.LUGAR, p.piso) }; escena.poner(l, c, camino.toList()) } else escena.poner(emptyList(), emptyList(), emptyList())
        pisosVista.vaciar(); if (hay.size > 1) hay.forEach { f -> pisosVista.addView(context.texto(Mapa.nombrePiso(f), 14f, if (f == escena.piso) Color.VERDE_TINTA else Color.TEXTO, true).apply { gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); tocable(if (f == escena.piso) Color.VERDE else Color.PIEZA, 18) { if (!caminando) { escena.piso = f; pintar() } } }, medidas(JUSTO, dp(38), izq = dp(4), der = dp(4))) }
        val m = mejor; if (rumbo.hay) nota.text = when { marcas.isEmpty() -> if (red.isEmpty()) "Conéctate a tu módem para empezar su mapa." else "«$red» todavía no tiene mapa."; e == null -> "Sigue caminando, todavía es muy poco para saber."; !e.seguro -> "Ya se ve tu casa. Para saber dónde está el módem falta recorrer más, sobre todo donde la señal cambia."; m != null && m.gana > 2.5f -> "Si lo pones donde está la flecha verde, la zona más débil sube como ${m.gana.toInt()} dB. ${haciaDonde(m.x, m.y)}"; else -> "Tu módem ya está en buen lugar: moverlo casi no cambia nada." }
        datos.vaciar(); if (pruebas.isEmpty()) return; val g = pruebas.maxBy { it.mbps }
        datos.addView(context.tarjeta { addView(context.renglon("Pruebas de velocidad", "")); pruebas.sortedByDescending { it.mbps }.forEach { p -> addView(context.renglon(p.n, "${mbps(p.mbps)} Mbps, ${mseg(p.ping.takeIf { it > 0 })}", if (p === g) Color.VERDE else Color.TEXTO)) }; if (pruebas.size > 1) addView(context.texto("Con el módem en ${g.n} dio más.", 14f, Color.SUAVE).apply { setPadding(dp(18), dp(2), dp(18), dp(10)) }) })
    }
    private fun haciaDonde(a: Float, b: Float): String { if (viejo) return ""; if (enPiso != pisos.piso) return "Está en otro piso: ${Mapa.nombrePiso(enPiso).lowercase()}."; val d = hypot(a - x, b - y); return if (d < 1.2f) "Estás parado justo ahí." else "Está a ${"%.0f".format(d)} m, ${Ubica.lado(kotlin.math.atan2(a - x, b - y) - giro())}." }
    private fun probar() {
        if (Motor.estado.fase != Fase.EN_LINEA && Donde.clave.isEmpty()) { Toast.makeText(context, "Conéctate a tu módem primero", Toast.LENGTH_SHORT).show(); return }
        val esta = this      // dentro de la hoja, post sería el de la hoja: al cerrarse ya no entrega nada
        Hoja(context, "¿En qué lugar está el módem?", true) { h -> val n = context.campo("Sala, ventana, recámara…"); addView(context.texto("Pon el módem donde lo quieras probar, espera como un minuto a que agarre señal y quédate junto a él.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6))); addView(n, medidas(TODO, JUSTO, arriba = dp(12)))
            addView(context.boton("Medir", true) { val s = n.text.toString().trim().take(16).ifEmpty { "Lugar ${pruebas.size + 1}" }; h.dismiss(); nota.text = "Midiendo en $s…"; if (cual == 0L) { cual = System.currentTimeMillis(); ubicar() }; val a = x; val b = y; val f = pisos.piso; thread { val v = (1..3).mapNotNull { k -> esta.post { nota.text = "Midiendo en $s… $k de 3" }; Medir.bajadaCorta(4_000_000) }.sorted(); val p = Medir.ping("1.1.1.1", 8, 120).mediana ?: -1f; esta.post { if (v.isEmpty()) nota.text = "No llegaron datos. Revisa que tenga internet." else { pruebas.removeAll { it.n == s }; pruebas += Mapa.Prueba(s, a, b, f, v[v.size / 2], p); guardar(); pintar(); nota.text = "$s: ${mbps(v[v.size / 2])} Mbps" } } } }, medidas(TODO, dp(52), arriba = dp(14))) }
    }

    // ---- opciones y mapas guardados ----
    private fun opciones() = Hoja(context, "Mapa") { h ->
        addView(context.opcion(R.drawable.ic_camara, "Verlo con la cámara", "La señal pintada en tu cuarto") { h.dismiss(); casa.abrir(SenalCamaraPagina(context, casa)) })
        if (caminando) { addView(context.opcion(R.drawable.ic_antes, "Subí un piso", "Ahora: ${Mapa.nombrePiso(pisos.piso)}") { h.dismiss(); pisos.reiniciar(pisos.piso + 1); otroPiso() }); addView(context.opcion(R.drawable.ic_bajar, "Bajé un piso", if (rumbo.conBarometro) "Por si no lo noté" else "Tu dispositivo no trae barómetro") { h.dismiss(); pisos.reiniciar(pisos.piso - 1); otroPiso() }) }
        else addView(context.opcion(R.drawable.ic_suma, "Empezar otro mapa", "El de ahora se queda guardado") { h.dismiss(); if (marcas.isNotEmpty()) guardar(); limpiar(); cual = 0L; pintar() })
        addView(context.interruptor("Girar con el teléfono", "Lo de arriba es lo que tienes enfrente.", Mem.b("mapaSigue", true)) { Mem.pon("mapaSigue", it); escena.seguir = it }); addView(context.eleccion("Largo de tu paso", "Si el mapa sale más grande o más chico que tu casa, cámbialo.", listOf("Corto", "Normal", "Largo"), Mem.n("paso", 1)) { Mem.pon("paso", it) })
    }
    private fun lista() {
        if (caminando) alto()
        val v = Mapas.todos(context); if (v.isEmpty()) { Toast.makeText(context, "Todavía no guardas ningún mapa", Toast.LENGTH_SHORT).show(); return }
        Hoja(context, "Mis mapas") { h -> val l = context.columna(); addView(android.widget.ScrollView(context).apply { addView(l) }, medidas(TODO, minOf((resources.displayMetrics.heightPixels * .55f).toInt(), dp(74 * v.size + 60)), arriba = dp(6)))
            v.groupBy { it.red }.entries.sortedByDescending { it.key == red }.forEach { (r, g) -> l.addView(context.texto(r.ifEmpty { "Sin nombre" }, 14f, if (r == red) Color.VERDE else Color.SUAVE, true), medidas(TODO, JUSTO, arriba = dp(12), izq = dp(8))); g.forEach { m -> l.addView(context.opcion(R.drawable.ic_mapa, m.nombre.ifEmpty { fecha(m.id) }, "${m.media.toInt()} dBm" + (if (m.pisos.size > 1) " · ${m.pisos.size} pisos" else "") + if (m.id == cual) " · abierto" else "") { h.dismiss(); uno(m, g) }) } } }
    }
    private fun fecha(t: Long) = SimpleDateFormat("d MMM, h:mm a", Locale("es", "MX")).format(Date(t))
    private fun uno(m: Mapa, delMismo: List<Mapa>) = Hoja(context, m.nombre.ifEmpty { fecha(m.id) }) { h ->
        addView(context.opcion(R.drawable.ic_ojo, "Abrirlo", "Señal de en medio ${m.media.toInt()} dBm, peores rincones ${m.peor.toInt()}") { h.dismiss(); abrir(m) })
        delMismo.filter { it.id < m.id }.maxByOrNull { it.id }?.let { a -> val d = m.media - a.media; val p = m.peor - a.peor; addView(context.opcion(R.drawable.ic_antes, "Comparar con el anterior", if (kotlin.math.abs(d) < 1.5f && kotlin.math.abs(p) < 1.5f) "Quedó casi igual" else "En general ${con(d)}, peores rincones ${con(p)}") { h.dismiss(); casa.abrir(CompararMapas(context, a, m, casa)) }) }
        addView(context.opcion(R.drawable.ic_registro, "Ponerle nombre", "Casa, taller, antes de mover el módem…") { h.dismiss(); nombrar(m) }); addView(context.opcion(R.drawable.ic_cruz, "Borrarlo", "No se puede recuperar") { h.dismiss(); Mapas.borrar(context, m.id); if (m.id == cual) { limpiar(); cual = 0L; pintar() } })
    }
    private fun con(d: Float) = "${if (d >= 0) "subió" else "bajó"} ${kotlin.math.abs(d).toInt()} dB"
    private fun nombrar(m: Mapa) = Hoja(context, "Nombre del mapa", true) { h -> val n = context.campo("Antes de mover el módem", m.nombre); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(context.boton("Guardar", true) { m.nombre = n.text.toString().trim().take(40); Mapas.guardar(context, m); if (m.id == cual) alias = m.nombre; h.dismiss() }, medidas(TODO, dp(52), arriba = dp(14))) }
    private fun abrir(m: Mapa) { limpiar(); cual = m.id; alias = m.nombre; lat = m.lat; lon = m.lon; marcas += m.marcas; pruebas += m.pruebas; escena.piso = m.pisos.firstOrNull() ?: 0; viejo = marcas.isNotEmpty(); if (viejo) boton.text = "Hacer otro recorrido"; escena.modelo = Modelo.de(m.red); escena.gusto = Modelo.gusto(m.red); piensa(); pintar() }

    // ---- guardar ----
    @SuppressLint("MissingPermission") private fun ubicar() { val c = context; if (c.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return; val m = c.getSystemService(LocationManager::class.java); val l = runCatching { m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) }.maxByOrNull { it.time } }.getOrNull() ?: return; lat = Math.round(l.latitude * 1000) / 1000.0; lon = Math.round(l.longitude * 1000) / 1000.0 }
    private fun guardar() { if (cual == 0L || marcas.isEmpty() && pruebas.isEmpty()) return; val m = Mapa(cual, red, alias, lat, lon, Ubica.cuadros(marcas.toList(), .5f), pruebas.toList()); val c = context.applicationContext; thread { Mapas.guardar(c, m) } }
    /** El mapa más nuevo de este módem; si hay de varias casas, el de la más cercana. */
    private fun cargar() { ubicar(); if (red.isEmpty()) return
        val o = Mapas.todos(context).filter { it.red == red }; val m = (if (lat == 0.0) o else o.filter { it.lat == 0.0 || hypot(it.lat - lat, it.lon - lon) < .004 }).firstOrNull() ?: return; abrir(m) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); vista.alRotular = null; vista.cerrar() }
}

/** El antes y el después de mover el módem, uno arriba del otro. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class CompararMapas(c: Context, a: Mapa, b: Mapa, casa: Anfitrion) : Pagina(c, "Antes y después", casa::cerrar, ancha = true) {
    private val vistas = ArrayList<Vista3D>()
    init {
        val d = b.media - a.media; val p = b.peor - a.peor
        cuerpo.addView(c.texto(if (d > 1.5f || p > 1.5f) "Ganaste señal" else if (d < -1.5f) "Antes llegaba mejor" else "Quedó casi igual", 24f, if (d > 1.5f || p > 1.5f) Color.VERDE else Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(4)))
        val dos = Columnas(c); cuerpo.addView(dos, medidas(TODO, JUSTO, arriba = dp(6)))
        for ((t, m) in listOf("Antes" to a, "Después" to b)) dos.grupo {
            val e = EscenaMapa().apply { seguir = false; piso = m.pisos.firstOrNull() ?: 0; modelo = Modelo.de(m.red); gusto = Modelo.gusto(m.red) }; val v = Ubica.cuadros(m.marcas, .8f); val an = if (v.isEmpty()) 4f else maxOf(v.maxOf { it.x } - v.minOf { it.x }, v.maxOf { it.y } - v.minOf { it.y }); val lado = maxOf(.8f, an / 17); val l = ArrayList<Loseta>()
            m.pisos.forEach { f -> val w = v.filter { it.piso == f }; if (w.isNotEmpty()) for (i in (w.minOf { it.x } / lado).toInt() - 1..(w.maxOf { it.x } / lado).toInt() + 1) for (j in (w.minOf { it.y } / lado).toInt() - 1..(w.maxOf { it.y } / lado).toInt() + 1) { val s = Ubica.en(w, i * lado, j * lado, maxOf(1.2f, lado * 1.1f)); if (!s.isNaN() && l.size < 400) l += Loseta(i * lado, j * lado, lado, s, f) } }
            e.poner(l, emptyList(), emptyList()); val x = Vista3D(c, e) {}; vistas += x; seccion(t + if (m.nombre.isEmpty()) "" else ": ${m.nombre}"); cuerpo.let { }; tarjeta { addView(x, medidas(TODO, dp(260))); addView(c.renglon("Señal de en medio", "${m.media.toInt()} dBm", colorSenal(m.media.toInt()))); addView(c.renglon("Peores rincones", "${m.peor.toInt()} dBm", colorSenal(m.peor.toInt()))) }
        }
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); vistas.forEach { it.cerrar() } }
}
