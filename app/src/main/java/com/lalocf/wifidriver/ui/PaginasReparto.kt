package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import kotlin.concurrent.thread

/** Los dos internet, uno arriba y otro abajo, con lo que hace cada uno. Al tocar una ficha brinca al otro lado. */
@SuppressLint("ViewConstructor")
class RepartoView(c: Context, private val alTocar: (Reparto.Trabajo) -> Unit, alInvertir: () -> Unit, private val alSostener: (Reparto.Trabajo) -> Unit) : ViewGroup(c) {
    private class Ficha(val t: Reparto.Trabajo, val v: LinearLayout, val icono: android.widget.ImageView, val texto: TextView, var abajo: Boolean, var x: Int = 0, var y: Int = 0)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF(); private var corte = 0; private var giro = 0f; private var mueve = false
    private val cabezas = List(2) { l -> c.columna { addView(c.texto(if (l == 0) "Adaptador" else "Wi-Fi", 18f, Color.TEXTO, true).apply { tag = "a" }); addView(c.texto("", 13f, Color.SUAVE).apply { tag = "b"; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; fontFeatureSettings = "tnum" }) } }
    private val vacios = List(2) { c.texto("Descansa. Si el otro se queda sin internet, lo cubre.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.12f) } }
    private val fichas = Reparto.TRABAJOS.map { t -> val ic = c.icono(t.icono, 0, 18); val tx = c.texto(t.nombre, 14f, Color.TEXTO, true).apply { maxLines = 1 }
        Ficha(t, c.fila { setPadding(dp(13), 0, dp(15), 0); addView(ic, medidas(dp(18), dp(18), der = dp(8))); addView(tx); isLongClickable = true }, ic, tx, Reparto.vaTelefono(t.id)) }
    private val boton = c.icono(R.drawable.ic_invertir, Color.VERDE_TINTA, 26).apply { setPadding(dp(15), dp(15), dp(15), dp(15)); contentDescription = "Invertir"; elevation = dp(6).toFloat(); tocable(Color.VERDE, 28) { giro += 180f; animate().rotation(giro).setDuration(460).setInterpolator(OvershootInterpolator(1.5f)).start(); alInvertir() } }
    init { setWillNotDraw(false); clipChildren = false; cabezas.forEach(::addView); vacios.forEach(::addView); fichas.forEach { addView(it.v); pinta(it) }; addView(boton) }
    private fun col(l: Int) = if (l == 0) Color.VERDE else PALETA[0]
    private fun lado(l: Int) = if (l == 0) "el adaptador" else if (Suma.conDatos) "tus datos" else "el Wi-Fi"
    private fun pinta(f: Ficha) { val k = col(if (f.abajo) 1 else 0); f.icono.imageTintList = ColorStateList.valueOf(k); f.v.contentDescription = "${f.t.nombre}, por ${lado(if (f.abajo) 1 else 0)}. Toca para cambiarlo."; f.v.tocable(k and 0xFFFFFF or (0x26 shl 24), 21) { alTocar(f.t) }; f.v.setOnLongClickListener { alSostener(f.t); true } }
    /** [a] y [b]: qué red usa cada lado y cómo va. */
    fun poner(a: String, b: String) {
        cabezas[0].findViewWithTag<TextView>("b").di(a); cabezas[1].findViewWithTag<TextView>("b").di(b); cabezas[1].findViewWithTag<TextView>("a").di(if (Suma.conDatos) "Datos móviles" else "Wi-Fi")
        val v = fichas.filter { it.abajo != Reparto.vaTelefono(it.t.id) }; if (v.isEmpty()) return
        v.forEach { it.abajo = !it.abajo; pinta(it) }; mueve = true; requestLayout(); invalidate()
    }
    private val cabeza get() = dp(58); private val hueco get() = dp(8); private val alto get() = dp(42)
    /** Acomoda las fichas en renglones y devuelve cuánto ocupan. */
    private fun acomoda(abajo: Boolean, ancho: Int, desde: Int): Int { var x = dp(16); var y = desde; val v = fichas.filter { it.abajo == abajo }; if (v.isEmpty()) return vacios[if (abajo) 1 else 0].measuredHeight; for (f in v) { val w = f.v.measuredWidth; if (x + w > ancho - dp(14) && x > dp(16)) { x = dp(16); y += alto + hueco }; f.x = x; f.y = y; x += w + hueco }; return y + alto - desde }
    override fun onMeasure(w: Int, h: Int) {
        val an = MeasureSpec.getSize(w); val libre = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED); fichas.forEach { it.v.measure(MeasureSpec.makeMeasureSpec(an - dp(30), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(alto, MeasureSpec.EXACTLY)) }
        cabezas.forEach { it.measure(MeasureSpec.makeMeasureSpec(an - dp(104), MeasureSpec.EXACTLY), libre) }; vacios.forEach { it.measure(MeasureSpec.makeMeasureSpec(an - dp(110), MeasureSpec.EXACTLY), libre) }; boton.measure(MeasureSpec.makeMeasureSpec(dp(56), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(dp(56), MeasureSpec.EXACTLY))
        val a = acomoda(false, an, cabeza); corte = cabeza + a + dp(26); val b = acomoda(true, an, corte + dp(8) + cabeza); setMeasuredDimension(an, corte + dp(8) + cabeza + b + dp(18))
    }
    override fun onLayout(cambio: Boolean, l: Int, t: Int, d: Int, b: Int) {
        val y1 = corte + dp(8); cabezas.forEachIndexed { i, v -> val y = (if (i == 0) 0 else y1) + dp(12); v.layout(dp(18), y, dp(18) + v.measuredWidth, y + v.measuredHeight) }
        vacios.forEachIndexed { i, v -> val y = (if (i == 0) 0 else y1) + cabeza; v.visibility = if (fichas.any { it.abajo == (i == 1) }) INVISIBLE else VISIBLE; v.layout(dp(18), y, dp(18) + v.measuredWidth, y + v.measuredHeight) }
        val anima = mueve && ValueAnimator.areAnimatorsEnabled(); mueve = false; var n = 0
        fichas.forEach { f -> val v = f.v; val dx = v.left + v.translationX - f.x; val dy = v.top + v.translationY - f.y; v.layout(f.x, f.y, f.x + v.measuredWidth, f.y + v.measuredHeight)
            if (anima && (dx != 0f || dy != 0f)) { v.translationX = dx; v.translationY = dy; v.animate().translationX(0f).translationY(0f).setStartDelay(n++ * 28L).setDuration(480).setInterpolator(OvershootInterpolator(1.1f)).start() } }
        val x = width - dp(56) - dp(18); val y = corte + dp(4) - dp(28); boton.layout(x, y, x + dp(56), y + dp(56))
    }
    override fun onDraw(cv: Canvas) { for (l in 0..1) { val a = if (l == 0) 0f else corte + dp(8).toFloat(); val b = if (l == 0) corte.toFloat() else height.toFloat(); val s = dp(1).toFloat(); r.set(s, a + s, width - s, b - s); val q = dp(22).toFloat(); p.style = Paint.Style.FILL; p.color = Color.PIEZA; cv.drawRoundRect(r, q, q, p); p.style = Paint.Style.STROKE; p.strokeWidth = s * 1.5f; p.color = col(l) and 0xFFFFFF or (0x66 shl 24); cv.drawRoundRect(r, q, q, p) } }
}

/** Cada app con su lado. Se cambia con un toque. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class AppsRepartoPagina(c: Context, casa: Anfitrion, private val solo: String? = null) : Pagina(c, Reparto.TRABAJOS.firstOrNull { it.id == solo }?.nombre ?: "App por app", casa::cerrar) {
    private class Renglon(val i: ApplicationInfo, val nombre: String, val v: View, val lado: TextView, val nota: TextView)
    private val l = c.columna(); private var todas = emptyList<Renglon>(); private val busca = c.campo("Buscar una app"); private var suave = true
    init {
        parrafo("Toca el lado de una app para cambiarlo. Lo que escojas aquí gana sobre su grupo.", 4); if (solo == null) cuerpo.addView(busca, medidas(TODO, JUSTO, arriba = dp(14)))
        cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); l.addView(c.texto("Buscando tus apps…", 15f, Color.SUAVE))
        busca.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}; override fun afterTextChanged(s: Editable?) { val k = s.toString().trim(); todas.forEach { it.v.visibility = if (it.nombre.contains(k, true)) VISIBLE else GONE } } })
        thread { val a = Apps.instaladas(c).filter { solo == null || Reparto.trabajo(it) == solo }.map { it to Apps.vista(c, it) }.sortedBy { it.second.nombre.lowercase() }
            post { l.vaciar(); if (a.isEmpty()) { l.addView(c.nota("No tienes apps de este grupo.")); return@post }; todas = a.map { (i, v) -> arma(i, v) }; l.addView(c.tarjeta { todas.forEach { addView(it.v) } }); suave = false } }
    }
    private fun arma(i: ApplicationInfo, a: AppVista): Renglon { val c = context; val nota = c.texto("", 13f, Color.SUAVE); val lado = c.texto("", 14f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }
        val x = Renglon(i, a.nombre, c.fila { setPadding(dp(16), dp(8), dp(12), dp(8)); minimumHeight = dp(60); addView(iconoApp(c, a.icono), medidas(dp(34), dp(34), der = dp(14))); addView(c.columna { addView(c.texto(a.nombre, 16f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); addView(nota) }, medidas(0, JUSTO, 1f, der = dp(8))); addView(lado, medidas(dp(108), dp(42))) }, lado, nota); pinta(x); return x }
    private fun pinta(x: Renglon) { val t = Reparto.esTelefono(x.i); val k = if (t) PALETA[0] else Color.VERDE; val n = if (t) (if (Suma.conDatos) "Datos" else "Wi-Fi") else "Adaptador"; x.lado.text = n; x.lado.setTextColor(k); x.lado.contentDescription = "${x.nombre}, por $n"
        x.lado.tocable(k and 0xFFFFFF or (0x26 shl 24), 21) { Reparto.ponerApp(x.i, !t); vibrarSuave(context); pinta(x); if (ValueAnimator.areAnimatorsEnabled()) { x.lado.rotationX = 90f; x.lado.animate().rotationX(0f).setDuration(260).start() } }
        x.nota.text = Reparto.TRABAJOS.first { it.id == Reparto.trabajo(x.i) }.nombre + if (x.i.packageName in Reparto.aMano) " · escogida por ti" else "" }
}

/** Lo de repartir trabajos dentro de «Sumar dos internet». */
@SuppressLint("ViewConstructor", "SetTextI18n")
class RepartoParte(c: Context, private val casa: Anfitrion) : FrameLayout(c) {
    private val l = c.columna(); private val aviso = c.texto("", 14f, Color.AMBAR).apply { setLineSpacing(0f, 1.18f); visibility = GONE }; private val consejo = c.texto("", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.18f); setPadding(dp(18), 0, dp(18), dp(12)); visibility = GONE }; private val porApp: LinearLayout; private val decide: LinearLayout
    private val v = RepartoView(c, { t -> Reparto.poner(t.id, !Reparto.vaTelefono(t.id)); vibrarSuave(c); latido() }, { Reparto.invertir(); vibrarSuave(c); latido() }, { t -> casa.abrir(AppsRepartoPagina(c, casa, t.id)) })
    init {
        addView(l, LayoutParams(TODO, JUSTO)); l.addView(v, medidas(TODO, JUSTO)); l.addView(aviso, medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4)))
        l.addView(c.nota("Toca una ficha para pasarla al otro lado, o el botón de las flechas para invertir todo. Si dejas presionada una ficha ves sus apps."), medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4), der = dp(4)))
        porApp = c.opcion(R.drawable.ic_apps, "App por app", "…") { casa.abrir(AppsRepartoPagina(c, casa)) }; decide = c.opcion(R.drawable.ic_cohete, "Que la app decida", "Mide cuál va más parejo y le deja los videos y juegos") { decidir() }
        l.addView(c.tarjeta { addView(c.opcion(R.drawable.ic_reparte, "Combinaciones listas", "Videos aparte, juegos aparte, todo a un lado") { mezclas() }); addView(porApp); addView(decide); addView(consejo) }, medidas(TODO, JUSTO, arriba = dp(16)))
        l.addView(c.nota("Cambia al momento; si un video se pausa, dale play otra vez. Se guarda aparte para cada red del adaptador, y también puedes invertir desde la notificación. Las apps que van por el Wi-Fi salen directo, así que ahí no se les quitan los anuncios ni se frenan."), medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4), der = dp(4)))
    }
    private fun mezclas() = Hoja(context, "Combinaciones listas") { h -> setPadding(dp(8), dp(22), dp(8), dp(14)); (getChildAt(0) as? TextView)?.setPadding(dp(16), 0, 0, dp(6)); val ic = listOf(R.drawable.ic_bajar, R.drawable.ic_video, R.drawable.ic_juego, R.drawable.ic_antena, R.drawable.ic_senal); Reparto.MEZCLAS.forEachIndexed { i, m -> addView(context.opcion(ic[i], m.nombre, m.nota) { h.dismiss(); Reparto.poner(m); consejo.visibility = GONE; vibrarSuave(context); latido() }) } }
    private fun decidir() {
        if (Reparto.midiendo) return
        if (Motor.estado.fase != Fase.EN_LINEA || Suma.red == null) { Toast.makeText(context, "Primero conecta los dos", Toast.LENGTH_SHORT).show(); return }
        consejo.visibility = VISIBLE; consejo.text = "Preguntando por los dos lados, tarda unos segundos…"; thread { val r = Reparto.aconsejar(); post { if (r == null) consejo.text = "Ninguno contestó bien. Inténtalo en un rato." else { consejo.text = r.texto; Reparto.poner(r); vibrarSuave(context); latido() } } }
    }
    fun latido() {
        val e = Motor.estado; val on = e.fase == Fase.EN_LINEA; val t = Suma.enlace; val n = Reparto.aMano.size
        v.poner(if (on) "${e.red} · ${velocidad(e.bajadaPs)}" else "Sin conectar", if (t != null) "${if (Suma.conDatos) "Tu plan" else t.nombre ?: "Conectado"} · ${velocidad(Suma.porSegundo)}" else "Sin conectar")
        porApp.findViewWithTag<TextView>("nota").di(if (n == 0) "Todas siguen a su grupo" else if (n == 1) "1 app escogida por ti" else "$n apps escogidas por ti")
        val wifi = Suma.conDatos && context.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)?.isWifiEnabled == true
        val s = when { wifi -> "Apaga el Wi-Fi del teléfono: mientras esté prendido, Android manda por ahí lo que debería ir por tus datos."; on && t != null && Suma.sirveTelefono == false && Reparto.telefono.isNotEmpty() -> "Ese lado no tiene internet. Por ahora el adaptador hace todo."; else -> null }
        aviso.visibility = if (s == null) GONE else VISIBLE; if (s != null) aviso.di(s)
    }
}
