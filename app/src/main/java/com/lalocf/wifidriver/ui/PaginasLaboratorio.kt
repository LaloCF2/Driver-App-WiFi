package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Equipos
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sin

private val MX = Locale("es", "MX")
private fun hora(t: Long, seg: Boolean = false) = horaCorta(SimpleDateFormat(if (seg) "h:mm:ss a" else "h:mm a", MX).format(Date(t)))
private fun Context.dice(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
private fun enLinea() = Motor.estado.fase == Fase.EN_LINEA
private fun Int.claro(a: Int) = this and 0xFFFFFF or (a.coerceIn(0, 255) shl 24)
/** El número grande de arriba y su explicación. */
private fun Context.cifra(tam: Float = 46f) = texto("", tam, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; includeFontPadding = false }
private fun Context.bajo() = texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
fun compartirTexto(c: Context, s: String, t: String = "Compartir") { runCatching { c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s), t)) } }

/** Para escoger una sola app. Primero las que están usando internet. */
@SuppressLint("ViewConstructor")
class EligeUna(c: Context, casa: Anfitrion, titulo: String, nota: String, private val f: (ApplicationInfo, AppVista) -> Unit) : Pagina(c, titulo, casa::cerrar) {
    init { if (nota.isNotEmpty()) parrafo(nota, 4); val l = c.columna(); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); l.addView(c.texto("Buscando tus apps…", 15f, Color.SUAVE))
        thread { val u = runCatching { Motor.gastos().associate { it.uid to it.porSegundo * 1000 + (it.bajada + it.subida) / 1000 } }.getOrDefault(emptyMap()); val a = Apps.instaladas(c).map { it to Apps.vista(c, it) }.sortedWith(compareByDescending<Pair<ApplicationInfo, AppVista>> { u[it.first.uid] ?: 0L }.thenBy { it.second.nombre.lowercase() })
            post { l.vaciar(); l.addView(c.tarjeta { a.forEach { (i, v) -> addView(c.fila { setPadding(dp(16), dp(10), dp(14), dp(10)); minimumHeight = dp(58); addView(iconoApp(c, v.icono), medidas(dp(34), dp(34), der = dp(14))); addView(c.columna { addView(c.texto(v.nombre, 16f).apply { maxLines = 1 }); if ((u[i.uid] ?: 0L) > 0) addView(c.texto("Está usando internet", 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_sigue, Color.SUAVE, 20)); tocable(0, 14) { f(i, v) } }) } }) } } }
}

// ------------------------------------------------------------------ 117. Puerta a tu casa
@SuppressLint("ViewConstructor", "SetTextI18n")
class PuertaPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Puerta a tu casa", casa, 1000) {
    private val num = c.cifra(34f); private val sub = c.bajo(); private val botones = c.fila(); private val gente = c.renglon("Conectados ahora", "—"); private val fuera = c.renglon("Puerto de afuera", "—"); private val dentro = c.renglon("Llega a este puerto", "—")
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(20))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(8)))
        botones.addView(c.boton("Copiar", true) { Puerta.direccion()?.let { (a, p) -> copiar(c, "Dirección", "$a:$p") } }, medidas(0, dp(50), 1f, der = dp(5))); botones.addView(c.boton("Mandar a mis amigos") { Puerta.direccion()?.let { (a, p) -> compartirTexto(c, Invitacion.texto("$a:$p")); Invitacion.mandada = "$a:$p" } }, medidas(0, dp(50), 1f, izq = dp(5))); cuerpo.addView(botones, medidas(TODO, JUSTO, arriba = dp(16)))
        tarjeta(16) { addView(c.interruptor("Abrir la puerta", "Mientras esté prendida, quien tenga la dirección puede tocar a este puerto de tu teléfono, y a ninguno más.", Puerta.encendida) { Puerta.encendida = it; latido() }); addView(dentro); addView(fuera); addView(gente) }
        seccion("¿Para qué la quieres?"); tarjeta { Puerta.USOS.forEach { u -> addView(c.opcion(if (u.puerto == 8080) R.drawable.ic_mundo else R.drawable.ic_juego, u.nombre, "${u.nota} · puerto ${u.puerto}") { Puerta.local = u.puerto; vibrarSuave(c); latido() }) }; addView(c.opcion(R.drawable.ic_llave, "Otro puerto", "El que use tu servidor") { otro() }) }
        seccion("Lo que hace falta"); parrafo("1.  Proton de paga, porque el gratis no presta puertos.\n2.  Al crear el archivo en su página, prende «NAT-PMP» y escoge un servidor con flechas (P2P).\n3.  Tu servidor de Minecraft prendido en este mismo teléfono.\n4.  Proton conectado aquí.", 0, Color.TEXTO)
        tarjeta(14) { addView(c.opcion(R.drawable.ic_llave, "Abrir Proton", "Agregar o prender un servidor") { casa.abrir(VpnPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_qr, "Invitación a Minecraft", "Un código que agrega tu servidor solo") { casa.abrir(InvitaPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_persona, "Portero", "Quién entra, y a qué horas abre") { casa.abrir(PorteroPagina(c, casa)) }) }
        parrafo("Proton puede cambiarte el número cuando se reconecta; si pasa, te aviso. Tus amigos ven la dirección de Proton, no la de tu casa. Cierra la puerta cuando acaben de jugar.", 14).textSize = 14f
    }
    private fun otro() = Hoja(context, "¿Qué puerto usa?", true) { h -> val e = context.campo("19132", "${Puerta.local}").apply { inputType = InputType.TYPE_CLASS_NUMBER }; addView(e, medidas(TODO, JUSTO, arriba = dp(12))); addView(context.boton("Guardar", true) { val n = e.text.toString().toIntOrNull(); if (n == null || n !in 1..65535) context.dice("Va de 1 a 65535") else { Puerta.local = n; h.dismiss(); latido() } }, medidas(TODO, dp(50), arriba = dp(14))) }
    override fun latido() {
        val d = Puerta.direccion(); num.di(if (!Puerta.encendida) "Cerrada" else if (d != null) "${d.first}:${d.second}" else if (Puerta.publico > 0) "Puerto ${Puerta.publico}" else "Abriendo…"); num.setTextColor(if (Puerta.publico > 0) Color.BIEN else Color.TEXTO)
        sub.di(if (!Puerta.encendida) "Que tus amigos entren a tu servidor aunque tu módem no deje abrir puertos." else if (d != null) "Abierta. Mándales esta dirección." else Puerta.dice.ifEmpty { if (Puerta.publico > 0) "Abierta. Falta saber tu dirección de afuera." else "Pidiéndole un puerto a tu VPN…" }); sub.setTextColor(if (Puerta.encendida && Puerta.dice.isNotEmpty()) Color.AMBAR else Color.SUAVE)
        botones.visibility = if (d != null) VISIBLE else GONE; dentro.dato.di("${Puerta.local}" + (Puerta.USOS.firstOrNull { it.puerto == Puerta.local }?.let { " · ${it.nombre}" } ?: "")); fuera.dato.di(if (Puerta.publico > 0) "${Puerta.publico}" else "—"); gente.dato.di(if (Puerta.publico > 0) "${Puerta.dentro}" else "—")
    }
}

