package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Medir
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Cuánto rinde el enlace: velocidad de ida y vuelta y lo que llega, contra lo máximo de ese tipo de Wi-Fi. */
object Rinde {
    /** Lo máximo con una antena, en Mbps. */
    fun maximo(gen: Int, ancho: Int) = when { gen >= 6 -> if (ancho >= 40) 286 else 143; gen == 5 -> if (ancho >= 40) 200 else 96; else -> if (ancho >= 40) 150 else 72 }
    /** De 0 a 100. Null si no hay con qué decirlo. */
    fun de(c: Cuenta): Int? {
        if (c.recibidos < 15 || c.mandados < 15) return null
        val m = (c.rx.keys + c.tx.keys).maxByOrNull { it.gen * 1000 + it.ancho }!!.let { maximo(it.gen, it.ancho) }.toFloat(); val b = (c.baja!! / m).coerceAtMost(1f); val s = (c.sube!! / m).coerceAtMost(1f) * c.llega!! / 100f
        // Bajar es lo que más se usa, pero si lo que mandas no llega tampoco baja nada
        return ((b * .6f + s * .4f) * 100 + .5f).toInt().coerceIn(0, 100)
    }
    fun color(x: Int) = if (x >= 85) Color.BIEN else if (x >= 60) Color.AMBAR else Color.ROJO
}

/** Un medio círculo que se llena, con una marca en lo mejor que se ha visto. */
@SuppressLint("ViewConstructor")
class ArcoView(c: Context) : View(c) {
    private var meta = 0f; private var va = 0f; private var mejor = -1; private var hay = false; private var abajo = ""; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); fontFeatureSettings = "tnum" }
    fun poner(x: Int?, mejor: Int, abajo: String) { hay = x != null; meta = (x ?: 0).toFloat(); this.mejor = mejor; this.abajo = abajo; (if (x == null) abajo else "$x de 100. $abajo").let { if (contentDescription != it) contentDescription = it }; invalidate() }
    override fun onDraw(cv: Canvas) {
        va = if (ValueAnimator.areAnimatorsEnabled()) va + (meta - va) * .1f else meta; val g = dp(16).toFloat(); val r = minOf(width / 2f - g, height - dp(34) - g); val cx = width / 2f; val cy = r + g; val s = resources.displayMetrics.scaledDensity
        p.style = Paint.Style.STROKE; p.strokeWidth = g; p.strokeCap = Paint.Cap.ROUND; p.color = Color.PIEZA_ALTA; cv.drawArc(cx - r, cy - r, cx + r, cy + r, 180f, 180f, false, p)
        if (hay && va > .5f) { p.color = Rinde.color(va.toInt()); cv.drawArc(cx - r, cy - r, cx + r, cy + r, 180f, 1.8f * va, false, p) }
        if (mejor > 0) { val a = Math.toRadians(180.0 + 1.8 * mejor); p.strokeWidth = dp(3).toFloat(); p.color = Color.TEXTO; val c = kotlin.math.cos(a).toFloat(); val q = kotlin.math.sin(a).toFloat(); cv.drawLine(cx + c * (r - g * .8f), cy + q * (r - g * .8f), cx + c * (r + g * .8f), cy + q * (r + g * .8f), p) }
        t.color = if (hay) Color.TEXTO else Color.SUAVE; t.textSize = 58 * s; cv.drawText(if (hay) "${va.toInt()}" else "—", cx, cy - dp(8), t); t.textSize = 14 * s; t.color = Color.SUAVE; cv.drawText(abajo, cx, cy + dp(16), t); if (kotlin.math.abs(meta - va) > .3f) postInvalidateOnAnimation()
    }
}

