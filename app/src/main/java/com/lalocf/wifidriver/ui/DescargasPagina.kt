package com.lalocf.wifidriver.ui

import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import kotlin.concurrent.thread

class DescargasPagina(c: Context, private val casa: Anfitrion, enlace: String? = null) : PaginaViva(c, "Descargas", casa, 1000) {
    private val campo = c.campo("Pega aquí el enlace", enlace ?: ""); private val l = c.columna(); private var visto = ""; private val filas = HashMap<Long, Fila>()
    private val lados = c.texto("", 15f, Color.TEXTO).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; visibility = GONE }
    private val horas = c.texto("", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f); setPadding(dp(18), 0, dp(18), dp(12)) }
    private inner class Fila(val d: Descarga) {
        val nombre = context.texto("", 16f, Color.TEXTO, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }; val nota = context.texto("", 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum"; setLineSpacing(0f, 1.12f) }; val lleno = Llenado(context); private var antes: Descarga.Estado? = null
        val accion = context.texto("", 15f, Color.VERDE, true).apply { gravity = Gravity.CENTER; minWidth = dp(88); setPadding(dp(12), 0, dp(12), 0); tocable(Color.PIEZA_ALTA, 22) { hacer(d) } }
        val v = context.columna { background = lleno; clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: android.view.View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(18).toFloat()) }; setPadding(dp(18), dp(16), dp(12), dp(16)); addView(context.fila { addView(context.columna { addView(nombre); addView(nota, medidas(TODO, JUSTO, arriba = dp(2))) }, medidas(0, JUSTO, 1f, der = dp(10))); addView(accion, medidas(JUSTO, dp(44))) }); isLongClickable = true; setOnClickListener { opciones(d) } }
        fun pintar() {
            nombre.text = d.nombre.ifEmpty { d.url.substringAfter("://").take(60) }; val h = d.hecho; val van = if (d.total > 0) "${tamano(h)} de ${tamano(d.total)}" else tamano(h); val f = if (d.total > 0) h.toFloat() / d.total else 0f
            nota.text = when (d.estado) { Descarga.Estado.BAJANDO -> if (d.porSegundo > 0) "$van · ${velocidad(d.porSegundo)}" + (if (d.total > 0) " · faltan ${tiempo((d.total - h) / d.porSegundo)}" else "") else if (h > 0) "$van · esperando datos" else "Conectando…"; Descarga.Estado.ESPERA -> "En la fila"; Descarga.Estado.BUENA_HORA -> "Espera la buena hora" + if (h > 0) " · $van" else ""; Descarga.Estado.PAUSA -> "En pausa · $van"; Descarga.Estado.LISTA -> "Lista · ${tamano(d.total)}"; Descarga.Estado.FALLO -> "Se detuvo: ${d.falla}" }
            nota.setTextColor(if (d.estado == Descarga.Estado.FALLO) Color.ROJO else Color.SUAVE); accion.text = when (d.estado) { Descarga.Estado.BAJANDO -> "Pausar"; Descarga.Estado.LISTA -> "Abrir"; Descarga.Estado.BUENA_HORA, Descarga.Estado.ESPERA -> "Ya"; Descarga.Estado.FALLO -> "Reintentar"; else -> "Seguir" }
            lleno.poner(if (d.estado == Descarga.Estado.LISTA) 1f else f, d.estado == Descarga.Estado.BAJANDO, when (d.estado) { Descarga.Estado.FALLO -> Color.ROJO; Descarga.Estado.BAJANDO, Descarga.Estado.LISTA -> Color.VERDE; else -> Color.SUAVE }, d.estado == Descarga.Estado.LISTA)
            // Al terminar, un brinquito
            if (antes == Descarga.Estado.BAJANDO && d.estado == Descarga.Estado.LISTA) { v.scaleX = .96f; v.scaleY = .96f; v.animate().scaleX(1f).scaleY(1f).setDuration(620).setInterpolator(android.view.animation.OvershootInterpolator(4.5f)).start(); vibrarSuave(context) }
            antes = d.estado
        }
    }
    init {
        Descargas.iniciar(c); parrafo("Baja archivos con varias conexiones a la vez. Se puede pausar y sigue donde se quedó, aunque se corte el internet.", 4)
        cuerpo.addView(c.fila { addView(campo, medidas(0, JUSTO, 1f, der = dp(8))); addView(c.enlace("Pegar") { pegar() }.apply { tocable(Color.PIEZA_ALTA, 22) { pegar() } }, medidas(JUSTO, dp(48))) }, medidas(TODO, JUSTO, arriba = dp(14)))
        cuerpo.addView(c.fila { addView(c.boton("Bajar ya", true) { meter(false) }, medidas(0, dp(52), 1f, der = dp(5))); addView(c.boton("A buena hora") { meter(true) }, medidas(0, dp(52), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(10)))
        cuerpo.addView(lados, medidas(TODO, JUSTO, arriba = dp(14))); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(16)))
        seccion("Cómo bajar"); tarjeta {
            addView(c.eleccion("Conexiones por archivo", "Más conexiones ayudan si una sola no llena tu internet. Se aplica a las descargas nuevas.", listOf("1", "2", "4", "8"), listOf(1, 2, 4, 8).indexOf(Descargas.conexiones).coerceAtLeast(0)) { Descargas.conexiones = listOf(1, 2, 4, 8)[it] })
            addView(c.eleccion("La buena hora", "Necesita que el adaptador siga conectado.", listOf("La mejor medida", "De 1 a 6 am"), Descargas.modoHora) { Descargas.modoHora = it; horas() })
            addView(horas); addView(c.interruptor("Usar los dos internet", "Reparte las conexiones entre el adaptador y el Wi-Fi del teléfono, aunque sean la misma red.", Suma.encendida && c.packageName in Suma.apps) { si -> Suma.apps = if (si) Suma.apps + c.packageName else Suma.apps - c.packageName; if (si) { if (!Suma.encendida) Suma.camino = Suma.LOS_DOS } else if (Suma.apps.isEmpty()) Suma.camino = Suma.ADAPTADOR })
        }
        parrafo("También puedes compartir un enlace desde el navegador y escoger WiFi Driver. Los archivos quedan en ${if (android.os.Build.VERSION.SDK_INT >= 29) "Descargas › WiFi Driver" else "la carpeta de la app"}. No baja videos de YouTube ni de otras apps, solo enlaces directos a archivos.", 12).textSize = 14f
    }
    private fun horas() = thread { val v = Descargas.buenasHoras(); val sin = Descargas.sinHistoria; 
        fun h(x: Int) = "${if (x % 12 == 0) 12 else x % 12} ${if (x % 24 < 12) "am" else "pm"}"
        post { horas.text = if (Descargas.modoHora == 1) "Arrancan a la 1 am." else if (sin) "Todavía no junto suficientes horas, así que por ahora es de 1 a 6 am. También arrancan si tu internet se pone a volar." else "Las mejores han sido: ${v.joinToString(", ", transform = ::h)}. También arrancan si se pone a volar." } }
    private fun pegar() { val t = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString(); val u = Descargas.enlace(t); if (u == null) Toast.makeText(context, "Lo que copiaste no es un enlace", Toast.LENGTH_SHORT).show() else { campo.setText(u); campo.setSelection(u.length) } }
    private fun meter(buena: Boolean) {
        val t = campo.text.toString().trim(); val u = Descargas.enlace(t) ?: if ('.' in t && ' ' !in t) Descargas.enlace("https://$t") else null
        if (u == null) { Toast.makeText(context, "Escribe o pega un enlace", Toast.LENGTH_SHORT).show(); return }
        if (Descargas.lista.any { it.url == u && it.estado != Descarga.Estado.LISTA }) { Toast.makeText(context, "Ese ya está en la lista", Toast.LENGTH_SHORT).show(); return }
        Descargas.agregar(u, buena); campo.setText(""); context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); latido()
    }
    private fun hacer(d: Descarga) { when (d.estado) {
        Descarga.Estado.BAJANDO -> Descargas.pausar(d); Descarga.Estado.LISTA -> abrir(d); else -> Descargas.seguir(d)
    }; latido() }
    private fun abrir(d: Descarga) { val i = Descargas.abrirCon(d); if (i == null || runCatching { context.startActivity(i) }.isFailure) Toast.makeText(context, if (i == null) "Búscalo en la carpeta de la app" else "No hay app para abrirlo. Está en Descargas › WiFi Driver", Toast.LENGTH_LONG).show() }
    private fun opciones(d: Descarga) { Hoja(context, d.nombre.ifEmpty { "Descarga" }) { h -> val c = context
        fun x(t: String, f: () -> Unit) = addView(c.texto(t, 16f).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0); tocable(0, 12) { h.dismiss(); f(); latido() } }, medidas(TODO, dp(52)))
        addView(c.texto(d.url, 13f, Color.SUAVE).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(8)))
        if (d.estado in setOf(Descarga.Estado.PAUSA, Descarga.Estado.FALLO, Descarga.Estado.ESPERA)) x("Dejarla para la buena hora") { Descargas.aBuenaHora(d) }
        x("Copiar el enlace") { copiar(c, "enlace", d.url) }; if (d.estado == Descarga.Estado.LISTA) x("Quitar de la lista") { Descargas.quitar(d, false) }; x(if (d.estado == Descarga.Estado.LISTA) "Borrar el archivo" else "Cancelar y borrar") { Descargas.quitar(d, true) }
    } }
    override fun alMostrar() { super.alMostrar(); Descargas.oyente = { latido() }; horas() }
    override fun alOcultar() { super.alOcultar(); Descargas.oyente = null }
    override fun latido() {
        val suma = Suma.sumandoAqui(context.packageName) && Descargas.activas.isNotEmpty(); lados.visibility = if (suma) VISIBLE else GONE; if (suma) lados.text = "Adaptador ${velocidad(Motor.estado.bajadaPs)}  +  Wi-Fi ${velocidad(Suma.porSegundo)}"
        val v = Descargas.lista.toList(); val k = v.joinToString { "${it.id}" }
        if (k != visto || l.childCount == 0) { visto = k; l.vaciar(); filas.keys.retainAll(v.map { it.id }.toSet()); if (v.isEmpty()) l.addView(context.texto("Aquí van a salir tus descargas.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(6))) else v.forEach { d -> l.addView(filas.getOrPut(d.id) { Fila(d) }.v, medidas(TODO, JUSTO, abajo = dp(10))) } }
        v.forEach { filas[it.id]?.pintar() }
    }
}

/** El fondo de la tarjeta se va llenando como un vaso acostado, con la orilla ondeando mientras baja. */
class Llenado(c: Context) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); private val r = android.graphics.Path(); private val d = c.resources.displayMetrics.density; private var meta = 0f; private var va = -1f; private var viva = false; private var col = 0; private var listo = false; private var fondo = 0f
    fun poner(f: Float, si: Boolean, c: Int, fin: Boolean) { if (va < 0) va = f; meta = f.coerceIn(0f, 1f); viva = si; col = c; listo = fin; invalidateSelf() }
    override fun draw(cv: android.graphics.Canvas) {
        val b = bounds; cv.drawColor(Color.PIEZA); va += (meta - va) * .10f; if (kotlin.math.abs(meta - va) < .0005f) va = meta; fondo += ((if (listo) 0f else 1f) - fondo) * .06f; val w = b.width().toFloat(); val h = b.height().toFloat(); val t = android.os.SystemClock.uptimeMillis() / 1000f; val mueve = viva && android.animation.ValueAnimator.areAnimatorsEnabled()
        if (va > .001f) for (k in 0..1) { val x = w * va; val a = if (mueve) (3.5f + k * 1.5f) * d else 0f; r.reset(); r.moveTo(0f, 0f); var y = 0f; while (y <= h + 1) { r.lineTo((x + a * kotlin.math.sin(y / (17f * d) + t * (2.6f + k) + k * 2f)).coerceAtLeast(0f), y); y += 4 * d }; r.lineTo(0f, h); r.close(); p.color = (col and 0xFFFFFF) or (((if (k == 0) 26 else 30) * (.35f + .65f * fondo)).toInt() shl 24); cv.drawPath(r, p) }
        if (mueve || va != meta || (listo && fondo > .02f)) invalidateSelf()
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}
