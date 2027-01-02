package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Pareja
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.sin

private val MX = Locale("es", "MX")
private fun hora(t: Long) = horaCorta(SimpleDateFormat("h:mm a", MX).format(Date(t)))
private fun fecha(t: Long) = horaCorta(SimpleDateFormat("EEE d MMM, h:mm a", MX).format(Date(t)))
private fun Context.dice(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
private fun enLinea() = Motor.estado.fase == Fase.EN_LINEA
private fun Int.claro(a: Int) = this and 0xFFFFFF or (a.coerceIn(0, 255) shl 24)
private fun Context.cifra(tam: Float = 46f) = texto("", tam, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; includeFontPadding = false }
private fun Context.bajo() = texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
private fun Context.chica(s: String, c: Int = Color.SUAVE) = texto(s, 14f, c).apply { setLineSpacing(0f, 1.15f) }

// ------------------------------------------------------------------ 132. Lo mismo por los dos lados
/** Dos caminos hasta un punto: por los dos viajan las mismas bolitas, y se enciende el que llegó primero. */
@SuppressLint("ViewConstructor")
class CarreraView(c: Context) : View(c) {
    private var on = false; private var parte = .5f; private var ve = .5f; private var t = 0f; private var antes = 0L; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = Path(); private val m = android.graphics.PathMeasure(); private val q = FloatArray(2); private val a = c.getDrawable(R.drawable.ic_antena)!!.mutate(); private val b = c.getDrawable(R.drawable.ic_senal)!!.mutate(); private val s = c.getDrawable(R.drawable.ic_escudo)!!.mutate()
    fun poner(si: Boolean, x: Float) { on = si; parte = x; invalidate() }
    override fun onDraw(cv: Canvas) {
        val ya = android.os.SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceIn(0f, .05f); antes = ya; val anima = ValueAnimator.areAnimatorsEnabled(); if (anima && on) t += dt; ve += (parte - ve) * if (anima) .06f else 1f
        val x0 = dp(44).toFloat(); val x1 = width - dp(48).toFloat(); val y = height / 2f; val sep = height * .3f; p.strokeCap = Paint.Cap.ROUND
        for (i in 0..1) { val yy = if (i == 0) y - sep else y + sep; val gana = if (i == 0) ve else 1 - ve; val col = if (i == 0) Color.VERDE else PALETA[0]; r.reset(); r.moveTo(x0, yy); r.cubicTo(x0 + (x1 - x0) * .6f, yy, x0 + (x1 - x0) * .6f, y, x1, y); p.style = Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat() + dp(5) * gana; p.color = if (on) col.claro((50 + 110 * gana).toInt()) else Color.LINEA; cv.drawPath(r, p)
            if (on) { m.setPath(r, false); p.style = Paint.Style.FILL; for (k in 0..3) { val f = (t * (.42f + .16f * gana) + k / 4f) % 1f; m.getPosTan(m.length * f, q, null); p.color = col; cv.drawCircle(q[0], q[1], dp(4).toFloat(), p) } }
            val d = if (i == 0) a else b; p.style = Paint.Style.FILL; p.color = if (on) col.claro(0x30) else Color.PIEZA_ALTA; cv.drawCircle(x0 - dp(14), yy, dp(24).toFloat(), p); d.setTint(if (on) col else Color.SUAVE); val z = dp(13); d.setBounds((x0 - dp(14) - z).toInt(), (yy - z).toInt(), (x0 - dp(14) + z).toInt(), (yy + z).toInt()); d.draw(cv) }
        p.color = if (on) Color.VERDE else Color.PIEZA_ALTA; cv.drawCircle(x1 + dp(8), y, dp(30) + if (on) dp(2) * sin(t * 4) else 0f, p); s.setTint(if (on) Color.VERDE_TINTA else Color.SUAVE); val z = dp(16); s.setBounds((x1 + dp(8) - z).toInt(), (y - z).toInt(), (x1 + dp(8) + z).toInt(), (y + z).toInt()); s.draw(cv)
        if (isShown && anima && on) postInvalidateOnAnimation()
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class DoblePagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Por los dos lados", casa, 1000) {
    private val v = CarreraView(c); private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.bajo(); private val a = c.renglon("Llegó primero el adaptador", "—"); private val t = c.renglon("Llegó primero el teléfono", "—"); private val n = c.renglon("Paquetes mandados dos veces", "—"); private val g = c.renglon("Datos móviles de hoy", "—")
    init {
        fijar(v, 170); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4)))
        tarjeta(16) { addView(c.interruptor("Mandar por los dos", "Cada paquete sale por el adaptador y por el teléfono. Gana el que llegue primero.", Doble.encendido) { Doble.encendido = it; vibrarSuave(c); latido() }); addView(c.interruptor("Solo mientras juego", "Empieza y termina con el modo juego.", Doble.jugando) { Doble.jugando = it; latido() }); addView(c.eleccion("Qué se manda doble", "Las descargas y los videos gastarían mucho y no ganan nada.", listOf("Juegos y llamadas", "Todo"), Doble.modo - 1) { Doble.modo = it + 1 }) }
        tarjeta(12) { addView(a); addView(t); addView(n); addView(g) }; tarjeta(12) { addView(c.opcion(R.drawable.ic_moneda, "Presupuesto de datos", "Cuánto puede gastar al día") { casa.abrir(PresupuestoPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_escudo, "Proton", "Hace falta: su servidor junta los paquetes") { casa.abrir(VpnPagina(c, casa)) }) }
        parrafo("Sirve cuando un lado falla o brinca a ratos: el otro ya había llegado. No baja el ping de una línea que siempre va igual. Con STRIN y TP-Link ayuda si falla el Wi-Fi, pero no si se cae la línea, porque es la misma.", 14).textSize = 14f
    }
    override fun latido() {
        val k = Doble.cuenta(); val si = Doble.puesto; v.poner(si, k.parte); titulo.di(if (!Doble.encendido) "Apagado" else if (si) "Van por los dos lados" else "Esperando"); titulo.setTextColor(if (si) Color.BIEN else Color.TEXTO)
        sub.di(if (!Doble.encendido) "Menos lag cuando uno de tus internet tropieza." else if (si) "El adaptador y ${Puente.nombre()} llevan lo mismo." else Doble.falta.ifEmpty { "Un momento…" }); val s = k.adaptador + k.telefono; a.dato.di(if (s > 0) "${k.adaptador * 100 / s} %" else "—"); t.dato.di(if (s > 0) "${100 - k.adaptador * 100 / s} %" else "—"); n.dato.di("${k.dobles}"); g.dato.di(tamano(Presupuesto.usados))
    }
}