// ------------------------------------------------------------------ El mejor lugar
@SuppressLint("SetTextI18n", "ViewConstructor")
class LugarPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "El mejor lugar", casa, 500) {
    private class Lugar(val nombre: String, val rinde: Int, val llega: Int, val baja: Int, val senal: Int, val t: Long)
    private val arco = ArcoView(c); private val titulo = c.texto("", 20f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.1f); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val nota = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }; private val b: TextView; private val lista = c.columna()
    private val antes = ArrayDeque<Pair<Long, Cuenta>>(); @Volatile private var manda = false; private var mejor = -1; private var midiendo = 0L; private var base = Cuenta.NADA; private val senales = ArrayList<Int>()
    init {
        cuerpo.addView(arco, medidas(TODO, dp(220), arriba = dp(6))); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(nota, medidas(TODO, JUSTO, arriba = dp(6), izq = dp(8), der = dp(8))); b = c.boton("Guardar este lugar", true) { mide() }; cuerpo.addView(b, medidas(TODO, dp(56), arriba = dp(18))); cuerpo.addView(lista, medidas(TODO, JUSTO))
        parrafo("El número junta la velocidad a la que te llega, a la que mandas y cuántos envíos llegan, contra lo máximo que permite tu tipo de Wi-Fi. No es la velocidad de tu internet. Para probarlo solo le habla a tu módem: no gasta de tu paquete.", 18).textSize = 14f
    }
    override fun alMostrar() {
        antes.clear(); mejor = -1; keepScreenOn = true; Motor.mirarEnlace("lugar", true); super.alMostrar(); pintaLista(); manda = true
        val ip = Motor.estado.ip; if (ip != null) repeat(3) { thread(name = "lugar$it") { while (manda) { runCatching { Medir.ping(Ip.texto(ip.puerta), 200, 22, peso = 1200) { manda } }; Thread.sleep(100) } } }
    }
    override fun alOcultar() { manda = false; midiendo = 0; keepScreenOn = false; super.alOcultar(); Motor.mirarEnlace("lugar", false) }
    override fun latido() {
        Motor.medir(); val e = Motor.estado; if (e.fase != Fase.EN_LINEA) { arco.poner(null, -1, "sin conexión"); titulo.text = "Conecta el adaptador"; nota.text = "Entra a una red y muévelo por tu cuarto."; b.visibility = View.GONE; return }; b.visibility = View.VISIBLE
        val ya = SystemClock.elapsedRealtime(); val c = Cuenta.ahora(); if (antes.isNotEmpty() && antes.last().second.muestras > c.muestras) antes.clear(); antes.addLast(ya to c); while (antes.size > 2 && ya - antes.first().first > 3_500) antes.removeFirst()
        if (midiendo > 0) { senales += e.senal; val falta = 6 - (ya - midiendo) / 1000; if (falta > 0) { b.text = "No lo muevas… $falta"; return }; midiendo = 0; b.text = "Guardar este lugar"; termina(c.menos(base)) }
        val r = c.menos(antes.first().second); val x = Rinde.de(r); if (x != null && ya - antes.first().first > 2_500 && x > mejor) mejor = x
        arco.poner(x, mejor, if (x == null) "midiendo" else "de 100"); val s = e.senal
        titulo.di(when { c.mal -> "Este adaptador no da estos datos"; x == null -> "Midiendo…"; x >= 95 -> "Aquí rinde al máximo"; x >= 85 -> "Muy buen lugar"; x >= 60 -> "Puede mejorar"; else -> "Aquí le cuesta" })
        nota.di("Señal $s dBm" + (r.baja?.let { " · te llega a $it" } ?: "") + (r.sube?.let { " · mandas a $it Mbps" } ?: "") + "\n" + when { s > -20 && (x ?: 100) < 90 -> "Está muy pegado al módem. Sepáralo un metro."; s > -20 -> "Va bien, aunque está muy pegado. Con un metro de separación queda mejor."; x != null && x < 60 && s < -70 -> "Acércalo o ponlo más alto."; x != null && x < 60 -> "Quita lo que tenga enfrente o cambia las antenas."; else -> "Muévelo despacio y busca que suba." })
    }
    private fun mide() { if (midiendo > 0 || Motor.estado.fase != Fase.EN_LINEA) return; base = Cuenta.ahora(); senales.clear(); midiendo = SystemClock.elapsedRealtime(); vibrarSuave(context) }
    private fun termina(c: Cuenta) {
        val x = Rinde.de(c); if (x == null) { Toast.makeText(context, "No alcancé a medir. Inténtalo otra vez", Toast.LENGTH_SHORT).show(); return }; vibrarSuave(context); val s = senales.sorted().let { if (it.isEmpty()) Motor.estado.senal else it[it.size / 2] }
        Hoja(context, "Aquí rinde $x de 100") { h -> fun pon(n: String) { h.dismiss(); val l = leer().filter { it.nombre != n } + Lugar(n, x, c.llega ?: 0, c.baja ?: 0, s, System.currentTimeMillis()); guardar(l); pintaLista(); val m = l.maxByOrNull { it.rinde }!!; if (m.nombre == n && l.size > 1) Toast.makeText(context, "Este es el mejor hasta ahora", Toast.LENGTH_SHORT).show() }
            addView(context.nota("¿Dónde lo tienes?"), medidas(TODO, JUSTO, arriba = dp(4))); listOf("Junto al módem", "En la mesa", "En la ventana", "Con el cable").chunked(2).forEach { q -> addView(context.fila { q.forEachIndexed { i, n -> addView(context.boton(n) { pon(n) }, medidas(0, dp(50), 1f, izq = if (i == 0) 0 else dp(5), der = if (i == 0) dp(5) else 0)) } }, medidas(TODO, JUSTO, arriba = dp(10))) }
            val n = context.campo("Otro lugar…"); addView(n, medidas(TODO, JUSTO, arriba = dp(14))); addView(context.boton("Guardar", true) { pon(n.text.toString().trim().take(30).ifEmpty { "Lugar ${leer().size + 1}" }) }, medidas(TODO, dp(52), arriba = dp(12))) }
    }
    private fun clave() = "lugares_${Motor.estado.red}"
    private fun leer(): List<Lugar> = runCatching { JSONArray(Mem.s(clave()) ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Lugar(o.getString("n"), o.getInt("r"), o.getInt("l"), o.getInt("b"), o.getInt("s"), o.getLong("t")) } } } }.getOrDefault(emptyList())
    private fun guardar(l: List<Lugar>) = Mem.pon(clave(), JSONArray().apply { l.takeLast(20).forEach { put(JSONObject().put("n", it.nombre).put("r", it.rinde).put("l", it.llega).put("b", it.baja).put("s", it.senal).put("t", it.t)) } }.toString())
    private fun pintaLista() {
        val c = context; lista.vaciar(); val l = leer().sortedByDescending { it.rinde }; if (l.isEmpty()) return
        lista.addView(c.texto(if (l.size == 1) "Tu primer lugar" else "Gana: ${l[0].nombre.replaceFirstChar(Char::lowercase)}", 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(24), abajo = dp(10), izq = dp(4)))
        lista.addView(c.tarjeta { l.forEach { x -> addView(c.fila { setPadding(dp(18), dp(9), dp(4), dp(9)); addView(c.columna { addView(c.fila { addView(c.texto(x.nombre, 15f, Color.TEXTO, true), medidas(0, JUSTO, 1f, der = dp(8))); addView(c.texto("${x.rinde}", 16f, Rinde.color(x.rinde), true).apply { fontFeatureSettings = "tnum" }) }); addView(BarraUso(c).apply { poner(x.rinde / 100f, Rinde.color(x.rinde)) }, medidas(TODO, dp(5), arriba = dp(6))); addView(c.texto("${x.senal} dBm · llega ${x.llega} % · a ${x.baja} Mbps", 13f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }, medidas(TODO, JUSTO, arriba = dp(5))) }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_cruz, Color.SUAVE).apply { setPadding(dp(13), dp(13), dp(13), dp(13)); contentDescription = "Borrar ${x.nombre}"; tocable(0, 24) { guardar(leer().filter { it.nombre != x.nombre }); pintaLista() } }, medidas(dp(48), dp(48))) }) } })
    }
}

