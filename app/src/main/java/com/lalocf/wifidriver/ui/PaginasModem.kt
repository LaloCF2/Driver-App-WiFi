package com.lalocf.wifidriver.ui

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

private val ES = Locale("es", "MX")

/** Si va volando, pregunta antes de hacer algo que lo pueda echar a perder. */
fun conCandado(c: Context, f: () -> Unit) {
    if (!Caja.candado) { f(); return }
    Hoja(c, "Tu internet va volando") { h ->
        addView(c.texto("Llegó a ${Caja.topeVuelo.toInt()} Mbps, cuando lo normal son ${Caja.normal().toInt()}. Si le mueves algo se puede perder.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8)))
        addView(c.boton("Dejarlo como está", true) { h.dismiss() }, medidas(TODO, dp(52), arriba = dp(18))); addView(c.boton("Seguir de todos modos") { h.dismiss(); f() }, medidas(TODO, dp(50), arriba = dp(8)))
    }
}
fun Context.campoNumero(pista: String, valor: String = ""): EditText = campo(pista, valor).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
private fun EditText.numero() = text.toString().replace(',', '.').toFloatOrNull()

// ------------------------------------------------------------------ Tu módem
class ModemPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Tu módem", casa, 1000) {
    private val num = c.texto("—", 56f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; includeFontPadding = false; fontFeatureSettings = "tnum" }; private val sub = c.texto("", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private val rNormal = c.renglon("Lo normal de esta red", "—"); private val rUp = c.renglon("Lleva encendido", "—"); private val rCanal = c.renglon("Canal y ancho", "—"); private val linea = LineaView(c, 144, 0f, null, 5f) { "%.0f Mbps".format(it) }; private val vuelos = c.columna(); private var vuelta = 0
    private val paquete = c.opcion(R.drawable.ic_consumo, "Tu paquete", "…") { casa.abrir(PaquetePagina(c, casa)) }
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(10))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(16)))
        tarjeta { addView(rNormal); addView(rUp); addView(rCanal) }
        cuerpo.addView(c.boton("¿Por qué cambió la velocidad?", true) { casa.abrir(DetectivePagina(c, casa)) }, medidas(TODO, dp(54), arriba = dp(14)))
        seccion("Últimas 24 horas"); tarjeta { setPadding(dp(14), dp(12), dp(14), dp(12)); addView(linea, medidas(TODO, dp(130))); addView(c.texto("Lo más rápido de cada 10 minutos. Sin descargas la línea baja, y no quiere decir que ande lento.", 13f, Color.SUAVE).apply { setLineSpacing(0f, 1.12f) }, medidas(TODO, JUSTO, arriba = dp(8))) }
        seccion("Cuando va volando")
        tarjeta { addView(c.interruptor("Candado", "Si corre mucho más de lo normal, la app no reconecta ni cambia nada, y me pregunta antes de que yo lo haga.", Caja.conCandado) { Caja.conCandado = it }) }
        cuerpo.addView(vuelos, medidas(TODO, JUSTO, arriba = dp(10)))
        seccion("Más"); tarjeta { addView(paquete); addView(c.opcion(R.drawable.ic_info, "Batería y señal del módem", "Lo que él mismo dice") { casa.abrir(DatosModemPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_semana, "Calendario de velocidad", "Qué días fueron buenos y cuáles no") { casa.abrir(CalendarioPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_modem, "¿Qué módem es?", "Escoge su dibujo") { casa.abrir(ModeloPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_canales, "20 o 40 MHz", "Por qué va en ese ancho") { casa.abrir(AnchoPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_mundo, "Abrir la página del módem", "Sus ajustes") { conCandado(c) { Motor.estado.ip?.let { abrirWeb(c, "http://${Ip.texto(it.puerta)}/") } ?: Toast.makeText(c, "Conéctate primero", Toast.LENGTH_SHORT).show() } }) }
        cuerpo.addView(c.boton("Borrar lo registrado") { Hoja(c, "¿Borrar la caja negra?") { h -> addView(c.texto("Se borran los minutos, los vuelos guardados y lo que aprendió de tu velocidad normal.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Borrar") { Caja.borrar(); h.dismiss(); pintarVuelos(); cargar() }, medidas(TODO, dp(50), arriba = dp(16))) } }, medidas(TODO, dp(50), arriba = dp(16)))
    }
    override fun alMostrar() { super.alMostrar(); if (Motor.estado.fase == Fase.EN_LINEA) Motor.mirarRouter(); pintarVuelos(); cargar(); paquete.findViewWithTag<TextView>("nota").text = if (Paquete.puesto) "Quedan ${"%.1f".format(Paquete.quedan() / 1024)} de ${"%.0f".format(Paquete.gb)} GB" else "Dime cuántos GB tienes y te aviso" }
    private fun cargar() = thread {
        val t = System.currentTimeMillis(); val v = Caja.leer().filter { t - it.t < 86_400_000 }; val x = FloatArray(144) { Float.NaN }; v.forEach { m -> val k = 143 - ((t - m.t) / 600_000).toInt(); if (k in 0..143) x[k] = if (x[k].isNaN()) m.tope else maxOf(x[k], m.tope) }
        post { linea.poner(LineaView.Trazo(x, Color.VERDE)) }
    }
    private fun pintarVuelos() {
        vuelos.vaciar(); val v = Caja.momentos(); val f = SimpleDateFormat("EEE d MMM, h:mm a", ES)
        if (v.isEmpty()) { vuelos.addView(context.texto("Todavía no ha volado con esta versión instalada. Cuando pase, aquí queda el momento con todo lo que estaba puesto.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, izq = dp(4), der = dp(4))); return }
        vuelos.addView(context.tarjeta { v.take(12).forEach { m -> addView(context.fila {
            setPadding(dp(18), dp(10), dp(18), dp(10)); addView(context.icono(R.drawable.ic_cohete, Color.VERDE), medidas(dp(22), dp(22), der = dp(14)))
            addView(context.columna { addView(context.texto("${"%.0f".format(m.optDouble("tope", m.getDouble("mbps")))} Mbps" + if (m.has("minutos")) ", ${tiempo(m.getLong("minutos") * 60)}" else "", 16f, Color.TEXTO, true)); addView(context.texto("${f.format(Date(m.getLong("t")))} · canal ${m.optInt("canal")}, ${m.optInt("ancho")} MHz · encendido ${Detective.largo(m.optLong("encendido"))}", 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f))
        }) } })
    }
    override fun latido() {
        val e = Motor.estado; val on = e.fase == Fase.EN_LINEA
        num.text = if (!on) "—" else "${mbps(Caja.ahora)}"; num.setTextColor(if (Caja.volando) Color.VERDE else Color.TEXTO)
        sub.text = if (!on) "Conecta el adaptador para ver tu módem." else if (Caja.volando) "¡Va volando! No le muevas." else "Mbps en este momento"
        if (!on) return
        val n = Caja.normal(); rNormal.dato.text = if (n > 0) "${mbps(n)} Mbps" else "Aprendiendo, tarda como una hora"; rCanal.dato.text = "${canalDe(e.frecuencia)} · ${if (e.ancho > 0) "${e.ancho} MHz" else "midiendo"}"; if (vuelta++ % 5 == 0) rUp.dato.text = Detective.largo(Caja.encendido())
    }
}

// ------------------------------------------------------------------ Por qué cambió
class DetectivePagina(c: Context, casa: Anfitrion) : Pagina(c, "¿Por qué cambió la velocidad?", casa::cerrar) {
    private val b: TextView; private val que = c.texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }; private val puntos = PuntosView(c); private val l = c.columna()
    init {
        parrafo("Cada vez que presionas el botón reviso un lugar distinto. Si no fue ahí, presiona otra vez y busco en el siguiente.", 4)
        cuerpo.addView(puntos, medidas(TODO, dp(28), arriba = dp(18))); b = c.boton("", true) { if (Detective.corriendo) Detective.cancelar() else { Detective.buscar { if (isAttachedToWindow) { pintar(); l.getChildAt(0)?.entrar() } }; pintar() } }
        cuerpo.addView(b, medidas(TODO, dp(56), arriba = dp(12))); cuerpo.addView(que, medidas(TODO, JUSTO, arriba = dp(10))); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(18)))
        parrafo("Esto encuentra la causa, no la provoca: si el límite lo pone tu compañía, desde la app no se puede quitar. Medir la velocidad gasta datos: el tope y el servidor pueden usar 60 MB o más en un internet rápido.", 14).textSize = 14f
    }
    override fun alMostrar() { keepScreenOn = true; pintar() }
    override fun alOcultar() { keepScreenOn = false; Detective.cancelar() }
    private fun pintar() {
        val i = Detective.sigue; puntos.poner(Detective.total, i, Detective.corriendo, Detective.pistas.associate { it.lugar to it.grado })
        b.text = if (Detective.corriendo) "Buscando… toca para parar" else if (i == 0 && Detective.pistas.isEmpty()) "Buscar" else if (i == 0) "Empezar de nuevo" else "Buscar en otro lado"
        que.text = if (Detective.corriendo) "${Detective.que(i)}…" else Detective.falla ?: if (i == 0 && Detective.pistas.isNotEmpty()) resumen() else "Sigue: ${Detective.nombre(i).replaceFirstChar(Char::lowercase)}"; que.setTextColor(if (!Detective.corriendo && Detective.falla != null) Color.AMBAR else Color.SUAVE)
        l.vaciar(); Detective.pistas.forEach { p -> val col = when (p.grado) { 2 -> Color.VERDE; 1 -> Color.AMBAR; else -> Color.SUAVE }
            l.addView(context.tarjeta { setPadding(0, dp(12), 0, dp(8)); addView(context.fila { setPadding(dp(18), 0, dp(18), 0); addView(View(context).apply { background = placa(col, dp(5).toFloat()) }, medidas(dp(10), dp(10), der = dp(12))); addView(context.texto(p.titulo, 17f, Color.TEXTO, true), medidas(0, JUSTO, 1f)) })
                addView(context.texto(p.texto, 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f); setPadding(dp(18), dp(6), dp(18), dp(6)) }); p.datos.forEach { (a, d) -> addView(context.renglon(a, d)) } }, medidas(TODO, JUSTO, abajo = dp(10))) }
    }
    private fun resumen(): String { val v = Detective.pistas.filter { it.grado == 2 }; return if (v.isEmpty()) "Revisé todo y nada de este lado lo explica. Lo más probable es que haya cambiado del lado de la compañía." else "Revisé todo. Lo que más pesa: ${v.joinToString("; ") { it.titulo.replaceFirstChar(Char::lowercase) }}." }
}
/** Un punto por lugar: gris sin revisar, y luego el color de lo que se encontró. */
class PuntosView(c: Context) : View(c) {
    private var n = 1; private var va = 0; private var corre = false; private var vistos: Map<Int, Int> = emptyMap(); private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun poner(total: Int, i: Int, corriendo: Boolean, v: Map<Int, Int>) { n = total; va = i; corre = corriendo; vistos = v; invalidate() }
    override fun onDraw(cv: Canvas) {
        val paso = dp(30).toFloat(); val x0 = width / 2f - paso * (n - 1) / 2; val y = height / 2f; p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = Color.LINEA; cv.drawLine(x0, y, x0 + paso * (n - 1), y, p); p.style = Paint.Style.FILL
        for (i in 0 until n) { val g = vistos[i]; val x = x0 + i * paso; val late = if (i == va && corre) .5f + .5f * kotlin.math.sin(android.os.SystemClock.uptimeMillis() / 180.0).toFloat() else 0f; p.color = Color.FONDO; cv.drawCircle(x, y, dp(9).toFloat(), p); p.color = if (g != null) when (g) { 2 -> Color.VERDE; 1 -> Color.AMBAR; else -> Color.SUAVE } else if (i == va) Color.TEXTO else Color.LINEA; cv.drawCircle(x, y, dp(5) + dp(3) * late, p) }
        if (corre && isShown) postInvalidateOnAnimation()
    }
}

// ------------------------------------------------------------------ Tu paquete
class PaquetePagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Tu paquete", casa::cerrar) {
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    private fun armar() {
        val c = context
        if (!Paquete.puesto) { parrafo("Dime cuántos GB trae tu paquete y te digo cuánto queda y para cuántos días alcanza.", 4); cuerpo.addView(c.boton("Poner mi paquete", true) { editar() }, medidas(TODO, dp(54), arriba = dp(16))) }
        else {
            val q = Paquete.quedan() / 1024; val f = q / Paquete.gb; val col = if (f > .3f) Color.BIEN else if (f > .1f) Color.AMBAR else Color.ROJO
            cuerpo.addView(c.texto("%.1f GB".format(q), 52f, col, true).apply { gravity = Gravity.CENTER; includeFontPadding = false }, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(c.texto("quedan de ${"%.0f".format(Paquete.gb)}", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(2)))
            cuerpo.addView(BarraUso(c).apply { poner(f, col) }, medidas(TODO, dp(8), arriba = dp(16))); val dias = Paquete.dias(); val a = Paquete.alcanza()
            cuerpo.addView(c.texto(when { a == null -> "Apenas empieza. Mañana ya puedo decirte para cuántos días alcanza."; a >= dias -> "A este paso te alcanza hasta que se renueve."; a == 0 -> "A este paso se acaba hoy."; else -> "A este paso se acaba en ${if (a == 1) "1 día" else "$a días"}, y faltan $dias para que se renueve." }, 16f, if (a != null && a < dias) Color.AMBAR else Color.TEXTO).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(14)))
            tarjeta(16) { addView(c.renglon("Para que rinda parejo", "${tamano((Paquete.quedan() / dias * 1048576).toLong())} al día")); addView(c.renglon("Hoy llevas", Consumo.dia(LocalDate.now().toEpochDay()).let { tamano(it.first + it.second) })); addView(c.renglon("Se renueva", LocalDate.ofEpochDay(Paquete.fin()).format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES)))) }
            cuerpo.addView(c.fila { addView(c.boton("Corregir") { corregir() }, medidas(0, dp(50), 1f, der = dp(5))); addView(c.boton("Cambiar") { editar() }, medidas(0, dp(50), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(14)))
            parrafo("Es una cuenta mía: solo veo lo que pasa por el adaptador. Si alguien más usa el módem, corrígela con lo que diga tu compañía.", 12).textSize = 14f
        }
        seccion("¿Te dan lo que pagas?"); val r = c.renglon("Te prometen", if (Paquete.promete > 0) "${mbps(Paquete.promete)} Mbps" else "Toca para ponerlo", if (Paquete.promete > 0) Color.TEXTO else Color.VERDE); val v = c.texto("Revisando tus pruebas…", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f); setPadding(dp(18), dp(8), dp(18), dp(10)) }
        tarjeta { r.dato.setTextIsSelectable(false); r.minimumHeight = dp(52); r.tocable(0, 12) { prometido() }; addView(r); addView(v) }
        thread { val d = Reporte.datos(); post { v.text = d.veredicto + if (d.promete > 0 && d.b.isNotEmpty() && d.mediana >= d.promete) " Con esto no hay de qué reclamar." else if (d.b.size in 1..4) " Haz unas cuantas pruebas más, a distintas horas, para que valga como reclamo." else "" } }
        cuerpo.addView(c.boton("Hacer el reporte en PDF", true) { compartir() }, medidas(TODO, dp(52), arriba = dp(14))); parrafo("Una hoja con tus pruebas de los últimos 30 días, las horas y los cortes. No lleva contraseñas ni direcciones.", 10).textSize = 14f
    }
    private fun compartir() { val c = context.applicationContext; thread { if (Reporte.datos().b.isEmpty()) { post { Toast.makeText(context, "Primero haz una prueba en Velocidad con el adaptador conectado", Toast.LENGTH_LONG).show() }; return@thread }; val ok = runCatching { Reporte.hacer(c) }.onFailure { Motor.anotar("reporte: $it") }.isSuccess; post { if (!ok) Toast.makeText(context, "No se pudo hacer el reporte", Toast.LENGTH_SHORT).show() else { val i = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, Respaldo.uriReporte).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); i.clipData = android.content.ClipData.newRawUri("reporte", Respaldo.uriReporte); context.startActivity(Intent.createChooser(i, "Mandar el reporte")) } } } }
    private fun editar() { Hoja(context, "Tu paquete", true) { h -> val c = context
        val gb = c.campoNumero("GB del paquete", if (Paquete.puesto) "%.0f".format(Locale.ROOT, Paquete.gb) else ""); val dura = c.campoNumero("Días que dura", "${Paquete.dura}"); val hace = c.campoNumero("Hace cuántos días lo recargaste", if (Paquete.empezo > 0) "${LocalDate.now().toEpochDay() - Paquete.inicio()}" else "0"); val e = c.texto("", 14f, Color.ROJO)
        fun x(t: String, v: View) { addView(c.texto(t, 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(14), abajo = dp(4), izq = dp(4))); addView(v, medidas(TODO, JUSTO)) }
        x("GB que trae", gb); x("Días que dura", dura); x("Días desde que recargaste (0 si fue hoy)", hace); addView(e, medidas(TODO, JUSTO, arriba = dp(6)))
        addView(c.boton("Guardar", true) { val g = gb.numero(); val d = dura.numero()?.toInt(); val a = hace.numero()?.toLong(); if (g == null || g <= 0 || g > 5000) e.text = "Escribe cuántos GB trae." else if (d == null || d !in 1..366) e.text = "Los días van de 1 a 366." else if (a == null || a < 0 || a >= d) e.text = "Tiene que ser menos de lo que dura." else { Paquete.gb = g; Paquete.dura = d; Paquete.empezo = LocalDate.now().toEpochDay() - a; h.dismiss(); alMostrar() } }, medidas(TODO, dp(52), arriba = dp(12)))
    } }
    private fun corregir() { Hoja(context, "¿Cuánto te queda de verdad?", true) { h -> val c = context; val x = c.campoNumero("GB que quedan"); addView(c.texto("Lo que diga la app o el mensaje de tu compañía, en GB.", 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(10))); addView(x, medidas(TODO, JUSTO))
        addView(c.boton("Corregir", true) { val g = x.numero(); if (g != null && g >= 0 && g <= Paquete.gb) { Paquete.corregir(g * 1024); h.dismiss(); alMostrar() } else Toast.makeText(c, "Escribe un número entre 0 y ${"%.0f".format(Paquete.gb)}", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(52), arriba = dp(16))) } }
    private fun prometido() { Hoja(context, "¿Cuántos Mbps te prometen?", true) { h -> val c = context; val x = c.campoNumero("Mbps", if (Paquete.promete > 0) "%.0f".format(Locale.ROOT, Paquete.promete) else ""); addView(c.texto("Lo que dice tu paquete o el contrato, no lo que mides.", 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(10))); addView(x, medidas(TODO, JUSTO)); addView(c.boton("Guardar", true) { Paquete.promete = (x.numero() ?: 0f).coerceIn(0f, 10_000f); h.dismiss(); alMostrar() }, medidas(TODO, dp(52), arriba = dp(16))) } }
}

