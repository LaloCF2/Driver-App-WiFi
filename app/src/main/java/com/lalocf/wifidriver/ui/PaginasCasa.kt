package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.location.LocationManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val MX = java.util.Locale("es", "MX")
/** Lo que el dibujo 3D necesita saber en este momento, igual en el inicio y en el reposo. */
fun Estado3D.deMotor() {
    val e = Motor.estado; val on = e.fase == Fase.EN_LINEA; fun nivel(x: Long) = (kotlin.math.log10(1f + x / 4000f) / 3.4f).coerceIn(0f, 1f)
    baja = if (on) nivel(e.bajadaPs) else 0f; sube = if (on) nivel(e.subidaPs) else 0f; senal = if (e.senal < 0) ((e.senal + 85) / 30f).coerceIn(0f, 1f) else 1f; grados = Calor.grados; jugando = Juego.jugando != null; volando = Caja.volando
    modem = Mem.b("modem3d", true); modelo = Modelo.de(e.red); cielo = if (Mem.b("cielo3d", true)) java.time.LocalTime.now().let { it.hour + it.minute / 60f } else -1f
}

// ------------------------------------------------------------------ Qué módem es
class ModeloPagina(c: Context, casa: Anfitrion) : Pagina(c, "¿Qué módem es?", casa::cerrar) {
    private var listo = false      // al abrir sale de frente; la vuelta es al escoger
    private val red = Motor.estado.red.ifEmpty { Donde.nombre() }; private val vista = Vista3D(c) {}; private val nota = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }; private val filas = ArrayList<Pair<ModeloModem, TextView>>()
    init {
        vista.estado.apply { soloModem = true; conectado = true; antenas = true; ondas = AdaptadorOndas.EN_LINEA; baja = .45f; sube = .2f }
        cuerpo.addView(c.texto(red, 20f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(vista, medidas(TODO, dp(300))); cuerpo.addView(nota, medidas(TODO, JUSTO, abajo = dp(14)))
        tarjeta { ModeloModem.entries.forEach { m -> val v = c.texto("", 15f, Color.VERDE, true); filas += m to v; addView(c.fila { setPadding(dp(18), dp(10), dp(18), dp(10)); minimumHeight = dp(58); addView(c.columna { addView(c.texto(m.nombre, 16f)); addView(c.texto(m.nota, 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(v); tocable(0, 14) { Modelo.poner(red, m); pintar() } }) } }
        cuerpo.addView(c.boton("Que lo detecte la app", true) { Modelo.poner(red, null); if (Motor.estado.fase != Fase.EN_LINEA) { Toast.makeText(c, "Conéctate con el adaptador para que lo busque", Toast.LENGTH_SHORT).show(); pintar(); return@boton }; nota.text = "Buscando…"; Modelo.detectar(c) { m -> if (m == null) Toast.makeText(c, "No dijo qué es. Escógelo tú", Toast.LENGTH_SHORT).show(); pintar() } }, medidas(TODO, dp(52), arriba = dp(14)))
        parrafo("Se guarda para esta red: en la próxima sale solo.", 10).textSize = 14f; pintar()
    }
    private fun pintar() { val m = Modelo.de(red); if (listo) vista.vuelta(); listo = true; vista.estado.modelo = m; nota.text = if (Modelo.aMano(red) != null) "Lo escogiste tú." else Modelo.visto(red)?.let { "Lo detecté: ${Modelo.porque(red)}." } ?: "Todavía no sé cuál es. Escógelo abajo."; filas.forEach { (k, v) -> v.text = if (k == m) "Este" else "" } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); vista.cerrar() }
}

// ------------------------------------------------------------------ Lo que dice el módem
class DatosModemPagina(c: Context, casa: Anfitrion) : Pagina(c, "Batería y señal del módem", casa::cerrar) {
    private val rBat = c.renglon("Batería", "—"); private val rSen = c.renglon("Señal de la compañía", "—"); private val rTipo = c.renglon("Red", "—"); private val rEq = c.renglon("Conectados a él", "—"); private val nota: TextView; private val web = FrameLayout(c); private var hoja: android.webkit.WebView? = null; private var viva = false
    init {
        tarjeta { addView(rBat); addView(rSen); addView(rTipo); addView(rEq) }; nota = parrafo("Preguntándole al módem…", 10)
        cuerpo.addView(c.boton("Abrir su página aquí", true) { abrir() }, medidas(TODO, dp(52), arriba = dp(14))); cuerpo.addView(web, medidas(TODO, JUSTO, arriba = dp(12)))
        parrafo("Si pide contraseña, la escribes en la página del módem y ahí se queda: la app no la ve ni la guarda. Solo leo batería, señal y cuántos hay conectados. No cambio nada.", 12).textSize = 14f
    }
    private fun pintar() { val l = ModemDatos.fresca(); rBat.dato.text = l?.bateria?.let { "$it %" + if (l.cargando == true) ", cargando" else "" } ?: "No la dice"; rBat.dato.setTextColor(if ((l?.bateria ?: 100) < 20) Color.ROJO else Color.TEXTO); rSen.dato.text = l?.dbm?.let { "$it dBm" } ?: l?.barras?.let { "$it de 5" } ?: "No la dice"; rTipo.dato.text = l?.tipo ?: "—"; rEq.dato.text = l?.equipos?.toString() ?: "—" }
    override fun alMostrar() { viva = true; pintar(); if (Motor.estado.fase != Fase.EN_LINEA) { nota.text = "Conecta el adaptador a tu módem para preguntarle."; return }
        thread { val l = ModemDatos.leer(); post { pintar(); if (hoja == null) nota.text = if (l != null) "Este módem lo dice solo." else if (ModemDatos.fresca() != null) "Leído de su página." else "Este módem no lo dice sin entrar. Abre su página aquí y, cuando salga la batería o la señal, la leo." } }; hoja?.onResume(); leerSeguido() }
    override fun alOcultar() { viva = false; hoja?.onPause() }
    @SuppressLint("SetJavaScriptEnabled")        // las páginas de los módems no funcionan sin JavaScript; solo se abre la del propio módem
    private fun abrir() {
        val ip = Motor.estado.ip?.let { Ip.texto(it.puerta) } ?: return Toast.makeText(context, "Conéctate primero", Toast.LENGTH_SHORT).show(); if (hoja != null) { hoja?.loadUrl("http://$ip/"); return }
        val w = runCatching { android.webkit.WebView(context) }.getOrNull() ?: return Toast.makeText(context, "Este dispositivo no puede mostrar páginas aquí", Toast.LENGTH_SHORT).show(); hoja = w
        w.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; allowFileAccess = false; allowContentAccess = false }
        w.webViewClient = object : android.webkit.WebViewClient() { override fun shouldOverrideUrlLoading(v: android.webkit.WebView, r: android.webkit.WebResourceRequest) = r.url.host != ip }        // nada de salirse a otros sitios
        w.setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }; web.clipToOutline = true; web.background = placa(Color.PIEZA, dp(16).toFloat()); web.addView(w, FrameLayout.LayoutParams(TODO, dp(460))); w.loadUrl("http://$ip/"); nota.text = "Entra como siempre. En cuanto vea la batería o la señal, las paso arriba."; leerSeguido()
    }
    private fun leerSeguido() { val w = hoja ?: return; if (!viva) return
        w.evaluateJavascript("(function(){function t(d){var s=d.body?d.body.innerText:'';var f=d.querySelectorAll('iframe,frame');for(var i=0;i<f.length;i++){try{s+='\\n'+t(f[i].contentDocument)}catch(e){}}return s}return t(document).slice(0,20000)})()") { r -> val s = runCatching { JSONArray("[$r]").getString(0) }.getOrDefault(""); val l = ModemDatos.deTexto(s); if (!l.vacia) { ModemDatos.ultima = l; pintar(); nota.text = "Leído de su página." } }
        postDelayed({ leerSeguido() }, 4000) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); hoja?.destroy(); hoja = null }
}

// ------------------------------------------------------------------ Calendario
class CalendarioPagina(c: Context, casa: Anfitrion) : Pagina(c, "Calendario de velocidad", casa::cerrar) {
    private var mes = LocalDate.now().withDayOfMonth(1); private var datos: Map<Long, Dias.Dia> = emptyMap(); private val titulo = c.texto("", 18f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val v = MesView(c) { ver(it) }; private val det = c.columna(); private val cual = LocalDate.now()
    init {
        cuerpo.addView(c.fila { addView(c.enlace("Antes") { mes = mes.minusMonths(1); pintar() }); addView(titulo, medidas(0, JUSTO, 1f)); addView(c.enlace("Después") { if (mes.plusMonths(1) <= LocalDate.now()) { mes = mes.plusMonths(1); pintar() } }) }, medidas(TODO, JUSTO))
        cuerpo.addView(v, medidas(TODO, JUSTO, arriba = dp(8))); cuerpo.addView(c.fila { gravity = Gravity.CENTER; listOf("Lento" to Color.ROJO, "Regular" to Color.AMBAR, "Normal" to Color.VERDE, "Voló" to PALETA[0]).forEach { (t, k) -> addView(View(c).apply { background = placa(k, dp(5).toFloat()) }, medidas(dp(10), dp(10), izq = dp(12), der = dp(6))); addView(c.texto(t, 13f, Color.SUAVE)) } }, medidas(TODO, JUSTO, arriba = dp(12)))
        cuerpo.addView(det, medidas(TODO, JUSTO, arriba = dp(16))); parrafo("Cada día se compara con lo que suele dar tu internet. Los días grises no tuvieron descargas fuertes, así que no se sabe.", 12).textSize = 14f
    }
    override fun alMostrar() { pintar(); thread { val m = Dias.juntar(); post { datos = m; pintar(); ver(cual) } } }
    private fun pintar() { titulo.text = mes.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", MX)).replaceFirstChar(Char::uppercase); v.poner(mes, datos, Dias.normal(datos)) }
    private fun ver(d: LocalDate) {
        v.elegido = d; det.vaciar(); val x = datos[d.toEpochDay()]; val g = Consumo.dia(d.toEpochDay()); val z = java.time.ZoneId.systemDefault(); val cortes = Cortes.eventos().count { java.time.Instant.ofEpochMilli(it[0]).atZone(z).toLocalDate() == d }
        det.addView(context.tarjeta { addView(context.renglon(d.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", MX)).replaceFirstChar(Char::uppercase), "")); addView(context.renglon("Lo mejor", x?.let { "${mbps(it.mejor)} Mbps" } ?: "Sin medir")); if (x != null) addView(context.renglon("Lo usual al descargar", "${mbps(x.usual)} Mbps")); addView(context.renglon("Datos usados", tamano(g.first + g.second))); addView(context.renglon("Cortes de internet", if (cortes == 0) "Ninguno" else "$cortes")) })
    }
}
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class MesView(c: Context, private val tocar: (LocalDate) -> Unit) : View(c) {
    private var mes = LocalDate.now().withDayOfMonth(1); private var m: Map<Long, Dias.Dia> = emptyMap(); private var n = 0f; private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }; private val r = RectF(); var elegido: LocalDate? = null; set(v) { field = v; invalidate() }
    init { contentDescription = "Días del mes pintados según la velocidad" }
    fun poner(a: LocalDate, b: Map<Long, Dias.Dia>, k: Float) { mes = a; m = b; n = k; requestLayout(); invalidate() }
    private val hueco get() = mes.dayOfWeek.value - 1; private fun lado() = width / 7f
    override fun onMeasure(w: Int, h: Int) { val a = MeasureSpec.getSize(w).coerceAtMost(dp(560)); val f = (hueco + mes.lengthOfMonth() + 6) / 7; setMeasuredDimension(MeasureSpec.getSize(w), dp(26) + (a / 7f * .92f * f).toInt()) }
    override fun onDraw(cv: Canvas) {
        val l = lado(); val al = (height - dp(26)) / ((hueco + mes.lengthOfMonth() + 6) / 7).toFloat(); val den = resources.displayMetrics.scaledDensity; p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        "LMMJVSD".forEachIndexed { i, x -> p.color = Color.SUAVE; p.textSize = 12 * den; cv.drawText("$x", l * (i + .5f), dp(16).toFloat(), p) }
        for (d in 1..mes.lengthOfMonth()) { val i = hueco + d - 1; val f = mes.withDayOfMonth(d); val x = m[f.toEpochDay()]; val g = dp(3).toFloat(); r.set(i % 7 * l + g, dp(26) + i / 7 * al + g, (i % 7 + 1) * l - g, dp(26) + (i / 7 + 1) * al - g); val q = if (x == null || n <= 0) 0f else x.mejor / n
            val col = when { x == null -> Color.PIEZA; q > 1.4f -> PALETA[0]; q >= .8f -> Color.VERDE; q >= .5f -> Color.AMBAR; else -> Color.ROJO }; p.color = if (x == null) col else (col and 0xFFFFFF) or 0x38000000; cv.drawRoundRect(r, dp(12).toFloat(), dp(12).toFloat(), p)
            if (f == elegido) { p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = Color.TEXTO; cv.drawRoundRect(r, dp(12).toFloat(), dp(12).toFloat(), p); p.style = Paint.Style.FILL }
            p.color = if (f > LocalDate.now()) Color.LINEA else if (x == null) Color.SUAVE else Color.TEXTO; p.textSize = 14 * den; cv.drawText("$d", r.centerX(), r.centerY() - (if (x != null) dp(1) else -dp(5)), p); if (x != null) { p.color = col; p.textSize = 11 * den; cv.drawText(if (x.mejor < 10) "%.1f".format(x.mejor) else "%.0f".format(x.mejor), r.centerX(), r.centerY() + dp(14), p) } }
    }
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean { if (e.actionMasked == android.view.MotionEvent.ACTION_UP) { val al = (height - dp(26)) / ((hueco + mes.lengthOfMonth() + 6) / 7).toFloat(); val i = ((e.y - dp(26)) / al).toInt() * 7 + (e.x / lado()).toInt() - hueco + 1; if (e.y > dp(26) && i in 1..mes.lengthOfMonth()) tocar(mes.withDayOfMonth(i)) }; return true }
}

// ------------------------------------------------------------------ Reglas
class OrdenesPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Reglas", casa::cerrar) {
    private val l = c.columna()
    init { parrafo("Tú dices «si pasa esto, haz esto» y la app lo hace sola mientras el adaptador esté conectado.", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(16))); cuerpo.addView(c.boton("Nueva regla", true) { nueva() }, medidas(TODO, dp(54), arriba = dp(14))) }
    override fun alMostrar() = pintar()
    private fun pintar() { l.vaciar(); val v = Ordenes.lista; if (v.isEmpty()) { l.addView(context.texto("Todavía no tienes. Por ejemplo: si quedan menos de 5 GB, poner el perfil Ahorrar.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, izq = dp(4))); return }
        l.addView(context.tarjeta { v.forEach { o -> val (a, b) = Ordenes.frase(context, o); addView(context.interruptor(a, b.replaceFirstChar(Char::uppercase), o.prendida) { si -> Ordenes.lista = Ordenes.lista.map { if (it.id == o.id) Orden(o.id, o.si, o.n, o.texto, o.haz, o.m, o.app, si) else it } }.apply { setOnLongClickListener { borrar(o); true } }); addView(context.enlace("Quitar") { borrar(o) }, medidas(JUSTO, dp(40), izq = dp(6))) } }) }
    private fun borrar(o: Orden) { Ordenes.lista = Ordenes.lista.filter { it.id != o.id }; pintar() }
    private fun escoger(t: String, v: List<String>, f: (Int) -> Unit) { Hoja(context, t) { h -> v.forEachIndexed { i, s -> addView(context.texto(s, 16f).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0); tocable(0, 12) { h.dismiss(); f(i) } }, medidas(TODO, dp(50))) } } }
    private fun numero(t: String, pista: String, r: IntRange, f: (Int) -> Unit) { Hoja(context, t, true) { h -> val e = context.campo(pista).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }; addView(e, medidas(TODO, JUSTO, arriba = dp(12))); addView(context.boton("Seguir", true) { val n = e.text.toString().toIntOrNull(); if (n == null || n !in r) Toast.makeText(context, "Escribe un número de ${r.first} a ${r.last}", Toast.LENGTH_SHORT).show() else { h.dismiss(); f(n) } }, medidas(TODO, dp(52), arriba = dp(14))) } }
    private fun nueva() = escoger("Si…", Ordenes.sis) { s -> when (s) {
        Ordenes.QUEDAN -> numero("¿Cuántos GB?", "5", 1..500) { que(s, it, "") }; Ordenes.GASTO -> numero("¿Cuántos GB en el día?", "3", 1..500) { que(s, it, "") }; Ordenes.BATERIA -> numero("¿Qué porcentaje?", "20", 5..95) { que(s, it, "") }
        Ordenes.HORA -> android.app.TimePickerDialog(context, android.R.style.Theme_Material_Dialog_Alert, { _, h, m -> que(s, h * 60 + m, "") }, 22, 0, false).show()
        Ordenes.RED -> { val v = (Guardado(context).nombres() + listOf(Motor.estado.red)).filter { it.isNotEmpty() }.distinct(); if (v.isEmpty()) Toast.makeText(context, "Conéctate primero a esa red una vez", Toast.LENGTH_SHORT).show() else escoger("¿Cuál red?", v) { que(s, 0, v[it]) } }
        else -> que(s, 0, "") } }
    private fun que(s: Int, n: Int, t: String) = escoger("Entonces…", Ordenes.haces) { h -> when (h) {
        Ordenes.PERFIL -> escoger("¿Cuál perfil?", Perfil.nombres) { guardar(s, n, t, h, it, "") }
        Ordenes.BLOQUEAR, Ordenes.NORMAL -> thread { val v = Apps.instaladas(context).map { it.packageName to context.packageManager.getApplicationLabel(it).toString() }.sortedBy { it.second.lowercase() }; post { escoger("¿Cuál app?", v.map { it.second }) { guardar(s, n, t, h, 0, v[it].first) } } }
        else -> guardar(s, n, t, h, 0, "") } }
    private fun guardar(s: Int, n: Int, t: String, h: Int, m: Int, a: String) { Ordenes.lista = Ordenes.lista + Orden(System.currentTimeMillis(), s, n, t, h, m, a, true); pintar() }
}

// ------------------------------------------------------------------ Que agarre lo mejor
class AutoPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Que agarre lo mejor", casa, 2000) {
    private val rAdap = c.renglon("Enlace del adaptador", "—"); private val rTel = c.renglon("Enlace del teléfono", "—"); private val nVent = c.texto("", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f); setPadding(dp(18), 0, dp(18), dp(10)) }; private val puntos = c.columna(); private val comp = c.columna(); private val bComp: TextView; private val bPunto: TextView; private var vistos = ""
    init {
        parrafo("Lo que la app revisa y acomoda sola para que el adaptador dé todo lo que puede.", 4)
        seccion("Conexiones sin tope"); tarjeta { addView(c.interruptor("Agrandar la ventana de cada descarga", "Si Android la deja chica, como cuando el teléfono no tiene otra red, la app la agranda. Lo revisa cada cinco segundos.", Mem.b("acelera", true)) { Mem.pon("acelera", it); DriverService.actual?.alCambiarVentana() }); addView(nVent) }
        seccion("Router o repetidor"); tarjeta { addView(c.interruptor("Escoger el más rápido", "Si tu red sale de varios aparatos, los mide y se queda con el que dé más, no con el que se oiga más fuerte.", Punto.activo) { Punto.activo = it }); addView(puntos) }
        bPunto = c.boton("Medirlos ahora") { conCandado(c) { if (Punto.puntos(Motor.estado.red).size < 2) Toast.makeText(c, "Solo veo un aparato con el nombre de tu red", Toast.LENGTH_SHORT).show() else { Toast.makeText(c, "Tarda como medio minuto. Se corta un momento", Toast.LENGTH_SHORT).show(); Punto.medir { latido() } } } }; cuerpo.addView(bPunto, medidas(TODO, dp(50), arriba = dp(10)))
        seccion("Ajustes de radio"); tarjeta { addView(c.interruptor("Afinar solo de madrugada", "Cada tres semanas, a las 3 am, si está cargando y nadie lo usa. No lo hace con un módem portátil, para no gastar tu paquete.", Madrugada.activa) { Madrugada.activa = it }); addView(c.opcion(R.drawable.ic_velocidad, "Afinar ahora", "Prueba ancho, generación y potencia") { casa.abrir(AfinarPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_canales, "20 o 40 MHz", "Por qué va en ese ancho") { casa.abrir(AnchoPagina(c, casa)) }) }
        seccion("Contra el Wi-Fi del teléfono"); tarjeta { addView(rAdap); addView(rTel); addView(comp) }
        bComp = c.boton("Comparar los dos") { comparar() }; cuerpo.addView(bComp, medidas(TODO, dp(50), arriba = dp(10)))
        parrafo("El adaptador recibe con una sola antena de datos y tu teléfono con dos. Con el mismo router, el teléfono puede llegar a cerca del doble, y eso no lo cambia ningún ajuste. Si tu internet da menos que el enlace del adaptador, los dos deberían ir parejos.", 12).textSize = 14f
    }
    override fun latido() {
        val e = Motor.estado; val on = e.fase == Fase.EN_LINEA; nVent.text = if (!on) "Conecta el adaptador." else if (Motor.acelerado) "Encendido ahora: Android dejó solo ${Motor.ventana() / 1024} KB por conexión." else if (Motor.ventana() in 1 until 200_000) "Apagado, y Android dejó solo ${Motor.ventana() / 1024} KB por conexión." else "Ahora no hace falta: Android ya deja ${Motor.ventana() / 1024} KB por conexión."; nVent.setTextColor(if (Motor.acelerado) Color.VERDE else Color.SUAVE)
        rAdap.dato.text = if (on && e.mbps > 0) "${e.mbps} Mbps, ${e.ancho} MHz" else "—"; val t = runCatching { Enlaces.leer(context) }.getOrNull(); rTel.dato.text = if (t?.transporte == Transporte.WIFI && t.velocidadMbps > 0) "${t.velocidadMbps} Mbps, ${t.banda}" else "Sin Wi-Fi propio"
        val p = if (on) Punto.prueba(e.red) else null; val v = if (on) Punto.puntos(e.red) else emptyList(); val aqui = Motor.informacion()["bssid"]; val k = "$on ${Punto.corriendo} $aqui ${v.map { it.bssid }} ${p?.cuando}"; bPunto.text = if (Punto.corriendo) "Midiendo…" else "Medirlos ahora"; if (k == vistos) return
        vistos = k; puntos.vaciar(); if (v.size < 2) { puntos.addView(context.texto(if (on) "Tu red sale de un solo aparato, o el otro tiene otro nombre." else "Conecta el adaptador para verlos.", 14f, Color.SUAVE).apply { setPadding(dp(18), 0, dp(18), dp(10)); setLineSpacing(0f, 1.15f) }); return }
        v.forEach { x -> val m = p?.puntos?.firstOrNull { it.bssid == x.bssid }; puntos.addView(context.renglon((if (x.bssid == aqui) "En uso" else "Otro") + ", ${x.senal} dBm", m?.let { "%.0f Mbps".format(it.mbps) } ?: "Sin medir", if (x.bssid == p?.mejor?.bssid) Color.VERDE else Color.TEXTO)) }
    }
    private fun comparar() {
        if (Motor.estado.fase != Fase.EN_LINEA) { Toast.makeText(context, "Conecta el adaptador", Toast.LENGTH_SHORT).show(); return }
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java); @Suppress("DEPRECATION") val n = cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.let { q -> q.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) && !q.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) } == true }
        if (n == null) { Toast.makeText(context, "Prende también el Wi-Fi del teléfono y conéctalo a la misma red", Toast.LENGTH_LONG).show(); return }
        bComp.text = "Midiendo…"; thread { fun mide(r: android.net.Network?) = (1..2).mapNotNull { Medir.bajadaCorta(10_000_000, r) }.maxOrNull()
            val a = mide(null); val b = mide(n); val a2 = mide(null); val x = listOfNotNull(a, a2).maxOrNull(); post { bComp.text = "Comparar otra vez"; comp.vaciar(); comp.addView(context.renglon("Adaptador", x?.let { "%.1f Mbps".format(it) } ?: "No contestó", Color.VERDE)); comp.addView(context.renglon("Teléfono", b?.let { "%.1f Mbps".format(it) } ?: "Android no me dejó medirlo")) } }
    }
}

