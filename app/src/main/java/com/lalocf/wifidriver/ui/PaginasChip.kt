package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.motor.Examen.Como
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** El chip visto desde arriba: cada pata es una pregunta y se enciende con lo que contestó. */
@SuppressLint("ViewConstructor")
class ChipView(c: Context) : View(c) {
    private var v: List<Como> = emptyList(); private var va = -1; private var letra = ""; private var abajo = ""; private val cuando = LongArray(32); private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); fontFeatureSettings = "tnum" }
    fun poner(n: List<Como>, va: Int, letra: String, abajo: String) { val ya = android.os.SystemClock.uptimeMillis(); n.forEachIndexed { i, x -> if (v.getOrNull(i) != x) cuando[i] = if (v.isEmpty()) 0 else ya }; v = n; this.va = va; this.letra = letra; this.abajo = abajo; contentDescription = "$letra $abajo"; invalidate() }
    private fun col(x: Como?) = when (x) { Como.SI -> Color.BIEN; Como.NO -> Color.AMBAR; Como.TRABO -> Color.ROJO; Como.SIN_RED, Como.SALTADA -> Color.SUAVE; else -> Color.LINEA }
    override fun onDraw(cv: Canvas) {
        val lado = minOf(height - dp(8), width - dp(96)).toFloat(); val cx = width / 2f; val cy = height / 2f; val x0 = cx - lado / 2; val y0 = cy - lado / 2; val ms = android.os.SystemClock.uptimeMillis(); val mitad = (v.size + 1) / 2; var mueve = false
        val alto = dp(9).toFloat(); val hueco = (lado - dp(28)) / (mitad - 1).coerceAtLeast(1)
        // Se cuentan como en un chip: de arriba a abajo por la izquierda y de abajo a arriba por la derecha
        v.forEachIndexed { i, q -> val izq = i < mitad; val fila = if (izq) i else v.size - 1 - i; val y = y0 + dp(14) + hueco * fila; val k = if (cuando[i] == 0L) 1f else ((ms - cuando[i]) / 320f).coerceIn(0f, 1f); if (k < 1f) mueve = true
            val largo = dp(30) * (if (q == Como.FALTA) .72f else .72f + .28f * (1 - (1 - k) * (1 - k))); p.style = Paint.Style.FILL; p.color = col(q); if (i == va) { val l = .5f + .5f * kotlin.math.sin(ms / 160.0).toFloat(); p.color = Color.VERDE and 0xFFFFFF or ((90 + 165 * l).toInt() shl 24); mueve = true }
            val a = if (izq) x0 - largo else x0 + lado; cv.drawRoundRect(a - if (izq) 0f else dp(6).toFloat(), y - alto / 2, a + largo + if (izq) dp(6).toFloat() else 0f, y + alto / 2, dp(3).toFloat(), dp(3).toFloat(), p) }
        p.style = Paint.Style.FILL; p.color = Color.PIEZA_ALTA; cv.drawRoundRect(x0, y0, x0 + lado, y0 + lado, dp(20).toFloat(), dp(20).toFloat(), p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; cv.drawRoundRect(x0, y0, x0 + lado, y0 + lado, dp(20).toFloat(), dp(20).toFloat(), p)
        p.style = Paint.Style.FILL; p.color = Color.LINEA; cv.drawCircle(x0 + dp(20), y0 + dp(20), dp(5).toFloat(), p)      // la marca de la pata 1
        val s = resources.displayMetrics.scaledDensity; t.color = Color.TEXTO; t.textSize = 40 * s; while (t.measureText(letra) > lado - dp(28) && t.textSize > 14 * s) t.textSize -= s; cv.drawText(letra, cx, cy + t.textSize * .22f, t); t.color = Color.SUAVE; t.textSize = 14 * s; cv.drawText(abajo, cx, cy + dp(38), t)
        if (mueve && isShown && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation() else if (va >= 0) postInvalidateDelayed(200)
    }
}

/** Qué sabe decir el chip del adaptador y qué no. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class ExamenPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Examen del chip", casa::cerrar) {
    private val dibujo = ChipView(c); private val titulo = c.texto("", 24f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.08f); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val texto = c.texto("", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }
    private val b: TextView; private val r = c.columna(); private val ajustes = c.columna(); private val cambia: () -> Unit = { if (isAttachedToWindow) pintar(true) }; private var estaba = false
    init {
        cuerpo.addView(dibujo, medidas(TODO, dp(196), arriba = dp(14))); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(20))); cuerpo.addView(texto, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(6), der = dp(6)))
        b = c.boton("Examinar el chip", true) { toca() }; cuerpo.addView(b, medidas(TODO, dp(56), arriba = dp(20))); cuerpo.addView(ajustes, medidas(TODO, JUSTO)); cuerpo.addView(r, medidas(TODO, JUSTO))
        parrafo("Solo lee: no le escribe nada, no cambia la radio ni toca tu conexión. El resultado se guarda en Mis investigaciones, sin tu dirección completa.", 16).textSize = 14f
    }
    private fun toca() { if (Examen.corriendo) return; if (!Examen.empezar(context)) { Toast.makeText(context, if (Motor.encendido) "Espera a que termine de conectarse" else "Primero conecta y enciende el adaptador", Toast.LENGTH_LONG).show(); return }; vibrarSuave(context); pintar(true) }
    override fun alMostrar() { Examen.alCambiar += cambia; opciones(); pintar(false) }
    override fun alOcultar() { Examen.alCambiar -= cambia }
    private fun opciones() { ajustes.vaciar(); val malas = Examen.malas; ajustes.addView(context.tarjeta {
        addView(context.interruptor("También las no explicadas", "Son tres que el fabricante no documenta. Van al final: si una traba el chip, te quedas unos segundos sin adaptador, la app lo reinicia y no la repite.", Examen.raras) { Examen.raras = it })
        if (malas.isNotEmpty()) addView(context.opcion(0, "Volver a intentar las que trabaron", Examen.TODAS.filter { it.k in malas }.joinToString { it.nombre }) { Examen.perdonar(); opciones() }) }, medidas(TODO, JUSTO, arriba = dp(14))) }

    private fun pintar(nuevo: Boolean) {
        val x = Examen.ultimo; val va = Examen.corriendo; b.text = if (va) "Preguntando…" else if (x == null) "Examinar el chip" else "Examinar otra vez"; b.alpha = if (va) .6f else 1f; ajustes.visibility = if (va) GONE else VISIBLE
        if (x == null) { dibujo.poner(Examen.TODAS.map { Como.FALTA }, -1, "?", "${Examen.TODAS.size} preguntas"); titulo.text = "¿Qué sabe decir tu chip?"; texto.text = "Le pregunto quién es, qué sabe hacer y cómo le va, una cosa a la vez. Cada pata del dibujo es una pregunta."; return }
        val i = x.v.indexOfFirst { it.como == Como.FALTA }; dibujo.poner(x.v.map { it.como }, if (va) i else -1, if (va) "${x.v.count { it.como != Como.FALTA }}" else "${x.contesto} de ${x.preguntadas}", if (va) "de ${x.v.size}" else "contestó")
        if (va) { estaba = true; r.vaciar(); titulo.text = x.v.getOrNull(i)?.p?.nombre ?: "Terminando"; texto.text = "Lleva unos segundos. Puedes seguir usando el internet."; return }
        val no = x.preguntadas - x.contesto; val m = x.trabo; titulo.text = if (m != null) "Una pregunta lo trabó" else if (no == 0) "Contestó todo" else if (no == 1) "Una no la contestó" else "$no no las contestó"
        texto.text = if (m != null) "Fue «${m.p.nombre}». La app reinicia el adaptador y ya no la vuelve a hacer." else cuando(x.t) + if (x.v.any { it.como == Como.SIN_RED }) ". Conéctate a una red y repítelo para las que hablan de tu enlace." else ""
        r.vaciar(); resultado(x); if (nuevo && estaba) { estaba = false; opciones(); titulo.entrar(); r.entrar(100); vibrarSuave(context) }
    }
    private fun cuando(t: Long) = horaCorta(SimpleDateFormat("EEEE d 'de' MMMM, h:mm a", Locale("es", "MX")).format(Date(t))).replaceFirstChar(Char::uppercase)
    private fun sec(s: String, nota: String = "") { r.addView(context.texto(s, 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(24), izq = dp(4), abajo = dp(if (nota.isEmpty()) 10 else 3))); if (nota.isNotEmpty()) r.addView(context.nota(nota), medidas(TODO, JUSTO, izq = dp(4), abajo = dp(10))) }
    private fun resultado(x: Examen.Informe) { val c = context
        if (Examen.guardado > 0) r.addView(c.boton("Ver el archivo y compartirlo") { casa.abrir(ArchivoPagina(c, casa, Examen.guardado)) }, medidas(TODO, dp(52), arriba = dp(12)))
        x.quien().takeIf { it.isNotEmpty() }?.let { v -> sec("Quién es"); r.addView(c.tarjeta { v.forEach { (a, d) -> addView(c.renglon(a, d)) } }) }
        x.estado().takeIf { it.isNotEmpty() }?.let { v -> sec("Cómo está"); r.addView(c.tarjeta { v.forEach { (a, d) -> addView(c.renglon(a, d)) } }) }
        x.tasas().takeIf { it.isNotEmpty() }?.let { v -> sec("Cuánto le llega al router", "De lo último que mandó tu teléfono, a cada velocidad."); r.addView(c.tarjeta { v.forEach { q -> addView(c.columna { setPadding(dp(18), dp(9), dp(18), dp(9)); addView(c.fila { addView(c.texto("${q.mbps} Mbps", 15f, Color.TEXTO), medidas(0, JUSTO, 1f)); addView(c.texto("${q.llega} %", 15f, if (q.llega >= 80) Color.BIEN else if (q.llega >= 50) Color.AMBAR else Color.ROJO, true).apply { fontFeatureSettings = "tnum" }) }); addView(BarraUso(c).apply { poner(q.llega / 100f, if (q.llega >= 80) Color.BIEN else if (q.llega >= 50) Color.AMBAR else Color.ROJO) }, medidas(TODO, dp(5), arriba = dp(7))) }) } }) }
        val f = x.funciones(); if (f.isNotEmpty()) { sec("Lo que dice que sabe hacer", "Es lo que anuncia su programa. Que lo anuncie no asegura que funcione bien."); r.addView(c.tarjeta { f.filter { it.si }.forEach { addView(funcion(it)) } }); f.filter { !it.si }.takeIf { it.isNotEmpty() }?.let { v -> sec("Lo que dice que no"); r.addView(c.tarjeta { v.forEach { addView(funcion(it)) } }) } }
        sec("Pregunta por pregunta"); r.addView(c.tarjeta { x.v.forEach { q -> addView(c.columna { setPadding(dp(18), dp(10), dp(18), dp(10)); addView(c.fila { addView(c.texto(q.p.nombre, 15f, Color.TEXTO), medidas(0, JUSTO, 1f, der = dp(12))); addView(c.texto(q.como.dice, 14f, when (q.como) { Como.SI -> Color.BIEN; Como.NO -> Color.AMBAR; Como.TRABO -> Color.ROJO; else -> Color.SUAVE }, true)) }); if (q.como == Como.SI) addView(c.texto(q.crudo.let { if (it.length > 90) it.take(80) + "… (${q.bytes} bytes)" else it }, 12f, Color.SUAVE).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }, medidas(TODO, JUSTO, arriba = dp(4))) }) } })
    }
    private fun funcion(q: Examen.Funcion) = context.fila { setPadding(dp(18), dp(10), dp(18), dp(10)); addView(context.columna { addView(context.texto(q.nombre, 15f, if (q.si) Color.TEXTO else Color.SUAVE, q.si)); addView(context.texto(q.nota, 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(1))) }, medidas(0, JUSTO, 1f, der = dp(12))); if (q.si) addView(context.texto(if (q.usa) "La app lo usa" else "Sin usar", 13f, if (q.usa) Color.BIEN else Color.AMBAR, true)) }
}
