package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Medir
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/** Velocidad, ping y señal en grande, para dejarlo en la tablet o en un monitor. */
class TableroPagina(c: Context, casa: Anfitrion) : Pagina(c, "Tablero", casa::cerrar, tope = 4000) {
    private val v = TableroView(c); @Volatile private var viva = false
    private val r = object : Runnable { override fun run() { if (!viva) return; v.latido(); postDelayed(this, 1000) } }
    init { cuerpo.setPadding(dp(16), 0, dp(16), dp(16)); cuerpo.addView(v, medidas(TODO, 0, 1f)) }
    override fun alMostrar() {
        viva = true; keepScreenOn = true; barras(false); Motor.mirar(true); post(r)
        thread(name = "tablero") { while (viva) { val p = if (Motor.estado.fase == Fase.EN_LINEA) Medir.ping("1.1.1.1", 4, 150) { viva } else null; post { v.ping = p?.mediana }; Thread.sleep(1500) } }
    }
    override fun alOcultar() { viva = false; keepScreenOn = false; barras(true); Motor.mirar(false); removeCallbacks(r) }
    private fun barras(si: Boolean) { val w = (context as? Activity)?.window ?: return; if (Build.VERSION.SDK_INT >= 30) w.insetsController?.run { if (si) show(WindowInsets.Type.systemBars()) else { systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsets.Type.systemBars()) } } }
}

