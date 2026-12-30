package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Medir
import com.lalocf.wifidriver.red.Web
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/** Los datos que puede enseñar el tablero. La persona escoge cuáles. */
object Fichas {
    class Ficha(val id: String, val nombre: String, val nota: String)
    val TODAS = listOf(Ficha("subida", "Subida", "Lo que estás mandando"), Ficha("ping", "Ping", "Lo que tarda internet en contestar"), Ficha("varia", "Variación", "Qué tanto brinca el ping"), Ficha("pierde", "Perdidos", "Paquetes que no llegaron"), Ficha("senal", "Señal", "Con qué fuerza llega tu módem"), Ficha("enlace", "Enlace", "La velocidad entre el adaptador y el módem"),
        Ficha("suma", "Con las dos", "El adaptador más el Wi-Fi, si los estás sumando"), Ficha("canal", "Canal", "En cuál estás y de qué ancho"), Ficha("ocupado", "Canal ocupado", "Qué tanto lo usan los vecinos"), Ficha("tope", "Lo más rápido", "Desde que abriste el tablero"), Ficha("normal", "Lo normal", "Lo que suele dar esta red"), Ficha("sesion", "Aquí llevas", "Lo que ha pasado desde que abriste el tablero"), Ficha("hoy", "Hoy", "Todo lo que has usado hoy"),
        Ficha("paquete", "Te quedan", "De tu paquete de datos"), Ficha("modem", "Módem encendido", "Cuánto lleva prendido"), Ficha("calor", "Adaptador", "Su temperatura"), Ficha("sincortes", "Sin cortes", "Cuánto llevas sin que se caiga"), Ficha("anuncios", "Bloqueados hoy", "Anuncios y rastreadores"), Ficha("pila", "Tu pila", "La batería de este aparato"))
    private const val DE_FABRICA = "subida,ping,varia,pierde,senal,enlace,canal,tope,sesion,hoy,modem,calor"
    private fun escogidas(): List<Ficha> = (Mem.s("tablero") ?: DE_FABRICA).split(',').mapNotNull { k -> TODAS.firstOrNull { it.id == k } }
    /** La temperatura y el canal ocupado solo salen si el adaptador los da. */
    private fun hay(f: Ficha) = when (f.id) { "calor" -> Sabe.temperatura; "ocupado" -> Sabe.ocupado; else -> true }
    fun disponibles() = TODAS.filter(::hay)
    fun puestas() = escogidas().filter(::hay)
    fun poner(f: Ficha, si: Boolean) { val v = escogidas().map { it.id }.toMutableSet(); if (si) v += f.id else v -= f.id; Mem.pon("tablero", TODAS.map { it.id }.filter { it in v }.joinToString(",")) }
}