// ------------------------------------------------------------------ Perfil según la red
class PerfilRedPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Perfil según la red", casa::cerrar) {
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    private fun armar() {
        val c = context; parrafo("Al conectarte a una red se pone solo el perfil que escojas. Por ejemplo, Ahorrar con el módem portátil y Jugar en casa.", 4)
        val v = (listOfNotNull(Motor.estado.red.takeIf { Motor.estado.fase == Fase.EN_LINEA }) + Guardado(c).todas().map { (k, _) -> String(k.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) }).distinct()
        if (v.isEmpty()) { parrafo("Todavía no tienes redes guardadas. Conéctate a una y regresa.", 14); return }
        tarjeta(14) { v.forEach { r -> val p = PerfilRed.de(r); addView(c.opcion(R.drawable.ic_senal, r, if (p < 0) "No cambia nada" else Perfil.nombres[p]) { Hoja(c, r) { h -> (listOf(-1 to "No cambiar nada") + Perfil.nombres.mapIndexed { i, n -> i to n }).forEach { (i, n) -> addView(c.texto(n, 16f, if (i == p) Color.VERDE else Color.TEXTO, i == p).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0); tocable(0, 12) { PerfilRed.poner(r, i); if (r == Motor.estado.red) PerfilRed.alConectar(); h.dismiss(); alMostrar() } }, medidas(TODO, dp(50))) } } }) } }
    }
}

