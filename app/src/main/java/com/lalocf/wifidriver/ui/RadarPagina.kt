package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import kotlin.concurrent.thread
import kotlin.math.hypot
import kotlin.math.ln

/** El dibujo del radar y, encima, los nombres. */
@SuppressLint("ViewConstructor")
class RadarView(c: Context, alFallar: () -> Unit, private val alEscoger: (String?) -> Unit) : FrameLayout(c) {
    private val escena = EscenaRadar(); private val vista = Vista3D(c, escena, alFallar); private val letras = Letras(c)
    init {
        addView(vista, LayoutParams(TODO, TODO)); addView(letras, LayoutParams(TODO, TODO)); contentDescription = "Radar con los equipos de tu red y las redes vecinas"
        vista.alRotular = { v -> letras.puntos = v; letras.postInvalidateOnAnimation() }
        vista.alTocar = { x, y -> val p = letras.puntos.minByOrNull { hypot(it.x - x, it.y - y) }?.takeIf { hypot(it.x - x, it.y - y) < dp(44) }; escena.elegido = p?.r?.id; alEscoger(p?.r?.id) }
    }
    fun poner(l: List<Eco3D>) = escena.poner(l)
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); vista.alRotular = null; vista.cerrar() }

    private inner class Letras(c: Context) : View(c) {
        @Volatile var puntos: List<Vista3D.Punto> = emptyList(); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textSize = c.resources.displayMetrics.scaledDensity * 12f; setShadowLayer(dp(3).toFloat(), 0f, 0f, Color.FONDO) }
        override fun onDraw(cv: Canvas) {
            val puestos = ArrayList<RectF>()
            // Primero el escogido y los de adelante. Los que no caben se quedan sin nombre hasta que gire
            for (q in puntos.sortedWith(compareByDescending<Vista3D.Punto> { it.r.id == escena.elegido }.thenByDescending { it.z })) {
                val s = q.r.texto.let { if (it.length > 16) it.take(15) + "…" else it }; val an = t.measureText(s) / 2; if (an * 2 > width) continue; val x = q.x.coerceIn(an + 2, width - an - 2)
                val caja = RectF(x - an - dp(2), q.y - t.textSize, x + an + dp(2), q.y + dp(3)); if (puestos.any { RectF.intersects(it, caja) }) continue
                puestos += caja; t.color = if (q.r.id == escena.elegido) Color.VERDE else q.r.color or (255 shl 24); t.alpha = ((.5f + .5f * ((q.z + 140) / 280).coerceIn(0f, 1f)) * q.r.tenue.coerceIn(0f, 1f) * 255).toInt(); cv.drawText(s, x, q.y, t)
            }
        }
    }
}

class RadarPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Radar", casa, 3000) {
    private var equipos: List<Equipo> = emptyList(); private var ip: Ip? = null; private var buscando = false; private val nota: TextView; private val ficha = c.columna(); private val b: TextView
    private val radar = RadarView(c, { nota().text = "Este dispositivo no pudo mostrar el 3D."; }) { escogido(it) }
    private fun nota() = nota
    init {
        cuerpo.addView(radar, medidas(TODO, dp(380))); nota = parrafo("", 6).apply { gravity = android.view.Gravity.CENTER }; cuerpo.addView(ficha, medidas(TODO, JUSTO, arriba = dp(12)))
        b = c.boton("Buscar otra vez") { buscar() }; cuerpo.addView(b, medidas(TODO, dp(50), arriba = dp(12)))
        parrafo("Más al centro: contesta más rápido o llega con más fuerza. No son metros: un equipo por cable sale cerca aunque esté lejos. Las antenitas de la orilla son las redes de tus vecinos. Gíralo con el dedo y toca algo para ver qué es.", 12).textSize = 14f
    }
    override fun alMostrar() { super.alMostrar(); if (equipos.isEmpty()) buscar() }
    private fun buscar() {
        if (Motor.encendido && Motor.estado.antenas.isEmpty()) Motor.buscar()
        val i = Motor.estado.ip; if (Motor.estado.fase != Fase.EN_LINEA || i == null || buscando) return
        buscando = true; ip = i; b.text = "Buscando…"; thread { Equipos.buscar(context.applicationContext, Ip.texto(i.puerta)) { e, fin -> post { equipos = e; poner(); if (fin) { buscando = false; b.text = "Buscar otra vez" } } } }
    }
    private fun nombre(e: Equipo) = Conocidos.etiqueta(e.mac) ?: e.nombre ?: if (esRouter(e)) "Router" else e.tipo ?: e.marca?.substringBefore(' ') ?: "Equipo"
    private fun esRouter(e: Equipo) = ip?.let { Ip.texto(it.puerta) } == e.ip
    private fun vecinos() = Motor.estado.antenas.filter { it.bssid != Motor.informacion()["bssid"] }.take(12)
    private fun poner() {
        val on = Motor.estado.fase == Fase.EN_LINEA; val v = if (Motor.encendido) vecinos() else emptyList(); val eq = if (on) equipos.take(28) else emptyList()
        radar.poner(eq.map { e -> Eco3D(e.mac, nombre(e), when { esRouter(e) -> Eco3D.Clase.ROUTER; Conocidos.mio(e.mac) -> Eco3D.Clase.MIO; Conocidos.hayHistoria() && Conocidos.nuevo(e.mac) -> Eco3D.Clase.NUEVO; else -> Eco3D.Clase.OTRO }, e.ms?.let { (ln(1 + it) / ln(121f)).coerceIn(0f, 1f) } ?: 1f) } +
            v.map { r -> Eco3D(r.bssid, r.nombre.ifEmpty { "Red oculta" }, Eco3D.Clase.RED, ((-35 - r.senal) / 55f).coerceIn(0f, 1f)) })
        nota.text = if (!Motor.encendido) "Conecta el adaptador para ver quién está alrededor." else if (!on) "${v.size} redes cerca. Conéctate a la tuya para ver los equipos." else "${eq.size} equipos en tu red · ${v.size} redes vecinas"
    }
    override fun latido() = poner()
    private fun escogido(id: String?) {
        ficha.vaciar(); if (id == null) return
        val e = equipos.firstOrNull { it.mac == id }; val r = Motor.estado.antenas.firstOrNull { it.bssid == id }; val i = ip
        if (e != null && i != null) ficha.addView(context.tarjeta { addView(context.opcion(R.drawable.ic_equipos, nombre(e), listOfNotNull(e.tipo, e.ip, e.ms?.let(::mseg)).joinToString(" · ")) { casa.abrir(EquipoPagina(context, e, i, casa)) }) })
        else if (r != null) ficha.addView(context.tarjeta { addView(context.opcion(R.drawable.ic_senal, r.nombre.ifEmpty { "Red oculta" }, "Canal ${r.canal} · ${r.ancho} MHz · ${r.senal} dBm") { casa.abrir(DetalleRed(context, r, false, casa)) }) })
        ficha.entrar()
    }
}
