package com.lalocf.wifidriver.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.PowerManager
import android.os.SystemClock
import android.widget.RemoteViews
import com.lalocf.wifidriver.Principal
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*

/** 139. Lo que se ve en la pantalla de inicio. Se dibuja aquí y se manda ya pintado: los widgets de Android no dejan animar por dentro. */
object Widgets {
    private val CLASES = listOf(WidgetVelocidad::class.java, WidgetBotones::class.java, WidgetAnillo::class.java)
    private fun ids(c: Context, k: Class<*>) = runCatching { AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, k)) }.getOrNull() ?: IntArray(0)
    fun hay(c: Context, k: Class<*>) = ids(c, k).isNotEmpty()
    /** Cada cuántos segundos se mueve la gráfica. */
    var paso get() = Mem.n("widgetPaso", 2); set(v) = Mem.pon("widgetPaso", v)
    private lateinit var app: Context; private var estado = ""; private var contado = 0L; private var tiene = BooleanArray(3); private var vio = 0L; private var turno = 0
    fun iniciar(c: Context) { if (::app.isInitialized) return; app = c.applicationContext; mira(); Motor.escuchar { cambio() } }
    private fun mira() { vio = SystemClock.elapsedRealtime(); tiene = BooleanArray(3) { hay(app, CLASES[it]) } }
    internal fun volverAMirar() { if (::app.isInitialized) { mira(); estado = "" } }
    private fun llave() = "${Motor.estado.fase} ${Motor.estado.red} ${Vpn.puesta} ${if (Vpn.puesta) Vpn.estado().fase else 0} ${Filtro.anuncios} ${Suma.camino} ${Puente.porTelefono}"
    /** Algo cambió: los botones se pintan al momento. */
    private fun cambio() { if (tiene.none { it }) return; val k = llave(); if (k == estado) return; estado = k; todos() }
    private fun todos() { CLASES.forEachIndexed { i, k -> if (tiene[i]) ids(app, k).forEach { pinta(app, i, it) } } }
    /** Cada segundo, con el adaptador en línea. Con la pantalla apagada no se gasta en esto. */
    fun segundo() {
        if (!::app.isInitialized) return; val t = SystemClock.elapsedRealtime(); if (t - vio > 60_000) mira(); cambio()
        if (!tiene[0] && !tiene[2] || ++contado % paso != 0L || !app.getSystemService(PowerManager::class.java).isInteractive) return
        for (i in listOf(0, 2)) if (tiene[i]) ids(app, CLASES[i]).forEach { pinta(app, i, it) }
    }
    private fun abre(c: Context, t: String?) = PendingIntent.getActivity(c, 2000 + (t ?: "").hashCode() % 1000, Intent(c, Principal::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (t != null) { action = Principal.LLEVA; putExtra(Principal.LLEVA, t) } }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun toque(c: Context, q: String) = PendingIntent.getBroadcast(c, q.hashCode(), Intent(c, WidgetBotones::class.java).setAction(q), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun pinta(c: Context, i: Int, id: Int) {
        val m = AppWidgetManager.getInstance(c); val o = m.getAppWidgetOptions(id); val d = c.resources.displayMetrics.density; val ancho = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, if (i == 2) 120 else 280).coerceIn(80, 420); val alto = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, if (i == 1) 70 else 130).coerceIn(50, 260); val e = minOf(d, 2f)
        runCatching {
            if (i == 1) { val v = RemoteViews(c.packageName, R.layout.widget_botones); val lado = (minOf(ancho / 4, alto) * e).toInt(); val cuales = listOf(R.id.w_b1, R.id.w_b2, R.id.w_b3, R.id.w_b4); botones().forEachIndexed { k, b -> v.setImageViewBitmap(cuales[k], Pinta.boton(c, lado, b)); v.setContentDescription(cuales[k], "${b.nombre}: ${b.dice}"); v.setOnClickPendingIntent(cuales[k], if (b.abre != null) b.abre.invoke(c) else toque(c, b.q)) }; m.updateAppWidget(id, v); return }
            val b = if (i == 0) Pinta.velocidad(c, (ancho * e).toInt(), (alto * e).toInt(), e) else Pinta.anillo(c, (minOf(ancho, alto) * e).toInt(), e); val k = ++turno % 2; val v = RemoteViews(c.packageName, R.layout.widget_dibujo); v.setImageViewBitmap(if (k == 0) R.id.w_uno else R.id.w_dos, b); v.setDisplayedChild(R.id.w_turno, k); v.setContentDescription(R.id.w_todo, dicho()); v.setOnClickPendingIntent(R.id.w_todo, abre(c, if (i == 0) "Tablero" else null))
            m.updateAppWidget(id, v)
        }.onFailure { Motor.anotar("widget: $it") }
    }
    fun dicho() = Motor.estado.let { e -> if (e.fase == Fase.EN_LINEA) "${e.red}, bajando a ${velocidad(e.bajadaPs)}" else "Adaptador sin conexión" }
    class Boton(val q: String, val nombre: String, val dice: String, val icono: Int, val puesto: Boolean, val abre: ((Context) -> PendingIntent)? = null)
    fun botones(): List<Boton> { val on = Motor.encendido; return listOf(
        Boton("adaptador", "Adaptador", if (Motor.estado.fase == Fase.EN_LINEA) "En línea" else if (on) "Listo" else "Apagado", R.drawable.ic_antena, on, if (on) null else { c -> PendingIntent.getActivity(c, 2999, Intent(c, Principal::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).setAction(Principal.ENCENDER), PendingIntent.FLAG_IMMUTABLE) }),
        Boton("proton", "Proton", if (!Vpn.puesta) "Apagada" else if (Vpn.estado().fase == 2) "Protegido" else "Buscando", R.drawable.ic_escudo, Vpn.puesta, if (Vpn.lista.isEmpty()) { c -> abre(c, "Proton y otras VPN") } else null),
        Boton("anuncios", "Anuncios", if (Filtro.anuncios) "Bloqueados" else "Pasan", R.drawable.ic_embudo, Filtro.anuncios),
        Boton("sumar", "Camino", listOf("Adaptador", "Los dos", "Wi-Fi")[Suma.camino], R.drawable.ic_dos, Suma.camino == Suma.LOS_DOS)) }
    internal fun toca(c: Context, q: String) { when (q) { "adaptador" -> if (Motor.encendido) DriverService.apagar(c); "proton" -> if (Vpn.puesta) Vpn.apagar() else Vpn.encender(); "anuncios" -> { Filtro.anuncios = !Filtro.anuncios; Filtro.aplicar() }; "sumar" -> Suma.camino = (Suma.camino + 1) % 3; else -> return }; Motor.anotar("widget: $q"); estado = ""; Motor.avisar() }
    /** Le pide al inicio del teléfono que lo ponga. False: ese inicio no deja. */
    fun poner(c: Context, i: Int): Boolean { val m = AppWidgetManager.getInstance(c); return m.isRequestPinAppWidgetSupported && m.requestPinAppWidget(ComponentName(c, CLASES[i]), null, null) }
}

