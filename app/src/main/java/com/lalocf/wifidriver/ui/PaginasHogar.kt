package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import kotlin.concurrent.thread
import kotlin.math.ln

/** La casa por dentro: de la compañía al módem, de ahí a tus puntos y al teléfono, con los datos corriendo por cada tramo. */
@SuppressLint("ViewConstructor")
class TuRedView(c: Context, private val alTocar: (String) -> Unit) : ViewGroup(c) {
    private class Nodo(val id: String, val v: View, val col: Float, val fila: Int)
    /** [lado]: de quién son los datos que pasan. 0 adaptador, 1 teléfono, 2 los dos. */
    private class Linea(val de: String, val a: String, val clave: String?, val lado: Int, val p: Path = Path(), val m: PathMeasure = PathMeasure(), val puntos: ArrayList<FloatArray> = ArrayList(), var debe: Float = 0f)
    private var nodos = emptyList<Nodo>(); private var lineas = emptyList<Linea>(); private var grados = emptyMap<String, Int>(); private var mapa: TuRed.Mapa? = null; private val ps = LongArray(2); private var antes = 0L; private var late = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12.5f * c.resources.displayMetrics.scaledDensity; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); fontFeatureSettings = "tnum" }; private val pos = FloatArray(2)
    init { setWillNotDraw(false) }
    fun trafico(adaptador: Long, telefono: Long) { ps[0] = adaptador; ps[1] = telefono; if (isShown && !ValueAnimator.areAnimatorsEnabled()) invalidate() }
    private fun ficha(icono: Int, a: String, b: String, color: Int, id: String) = context.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(8), dp(11), dp(8), dp(10)); addView(context.icono(icono, color, 22), medidas(dp(22), dp(22))); addView(context.texto(a, 14f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(TODO, JUSTO, arriba = dp(5))); addView(context.texto(b, 12f, Color.SUAVE).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; fontFeatureSettings = "tnum" }, medidas(TODO, JUSTO)); contentDescription = "$a, $b"; tocable(Color.PIEZA, 18, Color.LINEA) { alTocar(id) } }
    fun poner(m: TuRed.Mapa) {
        val primera = mapa == null; mapa = m; grados = TuRed.grados(m); removeAllViews(); val azul = PALETA[0]; val n = ArrayList<Nodo>(); val l = ArrayList<Linea>(); fun mas(id: String, ic: Int, a: String, b: String, k: Int, col: Float, fila: Int) { n += Nodo(id, ficha(ic, a, b, k, id), col, fila) }
        val t = m.tel; val dos = m.red != null && t != null; val junta = !dos || m.mismaRaiz; val izq = if (dos) 0f else .5f; val nombreTel = t?.nombre ?: "Wi-Fi"
        mas("linea", R.drawable.ic_mundo, "Internet", if (m.linea.ms == null) "sin salida" else "la compañía", Color.TEXTO, .5f, 0); val juntas = !junta && m.equipos > 0; mas("raiz", R.drawable.ic_modem, m.raiz, if (juntas) "${m.equipos} equipo${if (m.equipos == 1) "" else "s"} más" else m.puerta, Color.TEXTO, if (junta) .5f else 0f, 1); l += Linea("linea", "raiz", "linea", if (junta && dos) 2 else if (m.red == null) 1 else 0)
        var arriba = "raiz"; var fila = 2
        if (m.red != null) { if (m.punto != null) { mas("punto", R.drawable.ic_reparte, m.punto, "canal ${canalDe(Motor.estado.frecuencia)}", Color.VERDE, izq, fila++); l += Linea("raiz", "punto", if (m.cable != null) "cable" else null, 0); arriba = "punto" }
            mas("adaptador", R.drawable.ic_antena, "Adaptador", "${Motor.estado.senal} dBm", Color.VERDE, izq, fila); l += Linea(arriba, "adaptador", "aire", 0) }
        if (t != null) { val f = if (m.red == null) 2 else if (junta) fila else 1; if (m.red == null) { l += Linea("raiz", "yo", "aireTel", 1) } else { mas("wifi", R.drawable.ic_senal, nombreTel, if (t.canal > 0) "canal ${t.canal}" else "Wi-Fi", azul, 1f, if (junta) 2 else f); l += Linea(if (junta) "raiz" else "linea", "wifi", null, 1); l += Linea("wifi", "yo", "aireTel", 1) } }
        val fin = if (m.red != null) fila + 1 else 2; mas("yo", R.drawable.ic_dos, "Este teléfono", if (dos) "por los dos lados" else if (m.red != null) "por el adaptador" else "por $nombreTel", Color.TEXTO, .5f, fin); if (m.red != null) l += Linea("adaptador", "yo", null, 0)
        if (m.equipos > 0 && junta) mas("equipos", R.drawable.ic_equipos, "${m.equipos}", if (m.equipos == 1) "equipo más" else "equipos más", Color.SUAVE, 1.6f, 1)
        nodos = n; lineas = l; n.forEach { addView(it.v) }; requestLayout(); invalidate(); if (primera) n.forEachIndexed { i, x -> x.v.entrar(i * 60L) }
    }
    private val paso get() = dp(126)
    override fun onMeasure(w: Int, h: Int) {
        val an = MeasureSpec.getSize(w); val cada = minOf((an - dp(20)) / 2, dp(168)); nodos.forEach { val x = if (it.id == "equipos") minOf(dp(92), (an - cada) / 2 - dp(6)) else cada; it.v.measure(MeasureSpec.makeMeasureSpec(x, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) }
        setMeasuredDimension(an, if (nodos.isEmpty()) dp(200) else nodos.maxOf { it.fila } * paso + nodos.maxOf { it.v.measuredHeight } + dp(4))
    }
    override fun onLayout(cambio: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val an = width; nodos.forEach { n -> val w = n.v.measuredWidth; val x = if (n.col > 1f) an - w else ((an - w) * n.col).toInt(); val y = n.fila * paso; n.v.layout(x, y, x + w, y + n.v.measuredHeight) }
        lineas.forEach { q -> val a = nodos.first { it.id == q.de }.v; val z = nodos.first { it.id == q.a }.v; val x0 = a.left + a.width / 2f; val y0 = a.bottom.toFloat(); val x1 = z.left + z.width / 2f; val y1 = z.top.toFloat(); val m = (y1 - y0) * .5f; q.p.reset(); q.p.moveTo(x0, y0); q.p.cubicTo(x0, y0 + m, x1, y1 - m, x1, y1); q.m.setPath(q.p, false) }
    }
    private fun col(g: Int, lado: Int) = when (g) { 1 -> Color.AMBAR; 2, 3 -> Color.ROJO; else -> if (lado == 1) PALETA[0] else Color.VERDE }
    override fun onDraw(cv: Canvas) {
        val m = mapa ?: return; val ya = SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceIn(0f, .06f); antes = ya; late += dt; val anima = ValueAnimator.areAnimatorsEnabled()
        for (q in lineas) {
            val g = q.clave?.let { grados[it] } ?: 0; val c = col(g, q.lado); val largo = q.m.length; val peor = q.clave != null && q.clave == m.atora && g >= 2
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = dp(if (peor) 8 else 5).toFloat(); p.color = c and 0xFFFFFF or ((if (peor) (70 + 40 * kotlin.math.sin(late * 4f)).toInt() else 0x33) shl 24); cv.drawPath(q.p, p)
            val b = if (q.lado == 2) ps[0] + ps[1] else ps[q.lado]
            if (anima && g != 3) { q.debe += (if (b < 500) .5f else (ln(b / 500f + 1f) * 1.1f).coerceIn(.8f, 9f)) * dt; while (q.debe >= 1f) { q.debe--; if (q.puntos.size < 26) q.puntos += floatArrayOf(0f, .45f + (b / 4e6f).coerceAtMost(.5f)) }; q.puntos.removeAll { it[0] += it[1] * dt * (if (g == 2) .45f else 1f); it[0] >= 1f } }
            p.style = Paint.Style.FILL; p.color = c; for (x in q.puntos) { q.m.getPosTan(largo * x[0], pos, null); cv.drawCircle(pos[0], pos[1], dp(3).toFloat(), p) }
            val tr = when (q.clave) { "linea" -> m.linea; "cable" -> m.cable; "aire" -> m.aire; "aireTel" -> m.aireTel; else -> null } ?: continue; val s = if (tr.ms == null) "no contesta" else mseg(tr.ms) + if (tr.pierde >= 3) " · pierde ${tr.pierde.toInt()} %" else ""
            q.m.getPosTan(largo * .5f, pos, null); val w = t.measureText(s) / 2 + dp(9); val x = pos[0].coerceIn(w + dp(1), width - w - dp(1)); p.color = Color.FONDO; cv.drawRoundRect(x - w, pos[1] - dp(11), x + w, pos[1] + dp(11), dp(11).toFloat(), dp(11).toFloat(), p); t.color = if (g > 0) c else Color.SUAVE; cv.drawText(s, x, pos[1] + dp(4), t)
        }
        if (isShown && anima) postInvalidateOnAnimation()
    }
}