/** Velocidad, ping y señal en grande, para dejarlo en la tablet o en un monitor. También graba lo que pasa en un archivo. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class TableroPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Tablero", casa::cerrar, tope = 4000) {
    private val v = TableroView(c); @Volatile private var viva = false; private val graba: TextView; private val franja = c.fila(); private val dice = c.texto("", 15f, Color.TEXTO).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; fontFeatureSettings = "tnum" }; private val punto = View(c)
    private var bajo0 = 0L; private var subio0 = 0L; private var t0 = 0L; private var vista: Long? = null
    private val r = object : Runnable { override fun run() { if (!viva) return; latido(); postDelayed(this, 1000) } }
    init {
        cabeza.addView(c.enlace("Grabar") { toca() }.also { graba = it }); cabeza.addView(c.icono(R.drawable.ic_puntos, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Opciones del tablero"; tocable(0, 24) { opciones() } }, medidas(dp(48), dp(48), der = dp(8)))
        punto.background = placa(Color.ROJO, dp(6).toFloat()); franja.apply { background = placa(Color.PIEZA, dp(16).toFloat()); setPadding(dp(16), dp(6), dp(6), dp(6)); visibility = GONE; addView(punto, medidas(dp(11), dp(11), der = dp(12))); addView(dice, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_marca, Color.AMBAR).apply { setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = "Marcar este momento"; tocable(0, 24) { marcar() } }, medidas(dp(46), dp(46))); addView(c.enlace("Terminar") { terminar() }) }
        cuerpo.setPadding(dp(16), 0, dp(16), dp(16)); cuerpo.addView(franja, medidas(TODO, JUSTO, abajo = dp(8))); cuerpo.addView(v, medidas(TODO, 0, 1f))
    }
    override fun alMostrar() {
        viva = true; keepScreenOn = true; barras(false); Motor.mirar(true); v.empezar(); t0 = 0; vista = Grabacion.sesion?.id; removeCallbacks(r); post(r)
        thread(name = "tablero") { while (viva) { val p = Medir.ping("1.1.1.1", 5, 140) { viva }; Grabacion.ping = p.mediana ?: Float.NaN; post { v.ping = p.mediana; v.varia = p.variacion; v.pierde(p) }; Thread.sleep(1200) } }
    }
    override fun alOcultar() { viva = false; keepScreenOn = false; barras(true); Motor.mirar(false); removeCallbacks(r); if (Motor.estado.fase != Fase.EN_LINEA && Grabacion.sesion?.manual == true) { Grabacion.terminar(null); Toast.makeText(context, "Se guardó lo que llevabas grabado", Toast.LENGTH_LONG).show() } }
    private fun barras(si: Boolean) { val w = (context as? Activity)?.window ?: return; if (Build.VERSION.SDK_INT >= 30) w.insetsController?.run { if (si) show(WindowInsets.Type.systemBars()) else { systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsets.Type.systemBars()) } } }

    private fun latido() {
        val e = Motor.estado; val on = e.fase == Fase.EN_LINEA
        if (on) { v.red = e.red; v.baja = e.bajadaPs; v.sube = e.subidaPs; t0 = 0 }
        else { // sin el adaptador cuenta lo que pasa por el internet del teléfono, y la grabación vive mientras se ve esta pantalla
            val b = TrafficStats.getTotalRxBytes(); val s = TrafficStats.getTotalTxBytes(); val t = SystemClock.elapsedRealtime(); if (t0 > 0 && b >= bajo0 && s >= subio0) { val d = (t - t0).coerceAtLeast(1); v.baja = (b - bajo0) * 1000 / d; v.sube = (s - subio0) * 1000 / d; Historial.bajada.mas(v.baja * 8 / 1e6f); Historial.subida.mas(v.sube * 8 / 1e6f); if (Grabacion.sesion != null) Grabacion.segundo(v.baja, v.sube, false) }
            bajo0 = b; subio0 = s; t0 = t; v.red = Web.redActual(context)
        }
        v.apps = if (on) Motor.gastos().filter { it.porSegundo > 3_000 }.sortedByDescending { it.porSegundo }.take(3).map { Apps.de(context, it.uid) to it.porSegundo } else emptyList(); v.latido(on)
        val s = Grabacion.sesion; graba.visibility = if (s?.manual == true) GONE else VISIBLE; franja.visibility = if (s != null) VISIBLE else GONE; franja.getChildAt(3).visibility = if (s?.manual == true) VISIBLE else GONE
        if (s != null) { dice.text = "${if (s.manual) "Grabando" else "Grabando sola"} ${tiempo(s.segundos)} · ${tamano(s.bajo)}" + (s.nombre ?: Grabacion.quienBaja(s))?.let { " · $it" }.orEmpty(); punto.animate().alpha(if (punto.alpha > .6f) .25f else 1f).setDuration(700).start() }
        // Una que se grabó sola acaba de terminar: se dice cuál, para abrirla de una vez
        val antes = vista; vista = s?.id; if (antes != null && s == null && terminada != antes) { terminada = antes; postDelayed({ thread { val a = Archivos.leer(antes)?.first; post { if (viva && a != null) Toast.makeText(context, "Se guardó «${a.nombre}»: ${a.resumen}", Toast.LENGTH_LONG).show() } } }, 400) }
    }
    private var terminada = 0L
    /** La hora se toma al tocar; qué pasó se dice después. */
    private fun marcar() { val t = System.currentTimeMillis(); vibrarSuave(context); Hoja(context, "¿Qué pasó a las ${horaCorta(java.text.SimpleDateFormat("h:mm:ss a", java.util.Locale("es", "MX")).format(java.util.Date(t)))}?") { h -> fun pon(s: String) { h.dismiss(); if (Grabacion.sesion == null) Toast.makeText(context, "La grabación ya había terminado", Toast.LENGTH_SHORT).show() else Grabacion.marcar(t, s); v.invalidate() }
            listOf("Se trabó", "Subió el ping", "Se puso rápido", "Cambié de lugar").chunked(2).forEach { q -> addView(context.fila { q.forEachIndexed { i, s -> addView(context.boton(s) { pon(s) }, medidas(0, dp(50), 1f, izq = if (i == 0) 0 else dp(5), der = if (i == 0) dp(5) else 0)) } }, medidas(TODO, JUSTO, arriba = dp(10))) }
            val n = context.campo("Otra cosa…"); addView(n, medidas(TODO, JUSTO, arriba = dp(14))); addView(context.boton("Marcar", true) { pon(n.text.toString().trim().ifEmpty { "Marca" }) }, medidas(TODO, dp(52), arriba = dp(12))) } }
    private fun toca() { Grabacion.empezar(); vibrarSuave(context); latido(); if (Motor.estado.fase != Fase.EN_LINEA) Toast.makeText(context, "Sin el adaptador graba mientras veas el tablero, y no puede saber qué app es", Toast.LENGTH_LONG).show() }
    private fun terminar() {
        val s = Grabacion.sesion ?: return; val sugiere = s.nombre ?: Grabacion.quienBaja(s) ?: "Grabación"; Grabacion.detener(s)
        Hoja(context, "¿Cómo le ponemos?") { h -> val n = context.campo("Nombre", sugiere).apply { setSelectAllOnFocus(true) }; addView(context.nota("${tiempo(s.segundos)}, bajó ${tamano(s.bajo)}." + if (s.nombre == null && sugiere != "Grabación") " $sugiere fue la que más descargó." else ""), medidas(TODO, JUSTO, arriba = dp(4))); addView(n, medidas(TODO, JUSTO, arriba = dp(14)))
            addView(context.boton("Guardar", true) { h.dismiss(); val id = Grabacion.terminar(n.text.toString().trim().ifEmpty { sugiere }); terminada = id ?: 0; latido(); if (id != null) { vibrarSuave(context); casa.abrir(ArchivoPagina(context, casa, id)) } }, medidas(TODO, dp(52), arriba = dp(16)))
            addView(context.fila { gravity = Gravity.CENTER; addView(context.enlace("Seguir grabando") { h.dismiss() }); addView(context.enlace("Tirarla") { h.dismiss(); terminada = s.id; Grabacion.tirar(); latido() }) }, medidas(TODO, JUSTO, arriba = dp(6))) }.setOnDismissListener { Grabacion.seguir(s) }
    }
    private fun opciones() = Hoja(context, "Tablero") { h -> val c = context
        addView(c.opcion(R.drawable.ic_diario, "Mis grabaciones", "Cada una con su gráfica y sus datos") { h.dismiss(); casa.abrir(ArchivosPagina(c, casa, Archivos.GRABACION)) })
        addView(c.interruptor("Grabar solas las descargas", "Cuando una app baje más de 10 MB seguidos, de donde empieza a donde termina, con el nombre de la app. Solo con el adaptador.", Grabacion.sola) { Grabacion.sola = it; if (!it && Grabacion.sesion?.manual == false) Grabacion.terminar(null) })
        addView(c.texto("Qué se ve", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(14), abajo = dp(4), izq = dp(18))); Fichas.disponibles().forEach { f -> addView(c.interruptor(f.nombre, f.nota, f in Fichas.puestas()) { Fichas.poner(f, it); v.acomodar() }) }; addView(c.boton("Listo", true) { h.dismiss() }, medidas(TODO, dp(52), arriba = dp(12))) }
}