// ------------------------------------------------------------------ 133. Presupuesto
@SuppressLint("ViewConstructor", "SetTextI18n")
class PresupuestoPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Presupuesto de datos", casa, 1000) {
    private val TOPES = listOf(50, 100, 200, 500, 1000); private val num = c.cifra(); private val sub = c.bajo(); private val barra = BarraUso(c); private val dias = c.columna(); private val sigue: TextView; private var visto = ""
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(18))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(barra, medidas(TODO, dp(8), arriba = dp(16), izq = dp(12), der = dp(12)))
        sigue = c.boton("Seguir por hoy", true) { Presupuesto.perdonar(); vibrarSuave(c); latido() }; cuerpo.addView(sigue, medidas(TODO, dp(52), arriba = dp(16)))
        tarjeta(16) { addView(c.interruptor("Poner un límite por día", "Te aviso al llegar a 8 de cada 10.", Presupuesto.encendido) { Presupuesto.encendido = it; latido() }); addView(c.eleccion("MB al día", "", TOPES.map { if (it == 1000) "1 GB" else "$it" }, TOPES.indexOf(Presupuesto.tope)) { Presupuesto.tope = TOPES[it]; latido() }); addView(c.interruptor("Contar también al sumar", "Lo que baja por tus datos en «Sumar dos internet». Al llegar al límite, todo regresa al adaptador.", Presupuesto.sumar) { Presupuesto.sumar = it }) }
        seccion("La última semana"); cuerpo.addView(dias, medidas(TODO, JUSTO)); parrafo("Cuenta lo que usan de tus datos el cambio sin cortes y el envío doble. Lo que tú uses fuera del adaptador no se toca. Tu compañía puede contar un poco distinto.", 14).textSize = 14f
    }
    override fun latido() {
        val u = Presupuesto.usados; val t = Presupuesto.tope * 1_000_000L; val f = u / t.toFloat(); num.di(tamano(u)); sub.di(if (!Presupuesto.encendido) "de tus datos, hoy. Sin límite" else if (Presupuesto.perdonado) "de tus datos, hoy. Sin límite hasta la medianoche" else if (Presupuesto.puede) "de ${Presupuesto.tope} MB para hoy" else "Se acabó lo de hoy: las ayudas ya no usan tus datos"); num.setTextColor(if (Presupuesto.encendido && !Presupuesto.puede) Color.AMBAR else Color.TEXTO); barra.visibility = if (Presupuesto.encendido) VISIBLE else INVISIBLE; barra.poner(f.coerceIn(0f, 1f), if (f > .8f) Color.AMBAR else Color.VERDE); sigue.visibility = if (Presupuesto.encendido && !Presupuesto.puede) VISIBLE else GONE
        val v = Presupuesto.dias(7); val k = v.joinToString { tamano(it.second) }; if (k == visto) return; visto = k; val mas = v.maxOf { it.second }.coerceAtLeast(1); dias.vaciar(); dias.addView(context.tarjeta { v.reversed().forEachIndexed { i, (d, b) -> addView(context.fila { setPadding(dp(18), dp(8), dp(18), dp(8)); addView(context.texto(if (i == 0) "Hoy" else if (i == 1) "Ayer" else SimpleDateFormat("EEEE", MX).format(Date(d)).replaceFirstChar(Char::uppercase), 15f), medidas(dp(96), JUSTO)); addView(BarraUso(context).apply { poner(b / mas.toFloat(), PALETA[0]) }, medidas(0, dp(4), 1f, der = dp(12))); addView(context.texto(if (b == 0L) "Nada" else tamano(b), 14f, Color.SUAVE).apply { gravity = Gravity.END; fontFeatureSettings = "tnum" }, medidas(dp(70), JUSTO)) }) } })
    }
}

// ------------------------------------------------------------------ 130. Invitación
@SuppressLint("ViewConstructor", "SetTextI18n")
class InvitaPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Invitación a Minecraft", casa, 1000) {
    private val qr = QrView(c, Qr.hacer("minecraft:".toByteArray())!!); private val caja = c.columna { gravity = Gravity.CENTER_HORIZONTAL; background = placa(0xFFFFFFFF.toInt(), dp(22).toFloat()); setPadding(dp(16), dp(16), dp(16), dp(16)); addView(qr, medidas(dp(220), dp(220))) }; private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.bajo(); private val b1: TextView; private val b2: TextView; private val b3: TextView; private val nom = c.opcion(R.drawable.ic_juego, "Nombre del servidor", "…") { nombre() }; private var visto = ""
    init {
        cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(c.columna { gravity = Gravity.CENTER_HORIZONTAL; addView(caja, medidas(JUSTO, JUSTO)) }, medidas(TODO, JUSTO, arriba = dp(16)))
        b1 = c.boton("Mandar la invitación", true) { Invitacion.direccion()?.let { compartirTexto(c, Invitacion.texto(it), "Mandar a mis amigos"); Invitacion.mandada = it; latido() } }; b2 = c.boton("Probar en este teléfono") { Invitacion.direccion()?.let { d -> if (runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Invitacion.enlace(d)))) }.isFailure) c.dice("No encontré Minecraft en este teléfono") } }; b3 = c.boton("Abrir la puerta", true) { casa.abrir(PuertaPagina(c, casa)) }
        cuerpo.addView(b1, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(b2, medidas(TODO, dp(50), arriba = dp(10))); cuerpo.addView(b3, medidas(TODO, dp(54), arriba = dp(16))); tarjeta(14) { addView(nom); addView(c.opcion(R.drawable.ic_persona, "Portero", "Quién está dentro, y a qué horas abre") { casa.abrir(PorteroPagina(c, casa)) }) }
        parrafo("Si tu amigo apunta la cámara al código, su Minecraft se abre y agrega tu servidor solo. Funciona en Android y Windows con Minecraft Bedrock. Por mensaje le llegan la dirección y el puerto, para que los escriba.", 14).textSize = 14f; parrafo("El puerto lo presta Proton y puede cambiar. Si cambia, te aviso para que mandes otra.", 10).textSize = 14f
    }
    private fun nombre() = Hoja(context, "¿Cómo se llama?", true) { h -> val e = context.campo("Servidor de Lalo", Invitacion.nombre); addView(e, medidas(TODO, JUSTO, arriba = dp(12))); addView(context.boton("Guardar", true) { Invitacion.nombre = e.text.toString(); visto = "?"; h.dismiss(); latido() }, medidas(TODO, dp(50), arriba = dp(14))) }
    override fun latido() {
        val d = Invitacion.direccion(); val k = "$d ${Invitacion.nombre} ${Invitacion.mandada} ${Puerta.dice}"; if (k == visto) return; visto = k; nom.findViewWithTag<TextView>("nota").di(Invitacion.nombre); titulo.di(if (d == null) "La puerta está cerrada" else if (Invitacion.vieja) "Cambió: manda la nueva" else "Lista para mandar"); titulo.setTextColor(if (Invitacion.vieja) Color.AMBAR else if (d != null) Color.BIEN else Color.TEXTO)
        sub.di(d ?: if (Puerta.encendida) Puerta.dice.ifEmpty { "Abriéndola…" } else "Ábrela con Proton y aquí sale la invitación."); caja.visibility = if (d != null) VISIBLE else GONE; b1.visibility = caja.visibility; b2.visibility = caja.visibility; b3.visibility = if (d == null) VISIBLE else GONE; if (d != null) { Qr.hacer(Invitacion.enlace(d).toByteArray())?.let(qr::poner); qr.contentDescription = "Código para entrar a ${Invitacion.nombre}, $d" }
    }
}