@SuppressLint("ViewConstructor", "SetTextI18n")
class TuRedPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Tu red dibujada", casa, 1000) {
    private val v = TuRedView(c) { toca(it) }; private val dice = c.texto("Mirando por dónde pasa tu internet…", 18f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.12f); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val b: TextView; private val canales = c.texto("", 14f, Color.AMBAR).apply { setLineSpacing(0f, 1.18f); visibility = GONE }; private var rx = 0L; private var hace = 0
    init {
        cuerpo.addView(dice, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(8), der = dp(8))); cuerpo.addView(v, medidas(TODO, JUSTO, arriba = dp(20))); b = c.boton("Revisar otra vez") { mirar() }; cuerpo.addView(b, medidas(TODO, dp(50), arriba = dp(20))); cuerpo.addView(canales, medidas(TODO, JUSTO, arriba = dp(14), izq = dp(4)))
        tarjeta(16) { addView(c.opcion(R.drawable.ic_canales, "Canales de tus redes", "Si se estorban y a cuál moverlas") { casa.abrir(CanalesCasaPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_estrella, "La mejor de tus redes", "Entra a cada una, mide y se queda en la que gane") { casa.abrir(MejorRedPagina(c, casa)) }) }
        parrafo("El número es lo que cada tramo le suma al ping. Toca un aparato para ver más o ponerle nombre.", 14).textSize = 14f
    }
    override fun alMostrar() { super.alMostrar(); mirar() }
    private fun mirar() { if (TuRed.midiendo) return; b.text = "Revisando…"; hace = 0; val app = context.applicationContext; thread { val m = TuRed.mirar(app); val k = m?.let { CanalCasa.consejo(CanalCasa.mias(app), Motor.estado.antenas) }; post { if (!isAttachedToWindow) return@post; b.text = "Revisar otra vez"; if (m == null) { dice.text = "Conecta el adaptador, o prende el Wi-Fi del teléfono, para dibujar tu red."; return@post }; dice.text = m.dice; dice.setTextColor(when (m.atora?.let { TuRed.grados(m)[it] }) { null -> Color.TEXTO; 1 -> Color.AMBAR; else -> Color.ROJO }); v.poner(m); canales.visibility = if (k == null) GONE else VISIBLE; canales.text = k ?: "" } } }
    private fun toca(id: String) {
        val m = TuRed.ultimo ?: return; val c = context; if (id == "equipos") { casa.abrir(EquiposPagina(c, casa)); return }
        val (t, filas, mac) = when (id) {
            "linea" -> Triple("Internet", listOf("Lo que añade al ping" to mseg(m.linea.ms), "Se pierden" to "${m.linea.pierde.toInt()} %"), null)
            "raiz" -> Triple(m.raiz, listOf("Dirección" to m.puerta, "Marca" to (Marca(c, m.raizMac)), "Aparatos que veo" to "${m.equipos + 1}"), m.raizMac)
            "punto" -> Triple(m.punto ?: "", listOf("Red" to (m.red ?: "—"), "Canal" to "${canalDe(Motor.estado.frecuencia)}", "Marca" to Marca(c, m.puntoMac), "Cable al módem" to (m.cable?.let { mseg(it.ms) } ?: "No contesta al ping")), m.puntoMac)
            "adaptador" -> Triple("Adaptador", listOf("Red" to (m.red ?: "—"), "Señal" to "${Motor.estado.senal} dBm", "Enlace" to "${Motor.estado.mbps} Mbps", "Tarda al aparato" to mseg(m.aire?.ms)), null)
            "wifi" -> Triple(m.tel?.nombre ?: "Wi-Fi", listOf("Señal" to "${m.tel?.senal ?: 0} dBm", "Canal" to "${m.tel?.canal ?: 0}", "Enlace" to "${m.tel?.velocidadMbps ?: 0} Mbps", "Tarda al módem" to mseg(m.aireTel?.ms)), null)
            else -> Triple("Este teléfono", listOf("Por el adaptador" to (Motor.estado.ip?.let { Ip.texto(it.direccion) } ?: "—"), "Por su Wi-Fi" to (m.tel?.ip ?: "—")), null)
        }
        Hoja(c, t) { h -> filas.forEach { (a, x) -> addView(c.renglon(a, x).apply { setPadding(0, dp(9), 0, dp(9)) }) }
            if (mac != null && mac.length == 17) { val n = c.campo("Cómo le dices", Conocidos.etiqueta(mac) ?: ""); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(c.boton("Guardar nombre", true) { Conocidos.etiquetar(mac, n.text.toString()); h.dismiss(); mirar() }, medidas(TODO, dp(50), arriba = dp(12))) } else addView(c.enlace("Listo") { h.dismiss() }, medidas(TODO, JUSTO, arriba = dp(6)))
            if (id == "raiz" && m.equipos > 0) addView(c.enlace("Ver los equipos") { h.dismiss(); casa.abrir(EquiposPagina(c, casa)) }, medidas(TODO, JUSTO, arriba = dp(4))) }
    }
    private fun Marca(c: Context, m: String) = com.lalocf.wifidriver.red.Marcas.de(c, m) ?: "No la dice"
    override fun latido() {
        val tel = if (Suma.red != null) Suma.porSegundo else { val x = android.net.TrafficStats.getTotalRxBytes() - android.net.TrafficStats.getMobileRxBytes(); val d = if (rx in 1..x) x - rx else 0; rx = x; if (Motor.estado.fase == Fase.EN_LINEA) 0 else d }
        v.trafico(if (Motor.estado.fase == Fase.EN_LINEA) Motor.estado.bajadaPs else 0, tel); if (++hace >= 45) mirar()
    }
}

