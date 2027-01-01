package com.lalocf.wifidriver.ui

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import kotlin.concurrent.thread

private fun Context.dice(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
/** El color de cada tipo de servidor, igual en todas las pantallas. */
fun colorTipo(t: Int) = when (t) { Vpn.VIRUS -> PALETA[3]; Vpn.ANUNCIOS -> PALETA[1]; Vpn.RASTREO -> PALETA[5]; Vpn.TODO_JUNTO -> Color.VERDE; else -> Color.SUAVE }
/** Una etiqueta chica con su color. */
fun Context.ficha(s: String, col: Int) = texto(s, 12f, col, true).apply { maxLines = 1; setPadding(dp(9), dp(3), dp(9), dp(3)); background = placa(col and 0xFFFFFF or (0x22 shl 24), dp(10).toFloat()) }
private val DIBUJO = listOf(R.drawable.ic_casa, R.drawable.ic_puerta, R.drawable.ic_ciudad, R.drawable.ic_antena)
val CADA_LUGAR = listOf(10, 30, 60, 360)

/** Los cuatro lugares en fila, con una línea que corre hacia donde estás. */
@SuppressLint("ViewConstructor")
class LugaresView(c: Context, private val tocar: (Int) -> Unit) : View(c) {
    private var donde = -1; private var ve = -1f; private var t = 0f; private var antes = 0L; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val iconos = DIBUJO.map { c.getDrawable(it)!!.mutate() }; private val cortos = listOf("Mi casa", "Conocido", "Pública", "Mis datos")
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = resources.displayMetrics.scaledDensity * 13f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
    fun poner(l: Int) { if (l != donde) { donde = l; if (ve < 0) ve = l.toFloat(); contentDescription = if (l < 0) "No sé dónde estás" else "Estás en: ${Lugares.NOMBRES[l]}"; invalidate() } }
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean { if (e.actionMasked == android.view.MotionEvent.ACTION_UP) { performClick(); tocar((e.x / width * 4).toInt().coerceIn(0, 3)) }; return true }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onDraw(cv: Canvas) {
        val ya = android.os.SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceIn(0f, .05f); antes = ya; val anima = ValueAnimator.areAnimatorsEnabled(); if (anima) t += dt; if (donde >= 0) ve += (donde - ve) * if (anima) .12f else 1f
        val w = width / 4f; val y = height * .42f; val r = minOf(w * .33f, height * .3f); fun x(i: Float): Float { return w * (i + .5f) }; p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = Color.LINEA; cv.drawLine(x(0f), y, x(3f), y, p)
        for (i in 0..3) { val cerca = if (ve < 0) 0f else (1f - kotlin.math.abs(ve - i)).coerceIn(0f, 1f); val s = r * (1f + .14f * cerca)
            if (cerca > .5f) for (k in 0..1) { val f = (t * .4f + k * .5f) % 1f; p.style = Paint.Style.STROKE; p.color = Color.VERDE and 0xFFFFFF or (((1 - f) * 110 * cerca).toInt() shl 24); cv.drawCircle(x(i.toFloat()), y, s * (1f + f * .45f), p) }
            p.style = Paint.Style.FILL; p.color = Color.FONDO; cv.drawCircle(x(i.toFloat()), y, s + dp(3), p); p.color = if (cerca > .5f) Color.VERDE else Color.PIEZA_ALTA; cv.drawCircle(x(i.toFloat()), y, s, p); val z = (s * .5f).toInt(); iconos[i].setBounds((x(i.toFloat()) - z).toInt(), (y - z).toInt(), (x(i.toFloat()) + z).toInt(), (y + z).toInt()); iconos[i].setTint(if (cerca > .5f) Color.VERDE_TINTA else Color.SUAVE); iconos[i].draw(cv)
            letra.color = if (cerca > .5f) Color.TEXTO else Color.SUAVE; cv.drawText(cortos[i], x(i.toFloat()), y + r * 1.25f + dp(24), letra) }
        if (isShown && anima && ve >= 0) postInvalidateOnAnimation()
    }
}

// ------------------------------------------------------------------ Proton por lugar
@SuppressLint("ViewConstructor", "SetTextI18n")
class LugaresPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Proton por lugar", casa, 1000) {
    private val v = LugaresView(c) { casa.abrir(PlanPagina(c, casa, it)) }; private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }; private val marca = c.columna(); private val planes = c.columna(); private var visto = ""
    init {
        fijar(v, 170); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4)))
        tarjeta(16) { addView(c.interruptor("Cambiar solo según el lugar", "En cada red pone el servidor que le toca. Mientras esté prendido, él decide.", Lugares.encendido) { Lugares.encendido = it; if (it && Vpn.lista.isEmpty()) c.dice("Falta agregar tus servidores de Proton"); vibrarSuave(c); latido() }) }; cuerpo.addView(marca, medidas(TODO, JUSTO))
        seccion("Qué se pone en cada lugar"); cuerpo.addView(planes, medidas(TODO, JUSTO))
        seccion("Cómo sé dónde estás"); tarjeta {
            addView(c.interruptor("Usar la ubicación del teléfono", "Ayuda con las redes nuevas: si tu casa queda lejos, la trato con cuidado. No sale de tu teléfono.", Lugares.ubicacion && Lugares.conPermiso()) { si -> if (!si) Lugares.ubicacion = false else casa.permisos(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION) { Lugares.ubicacion = Lugares.conPermiso(); if (!Lugares.conPermiso()) c.dice("Sin ese permiso me guío solo por la red"); visto = ""; latido() } })
            addView(c.opcion(R.drawable.ic_llave, "Mis servidores", "Agregar, medir y decir de qué tipo es cada uno") { casa.abrir(VpnPagina(c, casa)) })
        }
        parrafo("Primero me guío por la red en la que estás y por lo que tú hayas marcado. Una red nueva sin contraseña la trato como pública; una con contraseña, como casa de un conocido, hasta que me digas qué es.", 14).textSize = 14f
    }
    override fun latido() {
        val l = Lugares.lugar; val on = Lugares.encendido; val red = Donde.clave; v.poner(if (on) l else Lugares.puestoA(red) ?: -1); titulo.di(if (!on) "Apagado" else if (l < 0) "Esperando una red" else Lugares.NOMBRES[l]); sub.di(if (!on) "Un servidor para tu casa y otro para la calle, sin tocar nada." else if (l < 0) "Conéctate a una red." else "${Donde.nombre(red)}. ${Lugares.razon}")
        val k = "$on $red ${Lugares.puestoA(red)} $l ${Vpn.lista.size} " + (0..3).joinToString { "${Lugares.planDe(it)}" }; if (k == visto) return
        visto = k; marca.vaciar(); if (red.isNotEmpty() && red != Donde.DATOS) marca.addView(context.tarjeta { addView(context.eleccion("¿Qué es ${Donde.nombre(red)}?", if (Lugares.puestoA(red) == null) "Todavía no me dices." else "", listOf("Mi casa", "Conocido", "Pública"), Lugares.puestoA(red) ?: -1) { Lugares.esDe(red, it); vibrarSuave(context); visto = ""; latido() }) }, medidas(TODO, JUSTO, arriba = dp(12)))
        planes.vaciar(); planes.addView(context.tarjeta { (0..3).forEach { i -> val p = Lugares.planDe(i); val r = Lugares.redes(i).size; val o = context.opcion(DIBUJO[i], Lugares.NOMBRES[i], Lugares.enPalabras(p) + if (r > 0) "\n" + (if (r == 1) "1 red marcada" else "$r redes marcadas") else "") { casa.abrir(PlanPagina(context, casa, i)) }; if (on && l == i) o.findViewWithTag<TextView>("nota").setTextColor(Color.VERDE); addView(o) } })
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class PlanPagina(c: Context, private val casa: Anfitrion, private val l: Int) : Pagina(c, Lugares.NOMBRES[l], casa::cerrar) {
    private val caja = c.columna(); init { cuerpo.addView(caja, medidas(TODO, JUSTO)) }
    override fun alMostrar() = arma()
    private fun pon(p: Lugares.Plan) { Lugares.poner(l, p); vibrarSuave(context); arma() }
    private fun arma() {
        val c = context; val p = Lugares.planDe(l); caja.vaciar(); fun sec(s: String) = caja.addView(c.texto(s, 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(22), abajo = dp(10), izq = dp(4)))
        caja.addView(c.texto(Lugares.enPalabras(p), 18f, Color.VERDE, true).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6), izq = dp(4)))
        fun marca(t: String, n: String, si: Boolean, col: Int = Color.TEXTO, f: () -> Unit) = c.fila { setPadding(dp(18), dp(10), dp(18), dp(10)); minimumHeight = dp(58); addView(c.columna { addView(c.texto(t, 16f, if (si) Color.VERDE else col, si)); if (n.isNotEmpty()) addView(c.texto(n, 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); if (si) addView(c.icono(R.drawable.ic_listo, Color.VERDE, 22)); isSelected = si; tocable(0, 14) { f() } }
        sec("Aquí, Proton"); val notas = listOf("Se queda como tú la tengas", "Se apaga al llegar", "Escoges cuál", "Los mide al llegar y se queda con el mejor", "Cambia de IP cada cierto tiempo"); caja.addView(c.tarjeta { listOf(Lugares.RAPIDO, Lugares.TURNAR, Lugares.ESTE, Lugares.SIN, Lugares.IGUAL).forEach { m -> addView(marca(Lugares.MODOS[m], notas[m], p.modo == m) { pon(p.copy(modo = m, servidor = if (m == Lugares.ESTE && p.servidor == 0L) Vpn.lista.firstOrNull()?.id ?: 0 else p.servidor)) }) } })
        if (p.modo == Lugares.ESTE) { sec("Cuál"); if (Vpn.lista.isEmpty()) caja.addView(c.boton("Agregar un servidor") { casa.abrir(VpnPagina(c, casa)) }, medidas(TODO, dp(50))) else caja.addView(c.tarjeta { Vpn.lista.forEach { s -> addView(marca(s.nombre, Vpn.TIPOS[s.tipo], s.id == p.servidor) { pon(p.copy(servidor = s.id)) }) } }) }
        if (p.modo == Lugares.RAPIDO || p.modo == Lugares.TURNAR) { sec("De cuáles"); caja.addView(c.tarjeta { (listOf(-1) + Vpn.TIPOS.indices).forEach { t -> val n = if (t < 0) Vpn.lista.size else Vpn.lista.count { it.tipo == t }; addView(marca(if (t < 0) "De todos" else Vpn.TIPOS[t], if (n == 0) "No tienes ninguno" else if (n == 1) "1 servidor" else "$n servidores", p.tipo == t) { pon(p.copy(tipo = t)) }) } }); if (Lugares.faltaTipo(p)) caja.addView(c.texto("No tienes servidores «${Vpn.TIPOS[p.tipo]}». Mientras, uso cualquiera de los tuyos.", 14f, Color.AMBAR).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4))) }
        if (p.modo == Lugares.TURNAR) caja.addView(c.tarjeta { addView(c.eleccion("Cada cuánto", "Espera a que no estés jugando ni descargando.", listOf("10 min", "30 min", "1 h", "6 h"), CADA_LUGAR.indexOf(p.cada).coerceAtLeast(0)) { pon(p.copy(cada = CADA_LUGAR[it])) }) }, medidas(TODO, JUSTO, arriba = dp(10)))
        sec("Lo que quita la app"); val tres = listOf("Como esté", "Sí", "No"); caja.addView(c.tarjeta { addView(c.eleccion("Bloquear anuncios", "Lo hace WiFi Driver, tengas o no un servidor que los quite.", tres, p.anuncios) { pon(p.copy(anuncios = it)) }); addView(c.eleccion("Bloquear rastreo", "Sitios que solo miden lo que haces.", tres, p.rastreo) { pon(p.copy(rastreo = it)) }) })
        sec("Más cuidado"); caja.addView(c.tarjeta { if (p.modo > Lugares.SIN) addView(c.interruptor("Nada sale sin ella", "Si Proton se cae te quedas sin internet hasta que regrese. Apagado, sigues con internet y te aviso.", p.estricta) { pon(p.copy(estricta = it)) }); if (l != Lugares.DATOS && l != Lugares.CASA) addView(c.interruptor("Entrar con otra MAC", "Esa red no sabrá que es el mismo adaptador de siempre. Solo con redes donde no hayas escogido otra cosa.", p.mac) { pon(p.copy(mac = it)) }) })
        if (l != Lugares.DATOS) { val r = Lugares.redes(l); sec("Redes que son de aquí"); if (r.isEmpty()) caja.addView(c.nota("Ninguna todavía. Márcala desde la página anterior cuando estés conectado a ella."), medidas(TODO, JUSTO, izq = dp(4))) else caja.addView(c.tarjeta { r.forEach { k -> addView(c.fila { setPadding(dp(18), dp(4), dp(6), dp(4)); addView(c.texto(Donde.nombre(k), 16f), medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_cruz, Color.SUAVE, 18).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); contentDescription = "Quitar ${Donde.nombre(k)}"; tocable(0, 22) { Lugares.olvidar(k); arma() } }, medidas(dp(46), dp(46))) }) } }) }
    }
}