// ------------------------------------------------------------------ Reposo
@SuppressLint("ViewConstructor", "SetTextI18n")
class ReposoView(c: Context) : FrameLayout(c) {
    private val vista = Vista3D(c) {}; private val hora = c.texto("", 92f, Color.TEXTO, true).apply { fontFeatureSettings = "tnum"; includeFontPadding = false; gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }; private val fecha = c.texto("", 18f, Color.SUAVE).apply { gravity = Gravity.CENTER }; private val cifras = c.texto("", 22f, Color.VERDE, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }
    private val letras = c.columna { gravity = Gravity.CENTER; addView(hora, medidas(TODO, JUSTO)); addView(fecha, medidas(TODO, JUSTO, arriba = dp(6))); addView(cifras, medidas(TODO, JUSTO, arriba = dp(26))); addView(sub, medidas(TODO, JUSTO, arriba = dp(4))) }; @Volatile private var viva = false; @Volatile private var ping: Float? = null; private var t = 0
    init { setBackgroundColor(Color.FONDO); addView(vista); addView(letras) }
    override fun onLayout(ch: Boolean, l: Int, a: Int, r: Int, b: Int) { val w = r - l; val h = b - a; if (w > h) { vista.layout(0, 0, w * 54 / 100, h); letras.layout(w * 52 / 100, 0, w, h) } else { vista.layout(0, h * 8 / 100, w, h * 56 / 100); letras.layout(0, h * 54 / 100, w, h * 94 / 100) } }
    override fun onMeasure(w: Int, h: Int) { val a = MeasureSpec.getSize(w); val b = MeasureSpec.getSize(h); setMeasuredDimension(a, b)
        fun m(x: Int) = MeasureSpec.makeMeasureSpec(x, MeasureSpec.EXACTLY)
        if (a > b) { vista.measure(m(a * 54 / 100), m(b)); letras.measure(m(a * 48 / 100), m(b)) } else { vista.measure(m(a), m(b * 48 / 100)); letras.measure(m(a), m(b * 40 / 100)) } }
    private val r = object : Runnable { override fun run() { if (!viva) return; pintar(); postDelayed(this, 1000) } }
    private fun pintar() {
        val n = java.time.LocalDateTime.now(); hora.text = n.format(java.time.format.DateTimeFormatter.ofPattern("h:mm")); fecha.text = n.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", MX)).replaceFirstChar(Char::uppercase); val e = Motor.estado; val on = e.fase == Fase.EN_LINEA
        cifras.text = if (on) "↓ ${velocidad(e.bajadaPs)}   ↑ ${velocidad(e.subidaPs)}" else "Sin adaptador"; sub.text = if (on) listOfNotNull(e.red, ping?.let { "ping %.0f ms".format(it) }, if (Caja.volando) "¡va volando!" else null).joinToString(" · ") else Donde.nombre()
        vista.estado.apply { deMotor(); figura = Figura.ADAPTADOR; conectado = on || Motor.encendido; antenas = on; ondas = if (on) AdaptadorOndas.EN_LINEA else AdaptadorOndas.NINGUNA }
        // Se mueve poquito cada minuto para que no se marque la pantalla
        if (t++ % 60 == 0) letras.animate().translationX(dp(((n.minute * 7) % 21) - 10).toFloat()).translationY(dp(((n.minute * 5) % 17) - 8).toFloat()).setDuration(4000).start()
    }
    fun empezar() { if (viva) return; viva = true; post(r); thread(name = "reposo") { while (viva) { ping = if (Motor.estado.fase == Fase.EN_LINEA) Medir.ping("1.1.1.1", 3, 200) { viva }.mediana else null; repeat(20) { if (viva) Thread.sleep(500) } } } }
    fun parar() { viva = false; removeCallbacks(r) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); parar(); vista.cerrar() }
}
class ReposoPagina(c: Context, casa: Anfitrion) : Pagina(c, "Reposo", casa::cerrar, tope = 4000) {
    private val v = ReposoView(c)
    init { cuerpo.setPadding(0, 0, 0, 0); cuerpo.addView(v, medidas(TODO, 0, 1f)); v.setOnClickListener { cabeza.animate().alpha(if (cabeza.alpha > .5f) 0f else 1f).start() } }
    override fun alMostrar() { keepScreenOn = true; barras(false); v.empezar(); cabeza.animate().alpha(0f).setStartDelay(3500).setDuration(600).start() }
    override fun alOcultar() { keepScreenOn = false; barras(true); v.parar() }
    private fun barras(si: Boolean) { val w = (context as? Activity)?.window ?: return; if (android.os.Build.VERSION.SDK_INT >= 30) w.insetsController?.run { if (si) show(android.view.WindowInsets.Type.systemBars()) else { systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(android.view.WindowInsets.Type.systemBars()) } } }
}
/** El protector de pantalla de Android: sale solo cuando la tablet se queda cargando. */
class Reposo : android.service.dreams.DreamService() {
    private var v: ReposoView? = null
    override fun onAttachedToWindow() { super.onAttachedToWindow(); isInteractive = false; isFullscreen = true; Tema.aplicar(); v = ReposoView(this).also { setContentView(it) } }
    override fun onDreamingStarted() { super.onDreamingStarted(); v?.empezar() }
    override fun onDreamingStopped() { v?.parar(); super.onDreamingStopped() }
}

