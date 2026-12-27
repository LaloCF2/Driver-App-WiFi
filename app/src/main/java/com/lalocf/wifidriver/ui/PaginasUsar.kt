package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Aire
import com.lalocf.wifidriver.red.Falso
import com.lalocf.wifidriver.red.Rumbo
import kotlin.concurrent.thread
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow

private fun hora(m: Int): String { val h = m / 60; return "${if (h % 12 == 0) 12 else h % 12}${if (m % 60 == 0) "" else ":%02d".format(m % 60)} ${if (h < 12) "am" else "pm"}" }

// ------------------------------------------------------------------ Hasta dónde llega
/** De un recorrido alejándose del módem, hasta cuántos metros sirve la señal. */
class Alcance {
    class Punto(val metros: Float, val senal: Float, val perdido: Boolean)
    val puntos = ArrayList<Punto>()
    /** La señal baja con el logaritmo de la distancia; con lo que se caminó se saca qué tanto quitan estas paredes. */
    private fun recta(): Pair<Float, Float>? {
        val v = puntos.filter { it.metros >= 1f && it.senal < 0 }.groupBy { it.metros.toInt() }.map { (m, x) -> ln(m + .5f) to x.map { it.senal }.sorted().let { it[it.size / 2] } }; if (v.size < 4) return null
        val mx = v.map { it.first }.average(); val my = v.map { it.second }.average(); val d = v.sumOf { (it.first - mx).pow(2) }; if (d < .15) return null; val b = v.sumOf { (it.first - mx) * (it.second - my) } / d; return if (b > -1.5) null else (my - b * mx).toFloat() to b.toFloat()
    }
    val lejos get() = puntos.maxOfOrNull { it.metros } ?: 0f
    /** Los metros a los que la señal llega a [dbm]. El segundo dice si se caminó hasta ahí o es una cuenta. */
    fun hasta(dbm: Int): Pair<Float, Boolean>? { val (a, b) = recta() ?: return null; val m = kotlin.math.exp(((dbm - a) / b).toDouble()).toFloat().coerceIn(0f, 200f); return m to (m <= lejos) }
    companion object { const val BUENA = -67; const val UTIL = -76; const val ORILLA = -84 }
}
@SuppressLint("SetTextI18n", "ViewConstructor")
class AlcancePagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Hasta dónde llega", casa::cerrar) {
    private val aros = ArosView(c); private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.08f) }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }; private val b: TextView; private val r = c.columna()
    private var alc = Alcance(); private var pasos = 0; private var t0 = 0L; private var anda = false; private val aire = Aire(c); private val rumbo = Rumbo(c, {}, { if (anda) pasos++ }); private var ceros = 0
    init {
        cuerpo.addView(aros, medidas(TODO, dp(290), arriba = dp(4))); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(10))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6), izq = dp(8), der = dp(8)))
        b = c.boton("", true) { if (anda) terminar(false) else empezar() }; cuerpo.addView(b, medidas(TODO, dp(56), arriba = dp(18))); cuerpo.addView(r, medidas(TODO, JUSTO))
        parrafo("Los metros salen de tus pasos (70 centímetros cada uno), así que camina parejo y siempre alejándote. Es una medida aproximada: una pared de cemento o un refrigerador en medio cambian todo.", 16).textSize = 14f; antes()
    }
    private fun antes() { titulo.text = "Párate junto a tu módem"; sub.text = "Empieza y aléjate caminando en una sola dirección, con el teléfono en la mano, hasta donde quieras o hasta que se corte."; b.text = "Empezar a caminar" }
    override fun alOcultar() { if (anda) terminar(false) }
    private fun empezar() {
        if (aire.senal() >= 0) { Toast.makeText(context, "Conéctate primero a tu módem", Toast.LENGTH_LONG).show(); return }
        alc = Alcance(); pasos = 0; ceros = 0; t0 = System.currentTimeMillis(); anda = true; keepScreenOn = true; r.vaciar(); aros.poner(null, 0f); b.text = "Ya, hasta aquí"; aire.empezar(); rumbo.empezar(); removeCallbacks(late); post(late)
    }
    private val late = object : Runnable { override fun run() {
        if (!anda) return; val s = aire.senal(); val m = pasos * .7f; val con = Motor.estado.fase == Fase.EN_LINEA || !aire.conAdaptador
        ceros = if (s >= 0) ceros + 1 else 0; alc.puntos += Alcance.Punto(m, if (s < 0) s.toFloat() else Float.NaN, s >= 0); aros.caminar(m, s)
        titulo.text = if (s < 0) "$s dBm" else "Sin señal"; titulo.setTextColor(if (s < 0) colorSenal(s) else Color.ROJO); sub.text = "${"%.0f".format(m)} metros · $pasos pasos" + if (pasos == 0 && System.currentTimeMillis() - t0 > 6000) "\nCamina: todavía no noto tus pasos" else ""
        if (ceros > 14 || !con) { terminar(true); return }; postDelayed(this, 400)
    } }
    private fun terminar(corto: Boolean) {
        anda = false; removeCallbacks(late); aire.parar(); rumbo.parar(); keepScreenOn = false; titulo.setTextColor(Color.TEXTO); b.text = "Caminar otra vez"
        val u = alc.hasta(Alcance.UTIL); val g = alc.hasta(Alcance.BUENA); val o = alc.hasta(Alcance.ORILLA)
        if (u == null || g == null || o == null) { if (alc.lejos < 4) { antes(); if (alc.puntos.size > 8) sub.text = "Caminaste muy poquito para saberlo. Aléjate por lo menos unos 5 metros." } else { titulo.text = "Llega igual en todo el camino"; sub.text = "En ${"%.0f".format(alc.lejos)} metros la señal no bajó. Repite el recorrido y aléjate más." }; return }
        fun m(x: Pair<Float, Boolean>) = if (x.first >= 100) "más de 100 m" else "${"%.0f".format(x.first)} m"
        titulo.text = "Sirve bien hasta ${m(u)}"; sub.text = if (corto) "Se cortó a los ${"%.0f".format(alc.lejos)} metros." else if (u.second) "Más allá todavía conecta, pero se pone lento." else "No llegaste tan lejos: lo calculé con cómo iba bajando."; aros.poner(listOf(g.first, u.first, o.first), alc.lejos)
        val d = listOf("Muy buena, para todo" to m(g), "Buena, sin problemas" to m(u), "Apenas conecta" to m(o)); r.vaciar(); r.addView(context.tarjeta { listOf(Color.BIEN, Color.AMBAR, Color.ROJO).zip(d).forEachIndexed { i, (k, x) -> addView(context.renglon(x.first, x.second + if (listOf(g, u, o)[i].second) "" else ", calculado", k)) }; addView(context.renglon("Caminaste", "${"%.0f".format(alc.lejos)} m")) }, medidas(TODO, JUSTO, arriba = dp(16)))
        // Un punto por metro, para que la gráfica guardada vaya en metros y no en segundos
        val v = alc.puntos.groupBy { it.metros.toInt() }.toSortedMap(); val cu = Curva(1f, listOf("metros", "senal_dbm"), listOf(v.keys.map { it.toFloat() }.toFloatArray(), v.values.map { x -> x.filter { !it.senal.isNaN() }.map { it.senal }.let { if (it.isEmpty()) Float.NaN else it.average().toFloat() } }.toFloatArray()))
        Archivos.guardar(Archivos.ALCANCE, "Alcance en ${aire.red() ?: "mi casa"}", "Sirve bien hasta ${m(u)}" + if (corto) ", y se cortó a los ${"%.0f".format(alc.lejos)} m" else "", d + ("Caminaste" to "${"%.0f".format(alc.lejos)} m, $pasos pasos"), t0, System.currentTimeMillis(), aire.red() ?: "", cu)
        Motor.anotar("alcance: buena ${g.first}, útil ${u.first}, orilla ${o.first}, caminó ${alc.lejos}"); r.entrar(); vibrarSuave(context)
    }
}
/** El módem en medio y un aro por cada calidad de señal. Al caminar, un punto se aleja. */
class ArosView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = c.resources.displayMetrics.scaledDensity * 13f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private var aros: List<Float>? = null; private var yo = 0f; private var visto = 0f; private var senal = 0; private var escala = 12f; private var entra = 1f
    init { contentDescription = "Qué tan lejos llega la señal" }
    fun caminar(m: Float, s: Int) { yo = m; senal = s; invalidate() }
    fun poner(v: List<Float>?, m: Float) { aros = v; yo = m; if (v == null) { visto = 0f; escala = 12f; senal = -40 } else if (ValueAnimator.areAnimatorsEnabled()) ValueAnimator.ofFloat(0f, 1f).apply { duration = 900; interpolator = android.view.animation.DecelerateInterpolator(2f); addUpdateListener { entra = it.animatedValue as Float; invalidate() }; start() }; invalidate() }
    override fun onDraw(cv: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val rm = min(width, height) / 2f - dp(6); val a = aros; val meta = if (a != null) a[2].coerceAtMost(110f) * 1.04f else maxOf(12f, yo * 1.25f); escala += (meta - escala) * .12f; visto += (yo - visto) * .15f; fun r(m: Float) = (m / escala * rm).coerceAtMost(rm)
        if (a != null) for (i in 2 downTo 0) { val k = listOf(Color.BIEN, Color.AMBAR, Color.ROJO)[i]; val q = r(a[i]) * entra; p.style = Paint.Style.FILL; p.color = Color.FONDO; cv.drawCircle(cx, cy, q, p); p.color = k and 0xFFFFFF or (0x2E shl 24); cv.drawCircle(cx, cy, q, p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = k; cv.drawCircle(cx, cy, q, p) }
        else { p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; val paso = if (escala > 40) 20 else if (escala > 18) 10 else 5; var m = paso; while (r(m.toFloat()) < rm - 1) { cv.drawCircle(cx, cy, r(m.toFloat()), p); m += paso }; cv.drawCircle(cx, cy, rm, p); t.color = Color.SUAVE; m = paso; while (r(m.toFloat()) < rm - dp(16)) { cv.drawText("$m m", cx, cy - r(m.toFloat()) + dp(16), t); m += paso } }
        p.style = Paint.Style.FILL; p.color = Color.VERDE; cv.drawCircle(cx, cy, dp(9).toFloat(), p); p.color = Color.FONDO; cv.drawCircle(cx, cy, dp(4).toFloat(), p)
        if (a != null) { a.forEachIndexed { i, m -> val y = cy - r(m) * entra; t.color = listOf(Color.BIEN, Color.AMBAR, Color.ROJO)[i]; if (i == 0 || r(m) - r(a[i - 1]) > dp(20)) cv.drawText(if (m >= 100) "+100 m" else "${"%.0f".format(m)} m", cx, y + dp(18), t) } }
        else if (visto > .2f || yo > 0) { val x = cx + r(visto) * .8f; val y = cy + r(visto) * .6f; val k = if (senal < 0) colorSenal(senal) else Color.ROJO; p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = k; cv.drawLine(cx, cy, x, y, p); p.style = Paint.Style.FILL; val l = .5f + .5f * kotlin.math.sin(SystemClock.uptimeMillis() / 220.0).toFloat(); p.color = k and 0xFFFFFF or (0x44 shl 24); cv.drawCircle(x, y, dp(10) + dp(5) * l, p); p.color = k; cv.drawCircle(x, y, dp(7).toFloat(), p) }
        if (isShown && (a == null && yo > 0 || kotlin.math.abs(meta - escala) > .05f)) postInvalidateOnAnimation()
    }
}