// ------------------------------------------------------------------ Salud
/** Lo que dicen los exámenes y el registro de cada minuto sobre cómo va el adaptador con el tiempo. */
object Salud {
    class Parte(val titulo: String, val dato: String, val grado: Int)          // 0 bien, 1 ojo, 2 mal
    class Informe(val titulo: String, val nota: String, val grado: Int, val partes: List<Parte>)
    private fun medio(v: List<Float>) = v.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
    /** Cuánto cambió un dato entre las pruebas de antes y las más nuevas. */
    private fun cambio(v: List<Archivo>, k: String): Pair<Float, Float>? { val x = v.sortedBy { it.desde }.mapNotNull { Pruebas.num(it, k) }; if (x.size < 4) return null; val n = (x.size / 3).coerceIn(1, 3).let { if (x.size >= 6) maxOf(it, 2) else it }; return medio(x.take(n))!! to medio(x.takeLast(n))!! }
    fun ver(v: List<Archivo>, ratos: List<Calidad.Rato>, trabas: Int): Informe? {
        val con = v.filter { Pruebas.num(it, "Llega al módem") != null }; val r = ratos.filter { it.llega >= 0 }; if (con.isEmpty() && r.size < 5 && trabas == 0) return null
        val p = ArrayList<Parte>()
        val llega = medio(con.sortedByDescending { it.desde }.take(3).mapNotNull { Pruebas.num(it, "Llega al módem") }); if (llega != null) p += Parte("Envíos que llegan a la primera", "${llega.toInt()} %", if (llega >= 85) 0 else if (llega >= 65) 1 else 2)
        if (r.size >= 5) medio(r.takeLast(300).map { it.llega.toFloat() })!!.let { p += Parte("Lo mismo, usándolo a diario", "${it.toInt()} %", if (it >= 80) 0 else if (it >= 60) 1 else 2) }
        cambio(con, "Llega al módem")?.let { (a, b) -> p += Parte("Contra tus primeras pruebas", if (kotlin.math.abs(b - a) < 5) "Sigue igual" else if (b > a) "Mejoró ${(b - a).toInt()} puntos" else "Bajó ${(a - b).toInt()} puntos", if (a - b >= 15) 2 else if (a - b >= 8) 1 else 0) }
        val usb = v.maxByOrNull { it.desde }?.let { Pruebas.dato(it, "Conexión USB") }; if (usb != null) p += Parte("Conexión USB", usb, if ("lento" in usb) 2 else 0)
        // Con y sin cable, en el mismo aparato: así se nota si el malo es el cable
        val pares = con.filter { Pruebas.equipo(it) != null }.groupBy { Pruebas.equipo(it)!! }.values.mapNotNull { g -> val c = medio(g.filter { Pruebas.cable(it) }.mapNotNull { Pruebas.num(it, "Llega al módem") }); val s = medio(g.filter { !Pruebas.cable(it) }.mapNotNull { Pruebas.num(it, "Llega al módem") }); if (c != null && s != null) c - s else null }
        val cable = medio(pares); if (cable != null) p += Parte("El cable", if (cable > -6) "No estorba" else "Con él llegan ${(-cable).toInt()} puntos menos", if (cable > -6) 0 else if (cable > -15) 1 else 2)
        p += Parte("Veces que se trabó en 30 días", if (trabas == 0) "Ninguna" else "$trabas", if (trabas <= 1) 0 else if (trabas <= 5) 1 else 2)
        val g = p.maxOf { it.grado }; val malo = p.first { it.grado == g }
        val (t, n) = when { g == 0 -> "Está sano" to "Nada indica que se esté desgastando."; malo.titulo == "El cable" -> (if (g == 2) "Cambia el cable" else "Ojo con el cable") to "Sin el cable le va mejor. Prueba con otro, de preferencia corto."; malo.titulo.startsWith("Veces") -> "Se está trabando" to "Puede ser calor, el cable o poca corriente del puerto. Prueba sin cable y con buena ventilación."; malo.titulo.startsWith("Contra") -> "Ha ido bajando" to "Compara en el mismo lugar y a la misma distancia antes de culpar al adaptador."; else -> (if (g == 2) "Le está costando" else "Regular") to "Puede ser el lugar y no el adaptador. Prueba «El mejor lugar» y repite el examen." }
        return Informe(t, n, g, p)
    }
}
@SuppressLint("SetTextI18n", "ViewConstructor")
class SaludPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Salud del adaptador", casa::cerrar) {
    private val l = c.columna()
    init { cuerpo.addView(l, medidas(TODO, JUSTO)) }
    override fun alMostrar() { val t = System.currentTimeMillis(); thread { val v = runCatching { Archivos.deTipo(Archivos.CHIP) }.getOrDefault(emptyList()); val r = Calidad.leer(desde = t - 30 * 86_400_000L); val n = Trabas.en(30); post { pinta(v, r, n) } } }
    private fun pinta(v: List<Archivo>, r: List<Calidad.Rato>, trabas: Int) {
        val c = context; l.vaciar(); val i = Salud.ver(v, r, trabas); val col = if (i == null) Color.SUAVE else listOf(Color.BIEN, Color.AMBAR, Color.ROJO)[i.grado]
        l.addView(c.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(8), dp(22), dp(8), dp(6)); addView(c.icono(R.drawable.ic_pulso, col, 40).apply { background = placa(col and 0xFFFFFF or (0x22 shl 24), dp(44).toFloat()); setPadding(dp(22), dp(22), dp(22), dp(22)) }, medidas(dp(88), dp(88))); addView(c.texto(i?.titulo ?: "Todavía no sé cómo está", 24f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(16))); addView(c.texto(i?.nota ?: "Haz un examen del chip y lo comparo con los que hagas después. También aprendo solo mientras usas el adaptador.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(6))) })
        if (i != null) l.addView(c.tarjeta { i.partes.forEach { addView(c.renglon(it.titulo, it.dato, listOf(Color.BIEN, Color.AMBAR, Color.ROJO)[it.grado])) } }, medidas(TODO, JUSTO, arriba = dp(18)))
        val e = v.sortedBy { it.desde }.mapNotNull { a -> Pruebas.num(a, "Llega al módem")?.let { a to it } }.takeLast(24)
        if (e.size > 2) { l.addView(c.texto("Tus pruebas, de la más vieja a la más nueva", 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(24), abajo = dp(10), izq = dp(4))); val num = c.nota("Toca una barra"); val g = GraficaView(c) { k -> num.text = if (k == null) "Envíos que llegan a la primera. Toca una barra." else "${e[k].first.nombre}: ${e[k].second.toInt()} %, el ${horaCorta(SimpleDateFormat("d MMM, h:mm a", Locale("es", "MX")).format(Date(e[k].first.desde))).replace(".", "")}" }; g.poner(listOf(GraficaView.Traza(e.map { it.second }.toFloatArray(), Color.VERDE)), true, 0f, rotulo = { "${it.toInt()} %" }) { null }; l.addView(c.tarjeta { setPadding(dp(14), dp(14), dp(14), dp(12)); addView(g, medidas(TODO, dp(160))); addView(num, medidas(TODO, JUSTO, arriba = dp(8))) }) }
        l.addView(c.boton(if (v.isEmpty()) "Hacer un examen" else "Hacer otro examen", i == null) { casa.abrir(ExamenPagina(c, casa)) }, medidas(TODO, dp(54), arriba = dp(16))); l.addView(c.nota("Para que la comparación sea justa, haz los exámenes en el mismo lugar y con la misma red."), medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))); l.enCascada()
    }
}