// ------------------------------------------------------------------ 131. Portero
@SuppressLint("ViewConstructor", "SetTextI18n")
class PorteroPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Portero", casa, 2000) {
    private val num = c.cifra(60f); private val sub = c.bajo(); private val gente = c.columna(); private val fuera = c.columna(); private val pasos = c.columna(); private val horas = c.opcion(R.drawable.ic_reloj, "Horas", "…") { elige() }; private var visto = ""
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(16))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(gente, medidas(TODO, JUSTO, arriba = dp(16)))
        tarjeta(14) { addView(c.interruptor("Avisarme cuando alguien entre", "Con el país desde donde llega.", Portero.avisar) { Portero.avisar = it }); addView(c.interruptor("Abrir solo a ciertas horas", "Fuera de esas horas la puerta se cierra sola.", Portero.horario) { Portero.horario = it; visto = ""; latido() }); addView(horas); addView(c.opcion(R.drawable.ic_puerta, "Puerta a tu casa", "Abrirla o cerrarla") { casa.abrir(PuertaPagina(c, casa)) }) }
        cuerpo.addView(fuera, medidas(TODO, JUSTO)); cuerpo.addView(pasos, medidas(TODO, JUSTO)); parrafo("El país sale de una tabla que trae la app; si alguien usa VPN, verás el de su VPN. Quien cambie de dirección puede volver a entrar: para cerrarle a todos, usa también la lista de permitidos de tu servidor de Minecraft.", 16).textSize = 14f
    }
    private fun pide(t: String, m: Int, f: (Int) -> Unit) { TimePickerDialog(context, { _, h, x -> f(h * 60 + x) }, m / 60, m % 60, false).apply { setTitle(t) }.show() }
    private fun elige() { pide("¿Desde qué hora?", Portero.de) { a -> Portero.de = a; pide("¿Hasta qué hora?", Portero.a) { b -> Portero.a = b; visto = ""; latido() } } }
    private fun quien(v: Portero.Visita) = Hoja(context, v.pais ?: "No sé de dónde") { h -> val c = context; addView(c.nota("${v.ip}\nLleva ${tiempo(v.segundos)}. Mandó ${tamano(v.entra)} y recibió ${tamano(v.sale)}."), medidas(TODO, JUSTO, arriba = dp(6))); fun saca(m: Int, t: String) { h.dismiss(); Portero.sacar(v, m); vibrarSuave(c); c.dice(t); visto = ""; latido() }
        addView(c.boton("Sacarlo 10 minutos") { saca(10, "Fuera por 10 minutos") }, medidas(TODO, dp(52), arriba = dp(16))); addView(c.boton("Sacarlo por hoy") { saca(1440, "Fuera por un día") }, medidas(TODO, dp(52), arriba = dp(10))); addView(c.boton("No dejarlo entrar nunca", true) { saca(0, "Ya no puede entrar") }, medidas(TODO, dp(52), arriba = dp(10))) }
    override fun latido() {
        val v = Portero.visitas.filter { !it.casa }; val d = v.filter { it.dentro }; val abierta = Puerta.publico > 0 && Puerta.encendida; num.di(if (abierta) "${d.size}" else "—"); sub.di(if (!Puerta.encendida) "La puerta está cerrada." else if (!Portero.esHora()) "Abre a las ${Portero.hora(Portero.de)}." else if (!abierta) Puerta.dice.ifEmpty { "Abriendo la puerta…" } else if (d.size == 1) "persona en tu servidor" else "personas en tu servidor"); horas.visibility = if (Portero.horario) VISIBLE else GONE; horas.findViewWithTag<TextView>("nota").di("De ${Portero.hora(Portero.de)} a ${Portero.hora(Portero.a)}")
        val f = Portero.fuera; val p = Portero.pasos; val k = v.joinToString { "${it.ip}${it.dentro}${it.segundos / 10}" } + f.joinToString { it.ip } + p.size + Portero.tocaron; if (k == visto) return; visto = k; val c = context
        gente.vaciar(); if (v.isNotEmpty()) gente.addView(c.tarjeta { v.take(20).forEach { x -> addView(c.fila { setPadding(dp(16), dp(11), dp(12), dp(11)); minimumHeight = dp(64); addView(View(c).apply { background = placa(if (x.dentro) Color.VERDE else Color.LINEA, dp(6).toFloat()) }, medidas(dp(11), dp(11), der = dp(14))); addView(c.columna { addView(c.texto(x.pais ?: "No sé de dónde", 16f, Color.TEXTO, true)); addView(c.texto(if (x.dentro) "Lleva ${tiempo(x.segundos)} · ${tamano(x.entra + x.sale)}" else "Se fue hace ${tiempo(x.quieto)}", 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }) }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_sigue, Color.SUAVE, 20)); tocable(0, 14) { quien(x) } }) } })
        fuera.vaciar(); if (f.isNotEmpty()) { fuera.addView(c.texto("No pueden entrar", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(22), abajo = dp(10), izq = dp(4))); fuera.addView(c.tarjeta { f.forEach { x -> addView(c.fila { setPadding(dp(18), dp(8), dp(6), dp(8)); addView(c.columna { addView(c.texto("${x.pais} · ${x.ip}", 15f)); addView(c.texto(if (x.hasta == 0L) "Nunca" else "Hasta ${fecha(x.hasta)}", 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_cruz, Color.SUAVE, 18).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); contentDescription = "Dejar entrar a ${x.ip}"; tocable(0, 22) { Portero.perdonar(x); visto = ""; latido() } }, medidas(dp(46), dp(46))) }) } }); if (Portero.tocaron > 0) fuera.addView(c.nota("Tocaron ${Portero.tocaron} veces y no entraron."), medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4))) }
        pasos.vaciar(); if (p.isNotEmpty()) { pasos.addView(c.texto("Los que ya se fueron", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(22), abajo = dp(10), izq = dp(4))); pasos.addView(c.tarjeta { p.take(15).forEach { addView(c.renglon("${it.pais}, ${fecha(it.cuando)}", tiempo(it.segundos))) } }); pasos.addView(c.enlace("Borrar la lista") { Portero.olvidarPasos(); visto = ""; latido() }, medidas(TODO, JUSTO)) }
    }
}

// ------------------------------------------------------------------ 129. Entrar a tu casa
@SuppressLint("ViewConstructor", "SetTextI18n")
class CasaLejosPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Entrar a tu casa", casa, 1000) {
    private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.bajo(); private val cosas = c.columna(); private val entra: TextView; private val busca: TextView; private val sirve = c.bajo(); private var pide = false; private var error = ""; private var visto = "?"
    init {
        cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(16))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); entra = c.boton("Entrar a mi casa", true) { if (CasaLejos.conectado) { CasaLejos.salir(); latido() } else va(false) }; cuerpo.addView(entra, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(cosas, medidas(TODO, JUSTO, arriba = dp(14))); busca = c.boton("Buscar más aparatos") { va(true) }; cuerpo.addView(busca, medidas(TODO, dp(50), arriba = dp(10)))
        seccion("En el aparato que se queda en casa"); tarjeta { addView(c.interruptor("Este aparato abre la puerta", "Préndelo en la tablet y déjala en casa con su VPN. Solo tu otro aparato puede entrar.", CasaLejos.sirve) { CasaLejos.sirve = it; vibrarSuave(c); latido() }); addView(c.interruptor("Dejar la dirección en ntfy.sh", "Es un servicio gratis de internet. Guarda la dirección cifrada, así el otro la encuentra aunque cambie. Ellos solo ven letras sin sentido.", CasaLejos.tablon) { CasaLejos.tablon = it }); addView(sirve, medidas(TODO, JUSTO, izq = dp(18), der = dp(18), arriba = dp(6), abajo = dp(14))) }
        seccion("Cómo se pone"); parrafo("1.  Enlaza el teléfono y la tablet en «Mi otro aparato».\n2.  En la tablet agrega su propio archivo de Proton, con NAT-PMP y un servidor P2P. No uses el mismo archivo en los dos: se pelean.\n3.  Prende aquí arriba «Este aparato abre la puerta» en la tablet y déjala cargando.\n4.  Con los dos en casa, toca «Entrar a mi casa» una vez en el teléfono. Desde ahí ya funciona afuera.", 0, Color.TEXTO)
        tarjeta(14) { addView(c.opcion(R.drawable.ic_equipos, "Mi otro aparato", if (Pareja.enlazada) "Enlazado con ${Pareja.nombre}" else "Todavía no enlazas") { casa.abrir(ParejaPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_escudo, "Proton", "El servidor que abre la puerta") { casa.abrir(VpnPagina(c, casa)) }) }
        parrafo("Abre páginas de tu casa: Nimbo, tu módem, un disco de red. Todo va cifrado entre tus dos aparatos. No sirve para juegos, para eso está la puerta de Minecraft.", 14).textSize = 14f
    }
    private fun va(b: Boolean) { if (pide) return; pide = true; error = ""; latido(); thread(name = "entrar") { val e = CasaLejos.entrar(b); post { pide = false; error = e ?: ""; visto = "?"; latido(); if (e == null) vibrarSuave(context) } } }
    override fun latido() {
        val on = CasaLejos.conectado; titulo.di(if (pide) "Buscando tu casa" else if (on) "Estás en casa" else if (error.isNotEmpty()) "No entré" else "Tu casa, desde la calle"); titulo.setTextColor(if (on && !pide) Color.BIEN else if (error.isNotEmpty() && !pide) Color.AMBAR else Color.TEXTO); sub.di(if (pide) "Puede tardar unos segundos." else if (on) "Por ${CasaLejos.nombre}. ${CasaLejos.modo}." else error.ifEmpty { if (!Pareja.enlazada) "Primero enlaza tus dos aparatos." else "Abre tu nube o tu módem desde donde andes." }); entra.di(if (pide) "Un momento…" else if (on) "Salir" else "Entrar a mi casa"); busca.visibility = if (on) VISIBLE else GONE; busca.di(if (pide) "Buscando…" else "Buscar más aparatos")
        sirve.di(if (!CasaLejos.sirve) "" else CasaLejos.falta.ifEmpty { "Lista. ${CasaLejos.direccion() ?: "Falta saber su dirección de afuera."}" + if (CasaLejos.dentro > 0) "\nTu otro aparato está dentro." else "" }); sirve.visibility = if (CasaLejos.sirve) VISIBLE else GONE; sirve.setTextColor(if (CasaLejos.sirve && CasaLejos.falta.isEmpty()) Color.BIEN else Color.AMBAR)
        val k = CasaLejos.cosas.joinToString { it.h + it.p }; if (k == visto) return; visto = k; cosas.vaciar(); if (CasaLejos.cosas.isNotEmpty()) { cosas.addView(context.tarjeta { CasaLejos.cosas.forEach { x -> addView(context.opcion(if (x.nombre == "Tu módem") R.drawable.ic_modem else R.drawable.ic_consumo, x.nombre, "${x.tipo} · ${x.h}${if (x.p != 80) ":${x.p}" else ""}") { val u = runCatching { CasaLejos.enlace(x) }.getOrNull(); if (u != null) casa.abrir(NavegadorPagina(context, casa, u)) }) } }); cosas.entrar() }
    }
}