/** Entra un momento a cada red guardada y dice cuál da más. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class MejorRedPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "La mejor de tus redes", casa, 500) {
    private val estado = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val barra = BarraUso(c); private val r = c.columna(); private val lista = c.columna(); private val b: TextView; private var visto = 0L; private var vistas = "?"
    init {
        parrafo("El adaptador entra a cada red que tienes guardada y que está cerca, mide su velocidad y su ping, y se queda en la que gane.", 4)
        b = c.boton("Comparar mis redes", true) { comparar() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(barra, medidas(TODO, dp(4), arriba = dp(14), izq = dp(24), der = dp(24))); cuerpo.addView(estado, medidas(TODO, JUSTO, arriba = dp(10))); cuerpo.addView(r, medidas(TODO, JUSTO))
        seccion("Sola"); tarjeta { addView(c.interruptor("Cambiarse sola", "Si tu red se queda sin internet, llega muy floja o una descarga va mucho más lenta de lo normal, espera a que no la uses, compara y se pasa a la mejor. Máximo una vez por hora.", MejorRed.activa) { MejorRed.activa = it }) }
        seccion("Cuáles entran"); cuerpo.addView(lista, medidas(TODO, JUSTO)); parrafo("Cada red gasta unos 12 MB por prueba. Si una es de un módem con paquete y no quieres gastarlo, déjala fuera.", 12).textSize = 14f
    }
    private fun comparar() {
        if (MejorRed.corriendo) { MejorRed.cancelar(); return }
        if (Motor.estado.fase != Fase.EN_LINEA) { Toast.makeText(context, "Primero conecta el adaptador a una red", Toast.LENGTH_LONG).show(); return }
        conCandado(context) { vibrarSuave(context); keepScreenOn = true; MejorRed.comparar(context) { v -> keepScreenOn = false; if (isAttachedToWindow) { latido(); if (v == null) Toast.makeText(context, if (MejorRed.candidatas(context).size < 2) "Solo veo una red guardada cerca" else "No se terminó la comparación", Toast.LENGTH_LONG).show() } } }
    }
    private fun pinta(v: MejorRed.Vuelta) {
        visto = v.cuando; r.vaciar(); val s = v.notas.sortedByDescending { it.puntos }; val alto = s.maxOf { it.mbps }.coerceAtLeast(.1f); val c = context
        r.addView(c.tarjeta { s.forEach { n -> val q = n.red == v.quedo; addView(c.columna { setPadding(dp(18), dp(11), dp(18), dp(11)); addView(c.fila { addView(c.texto(n.red, 16f, Color.TEXTO, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(0, JUSTO, 1f, der = dp(8))); addView(c.texto(if (n.entro) "${mbps(n.mbps)} Mbps" else "No entró", 16f, if (q) Color.BIEN else Color.TEXTO, true).apply { fontFeatureSettings = "tnum" }) }); addView(BarraUso(c).apply { poner(n.mbps / alto, if (q) Color.VERDE else PALETA[0]) }, medidas(TODO, dp(6), arriba = dp(8)))
            addView(c.nota((if (q) "Aquí se quedó · " else "") + (if (n.entro) "ping ${mseg(n.ping)}" + (if (n.pierde >= 2) ", pierde ${n.pierde.toInt()} %" else "") + " · " else "") + "${n.senal} dBm"), medidas(TODO, JUSTO, arriba = dp(6))) }) } }, medidas(TODO, JUSTO, arriba = dp(16)))
        r.addView(c.nota("Medido hace ${tiempo((System.currentTimeMillis() - v.cuando) / 1000)}. Solo se cambia si la otra le gana por más de una cuarta parte."), medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4)))
    }
    override fun latido() {
        val on = MejorRed.corriendo; b.di(if (on) "Cancelar" else if (visto > 0) "Comparar otra vez" else "Comparar mis redes"); barra.visibility = if (on) VISIBLE else GONE; if (on) barra.poner(MejorRed.avance, Color.VERDE); estado.visibility = if (on) VISIBLE else GONE; if (on) estado.di("${MejorRed.paso}…")
        if (!on) MejorRed.guardada?.let { if (it.cuando != visto && it.notas.isNotEmpty()) { pinta(it); r.entrar() } }
        val g = Guardado(context); val v = (Motor.estado.redes.filter { g.sacar(it.clave) != null }.map { it.nombre } + g.nombres()).distinct().take(12); val k = v.joinToString("|"); if (k == vistas) return
        vistas = k; lista.vaciar(); if (v.isEmpty()) lista.addView(context.nota("Todavía no hay redes guardadas.")) else lista.addView(context.tarjeta { v.forEach { n -> val x = Motor.estado.redes.firstOrNull { it.nombre == n }; addView(context.interruptor(n, if (x != null) "Se ve ahora, ${x.senal} dBm" else "No se ve cerca", MejorRed.entra(n)) { MejorRed.ponerEntra(n, it) }) } })
    }
}

/** Los trece canales con tus redes encima, para ver de un vistazo si se tapan. */
@SuppressLint("ViewConstructor")
class CanalesCasaView(c: Context) : View(c) {
    private var v = emptyList<CanalCasa.Mia>(); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textSize = 12.5f * c.resources.displayMetrics.scaledDensity }; private var sale = 0f; private val r = Path()
    fun poner(x: List<CanalCasa.Mia>) { v = x; sale = 0f; contentDescription = x.joinToString { "${it.nombre} en el canal ${it.canal}" }; invalidate() }
    override fun onDraw(cv: Canvas) {
        sale = if (ValueAnimator.areAnimatorsEnabled()) sale + (1f - sale) * .09f else 1f; val aba = height - dp(26).toFloat(); fun x(k: Float): Float { return dp(14) + (width - dp(28)) * (k + 1.4f) / 15.8f }
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; cv.drawLine(0f, aba, width.toFloat(), aba, p); for (k in 1..13) { t.color = if (v.any { it.canal == k }) Color.TEXTO else Color.SUAVE; cv.drawText("$k", x(k.toFloat()), aba + dp(18), t) }
        val puestos = ArrayList<FloatArray>(); val choca = CanalCasa.choque(v); v.forEachIndexed { i, m -> val c = if (i == 0) Color.VERDE else PALETA[(i - 1) % PALETA.size]; val a = ((m.senal + 100) / 65f).coerceIn(.3f, 1f) * (aba - dp(40)) * sale; val x0 = x(m.canal - 2.2f); val x1 = x(m.canal + 2.2f); val e = (x1 - x0) * .22f
            r.reset(); r.moveTo(x0, aba); r.cubicTo(x0 + e * .6f, aba, x0 + e * .4f, aba - a, x0 + e, aba - a); r.lineTo(x1 - e, aba - a); r.cubicTo(x1 - e * .4f, aba - a, x1 - e * .6f, aba, x1, aba); p.style = Paint.Style.FILL; p.color = c and 0xFFFFFF or (0x2E shl 24); cv.drawPath(r, p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = if (choca != null && (choca.first === m || choca.second === m)) Color.AMBAR else c; cv.drawPath(r, p)
            t.color = c; var n = m.nombre; while (t.measureText(n) > width * .42f && n.length > 4) n = n.dropLast(2).trimEnd('…') + "…"; val w = t.measureText(n) / 2; val cx = x(m.canal.toFloat()).coerceIn(w + dp(2), width - w - dp(2)); var cy = aba - a - dp(8); while (puestos.any { kotlin.math.abs(it[0] - cx) < it[2] + w + dp(6) && kotlin.math.abs(it[1] - cy) < dp(16) }) cy -= dp(4); puestos += floatArrayOf(cx, cy, w); cv.drawText(n, cx, cy, t) }
        if (1f - sale > .004f) postInvalidateOnAnimation()
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class CanalesCasaPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Canales de tus redes", casa, 2000) {
    private val v = CanalesCasaView(c); private val dice = c.texto("", 16f, Color.TEXTO).apply { setLineSpacing(0f, 1.2f) }; private val l = c.columna(); private var visto = "?"; private var leyendo = false
    init {
        cuerpo.addView(c.tarjeta { setPadding(dp(8), dp(12), dp(8), dp(8)); addView(v, medidas(TODO, dp(190))) }, medidas(TODO, JUSTO, arriba = dp(8))); cuerpo.addView(dice, medidas(TODO, JUSTO, arriba = dp(16), izq = dp(4), der = dp(4))); seccion("Tus redes"); cuerpo.addView(l, medidas(TODO, JUSTO))
        cuerpo.addView(c.boton("Buscar otra vez") { Motor.buscar(); visto = "?"; Toast.makeText(c, "Escuchando los canales…", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(50), arriba = dp(16)))
        tarjeta(16) { addView(c.interruptor("Avisarme si se estorban", "Lo reviso cada cinco minutos mientras el adaptador está conectado.", Avisos.puesto(Avisos.CANAL)) { Avisos.poner(Avisos.CANAL, it) }) }
        parrafo("El canal se cambia en la página del aparato: en un TP-Link es Inalámbrico, Ajustes básicos, Canal. Ahí mismo, 20 MHz de ancho evita que se encimen más.", 14).textSize = 14f
    }
    override fun latido() {
        if (leyendo) return
        leyendo = true; val app = context.applicationContext; thread { val m = runCatching { CanalCasa.mias(app) }.getOrDefault(emptyList()); val vec = Motor.estado.antenas; val k = CanalCasa.consejo(m, vec); post { leyendo = false; if (isAttachedToWindow) pinta(m, k, vec) } }
    }
    private fun pinta(m: List<CanalCasa.Mia>, k: String?, vec: List<Red>) {
        val q = m.joinToString { "${it.nombre} ${it.canal}" } + k; if (q == visto) return
        visto = q; val c = context; v.poner(m); dice.setTextColor(if (k != null) Color.AMBAR else Color.TEXTO)
        dice.text = k ?: when { m.isEmpty() -> "Conecta el adaptador, o el Wi-Fi del teléfono, a una red de 2.4 GHz para verla aquí."; m.size == 1 -> "Solo veo una red tuya en 2.4 GHz, así que no hay con quién estorbarse." + CanalCasa.libre(m[0].nombre, m, vec).let { x -> if (x != m[0].canal && vec.isNotEmpty()) " El canal con menos vecinos es el $x." else "" }; m.map { it.canal }.distinct().size == 1 -> "Usan el mismo canal: se turnan, pero no se enciman. Quedarían mejor separadas."; else -> "Bien: tus redes no se enciman." }
        l.vaciar(); if (m.isNotEmpty()) l.addView(c.tarjeta { m.forEach { x -> addView(c.interruptor("${x.nombre}, canal ${x.canal}", "${x.de}, ${x.senal} dBm. ${if (CanalCasa.sePuede(x.nombre)) "Puedo cambiar su canal" else "No puedo entrar a cambiarla"}", CanalCasa.sePuede(x.nombre)) { CanalCasa.ponerSePuede(x.nombre, it); visto = "?"; latido() }) } })
    }
}