@SuppressLint("ViewConstructor")
class TableroView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val medio = Typeface.create("sans-serif-medium", Typeface.NORMAL); private val normal = Typeface.create("sans-serif", Typeface.NORMAL); private val ruta = Path()
    var ping: Float? = null; private var techo = 5f; private var visto = 0f
    init { contentDescription = "Velocidad, ping y señal en grande"; minimumHeight = dp(420) }
    fun latido() { invalidate() }
    private fun t(cv: Canvas, s: String, x: Float, y: Float, tam: Float, col: Int, fuerte: Boolean = false, al: Paint.Align = Paint.Align.LEFT) { p.shader = null; p.style = Paint.Style.FILL; p.textSize = tam; p.color = col; p.typeface = if (fuerte) medio else normal; p.textAlign = al; p.fontFeatureSettings = "tnum"; cv.drawText(s, x, y, p) }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val e = Motor.estado; val on = e.fase == Fase.EN_LINEA; val b = if (on) e.bajadaPs * 8 / 1e6f else 0f; val u = if (on) e.subidaPs * 8 / 1e6f else 0f
        visto += (b - visto) * .3f; if (kotlin.math.abs(b - visto) < .02f) visto = b
        val ancha = w > h * 1.15f; val g = min(w, h) * .03f; val alto = if (ancha) h * .40f else h * .34f
        // La cifra grande manda: se ajusta al espacio y no al revés
        val num = mbps(visto); val col = if (Caja.volando) Color.VERDE else Color.TEXTO; var tam = alto * .78f; p.typeface = medio; p.textSize = tam; val cabe = if (ancha) w * .56f else w * .72f; val m = p.measureText("88.8"); if (m > cabe) tam *= cabe / m
        val y0 = alto * .80f; t(cv, num, 0f, y0, tam, col, true); p.textSize = tam; val an = p.measureText(num); t(cv, "Mbps", an + g, y0, tam * .24f, Color.SUAVE); t(cv, if (!on) "Sin adaptador" else if (Caja.volando) "¡Va volando!" else "Bajada en ${e.red}", dp(2).toFloat(), y0 + tam * .24f, max(tam * .11f, dp(14).toFloat()), if (Caja.volando) Color.VERDE else Color.SUAVE)
        val sx = w; val st = tam * if (ancha) .36f else .26f; if (ancha) { t(cv, mbps(u), sx, y0 - st * 1.1f, st, PALETA[0], true, Paint.Align.RIGHT); t(cv, "Mbps de subida", sx, y0 - st * .62f, max(st * .26f, dp(13).toFloat()), Color.SUAVE, al = Paint.Align.RIGHT); val n = Caja.normal(); if (n > 0) t(cv, "Lo normal: ${mbps(n)}", sx, y0 + st * .02f, max(st * .26f, dp(13).toFloat()), Color.SUAVE, al = Paint.Align.RIGHT) }
        // Fichas
        val up = if (on) Motor.informacion()["router_s"]?.toLongOrNull() ?: 0 else 0; val q = ArrayList<Triple<String, String, Int>>()
        if (!ancha) q += Triple("Subida", mbps(u), PALETA[0]); q += Triple("Ping", ping?.let { "%.0f ms".format(it) } ?: "—", if (ping == null) Color.SUAVE else colorPing(ping)); q += Triple("Señal", if (e.senal < 0 && on) "${e.senal} dBm" else "—", if (on && e.senal < 0) colorSenal(e.senal) else Color.SUAVE)
        q += Triple("Enlace", if (on && e.mbps > 0) "${e.mbps} Mbps" else "—", Color.TEXTO); q += Triple("Hoy", Consumo.dia(java.time.LocalDate.now().toEpochDay()).let { tamano(it.first + it.second) }, Color.TEXTO); q += Triple("Módem encendido", if (up > 0) if (up < 86400) "${up / 3600} h ${up % 3600 / 60} min" else "${up / 86400} días" else "—", Color.TEXTO); if (Calor.grados > 0 && ancha) q += Triple("Adaptador", "${Calor.grados} °C", if (Calor.grados < 72) Color.TEXTO else Color.AMBAR)
        val cols = if (ancha) q.size else 2; val fil = (q.size + cols - 1) / cols; val ch = if (ancha) h * .17f else h * .085f.coerceAtLeast(0f); val cw = (w - g * (cols - 1)) / cols; val yf = h - fil * ch - (fil - 1) * g
        q.forEachIndexed { i, (n, v, k) -> val x = (i % cols) * (cw + g); val y = yf + (i / cols) * (ch + g); p.style = Paint.Style.FILL; p.shader = null; p.color = Color.PIEZA; val rr = dp(18).toFloat(); cv.drawRoundRect(x, y, x + cw, y + ch, rr, rr, p); val pad = cw * .08f; var tt = ch * .36f; p.typeface = medio; p.textSize = tt; val mm = p.measureText(v); if (mm > cw - pad * 2) tt *= (cw - pad * 2) / mm; t(cv, n, x + pad, y + ch * .36f, min(ch * .20f, cw * .1f), Color.SUAVE); t(cv, v, x + pad, y + ch * .78f, tt, k, true) }
        // Los últimos cinco minutos
        val ya = alto + g * 2; val yb = yf - g * 1.6f; if (yb - ya < dp(50)) return
        val d = Historial.bajada.ultimos(300); val s = Historial.subida.ultimos(300); val meta = max((d.maxOrNull() ?: 0f), (s.maxOrNull() ?: 0f)) * 1.15f; techo += (max(meta, 2f) - techo) * .3f; fun y(v: Float) = yb - (v / techo).coerceIn(0f, 1f) * (yb - ya)
        p.style = Paint.Style.STROKE; p.color = Color.LINEA; p.strokeWidth = dp(1).toFloat(); for (k in 0..2) cv.drawLine(0f, y(techo * k / 2), w, y(techo * k / 2), p)
        fun linea(x: FloatArray, c: Int, llena: Boolean) { if (x.size < 2) return; ruta.reset(); val paso = w / 299f; val x0 = w - (x.size - 1) * paso; x.forEachIndexed { i, v -> if (i == 0) ruta.moveTo(x0, y(v)) else ruta.lineTo(x0 + i * paso, y(v)) }; p.shader = null; p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeWidth = max(dp(2).toFloat(), h * .004f); p.color = c; cv.drawPath(ruta, p); if (llena) { ruta.lineTo(w, yb); ruta.lineTo(x0, yb); ruta.close(); p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, ya, 0f, yb, c and 0xFFFFFF or 0x44000000, c and 0xFFFFFF, Shader.TileMode.CLAMP); cv.drawPath(ruta, p); p.shader = null } }
        linea(s, PALETA[0], false); linea(d, Color.VERDE, true); t(cv, "%.0f Mbps".format(techo), 0f, ya - g * .3f, max(h * .018f, dp(12).toFloat()), Color.SUAVE); t(cv, "últimos 5 minutos", w, ya - g * .3f, max(h * .018f, dp(12).toFloat()), Color.SUAVE, al = Paint.Align.RIGHT)
        if (visto != b) postInvalidateOnAnimation()
    }
}