// ------------------------------------------------------------------ 134. ¿Alcanza para esto?
@SuppressLint("ViewConstructor", "SetTextI18n")
class AlcanzaPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "¿Alcanza para esto?", casa, 400) {
    private val ICONOS = listOf(R.drawable.ic_video, R.drawable.ic_video, R.drawable.ic_juego, R.drawable.ic_camara, R.drawable.ic_antena, R.drawable.ic_mundo, R.drawable.ic_nota); private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.bajo(); private val barra = BarraUso(c); private val b: TextView; private val r = c.columna(); private var conTel = Mem.b("alcanzaTel", true)
    init {
        cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(16))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(barra, medidas(TODO, dp(4), arriba = dp(14), izq = dp(24), der = dp(24))); b = c.boton("Medir ahora", true) { mide() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(r, medidas(TODO, JUSTO))
        tarjeta(14) { addView(c.interruptor("Medir también el internet del teléfono", "Así te digo por cuál lado conviene. Si son tus datos, gasta entre 10 y 30 MB.", conTel) { conTel = it; Mem.pon("alcanzaTel", it) }) }; parrafo("Son las velocidades que piden las apps de video y juegos, con un poco de margen. Si alguien más en casa se pone a descargar, cambia.", 14).textSize = 14f; Alcanza.ultimo?.let { (t, l) -> if (System.currentTimeMillis() - t < 1_800_000) pinta(l, t) }
    }
    private fun mide() { if (Alcanza.corre) { Alcanza.cancelar(); return }; val e = Alcanza.medir(conTel) { l, mal -> if (isAttachedToWindow) { if (l.isEmpty()) { if (mal.isNotEmpty()) context.dice(mal) } else { pinta(l, System.currentTimeMillis()); vibrarSuave(context) }; latido() } }; if (e != null) context.dice(e) else { r.vaciar(); vibrarSuave(context) }; latido() }
    private fun pinta(l: List<Alcanza.Lado>, t: Long) {
        val c = context; r.vaciar(); r.addView(c.tarjeta { Alcanza.COSAS.forEachIndexed { i, x -> val d = Alcanza.mejor(x, l); val col = when (d.grado) { 2 -> Color.BIEN; 1 -> Color.AMBAR; else -> Color.ROJO }; addView(c.fila { setPadding(dp(16), dp(11), dp(16), dp(11)); minimumHeight = dp(64); addView(c.icono(ICONOS[i], col), medidas(dp(24), dp(24), der = dp(16))); addView(c.columna { addView(c.texto(x.nombre, 16f, Color.TEXTO, true)); val n = listOfNotNull(d.porque.ifEmpty { null }, if (l.size > 1 && d.grado > 0) "Por ${d.lado!!.nombre.replaceFirstChar(Char::lowercase).let { if (it == "adaptador") "el adaptador" else if (it.startsWith("wi")) "el Wi-Fi" else "tus datos" }}" else null).joinToString(" "); if (n.isNotEmpty()) addView(c.texto(n, 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f, der = dp(8))); addView(c.ficha(if (d.grado == 0) "No" else if (d.nivel == "bien") (if (d.grado == 2) "Sí" else "Justo") else d.nivel, col)) }) } }, medidas(TODO, JUSTO, arriba = dp(16)))
        r.addView(c.tarjeta { l.forEach { addView(c.renglon(it.nombre, "↓ ${mbps(it.baja)}" + (it.sube?.let { s -> "  ↑ ${mbps(s)}" } ?: "") + "  ${mseg(it.ping.mediana)}")) }; addView(c.renglon("Medido", hora(t))) }, medidas(TODO, JUSTO, arriba = dp(10)))
        thread { val h = runCatching { Alcanza.aEstaHora() }.getOrNull() ?: return@thread; if (h.second < h.first * .7f) post { r.addView(c.chica("Ojo: en la siguiente hora esta red suele bajar de ${mbps(h.first)} a ${mbps(h.second)} Mbps.", Color.AMBAR), medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))) } }; r.entrar()
    }
    override fun latido() { val va = Alcanza.corre; titulo.di(if (va) "Midiendo" else if (r.childCount > 0) "Para esto alcanza" else "¿Qué puedes hacer ahora?"); sub.di(if (va) (if (Tope.corriendo) Tope.nombre(Tope.camino) else Alcanza.dice) + "…" else if (r.childCount > 0) "" else "Mido unos 20 segundos y te digo para qué da."); sub.visibility = if (sub.text.isEmpty()) GONE else VISIBLE; b.di(if (va) "Cancelar" else if (r.childCount > 0) "Medir otra vez" else "Medir ahora"); barra.visibility = if (va) VISIBLE else INVISIBLE; barra.poner(if (Tope.corriendo) .25f + .75f * Tope.avance else .12f, Color.VERDE) }
}