// ------------------------------------------------------------------ Dónde pongo el módem
/** Caminas por la casa y se arma el mapa: el giroscopio dice hacia dónde vas y el acelerómetro cuenta los pasos. */
class MapaCasaPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "¿Dónde pongo el módem?", casa::cerrar, ancha = true) {
    private val escena = EscenaMapa(); private val vista = Vista3D(c, escena) { nota.text = "Este dispositivo no pudo mostrar el 3D." }; private val nombres = Rotulos(c); private val marco = FrameLayout(c); private val nota = c.texto("", 16f, Color.TEXTO).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f); minLines = 2 }; private val sub = c.texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }; private val boton: TextView; private val datos = c.columna()
    private val aire = Aire(c); private val rumbo: Rumbo = Rumbo(c, { gira() }, { paso() }); private var base = 0f; private fun gira() { escena.rumbo = giro(); escena.acostado = rumbo.acostado }; private fun giro(): Float = Ubica.giro(rumbo.rumbo - base)
    private class Prueba(val n: String, val x: Float, val y: Float, val mbps: Float, val ping: Float)
    private val marcas = CopyOnWriteArrayList<Marca>(); private val camino = CopyOnWriteArrayList<FloatArray>(); private var pruebas = ArrayList<Prueba>(); private var x = 0f; private var y = 0f; private var caminando = false; private var pasos = 0; private var est: Ubica.Estimado? = null; private var mejor: Ubica.Lugar? = null; private var cual = 0L; private var red = ""; private var lat = 0.0; private var lon = 0.0; private var viva = false; private var cuenta = false; private var viejo = false
    init {
        marco.addView(vista, FrameLayout.LayoutParams(TODO, TODO)); marco.addView(nombres, FrameLayout.LayoutParams(TODO, TODO)); vista.alRotular = { nombres.puntos = it; nombres.postInvalidateOnAnimation() }; marco.contentDescription = "Mapa de tu casa en 3D pintado según la señal"
        cuerpo.addView(marco, medidas(TODO, dp(440))); cuerpo.addView(nota, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4)))
        boton = c.boton("Empezar a caminar", true) { if (caminando) alto() else { if (viejo && aire.senal() != 0) { marcas.clear(); camino.clear(); est = null; mejor = null; pasos = 0; viejo = false }; empieza() } }; cuerpo.addView(boton, medidas(TODO, dp(54), arriba = dp(14))); cuerpo.addView(c.fila { addView(c.boton("Probar aquí") { probar() }, medidas(0, dp(50), 1f, der = dp(5))); addView(c.boton("Empezar de cero") { nuevo() }, medidas(0, dp(50), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(8)))
        cuerpo.addView(datos, medidas(TODO, JUSTO, arriba = dp(14)))
        seccion("Ajustes"); tarjeta { addView(c.eleccion("Largo de tu paso", "Si el mapa sale más grande o más chico que tu casa, cámbialo.", listOf("Corto", "Normal", "Largo"), Mem.n("paso", 1)) { Mem.pon("paso", it) }); addView(c.interruptor("Girar con el teléfono", "Lo de arriba es lo que tienes enfrente. Apágalo para verlo quieto y moverlo con el dedo.", Mem.b("mapaSigue", true)) { Mem.pon("mapaSigue", it); escena.seguir = it }) }
        seccion("Cómo se usa"); parrafo("1. Ponte en un cuarto con el teléfono al frente, como si leyeras, y toca «Empezar a caminar».\n2. Recorre toda la casa despacio, también las orillas. El piso se va pintando: verde llega bien, rojo llega mal.\n3. Te digo dónde parece estar el módem y dónde convendría ponerlo.\n4. Si es portátil, llévalo a ese lugar y a otros, y en cada uno toca «Probar aquí»: así se ve dónde agarra más internet de la compañía.")
        parrafo("Adentro de la casa el GPS falla por varios metros, así que el mapa se arma con tus pasos y el giroscopio. La ubicación solo se usa para reconocer en qué casa estás. Es un cálculo, no una medida exacta.", 12).textSize = 14f
    }
    private fun largo() = floatArrayOf(.52f, .64f, .76f)[Mem.n("paso", 1).coerceIn(0, 2)]
    override fun alMostrar() { viva = true; escena.seguir = Mem.b("mapaSigue", true); escena.modelo = Modelo.de(aire.red() ?: ""); red = aire.red() ?: ""; if (cual == 0L) cargar(); if (!rumbo.hay) nota.text = "Este dispositivo no tiene los sensores para saber hacia dónde caminas. Usa «Mapa de señal», donde marcas los cuartos con el dedo."; rumbo.empezar(); aire.empezar(); lee(); pintar() }
    override fun alOcultar() { viva = false; if (caminando) alto(); rumbo.parar(); aire.parar(); keepScreenOn = false }
    /** Cuatro lecturas por segundo, cada una en el lugar donde se está. */
    private fun lee() { if (!viva) return; val d = aire.senal(); if (caminando && d < 0 && marcas.size < 6000) marcas += Marca(x, y, d.toFloat()); val s = if (d == 0) "Sin señal que medir. Conecta el adaptador o el Wi-Fi" else "$d dBm en ${red.ifEmpty { "tu red" }}" + if (pasos > 0) " · $pasos pasos" else ""
        if (sub.text.toString() != s && (caminando || !rumbo.falso || sub.text.isEmpty())) sub.text = s
        sub.setTextColor(if (d == 0) Color.AMBAR else colorSenal(d)); if (caminando && !cuenta) { cuenta = true; postDelayed({ cuenta = false; piensa() }, 1500) }; postDelayed({ lee() }, 250) }
    private fun paso() { post { if (!caminando) return@post; val g = giro(); x += sin(g) * largo(); y += cos(g) * largo(); pasos++; camino += floatArrayOf(x, y); escena.yoX = x; escena.yoY = y } }
    private fun empieza() { if (aire.senal() == 0) { Toast.makeText(context, "Conecta el adaptador o el Wi-Fi para poder medir", Toast.LENGTH_SHORT).show(); return }; if (marcas.isEmpty()) { base = rumbo.rumbo; x = 0f; y = 0f; cual = System.currentTimeMillis(); ubicar() }; caminando = true; keepScreenOn = true; boton.text = "Terminar"; nota.text = "Camina despacio por toda la casa. No apuntes el teléfono a otro lado al caminar." }
    private fun alto() { caminando = false; keepScreenOn = false; boton.text = "Seguir caminando"; piensa(); guardar() }
    private fun nuevo() { Hoja(context, "¿Empezar otro mapa?") { h -> addView(context.texto("Se borra el de esta casa, con sus pruebas.", 15f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(6))); addView(context.boton("Empezar de cero", true) { h.dismiss(); caminando = false; keepScreenOn = false; quitar(); marcas.clear(); camino.clear(); pruebas.clear(); est = null; mejor = null; x = 0f; y = 0f; pasos = 0; escena.yoX = 0f; escena.yoY = 0f; cual = 0; viejo = false; boton.text = "Empezar a caminar"; pintar() }, medidas(TODO, dp(52), arriba = dp(16))) } }
    /** Las cuentas van aparte para no trabar el dibujo. */
    private fun piensa() { val v = marcas.toList(); thread { val e = Ubica.modem(v); val l = if (e?.seguro == true) Ubica.mejorLugar(v, e) else null; post { est = e; mejor = l; pintar() } } }
    private fun pintar() {
        val v = Ubica.cuadros(marcas.toList(), .8f); val c = ArrayList<Clavo>(); val e = est
        if (v.isNotEmpty()) { val an = maxOf(v.maxOf { it.x } - v.minOf { it.x }, v.maxOf { it.y } - v.minOf { it.y }); val lado = maxOf(.8f, an / 17); val l = ArrayList<Loseta>(); val x0 = Math.floor((v.minOf { it.x } / lado).toDouble()).toInt() - 1; val x1 = Math.ceil((v.maxOf { it.x } / lado).toDouble()).toInt() + 1; val y0 = Math.floor((v.minOf { it.y } / lado).toDouble()).toInt() - 1; val y1 = Math.ceil((v.maxOf { it.y } / lado).toDouble()).toInt() + 1
            for (i in x0..x1) for (j in y0..y1) { val d = Ubica.en(v, i * lado, j * lado, maxOf(1.2f, lado * 1.1f)); if (!d.isNaN() && l.size < 320) l += Loseta(i * lado, j * lado, lado, d) }
            if (e?.seguro == true) c += Clavo("modem", "Tu módem", e.x, e.y, Clavo.Clase.MODEM); mejor?.takeIf { it.gana > 2.5f }?.let { c += Clavo("mejor", "Ponlo aquí", it.x, it.y, Clavo.Clase.MEJOR) }; pruebas.forEachIndexed { i, p -> c += Clavo("p$i", "${p.n} ${mbps(p.mbps)}", p.x, p.y, Clavo.Clase.LUGAR) }; escena.poner(l, c, camino.toList()) } else escena.poner(emptyList(), emptyList(), emptyList())
        val m = mejor; if (rumbo.hay) nota.text = when { marcas.isEmpty() -> "Todavía no hay mapa de esta casa."; e == null -> "Sigue caminando, todavía es muy poco para saber."; !e.seguro -> "Ya se ve tu casa. Para saber dónde está el módem falta recorrer más, sobre todo donde la señal cambia."; m != null && m.gana > 2.5f -> "Si lo pones donde está la flecha verde, la zona más débil sube como ${m.gana.toInt()} dB. ${haciaDonde(m.x, m.y)}"; else -> "Tu módem ya está en buen lugar: moverlo casi no cambia nada." }
        datos.vaciar(); if (pruebas.isEmpty()) return; val g = pruebas.maxBy { it.mbps }
        datos.addView(context.tarjeta { addView(context.renglon("Pruebas de velocidad", "")); pruebas.sortedByDescending { it.mbps }.forEach { p -> addView(context.renglon(p.n, "${mbps(p.mbps)} Mbps, ${mseg(p.ping.takeIf { it > 0 })}", if (p === g) Color.VERDE else Color.TEXTO)) }; if (pruebas.size > 1) addView(context.texto("Con el módem en ${g.n} dio más.", 14f, Color.SUAVE).apply { setPadding(dp(18), dp(2), dp(18), dp(10)) }) })
    }
    private fun haciaDonde(a: Float, b: Float): String { val d = hypot(a - x, b - y); return if (d < 1.2f) "Estás parado justo ahí." else "Está a ${"%.0f".format(d)} m, ${Ubica.lado(kotlin.math.atan2(a - x, b - y) - giro())}." }
    private fun probar() {
        if (Motor.estado.fase != Fase.EN_LINEA && Donde.clave.isEmpty()) { Toast.makeText(context, "Conéctate a tu módem primero", Toast.LENGTH_SHORT).show(); return }
        val esta = this      // dentro de la hoja, post sería el de la hoja: al cerrarse ya no entrega nada
        Hoja(context, "¿En qué lugar está el módem?", true) { h -> val n = context.campo("Sala, ventana, recámara…"); addView(context.texto("Pon el módem donde lo quieras probar, espera como un minuto a que agarre señal y quédate junto a él.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6))); addView(n, medidas(TODO, JUSTO, arriba = dp(12)))
            addView(context.boton("Medir", true) { val s = n.text.toString().trim().take(16).ifEmpty { "Lugar ${pruebas.size + 1}" }; h.dismiss(); nota.text = "Midiendo en $s…"; if (cual == 0L) { cual = System.currentTimeMillis(); ubicar() }; val a = x; val b = y; thread { val v = (1..3).mapNotNull { k -> esta.post { nota.text = "Midiendo en $s… $k de 3" }; Medir.bajadaCorta(4_000_000) }.sorted(); val p = Medir.ping("1.1.1.1", 8, 120).mediana ?: -1f; esta.post { if (v.isEmpty()) nota.text = "No llegaron datos. Revisa que tenga internet." else { pruebas.removeAll { it.n == s }; pruebas += Prueba(s, a, b, v[v.size / 2], p); guardar(); pintar(); nota.text = "$s: ${mbps(v[v.size / 2])} Mbps" } } } }, medidas(TODO, dp(52), arriba = dp(14))) }
    }
    // ---- guardar ----
    @SuppressLint("MissingPermission") private fun ubicar() { val c = context; if (c.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return; val m = c.getSystemService(LocationManager::class.java); val l = runCatching { m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) }.maxByOrNull { it.time } }.getOrNull() ?: return; lat = Math.round(l.latitude * 1000) / 1000.0; lon = Math.round(l.longitude * 1000) / 1000.0 }
    private fun todos() = runCatching { JSONArray(Mem.s("mapas3d") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it) } } }.getOrDefault(emptyList())
    private fun quitar() = Mem.pon("mapas3d", JSONArray().apply { todos().filter { it.getLong("i") != cual }.forEach { put(it) } }.toString())
    private fun guardar() { if (cual == 0L) return; val v = Ubica.cuadros(marcas.toList(), .5f); quitar(); Mem.pon("mapas3d", JSONArray().apply { put(JSONObject().put("i", cual).put("r", red).put("la", lat).put("lo", lon).put("v", JSONArray().apply { v.take(1500).forEach { put(JSONArray().put((it.x * 100).toInt()).put((it.y * 100).toInt()).put(it.dbm.toInt())) } }).put("p", JSONArray().apply { pruebas.forEach { put(JSONObject().put("n", it.n).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("m", it.mbps.toDouble()).put("g", it.ping.toDouble())) } })); todos().take(5).forEach { put(it) } }.toString()) }
    /** El mapa de esta red; si hay de varias casas, el más cercano. */
    private fun cargar() {
        ubicar(); val o = todos().filter { it.getString("r") == red }.minByOrNull { if (lat == 0.0 || it.getDouble("la") == 0.0) 0.0 else hypot(it.getDouble("la") - lat, it.getDouble("lo") - lon) } ?: return; if (lat != 0.0 && o.getDouble("la") != 0.0 && hypot(o.getDouble("la") - lat, o.getDouble("lo") - lon) > .004) return
        cual = o.getLong("i"); o.getJSONArray("v").let { a -> for (i in 0 until a.length()) a.getJSONArray(i).let { marcas += Marca(it.getInt(0) / 100f, it.getInt(1) / 100f, it.getInt(2).toFloat()) } }; o.getJSONArray("p").let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { pruebas += Prueba(it.getString("n"), it.getDouble("x").toFloat(), it.getDouble("y").toFloat(), it.getDouble("m").toFloat(), it.getDouble("g").toFloat()) } }
        // Al volver a abrirlo no se sabe en qué parte de la casa se está: solo se mira
        viejo = marcas.isNotEmpty(); if (viejo) boton.text = "Hacer otro recorrido"; piensa()
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); vista.alRotular = null; vista.cerrar() }
}
/** Los nombres que flotan sobre una escena. */
class Rotulos(c: Context) : View(c) {
    @Volatile var puntos: List<Vista3D.Punto> = emptyList(); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textSize = c.resources.displayMetrics.scaledDensity * 13f }; private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.FONDO and 0xFFFFFF or 0xC0000000.toInt() }; private val r = RectF()
    override fun onDraw(cv: Canvas) { for (q in puntos.sortedBy { it.z }) { val an = t.measureText(q.r.texto) / 2; val x = q.x.coerceIn(an + dp(10), maxOf(an + dp(10), width - an - dp(10))); r.set(x - an - dp(8), q.y - t.textSize - dp(5), x + an + dp(8), q.y + dp(7)); cv.drawRoundRect(r, dp(12).toFloat(), dp(12).toFloat(), f); t.color = q.r.color or (255 shl 24); cv.drawText(q.r.texto, x, q.y, t) } }
}
