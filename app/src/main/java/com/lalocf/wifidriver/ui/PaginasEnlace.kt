package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Medir
import kotlin.concurrent.thread
import kotlin.math.ln
import kotlin.random.Random

/** El adaptador a la izquierda, el módem a la derecha y los paquetes yendo y viniendo. Los que no llegan se apagan a medio camino. */
@SuppressLint("ViewConstructor")
class EnlaceView(c: Context) : View(c) {
    private class Punto(var x: Float, val baja: Boolean, val v: Float, val desvio: Float, val cae: Float)
    private val puntos = ArrayList<Punto>(); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); fontFeatureSettings = "tnum" }
    private var baja = 0f; private var sube = 0f; private var enlaceB = 0; private var enlaceS = 0; private var llega = 100; private var on = false; private var antes = 0L; private var debeB = 0f; private var debeS = 0f; private var late = 0f
    fun poner(on: Boolean, baja: Long, sube: Long, enlaceB: Int, enlaceS: Int, llega: Int?) { this.on = on; this.baja = cuanto(baja); this.sube = cuanto(sube); this.enlaceB = enlaceB; this.enlaceS = enlaceS; this.llega = llega ?: 100; contentDescription = if (on) "Te llega a $enlaceB Mbps y mandas a $enlaceS Mbps" else "Sin conexión"; invalidate() }
    /** Puntos por segundo: crece despacio, para que una descarga fuerte no llene todo. */
    private fun cuanto(b: Long) = if (b < 200) 0f else (ln(b / 200f + 1f) * 2.1f).coerceIn(.8f, 24f)
    override fun onDraw(cv: Canvas) {
        val ya = SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceIn(0f, .06f); antes = ya; val quieto = !ValueAnimator.areAnimatorsEnabled(); late += dt
        val my = height / 2f; val izq = dp(74).toFloat(); val der = width - dp(74).toFloat(); val yb = my - dp(26); val ys = my + dp(26)
        p.style = Paint.Style.FILL; p.color = Color.LINEA; for (y in listOf(yb, ys)) cv.drawRoundRect(izq, y - dp(1), der, y + dp(1), dp(1).toFloat(), dp(1).toFloat(), p)
        if (on && !quieto) {
            debeB += baja * dt; debeS += sube * dt; while (debeB >= 1f) { debeB--; nace(true) }; while (debeS >= 1f) { debeS--; nace(false) }
            val i = puntos.iterator(); while (i.hasNext()) { val q = i.next(); q.x += q.v * dt; if (q.x >= 1f || q.x > q.cae + .12f) i.remove() }
        } else puntos.clear()
        puntos.forEach { q -> val perdido = q.x > q.cae; val x = if (q.baja) der + (izq - der) * q.x else izq + (der - izq) * q.x; val y = (if (q.baja) yb else ys) + q.desvio * dp(9) + if (perdido) (q.x - q.cae) * dp(120) else 0f
            val a = if (perdido) 1f - (q.x - q.cae) / .12f else (q.x / .08f).coerceAtMost(1f) * ((1f - q.x) / .06f).coerceAtMost(1f); p.color = (if (perdido) Color.ROJO else if (q.baja) Color.VERDE else PALETA[0]) and 0xFFFFFF or ((255 * a.coerceIn(0f, 1f)).toInt() shl 24); cv.drawRoundRect(x - dp(6), y - dp(3), x + dp(6), y + dp(3), dp(3).toFloat(), dp(3).toFloat(), p) }
        // Las dos cajas, cada una con su luz
        adaptador(cv, dp(38).toFloat(), my); modem(cv, width - dp(38).toFloat(), my)
        rotulo(cv, "Te llega a", if (on && enlaceB > 0) "$enlaceB Mbps" else "—", (izq + der) / 2, yb - dp(22), Color.VERDE); rotulo(cv, "Mandas a", if (on && enlaceS > 0) "$enlaceS Mbps" else "—", (izq + der) / 2, ys + dp(48), PALETA[0])
        if (on && isShown && !quieto) postInvalidateOnAnimation()
    }
    private fun nace(b: Boolean) { if (puntos.size < 90) puntos += Punto(0f, b, .55f + (if (b) enlaceB else enlaceS).coerceIn(0, 300) / 300f * .75f, Random.nextFloat() * 2 - 1, if (!b && Random.nextInt(100) >= llega) .3f + Random.nextFloat() * .45f else 9f) }
    private fun rotulo(cv: Canvas, a: String, b: String, x: Float, y: Float, col: Int) { val s = resources.displayMetrics.scaledDensity; t.textAlign = Paint.Align.LEFT; t.textSize = 14 * s; val wa = t.measureText("$a "); t.textSize = 19 * s; val wb = t.measureText(b); val x0 = x - (wa + wb) / 2; t.color = col; cv.drawText(b, x0 + wa, y, t); t.textSize = 14 * s; t.color = Color.SUAVE; cv.drawText(a, x0, y, t) }
    private fun caja(cv: Canvas, l: Float, a: Float, r: Float, b: Float, k: Int) { p.style = Paint.Style.FILL; p.color = Color.PIEZA_ALTA; cv.drawRoundRect(l, a, r, b, dp(k).toFloat(), dp(k).toFloat(), p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; cv.drawRoundRect(l, a, r, b, dp(k).toFloat(), dp(k).toFloat(), p); p.style = Paint.Style.FILL }
    private fun luz(cv: Canvas, x: Float, y: Float, col: Int) { val l = if (on) .55f + .45f * kotlin.math.sin(late * 4f) else 0f; p.color = if (on) col and 0xFFFFFF or ((70 * l).toInt() shl 24) else 0; cv.drawCircle(x, y, dp(9).toFloat(), p); p.color = if (on) col else Color.SUAVE; cv.drawCircle(x, y, dp(3).toFloat(), p) }
    private fun adaptador(cv: Canvas, x: Float, y: Float) { for (k in listOf(-1, 1)) caja(cv, x + k * dp(17) - dp(4), y - dp(52), x + k * dp(17) + dp(4), y + dp(4), 4); caja(cv, x - dp(24), y - dp(12), x + dp(24), y + dp(26), 9); caja(cv, x - dp(9), y + dp(26), x + dp(9), y + dp(42), 3); luz(cv, x, y + dp(7), Color.VERDE) }
    private fun modem(cv: Canvas, x: Float, y: Float) { caja(cv, x - dp(25), y - dp(36), x + dp(25), y + dp(36), 12); p.color = Color.LINEA; cv.drawRoundRect(x - dp(13), y - dp(24), x + dp(13), y - dp(4), dp(4).toFloat(), dp(4).toFloat(), p); luz(cv, x, y + dp(18), PALETA[0]) }
}