// ------------------------------------------------------------------ Concentración
@SuppressLint("SetTextI18n", "ViewConstructor")
class EnfoquePagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Concentración", casa, 1000) {
    private val aro = AroView(c); private val b: TextView; private val mas: TextView; private val minutos = listOf(25, 50, 90, 180); private val elige: Segmentos; private val cuales = c.opcion(R.drawable.ic_apps, "Apps que se quedan sin internet", "…") { escoger() }; private val pie = c.texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER }
    init {
        cuerpo.addView(aro, medidas(TODO, dp(280), arriba = dp(6)))
        elige = Segmentos(c, listOf("25 min", "50 min", "1 h 30", "3 h"), minutos.indexOf(Enfoque.minutos).coerceAtLeast(0)) { Enfoque.minutos = minutos[it]; latido() }; cuerpo.addView(elige, medidas(TODO, JUSTO, arriba = dp(8)))
        b = c.boton("Empezar", true) { toca() }; cuerpo.addView(b, medidas(TODO, dp(56), arriba = dp(16))); mas = c.boton("15 minutos más") { Enfoque.masTiempo(15); latido() }; cuerpo.addView(mas, medidas(TODO, dp(50), arriba = dp(8)))
        cuerpo.addView(pie, medidas(TODO, JUSTO, arriba = dp(12)))
        tarjeta(18) { addView(cuales); addView(c.interruptor("Callar los avisos de la app", "Mientras te concentras, WiFi Driver no te manda nada.", Enfoque.callar) { Enfoque.callar = it }) }
        parrafo("Sirve para jugar, estudiar o trabajar: las apps que escojas se quedan sin internet y lo demás sigue normal. Al terminar regresan solas. No cambia lo que tengas puesto en Tráfico por app, y funciona con el adaptador o sin él.", 14).textSize = 14f
    }
    private fun primeras(f: (Set<String>) -> Unit) { if (Enfoque.apps.isNotEmpty() || Mem.b("enfoqueYa", false)) { f(Enfoque.apps); return }; thread { val v = runCatching { Apps.instaladas(context).filter(Enfoque::distrae).map { it.packageName }.toSet() }.getOrDefault(emptySet()); post { Mem.pon("enfoqueYa", true); Enfoque.apps = v; f(v) } } }
    override fun alMostrar() { super.alMostrar(); primeras { latido() } }
    private fun toca() {
        if (Enfoque.activo) { Hoja(context, "¿Ya quieres dejarlo?") { h -> addView(context.nota("Te faltan ${tiempo(Enfoque.queda())}. Tus apps recuperan el internet."), medidas(TODO, JUSTO, arriba = dp(6))); addView(context.boton("Seguir concentrado", true) { h.dismiss() }, medidas(TODO, dp(52), arriba = dp(16))); addView(context.boton("Dejarlo") { h.dismiss(); Enfoque.terminar(false); latido() }, medidas(TODO, dp(50), arriba = dp(8))) }; return }
        if (Enfoque.apps.isEmpty()) { escoger(); return }
        fun va() { Enfoque.empezar(Enfoque.minutos); val pm = context.packageManager; Enfoque.apps.forEach { k -> runCatching { Motor.cortar(pm.getApplicationInfo(k, 0).uid) } }; vibrarSuave(context); latido() }
        // Sin el adaptador hace falta la VPN de la app para poder cortarles el internet
        if (DriverService.actual?.conTunel == true) va() else casa.pedirVpn { si -> if (si) va() else Toast.makeText(context, "Sin ese permiso no se les puede cortar el internet", Toast.LENGTH_LONG).show() }
    }
    private fun escoger() = casa.abrir(EscogeVarias(context, casa, "¿Cuáles te distraen?", Enfoque.apps, Enfoque::distrae) { Enfoque.apps = it })
    override fun latido() {
        val si = Enfoque.activo; aro.poner(if (si) 1 - Enfoque.avance() else 1f, if (si) reloj(Enfoque.queda()) else reloj(Enfoque.minutos * 60L), if (si) "te faltan" else "de concentración", si); elige.visibility = if (si) GONE else VISIBLE; mas.visibility = if (si) VISIBLE else GONE; b.text = if (si) "Dejarlo" else "Empezar"
        val n = Enfoque.apps.size; cuales.findViewWithTag<TextView>("nota").text = if (n == 0) "Ninguna todavía" else if (n == 1) "1 app" else "$n apps"; val s = Enfoque.semana(); pie.text = if (s > 0) "Esta semana llevas ${tiempo(s * 60L)}" else ""
    }
    private fun reloj(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
/** Un aro que se va vaciando. */
class AroView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }; private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum" }; private var va = 1f; private var meta = 1f; private var grande = ""; private var chico = ""; private var vivo = false; private val r = RectF()
    fun poner(x: Float, a: String, b: String, on: Boolean) { meta = x; grande = a; chico = b; vivo = on; contentDescription = "$a $b"; invalidate() }
    override fun onDraw(cv: Canvas) {
        va = if (ValueAnimator.areAnimatorsEnabled()) va + (meta - va) * .1f else meta; val g = dp(14).toFloat(); val l = min(width, height) / 2f - g - dp(10); val cx = width / 2f; val cy = height / 2f; r.set(cx - l, cy - l, cx + l, cy + l); p.style = Paint.Style.STROKE; p.strokeWidth = g; p.color = Color.PIEZA_ALTA; cv.drawArc(r, 0f, 360f, false, p)
        if (vivo) { val o = .5f + .5f * kotlin.math.sin(SystemClock.uptimeMillis() / 900.0).toFloat(); p.strokeWidth = g + dp(8) * o; p.color = Color.VERDE and 0xFFFFFF or (0x22 shl 24); cv.drawArc(r, -90f, 360f * va, false, p); p.strokeWidth = g }
        p.color = if (vivo) Color.VERDE else Color.LINEA; if (va > .002f) cv.drawArc(r, -90f, 360f * va, false, p)
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); t.color = Color.TEXTO; t.textSize = dp(if (grande.length > 5) 44 else 58).toFloat(); cv.drawText(grande, cx, cy + dp(14), t); t.typeface = Typeface.create("sans-serif", Typeface.NORMAL); t.color = Color.SUAVE; t.textSize = dp(16).toFloat(); cv.drawText(chico, cx, cy + dp(42), t)
        if (isShown && ValueAnimator.areAnimatorsEnabled() && (vivo || kotlin.math.abs(meta - va) > .002f)) postInvalidateOnAnimation()
    }
}
/** Escoger varias apps de una vez. Las que ya estaban y las sugeridas salen arriba. */
@SuppressLint("ViewConstructor")
class EscogeVarias(c: Context, casa: Anfitrion, titulo: String, private var puestas: Set<String>, primero: (android.content.pm.ApplicationInfo) -> Boolean, private val f: (Set<String>) -> Unit) : Pagina(c, titulo, casa::cerrar) {
    init { val l = c.columna(); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(6))); l.addView(c.texto("Buscando tus apps…", 15f, Color.SUAVE)); val antes = puestas
        thread { val a = Apps.instaladas(c).map { it to Apps.vista(c, it) }.sortedWith(compareByDescending<Pair<android.content.pm.ApplicationInfo, AppVista>> { it.first.packageName in antes }.thenByDescending { primero(it.first) }.thenBy { it.second.nombre.lowercase() })
            post { l.vaciar(); l.addView(c.tarjeta { a.forEach { (i, v) -> val x = c.interruptor(v.nombre, "", i.packageName in puestas) { si -> puestas = if (si) puestas + i.packageName else puestas - i.packageName; f(puestas) } as LinearLayout; x.addView(iconoApp(c, v.icono), 0, medidas(dp(32), dp(32), der = dp(14))); addView(x) } }) } } }
}