// ------------------------------------------------------------------ 118. Cada app en su país
@SuppressLint("ViewConstructor", "SetTextI18n")
class VpnAppsPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Cada app en su país", casa, 1500) {
    private val l = c.columna(); private val aviso = c.texto("", 14f, Color.AMBAR).apply { setLineSpacing(0f, 1.15f); visibility = GONE }; private var visto = "?"
    init {
        parrafo("Unas apps por un servidor y otras por otro, al mismo tiempo. Tu banco puede ir sin VPN y una app de videos por otro país.", 4); tarjeta(14) { addView(c.interruptor("Usar esta lista", "Las apps que no pongas aquí siguen como siempre.", VpnApps.encendido) { VpnApps.encendido = it; vibrarSuave(c); visto = "?"; latido() }) }
        cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(aviso, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))); cuerpo.addView(c.boton("Agregar una app", true) { casa.abrir(EligeUna(c, casa, "¿Cuál app?", "") { i, v -> casa.cerrar(); por(i.packageName, v.nombre) }) }, medidas(TODO, dp(54), arriba = dp(14)))
        parrafo("Caben tres servidores distintos además del principal. Si el servidor de una app no contesta, esa app espera: así no sale por otro lado sin que te enteres. Proton también cuenta cuántas conexiones tienes abiertas en tu plan.", 14).textSize = 14f
    }
    private fun por(p: String, n: String) = Hoja(context, "¿Por dónde va $n?") { h -> val c = context; setPadding(dp(8), dp(22), dp(8), dp(14)); (getChildAt(0) as? TextView)?.setPadding(dp(16), 0, dp(16), dp(6)); fun x(i: Int, t: String, s: String, id: Long?) = addView(c.opcion(i, t, s) { h.dismiss(); VpnApps.poner(p, id); if (!VpnApps.encendido) VpnApps.encendido = true; vibrarSuave(c); visto = "?"; latido() })
        x(R.drawable.ic_cruz, "Sin VPN", "Sale directo por tu internet", VpnApps.SIN); Vpn.lista.forEach { s -> x(R.drawable.ic_mundo, s.nombre, Vpn.TIPOS[s.tipo] + if (s.ms > 0) " · ${s.ms} ms" else "", s.id) }; if (Vpn.lista.isEmpty()) x(R.drawable.ic_recarga, "Como las demás", "Aún no tienes servidores guardados", null) else x(R.drawable.ic_recarga, "Como las demás", "Quitarla de esta lista", null) }
    override fun latido() {
        val m = VpnApps.mapa; val e = m.values.distinct().filter { it != VpnApps.SIN }.associateWith { id -> if (VpnApps.encendido && (VpnApps.usa(id) || Vpn.puesta && id == Vpn.escogido)) Vpn.estado(VpnApps.tunelDe(id)).fase else 0 }; val k = "$m $e ${VpnApps.encendido}"; if (k == visto) return
        visto = k; l.vaciar(); l.alpha = if (VpnApps.encendido) 1f else .55f; val s = VpnApps.sobran(); aviso.visibility = if (s.isNotEmpty() && VpnApps.encendido) VISIBLE else GONE; aviso.text = "No cupo ${s.joinToString(" ni ") { id -> Vpn.lista.firstOrNull { it.id == id }?.nombre ?: "uno" }}: solo caben tres a la vez. Esas apps van como las demás."
        if (m.isEmpty()) { l.addView(context.nota("Todavía no pones ninguna."), medidas(TODO, JUSTO, izq = dp(4))); return }
        thread { val pm = context.packageManager; val v = m.keys.mapNotNull { p -> runCatching { pm.getApplicationInfo(p, 0) }.getOrNull()?.let { p to Apps.vista(context, it) } }.sortedBy { it.second.nombre.lowercase() }; post { if (k != visto) return@post; l.vaciar(); l.addView(context.tarjeta { v.forEach { (p, a) -> val id = m[p]!!; val f = e[id] ?: 0; addView(context.fila { setPadding(dp(16), dp(10), dp(14), dp(10)); minimumHeight = dp(62); addView(iconoApp(context, a.icono), medidas(dp(34), dp(34), der = dp(14))); addView(context.columna { addView(context.texto(a.nombre, 16f).apply { maxLines = 1 }); addView(context.texto(if (id == VpnApps.SIN) "Sin VPN" else (Vpn.lista.firstOrNull { it.id == id }?.nombre ?: "Ya no existe") + (if (f == 2) " · conectado" else if (f == 1) " · conectando" else ""), 13f, if (f == 2) Color.BIEN else if (f == 1) Color.AMBAR else Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(context.icono(R.drawable.ic_sigue, Color.SUAVE, 20)); tocable(0, 14) { por(p, a.nombre) } }) } }) } }
    }
}

// ------------------------------------------------------------------ Que los dos cooperen
/** Dos tanques, uno por internet: lo lleno es lo que pasa, y la raya, lo que aguanta. */
@SuppressLint("ViewConstructor")
class TanquesView(c: Context) : View(c) {
    private val va = FloatArray(2); private val ve = FloatArray(2); private val cabe = FloatArray(2); private val lleno = BooleanArray(2); private val nombre = arrayOf("Adaptador", "Wi-Fi"); private var t = 0f; private var antes = 0L; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF(); private val camino = android.graphics.Path(); private val corte = android.graphics.Path()
    private val n = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL); fontFeatureSettings = "tnum" }
    /** En kbps. */
    fun poner(a: Float, ca: Float, la: Boolean, b: Float, cb: Float, lb: Boolean, otro: String) { va[0] = a; va[1] = b; cabe[0] = ca; cabe[1] = cb; lleno[0] = la; lleno[1] = lb; nombre[1] = otro; contentDescription = "Adaptador ${mbps(a / 1000)} de ${mbps(ca / 1000)} Mbps, $otro ${mbps(b / 1000)} de ${mbps(cb / 1000)}"; invalidate() }
    override fun onDraw(cv: Canvas) {
        val ya = android.os.SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceIn(0f, .05f); antes = ya; val anima = ValueAnimator.areAnimatorsEnabled(); if (anima) t += dt; val w = (width - dp(14)) / 2f; var mueve = false
        for (i in 0..1) { ve[i] += (va[i] - ve[i]) * if (anima) .08f else 1f; if (kotlin.math.abs(va[i] - ve[i]) > 20) mueve = true; val x = i * (w + dp(14)); r.set(x, 0f, x + w, height.toFloat()); val rd = dp(18).toFloat(); val techo = maxOf(cabe[i], va[i], 1000f); val f = (ve[i] / techo).coerceIn(0f, 1f); val col = if (i == 0) Color.VERDE else PALETA[0]
            p.style = Paint.Style.FILL; p.color = Color.PIEZA; cv.drawRoundRect(r, rd, rd, p); cv.save(); corte.reset(); corte.addRoundRect(r, rd, rd, android.graphics.Path.Direction.CW); cv.clipPath(corte); val y = height - f * height * .92f; val ola = if (f > .01f) dp(4) * minOf(1f, f * 4) else 0f
            for (k in 0..1) { camino.reset(); camino.moveTo(x, height.toFloat()); var q = 0f; while (q <= w) { camino.lineTo(x + q, y + ola * kotlin.math.sin(q / w * 7f + t * (2.2f + k) + k * 2 + i)); q += dp(6) }; camino.lineTo(x + w, height.toFloat()); camino.close(); p.color = (if (lleno[i]) Color.AMBAR else col) and 0xFFFFFF or ((if (k == 0) 0x40 else 0x55) shl 24); cv.drawPath(camino, p) }; cv.restore()
            n.color = Color.SUAVE; n.textSize = resources.displayMetrics.scaledDensity * 13f; cv.drawText(nombre[i], x + w / 2, dp(26).toFloat(), n); cv.drawText(if (cabe[i] > 300) "de ${mbps(cabe[i] / 1000)} Mbps" else "Mbps", x + w / 2, height * .5f + dp(34), n); n.color = Color.TEXTO; n.textSize = resources.displayMetrics.scaledDensity * 30f; cv.drawText(mbps(va[i] / 1000), x + w / 2, height * .5f + dp(12), n) }
        if (isShown && anima && (mueve || va[0] + va[1] > 80)) postInvalidateOnAnimation()
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class CooperaParte(c: Context, private val casa: Anfitrion) : LinearLayout(c) {
    private val v = TanquesView(c); private val dice = c.texto("", 15f, Color.TEXTO).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }; private val linea = c.texto("", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f); gravity = Gravity.CENTER }; private val b: TextView; private val r = c.columna(); private val mas = c.columna { visibility = GONE }; private val abre: TextView
    init {
        orientation = VERTICAL; addView(v, medidas(TODO, dp(132))); addView(dice, medidas(TODO, JUSTO, arriba = dp(12))); addView(linea, medidas(TODO, JUSTO, arriba = dp(4))); b = c.boton("¿Aguantan los dos a la vez?") { mide() }; addView(b, medidas(TODO, dp(50), arriba = dp(12))); addView(r, medidas(TODO, JUSTO))
        abre = c.enlace("Cómo cooperan") { val si = mas.visibility != VISIBLE; mas.visibility = if (si) VISIBLE else GONE; abre().text = if (si) "Esconder" else "Cómo cooperan"; if (si) mas.entrar() }; addView(abre, medidas(TODO, JUSTO)); addView(mas, medidas(TODO, JUSTO))
        mas.addView(c.tarjeta { addView(c.interruptor("Que cooperen", "Siento cuándo se llena cada lado, y lo nuevo se va por el que tenga lugar.", Cooperar.encendido) { Cooperar.encendido = it; latido() }); addView(c.interruptor("Cuidar los videos", "Si una descarga está llenando la línea, la freno un poco para que el video no se pare.", Cooperar.cuida) { Cooperar.cuida = it }); addView(c.interruptor("Recordar cuánto da cada uno", "Así la próxima vez ya empieza bien repartido en esa red.", Cooperar.aprende) { Cooperar.aprende = it }); addView(c.eleccion("Qué prefieres", "Entre más parejo, menos espera; entre más velocidad, más se llena.", listOf("Velocidad", "Mitad y mitad", "Sin lag"), Cooperar.firme) { Cooperar.firme = it }) })
    }
    private fun abre() = abre
    private fun mide() {
        if (Tope.corriendo) { Tope.cancelar(); return }
        val ok = Tope.empezar(listOf(Suma.ADAPTADOR, Suma.TELEFONO, Suma.LOS_DOS), 8) { x, mal -> if (isAttachedToWindow) { r.vaciar(); val a = x.firstOrNull { it.camino == Suma.ADAPTADOR }; val t = x.firstOrNull { it.camino == Suma.TELEFONO }; val d = x.firstOrNull { it.camino == Suma.LOS_DOS }; if (a == null || t == null || d == null) { if (mal.isNotEmpty()) r.addView(context.nota(mal), medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))) } else muestra(a, t, d) } }
        if (!ok) context.dice("Primero conecta los dos")
    }
    private fun muestra(a: Tope.Vuelta, t: Tope.Vuelta, d: Tope.Vuelta) {
        val c = context; val w = if (Suma.conDatos) "tus datos" else "el Wi-Fi"; val si = Cooperar.sostienen(a.prom, t.prom, d.deAdaptador, d.deTelefono); val misma = Suma.mismaSalida == true; val otro = "Con tus datos móviles o el módem portátil sí se juntan completos."
        Motor.anotar("cooperan: solos %.1f y %.1f, juntos %.1f y %.1f, %s".format(a.prom, t.prom, d.deAdaptador, d.deTelefono, if (si) "sí" else "no"))
        val (s, n) = when {
            si && misma -> "Sí, los dos a la vez" to "Los dos salen por la misma línea, pero hoy alcanzó para que cada uno marcara casi lo mismo que solo."
            si -> "Sí, los dos a la vez" to "Cada uno marca casi lo mismo que cuando está solo. Son dos internet de verdad."
            misma && d.prom > maxOf(a.prom, t.prom) * 1.25f -> "Un poco: es la misma línea" to "Se gana algo al juntarlos, pero los dos salen por el mismo internet y se lo reparten, así que no marcan lo suyo completo. $otro"
            misma -> "No: es la misma línea" to "Los dos salen por el mismo internet y se lo reparten. Ningún ajuste de la app lo puede hacer crecer. $otro"
            else -> "A medias" to "Son dos internet, pero al juntarlos alguno no llega a lo suyo. Puede frenar el aire: pon los dos en canales separados, o uno en 5 GHz."
        }
        r.addView(c.columna { background = placa(Color.PIEZA, dp(20).toFloat(), if (si) Color.VERDE else Color.LINEA, dp(1)); setPadding(dp(18), dp(16), dp(18), dp(14)); addView(c.texto(s, 19f, if (si) Color.BIEN else Color.TEXTO, true)); addView(c.nota(n), medidas(TODO, JUSTO, arriba = dp(4))); listOf(Triple("Adaptador", a.prom, d.deAdaptador), Triple(w.replaceFirstChar(Char::uppercase), t.prom, d.deTelefono)).forEach { (k, solo, junto) -> addView(c.fila { addView(c.texto(k, 15f, Color.SUAVE), medidas(0, JUSTO, 1f)); addView(c.texto("${mbps(solo)} solo, ${mbps(junto)} juntos", 15f).apply { fontFeatureSettings = "tnum" }) }, medidas(TODO, JUSTO, arriba = dp(10))) } }, medidas(TODO, JUSTO, arriba = dp(12))); r.entrar(); vibrarSuave(c); if (Cooperar.aprende) Suma.medido(a.prom, t.prom)
    }
    fun latido() {
        val a = Cooperar.adaptador; val t = Cooperar.telefono; val (pa, pt) = Suma.pesos(); v.poner(Motor.estado.bajadaPs * .008f, if (a.cabe > 300) a.cabe else pa.toFloat(), a.lleno && Cooperar.corre, Suma.porSegundo * .008f, if (t.cabe > 300) t.cabe else pt.toFloat(), t.lleno && Cooperar.corre, if (Suma.conDatos) "Mis datos" else "Wi-Fi")
        dice.di(Cooperar.dice()); linea.di(when (Suma.mismaSalida) { true -> "Los dos salen por la misma línea: se la reparten."; false -> "Son dos internet distintos: cada uno puede dar lo suyo completo."; null -> "" }); linea.visibility = if (Suma.mismaSalida == null) GONE else VISIBLE; b.di(if (Tope.corriendo) "Cancelar" else "¿Aguantan los dos a la vez?")
    }
}