// ------------------------------------------------------------------ Antes y después
class AntesPagina(c: Context, casa: Anfitrion) : Pagina(c, "Antes y después", casa::cerrar) {
    private class Foto(val senal: Int, val ping: Float, val varia: Float, val pierde: Float, val baja: Float)
    private var antes: Foto? = null; private var despues: Foto? = null; @Volatile private var turno = 0; private val l = c.columna(); private val b: TextView; private val nota: TextView
    init {
        nota = parrafo("Mido cómo estás ahora. Luego mueves el adaptador, lo giras o cambias algo, vuelvo a medir y te digo si ganaste.", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(16))); b = c.boton("Medir antes", true) { medir() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16)))
        cuerpo.addView(c.enlace("Empezar de nuevo") { turno++; antes = null; despues = null; pintar() }, medidas(TODO, dp(48), arriba = dp(6))); pintar()
    }
    override fun alOcultar() { turno++; keepScreenOn = false; b.isEnabled = true; pintar() }
    private fun medir() {
        val ip = Motor.estado.ip; if (Motor.estado.fase != Fase.EN_LINEA || ip == null) { Toast.makeText(context, "Conecta el adaptador primero", Toast.LENGTH_SHORT).show(); return }
        val yo = ++turno; val primera = antes == null; b.isEnabled = false; b.text = "Midiendo, no lo muevas…"; keepScreenOn = true
        thread(name = "antes") {
            val s = ArrayList<Int>(); val p = Medir.ping(Ip.texto(ip.puerta), 40, 90) { if (yo == turno) { Motor.estado.senal.takeIf { it < 0 }?.let { s += it }; true } else false }
            val sv = runCatching { Servidores.cercanos().firstOrNull() }.getOrNull(); val d = if (sv == null) 0f else Medir.parejo(Medir.tramos(sv, 5, 8000) { yo == turno })
            post { if (yo != turno) return@post; keepScreenOn = false; b.isEnabled = true; val f = Foto(s.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }, p.mediana ?: 999f, p.variacion, p.perdidos, d); if (primera) antes = f else despues = f; pintar(); l.entrar() }
        }
    }
    private fun pintar() {
        val a = antes; val d = despues; l.vaciar(); b.text = if (a == null) "Medir antes" else if (d == null) "Ya lo moví, medir después" else "Medir después otra vez"; if (a == null) return
        fun r(n: String, x: String, y: String?, gana: Int) = context.fila { setPadding(dp(18), dp(10), dp(18), dp(10)); addView(context.texto(n, 15f, Color.SUAVE), medidas(0, JUSTO, 1.2f)); addView(context.texto(x, 15f).apply { gravity = Gravity.END }, medidas(0, JUSTO, 1f)); addView(context.texto(y ?: "—", 15f, if (gana > 0) Color.BIEN else if (gana < 0) Color.ROJO else Color.TEXTO, gana != 0).apply { gravity = Gravity.END }, medidas(0, JUSTO, 1f)) }
        /** Solo cuenta como cambio si pasa de lo que varía una medición normal. */
        fun g(x: Float, y: Float?, margen: Float, masEsMejor: Boolean) = if (y == null || kotlin.math.abs(y - x) < margen) 0 else if ((y > x) == masEsMejor) 1 else -1
        val gs = g(a.senal.toFloat(), d?.senal?.toFloat(), 3f, true); val gv = g(a.baja, d?.baja, maxOf(a.baja * .12f, .5f), true); val gp = g(a.ping, d?.ping, maxOf(a.ping * .3f, 2f), false); val gk = g(a.pierde, d?.pierde, 3f, false)
        l.addView(context.tarjeta { addView(r("", "Antes", "Después", 0)); addView(r("Señal", "${a.senal} dBm", d?.let { "${it.senal} dBm" }, gs)); addView(r("Bajada", if (a.baja > 0) "${mbps(a.baja)} Mbps" else "sin dato", d?.let { if (it.baja > 0) "${mbps(it.baja)} Mbps" else "sin dato" }, gv)); addView(r("Ping al módem", mseg(a.ping), d?.let { mseg(it.ping) }, gp)); addView(r("Se pierde", "${a.pierde.toInt()} %", d?.let { "${it.pierde.toInt()} %" }, gk)) })
        if (d == null) { nota.text = "Listo el antes. Ahora mueve el adaptador y presiona el botón."; return }
        nota.text = "Verde es mejor y rojo es peor. Lo que cambió muy poco se queda en blanco."; val t = gv * 3 + gs + gp + gk
        l.addView(context.texto(when { t > 0 && gv > 0 -> "Ganaste ${((d.baja / a.baja - 1) * 100).toInt()} % de velocidad. Déjalo así."; t > 0 -> "Va más firme. La velocidad quedó igual: la limita tu internet."; t < 0 -> "Estaba mejor antes. Regrésalo."; else -> "Quedó igual. Lo que cambiaste no influye." }, 18f, if (t > 0) Color.BIEN else if (t < 0) Color.AMBAR else Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(16)))
        l.addView(context.boton("Usar este como el nuevo antes") { antes = d; despues = null; pintar() }, medidas(TODO, dp(50), arriba = dp(14)))
    }
}