// ------------------------------------------------------------------ Avisos
@SuppressLint("SetTextI18n", "ViewConstructor")
class AvisosPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Avisos", casa::cerrar) {
    init { armar() }
    private fun armar() { val c = context; cuerpo.vaciar()
        val puede = c.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled(); if (!puede) cuerpo.addView(c.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(18), dp(14), dp(18), dp(8)); addView(c.texto("Android no me deja avisarte", 16f, Color.AMBAR, true)); addView(c.enlace("Permitir las notificaciones") { runCatching { c.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.packageName)) } }, medidas(JUSTO, JUSTO)) }, medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(10)))
        parrafo("Cuentan mientras el adaptador está conectado, aunque la app esté cerrada. Ninguno se repite a cada rato.", 4)
        seccion("Tu internet"); tarjeta { Avisos.TODOS.forEach { a -> addView(c.interruptor(a.nombre, a.nota, Avisos.puesto(a.id)) { Avisos.poner(a.id, it) }) } }
        seccion("Tu red y tus apps"); tarjeta { addView(c.interruptor("Se conectó un equipo nuevo", "Uno que no se había visto en tu red.", Ajustes.avisarEquipos) { Ajustes.avisarEquipos = it }); addView(c.interruptor("Una app gasta de más", "Si en un día usa el triple de lo suyo.", Tragona.activa) { Tragona.activa = it }) }
        seccion("Tu paquete"); tarjeta { val v = listOf(50, 70, 80, 90); addView(c.eleccion("Avisarme cuando lleve", if (Paquete.puesto) "Y otra vez cuando se acabe." else "Primero di de cuántos GB es en «Tu paquete».", v.map { "$it %" }, v.indexOf(Avisos.paquete).coerceAtLeast(0)) { Avisos.paquete = v[it] }); if (!Paquete.puesto) addView(c.opcion(R.drawable.ic_consumo, "Poner mi paquete", "") { casa.abrir(PaquetePagina(c, casa)) }) }
        seccion("Horas de silencio"); tarjeta { addView(c.interruptor("Callarme de noche", "No suena nada entre estas horas.", Avisos.silencio) { Avisos.silencio = it; armar() })
            if (Avisos.silencio) { fun op(n: String, v: Int, f: (Int) -> Unit) = addView(c.renglonTocable(n, hora(v)) { TimePickerDialog(c, android.R.style.Theme_Material_Dialog, { _, h, m -> f(h * 60 + m); armar() }, v / 60, v % 60, false).show() }.apply { setPadding(dp(18), dp(12), dp(18), dp(12)) })
                op("Desde", Avisos.desde) { Avisos.desde = it }; op("Hasta", Avisos.hasta) { Avisos.hasta = it } } }
        tarjeta(14) { addView(c.opcion(R.drawable.ic_rayo, "Reglas", "Avisos y acciones a tu medida") { casa.abrir(OrdenesPagina(c, casa)) }) }
    }
}