// ------------------------------------------------------------------ 135. Mis partidas
/** La partida entera en una tira: el color dice cómo iba y las marcas, dónde brincó. */
@SuppressLint("ViewConstructor")
class PartidaView(c: Context, private val p: Partidas.Partida) : View(c) {
    private val q = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.SUAVE; textSize = resources.displayMetrics.scaledDensity * 12f }; private var f = 0f
    init { contentDescription = "Ping de la partida: ${mseg(p.ping)}, con ${p.brincos.size} brincos"; if (ValueAnimator.areAnimatorsEnabled()) ValueAnimator.ofFloat(0f, 1f).apply { duration = 700; addUpdateListener { f = it.animatedValue as Float; invalidate() }; start() } else f = 1f }
    override fun onDraw(cv: Canvas) {
        val v = p.curva; if (v.isEmpty()) return; val aba = height - t.textSize - dp(8); val arr = dp(14).toFloat(); val techo = maxOf(120f, v.filter { !it.isNaN() }.maxOrNull() ?: 0f).coerceAtMost(600f); val w = width / v.size.toFloat()
        for (i in v.indices) { val x = v[i]; val a = if (x.isNaN()) 1f else (x / techo).coerceIn(.03f, 1f); q.color = if (x.isNaN()) Color.ROJO.claro(0x60) else colorPing(x); cv.drawRoundRect(RectF(i * w + w * .12f, aba - (aba - arr) * a * f, (i + 1) * w - w * .12f, aba), w * .3f, w * .3f, q) }
        q.color = Color.TEXTO; p.brincos.forEach { b -> val x = b.seg * width / p.segundos.toFloat(); cv.drawCircle(x.coerceIn(dp(3).toFloat(), width - dp(3).toFloat()), dp(5).toFloat(), dp(3).toFloat(), q) }; t.textAlign = Paint.Align.LEFT; cv.drawText("0:00", 0f, height - dp(2).toFloat(), t); t.textAlign = Paint.Align.RIGHT; cv.drawText("%d:%02d".format(p.segundos / 60, p.segundos % 60), width.toFloat(), height - dp(2).toFloat(), t)
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class PartidasPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Mis partidas", casa, 1000) {
    private val ahora = c.columna(); private val num = c.cifra(40f); private val sub = c.bajo(); private val linea = LineaView(c, 120, 0f, null, 120f) { mseg(it) }; private val l = c.columna(); private var visto = -1
    init {
        ahora.background = placa(Color.PIEZA, dp(20).toFloat(), Color.VERDE, dp(1)); ahora.setPadding(dp(16), dp(16), dp(16), dp(12)); ahora.addView(num, medidas(TODO, JUSTO)); ahora.addView(sub, medidas(TODO, JUSTO, arriba = dp(4))); ahora.addView(linea, medidas(TODO, dp(100), arriba = dp(10))); cuerpo.addView(ahora, medidas(TODO, JUSTO, arriba = dp(8), abajo = dp(6))); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(8)))
        tarjeta(14) { addView(c.interruptor("Apuntar mis partidas", "Empieza y termina solo con el modo juego.", Partidas.encendido) { Partidas.encendido = it }); addView(c.interruptor("Avisarme al terminar", "Con la nota y qué causó los brincos.", Partidas.avisar) { Partidas.avisar = it }); addView(c.opcion(R.drawable.ic_ruta, "El mejor camino", "Por cuál servidor tarda menos cada juego") { casa.abrir(CaminosPagina(c, casa)) }) }
        parrafo("Solo cuenta partidas de más de un minuto con el adaptador. Si el servidor del juego contesta a un ping, mido hacia él; si no, hacia internet.", 14).textSize = 14f
    }
    private fun colorNota(n: Int) = if (n >= 8) Color.BIEN else if (n >= 5) Color.AMBAR else Color.ROJO
    override fun latido() {
        val va = Partidas.corre; ahora.visibility = if (va) VISIBLE else GONE; if (va) { val v = Partidas.vivos(120); val u = v.lastOrNull()?.juego; num.di(mseg(u)); num.setTextColor(colorPing(u)); sub.di("Jugando ${Partidas.de}"); linea.poner(LineaView.Trazo(FloatArray(v.size) { v[it].juego ?: Float.NaN }, Color.VERDE)) }
        val t = Partidas.todas; if (t.size == visto) return; visto = t.size; l.vaciar(); val c = context
        if (t.isEmpty()) { l.addView(c.nota("Todavía no hay ninguna. Juega con el adaptador conectado y aquí aparece."), medidas(TODO, JUSTO, izq = dp(4))); return }
        l.addView(c.tarjeta { t.forEach { p -> addView(c.fila { setPadding(dp(14), dp(10), dp(14), dp(10)); minimumHeight = dp(68); addView(c.texto("${p.nota}", 20f, colorNota(p.nota), true).apply { gravity = Gravity.CENTER; background = placa(colorNota(p.nota).claro(0x22), dp(14).toFloat()); fontFeatureSettings = "tnum" }, medidas(dp(44), dp(44), der = dp(14))); addView(c.columna { addView(c.texto(p.juego, 16f, Color.TEXTO, true).apply { maxLines = 1 }); addView(c.texto("${fecha(p.t)} · ${tiempo(p.segundos.toLong())} · ${mseg(p.ping)}", 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_sigue, Color.SUAVE, 20)); tocable(0, 14) { casa.abrir(UnaPartida(c, casa, p)) } }) } })
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class UnaPartida(c: Context, casa: Anfitrion, p: Partidas.Partida) : Pagina(c, p.juego, casa::cerrar) {
    init {
        val col = if (p.nota >= 8) Color.BIEN else if (p.nota >= 5) Color.AMBAR else Color.ROJO; cuerpo.addView(c.cifra(64f).apply { text = "${p.nota}"; setTextColor(col) }, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(c.bajo().apply { text = when { p.nota >= 9 -> "Excelente partida"; p.nota >= 7 -> "Buena, con algún tropiezo"; p.nota >= 5 -> "Regular: se sintió el lag"; else -> "Estuvo difícil" } + "\n${fecha(p.t)}, ${p.por}" }, medidas(TODO, JUSTO, arriba = dp(4)))
        cuerpo.addView(c.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(14), dp(14), dp(14), dp(12)); addView(PartidaView(c, p), medidas(TODO, dp(150))) }, medidas(TODO, JUSTO, arriba = dp(16))); tarjeta(12) { addView(c.renglon("Duró", tiempo(p.segundos.toLong()))); addView(c.renglon("Ping", mseg(p.ping), colorPing(p.ping))); addView(c.renglon("Varía", mseg(p.varia))); addView(c.renglon("Se perdió", "%.1f %%".format(p.pierde))) }
        seccion(if (p.brincos.isEmpty()) "Sin brincos" else if (p.brincos.size == 1) "1 brinco" else "${p.brincos.size} brincos"); if (p.brincos.isEmpty()) parrafo("El ping se mantuvo parejo toda la partida.") else tarjeta { p.brincos.forEach { b -> addView(c.fila { setPadding(dp(16), dp(9), dp(16), dp(9)); addView(c.texto("%d:%02d".format(b.seg / 60, b.seg % 60), 15f, Color.TEXTO, true).apply { fontFeatureSettings = "tnum" }, medidas(dp(58), JUSTO)); addView(c.columna { addView(c.texto(if (b.peor >= 999f) "Sin respuesta ${b.dura} s" else "${mseg(b.peor)} durante ${b.dura} s", 15f)); addView(c.texto(b.porque, 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)) }) } }
        cuerpo.addView(c.boton("Compartir") { compartirTexto(c, "${p.juego}: ${p.nota} de 10\n${tiempo(p.segundos.toLong())}, ping ${mseg(p.ping)}, ${p.brincos.size} brincos\n" + p.brincos.take(10).joinToString("\n") { "%d:%02d  ".format(it.seg / 60, it.seg % 60) + it.porque }) }, medidas(TODO, dp(50), arriba = dp(16)))
    }
}

// ------------------------------------------------------------------ 136. El mejor camino
@SuppressLint("ViewConstructor", "SetTextI18n")
class CaminosPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "El mejor camino", casa, 500) {
    private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.bajo(); private val barra = BarraUso(c); private val l = c.columna(); private val r = c.columna(); private var visto = "?"; private var de: Triple<String, String, MejorCamino.Mejor>? = null
    init {
        cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(barra, medidas(TODO, dp(4), arriba = dp(14), izq = dp(24), der = dp(24))); cuerpo.addView(r, medidas(TODO, JUSTO)); seccion("¿Qué juego?"); cuerpo.addView(l, medidas(TODO, JUSTO))
        tarjeta(14) { addView(c.interruptor("Ponerlo solo", "Al terminar de medir, si otro camino gana por algo que se note, ese juego se queda en él.", MejorCamino.solo) { MejorCamino.solo = it }); addView(c.interruptor("Repetir cada semana", "Cuando no estés usando internet.", MejorCamino.semana) { MejorCamino.semana = it }); addView(c.opcion(R.drawable.ic_mundo, "Cada app en su país", "Ver o cambiar por dónde va cada una") { casa.abrir(VpnAppsPagina(c, casa)) }) }
        parrafo("Casi siempre gana ir directo. Una VPN ayuda cuando tu compañía manda los datos de ese juego dando vueltas. Muchos servidores no contestan a un ping: en ese caso mido al centro de datos más parecido, y te lo digo.", 14).textSize = 14f
    }
    private fun mide(k: String, n: String) { r.vaciar(); val e = MejorCamino.medir(k) { m, mal -> if (isAttachedToWindow) { visto = "?"; if (m != null) { de = Triple(k, n, m); pinta(); vibrarSuave(context) } else if (mal.isNotEmpty()) context.dice(mal); latido() } }; if (e != null) Hoja(context, n) { h -> addView(context.nota(e), medidas(TODO, JUSTO, arriba = dp(6))); addView(context.boton("Está bien", true) { h.dismiss() }, medidas(TODO, dp(50), arriba = dp(16))) }; latido() }
    private fun pinta() {
        val (k, n, m) = de ?: return; val c = context; r.vaciar(); val g = m.gana ?: return; val hoy = MejorCamino.puesto(k) ?: if (Vpn.puesta) Vpn.escogido else VpnApps.SIN; val mas = m.vias.filter { it.sirve }.maxOf { it.ms }
        r.addView(c.columna { background = placa(Color.PIEZA, dp(20).toFloat(), Color.VERDE, dp(1)); setPadding(dp(18), dp(16), dp(18), dp(14)); addView(c.texto("$n: ${if (g.id == VpnApps.SIN) "directo" else g.nombre}", 19f, Color.BIEN, true)); addView(c.nota("${mseg(g.ms)} hasta ${m.hacia}. ${hora(m.cuando)}"), medidas(TODO, JUSTO, arriba = dp(4)))
            m.vias.sortedBy { it.nota }.forEach { v -> addView(c.columna { addView(c.fila { addView(c.texto(v.nombre + if (v.id == hoy) " · ahora" else "", 15f, if (v === g) Color.TEXTO else Color.SUAVE, v === g).apply { maxLines = 1 }, medidas(0, JUSTO, 1f)); addView(c.texto(if (v.sirve) "${mseg(v.ms)} ± ${"%.0f".format(v.varia)}" else "no contestó", 14f, if (v.sirve) colorPing(v.ms) else Color.SUAVE).apply { fontFeatureSettings = "tnum" }) }); if (v.sirve) addView(BarraUso(c).apply { poner(v.ms / mas, if (v === g) Color.VERDE else PALETA[0]) }, medidas(TODO, dp(4), arriba = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(12))) } }, medidas(TODO, JUSTO, arriba = dp(16)))
        val vale = MejorCamino.conviene(k, m) != null; if (g.id != hoy && !vale) r.addView(c.chica("El de ahora va casi igual. No hace falta cambiar."), medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4)))
        if (g.id != hoy) r.addView(c.boton(if (vale) "Usar ese camino en $n" else "Cambiarlo de todos modos", vale) { MejorCamino.aplicar(k, g.id); vibrarSuave(c); c.dice("Listo. Si el juego está abierto, ciérralo y ábrelo otra vez"); visto = "?"; pinta(); latido() }, medidas(TODO, dp(54), arriba = dp(12))) else r.addView(c.chica("Ya va por el mejor."), medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))); r.entrar()
    }
    override fun latido() {
        val va = MejorCamino.midiendo; titulo.di(if (va.isNotEmpty()) "Probando" else "¿Por dónde tarda menos?"); sub.di(if (va.isNotEmpty()) "$va…" else "Comparo ir directo contra cada servidor de tu VPN."); barra.visibility = if (va.isNotEmpty()) VISIBLE else INVISIBLE; barra.poner(MejorCamino.avance, Color.VERDE); if (visto != "?") return; visto = ""
        thread { val c = context; val j = Apps.instaladas(c).filter { Juego.es(it) || Mem.s("srvIp_${it.packageName}") != null && Partidas.todas.any { p -> p.paquete == it.packageName } }.map { it to Apps.vista(c, it) }.sortedWith(compareByDescending<Pair<android.content.pm.ApplicationInfo, AppVista>> { Mem.s("srvIp_${it.first.packageName}") != null }.thenBy { it.second.nombre.lowercase() }); post { l.vaciar(); if (j.isEmpty()) { l.addView(c.nota("No encontré juegos. Márcalos en «Modo juego»."), medidas(TODO, JUSTO, izq = dp(4))); return@post }
            l.addView(c.tarjeta { j.take(40).forEach { (i, v) -> val k = i.packageName; val m = MejorCamino.de(k); val g = m?.gana; addView(c.fila { setPadding(dp(16), dp(10), dp(14), dp(10)); minimumHeight = dp(62); addView(iconoApp(c, v.icono), medidas(dp(34), dp(34), der = dp(14))); addView(c.columna { addView(c.texto(v.nombre, 16f).apply { maxLines = 1 }); addView(c.texto(if (g != null) "${if (g.id == VpnApps.SIN) "Directo" else g.nombre} · ${mseg(g.ms)}" else if (Mem.s("srvIp_$k") == null) "Juégalo un minuto para conocer su servidor" else "Sin medir", 13f, if (g != null) Color.BIEN else Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_sigue, Color.SUAVE, 20)); tocable(0, 14) { if (m != null) Hoja(c, v.nombre) { h -> addView(c.nota("Medido el ${fecha(m.cuando)}."), medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Ver el resultado", true) { h.dismiss(); de = Triple(k, v.nombre, m); pinta(); irArriba() }, medidas(TODO, dp(52), arriba = dp(14))); addView(c.boton("Medir otra vez") { h.dismiss(); mide(k, v.nombre); irArriba() }, medidas(TODO, dp(52), arriba = dp(10))) } else { mide(k, v.nombre); irArriba() } } }) } }) } }
    }
    private fun irArriba() { var v: android.view.ViewParent? = cuerpo.parent; while (v != null && v !is android.widget.ScrollView) v = v.parent; (v as? android.widget.ScrollView)?.smoothScrollTo(0, 0) }
}

// ------------------------------------------------------------------ 137. Quién entra y a qué hora
/** Una raya de 24 horas por aparato. Lo gris es cuando la app no estaba mirando. */
@SuppressLint("ViewConstructor")
class DiaView(c: Context, private val mirado: BooleanArray, private val u: Asistencia.Uno?) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.SUAVE; textSize = resources.displayMetrics.scaledDensity * 11f; textAlign = Paint.Align.CENTER }; private val r = RectF()
    override fun onDraw(cv: Canvas) {
        val w = width / 288f; if (u == null) { listOf("12 am", "6 am", "12 pm", "6 pm", "12 am").forEachIndexed { i, s -> t.textAlign = if (i == 0) Paint.Align.LEFT else if (i == 4) Paint.Align.RIGHT else Paint.Align.CENTER; cv.drawText(s, width * i / 4f, height - dp(2).toFloat(), t) }; return }
        val h = height.toFloat(); r.set(0f, 0f, width.toFloat(), h); p.color = Color.LINEA; cv.drawRoundRect(r, h / 2, h / 2, p); p.color = Color.PIEZA_ALTA; var i = 0; while (i < 288) { if (!mirado[i]) { i++; continue }; var f = i; while (f + 1 < 288 && (mirado[f + 1] || (f + 2 < 288 && mirado[f + 2]))) f++; cv.drawRect(i * w, 0f, (f + 1) * w, h, p); i = f + 1 }
        p.color = Color.VERDE; u.tramos().forEach { r.set(it.first * w, 0f, maxOf((it.last + 1) * w, it.first * w + h * .6f), h); cv.drawRoundRect(r, h / 2, h / 2, p) }
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class AsistenciaPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Quién entra y a qué hora", casa::cerrar) {
    private var atras = 0L; private val dia = c.texto("", 17f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val l = c.columna(); private val antes: View; private val sigue: View
    init {
        fun flecha(i: Int, d: String, f: () -> Unit): View { return c.icono(i, Color.TEXTO, 22).apply { setPadding(dp(13), dp(13), dp(13), dp(13)); contentDescription = d; tocable(0, 24) { f() } } }
        antes = flecha(R.drawable.ic_sigue, "El día anterior") { if (atras < 7) { atras++; arma() } }.apply { rotation = 180f }; sigue = flecha(R.drawable.ic_sigue, "El día siguiente") { if (atras > 0) { atras--; arma() } }
        cuerpo.addView(c.fila { addView(antes, medidas(dp(48), dp(48))); addView(dia, medidas(0, JUSTO, 1f)); addView(sigue, medidas(dp(48), dp(48))) }, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(6)))
        tarjeta(14) { addView(c.interruptor("Apuntar quién está", "Cada cinco minutos, mientras el adaptador esté en la red de tu casa.", Asistencia.encendido) { Asistencia.encendido = it; arma() }) }; cuerpo.addView(c.enlace("Borrar todo lo apuntado") { Hoja(c, "¿Borrar todo?") { h -> addView(c.boton("Borrar", true) { h.dismiss(); Asistencia.borrar(); arma() }, medidas(TODO, dp(50), arriba = dp(14))); addView(c.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) } }, medidas(TODO, JUSTO))
        parrafo("Habla de aparatos, no de personas: un teléfono dormido o apagado parece que se fue. Se guarda solo aquí, una semana, y nunca en redes de otros. Si vives con más gente, lo justo es avisarles.", 6).textSize = 14f
    }
    override fun alMostrar() = arma()
    private fun arma() {
        val d = LocalDate.now().minusDays(atras); dia.text = if (atras == 0L) "Hoy" else if (atras == 1L) "Ayer" else d.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", MX)).replaceFirstChar(Char::uppercase); antes.alpha = if (atras < 7) 1f else .3f; sigue.alpha = if (atras > 0) 1f else .3f; val yo = atras
        thread { val v = Asistencia.leer(d); post { if (yo != atras) return@post; val c = context; l.vaciar(); if (v.quienes.isEmpty()) { l.addView(c.nota(if (!Asistencia.encendido) "Apagado. Préndelo abajo y desde hoy empiezo a apuntar." else "Nada apuntado este día."), medidas(TODO, JUSTO, izq = dp(4), arriba = dp(6))); return@post }
            l.addView(c.tarjeta { setPadding(dp(16), dp(12), dp(16), dp(10)); addView(DiaView(c, v.mirado, null), medidas(TODO, dp(18), abajo = dp(6))); v.quienes.forEach { u -> val t = u.tramos(); addView(c.columna { addView(c.fila { addView(c.texto(Asistencia.nombre(u.mac), 15f, Color.TEXTO, true).apply { maxLines = 1 }, medidas(0, JUSTO, 1f, der = dp(8))); addView(c.texto("${Asistencia.hora(t.first().first)} a ${Asistencia.hora(t.last().last + 1)}", 13f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }) }); addView(DiaView(c, v.mirado, u), medidas(TODO, dp(12), arriba = dp(6))); setPadding(0, dp(9), 0, dp(9)); tocable(0, 10) { nombra(u.mac) } }) } }) } }
    }
    private fun nombra(mac: String) = Hoja(context, "¿De quién es?", true) { h -> val e = context.campo("Tablet de la sala", Conocidos.etiqueta(mac) ?: ""); addView(context.nota(mac), medidas(TODO, JUSTO, arriba = dp(4))); addView(e, medidas(TODO, JUSTO, arriba = dp(10))); addView(context.boton("Guardar", true) { Conocidos.etiquetar(mac, e.text.toString()); h.dismiss(); arma() }, medidas(TODO, dp(50), arriba = dp(14))) }
}

// ------------------------------------------------------------------ 138. Doctor
@SuppressLint("ViewConstructor", "SetTextI18n")
class DoctorPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Doctor de la tele y el Xbox", casa, 500) {
    private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.bajo(); private val barra = BarraUso(c); private val linea = LineaView(c, Doctor.DURA, 0f, null, 2f) { "${mbps(it)} Mbps" }; private val caja = c.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12)); addView(linea, medidas(TODO, dp(110))); visibility = GONE }; private val r = c.columna(); private val l = c.columna(); private var visto = "?"; private var quien = ""; private var listo = false
    init {
        cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(14))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(barra, medidas(TODO, dp(4), arriba = dp(14), izq = dp(24), der = dp(24))); cuerpo.addView(caja, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(r, medidas(TODO, JUSTO)); seccion("Conectados a tu Repetidor"); cuerpo.addView(l, medidas(TODO, JUSTO)); tarjeta(14) { addView(c.opcion(R.drawable.ic_reparte, "Repetidor", "Prender tu red y ver su clave") { casa.abrir(RepetidorPagina(c, casa)) }) }
        parrafo("Solo puedo revisar lo que se conecta a la red que crea tu adaptador: por ahí pasan sus datos. Ten puesto el juego o el video mientras lo reviso.", 14).textSize = 14f
    }
    private fun nombre(x: Repetidor.Visita) = Conocidos.etiqueta(x.mac) ?: x.nombre.ifEmpty { "Aparato sin nombre" }
    private fun pregunta(x: Repetidor.Visita) { val a = Doctor.adivina(nombre(x)); Hoja(context, "¿Qué es ${nombre(x)}?") { h -> listOf("Una consola" to R.drawable.ic_juego, "Una tele" to R.drawable.ic_video, "Otra cosa" to R.drawable.ic_equipos).forEachIndexed { i, (t, ic) -> addView(context.opcion(ic, t, if (i == a) "Parece que es esto" else "") { h.dismiss(); va(x, i) }) } } }
    private fun va(x: Repetidor.Visita, t: Int) { quien = nombre(x); r.vaciar(); listo = false; Doctor.revisar(x.mac, t) { p -> if (isAttachedToWindow && p != null) { listo = true; muestra(p); vibrarSuave(context) }; latido() }; latido() }
    private fun muestra(p: Doctor.Parte) { val c = context; r.vaciar(); linea.poner(LineaView.Trazo(p.baja, Color.VERDE), LineaView.Trazo(p.sube, PALETA[0])); val malos = p.pistas.count { it.grado == 2 }; r.addView(c.tarjeta { p.pistas.forEach { x -> val col = when (x.grado) { 2 -> Color.ROJO; 1 -> Color.AMBAR; else -> Color.BIEN }; addView(c.fila { setPadding(dp(16), dp(11), dp(16), dp(11)); gravity = Gravity.TOP; addView(View(c).apply { background = placa(col, dp(6).toFloat()) }, medidas(dp(11), dp(11), der = dp(14), arriba = dp(5))); addView(c.columna { addView(c.texto(x.titulo, 16f, Color.TEXTO, true)); addView(c.chica(x.porque)) }, medidas(0, JUSTO, 1f)) }) } }, medidas(TODO, JUSTO, arriba = dp(14))); titulo.text = if (malos == 0) "Está sano" else if (malos == 1) "Le encontré un problema" else "Le encontré $malos problemas"; r.entrar() }
    override fun latido() {
        val va = Doctor.corre; if (va) { titulo.di("Revisando $quien"); sub.di("Faltan ${Doctor.DURA - Doctor.va} segundos"); synchronized(Doctor.baja) { linea.poner(LineaView.Trazo(Doctor.baja.toFloatArray(), Color.VERDE), LineaView.Trazo(Doctor.sube.toFloatArray(), PALETA[0])) } } else if (!listo) { titulo.di("¿A quién reviso?"); sub.di(if (Repetidor.encendido) "Tócalo abajo." else "Prende tu Repetidor y conecta ahí la tele o el Xbox.") } else sub.di(quien); barra.visibility = if (va) VISIBLE else INVISIBLE; barra.poner(Doctor.va / Doctor.DURA.toFloat(), Color.VERDE); caja.visibility = if (va || listo) VISIBLE else GONE
        val v = Repetidor.visitas.filter { it.dentro }; val k = v.joinToString { it.mac + nombre(it) }; if (k == visto) return; visto = k; l.vaciar(); if (v.isEmpty()) l.addView(context.nota("Nadie por ahora."), medidas(TODO, JUSTO, izq = dp(4))) else l.addView(context.tarjeta { v.forEach { x -> addView(context.opcion(listOf(R.drawable.ic_juego, R.drawable.ic_video, R.drawable.ic_equipos)[Doctor.adivina(nombre(x))], nombre(x), "${x.ip} · ${x.senal} dBm") { if (!Doctor.corre) pregunta(x) }) } })
    }
    override fun onDetachedFromWindow() { Doctor.cancelar(); super.onDetachedFromWindow() }
}

// ------------------------------------------------------------------ 139. Widgets
@SuppressLint("ViewConstructor", "SetTextI18n")
class WidgetsPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Widgets para tu inicio", casa, 1000) {
    private val fotos = List(3) { android.widget.ImageView(c).apply { adjustViewBounds = true } }
    init {
        parrafo("Ponlos en la pantalla de inicio de tu teléfono y ve cómo vas sin abrir la app.", 4); val t = listOf("Velocidad" to "Lo que baja en vivo, tu señal y Proton", "Botones" to "Adaptador, Proton, anuncios y por dónde va tu internet", "Anillo" to "Chiquito: solo tu velocidad")
        t.forEachIndexed { i, (n, s) -> cuerpo.addView(c.columna { background = placa(Color.PIEZA_ALTA, dp(22).toFloat()); setPadding(dp(16), dp(16), dp(16), dp(14)); gravity = Gravity.CENTER_HORIZONTAL; addView(fotos[i], if (i == 2) medidas(dp(130), dp(130)) else medidas(TODO, dp(if (i == 0) 130 else 78))); addView(c.texto(n, 17f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(12))); addView(c.chica(s), medidas(TODO, JUSTO, arriba = dp(1))); addView(c.boton("Ponerlo en mi inicio", true) { if (!Widgets.poner(c, i)) c.dice("Tu inicio no me deja. Mantén tocada la pantalla de inicio, entra a Widgets y busca WiFi Driver") }, medidas(TODO, dp(48), arriba = dp(12))) }, medidas(TODO, JUSTO, arriba = dp(14))) }
        tarjeta(14) { addView(c.eleccion("Se mueve cada", "Con la pantalla apagada no se mueve ni gasta.", listOf("1 s", "2 s", "5 s"), listOf(1, 2, 5).indexOf(Widgets.paso).coerceAtLeast(0)) { Widgets.paso = listOf(1, 2, 5)[it] }) }; parrafo("Android no deja animar un widget como una pantalla de la app. Por eso la gráfica cambia con un fundido suave.", 14).textSize = 14f
    }
    override fun latido() { val c = context; val e = resources.displayMetrics.density; val w = ((width.takeIf { it > 0 } ?: return) - dp(72)); fotos[0].setImageBitmap(Pinta.velocidad(c, w, dp(130), e)); val l = dp(78); fotos[1].setImageBitmap(android.graphics.Bitmap.createBitmap(l * 4 + dp(8) * 3, l, android.graphics.Bitmap.Config.ARGB_8888).also { b -> val cv = Canvas(b); Widgets.botones().forEachIndexed { i, x -> cv.drawBitmap(Pinta.boton(c, l, x), i * (l + dp(8)).toFloat(), 0f, null) } }); fotos[2].setImageBitmap(Pinta.anillo(c, dp(130), e)); fotos[0].contentDescription = Widgets.dicho() }
}

// ------------------------------------------------------------------ 140. Pregúntale a la app
@SuppressLint("ViewConstructor", "SetTextI18n")
class PreguntaPagina(c: Context, private val casa: Anfitrion, private val abrir: (String) -> Unit) : Pagina(c, "Pregúntale a la app", casa::cerrar) {
    private val chat = c.columna(); private val e = c.campo("¿Por qué se trabó a las 8?"); private var ocupada = false; private val ideas = c.columna()
    init {
        e.imeOptions = EditorInfo.IME_ACTION_SEND; e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; e.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { manda(e.text.toString()); true } else false }
        cuerpo.addView(c.fila { addView(e, medidas(0, JUSTO, 1f, der = dp(8))); addView(c.icono(R.drawable.ic_adelante, Color.VERDE_TINTA, 22).apply { background = placa(Color.VERDE, dp(26).toFloat()); setPadding(dp(15), dp(15), dp(15), dp(15)); contentDescription = "Preguntar"; tocable(Color.VERDE, 26) { manda(e.text.toString()) } }, medidas(dp(52), dp(52))) }, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(chat, medidas(TODO, JUSTO, arriba = dp(6)))
        seccion("Por ejemplo"); cuerpo.addView(ideas, medidas(TODO, JUSTO)); ideas.addView(c.tarjeta { Pregunta.EJEMPLOS.forEach { s -> addView(c.fila { setPadding(dp(16), dp(4), dp(14), dp(4)); minimumHeight = dp(50); addView(c.icono(R.drawable.ic_pregunta, Color.VERDE, 20), medidas(dp(20), dp(20), der = dp(14))); addView(c.texto(s, 16f), medidas(0, JUSTO, 1f)); tocable(0, 14) { manda(s) } }) } })
        parrafo("Contesto con lo que ya medí y está guardado aquí. No es inteligencia artificial y nada sale de tu teléfono, así que si algo no lo entiendo, te lo digo.", 14).textSize = 14f
    }
    private fun manda(s: String) {
        val q = s.trim(); if (q.isEmpty() || ocupada) return; ocupada = true; e.setText(""); context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(e.windowToken, 0); val c = context; val g = c.columna(); chat.addView(g, 0, medidas(TODO, JUSTO, arriba = dp(14))); g.addView(c.columna { gravity = Gravity.END; addView(c.texto(q, 16f, Color.VERDE_TINTA).apply { background = placa(Color.VERDE, dp(18).toFloat()); setPadding(dp(16), dp(10), dp(16), dp(10)); maxWidth = dp(290) }, medidas(JUSTO, JUSTO)) }, medidas(TODO, JUSTO)); val piensa = c.texto("Revisando…", 15f, Color.SUAVE); g.addView(piensa, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(6))); while (chat.childCount > 12) chat.removeViewAt(chat.childCount - 1)
        thread(name = "pregunta") { val r = runCatching { Pregunta.contesta(q) }.getOrElse { Motor.anotar("pregunta: $it"); Pregunta.Respuesta("No pude revisar eso ahora.") }; post { ocupada = false; g.removeView(piensa); g.addView(c.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(if (r.pagina == null) 14 else 4)); addView(c.texto(r.texto, 16f).apply { setLineSpacing(0f, 1.18f); setTextIsSelectable(true); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }); r.filas.forEach { (a, b) -> addView(c.fila { addView(c.texto(a, 14f, Color.SUAVE), medidas(0, JUSTO, .8f, der = dp(10))); addView(c.texto(b, 14f).apply { gravity = Gravity.END; fontFeatureSettings = "tnum" }, medidas(0, JUSTO, 1f)) }, medidas(TODO, JUSTO, arriba = dp(8))) }; r.pagina?.let { p -> addView(c.enlace("Abrir «$p»") { abrir(p) }, medidas(JUSTO, JUSTO, arriba = dp(2), izq = -dp(14))) } }, medidas(TODO, JUSTO, arriba = dp(10))); g.entrar() } }
    }
}