// ------------------------------------------------------------------ 121. Sentir movimiento
/** Ondas que salen del módem. Quietas van parejas y verdes; cuando algo se mueve se agitan y cambian de color. */
@SuppressLint("ViewConstructor")
class OndasView(c: Context) : View(c) {
    private var nivel = 0f; private var ve = 0f; private var prendida = false; private var sube = false; private var t = 0f; private var antes = 0L; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = Path()
    /** [n]: 1 es justo donde se considera movimiento. */
    fun poner(n: Float, on: Boolean, alto: Boolean) { nivel = n.coerceIn(0f, 2.5f); prendida = on; sube = alto; invalidate() }
    override fun onDraw(cv: Canvas) {
        val ya = android.os.SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceIn(0f, .05f); antes = ya; val anima = ValueAnimator.areAnimatorsEnabled(); if (anima) t += dt; ve += (nivel - ve) * if (anima) .08f else 1f
        val x = width / 2f; val y = height / 2f; val u = minOf(width, height) / 2f - dp(6); val col = if (!prendida) Color.LINEA else if (sube) Color.AMBAR else Color.VERDE
        for (k in 0 until 5) {
            val f = if (prendida) ((t * .22f + k / 5f) % 1f) else (k + 1) / 5f; val radio = u * (.18f + .82f * f); val a = if (prendida) ((1 - f) * 210).toInt() else 120; val brinca = if (prendida) dp(9) * ve * (.35f + f) else 0f
            r.reset(); val n = 72; for (i in 0..n) { val g = i * 6.2832f / n; val q = radio + brinca * sin(g * 5 + t * 5 + k) * sin(g * 3 - t * 3.1f + k * 2); val px = x + q * kotlin.math.cos(g); val py = y + q * sin(g); if (i == 0) r.moveTo(px, py) else r.lineTo(px, py) }; r.close()
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat() * (1.4f - f * .6f); p.color = col.claro(a); cv.drawPath(r, p)
        }
        p.style = Paint.Style.FILL; p.color = col.claro(if (prendida) 0x30 else 0x20); cv.drawCircle(x, y, u * .2f, p); p.color = if (prendida) col else Color.SUAVE; cv.drawCircle(x, y, u * .085f, p)
        if (isShown && anima && (prendida || abs(nivel - ve) > .01f)) postInvalidateOnAnimation()
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class MovimientoPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Sentir movimiento", casa, 200) {
    private val o = OndasView(c); private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val sub = c.bajo(); private val linea = LineaView(c, 240, 0f, null, 2f) { "%.1f dB".format(it) }; private val l = c.columna(); private var visto = -1; private val barra = BarraUso(c)
    init {
        fijar(o, 220); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(barra, medidas(TODO, dp(4), arriba = dp(12), izq = dp(24), der = dp(24)))
        tarjeta(14) { addView(c.interruptor("Sentir movimiento", "Gasta un poco más de pila: le habla al módem muchas veces por segundo.", Movimiento.encendido) { Movimiento.encendido = it; latido() }); addView(c.interruptor("Avisarme", "Una notificación cuando algo se mueva, cada minuto como mucho.", Movimiento.avisar) { Movimiento.avisar = it }); addView(c.eleccion("Qué tan sensible", "", listOf("Poca", "Normal", "Mucha"), Movimiento.sensible) { Movimiento.sensible = it }) }
        tarjeta(12) { setPadding(dp(14), dp(12), dp(14), dp(12)); addView(linea, medidas(TODO, dp(110))) }
        cuerpo.addView(c.boton("Aprender otra vez con todo quieto") { if (!Movimiento.corre) c.dice("Primero préndelo, con el adaptador conectado") else { Movimiento.aprender(); vibrarSuave(c) } }, medidas(TODO, dp(50), arriba = dp(12)))
        seccion("Lo que sintió"); cuerpo.addView(l, medidas(TODO, JUSTO))
        seccion("Cómo usarlo"); parrafo("Deja el adaptador y el módem quietos, uno a cada lado de donde quieras sentir. Sal del cuarto los primeros 20 segundos, para que aprenda cómo se ve vacío.")
        parrafo("No hay cámara ni micrófono. Solo mide cuánto brinca la fuerza con la que llega tu propio módem cuando alguien pasa en medio. También lo mueven una mascota, un ventilador o mover el teléfono. Son pistas, no pruebas: no sirve como alarma.", 10).textSize = 14f
    }
    override fun latido() {
        val on = Movimiento.corre; val m = Movimiento; val listo = m.normal > 0; o.poner(if (listo) m.brinca / m.umbral else .1f, on, m.ahora)
        titulo.di(when { !m.encendido -> "Apagado"; !on -> "Conecta el adaptador"; !listo -> "Aprendiendo tu cuarto"; m.ahora -> "Algo se mueve"; else -> "Todo quieto" }); titulo.setTextColor(if (on && m.ahora) Color.AMBAR else if (on && listo) Color.BIEN else Color.TEXTO)
        sub.di(when { !m.encendido -> "Nota si alguien pasa entre tu módem y el adaptador."; !on -> "Hace falta estar en línea con el módem de tu casa."; m.paquetes < 8 -> "Llegan pocas señales del módem, espera un momento."; !listo -> "No te muevas, ya casi."; else -> "Brinca %.1f dB; avisa desde %.1f".format(m.brinca, m.umbral) })
        barra.visibility = if (on && !listo) VISIBLE else INVISIBLE; barra.poner(m.aprendiendo, Color.VERDE); val u = m.umbral; linea.poner(LineaView.Trazo(m.serie.ultimos(240), if (m.ahora) Color.AMBAR else Color.VERDE), LineaView.Trazo(FloatArray(if (listo) 240 else 0) { u }, Color.SUAVE, false))
        if (visto != m.pasos.size) { visto = m.pasos.size; l.vaciar(); if (visto == 0) l.addView(context.nota("Todavía nada."), medidas(TODO, JUSTO, izq = dp(4))) else l.addView(context.tarjeta { m.pasos.take(20).forEach { addView(context.renglon(hora(it.cuando, true), "${"%.1f".format(it.fuerza)} veces lo normal")) } }) }
    }
}

// ------------------------------------------------------------------ 122. Regresar el tiempo
/** Cinco minutos en una tira. Se arrastra el dedo para regresar a cualquier segundo. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class TiempoView(c: Context, private val alMover: (Int) -> Unit) : View(c) {
    private var v: List<Rebobina.Momento> = emptyList(); var puesto = 0; private set; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = Path(); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.SUAVE; textSize = resources.displayMetrics.scaledDensity * 12f; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    init { isFocusable = true; contentDescription = "Los últimos cinco minutos. Arrastra para escoger el segundo" }
    fun poner(x: List<Rebobina.Momento>, k: Int) { v = x; puesto = k.coerceIn(0, maxOf(0, x.size - 1)); invalidate() }
    private fun ir(k: Int) { val n = k.coerceIn(0, maxOf(0, v.size - 1)); if (n != puesto) { puesto = n; performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); invalidate(); alMover(n) } }
    fun paso(n: Int) = ir(puesto + n)
    private var x0 = 0f; private var y0 = 0f; private var mia = false; private val poco = android.view.ViewConfiguration.get(c).scaledTouchSlop
    /** De lado mueve el tiempo; hacia arriba o abajo la página se sigue deslizando. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (v.size < 2) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; mia = false }
            MotionEvent.ACTION_MOVE -> { if (!mia && abs(e.x - x0) > poco && abs(e.x - x0) > abs(e.y - y0)) { mia = true; parent?.requestDisallowInterceptTouchEvent(true) }; if (mia) ir((e.x / width * (v.size - 1)).toInt()) }
            MotionEvent.ACTION_UP -> if (!mia && abs(e.y - y0) < poco) { performClick(); ir((e.x / width * (v.size - 1)).toInt()) }
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onDraw(cv: Canvas) {
        if (v.size < 2) { t.textAlign = Paint.Align.CENTER; cv.drawText("Juntando los primeros segundos…", width / 2f, height / 2f, t); return }
        val arr = t.textSize + dp(10); val medio = height * .6f; val aba = height - t.textSize - dp(8); val w = width.toFloat(); val techo = maxOf(120f, v.maxOf { it.internet ?: 0f }.coerceAtMost(900f)); val cap = maxOf(v.maxOf { it.baja + it.telefono }, 125_000L).toFloat(); fun x(i: Int): Float { return i * w / (v.size - 1) }
        // abajo la bajada, arriba el ping: cuando la de abajo se llena, la de arriba brinca
        r.reset(); r.moveTo(0f, aba); v.forEachIndexed { i, m -> r.lineTo(x(i), aba - (m.baja + m.telefono) / cap * (aba - medio - dp(6))) }; r.lineTo(w, aba); r.close(); p.style = Paint.Style.FILL; p.color = PALETA[0].claro(0x66); cv.drawPath(r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.strokeJoin = Paint.Join.ROUND; var ant: Float? = null; v.forEachIndexed { i, m -> val y = m.internet?.let { medio - (it / techo).coerceAtMost(1f) * (medio - arr) }; if (y == null) { p.color = Color.ROJO.claro(0x55); cv.drawRect(x(i) - 1, arr, x(i) + 1, medio, p) } else { ant?.let { a -> p.color = colorPing(m.internet); cv.drawLine(x(i - 1), a, x(i), y, p) } }; ant = y }
        t.textAlign = Paint.Align.LEFT; cv.drawText("Ping, hasta ${techo.toInt()} ms", 0f, t.textSize, t); cv.drawText("hace ${tiempo(v.size.toLong())}", 0f, height.toFloat() - dp(2), t); t.textAlign = Paint.Align.RIGHT; cv.drawText("Bajada, hasta ${velocidad(cap.toLong())}", w, t.textSize, t); cv.drawText("ahora", w, height.toFloat() - dp(2), t)
        val k = x(puesto); p.color = Color.TEXTO; cv.drawLine(k, arr, k, aba, p); p.style = Paint.Style.FILL; cv.drawCircle(k, arr, dp(6).toFloat(), p); cv.drawCircle(k, aba, dp(4).toFloat(), p)
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class RebobinaPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Regresar el tiempo", casa, 1000) {
    private var v: List<Rebobina.Momento> = emptyList(); private var fijo = false; private val hora = c.cifra(34f); private val porque = c.texto("", 16f).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }; private val apps = c.columna(); private val tira = TiempoView(c) { fijo = true; detalle(it) }
    private val m1 = c.renglon("Ping al módem", "—"); private val m2 = c.renglon("Ping a internet", "—"); private val m3 = c.renglon("Bajaba", "—"); private val m4 = c.renglon("Subía", "—"); private val m5 = c.renglon("Señal", "—"); private val parar: TextView
    private fun nombre(u: Int) = Apps.de(context, u).nombre
    init {
        cuerpo.addView(hora, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(porque, medidas(TODO, JUSTO, arriba = dp(6)))
        cuerpo.addView(c.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(12)); addView(tira, medidas(TODO, dp(200))) }, medidas(TODO, JUSTO, arriba = dp(14)))
        cuerpo.addView(c.fila { addView(c.boton("− 1 s") { fijo = true; tira.paso(-1) }, medidas(0, dp(48), 1f, der = dp(4))); addView(c.boton("El peor", true) { if (v.size > 5) { fijo = true; val k = Rebobina.peor(v); tira.poner(v, k); detalle(k) } }, medidas(0, dp(48), 1.3f, izq = dp(4), der = dp(4))); addView(c.boton("+ 1 s") { fijo = true; tira.paso(1) }, medidas(0, dp(48), 1f, izq = dp(4))) }, medidas(TODO, JUSTO, arriba = dp(10)))
        parar = c.enlace("Pausar aquí") { fijo = !fijo; latido() }; cuerpo.addView(parar, medidas(TODO, JUSTO))
        tarjeta(4) { addView(m1); addView(m2); addView(m3); addView(m4); addView(m5) }; cuerpo.addView(apps, medidas(TODO, JUSTO))
        cuerpo.addView(c.boton("Guardar estos cinco minutos") { if (v.size < 10) c.dice("Todavía hay muy poco") else { Rebobina.guardar(v, tira.puesto, ::nombre); vibrarSuave(c); c.dice("Guardado en Mis investigaciones") } }, medidas(TODO, dp(50), arriba = dp(14)))
        tarjeta(14) { addView(c.interruptor("Ir guardando los últimos cinco minutos", "Solo viven en la memoria del teléfono y se van borrando solos.", Rebobina.encendido) { Rebobina.encendido = it; fijo = false; latido() }) }
        parrafo("¿Hubo lag hace rato? Abre aquí y arrastra hasta ese segundo: dice qué app estaba usando internet y si la culpa fue del Wi-Fi, de tu línea o de una descarga.", 14).textSize = 14f
    }
    override fun latido() {
        if (!fijo) v = Rebobina.todos(); parar.di(if (fijo) "Seguir en vivo" else "Pausar aquí"); parar.visibility = if (v.size > 1) VISIBLE else GONE
        if (v.size < 2) { hora.di(if (Rebobina.encendido) "Empezando" else "Apagado"); porque.di(if (!Rebobina.encendido) "Préndelo abajo para que empiece a recordar." else if (!enLinea()) "Conecta el adaptador a una red." else "En unos segundos ya hay algo que ver."); tira.poner(v, 0); return }
        if (!fijo) { tira.poner(v, v.size - 1); detalle(v.size - 1) }
    }
    private fun detalle(i: Int) {
        val m = v.getOrNull(i) ?: return; hora.di(hora(m.cuando, true)); val s = Rebobina.porque(v, i, ::nombre); porque.di(s); porque.setTextColor(if (s.startsWith("Aquí todo")) Color.SUAVE else Color.AMBAR); m1.dato.di(mseg(m.modem)); m1.dato.setTextColor(colorPing(m.modem?.times(1.5f))); m2.dato.di(mseg(m.internet)); m2.dato.setTextColor(colorPing(m.internet)); m3.dato.di(velocidad(m.baja + m.telefono)); m4.dato.di(velocidad(m.sube)); m5.dato.di("${m.senal} dBm")
        apps.vaciar(); if (m.apps.isNotEmpty()) apps.addView(context.tarjeta { val mas = m.apps.maxOf { it.ps }.toFloat(); m.apps.forEach { a -> val q = Apps.de(context, a.uid); addView(context.fila { setPadding(dp(16), dp(8), dp(18), dp(8)); addView(iconoApp(context, q.icono), medidas(dp(28), dp(28), der = dp(12))); addView(context.columna { addView(context.fila { addView(context.texto(q.nombre, 15f).apply { maxLines = 1 }, medidas(0, JUSTO, 1f)); addView(context.texto(velocidad(a.ps), 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }) }); addView(BarraUso(context).apply { poner(a.ps / mas, Color.VERDE) }, medidas(TODO, dp(3), arriba = dp(5))) }, medidas(0, JUSTO, 1f)) }) } }, medidas(TODO, JUSTO, arriba = dp(10)))
    }
}

// ------------------------------------------------------------------ 123. Expediente
@SuppressLint("ViewConstructor", "SetTextI18n")
class ExpedientePagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Expediente de una app", casa, 500) {
    private val num = c.cifra(); private val sub = c.bajo(); private val barra = BarraUso(c); private val linea = LineaView(c, 60, 0f, null, 50f) { velocidad((it * 125).toLong()) }; private val caja = c.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12)); addView(linea, medidas(TODO, dp(110))); visibility = GONE }; private val r = c.columna(); private val b: TextView; private var quien = ""; private var listo: Expediente.Informe? = null
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(16))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(barra, medidas(TODO, dp(4), arriba = dp(14), izq = dp(24), der = dp(24))); cuerpo.addView(caja, medidas(TODO, JUSTO, arriba = dp(14)))
        b = c.boton("Escoger una app", true) { if (Expediente.corre) { Expediente.parar(); latido() } else escoge() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(r, medidas(TODO, JUSTO))
        parrafo("Úsala durante ese minuto para que se vea lo que hace. Se cuentan los sitios con los que habla y cuánto les manda; lo que dicen va cifrado y nadie lo lee, tampoco esta app. Solo se ve lo que pasa por WiFi Driver.", 16).textSize = 14f
    }
    private fun escoge() { if (!Vpn.hayTubo && FiltroService.actual == null) { context.dice("Conecta el adaptador a una red, o prende el bloqueo de anuncios"); return }
        casa.abrir(EligeUna(context, casa, "¿De cuál app?", "") { i, v -> casa.cerrar(); quien = v.nombre; listo = null; r.vaciar(); Expediente.empezar(context.applicationContext, i.uid, v.nombre) { x -> if (isAttachedToWindow) { listo = x; muestra(x) } }; context.packageManager.getLaunchIntentForPackage(i.packageName)?.let { s -> Hoja(context, "Ya estoy mirando a ${v.nombre}") { h -> addView(context.nota("Ábrela y úsala un minuto como siempre. Luego regresa."), medidas(TODO, JUSTO, arriba = dp(6))); addView(context.boton("Abrir ${v.nombre}", true) { h.dismiss(); runCatching { context.startActivity(s) } }, medidas(TODO, dp(52), arriba = dp(16))); addView(context.enlace("Me quedo aquí") { h.dismiss() }, medidas(TODO, JUSTO)) } }; latido() }) }
    override fun latido() {
        val va = Expediente.corre; val x = listo; num.di(if (va) "${60 - Expediente.va}" else if (x != null) "${x.sitios.size}" else "1 min"); sub.di(if (va) "segundos mirando a $quien" else if (x != null) (if (x.sitios.size == 1) "sitio contactó ${x.app}" else "sitios contactó ${x.app}") else "Con quién habla una app, en qué países y cuánto manda"); b.di(if (va) "Cancelar" else if (x != null) "Mirar otra app" else "Escoger una app"); barra.visibility = if (va) VISIBLE else INVISIBLE; barra.poner(Expediente.va / 60f, Color.VERDE); caja.visibility = if (va || x != null) VISIBLE else GONE
        if (va) synchronized(Expediente.curvaSube) { linea.poner(LineaView.Trazo(Expediente.curvaBaja.toFloatArray(), Color.VERDE), LineaView.Trazo(Expediente.curvaSube.toFloatArray(), PALETA[0])) }
    }
    private fun muestra(x: Expediente.Informe) {
        val c = context; r.vaciar(); latido(); vibrarSuave(c); linea.poner(LineaView.Trazo(x.baja, Color.VERDE), LineaView.Trazo(x.sube, PALETA[0])); if (x.sitios.isEmpty()) { r.addView(c.nota("En ese minuto no se conectó a nada. Ábrela y repite."), medidas(TODO, JUSTO, arriba = dp(14), izq = dp(4))); return }
        val t = x.rastrean.size; val cl = x.claro; val (a, n, col) = when { cl > 20_000 -> Triple("Manda cosas sin cifrar", "${tamano(cl)} fueron en claro: quien esté en tu misma red podría leerlos. Evita usarla en redes públicas sin VPN.", Color.AMBAR); x.subio > x.bajo * 2 && x.subio > 500_000 -> Triple("Manda más de lo que recibe", "Subió ${tamano(x.subio)} y bajó ${tamano(x.bajo)}. Si no estabas mandando fotos o videos, échale un ojo.", Color.AMBAR); t > 0 -> Triple("Habla con ${if (t == 1) "1 rastreador" else "$t rastreadores"}", "Son sitios de anuncios o de medir lo que haces. El bloqueo de anuncios los corta.", Color.AMBAR); else -> Triple("No vi nada raro", (if (cl > 0) "Casi todo fue cifrado" else "Todo fue cifrado") + ", y a sitios que no están en las listas de rastreo.", Color.BIEN) }
        r.addView(c.columna { background = placa(Color.PIEZA, dp(20).toFloat(), if (col == Color.BIEN) Color.VERDE else Color.LINEA, dp(1)); setPadding(dp(18), dp(16), dp(18), dp(16)); addView(c.texto(a, 19f, col, true)); addView(c.nota(n), medidas(TODO, JUSTO, arriba = dp(4))) }, medidas(TODO, JUSTO, arriba = dp(16)))
        r.addView(c.tarjeta { addView(c.renglon("Mandó", tamano(x.subio), PALETA[0])); addView(c.renglon("Recibió", tamano(x.bajo), Color.VERDE)); addView(c.renglon("Sin cifrar", if (cl > 0) tamano(cl) else "Nada", if (cl > 0) Color.AMBAR else Color.BIEN)); addView(c.renglon("Rastreadores y anuncios", "$t")) }, medidas(TODO, JUSTO, arriba = dp(10)))
        fun sec(s: String) = r.addView(c.texto(s, 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(24), abajo = dp(10), izq = dp(4)))
        val p = x.paises; if (p.isNotEmpty()) { sec("En qué países"); val mas = p[0].second.toFloat(); r.addView(c.tarjeta { p.take(8).forEach { (q, k) -> addView(c.columna { setPadding(dp(18), dp(8), dp(18), dp(8)); addView(c.fila { addView(c.texto(q, 15f), medidas(0, JUSTO, 1f)); addView(c.texto(tamano(k), 14f, Color.SUAVE)) }); addView(BarraUso(c).apply { poner(k / mas, Color.VERDE) }, medidas(TODO, dp(3), arriba = dp(5))) }) } }) }
        sec("Con quién habló"); r.addView(c.tarjeta { x.sitios.take(40).forEach { s -> addView(c.columna { setPadding(dp(18), dp(9), dp(18), dp(9)); addView(c.texto(s.nombre, 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); addView(c.texto(listOfNotNull("↑ ${tamano(s.sube)}", "↓ ${tamano(s.baja)}", s.pais, "sin cifrar".takeIf { s.claro > 0 }, "rastrea".takeIf { s.rastrea }).joinToString(" · "), 13f, if (s.claro > 0 || s.rastrea) Color.AMBAR else Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(2))) }) } })
        r.addView(c.boton("Guardar el expediente") { Expediente.guardar(x); c.dice("Guardado en Mis investigaciones") }, medidas(TODO, dp(50), arriba = dp(14))); r.addView(c.boton("Compartirlo") { compartirTexto(c, "Expediente de ${x.app}, 1 minuto\nMandó ${tamano(x.subio)}, recibió ${tamano(x.bajo)}, sin cifrar ${tamano(cl)}\n\n" + x.sitios.take(40).joinToString("\n") { s -> "${s.nombre} (${s.pais ?: "?"}): ↑ ${tamano(s.sube)} ↓ ${tamano(s.baja)}" }) }, medidas(TODO, dp(50), arriba = dp(10))); r.entrar()
    }
}

// ------------------------------------------------------------------ 124. Captura
@SuppressLint("ViewConstructor", "SetTextI18n")
class CapturaPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Captura para Wireshark", casa, 500) {
    private val num = c.cifra(); private val sub = c.bajo(); private val b: TextView; private val b2: TextView; private val paquetes = c.renglon("Paquetes", "—"); private val pesa = c.renglon("Pesa", "—"); private val dura = c.renglon("Lleva", "—"); private val t = c.tarjeta { addView(paquetes); addView(pesa); addView(dura); visibility = GONE }; private var fin: String? = null
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(18))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(t, medidas(TODO, JUSTO, arriba = dp(16)))
        b = c.boton("Escoger una app", true) { if (Captura.corre) para() else casa.abrir(EligeUna(c, casa, "¿Cuál capturo?", "") { i, v -> casa.cerrar(); empieza(i.uid, v.nombre) }) }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); b2 = c.boton("Capturar todo el teléfono") { empieza(-1, "todo") }; cuerpo.addView(b2, medidas(TODO, dp(50), arriba = dp(10)))
        seccion("Para qué sirve"); parrafo("Guarda los paquetes en un archivo .pcap que abre Wireshark, un programa gratis para computadora. Ahí se ve paso por paso qué pidió tu app, qué le contestaron y cuánto tardó. Sirve para arreglar tus propias apps, como Nimbo o PadCursor.")
        parrafo("Se queda en Descargas › WiFi Driver, hasta 50 MB. Lo cifrado sigue cifrado, pero se ve a qué sitios entraste: no le mandes el archivo a cualquiera. Solo captura este teléfono, nunca a otros de la red.", 12).textSize = 14f
    }
    private fun empieza(uid: Int, n: String) { fin = null; Captura.empezar(uid, n)?.let { context.dice(it) } ?: vibrarSuave(context); latido() }
    private fun para() { val n = Captura.nombre; val v = Captura.parar(); vibrarSuave(context); fin = if (v == null) null else "${v[0]} paquetes en «$n», en tus Descargas."; latido() }
    override fun latido() {
        val va = Captura.corre; t.visibility = if (va) VISIBLE else GONE; b2.visibility = if (va) GONE else VISIBLE; b.di(if (va) "Terminar y guardar" else "Escoger una app"); if (va) { val v = Motor.cuentasCaptura(); num.di("${v[0]}"); sub.di("paquetes de ${Captura.de}"); paquetes.dato.di("${v[0]}"); pesa.dato.di(tamano(v[1])); dura.dato.di(tiempo(Captura.segundos)) } else { num.di(if (fin != null) "Guardada" else ".pcap"); sub.di(fin ?: if (enLinea()) "Los paquetes de una app, para verlos en tu computadora" else "Conecta el adaptador a una red.") }
    }
}

// ------------------------------------------------------------------ 125. Mal internet a propósito
@SuppressLint("ViewConstructor", "SetTextI18n")
class MalInternetPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Mal internet a propósito", casa, 1000) {
    private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.bajo(); private val b: TextView; private val recetas = c.columna(); private val detalle = c.columna(); private val cuales = c.opcion(R.drawable.ic_apps, "A qué apps", "…") { casa.abrir(EscogeVarias(c, casa, "¿A cuáles?", MalInternet.apps, { false }) { MalInternet.apps = it }) }; private val cuenta = c.renglon("Paquetes perdidos", "—"); private var visto = ""
    init {
        cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(16))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); b = c.boton("Ponerlo", true) { if (MalInternet.activo) MalInternet.quitar() else MalInternet.poner()?.let { c.dice(it) }; vibrarSuave(c); latido() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16)))
        tarjeta(14) { addView(cuales); addView(cuenta) }; seccion("Qué tan malo"); cuerpo.addView(recetas, medidas(TODO, JUSTO)); seccion("A tu medida"); cuerpo.addView(detalle, medidas(TODO, JUSTO))
        parrafo("Para ver cómo se portan tus apps y juegos cuando el internet anda mal, sin salir de tu casa. Solo afecta a las que escojas y se quita solo a la media hora o al desconectar el adaptador.", 14).textSize = 14f
    }
    private fun paso(t: String, k: Int, valores: List<Int>, di: (Int) -> String) = context.fila { setPadding(dp(18), dp(6), dp(8), dp(6)); val v = MalInternet.v; val i = valores.indexOfLast { it <= v[k] }.coerceAtLeast(0); fun va(n: Int) { val x = MalInternet.v; x[k] = valores[n]; if (k == 5) x[6] = if (valores[n] > 0) 4 else 0; MalInternet.v = x; visto = ""; latido() }
        addView(context.texto(t, 15f), medidas(0, JUSTO, 1f)); addView(context.texto("−", 22f, if (i > 0) Color.VERDE else Color.LINEA, true).apply { gravity = Gravity.CENTER; contentDescription = "Menos $t"; tocable(0, 23) { if (i > 0) va(i - 1) } }, medidas(dp(46), dp(46))); addView(context.texto(di(v[k]), 15f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }, medidas(dp(92), JUSTO)); addView(context.texto("+", 22f, if (i < valores.size - 1) Color.VERDE else Color.LINEA, true).apply { gravity = Gravity.CENTER; contentDescription = "Más $t"; tocable(0, 23) { if (i < valores.size - 1) va(i + 1) } }, medidas(dp(46), dp(46))) }
    override fun latido() {
        val on = MalInternet.activo; val n = MalInternet.apps.size; titulo.di(if (on) "Puesto" else "Tu internet va normal"); titulo.setTextColor(if (on) Color.AMBAR else Color.TEXTO); sub.di(if (on) "En ${if (n == 1) "1 app" else "$n apps"}. Se quita solo en ${tiempo(MalInternet.queda)}." else "Escoge las apps y qué tan malo lo quieres."); b.di(if (on) "Quitarlo" else "Ponerlo"); cuales.findViewWithTag<TextView>("nota").di(if (n == 0) "Ninguna todavía" else if (n == 1) "1 app" else "$n apps"); cuenta.visibility = if (on) VISIBLE else GONE; if (on) { val k = Motor.cuentasMalo(); cuenta.dato.di("${k[1]} de ${k[0] + k[1]}") }
        val v = MalInternet.v; val k = v.joinToString(); if (k == visto) return
        visto = k; recetas.vaciar(); recetas.addView(context.tarjeta { MalInternet.RECETAS.forEach { r -> val si = r.v.contentEquals(v); addView(context.fila { setPadding(dp(18), dp(10), dp(18), dp(10)); minimumHeight = dp(60); addView(context.columna { addView(context.texto(r.nombre, 16f, if (si) Color.VERDE else Color.TEXTO, si)); addView(context.texto(r.nota, 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); if (si) addView(context.icono(R.drawable.ic_listo, Color.VERDE, 22)); isSelected = si; tocable(0, 14) { MalInternet.v = r.v.copyOf(); vibrarSuave(context); latido() } }) } })
        fun kb(x: Int): String { return if (x == 0) "Sin tope" else velocidad(x * 125L) }; detalle.vaciar(); detalle.addView(context.tarjeta { addView(paso("Retraso", 0, listOf(0, 40, 90, 150, 220, 300, 400, 620, 900)) { "$it ms" }); addView(paso("Brincos", 1, listOf(0, 20, 30, 40, 100, 120, 250, 400)) { "$it ms" }); addView(paso("Se pierde", 2, listOf(0, 5, 10, 15, 25, 50, 100, 200)) { "%.1f %%".format(it / 10f) }); addView(paso("Bajada", 3, listOf(0, 250, 500, 1500, 2500, 5000, 20000), ::kb)); addView(paso("Subida", 4, listOf(0, 120, 500, 800, 1500, 3000), ::kb)); addView(paso("Corte de 4 s cada", 5, listOf(0, 10, 20, 40, 60)) { if (it == 0) "Nunca" else "$it s" }) })
    }
}

// ------------------------------------------------------------------ 126. Oír tu ping
@SuppressLint("ViewConstructor", "SetTextI18n")
class OirPingPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Oír tu ping", casa, 400) {
    private val num = c.cifra(60f); private val sub = c.bajo(); private val DESDE = listOf(60, 80, 120, 180, 250)
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(20))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6)))
        tarjeta(18) { addView(c.interruptor("Avisar con sonido", "Un toque cortito cuando sube el ping. Entre más agudo y seguido, peor está.", OirPing.encendido) { OirPing.encendido = it; latido() }); addView(c.interruptor("Solo mientras juego", "Empieza y termina solo con el modo juego.", OirPing.jugando) { OirPing.jugando = it }); addView(c.interruptor("Solo con audífonos", "Sin ellos se queda callado.", OirPing.conAudifonos) { OirPing.conAudifonos = it }) }
        tarjeta(12) { addView(c.eleccion("Suena desde", "Milisegundos de ping.", DESDE.map { "$it" }, DESDE.indexOf(OirPing.desde).coerceAtLeast(0)) { OirPing.desde = DESDE[it] }); addView(c.eleccion("Volumen", "Además del volumen de tu teléfono.", listOf("Bajito", "Normal", "Fuerte"), OirPing.volumen) { OirPing.volumen = it; OirPing.tono(OirPing.desde * 1.3f, probar = true) }) }
        cuerpo.addView(c.fila { addView(c.boton("Así suena poco") { OirPing.tono(OirPing.desde * 1.1f, probar = true) }, medidas(0, dp(50), 1f, der = dp(5))); addView(c.boton("Así suena mucho") { OirPing.tono(OirPing.desde * 3.5f, probar = true) }, medidas(0, dp(50), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(12)))
        parrafo("Así sabes que hay lag sin quitar la vista de la partida.", 14).textSize = 14f
    }
    override fun latido() { val on = OirPing.encendido && enLinea(); val x = OirPing.ms; num.di(if (on && x != null) "%.0f".format(x) else "—"); num.setTextColor(if (on) colorPing(x) else Color.TEXTO); sub.di(if (!OirPing.encendido) "ms a internet" else if (!enLinea()) "Conecta el adaptador a una red." else if (OirPing.jugando && Juego.jugando == null) "Espera a que abras un juego." else if (OirPing.suena) "ms. Está sonando" else "ms. Callado: va bien") }
}

// ------------------------------------------------------------------ 127. Nombres de tu casa
@SuppressLint("ViewConstructor", "SetTextI18n")
class NombresPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Nombres de tu casa", casa, 1500) {
    private val l = c.columna(); private var visto = "?"
    init {
        parrafo("Escribe nube.casa en el navegador en vez de una dirección con números. Si el aparato cambia de dirección, el nombre lo sigue.", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(16)))
        cuerpo.addView(c.boton("Ponerle nombre a un aparato", true) { escoge() }, medidas(TODO, dp(54), arriba = dp(14))); cuerpo.addView(c.boton("Escribirlo a mano") { edita("", "", "", 0) }, medidas(TODO, dp(50), arriba = dp(10)))
        seccion("Listos para tus apps"); tarjeta { addView(c.opcion(R.drawable.ic_consumo, "nube.casa", "Nimbo en este teléfono") { edita("nube", "127.0.0.1", "", 8080) }); addView(c.opcion(R.drawable.ic_juego, "mc.casa", "Tu servidor de Minecraft") { edita("mc", "127.0.0.1", "", 0) }) }
        tarjeta(14) { addView(c.interruptor("Usar los nombres", "Funcionan en este teléfono mientras WiFi Driver esté conectado. Los demás aparatos de tu casa no los conocen.", Nombres.encendido) { Nombres.encendido = it; visto = "?"; latido() }) }
        parrafo("En el navegador escribe http:// antes la primera vez, para que no lo tome como búsqueda. En un juego pon el nombre tal cual y su puerto de siempre.", 12).textSize = 14f
    }
    private fun escoge() { val ip = Motor.estado.ip; if (!enLinea() || ip == null) { context.dice("Conecta el adaptador a la red de tu casa"); return }
        Hoja(context, "¿Cuál aparato?") { h -> val c = context; val e = c.texto("Buscando quién está en tu red…", 15f, Color.SUAVE); addView(e, medidas(TODO, JUSTO, arriba = dp(8))); val v = c.columna(); addView(v, medidas(TODO, JUSTO, arriba = dp(6)))
            thread { Equipos.buscar(c.applicationContext, Ip.texto(ip.puerta)) { q, fin -> post { if (h.isShowing) { v.vaciar(); q.toList().forEach { x -> v.addView(c.renglonTocable(Conocidos.etiqueta(x.mac) ?: x.nombre ?: x.tipo ?: "Aparato", x.ip) { h.dismiss(); edita(Conocidos.etiqueta(x.mac) ?: "", x.ip, x.mac, listOf(80, 8080, 8096, 5000).firstOrNull { it in x.puertos }?.takeIf { it != 80 } ?: 0) }) }; if (fin) e.text = if (q.isEmpty()) "No encontré a nadie más." else "Toca el que quieras." } } } } } }
    private fun edita(nombre: String, ip: String, mac: String, puerto: Int) = Hoja(context, "Ponle nombre", true) { h -> val c = context; val n = c.campo("nube", nombre.removeSuffix(".casa")); val i = c.campo("10.0.0.20", ip).apply { inputType = InputType.TYPE_CLASS_PHONE }; val p = c.campo("Puerto, si usa otro (opcional)", if (puerto > 0) "$puerto" else "").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(i, medidas(TODO, JUSTO, arriba = dp(10))); addView(p, medidas(TODO, JUSTO, arriba = dp(10))); addView(c.nota(if (mac.isNotEmpty()) "Lo sigo aunque cambie de dirección." else "127.0.0.1 es este mismo teléfono. Con puerto, al abrirlo en el navegador ya no hay que escribirlo."), medidas(TODO, JUSTO, arriba = dp(8)))
        addView(c.boton("Guardar", true) { val x = Nombres.poner(n.text.toString(), i.text.toString().trim(), mac, p.text.toString().toIntOrNull() ?: 0); if (x != null) c.dice(x) else { h.dismiss(); vibrarSuave(c); visto = "?"; latido() } }, medidas(TODO, dp(50), arriba = dp(14))) }
    override fun latido() {
        val v = Nombres.lista; val g = Motor.estado.ip?.let { Ip.texto(it.puerta) }; val k = "${Nombres.encendido} $g " + v.joinToString { it.nombre + it.ip + it.puerto }; if (k == visto) return
        visto = k; l.vaciar(); l.alpha = if (Nombres.encendido) 1f else .5f; l.addView(context.tarjeta {
            fun uno(n: String, s: String, abre: String, quita: (() -> Unit)?) = addView(context.fila { setPadding(dp(18), dp(8), dp(6), dp(8)); minimumHeight = dp(62); addView(context.columna { addView(context.texto(n, 17f, Color.VERDE, true)); addView(context.texto(s, 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); if (quita != null) addView(context.icono(R.drawable.ic_cruz, Color.SUAVE, 18).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); contentDescription = "Quitar $n"; tocable(0, 22) { quita() } }, medidas(dp(46), dp(46))); tocable(0, 14) { if (!enLinea()) context.dice("Conecta el adaptador a una red") else casa.abrir(NavegadorPagina(context, casa, abre)) } })
            uno("modem.casa", if (g != null) "Tu módem · $g" else "Tu módem, cuando te conectes", "http://modem.casa", null); v.forEach { x -> uno(x.nombre, (if (x.ip == "127.0.0.1") "Este teléfono" else x.ip) + (if (x.puerto > 0) " · puerto ${x.puerto}" else "") + if (x.mac.isNotEmpty()) " · lo sigue" else "", Nombres.enlace(x)) { Nombres.quitar(x); visto = "?"; latido() } } })
    }
}

// ------------------------------------------------------------------ 128. Páginas que abren antes
@SuppressLint("ViewConstructor", "SetTextI18n")
class MemoriaPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Páginas que abren antes", casa, 1000) {
    private val num = c.cifra(); private val sub = c.bajo(); private val sabe = c.renglon("Veces que se preguntó", "—"); private val de = c.renglon("Contestó de memoria", "—"); private val tuyos = c.renglon("Tus sitios de siempre", "—")
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(18))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); tarjeta(18) { addView(c.interruptor("Recordar las direcciones", "Cada página empieza preguntando en qué dirección vive. Si ya se sabe, abre sin esperar esa respuesta.", Memoria.encendida) { Memoria.encendida = it; latido() }); addView(sabe); addView(de); addView(tuyos) }
        cuerpo.addView(c.boton("Aprender lo que uso ahora") { Memoria.aprender(); vibrarSuave(c); latido(); c.dice("Listo. La próxima vez estarán preparados") }, medidas(TODO, dp(50), arriba = dp(12))); cuerpo.addView(c.boton("Olvidar todo") { Memoria.olvidar(); vibrarSuave(c); latido() }, medidas(TODO, dp(50), arriba = dp(10)))
        parrafo("Se nota más con ping alto, como en un módem de chip: ahí cada pregunta tarda lo que tarda el viaje. No cambia la velocidad de descarga. Las direcciones se guardan solo en tu teléfono.", 14).textSize = 14f
    }
    override fun latido() { val v = Motor.cuentasNombres(); val t = v[0]; num.di(if (!Memoria.encendida) "Apagado" else if (t > 0) "${v[1] * 100 / t} %" else "—"); sub.di(if (!Memoria.encendida) "Cada página pregunta su dirección otra vez." else if (t > 0) "de las preguntas se contestaron al instante" else "Navega un poco para ver cuánto ayuda."); sabe.dato.di("$t"); de.dato.di("${v[1]}"); tuyos.dato.di("${Memoria.cuantos}") }
}

// ------------------------------------------------------------------ Todo lo que se prende y se apaga
@SuppressLint("ViewConstructor", "SetTextI18n")
class InterruptoresPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Prender y apagar", casa::cerrar) {
    private val l = c.columna()
    init { parrafo("Cada función nueva con su llave. Toca el nombre para abrirla, o la llave para prenderla.", 4); cuerpo.addView(l, medidas(TODO, JUSTO)) }
    override fun alMostrar() = arma()
    private fun uno(t: LinearLayout, i: Int, n: String, s: String, puesto: Boolean, pagina: (() -> Pagina)?, f: (Boolean) -> Unit) { val c = context; val x = c.interruptor("", "", puesto, f) as LinearLayout; val sw = x.getChildAt(1); x.removeView(sw); var si = puesto
        t.addView(c.fila { setPadding(dp(16), dp(10), dp(12), dp(10)); minimumHeight = dp(68); addView(c.icono(i, Color.VERDE), medidas(dp(24), dp(24), der = dp(16))); addView(c.columna { addView(c.texto(n, 16f, Color.TEXTO, true)); addView(c.texto(s, 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f, der = dp(8))); addView(android.widget.FrameLayout(c).apply { addView(sw, android.widget.FrameLayout.LayoutParams(JUSTO, JUSTO, Gravity.CENTER)); contentDescription = "$n, ${if (puesto) "prendido" else "apagado"}"; tocable(0, 24) { si = !si; (sw as android.widget.Switch).isChecked = si; contentDescription = "$n, ${if (si) "prendido" else "apagado"}"; f(si); vibrarSuave(c) } }, medidas(dp(64), dp(48))); if (pagina != null) tocable(0, 14) { casa.abrir(pagina()) } }) }
    private fun arma() { val c = context; l.vaciar(); fun sec(s: String, f: LinearLayout.() -> Unit) { l.addView(c.texto(s, 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(22), abajo = dp(10), izq = dp(4))); l.addView(c.tarjeta(f)) }
        sec("Proton") { uno(this, R.drawable.ic_mapa, "Proton por lugar", "Otro servidor según dónde estés", Lugares.encendido, { LugaresPagina(c, casa) }) { Lugares.encendido = it }; uno(this, R.drawable.ic_sigue, "Cambio sin cortes", "Si el adaptador falla, sigue por el teléfono", Puente.encendido, { VpnPagina(c, casa) }) { Puente.encendido = it }; uno(this, R.drawable.ic_mundo, "Cada app en su país", "Unas por un servidor y otras por otro", VpnApps.encendido, { VpnAppsPagina(c, casa) }) { VpnApps.encendido = it }; uno(this, R.drawable.ic_reparte, "Proton para el Xbox y la tele", "Lo del repetidor también sale por ella", Vpn.repetidor, { VpnPagina(c, casa) }) { Vpn.repetidor = it }; uno(this, R.drawable.ic_antena, "También sin adaptador", "Con el Wi-Fi o los datos del teléfono", Vpn.sinAdaptador, { VpnPagina(c, casa) }) { si -> if (si) casa.pedirVpn { ok -> Vpn.sinAdaptador = ok; if (!ok) arma() } else Vpn.sinAdaptador = false }; uno(this, R.drawable.ic_puerta, "Puerta a tu casa", "Que tus amigos entren a tu servidor", Puerta.encendida, { PuertaPagina(c, casa) }) { Puerta.encendida = it }; uno(this, R.drawable.ic_casa, "Entrar a tu casa", "Este aparato se queda en casa y abre", CasaLejos.sirve, { CasaLejosPagina(c, casa) }) { CasaLejos.sirve = it }; uno(this, R.drawable.ic_persona, "Portero avisa", "Cuando alguien entra a tu servidor", Portero.avisar, { PorteroPagina(c, casa) }) { Portero.avisar = it }; uno(this, R.drawable.ic_reloj, "Portero con horario", "La puerta abre y cierra sola", Portero.horario, { PorteroPagina(c, casa) }) { Portero.horario = it } }
        sec("Tus dos internet") { uno(this, R.drawable.ic_dos, "Que cooperen", "Lo nuevo se va por el que tenga lugar", Cooperar.encendido, { SumaPagina(c, casa) }) { Cooperar.encendido = it }; uno(this, R.drawable.ic_video, "Cuidar los videos", "Frena un poco lo pesado para que no se paren", Cooperar.cuida, { SumaPagina(c, casa) }) { Cooperar.cuida = it }; uno(this, R.drawable.ic_rayo, "Páginas que abren antes", "Recuerda las direcciones que más usas", Memoria.encendida, { MemoriaPagina(c, casa) }) { Memoria.encendida = it }; uno(this, R.drawable.ic_reparte, "Lo mismo por los dos", "Cada paquete por dos caminos", Doble.encendido, { DoblePagina(c, casa) }) { Doble.encendido = it }; uno(this, R.drawable.ic_moneda, "Presupuesto de datos", "Un límite diario para las ayudas", Presupuesto.encendido, { PresupuestoPagina(c, casa) }) { Presupuesto.encendido = it } }
        sec("Para jugar") { uno(this, R.drawable.ic_nota, "Mis partidas", "Apunta cómo salió cada una", Partidas.encendido, { PartidasPagina(c, casa) }) { Partidas.encendido = it }; uno(this, R.drawable.ic_ruta, "El mejor camino, solo", "Si otro servidor gana, ese juego se va por ahí", MejorCamino.solo, { CaminosPagina(c, casa) }) { MejorCamino.solo = it } }
        sec("Herramientas") { uno(this, R.drawable.ic_reloj, "Quién entra y a qué hora", "Apunta los aparatos de tu casa", Asistencia.encendido, { AsistenciaPagina(c, casa) }) { Asistencia.encendido = it }; uno(this, R.drawable.ic_radar, "Sentir movimiento", "Nota si alguien pasa cerca", Movimiento.encendido, { MovimientoPagina(c, casa) }) { Movimiento.encendido = it }; uno(this, R.drawable.ic_reloj, "Regresar el tiempo", "Los últimos cinco minutos", Rebobina.encendido, { RebobinaPagina(c, casa) }) { Rebobina.encendido = it }; uno(this, R.drawable.ic_campana, "Oír tu ping", "Suena cuando hay lag", OirPing.encendido, { OirPingPagina(c, casa) }) { OirPing.encendido = it }; uno(this, R.drawable.ic_casa, "Nombres de tu casa", "nube.casa en vez de números", Nombres.encendido, { NombresPagina(c, casa) }) { Nombres.encendido = it }; uno(this, R.drawable.ic_bajar, "Mal internet a propósito", "Para probar tus apps", MalInternet.activo, { MalInternetPagina(c, casa) }) { si -> if (si) MalInternet.poner()?.let { c.dice(it); arma() } else MalInternet.quitar() } }
        sec("Se usan cuando quieras") { addView(c.opcion(R.drawable.ic_lupa, "Expediente de una app", "Con quién habla y cuánto manda") { casa.abrir(ExpedientePagina(c, casa)) }); addView(c.opcion(R.drawable.ic_registro, "Captura para Wireshark", "Los paquetes de una app en un archivo") { casa.abrir(CapturaPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_video, "¿Alcanza para esto?", "Película, juego o videollamada") { casa.abrir(AlcanzaPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_doctor, "Doctor de la tele y el Xbox", "Qué le falla al que está en tu Repetidor") { casa.abrir(DoctorPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_widget, "Widgets para tu inicio", "Se ponen y se quitan desde tu pantalla") { casa.abrir(WidgetsPagina(c, casa)) }) }
    }
}
