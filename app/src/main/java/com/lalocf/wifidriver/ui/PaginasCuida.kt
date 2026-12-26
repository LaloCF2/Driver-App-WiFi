package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Marcas
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.min

private val MX = Locale("es", "MX")
private fun colorNota(x: Float) = when { x >= 8 -> Color.BIEN; x >= 6 -> Color.AMBAR; else -> Color.ROJO }

// ------------------------------------------------------------------ Calificación
@SuppressLint("ViewConstructor")
class NotaPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Calificación del día", casa::cerrar) {
    private val aro = AroNota(c); private val barras = BarrasNota(c) { muestra(it) }; private val que = c.columna(); private var v: List<Pair<LocalDate, Nota.DiaNota?>> = emptyList()
    init {
        cuerpo.addView(aro, medidas(TODO, dp(250), arriba = dp(6))); cuerpo.addView(que, medidas(TODO, JUSTO, arriba = dp(6)))
        seccion("Últimos 14 días"); tarjeta { setPadding(dp(14), dp(14), dp(14), dp(10)); addView(barras, medidas(TODO, dp(150))) }
        parrafo("Empieza en 10 y baja con los cortes, el ping alto, la señal floja y cuando va más lento de lo normal. Solo cuenta los ratos con el adaptador conectado; con menos de 20 minutos no hay calificación.", 14).textSize = 14f
    }
    override fun alMostrar() { thread { val x = runCatching { Nota.dias() }.getOrDefault(emptyList()); post { v = x; barras.poner(x.map { it.second?.nota }, x.map { it.first }); muestra(x.indexOfLast { it.second != null }.let { if (it < 0) x.size - 1 else it }) } } }
    private fun muestra(i: Int) {
        val (d, n) = v.getOrNull(i) ?: return; barras.puesto = i; barras.invalidate(); val hoy = LocalDate.now(); val dia = when (d) { hoy -> "Hoy"; hoy.minusDays(1) -> "Ayer"; else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, MX).replaceFirstChar { it.uppercase() } + " ${d.dayOfMonth}" }
        aro.poner(n?.nota, n?.let { Nota.palabra(it.nota) } ?: "Sin datos", dia); que.vaciar()
        if (n == null) { que.addView(context.texto(if (d == hoy) "Todavía no hay suficiente de hoy. Usa el adaptador un rato y vuelve." else "Ese día no se usó el adaptador lo suficiente.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }); return }
        que.addView(context.tarjeta { if (n.restas.isEmpty()) addView(context.renglon("Todo estuvo bien", "", Color.BIEN)); n.restas.forEach { r -> addView(context.columna { setPadding(dp(18), dp(10), dp(18), dp(10)); addView(context.fila { addView(context.texto(r.que, 16f).apply { setLineSpacing(0f, 1.1f) }, medidas(0, JUSTO, 1f, der = dp(12))); addView(context.texto("−${"%.1f".format(r.puntos)}", 16f, Color.AMBAR, true).apply { fontFeatureSettings = "tnum" }) }); addView(context.texto(r.remedio, 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.12f) }, medidas(TODO, JUSTO, arriba = dp(2))) }) } })
        que.enCascada()
    }
}
private class AroNota(c: Context) : View(c) {
    private var nota: Float? = null; private var t1 = ""; private var t2 = ""; private var visto = 0f; private var antes = 0L; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF(); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); fontFeatureSettings = "tnum" }
    fun poner(x: Float?, palabra: String, dia: String) { nota = x; t1 = palabra; t2 = dia; antes = 0; contentDescription = "$dia: ${x?.let { "%.1f de 10, ".format(it) } ?: ""}$palabra"; invalidate() }
    override fun onDraw(cv: Canvas) {
        val n = nota ?: 0f; val ya = SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceAtMost(.05f); antes = ya; visto += (n - visto) * (1 - Math.exp(-dt * 5.0).toFloat())
        val l = min(width, height) * .82f; val x = width / 2f; val y = height / 2f; r.set(x - l / 2, y - l / 2, x + l / 2, y + l / 2); p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = dp(14).toFloat(); p.color = Color.PIEZA; cv.drawArc(r, 135f, 270f, false, p)
        if (visto > .05f) { val c = colorNota(visto); p.color = c and 0xFFFFFF or (50 shl 24); p.strokeWidth = dp(24).toFloat(); cv.drawArc(r, 135f, 27f * visto, false, p); p.strokeWidth = dp(14).toFloat(); p.color = c; cv.drawArc(r, 135f, 27f * visto, false, p) }
        t.color = if (nota == null) Color.SUAVE else Color.TEXTO; t.textSize = dp(64).toFloat(); cv.drawText(if (nota == null) "–" else "%.1f".format(visto), x, y + dp(18), t); t.textSize = dp(17).toFloat(); t.color = if (nota == null) Color.SUAVE else colorNota(n); cv.drawText(t1, x, y + dp(48), t); t.color = Color.SUAVE; t.textSize = dp(15).toFloat(); cv.drawText(t2, x, y - dp(52), t)
        if (kotlin.math.abs(n - visto) > .01f) postInvalidateOnAnimation()
    }
}
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class BarrasNota(c: Context, private val toca: (Int) -> Unit) : View(c) {
    private var v: List<Float?> = emptyList(); private var d: List<LocalDate> = emptyList(); var puesto = -1; private var llego = 0L; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    fun poner(x: List<Float?>, dias: List<LocalDate>) { v = x; d = dias; llego = SystemClock.uptimeMillis(); contentDescription = "Calificación de cada día"; invalidate() }
    override fun onTouchEvent(e: MotionEvent): Boolean { if (v.isEmpty()) return false; if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) { parent.requestDisallowInterceptTouchEvent(e.action == MotionEvent.ACTION_DOWN); val i = (e.x / (width.toFloat() / v.size)).toInt().coerceIn(0, v.size - 1); if (i != puesto) toca(i) }; return true }
    override fun onDraw(cv: Canvas) {
        if (v.isEmpty()) return; val an = width.toFloat() / v.size; val h = height - dp(24).toFloat(); val k = ((SystemClock.uptimeMillis() - llego) / 600f).coerceAtMost(1f); val g = an * .3f; t.textSize = dp(12).toFloat()
        v.forEachIndexed { i, n -> val x = an * (i + .5f); val a = 1 - (1 - (k * 1.5f - i * .035f).coerceIn(0f, 1f)).let { it * it * it }; val top = if (n == null) h - dp(5) else h - (h * .94f) * (n / 10f) * a; p.color = if (n == null) Color.LINEA else colorNota(n) and 0xFFFFFF or ((if (i == puesto) 255 else 130) shl 24); cv.drawRoundRect(x - g, minOf(top, h - dp(5)), x + g, h, g, g, p)
            t.color = if (i == puesto) Color.TEXTO else Color.SUAVE; cv.drawText(d[i].dayOfWeek.getDisplayName(TextStyle.NARROW, MX), x, height - dp(5).toFloat(), t) }
        if (k < 1f) postInvalidateOnAnimation()
    }
}

