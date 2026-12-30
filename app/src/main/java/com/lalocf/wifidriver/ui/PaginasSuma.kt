package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Enlaces
import kotlin.concurrent.thread
import kotlin.math.ln

/** Los dos internet entran por la izquierda, cada uno por su camino, y se juntan en el teléfono. */
@SuppressLint("ViewConstructor")
class SumaView(c: Context) : View(c) {
    private class Punto(var x: Float, val lado: Int, val v: Float, val desvio: Float)
    private val puntos = ArrayList<Punto>(); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); fontFeatureSettings = "tnum" }
    private val ps = LongArray(2); private var camino = 0; private val hay = BooleanArray(2); private val debe = FloatArray(2); private var antes = 0L; private var late = 0f; private val visto = FloatArray(2); private val ruta = Path()
    fun poner(adaptador: Long, telefono: Long, camino: Int, conAdaptador: Boolean, conTelefono: Boolean) { ps[0] = adaptador; ps[1] = telefono; this.camino = camino; hay[0] = conAdaptador; hay[1] = conTelefono; "Adaptador ${velocidad(adaptador)}, teléfono ${velocidad(telefono)}, juntos ${velocidad(adaptador + telefono)}".let { if (contentDescription != it) contentDescription = it }; invalidate() }
    private fun usa(l: Int) = hay[l] && (camino == Suma.LOS_DOS || camino == (if (l == 0) Suma.ADAPTADOR else Suma.TELEFONO))
    private fun col(l: Int) = if (l == 0) Color.VERDE else PALETA[0]
    private fun cuanto(b: Long) = if (b < 500) 0f else (ln(b / 500f + 1f) * 2f).coerceIn(.8f, 22f)
    /** El camino es una curva suave de la orilla al centro. */
    private fun y(x: Float, y0: Float, y1: Float): Float { val k = x * x * (3 - 2 * x); return y0 + (y1 - y0) * k }
    override fun onDraw(cv: Canvas) {
        val ya = SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceIn(0f, .06f); antes = ya; late += dt; val quieto = !ValueAnimator.areAnimatorsEnabled(); val s = resources.displayMetrics.scaledDensity
        val x0 = dp(58).toFloat(); val x1 = width - dp(96).toFloat(); val yc = height / 2f; val ys = floatArrayOf(height * .24f, height * .76f)
        for (l in 0..1) { val va = usa(l); p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = dp(if (va) 10 else 2).toFloat(); p.color = if (va) col(l) and 0xFFFFFF or (0x22 shl 24) else Color.LINEA; ruta.reset(); ruta.moveTo(x0, ys[l]); for (i in 1..24) { val k = i / 24f; ruta.lineTo(x0 + (x1 - x0) * k, y(k, ys[l], yc)) }; cv.drawPath(ruta, p)
            if (va && !quieto) { debe[l] += cuanto(ps[l]) * dt; while (debe[l] >= 1f) { debe[l]--; if (puntos.size < 90) puntos += Punto(0f, l, .5f + (ps[l] * 8 / 1e6f / 60f).coerceAtMost(.7f), kotlin.random.Random.nextFloat() * 2 - 1) } } }
        p.style = Paint.Style.FILL; val i = puntos.iterator(); while (i.hasNext()) { val q = i.next(); q.x += q.v * dt; if (q.x >= 1f || !usa(q.lado)) { i.remove(); continue }; val x = x0 + (x1 - x0) * q.x; val yy = y(q.x, ys[q.lado], yc) + q.desvio * dp(4); val a = (q.x / .08f).coerceAtMost(1f) * ((1f - q.x) / .08f).coerceAtMost(1f); p.color = col(q.lado) and 0xFFFFFF or ((255 * a).toInt().coerceIn(0, 255) shl 24); cv.drawRoundRect(x - dp(6), yy - dp(3), x + dp(6), yy + dp(3), dp(3).toFloat(), dp(3).toFloat(), p) }
        adaptador(cv, dp(30).toFloat(), ys[0], usa(0)); abanico(cv, dp(30).toFloat(), ys[1], usa(1))
        for (l in 0..1) { visto[l] += (ps[l] * 8 / 1e6f - visto[l]) * .12f; val yy = ys[l] + if (l == 0) -dp(24) else dp(36); t.textAlign = Paint.Align.LEFT; t.textSize = 13 * s; t.color = Color.SUAVE; val n = if (l == 0) "Adaptador" else if (Suma.conDatos) "Datos" else "Wi-Fi"; cv.drawText(n, x0 + dp(10), yy, t); val w = t.measureText("$n "); t.textSize = 17 * s; t.color = if (usa(l)) col(l) else Color.SUAVE; cv.drawText(if (hay[l]) mbps(visto[l].coerceAtLeast(0f)) else "—", x0 + dp(10) + w, yy, t) }
        // El teléfono, con la suma adentro
        val an = dp(84).toFloat(); val al = dp(124).toFloat(); val fx = x1 + dp(2); p.color = Color.PIEZA_ALTA; cv.drawRoundRect(fx, yc - al / 2, fx + an, yc + al / 2, dp(16).toFloat(), dp(16).toFloat(), p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; cv.drawRoundRect(fx, yc - al / 2, fx + an, yc + al / 2, dp(16).toFloat(), dp(16).toFloat(), p); p.style = Paint.Style.FILL
        val total = visto[0] + visto[1]; t.textAlign = Paint.Align.CENTER; t.color = Color.TEXTO; t.textSize = 25 * s; val txt = mbps(total); while (t.measureText(txt) > an - dp(12)) t.textSize -= s; cv.drawText(txt, fx + an / 2, yc + dp(6), t); t.textSize = 12 * s; t.color = Color.SUAVE; cv.drawText("Mbps", fx + an / 2, yc + dp(24), t); cv.drawText(if (usa(0) && usa(1)) "juntos" else "", fx + an / 2, yc - dp(26), t)
        if (isShown && !quieto) postInvalidateOnAnimation() else { visto[0] = ps[0] * 8 / 1e6f; visto[1] = ps[1] * 8 / 1e6f }
    }
    /** Dos antenas abiertas, el cuerpo y el conector USB hacia abajo. */
    private fun adaptador(cv: Canvas, x: Float, y: Float, va: Boolean) {
        val c = if (va) Color.VERDE else Color.SUAVE; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = dp(5).toFloat(); p.color = c; for (k in listOf(-1, 1)) cv.drawLine(x + k * dp(11), y, x + k * dp(17), y - dp(30), p)
        p.style = Paint.Style.FILL; cv.drawRoundRect(x - dp(18), y - dp(4), x + dp(18), y + dp(13), dp(5).toFloat(), dp(5).toFloat(), p); p.color = Color.SUAVE; cv.drawRoundRect(x - dp(7), y + dp(14), x + dp(7), y + dp(25), dp(1).toFloat(), dp(1).toFloat(), p)
        p.color = Color.FONDO; for (k in listOf(-1, 1)) cv.drawRect(x + k * dp(3) - dp(1), y + dp(17), x + k * dp(3) + dp(1), y + dp(20), p); cv.drawCircle(x, y + dp(4), dp(2).toFloat(), p)
    }
    private fun abanico(cv: Canvas, x: Float, y: Float, va: Boolean) { val c = if (va) PALETA[0] else Color.SUAVE; p.style = Paint.Style.FILL; p.color = c; cv.drawCircle(x, y + dp(12), dp(3).toFloat(), p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat(); p.strokeCap = Paint.Cap.ROUND; for (k in 1..3) { val r = dp(8 * k).toFloat(); p.color = c and 0xFFFFFF or ((if (va) (150 + 105 * kotlin.math.sin(late * 3f - k)).toInt().coerceIn(60, 255) else 255) shl 24); cv.drawArc(x - r, y + dp(12) - r, x + r, y + dp(12) + r, 225f, 90f, false, p) }; p.style = Paint.Style.FILL }
}

/** La descarga dibujándose mientras corre, con una línea en lo más alto. */
@SuppressLint("ViewConstructor")
class CurvaViva(c: Context) : View(c) {
    private var v = FloatArray(0); private var largo = 120; private var color = Color.VERDE; private var techo = 1f; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = Path(); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = c.resources.displayMetrics.scaledDensity * 12f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    fun poner(d: FloatArray, largo: Int, color: Int) { v = d; this.largo = maxOf(largo, d.size, 2); this.color = color; if (d.isEmpty()) techo = 1f; contentDescription = "Velocidad de la descarga"; invalidate() }
    override fun onDraw(cv: Canvas) {
        val aba = height - dp(4).toFloat(); val arr = dp(20).toFloat(); val hi = (v.maxOrNull() ?: 1f).coerceAtLeast(1f); techo += (hi * 1.12f - techo) * .2f
        fun y(x: Float): Float { return aba - (x / techo).coerceIn(0f, 1f) * (aba - arr) }
        fun x(i: Int): Float { return i * width / (largo - 1f) }
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; for (k in 0..2) { val q = arr + (aba - arr) * k / 2; cv.drawLine(0f, q, width.toFloat(), q, p) }; if (v.size < 2) return
        r.reset(); r.moveTo(0f, y(v[0])); for (i in 1 until v.size) { val m = (x(i - 1) + x(i)) / 2; r.cubicTo(m, y(v[i - 1]), m, y(v[i]), x(i), y(v[i])) }; p.strokeWidth = dp(3).toFloat(); p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND; p.color = color; cv.drawPath(r, p); r.lineTo(x(v.size - 1), aba); r.lineTo(0f, aba); r.close(); p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, arr, 0f, aba, color and 0xFFFFFF or (0x55 shl 24), color and 0xFFFFFF, Shader.TileMode.CLAMP); cv.drawPath(r, p); p.shader = null
        val s = "${mbps(hi)} Mbps"; t.color = Color.SUAVE; cv.drawText(s, 0f, dp(13).toFloat(), t); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.AMBAR; cv.drawLine(0f, y(hi), width.toFloat(), y(hi), p); if (kotlin.math.abs(hi * 1.12f - techo) > .05f) postInvalidateOnAnimation()
    }
}

