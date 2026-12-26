package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.widget.TextView
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Azul

/** Un aparato puesto a un metro le enseña a la app con cuánta fuerza llega. Un segundo lugar más lejos le enseña cuánto quitan las paredes. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class CalibraPagina(c: Context, private val p: Presente, private val casa: Anfitrion) : Pagina(c, "Calibrar", casa::cerrar) {
    private val num = c.texto("1 m", 64f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; includeFontPadding = false; fontFeatureSettings = "tnum" }; private val que = c.texto("", 20f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.12f) }; private val nota = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }
    private val b: TextView; private val otro: TextView; private var paso = 0; private var viva = false
    private val w = ArrayList<Float>(); private val t = ArrayList<Float>(); private val a = ArrayList<Float>(); private var uno: Triple<Float?, Float?, Float?>? = null; private var t0 = 0L
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(36))); cuerpo.addView(que, medidas(TODO, JUSTO, arriba = dp(18))); cuerpo.addView(nota, medidas(TODO, JUSTO, arriba = dp(8)))
        b = c.boton("", true) { toca() }; cuerpo.addView(b, medidas(TODO, dp(56), arriba = dp(26))); otro = c.enlace("") { if (paso == 2) guarda(null) else { Calibra.olvidar(p); casa.cerrar() } }; cuerpo.addView(otro, medidas(TODO, JUSTO, arriba = dp(4))); pinta()
    }
    private fun pinta() { val n = Presencia.nombre(p); otro.visibility = GONE
        when (paso) {
            0 -> { num.text = "1 m"; que.text = "Pon «$n» a un metro de aquí"; nota.text = "A la misma altura, sin nada en medio y sin taparlo con la mano. Un metro es un paso largo."; b.text = "Ya está a un metro"; if (Calibra.tiene(p)) { otro.text = "Olvidar lo que ya sabía de él"; otro.visibility = VISIBLE } }
            1, 3 -> { b.text = "Cancelar"; que.text = "Midiendo, no lo muevas" }
            2 -> { num.text = "4 m"; que.text = "Listo. ¿Lo afinamos para tu casa?"; nota.text = "Aléjalo cuatro metros, donde normalmente andas. Así aprendo cuánto bajan la señal tus paredes."; b.text = "Ya está a cuatro metros"; otro.text = "Así déjalo"; otro.visibility = VISIBLE }
            else -> { num.text = "✓"; b.text = "Terminar" }
        } }
    private fun toca() { when (paso) { 0, 2 -> { paso++; w.clear(); t.clear(); a.clear(); t0 = android.os.SystemClock.elapsedRealtime(); pinta(); removeCallbacks(mide); post(mide) }; 1 -> { paso = 0; pinta() }; 3 -> { paso = 2; pinta() }; else -> casa.cerrar() } }
    override fun alMostrar() { viva = true; keepScreenOn = true; Azul.empezar(context); Oido.empezar(); Presencia.animar({ listOfNotNull(p.visita?.ip ?: p.equipo?.ip) }) { viva } }
    override fun alOcultar() { viva = false; keepScreenOn = false; Azul.parar(); removeCallbacks(mide) }
    private val mide = object : Runnable { override fun run() {
        if (!viva || (paso != 1 && paso != 3)) return
        Presencia.juntar(context, listOfNotNull(p.equipo)); if (p.wifi < 0 && p.hace < 3000) w += p.wifi.toFloat(); if (p.telefono < 0) t += p.telefono.toFloat(); p.azul?.takeIf { it.hace < 3000 }?.let { a += it.senal.toFloat() }
        val s = (android.os.SystemClock.elapsedRealtime() - t0) / 1000f; num.text = "${(DURA - s).toInt().coerceAtLeast(0)}"; nota.text = listOfNotNull(w.lastOrNull()?.let { "Adaptador ${it.toInt()} dBm" }, t.lastOrNull()?.let { "Wi-Fi del teléfono ${it.toInt()} dBm" }, a.lastOrNull()?.let { "Bluetooth ${it.toInt()} dBm" }).joinToString("\n").ifEmpty { "Esperando a que hable…" }
        if (s < DURA) { postDelayed(this, 300); return }
        val x = Triple(Distancia.centro(w)?.first, Distancia.centro(t)?.first, Distancia.centro(a)?.first)
        if (x.first == null && x.second == null && x.third == null) { paso = if (paso == 1) 0 else 2; pinta(); nota.text = "No lo alcancé a oír lo suficiente. Úsalo un momento para que hable, por ejemplo abre una página en él, y vuelve a intentar."; nota.setTextColor(Color.AMBAR); return }
        nota.setTextColor(Color.SUAVE); if (paso == 1) { uno = x; paso = 2; vibrarSuave(context); pinta() } else guarda(x)
    } }
    private fun guarda(lejos: Triple<Float?, Float?, Float?>?) {
        val u = uno ?: return; val raro = lejos != null && listOf(u.first to lejos.first, u.third to lejos.third).any { (x, y) -> x != null && y != null && y > x - 3 }
        Calibra.guardar(p, u.first, u.second, u.third, if (lejos != null && !raro) 4f else null, lejos?.first, lejos?.third); paso = 4; pinta(); vibrarSuave(context); que.text = "Calibrado"; nota.text = (if (raro) "A cuatro metros se oía igual que a uno, así que me quedé solo con lo primero. " else "") + "Ya mide mejor a «${Presencia.nombre(p)}», y también corregí a los demás."
    }
    private companion object { const val DURA = 12f }
}