// ------------------------------------------------------------------ De visita
@SuppressLint("SetTextI18n", "ViewConstructor")
class VisitasPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "De visita", casa::cerrar) {
    init { armar() }
    override fun alMostrar() = armar()
    private fun armar() { val c = context; cuerpo.vaciar(); val e = Motor.estado; val red = if (e.fase == Fase.EN_LINEA) e.red else ""; val aqui = if (red.isEmpty()) null else Visitas.de(red)
        parrafo("Guarda cómo le va mejor al adaptador en casa de alguien que te dio su clave. Al llegar se pone solo y al irte regresan tus ajustes de siempre.", 4)
        if (red.isNotEmpty() && aqui == null) cuerpo.addView(c.boton("Estoy de visita en «$red»", true) { nueva(red) }, medidas(TODO, dp(54), arriba = dp(16)))
        else if (red.isEmpty()) parrafo("Conéctate con el adaptador a la red de esa casa y regresa aquí para guardarla.", 10, Color.AMBAR)
        if (aqui != null) { seccion("Estás aquí"); ficha(aqui, true) }
        val v = Visitas.todas().filter { it.red != red }; if (v.isNotEmpty()) { seccion("Otras casas"); v.forEach { ficha(it, false) } }
        parrafo("En una visita la app no busca quién más está conectado ni avisa de equipos nuevos: esa red es de alguien más. La clave la escribes tú, con permiso del dueño; la app no saca claves de nadie.", 16).textSize = 14f
    }
    private fun ficha(x: Visitas.Casa, aqui: Boolean) = tarjeta(10) { val c = context; addView(c.columna { setPadding(dp(18), dp(12), dp(18), dp(4)); addView(c.fila { addView(c.icono(R.drawable.ic_casa, if (aqui) Color.VERDE else Color.SUAVE), medidas(dp(24), dp(24), der = dp(12))); addView(c.columna { addView(c.texto(x.lugar, 18f, Color.TEXTO, true)); addView(c.texto("${x.red} · ${if (x.veces == 1) "una visita" else "${x.veces} visitas"}", 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)) })
            if (x.nota.isNotEmpty()) addView(c.texto(x.nota, 15f).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8))) })
        addView(c.renglon("Lo mejor que ha dado", if (x.mejor > 0) "${mbps(x.mejor)} Mbps, ping ${mseg(x.ping)}" else "Haz una prueba de velocidad ahí")); addView(c.renglon("Se pone", "DNS ${Ajustes.listaDns.getOrNull(x.dns)?.nombre?.lowercase() ?: "del router"}, perfil ${Perfil.nombres.getOrElse(x.perfil) { "Normal" }}"))
        addView(c.fila { gravity = Gravity.END; addView(c.enlace("Quitar") { Hoja(c, "¿Quitar ${x.lugar}?") { h -> addView(c.nota("La contraseña de esa red se queda en Redes guardadas."), medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Quitarla", true) { h.dismiss(); Visitas.quitar(x.red); if (aqui) DriverService.actual?.rehacerTunel(); armar() }, medidas(TODO, dp(50), arriba = dp(16))); addView(c.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) } }); addView(c.enlace("Cambiar") { cambiar(x) }); if (aqui) addView(c.enlace("Buscar lo mejor") { mejor(x) }) }) }
    private fun nueva(red: String) = Hoja(context, "¿De quién es esta casa?", true) { h -> val l = context.campo("Casa de mi tía"); val n = context.campo("Dónde agarra mejor, un recado… (opcional)"); addView(l, medidas(TODO, JUSTO, arriba = dp(12))); addView(n, medidas(TODO, JUSTO, arriba = dp(10)))
        addView(context.boton("Guardar", true) { val s = l.text.toString().trim(); if (s.isEmpty()) Toast.makeText(context, "Ponle un nombre", Toast.LENGTH_SHORT).show() else { h.dismiss(); Visitas.poner(Visitas.nueva(red, s.take(40), n.text.toString().trim().take(200))); Visitas.alConectar(red); DriverService.actual?.rehacerTunel(); armar() } }, medidas(TODO, dp(52), arriba = dp(16))) }
    private fun cambiar(x: Visitas.Casa) = Hoja(context, x.lugar) { h -> val c = context; val l = c.campo("Nombre", x.lugar); val n = c.campo("Nota", x.nota); var d = x.dns; var p = x.perfil; addView(l, medidas(TODO, JUSTO, arriba = dp(12))); addView(n, medidas(TODO, JUSTO, arriba = dp(10)))
        addView(c.texto("DNS ahí", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(18), abajo = dp(8))); addView(Segmentos(c, listOf("Router", "Cloudflare", "Google", "Quad9"), d.coerceIn(0, 3)) { d = it }, medidas(TODO, JUSTO)); addView(c.texto("Perfil ahí", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(18), abajo = dp(8))); addView(Segmentos(c, listOf("Normal", "Jugar", "Descargar", "Ahorrar"), p.coerceIn(0, 3)) { p = it }, medidas(TODO, JUSTO))
        addView(c.boton("Guardar", true) { h.dismiss(); Visitas.refrescar((Visitas.de(x.red) ?: x).con(lugar = l.text.toString().trim().take(40).ifEmpty { x.lugar }, nota = n.text.toString().trim().take(200), dns = d, perfil = p)); armar() }, medidas(TODO, dp(52), arriba = dp(18))) }
    /** Compara los DNS en esa casa y deja el más rápido. No toca nada del router ajeno. */
    private fun mejor(x: Visitas.Casa) { Toast.makeText(context, "Comparando los DNS de aquí…", Toast.LENGTH_SHORT).show(); thread { val ip = Motor.estado.ip; val v = (listOf(0 to (ip?.let { Ip.texto(it.dns1) } ?: "")) + (1..3).map { it to Ajustes.listaDns[it].a }).filter { it.second.isNotEmpty() && it.second != "0.0.0.0" }.mapNotNull { (i, s) -> com.lalocf.wifidriver.red.Sondas.dns(s, 6).first?.let { i to it } }
        val m = v.minByOrNull { it.second }; post { if (m == null) Toast.makeText(context, "Ninguno contestó", Toast.LENGTH_SHORT).show() else { val r = v.firstOrNull { it.first == 0 }; val q = if (r != null && r.second < m.second + 8) r else m; Visitas.refrescar((Visitas.de(x.red) ?: x).con(dns = q.first)); Toast.makeText(context, "Aquí conviene ${Ajustes.listaDns[q.first].nombre}: ${mseg(q.second)}", Toast.LENGTH_LONG).show(); armar() } } } }
}