// ------------------------------------------------------------------ Seguridad de tu red
@SuppressLint("ViewConstructor")
class SeguridadPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "¿Mi red es la de siempre?", casa::cerrar) {
    private val estado = c.columna(); private val lista = c.columna()
    init {
        cuerpo.addView(estado, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(lista, medidas(TODO, JUSTO))
        tarjeta(16) { addView(c.interruptor("Vigilar solo", "Cada media hora, y te aviso si algo cambia.", Vigilante.activo) { Vigilante.activo = it }) }
        seccion("Qué revisa"); parrafo("• Que nadie más use el nombre de tu red. Una copia sin contraseña es el truco para robar claves.\n• Que el router siga siendo el mismo aparato.\n• Que su DNS no cambie ni te mande a páginas falsas.\n• Que la contraseña y el tipo de seguridad sigan igual.")
    }
    override fun alMostrar() { pintar(); if (Motor.estado.fase == Fase.EN_LINEA && System.currentTimeMillis() - Vigilante.ultima > 300_000) revisa() }
    override fun alCambiar() = pintar()
    private fun revisa() { Vigilante.revisar(context, true) { pintar() }; pintar() }
    private fun pintar() {
        val red = Motor.estado.red.ifEmpty { if (Donde.clave.startsWith("wifi:")) Donde.clave.substring(5) else "" }; val v = Vigilante.hallazgos(red); val on = Motor.estado.fase == Fase.EN_LINEA; estado.vaciar(); lista.vaciar(); val grave = v.any { it.grave }
        estado.addView(context.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(18), dp(22), dp(18), dp(20)); background = placa(Color.PIEZA, dp(18).toFloat(), if (grave) Color.ROJO else 0, if (grave) dp(1) else 0)
            val col = if (Vigilante.revisando) Color.SUAVE else if (grave) Color.ROJO else if (v.isNotEmpty()) Color.AMBAR else if (red.isEmpty() || Vigilante.conocidos(red).isEmpty()) Color.SUAVE else Color.BIEN; addView(context.icono(R.drawable.ic_escudo, col, 56), medidas(dp(56), dp(56)))
            addView(context.texto(when { Vigilante.revisando -> "Revisando «$red»…"; red.isEmpty() -> "Conecta el adaptador"; grave -> "Hay algo raro en «$red»"; v.isNotEmpty() -> "«$red» cambió un poco"; Vigilante.conocidos(red).isEmpty() -> "Todavía no la conozco"; else -> "«$red» es la de siempre" }, 21f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(10)))
            if (on && !Vigilante.revisando) addView(context.boton("Revisar ahora", !grave) { revisa() }, medidas(TODO, dp(50), arriba = dp(14))) })
        if (v.isNotEmpty()) lista.addView(context.columna { v.forEach { h -> addView(context.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(18), dp(14), dp(18), dp(10)); addView(context.fila { addView(context.icono(if (h.grave) R.drawable.ic_info else R.drawable.ic_antena, if (h.grave) Color.ROJO else Color.AMBAR, 22), medidas(dp(22), dp(22), der = dp(10))); addView(context.texto(h.titulo, 17f, Color.TEXTO, true), medidas(0, JUSTO, 1f)) }); addView(context.texto(h.texto, 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6)))
            addView(context.fila { gravity = Gravity.END or Gravity.CENTER_VERTICAL; if (h.id.startsWith("dns_") || h.id.startsWith("secuestro")) addView(context.enlace("Cambiar mi DNS") { casa.abrir(DnsPagina(context, casa)) }); addView(context.enlace("Yo lo hice") { Vigilante.estaBien(red, h); pintar() }) }, medidas(TODO, JUSTO, arriba = dp(4))) }, medidas(TODO, JUSTO, arriba = dp(12))) } })
        val r = Mem.s("router_$red")?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: return
        lista.addView(context.texto("Lo que sé de ella", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(24), abajo = dp(10), izq = dp(4))); lista.addView(context.tarjeta {
            r.optString("puerta").let { if (it.isNotEmpty()) addView(context.renglon("Router", Marcas.de(context, it) ?: it)) }; r.optString("seg").let { if (it.isNotEmpty()) addView(context.renglon("Seguridad", Vigilante.nombre(it).replaceFirstChar { x -> x.uppercase() })) }; r.optString("dns").let { if (it.isNotEmpty()) addView(context.renglon("DNS", it)) }; addView(context.renglon("Antenas conocidas", "${Vigilante.conocidos(red).size}")) })
    }
}