// ------------------------------------------------------------------ QR
class QrPagina(c: Context, private val casa: Anfitrion, private val clave: String? = null) : Pagina(c, "QR de tu red", casa::cerrar) {
    private fun nombre(k: String) = String(k.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    init {
        val g = Guardado(c); val v = g.todas(); val k = clave ?: g.ultima?.takeIf { u -> v.any { it.first == u } } ?: v.firstOrNull()?.first; val p = k?.let { x -> v.firstOrNull { it.first == x }?.second }
        if (k == null || p == null) parrafo("Todavía no hay contraseñas guardadas. Conéctate a tu red con el adaptador y regresa.", 6)
        else {
            val e = Motor.estado; val i = if (Motor.encendido) Motor.informacion() else emptyMap(); val w3 = e.fase == Fase.EN_LINEA && e.red == nombre(k) && (i["akm"]?.toIntOrNull() ?: 0) >= 8 || e.redes.any { it.clave == k && it.seguridad == Seguridad.WPA3 }
            val q = Qr.hacer(Qr.wifi(nombre(k), p, w3).toByteArray()); parrafo("Que lo escanee con la cámara y se conecta solo.", 4)
            if (q != null) cuerpo.addView(QrView(c, q).apply { contentDescription = "Código QR para conectarse a ${nombre(k)}" }, medidas(TODO, JUSTO, arriba = dp(16)))
            cuerpo.addView(c.texto(nombre(k), 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(16)))
            if (v.size > 1) cuerpo.addView(c.enlace("Escoger otra red") { Hoja(c, "¿De cuál red?") { h -> v.forEach { (x, _) -> addView(c.texto(nombre(x), 16f, if (x == k) Color.VERDE else Color.TEXTO).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0); tocable(0, 12) { h.dismiss(); casa.cerrar(); casa.abrir(QrPagina(c, casa, x)) } }, medidas(TODO, dp(50))) } } }, medidas(TODO, dp(48), arriba = dp(4)))
            parrafo("Lleva tu contraseña adentro: quien le tome foto puede entrar a tu red.", 10).apply { textSize = 14f; gravity = Gravity.CENTER }
        }
    }
    override fun alMostrar() { luz(1f) }
    override fun alOcultar() { luz(-1f) }
    /** Con la pantalla a todo brillo la cámara lo lee a la primera. */
    private fun luz(x: Float) { (context as? android.app.Activity)?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = x } } }
}
class QrView(c: Context, private var m: Array<BooleanArray>) : View(c) {
    fun poner(x: Array<BooleanArray>) { m = x; invalidate() }
    private val p = Paint()
    init { background = placa(0xFFFFFFFF.toInt(), dp(24).toFloat()); setOnClickListener(null); isClickable = false }
    override fun onMeasure(w: Int, h: Int) { val a = minOf(MeasureSpec.getSize(w), dp(360)); setMeasuredDimension(MeasureSpec.getSize(w), a) }
    override fun onDraw(cv: Canvas) { val n = m.size + 8; val k = (height / n).toFloat(); val x0 = (width - k * m.size) / 2; val y0 = (height - k * m.size) / 2; p.color = 0xFF0B100D.toInt(); for (f in m.indices) for (c in m.indices) if (m[f][c]) cv.drawRect(x0 + c * k, y0 + f * k, x0 + (c + 1) * k, y0 + (f + 1) * k, p) }
}