/** A qué velocidad van los paquetes en este momento y cuántos llegan. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class EnlacePagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Enlace en vivo", casa, 500) {
    private val v = EnlaceView(c); private val titulo = c.texto("", 21f, Color.TEXTO, true).apply { gravity = android.view.Gravity.CENTER; setLineSpacing(0f, 1.1f); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val nota = c.texto("", 15f, Color.SUAVE).apply { gravity = android.view.Gravity.CENTER; setLineSpacing(0f, 1.18f) }
    private val llega = c.renglon("Llega a la primera", "—"); private val usas = c.renglon("Estás usando", "—"); private val senal = c.renglon("Señal", "—"); private val tipo = c.renglon("Tipo de enlace", "—"); private val filas = c.columna(); private val horas = c.columna(); private val b: android.widget.TextView
    /** Lo de los últimos segundos: así el número no brinca con cada paquete. */
    private val antes = ArrayDeque<Pair<Long, Cuenta>>(); private var mandando = false
    init {
        cuerpo.addView(v, medidas(TODO, dp(210), arriba = dp(4))); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(8))); cuerpo.addView(nota, medidas(TODO, JUSTO, arriba = dp(6), izq = dp(6), der = dp(6)))
        tarjeta(18) { addView(llega); addView(usas); addView(senal); addView(tipo) }; b = c.boton("Mandar algo para medir") { manda() }; cuerpo.addView(b, medidas(TODO, dp(52), arriba = dp(12))); cuerpo.addView(filas, medidas(TODO, JUSTO)); cuerpo.addView(horas, medidas(TODO, JUSTO))
        parrafo("Esto es el camino entre el adaptador y tu módem, no tu internet: tu internet siempre va a dar menos que este número. El botón solo le habla a tu módem y no gasta de tu paquete.", 18).textSize = 14f
    }
    override fun alMostrar() { antes.clear(); Motor.mirar(true); Motor.mirarEnlace("enlace", true); super.alMostrar(); hoy() }
    /** Lo que se fue anotando cada minuto, por hora. */
    private fun hoy() { val red = Motor.estado.red.ifEmpty { null }; thread { val v = Calidad.leer(red, System.currentTimeMillis() - 86_400_000); post { val c = context; horas.vaciar(); val d = Calidad.porHora(v, 24, { x -> x.llega.takeIf { it >= 0 } }); if (d.count { !it.isNaN() } < 2) return@post; val e = Calidad.porHora(v, 24, { x -> x.baja.takeIf { it > 0 } }); val h0 = System.currentTimeMillis()
        fun h(i: Int): String = horaCorta(java.text.SimpleDateFormat("h a", java.util.Locale("es", "MX")).format(java.util.Date(h0 - (23 - i) * 3_600_000L)))
        val num = c.nota(""); val g = GraficaView(c) { i -> num.text = if (i == null) "Envíos que llegan a la primera. Toca una hora." else if (d[i].isNaN()) "A las ${h(i)} no hubo con qué medir" else "A las ${h(i)}: llegó ${d[i].toInt()} %" + if (e[i].isNaN()) "" else ", a ${e[i].toInt()} Mbps" }
        g.poner(listOf(GraficaView.Traza(d, Color.VERDE)), true, 0f, rotulo = { "${it.toInt()} %" }) { i -> if (i % 6 == 5) h(i) else null }; horas.addView(c.texto("Las últimas 24 horas", 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(24), abajo = dp(10), izq = dp(4))); horas.addView(c.tarjeta { setPadding(dp(14), dp(14), dp(14), dp(12)); addView(g, medidas(TODO, dp(160))); addView(num, medidas(TODO, JUSTO, arriba = dp(8))) }) } } }
    override fun alOcultar() { super.alOcultar(); mandando = false; Motor.mirarEnlace("enlace", false); Motor.mirar(false) }
    private fun manda() {
        val ip = Motor.estado.ip; if (mandando || ip == null || Motor.estado.fase != Fase.EN_LINEA) return; mandando = true; b.text = "Mandando…"; b.alpha = .6f; vibrarSuave(context)
        thread(name = "enlace manda") { runCatching { val h = (1..3).map { thread { Medir.ping(Ip.texto(ip.puerta), 220, 25, peso = 1200) { mandando } } }; h.forEach { it.join() } }; post { mandando = false; b.text = "Mandar algo para medir"; b.alpha = 1f } }
    }
    override fun latido() {
        Motor.medir(); val e = Motor.estado; val on = e.fase == Fase.EN_LINEA; b.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) { v.poner(false, 0, 0, 0, 0, null); titulo.text = "Sin conexión con el adaptador"; nota.text = "Conéctalo a una red y aquí ves los paquetes ir y venir."; filas.vaciar(); listOf(llega, usas, senal, tipo).forEach { it.dato.text = "—" }; return }
        val ya = SystemClock.elapsedRealtime(); val c = Cuenta.ahora(); if (antes.isNotEmpty() && antes.last().second.muestras > c.muestras) antes.clear(); antes.addLast(ya to c); while (antes.size > 2 && ya - antes.first().first > 15_000) antes.removeFirst()
        val r = c.menos(antes.first().second); val i = Motor.informacion(); val sube = r.sube ?: i["tx_mbps"]?.toIntOrNull() ?: 0; val baja = r.baja ?: e.mbps; val x = r.llega
        v.poner(true, e.bajadaPs, e.subidaPs, baja, sube, x)
        val pocos = r.mandados < 20; titulo.text = when { c.mal -> "Este adaptador no dice cuántos llegan"; pocos -> "Casi no estás mandando nada"; x!! >= 90 -> "Va muy bien"; x >= 75 -> "Va bien, con algunos reintentos"; x >= 50 -> "Le está costando"; else -> "Muchos se pierden" }
        nota.text = when { c.mal -> "Solo se puede ver a qué velocidad van."; pocos -> "Abre algo o toca el botón de abajo para tener qué medir."; x!! >= 90 -> "Casi todo llega a la primera."; x >= 75 -> "Lo que no llega se manda otra vez, casi no se nota."; else -> "Acerca el adaptador, muévelo de lugar o quita lo que tenga enfrente." }
        llega.dato.apply { text = if (x == null) "—" else "$x % de ${"%,d".format(r.mandados)}"; setTextColor(if (x == null || pocos) Color.TEXTO else if (x >= 90) Color.BIEN else if (x >= 60) Color.AMBAR else Color.ROJO) }
        usas.dato.text = "↓ ${velocidad(e.bajadaPs)}  ↑ ${velocidad(e.subidaPs)}"; senal.dato.apply { text = if (e.senal < 0) "${e.senal} dBm" else "—"; if (e.senal < 0) setTextColor(colorSenal(e.senal)) }; tipo.dato.text = if (e.generacion > 0) "WiFi ${e.generacion}, ${e.ancho} MHz" else "Midiendo"
        // De mayor a menor uso, cinco de cada lado
        val t = r.mandados.coerceAtLeast(1); val q = r.recibidos.coerceAtLeast(1)
        grupo(0, "Lo que mandas", "Cuánto va a cada velocidad, y qué tanto llega", r.tx.entries.sortedByDescending { it.value.first }.take(5).map { (k, n) -> Triple("${k.mbps} Mbps", n.first.toFloat() / t, "${n.first * 100 / t} %, llega ${n.second * 100 / n.first} %") }, PALETA[0])
        grupo(1, "Lo que te llega", "La velocidad la escoge tu módem", r.rx.entries.sortedByDescending { it.value }.take(5).map { (k, n) -> Triple("${k.mbps} Mbps", n.toFloat() / q, "${n * 100 / q} %") }, Color.VERDE)
    }
    private class Fila(val a: android.widget.TextView, val b: android.widget.TextView, val barra: BarraUso, val v: View)
    private val hechas = arrayOfNulls<Pair<View, List<Fila>>>(2)
    /** Se reusan los renglones para que las barras se deslicen en vez de volver a nacer. */
    private fun grupo(i: Int, t: String, n: String, d: List<Triple<String, Float, String>>, col: Int) {
        val c = context; if (filas.childCount == 0) hechas.fill(null)
        val g = hechas[i] ?: run { val f = ArrayList<Fila>(); val caja = c.columna { addView(c.texto(t, 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(22), izq = dp(4))); addView(c.nota(n), medidas(TODO, JUSTO, izq = dp(4), abajo = dp(10))); addView(c.tarjeta { repeat(5) { val a = c.texto("", 15f, Color.TEXTO).apply { fontFeatureSettings = "tnum" }; val o = c.texto("", 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }; val barra = BarraUso(c); addView(c.columna { setPadding(dp(18), dp(8), dp(18), dp(8)); addView(c.fila { addView(a, medidas(0, JUSTO, 1f)); addView(o) }); addView(barra, medidas(TODO, dp(6), arriba = dp(6))) }.also { x -> f += Fila(a, o, barra, x) }) } }) }; filas.addView(caja, medidas(TODO, JUSTO)); (caja as View to f as List<Fila>).also { hechas[i] = it } }
        g.first.visibility = if (d.isEmpty()) View.GONE else View.VISIBLE; g.second.forEachIndexed { k, f -> val x = d.getOrNull(k); f.v.visibility = if (x == null) View.GONE else View.VISIBLE; if (x != null) { f.a.text = x.first; f.b.text = x.third; f.barra.poner(x.second, col) } }
    }
}