// ------------------------------------------------------------------ Entrar a la red de una plaza o un hotel
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled", "ClickableViewAccessibility")
class PortalPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Entrar a esta red", casa::cerrar, tope = 4000) {
    private val web = WebView(c); private val aviso = c.texto("Abriendo la página de la red…", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(6), dp(16), dp(10)) }; private var viva = false; private var revisando = false; private var muerta = false
    init {
        cuerpo.setPadding(0, 0, 0, 0); cuerpo.addView(aviso, medidas(TODO, JUSTO)); val marco = android.widget.FrameLayout(c); marco.addView(web, android.widget.FrameLayout.LayoutParams(TODO, TODO)); cuerpo.addView(marco, medidas(TODO, c.resources.displayMetrics.heightPixels - dp(150))); web.setBackgroundColor(-1); web.setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }; web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; allowFileAccess = false; allowContentAccess = false }
        web.webViewClient = object : WebViewClient() {
            // Solo páginas: nada de abrir otras apps desde una red que no es tuya
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.scheme != "http" && r.url.scheme != "https"
            override fun onPageFinished(v: WebView, u: String?) { aviso.text = u?.let { android.net.Uri.parse(it).host }?.let { "$it, la página de esta red. No pongas aquí contraseñas que uses en otro lado." } ?: ""; revisa() }
            // Si Android mata al que dibuja la página, sin esto se cierra toda la app
            override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { Motor.anotar("se cerró el visor de páginas"); muerta = true; (v.parent as? android.view.ViewGroup)?.removeView(v); v.destroy(); if (viva) { viva = false; casa.cerrar() }; return true }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: android.webkit.WebResourceError) { if (r.isForMainFrame) { aviso.text = "La página no abrió. Toca la flecha para intentar otra vez."; revisa() } }
        }
        cabeza.addView(c.icono(R.drawable.ic_antes, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Volver a cargar"; tocable(0, 24) { web.loadUrl(Portal.PRUEBA) } }, medidas(dp(48), dp(48), der = dp(8)))
    }
    override fun alMostrar() { viva = true; web.onResume(); web.loadUrl(Portal.pagina ?: Portal.PRUEBA); postDelayed(cada, 5000) }
    override fun alOcultar() { viva = false; if (!muerta) web.onPause(); removeCallbacks(cada) }
    private val cada = object : Runnable { override fun run() { if (viva) { revisa(); postDelayed(this, 5000) } } }
    private fun revisa() { if (revisando) return; revisando = true; thread { val ok = Portal.libre(); post { revisando = false; if (ok && viva) { viva = false; Portal.listo(); Toast.makeText(context, "Listo, ya tienes internet", Toast.LENGTH_SHORT).show(); casa.cerrar() } } } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); if (muerta) return; muerta = true; web.stopLoading(); (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() }
}