/** Una barra por camino, para verlos frente a frente. */
private fun Context.vueltas(v: List<Tope.Vuelta>) = tarjeta { val alto = v.maxOf { it.prom }; v.forEach { x -> val col = when (x.camino) { Suma.LOS_DOS -> Color.AMBAR; Suma.TELEFONO -> PALETA[0]; else -> Color.VERDE }; addView(columna { setPadding(dp(18), dp(9), dp(18), dp(9)); addView(fila { addView(texto(Tope.nombre(x.camino), 15f, Color.TEXTO), medidas(0, JUSTO, 1f, der = dp(8))); addView(texto("${mbps(x.prom)} Mbps", 15f, if (x.prom == alto) Color.BIEN else Color.TEXTO, true).apply { fontFeatureSettings = "tnum" }) }); addView(BarraUso(context).apply { poner(x.prom / alto, col) }, medidas(TODO, dp(6), arriba = dp(7))) }) } }

// ------------------------------------------------------------------ Sumar
@SuppressLint("SetTextI18n", "ViewConstructor")
class SumaPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Sumar dos internet", casa, 500) {
    private val v = SumaView(c); private val estado = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val modo: Segmentos; private val b: TextView; private val r = c.columna(); private var puestas = -1; private var ultima: List<Tope.Vuelta>? = null
    private val apps = c.opcion(R.drawable.ic_apps, "Apps que usan esto", "…") { casa.abrir(VariasApps(c, casa, "Apps que usan los dos", "Escoge las que descargan o pasan video: tienda, navegador, películas. No pongas juegos ni bancos: con dos internet distintos verían dos direcciones.", { it.packageName in Suma.apps }) { i, si -> Suma.apps = if (si) Suma.apps + i.packageName else Suma.apps - i.packageName }) }
    private val conex = c.renglon("Conexiones ahora", "—"); private val cambia: () -> Unit = { if (isAttachedToWindow) prueba() }
    init {
        cuerpo.addView(v, medidas(TODO, dp(230), arriba = dp(4))); modo = Segmentos(c, listOf("Adaptador", "Los dos", "Wi-Fi"), Suma.camino) { Suma.camino = it; vibrarSuave(c); if (it != Suma.ADAPTADOR && Suma.apps.isEmpty()) sugerir(false); latido(); if (!Tope.corriendo) ultima?.let { v -> resultado(v, false) } }
        cuerpo.addView(modo, medidas(TODO, JUSTO, arriba = dp(8))); cuerpo.addView(estado, medidas(TODO, JUSTO, arriba = dp(12), izq = dp(8), der = dp(8)))
        b = c.boton("¿Me conviene sumar?", true) { mide() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(r, medidas(TODO, JUSTO))
        seccion("Quién lo usa"); tarjeta {
            addView(apps); addView(c.opcion(R.drawable.ic_cohete, "Escogerlas por mí", "Tiendas, navegadores, películas y descargas que tengas") { sugerir(true) })
            addView(c.interruptor("Las descargas de esta app", "Las de «Descargas» abren hasta 8 conexiones: son las que mejor aprovechan los dos.", c.packageName in Suma.apps) { Suma.apps = if (it) Suma.apps + c.packageName else Suma.apps - c.packageName; latido() })
            addView(conex)
        }
        seccion("El segundo internet"); tarjeta { addView(c.eleccion("De dónde sale", "Con datos móviles se gasta tu plan.", listOf("Wi-Fi del teléfono", "Datos móviles"), if (Suma.conDatos) 1 else 0) { Suma.conDatos = it == 1; ultima = null; r.vaciar(); latido() }) }
        parrafo("Tu módem ve dos aparatos, porque el adaptador y el teléfono tienen cada uno su dirección. Pueden estar en la misma red o en dos distintas. Cada conexión va entera por un lado, así que gana lo que abre varias: descargas, tiendas y algunas películas. Un archivo que baja con una sola conexión no va más rápido.", 18).textSize = 14f
        parrafo("Las apps escogidas dejan de usar QUIC e IPv6 mientras tanto, porque esas conexiones no se pueden repartir.", 8).textSize = 14f
    }
    override fun alMostrar() { Tope.alCambiar += cambia; super.alMostrar(); prueba() }
    override fun alOcultar() { super.alOcultar(); Tope.alCambiar -= cambia; if (Tope.corriendo) Tope.cancelar() }
    /** Marca las apps instaladas que casi siempre descargan. */
    private fun sugerir(avisa: Boolean) { val app = context.applicationContext; thread { val v = Apps.instaladas(app).filter { Suma.conviene(it) }.map { it.packageName }; post { Suma.apps = Suma.apps + v + app.packageName; puestas = -1; latido(); if (avisa) Toast.makeText(context, if (v.isEmpty()) "No encontré ninguna de las típicas" else "Listo: ${v.size} apps", Toast.LENGTH_SHORT).show() } } }
    private fun mide() {
        if (Tope.corriendo) { Tope.cancelar(); return }
        val ok = Tope.empezar(listOf(Suma.ADAPTADOR, Suma.TELEFONO, Suma.LOS_DOS), 12) { v, mal -> if (isAttachedToWindow) { if (v.isEmpty()) { r.vaciar(); if (mal.isNotEmpty()) r.addView(context.nota(mal), medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4))) } else resultado(v) } }
        if (!ok) Toast.makeText(context, "Primero conecta el adaptador a una red", Toast.LENGTH_LONG).show() else { vibrarSuave(context); keepScreenOn = true }
    }
    private var curva: CurvaViva? = null; private var dice: TextView? = null
    private fun prueba() {
        if (!Tope.corriendo) { b.text = if (r.childCount > 0) "Medir otra vez" else "¿Me conviene sumar?"; keepScreenOn = false; curva = null; return }
        b.text = "Cancelar"; if (curva == null) { ultima = null; r.vaciar(); curva = CurvaViva(context); dice = context.texto("", 15f, Color.TEXTO, true).apply { fontFeatureSettings = "tnum" }; r.addView(context.tarjeta { setPadding(dp(16), dp(14), dp(16), dp(14)); addView(dice); addView(curva, medidas(TODO, dp(120), arriba = dp(8))); addView(context.nota("Mido el adaptador solo, el Wi-Fi solo y los dos juntos. Tarda menos de un minuto."), medidas(TODO, JUSTO, arriba = dp(8))) }, medidas(TODO, JUSTO, arriba = dp(14))) }
        val d = synchronized(Tope.curva) { Tope.curva.toFloatArray() }; curva?.poner(d, 48, when (Tope.camino) { Suma.LOS_DOS -> Color.AMBAR; Suma.TELEFONO -> PALETA[0]; else -> Color.VERDE }); dice?.text = "${Tope.nombre(Tope.camino)}: ${if (d.isEmpty()) "conectando…" else "${mbps(d.last())} Mbps"}"
    }
    private fun resultado(v: List<Tope.Vuelta>, entra: Boolean = true) {
        val c = context; ultima = v; r.vaciar(); curva = null; val g = Tope.ganancia(v) ?: 0; val solo = v.filter { it.camino != Suma.LOS_DOS }.maxByOrNull { it.prom }!!; val dos = v.first { it.camino == Suma.LOS_DOS }; val misma = Suma.mismoRouter()
        val (t, n) = when { g >= 40 -> "Sí, y mucho: $g % más rápido" to "Juntos dan ${mbps(dos.prom)} Mbps contra ${mbps(solo.prom)} del mejor solo."; g >= 10 -> "Sí: $g % más rápido" to "Juntos dan ${mbps(dos.prom)} Mbps contra ${mbps(solo.prom)} del mejor solo."
            g >= 4 -> "Casi no se gana: $g %" to if (misma) "Uno solo ya casi llega a lo que da tu internet. Con otra red en el teléfono puede subir más." else "Uno de los dos es mucho más lento, así que aporta poco."
            else -> "Aquí no se gana" to if (misma) "Uno solo ya llega a lo que da tu internet: el tope es del módem, no del adaptador. Con otra red en el teléfono sí puede subir." else "Uno de los dos es mucho más lento, o los dos salen del mismo internet." }
        r.addView(c.columna { background = placa(Color.PIEZA, dp(20).toFloat(), if (g >= 10) Color.VERDE else Color.LINEA, dp(1)); setPadding(dp(18), dp(16), dp(18), dp(12)); addView(c.texto(t, 19f, if (g >= 10) Color.BIEN else Color.TEXTO, true)); addView(c.nota(n), medidas(TODO, JUSTO, arriba = dp(4)))
            val mejor = if (g >= 4) Suma.LOS_DOS else solo.camino; addView(c.enlace(if (Suma.camino == mejor) "Ya está puesto" else "Dejar ${Tope.nombre(mejor).replaceFirstChar(Char::lowercase)}") { Suma.camino = mejor; if (mejor != Suma.ADAPTADOR && Suma.apps.isEmpty()) sugerir(false); vibrarSuave(c); latido(); resultado(v, false) }, medidas(TODO, JUSTO, arriba = dp(6))) }, medidas(TODO, JUSTO, arriba = dp(14)))
        r.addView(c.vueltas(v), medidas(TODO, JUSTO, arriba = dp(10))); val otro = v.sumOf { it.otro }; r.addView(c.nota("Gastó ${tamano(v.sumOf { it.gasto })}." + if (otro > 5_000_000) " Ojo: algo más estaba usando internet (${tamano(otro)}), así que repítela con lo demás cerrado." else ""), medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4))); if (entra) r.entrar(); prueba()
    }
    private var red: String? = null; private var vuelta = 0
    override fun latido() {
        val e = Motor.estado; val on = e.fase == Fase.EN_LINEA; val cam = if (Tope.corriendo) Tope.camino else Suma.camino; val hay = Suma.red != null; if (vuelta++ % 10 == 0) red = runCatching { Enlaces.leer(context).nombre }.getOrNull()
        v.poner(if (on) e.bajadaPs else 0, Suma.porSegundo, cam, on, hay); modo.poner(Suma.camino); conex.dato.di(if (on && hay) "${Suma.porAdaptador} por el adaptador, ${Suma.porTelefono} por el ${if (Suma.conDatos) "teléfono" else "Wi-Fi"}" else "—")
        val n = Suma.apps.size; if (n != puestas) { puestas = n; apps.findViewWithTag<TextView>("nota").text = if (n == 0) "Ninguna todavía" else if (n == 1) "1 app" else "$n apps" }
        var col = Color.SUAVE; val dice = when {
            Tope.corriendo -> "Midiendo. No uses internet mientras tanto."
            !on -> "Conecta el adaptador a una red."
            Suma.camino == Suma.ADAPTADOR -> "Todo va por el adaptador, como siempre."
            !hay -> { col = Color.AMBAR; if (Suma.conDatos) "Buscando los datos móviles. Préndelos." else "Prende el Wi-Fi del teléfono y conéctalo: puede ser a la misma red del adaptador o a otra." }
            Suma.apps.isEmpty() -> { col = Color.AMBAR; "Escoge abajo al menos una app." }
            Suma.camino == Suma.TELEFONO -> "Tus apps escogidas van solo por el ${if (Suma.conDatos) "internet del teléfono" else "Wi-Fi del teléfono"}. Lo demás, por el adaptador."
            Suma.mismoRouter() -> "Sumando ${e.red} dos veces: tu módem ve dos aparatos. Sirve si a cada uno le da menos de lo que da tu internet completo."
            else -> "Sumando ${e.red} con ${red ?: if (Suma.conDatos) "los datos del teléfono" else "el Wi-Fi del teléfono"}."
        }
        estado.setTextColor(col); estado.di(dice)
    }
}