@SuppressLint("ViewConstructor")
class TableroView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val medio = Typeface.create("sans-serif-medium", Typeface.NORMAL); private val normal = Typeface.create("sans-serif", Typeface.NORMAL); private val ruta = Path(); private val iconos = HashMap<String, android.graphics.drawable.Drawable?>()
    var red = ""; var baja = 0L; var sube = 0L; var apps: List<Pair<AppVista, Long>> = emptyList(); var ping: Float? = null; var varia = 0f; private var enviados = 0; private var perdidos = 0; private var tope = 0f; private var bajo = 0L; private var subio = 0L; private var techo = 5f; private var visto = 0f; private var on = false; private var fichas: List<Triple<String, String, Int>> = emptyList()
    init { contentDescription = "Velocidad, ping y señal en grande"; acomodar() }
    fun empezar() { tope = 0f; bajo = 0; subio = 0; enviados = 0; perdidos = 0; acomodar() }
    fun pierde(q: com.lalocf.wifidriver.red.Ping) { enviados += q.v.size; perdidos += q.v.count { it == null } }
    /** Con más fichas el tablero se alarga y se desliza, en vez de encimarse. */
    fun acomodar() { val n = Fichas.puestas().size; val ancha = resources.displayMetrics.let { it.widthPixels > it.heightPixels }; minimumHeight = if (ancha) dp(330 + (n - 1).coerceAtLeast(0) / 6 * 84) else dp(400 + (n + 2) / 3 * 76); latido(on) }
    fun latido(conectado: Boolean) { on = conectado; bajo += baja; subio += sube; tope = max(tope, baja * 8 / 1e6f); fichas = juntar(); invalidate() }
    private fun juntar(): List<Triple<String, String, Int>> { val e = Motor.estado; val i = if (on) Motor.informacion() else emptyMap(); val antes = Fichas.puestas().size; Sabe.revisar(i); if (Fichas.puestas().size != antes) post { acomodar() }; val nada = "—" to Color.SUAVE; return Fichas.puestas().map { f -> val (t, k) = when (f.id) {
        "subida" -> mbps(sube * 8 / 1e6f) to PALETA[0]; "ping" -> ping?.let { "%.0f ms".format(it) to colorPing(it) } ?: nada; "varia" -> if (ping == null) nada else "%.0f ms".format(varia) to (if (varia < 15) Color.BIEN else if (varia < 40) Color.AMBAR else Color.ROJO); "pierde" -> if (enviados == 0) nada else (perdidos * 100f / enviados).let { "${if (it in .01f..9.9f) "%.1f".format(it) else "%.0f".format(it)} %" to (if (it < 1) Color.BIEN else if (it < 5) Color.AMBAR else Color.ROJO) }
        "senal" -> if (on && e.senal < 0) "${e.senal} dBm" to colorSenal(e.senal) else nada; "enlace" -> if (on && e.mbps > 0) "${e.mbps} Mbps" to Color.TEXTO else nada; "canal" -> if (on) "${canalDe(e.frecuencia)}${if (e.ancho > 0) " · ${e.ancho} MHz" else ""}" to Color.TEXTO else nada; "ocupado" -> i["ocupado"]?.toIntOrNull()?.takeIf { it >= 0 }?.let { "$it %" to (if (it < 40) Color.BIEN else if (it < 65) Color.AMBAR else Color.ROJO) } ?: nada
        "tope" -> "${mbps(tope)} Mbps" to Color.TEXTO; "suma" -> if (on && Suma.red != null) "${mbps((e.bajadaPs + Suma.porSegundo) * 8 / 1e6f)} Mbps" to Color.VERDE else nada; "normal" -> Caja.normal().let { if (on && it > 0) "${mbps(it)} Mbps" to Color.TEXTO else nada }; "sesion" -> tamano(bajo + subio) to Color.TEXTO; "hoy" -> Consumo.dia(java.time.LocalDate.now().toEpochDay()).let { tamano(it.first + it.second) } to Color.TEXTO
        "paquete" -> if (Paquete.puesto) "%.1f GB".format(Paquete.quedan() / 1024) to (if (Paquete.quedan() > Paquete.gb * 200) Color.TEXTO else Color.AMBAR) else nada; "modem" -> (i["router_s"]?.toLongOrNull() ?: 0).let { s -> if (s <= 0) nada else (if (s < 86400) "${s / 3600} h ${s % 3600 / 60} min" else "${s / 86400} días") to Color.TEXTO }; "calor" -> if (on && Calor.grados > 0) "${Calor.grados} °C" to (if (Calor.grados < 72) Color.TEXTO else if (Calor.grados < 86) Color.AMBAR else Color.ROJO) else nada
        "sincortes" -> if (on && Records.rachaDeAhora > 0) tiempo(Records.rachaDeAhora) to Color.TEXTO else nada; "anuncios" -> "%,d".format(java.util.Locale("es", "MX"), Filtro.bloqueadosEn(1)) to Color.TEXTO; else -> context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).let { if (it in 1..100) "$it %" to (if (it > 20) Color.TEXTO else Color.ROJO) else nada } }; Triple(f.nombre, t, k) } }
    private fun t(cv: Canvas, s: String, x: Float, y: Float, tam: Float, col: Int, fuerte: Boolean = false, al: Paint.Align = Paint.Align.LEFT, cabe: Float = 0f) { p.shader = null; p.style = Paint.Style.FILL; p.typeface = if (fuerte) medio else normal; p.textSize = tam; p.fontFeatureSettings = "tnum"; if (cabe > 0) { val m = p.measureText(s); if (m > cabe) p.textSize = tam * cabe / m }; p.color = col; p.textAlign = al; cv.drawText(s, x, y, p) }
    private fun icono(a: AppVista) = iconos.getOrPut(a.nombre) { a.icono?.constantState?.newDrawable()?.mutate() }
    private fun quienes(cv: Canvas, x: Float, y: Float, w: Float, fila: Float) { val mas = apps.maxOfOrNull { it.second } ?: return; apps.forEachIndexed { i, (a, b) -> val yy = y + i * fila; val l = fila * .62f; icono(a)?.let { it.setBounds(x.toInt(), yy.toInt(), (x + l).toInt(), (yy + l).toInt()); it.draw(cv) }
        val x2 = x + l + dp(10); val letra = min(fila * .34f, dp(16).toFloat()); val n = mbps(b * 8 / 1e6f); t(cv, n, x + w, yy + letra, letra, Color.TEXTO, true, Paint.Align.RIGHT); val wn = p.measureText(n); p.textSize = letra; p.typeface = normal; t(cv, a.nombre, x2, yy + letra, letra, Color.SUAVE, cabe = w - l - dp(20) - wn); val yb = yy + letra + dp(5); p.color = Color.LINEA; cv.drawRoundRect(x2, yb, x + w, yb + dp(4), dp(2).toFloat(), dp(2).toFloat(), p); p.color = Color.VERDE; cv.drawRoundRect(x2, yb, x2 + (x + w - x2) * b / mas, yb + dp(4), dp(2).toFloat(), dp(2).toFloat(), p) } }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val b = baja * 8 / 1e6f; val u = sube * 8 / 1e6f; visto += (b - visto) * .3f; if (kotlin.math.abs(b - visto) < .02f) visto = b
        val ancha = w > h * 1.15f; val g = dp(10).toFloat(); val cols = if (ancha) min(6, max(4, fichas.size)) else 3; val fil = (fichas.size + cols - 1) / cols; val ch = if (ancha) min(h * .19f, dp(92).toFloat()).coerceAtLeast(dp(62).toFloat()) else dp(66).toFloat(); val yf = if (fil == 0) h else h - fil * ch - (fil - 1) * g; val alto = (yf - g) * if (ancha) .56f else .40f
        // La cifra grande manda: se ajusta al espacio y no al revés
        val num = mbps(visto); val col = if (on && Caja.volando) Color.VERDE else Color.TEXTO; var tam = min(alto * .74f, dp(260).toFloat()); p.typeface = medio; p.textSize = tam; val m = p.measureText("88.8"); val cabe = if (ancha) w * .46f else w * .68f; if (m > cabe) tam *= cabe / m
        val y0 = alto * .78f; t(cv, num, 0f, y0, tam, col, true); p.textSize = tam; val an = p.measureText(num); t(cv, "Mbps", an + g, y0, tam * .24f, Color.SUAVE); t(cv, if (on && Caja.volando) "¡Va volando!" else "Bajada en $red", dp(2).toFloat(), y0 + max(tam * .11f, dp(14).toFloat()) * 1.5f, max(tam * .11f, dp(14).toFloat()), if (on && Caja.volando) Color.VERDE else Color.SUAVE, cabe = if (ancha) w * .56f else w)
        val ya: Float
        if (ancha) { val xd = w * .64f; val wd = w - xd; val st = min(tam * .34f, wd * .2f); t(cv, mbps(u), w, st * .95f, st, PALETA[0], true, Paint.Align.RIGHT); t(cv, "Mbps de subida", w, st * .95f + dp(18), dp(13).toFloat(), Color.SUAVE, al = Paint.Align.RIGHT); val y = st * .95f + dp(34); if (apps.isNotEmpty()) quienes(cv, xd, y, wd, ((alto - y) / 3).coerceIn(dp(32).toFloat(), dp(48).toFloat())); ya = alto + dp(26) }
        else { ya = alto + dp(26) + if (apps.isEmpty()) 0f else { quienes(cv, 0f, alto + dp(6), w, dp(38).toFloat()); apps.size * dp(38) + dp(4).toFloat() } }
        fichas.forEachIndexed { i, (n, v, k) -> val fi = i / cols; val enFila = min(cols, fichas.size - fi * cols); val cw = (w - g * (enFila - 1)) / enFila; val x = (i % cols) * (cw + g); val y = yf + fi * (ch + g); p.style = Paint.Style.FILL; p.shader = null; p.color = Color.PIEZA; val rr = dp(18).toFloat(); cv.drawRoundRect(x, y, x + cw, y + ch, rr, rr, p); val pad = min(cw * .1f, dp(16).toFloat()); t(cv, n, x + pad, y + ch * .38f, min(ch * .2f, dp(15).toFloat()), Color.SUAVE, cabe = cw - pad * 2); t(cv, v, x + pad, y + ch * .78f, min(ch * .36f, dp(28).toFloat()), k, true, cabe = cw - pad * 2) }
        // Los últimos cinco minutos
        val yb = yf - g * 1.4f; if (yb - ya < dp(40)) return
        val d = Historial.bajada.ultimos(300); val s = Historial.subida.ultimos(300); val meta = max((d.maxOrNull() ?: 0f), (s.maxOrNull() ?: 0f)) * 1.15f; techo += (max(meta, 2f) - techo) * .3f; fun y(v: Float) = yb - (v / techo).coerceIn(0f, 1f) * (yb - ya)
        p.style = Paint.Style.STROKE; p.color = Color.LINEA; p.strokeWidth = dp(1).toFloat(); for (k in 0..2) cv.drawLine(0f, y(techo * k / 2), w, y(techo * k / 2), p)
        fun linea(x: FloatArray, c: Int, llena: Boolean) { if (x.size < 2) return; ruta.reset(); val paso = w / 299f; val x0 = w - (x.size - 1) * paso; x.forEachIndexed { i, v -> if (i == 0) ruta.moveTo(x0, y(v)) else ruta.lineTo(x0 + i * paso, y(v)) }; p.shader = null; p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeWidth = max(dp(2).toFloat(), h * .003f); p.color = c; cv.drawPath(ruta, p); if (llena) { ruta.lineTo(w, yb); ruta.lineTo(x0, yb); ruta.close(); p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, ya, 0f, yb, c and 0xFFFFFF or 0x44000000, c and 0xFFFFFF, Shader.TileMode.CLAMP); cv.drawPath(ruta, p); p.shader = null } }
        linea(s, PALETA[0], false); linea(d, Color.VERDE, true); t(cv, "%.0f Mbps".format(techo), 0f, ya - dp(5), dp(12).toFloat(), Color.SUAVE); t(cv, "últimos 5 minutos", w, ya - dp(5), dp(12).toFloat(), Color.SUAVE, al = Paint.Align.RIGHT)
        // Lo que se está grabando se marca en la gráfica, desde donde empezó
        Grabacion.sesion?.let { q -> val x0 = (w - q.segundos * w / 299f).coerceAtLeast(0f); p.style = Paint.Style.FILL; p.color = Color.ROJO and 0xFFFFFF or (0x1C shl 24); cv.drawRect(x0, ya, w, yb, p); p.color = Color.ROJO; cv.drawRect(x0, ya, x0 + dp(2), yb, p); p.color = Color.AMBAR; val yo = System.currentTimeMillis(); q.marcas.forEach { (t, _) -> val x = w - (yo - t) / 1000f * w / 299f; if (x > 0) { cv.drawRect(x - 1, ya, x + 1, yb, p); cv.drawCircle(x, ya + dp(5), dp(5).toFloat(), p) } } }
        if (visto != b) postInvalidateOnAnimation()
    }
}
