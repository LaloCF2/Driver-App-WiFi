package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Pareja
import org.json.JSONObject
import kotlin.concurrent.thread

/** El teléfono y la tablet juntos: quedan con lo mismo y desde uno se ve y se maneja el otro. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class ParejaPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Mi otro aparato", casa::cerrar) {
    private val todo = c.columna(); private var viva = false; private var ultimo: JSONObject? = null; private var dato: Dato? = null; private var ocupado = false; private var fallas = 0
    private class Dato(val nombre: TextView, val donde: TextView, val baja: TextView, val sube: TextView, val pila: TextView, val senal: TextView, val perfil: Segmentos, val luz: View)
    init { cuerpo.addView(todo, medidas(TODO, JUSTO)) }
    private val enlazo: () -> Unit = { if (viva) { vibrarSuave(context); Toast.makeText(context, "Enlazado con ${Pareja.nombre}", Toast.LENGTH_SHORT).show(); arma(); junta(false) } }
    override fun alMostrar() { viva = true; keepScreenOn = true; Pareja.alEnlazar += enlazo; arma(); Pareja.buscarYa(); late() }
    override fun alOcultar() { viva = false; keepScreenOn = false; Pareja.alEnlazar -= enlazo; removeCallbacks(sigue); if (Pareja.codigo != null) Pareja.olvidaCodigo() }

    private fun arma() { todo.vaciar(); dato = null; if (Pareja.enlazada) conPareja() else sola() }

    // ---- enlazar ----
    private fun sola() {
        todo.addView(context.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(18), 0, dp(8)); addView(context.icono(R.drawable.ic_dos, Color.VERDE, 72), medidas(dp(72), dp(72))); addView(context.texto("Enlaza tu teléfono y tu tablet", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(12))); addView(context.texto("Se pasan las contraseñas, los nombres, las reglas y los mapas, y desde uno ves y manejas el otro. Los dos necesitan esta app y estar en la misma red.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(8))) })
        todo.addView(context.boton("Mostrar mi código", true) { muestra() }, medidas(TODO, dp(54), arriba = dp(18))); todo.addView(context.boton("Leer el del otro con la cámara") { casa.abrir(LectorQrPagina(context, casa) { s -> if (!s.startsWith("WFDP1:")) false else { casa.cerrar(); enlaza(s); true } }) }, medidas(TODO, dp(54), arriba = dp(10))); todo.addView(context.enlace("Escribir el código") { escribe() }, medidas(TODO, JUSTO, arriba = dp(4)))
        todo.enCascada()
    }
    private fun muestra() { if (Pareja.mias().isEmpty()) { Toast.makeText(context, "Conéctate a una red primero", Toast.LENGTH_SHORT).show(); return }; val k = Pareja.nuevoCodigo(); todo.vaciar(); todo.addView(context.texto("Abre esta misma pantalla en el otro y lee este código", 17f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8), abajo = dp(14))); Qr.hacer(Pareja.paraQr().toByteArray())?.let { todo.addView(QrView(context, it), medidas(TODO, JUSTO)) }
        todo.addView(context.texto(k.chunked(4).joinToString("  "), 26f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; letterSpacing = .06f; typeface = android.graphics.Typeface.MONOSPACE; contentDescription = "Código ${k.toList().joinToString(" ")}" }, medidas(TODO, JUSTO, arriba = dp(16))); todo.addView(context.texto("Vence en 10 minutos. No se lo pases a nadie: quien lo lea recibe tus contraseñas de Wi-Fi.", 14f, Color.AMBAR).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8))); todo.addView(context.boton("Cancelar") { Pareja.olvidaCodigo(); arma() }, medidas(TODO, dp(50), arriba = dp(16))) }
    private fun escribe() = Hoja(context, "Código del otro", true) { h -> val n = context.campo("abcd efgh 2345"); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(context.boton("Enlazar", true) { val s = n.text.toString(); h.dismiss(); enlaza(s) }, medidas(TODO, dp(52), arriba = dp(14))) }
    private fun enlaza(s: String) { todo.vaciar(); todo.addView(context.texto("Buscando al otro en tu red…", 18f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(60))); thread { val m = Pareja.enlazar(s); post { if (m != null) { Toast.makeText(context, m, Toast.LENGTH_LONG).show(); arma() } } } }

    // ---- ya enlazados ----
    private fun conPareja() {
        val c = context; val luz = View(c).apply { background = placa(Color.SUAVE, dp(6).toFloat()) }; val nombre = c.texto(Pareja.nombre ?: "", 21f, Color.TEXTO, true); val donde = c.texto("Buscándolo…", 15f, Color.SUAVE)
        fun cifra(t: String, col: Int): Pair<View, TextView> { val v = c.texto("—", 20f, Color.TEXTO, true).apply { fontFeatureSettings = "tnum" }; return c.columna { addView(c.texto(t, 13f, col)); addView(v) } to v }
        val (b1, baja) = cifra("Bajada", Color.VERDE); val (b2, sube) = cifra("Subida", PALETA[0]); val pila = c.renglon("Batería", "—"); val senal = c.renglon("Señal", "—")
        todo.addView(c.columna { background = placa(Color.PIEZA, dp(20).toFloat()); setPadding(dp(18), dp(18), dp(18), dp(16)); addView(c.fila { addView(luz, medidas(dp(12), dp(12), der = dp(10))); addView(nombre, medidas(0, JUSTO, 1f)) }); addView(donde, medidas(TODO, JUSTO, arriba = dp(4))); addView(c.fila { addView(b1, medidas(0, JUSTO, 1f)); addView(b2, medidas(0, JUSTO, 1f)) }, medidas(TODO, JUSTO, arriba = dp(16))) }, medidas(TODO, JUSTO, arriba = dp(4)))
        todo.addView(c.tarjeta { addView(pila); addView(senal) }, medidas(TODO, JUSTO, arriba = dp(10)))
        val perfil = Segmentos(c, Perfil.nombres, 0) { i -> manda("perfil", i) }; todo.addView(c.columna { addView(c.texto("Su perfil", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, izq = dp(4), abajo = dp(10))); addView(perfil, medidas(TODO, dp(44))) }, medidas(TODO, JUSTO, arriba = dp(22)))
        todo.addView(c.tarjeta {
            addView(c.opcion(R.drawable.ic_velocidad, "Medir su internet", "La prueba corre allá") { mide() })
            addView(c.opcion(R.drawable.ic_campana, "Hacerlo sonar", "Para encontrarlo, aunque esté en silencio") { manda("suena", 0) })
            addView(c.opcion(R.drawable.ic_antes, "Que vuelva a entrar a la red", "Si se quedó lento") { manda("reentra", 0) })
            addView(c.opcion(R.drawable.ic_cruz, "Desconectar su adaptador", "Seguirá con su propio internet") { conCandado(c) { manda("corta", 0) } }) }, medidas(TODO, JUSTO, arriba = dp(16)))
        todo.addView(c.columna { addView(c.texto("Los dos iguales", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, izq = dp(4), abajo = dp(10))); addView(c.tarjeta { addView(c.opcion(R.drawable.ic_dos, "Sincronizar ahora", ultima()) { junta(true) }); addView(c.interruptor("Sincronizar solo", "Cada hora, cuando los dos estén en la misma red.", Mem.b("parejaSola", true)) { Mem.pon("parejaSola", it) }) })
            addView(c.texto("Pasa contraseñas, nombres de equipos, reglas, horarios, mapas, el dibujo de cada módem y las pruebas del chip. Solo agrega lo que falta: no borra nada, salvo las pruebas del chip que tú hayas borrado. Viaja cifrado y directo de uno a otro, sin pasar por internet.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))) }, medidas(TODO, JUSTO, arriba = dp(24)))
        todo.addView(c.enlace("Separarlos") { Hoja(c, "¿Separar de ${Pareja.nombre}?") { h -> addView(c.texto("Lo que ya se pasaron se queda en los dos. Hazlo también en el otro.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Separar", true) { h.dismiss(); Pareja.separar(); arma() }, medidas(TODO, dp(52), arriba = dp(14))) } }, medidas(TODO, JUSTO, arriba = dp(12)))
        dato = Dato(nombre, donde, baja, sube, pila.dato, senal.dato, perfil, luz); ultimo?.let { pinta(it) }; todo.enCascada()
    }
    private fun ultima() = Mem.s("parejaJunta")?.toLongOrNull()?.let { "Última vez: hace ${tiempo((System.currentTimeMillis() - it) / 1000)}" } ?: "Todavía no se sincronizan"
    private val sigue = Runnable { late() }
    private fun late() { if (!viva) return; removeCallbacks(sigue); if (!Pareja.enlazada || ocupado) { postDelayed(sigue, 1000); return }; ocupado = true; thread { val r = Pareja.habla(JSONObject().put("q", "estado")); post { ocupado = false; if (!viva) return@post; if (r != null) { fallas = 0; ultimo = r; pinta(r) } else if (++fallas >= 2) dato?.let { it.luz.background = placa(Color.SUAVE, dp(6).toFloat()); it.donde.text = "No está a la mano. Abre la app allá y revisa que los dos estén en la misma red."; it.baja.text = "—"; it.sube.text = "—" }; postDelayed(sigue, 1500) } } }
    private fun pinta(r: JSONObject) { val d = dato ?: return; val on = r.optString("fase") == "EN_LINEA"; d.luz.background = placa(Color.BIEN, dp(6).toFloat()); d.nombre.text = r.optString("n"); d.donde.text = r.optString("por") + " en «${r.optString("red")}»" + r.optString("juego").let { if (it.isEmpty()) "" else ", jugando $it" }; d.baja.text = if (on) velocidad(r.optLong("baja")) else "—"; d.sube.text = if (on) velocidad(r.optLong("sube")) else "—"
        val p = r.optInt("pila", -1); d.pila.text = if (p < 0) "—" else "$p %" + if (r.optBoolean("cargando")) ", cargando" else ""; d.pila.setTextColor(if (p in 0..19) Color.ROJO else Color.TEXTO); val s = r.optInt("senal"); d.senal.text = if (s < 0) "$s dBm" else "—"; if (s < 0) d.senal.setTextColor(colorSenal(s)); d.perfil.poner(r.optInt("perfil")) }
    private fun manda(h: String, x: Int) { thread { val r = Pareja.habla(JSONObject().put("q", "orden").put("h", h).put("x", x)); post { if (viva) Toast.makeText(context, if (r?.optBoolean("ok") == true) "Listo" else "No contestó", Toast.LENGTH_SHORT).show() } } }
    private fun mide() { Toast.makeText(context, "Midiendo allá…", Toast.LENGTH_SHORT).show(); thread { val r = Pareja.habla(JSONObject().put("q", "medir"), 30_000); val m = r?.optDouble("mbps", -1.0)?.toFloat() ?: -1f; post { if (viva) Hoja(context, if (m > 0) "${mbps(m)} Mbps" else "No se pudo medir") { h -> addView(context.texto(if (m > 0) "Ping ${mseg(r!!.optDouble("ping").toFloat().takeIf { it > 0 })}. Medido en ${Pareja.nombre} con una descarga corta." else "No contestó o no tiene internet.", 16f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(8))); addView(context.boton("Cerrar", true) { h.dismiss() }, medidas(TODO, dp(50), arriba = dp(16))) } } } }
    private fun junta(aviso: Boolean) { if (aviso) Toast.makeText(context, "Sincronizando…", Toast.LENGTH_SHORT).show(); thread { val r = runCatching { Pareja.juntar() }.getOrNull(); post { if (!viva) return@post; if (r == null) { if (aviso) Toast.makeText(context, "No contestó", Toast.LENGTH_SHORT).show(); return@post }; arma()
        if (aviso || r.first.isNotEmpty() || r.second.isNotEmpty()) Hoja(context, "Ya están iguales") { h -> addView(context.texto("Aquí llegaron: ${r.first.ifEmpty { "nada nuevo" }}.\nAllá llegaron: ${r.second.ifEmpty { "nada nuevo" }}.", 16f, Color.SUAVE).apply { setLineSpacing(0f, 1.25f) }, medidas(TODO, JUSTO, arriba = dp(8))); addView(context.boton("Entendido", true) { h.dismiss() }, medidas(TODO, dp(50), arriba = dp(16))) } } } }
}