// ------------------------------------------------------------------ Tu tope
@SuppressLint("SetTextI18n", "ViewConstructor")
class TopePagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Tu tope de verdad", casa::cerrar) {
    private val num = c.texto("", 60f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; includeFontPadding = false }; private val sub = c.texto("", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }; private val curva = CurvaViva(c); private val b: TextView; private val r = c.columna(); private val gasto = c.nota(""); private var por = if (Suma.camino == Suma.LOS_DOS) Suma.LOS_DOS else Suma.ADAPTADOR
    private val cambia: () -> Unit = { if (isAttachedToWindow) pinta() }
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(18))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(c.tarjeta { setPadding(dp(14), dp(12), dp(14), dp(12)); addView(curva, medidas(TODO, dp(180))) }, medidas(TODO, JUSTO, arriba = dp(16)))
        cuerpo.addView(Segmentos(c, listOf("Adaptador", "Los dos", "Wi-Fi"), por) { por = it; pinta() }, medidas(TODO, JUSTO, arriba = dp(14))); b = c.boton("Medir 30 segundos", true) { toca() }; cuerpo.addView(b, medidas(TODO, dp(56), arriba = dp(12))); cuerpo.addView(gasto, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))); cuerpo.addView(r, medidas(TODO, JUSTO))
        parrafo("Descarga con ${Tope.HILOS} conexiones de varios servidores a la vez, como lo hace una consola. El promedio es lo que de verdad te da; lo más alto es lo mejor que sostuvo dos segundos, que es el número que casi siempre enseñan las consolas y las tiendas.", 18).textSize = 14f
    }
    override fun alMostrar() { Tope.alCambiar += cambia; pinta() }
    override fun alOcultar() { Tope.alCambiar -= cambia; if (Tope.corriendo) Tope.cancelar(); keepScreenOn = false }
    private fun toca() {
        if (Tope.corriendo) { Tope.cancelar(); return }
        val ok = Tope.empezar(listOf(por), 30) { v, mal -> if (isAttachedToWindow) { keepScreenOn = false; if (v.isEmpty()) { r.vaciar(); if (mal.isNotEmpty()) r.addView(context.nota(mal), medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4))); num.text = "—"; sub.text = "Mbps" } else resultado(v[0]) } }
        if (!ok) Toast.makeText(context, "Primero conecta el adaptador a una red", Toast.LENGTH_LONG).show() else { r.vaciar(); keepScreenOn = true; vibrarSuave(context) }
    }
    private fun pinta() {
        val va = Tope.corriendo; b.text = if (va) "Cancelar" else if (r.childCount > 0) "Medir otra vez" else "Medir 30 segundos"; val espera = Tope.mejor(por)?.first ?: Caja.normal(); gasto.text = if (espera > 1) "Va a gastar unos ${"%.0f".format(espera * 30 / 8)} MB." else "A 20 Mbps gasta unos 75 MB."; gasto.visibility = if (va) GONE else VISIBLE
        val d = synchronized(Tope.curva) { Tope.curva.toFloatArray() }; curva.poner(d, 120, when (if (va) Tope.camino else por) { Suma.LOS_DOS -> Color.AMBAR; Suma.TELEFONO -> PALETA[0]; else -> Color.VERDE })
        if (va) { num.text = if (d.isEmpty()) "···" else mbps(d.takeLast(4).average().toFloat()); sub.text = if (d.isEmpty()) "Buscando los servidores más cercanos" else "Mbps · más alto ${mbps(if (d.size < 8) d.max() else d.toList().windowed(8).maxOf { it.average().toFloat() })}" }
        else if (r.childCount == 0) { val m = Tope.mejor(por); num.text = m?.let { mbps(it.first) } ?: "?"; sub.text = if (m != null) "Mbps, lo más alto que has visto aquí\n${horaCorta(java.text.SimpleDateFormat("d 'de' MMMM, h:mm a", java.util.Locale("es", "MX")).format(java.util.Date(m.second)))}" else "¿Hasta cuánto llega tu internet?" }
    }
    private fun resultado(x: Tope.Vuelta) {
        val c = context; r.vaciar(); num.text = mbps(x.prom); sub.text = "Mbps de promedio, hasta ${mbps(x.alto)}"; val enlace = Motor.estado.mbps
        r.addView(c.tarjeta { addView(c.renglon("Promedio", "${mbps(x.prom)} Mbps", Color.BIEN)); addView(c.renglon("Lo más alto", "${mbps(x.alto)} Mbps")); addView(c.renglon("En descargas", megabytes((x.prom * 125_000).toLong()))); addView(c.renglon("Gastó", tamano(x.gasto))); if (x.camino == Suma.ADAPTADOR && enlace > 0) addView(c.renglon("Enlace con el módem", "$enlace Mbps")) }, medidas(TODO, JUSTO, arriba = dp(14)))
        val n = listOfNotNull(if (x.otro > 5_000_000) "Mientras medía, algo más bajó ${tamano(x.otro)}: tu tope es más alto que esto. Cierra lo demás y repite." else null, if (x.camino == Suma.ADAPTADOR && enlace > 0 && x.prom > enlace * .5f) "Vas cerca de lo que aguanta el enlace: aquí el que limita es el Wi-Fi, no tu internet." else if (x.camino == Suma.ADAPTADOR && enlace > 0) "Al enlace le sobra lugar, así que el tope lo pone tu internet o el servidor." else null, x.fallas.takeIf { it.isNotEmpty() }?.joinToString("; ", "No contestaron: ", "."))
        n.forEach { r.addView(c.nota(it), medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))) }
        if (x.camino == Suma.ADAPTADOR) r.addView(c.tarjeta { addView(c.opcion(R.drawable.ic_suma, "¿Y con dos redes?", "Compara el adaptador, el Wi-Fi y los dos juntos") { casa.abrir(SumaPagina(c, casa)) }) }, medidas(TODO, JUSTO, arriba = dp(12))); r.entrar(); vibrarSuave(c); b.text = "Medir otra vez"
    }
}