abstract class Dibujado(private val i: Int) : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { Widgets.volverAMirar(); ids.forEach { Widgets.pinta(c, i, it) } }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: android.os.Bundle) = Widgets.pinta(c, i, id)
    override fun onEnabled(c: Context) = Widgets.volverAMirar()
    override fun onDisabled(c: Context) = Widgets.volverAMirar()
}
class WidgetVelocidad : Dibujado(0)
class WidgetAnillo : Dibujado(2)
class WidgetBotones : Dibujado(1) { override fun onReceive(c: Context, i: Intent) { if (i.action in listOf("adaptador", "proton", "anuncios", "sumar")) Widgets.toca(c, i.action!!) else super.onReceive(c, i) } }

/** Los dibujos de los widgets. [e]: puntos por dp. */
object Pinta {
    private val media = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private fun letra(t: Float, col: Int, m: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = t; color = col; if (m) typeface = media; fontFeatureSettings = "tnum" }
    private fun Int.con(a: Int) = this and 0xFFFFFF or (a shl 24)
    private fun corta(s: String, p: Paint, w: Float): String { if (p.measureText(s) <= w) return s; var n = s.length; while (n > 1 && p.measureText(s.take(n) + "…") > w) n--; return s.take(n) + "…" }
    private fun icono(c: Context, cv: Canvas, r: Int, col: Int, x: Float, y: Float, t: Float) { val d = c.getDrawable(r)!!.mutate(); d.setTint(col); d.setBounds((x - t / 2).toInt(), (y - t / 2).toInt(), (x + t / 2).toInt(), (y + t / 2).toInt()); d.draw(cv) }
    fun velocidad(c: Context, w: Int, h: Int, e: Float): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val cv = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val rd = 24 * e; val t = RectF(0f, 0f, w.toFloat(), h.toFloat()); p.color = Color.PIEZA; cv.drawRoundRect(t, rd, rd, p); val corte = Path().apply { addRoundRect(t, rd, rd, Path.Direction.CW) }; cv.clipPath(corte)
        val s = Motor.estado; val on = s.fase == Fase.EN_LINEA; val m = 16 * e; val v = Historial.bajada.ultimos(60); val vpn = on && Vpn.puesta && Vpn.estado().fase == 2
        if (on && v.size > 2) { val techo = maxOf(v.max(), 2f) * 1.15f; val base = h * .97f; val alto = h * .5f; val l = Path(); val x0 = w - w * (v.size - 1) / 59f; fun y(i: Int): Float { return base - v[i] / techo * alto }; l.moveTo(x0, y(0)); for (i in 1 until v.size) { val x = x0 + w * i / 59f; val a = x0 + w * (i - 1) / 59f; l.cubicTo((a + x) / 2, y(i - 1), (a + x) / 2, y(i), x, y(i)) }
            val f = Path(l).apply { lineTo(w.toFloat(), h.toFloat()); lineTo(x0, h.toFloat()); close() }; p.shader = LinearGradient(0f, base - alto, 0f, h.toFloat(), Color.VERDE.con(0x66), Color.VERDE.con(0x08), Shader.TileMode.CLAMP); cv.drawPath(f, p); p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = 2.2f * e; p.color = Color.VERDE; p.strokeCap = Paint.Cap.ROUND; cv.drawPath(l, p); p.style = Paint.Style.FILL; cv.drawCircle(w - 3 * e, y(v.size - 1), 3.5f * e, p) }
        val chico = letra(13 * e, Color.SUAVE); val ficha = if (vpn) Vpn.actual?.nombre ?: "Proton" else ""; var libre = w - 2 * m
        if (ficha.isNotEmpty()) { val q = letra(12 * e, Color.VERDE, true); val x = corta(ficha, q, w * .34f); val k = q.measureText(x) + 32 * e; val f = RectF(w - m - k, 12 * e, w - m, 34 * e); p.color = Color.VERDE.con(0x26); cv.drawRoundRect(f, 11 * e, 11 * e, p); icono(c, cv, R.drawable.ic_escudo, Color.VERDE, f.left + 13 * e, f.centerY(), 14 * e); cv.drawText(x, f.left + 23 * e, f.centerY() + 4.3f * e, q); libre -= k + 8 * e }
        cv.drawText(corta(if (on) (if (Puente.porTelefono) "Por ${Puente.nombre()}" else s.red) else "WiFi Driver", chico, libre), m, 28 * e, chico)
        val g = letra(minOf(h * .3f, 42 * e), Color.TEXTO, true); val num = if (on) mbps(s.bajadaPs * 8 / 1e6f) else if (s.fase == Fase.SIN_ADAPTADOR || s.fase == Fase.APAGADO) "Sin adaptador" else "Sin red"; if (!on) g.textSize = 22 * e; val y = minOf(34 * e + g.textSize, h - 12 * e); cv.drawText(num, m, y, g)
        if (on) { val x = m + g.measureText(num) + 6 * e; cv.drawText("Mbps", x, y, letra(14 * e, Color.SUAVE, true)); val r = letra(13 * e, Color.TEXTO); r.textAlign = Paint.Align.RIGHT; cv.drawText("↑ ${mbps(s.subidaPs * 8 / 1e6f)}", w - m, y - 16 * e, r); r.color = Color.SUAVE; cv.drawText("${s.senal} dBm", w - m, y, r) } else cv.drawText("Toca para abrir", m, minOf(y + 20 * e, h - 10 * e), chico)
        return b
    }
    fun anillo(c: Context, l: Int, e: Float): Bitmap {
        val b = Bitmap.createBitmap(l, l, Bitmap.Config.ARGB_8888); val cv = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val s = Motor.estado; val on = s.fase == Fase.EN_LINEA; val x = l / 2f; val g = l * .075f; val r = x - g * 1.5f; p.color = Color.PIEZA; cv.drawCircle(x, x, x, p); val t = RectF(x - r, x - r, x + r, x + r); p.style = Paint.Style.STROKE; p.strokeWidth = g; p.strokeCap = Paint.Cap.ROUND; p.color = Color.LINEA; cv.drawArc(t, 135f, 270f, false, p)
        val v = s.bajadaPs * 8 / 1e6f; val cap = (Capacidad.baja / 1000f).coerceAtLeast(6f); if (on) { p.color = Color.VERDE; cv.drawArc(t, 135f, 270f * (v / cap).coerceIn(.004f, 1f), false, p) }; p.style = Paint.Style.FILL
        val n = letra(l * .25f, Color.TEXTO, true).apply { textAlign = Paint.Align.CENTER }; val q = letra(l * .095f, Color.SUAVE).apply { textAlign = Paint.Align.CENTER }; if (on) { cv.drawText(mbps(v), x, x + l * .07f, n); cv.drawText("Mbps", x, x + l * .19f, q) } else { icono(c, cv, R.drawable.ic_antena, Color.SUAVE, x, x - l * .04f, l * .26f); cv.drawText("Apagado", x, x + l * .2f, q) }
        if (on) icono(c, cv, if (Vpn.puesta) R.drawable.ic_escudo else R.drawable.ic_antena, if (Vpn.puesta && Vpn.estado().fase != 2) Color.AMBAR else Color.VERDE, x, l * .85f, l * .14f); return b
    }
    fun boton(c: Context, l: Int, k: Widgets.Boton): Bitmap {
        val b = Bitmap.createBitmap(l, l, Bitmap.Config.ARGB_8888); val cv = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val m = l * .04f; p.color = if (k.puesto) Color.VERDE else Color.PIEZA; cv.drawRoundRect(RectF(m, m, l - m, l - m), l * .26f, l * .26f, p); icono(c, cv, k.icono, if (k.puesto) Color.VERDE_TINTA else Color.SUAVE, l / 2f, l * .36f, l * .32f)
        val q = letra(l * .145f, if (k.puesto) Color.VERDE_TINTA else Color.TEXTO, true).apply { textAlign = Paint.Align.CENTER }; cv.drawText(corta(k.dice, q, l * .86f), l / 2f, l * .74f, q); return b
    }
}
