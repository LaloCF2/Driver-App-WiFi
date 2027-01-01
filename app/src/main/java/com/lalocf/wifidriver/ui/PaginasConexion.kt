package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Sondas
import com.lalocf.wifidriver.red.Web
import kotlin.concurrent.thread

private fun Context.nuevoCampo(pista: String, valor: String = "", numeros: Boolean = false) = campo(pista, valor).apply { textSize = 16f; if (numeros) inputType = InputType.TYPE_CLASS_PHONE }
/** Título chico arriba del campo. */
private fun LinearLayout.conNombre(t: String, v: View, arriba: Int = 12) { addView(context.texto(t, 13f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(arriba), izq = dp(4), abajo = dp(5))); addView(v, medidas(TODO, JUSTO)) }

/** Cómo entra el adaptador a una red: IP, MAC, nombre y cada cuánto cambia. Se guarda para esa red. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class PresentaParte(c: Context, private val red: () -> String, inicial: Presenta.Red) : LinearLayout(c) {
    private val ip = c.nuevoCampo("10.0.0.104", inicial.ip, true); private val puerta = c.nuevoCampo("10.0.0.1", inicial.puerta, true); private val pre = c.nuevoCampo("24", "${inicial.prefijo}", true); private val d1 = c.nuevoCampo("El del router", inicial.dns1, true); private val d2 = c.nuevoCampo("Opcional", inicial.dns2, true)
    private val mac = c.nuevoCampo("02:1A:3B:4C:5D:6E", inicial.macMia); private val nombre = c.nuevoCampo("Vacío: sin nombre", inicial.nombre); private var fija = inicial.fija; private var modo = inicial.mac; private var cada = CADAS.indexOf(inicial.cada).coerceAtLeast(0)
    private val cajaFija: LinearLayout; private val cajaCada: View; private val cajaMac: LinearLayout; private val dice = c.texto("", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }
    init {
        orientation = VERTICAL
        fun titulo(t: String) = addView(c.texto(t, 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(26), abajo = dp(10), izq = dp(4)))
        titulo("Dirección IP"); cajaFija = c.columna { conNombre("IP del adaptador", ip, 0); addView(c.fila { addView(c.columna { conNombre("Puerta de enlace", puerta) }, medidas(0, JUSTO, 1.7f, der = dp(8))); addView(c.columna { conNombre("Máscara", pre) }, medidas(0, JUSTO, 1f)) }); addView(c.fila { addView(c.columna { conNombre("DNS 1", d1) }, medidas(0, JUSTO, 1f, der = dp(8))); addView(c.columna { conNombre("DNS 2", d2) }, medidas(0, JUSTO, 1f)) })
            addView(c.fila { addView(c.enlace("Buscar una libre") { libre() }); addView(c.enlace("Copiar las de ahora") { val e = Motor.estado.ip; if (e == null) Toast.makeText(c, "Primero conéctate a la red", Toast.LENGTH_SHORT).show() else { ip.setText(Ip.texto(e.direccion)); puerta.setText(Ip.texto(e.puerta)); pre.setText("${e.prefijo}"); d1.setText(if (e.dns1 != 0) Ip.texto(e.dns1) else ""); d2.setText(if (e.dns2 != 0) Ip.texto(e.dns2) else "") } }) }, medidas(TODO, dp(48), arriba = dp(6))) }
        cajaCada = c.eleccion("Pedir otra cada", "Se presenta como si fuera otro aparato y el router le da otra IP. Corta dos segundos, y espera a que no estés usando internet.", listOf("Nunca", "30 min", "2 h", "8 h", "1 día"), cada) { cada = it }
        addView(c.tarjeta { addView(c.eleccion("Quién la pone", "Automática es DHCP: la escoge el router. Fija: siempre la que tú digas.", listOf("Automática", "Fija"), if (fija) 1 else 0) { fija = it == 1; acomoda() }); addView(cajaCada) }); addView(cajaFija, medidas(TODO, JUSTO, arriba = dp(12)))
        titulo("Dirección MAC"); cajaMac = c.columna { conNombre("MAC", mac, 0); addView(c.texto("La de tu teléfono está en Ajustes › Acerca del teléfono › Estado. Android no deja que una app la lea. No uses la misma en los dos a la vez en la misma red: se tumban uno al otro.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4))) }
        addView(c.tarjeta { addView(c.eleccion("Con cuál entra", "", listOf("La suya", "Al azar", "Cambia", "Escribirla"), modo) { modo = it; acomoda() }); addView(dice.apply { setPadding(dp(18), 0, dp(18), dp(14)) }) }); addView(cajaMac, medidas(TODO, JUSTO, arriba = dp(12)))
        titulo("Nombre"); addView(nombre, medidas(TODO, JUSTO)); addView(c.texto("Así aparece en la lista de equipos del router.", 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4))); acomoda()
    }
    private fun acomoda() {
        cajaFija.visibility = if (fija) VISIBLE else GONE; cajaCada.visibility = if (fija) GONE else VISIBLE; cajaMac.visibility = if (modo == Presenta.ESCRITA) VISIBLE else GONE
        dice.text = when (modo) { Presenta.PROPIA -> "Una inventada solo para esta red. El router siempre te reconoce, pero nadie la liga con tus otras redes."; Presenta.NUEVA -> "Una distinta cada vez que entras. El router te ve como un equipo nuevo, así que puede avisar de un desconocido."; Presenta.ESCRITA -> "La que escribas abajo."; else -> "La que trae el adaptador de fábrica." }
    }
    /** Prueba desde la 240 para abajo, donde los routers casi nunca reparten, hasta hallar una que nadie conteste. */
    private fun libre() {
        val e = Motor.estado.ip; if (Motor.estado.fase != Fase.EN_LINEA || e == null || Motor.estado.red != red()) { Toast.makeText(context, "Primero conéctate a esta red", Toast.LENGTH_SHORT).show(); return }
        val base = Ip.texto(e.direccion).substringBeforeLast('.'); val g = Ip.texto(e.puerta); ip.setText("Buscando…"); thread { val v = (240 downTo 200).map { "$base.$it" }.filter { it != g }.firstOrNull { x -> runCatching { !java.net.InetAddress.getByName(x).isReachable(500) }.getOrDefault(false) }; post { if (ip.text.toString() != "Buscando…") return@post; if (v == null) { ip.setText(""); Toast.makeText(context, "No encontré una libre. Escríbela tú", Toast.LENGTH_SHORT).show() } else { ip.setText(v); puerta.setText(g); pre.setText("${e.prefijo}"); if (d1.text.isEmpty() && e.dns1 != 0) d1.setText(Ip.texto(e.dns1)) } } }
    }
    fun leer() = Presenta.Red(modo, mac.text.toString().trim(), nombre.text.toString().trim(), fija, ip.text.toString().trim(), pre.text.toString().trim().toIntOrNull() ?: 0, puerta.text.toString().trim(), d1.text.toString().trim(), d2.text.toString().trim(), if (fija) 0 else CADAS[cada])
    /** Guarda si todo está bien. Falso: ya se dijo qué falta. */
    fun guardar(): Boolean { val r = leer(); val f = r.falla(); if (f != null) { Toast.makeText(context, f, Toast.LENGTH_LONG).show(); return false }; Presenta.poner(red(), r); return true }
    companion object { val CADAS = listOf(0, 30, 120, 480, 1440) }
}

/** Una red a mano: la que no se anuncia, o la que todavía no está cerca. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class NuevaRedPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Añadir red", casa::cerrar) {
    private val nombre = c.nuevoCampo("Como está escrito, con mayúsculas y espacios"); private val clave = CampoClave(c, "Mínimo 8 caracteres"); private var abierta = false; private val cajaClave = c.columna { conNombre("Contraseña", clave) }; private val mas = PresentaParte(c, { nombre.text.toString() }, Presenta.Red()); private var abiertas = false
    init {
        parrafo("Para una red oculta, o una que todavía no tienes cerca. Al conectarse, el adaptador la busca por su nombre.", 4); cuerpo.addView(c.columna { conNombre("Nombre de la red", nombre) }); cuerpo.addView(cajaClave)
        tarjeta(16) { addView(c.interruptor("No lleva contraseña", "", false) { abierta = it; cajaClave.visibility = if (it) GONE else VISIBLE }) }
        lateinit var v: TextView; v = c.enlace("IP, MAC y nombre") { abiertas = !abiertas; mas.visibility = if (abiertas) VISIBLE else GONE; if (abiertas) mas.entrar(); v.text = if (abiertas) "Esconder las opciones" else "IP, MAC y nombre" }; cuerpo.addView(v, medidas(JUSTO, dp(48), arriba = dp(8))); mas.visibility = GONE; cuerpo.addView(mas, medidas(TODO, JUSTO))
        cuerpo.addView(c.boton("Conectar", true) { listo(true) }, medidas(TODO, dp(54), arriba = dp(18))); cuerpo.addView(c.boton("Solo guardarla") { listo(false) }, medidas(TODO, dp(50), arriba = dp(10)))
        parrafo("Una red oculta no es más segura: tu teléfono y el adaptador tienen que ir preguntando por ella.", 14).textSize = 14f
    }
    private fun listo(entrar: Boolean) {
        val n = nombre.text.toString(); val b = n.toByteArray(); val k = if (abierta) "" else clave.texto; val c = context; fun di(s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()
        if (b.isEmpty() || b.size > 32) { di("El nombre lleva de 1 a 32 letras."); return }; if (!abierta && k.toByteArray().size !in 8..64) { di("La contraseña lleva entre 8 y 63 caracteres."); return }; if (!mas.guardar()) return
        Mem.pon("ocultas", Mem.lista("ocultas") + n)
        if (!abierta) Guardado(c).poner(b.joinToString("") { "%02x".format(it) }, k)
        if (!entrar) { di("Guardada"); casa.cerrar(); return }; if (!Motor.encendido) { di("Quedó guardada. Conecta el adaptador para entrar."); casa.cerrar(); return }
        casa.pedirVpn { si -> if (si) conCandado(c) { casa.cerrar(); Motor.conectar(b, k) } else di("Sin el permiso de VPN las apps no pueden usar el adaptador") }
    }
}

/** Todo lo de una red. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class AjustesRedPagina(c: Context, private val casa: Anfitrion, private val red: String) : Pagina(c, red, casa::cerrar) {
    private val parte = PresentaParte(c, { red }, Presenta.de(red)); private val clave = red.toByteArray().joinToString("") { "%02x".format(it) }; private val g = Guardado(c); private val aqui get() = Motor.estado.fase == Fase.EN_LINEA && Motor.estado.red == red; private val r = c.columna()
    init {
        cuerpo.addView(r, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(parte, medidas(TODO, JUSTO)); cuerpo.addView(c.boton("Guardar", true) { if (parte.guardar()) { vibrarSuave(c); if (aqui) conCandado(c) { Presenta.aplicarYa(); Toast.makeText(c, "Entrando otra vez con lo nuevo", Toast.LENGTH_SHORT).show(); casa.cerrar() } else { Toast.makeText(c, "Guardado. Se usa la próxima vez que entres", Toast.LENGTH_SHORT).show(); casa.cerrar() } } }, medidas(TODO, dp(54), arriba = dp(22)))
        parrafo("Cambiar la IP o la MAC te protege dentro de esa red: dificulta que otro te siga o te ataque ahí. Afuera, los sitios ven la dirección de tu módem; esa solo la cambia una VPN como Proton.", 12).textSize = 14f
        seccion("Esta red"); tarjeta {
            if (g.sacar(clave) != null) addView(c.opcion(R.drawable.ic_qr, "Compartirla con un QR", "Para que otro entre sin que le dictes la clave") { casa.abrir(QrPagina(c, casa, clave)) })
            addView(c.opcion(R.drawable.ic_senal, "Perfil de esta red", "Qué se acomoda solo al entrar") { casa.abrir(PerfilRedPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_antes, "Dejar todo como de fábrica", "IP automática y su propia MAC") { Presenta.olvidar(red); if (aqui) Presenta.aplicarYa(); casa.cerrar() })
            if (g.sacar(clave) != null) addView(c.opcion(R.drawable.ic_cruz, "Olvidar esta red", "Borra su contraseña") { Hoja(c, "¿Olvidar $red?") { h -> addView(c.nota("Para volver a entrar vas a necesitar la contraseña."), medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Olvidarla", true) { h.dismiss(); g.olvidar(clave); Presenta.olvidar(red); Mem.pon("ocultas", Mem.lista("ocultas") - red); casa.cerrar() }, medidas(TODO, dp(50), arriba = dp(16))); addView(c.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) } })
        }
    }
    override fun alMostrar() { r.vaciar(); if (!aqui) return; val e = Motor.estado; val i = Motor.informacion(); val c = context; val f = Presenta.falta()
        r.addView(c.tarjeta { addView(c.renglon("IP de ahora", e.ip?.let { Ip.texto(it.direccion) } ?: "—")); addView(c.renglon("Puerta de enlace", e.ip?.let { Ip.texto(it.puerta) } ?: "—")); addView(c.renglon("MAC de ahora", i["mac"]?.uppercase() ?: "—")); if (f >= 0) addView(c.renglon("Siguiente cambio", if (f == 0L) "En cuanto te desocupes" else "En ${tiempo(f)}")); if (i["ip_repetida"] == "1") addView(c.texto("Otro aparato ya usa esta IP: escoge otra.", 14f, Color.AMBAR).apply { setPadding(dp(18), dp(4), dp(18), dp(10)) })
            addView(c.fila { setPadding(dp(12), dp(6), dp(12), dp(8)); addView(c.boton("Otra IP") { conCandado(c) { Presenta.otraIp(); Toast.makeText(c, "Pidiendo otra. Tarda unos segundos", Toast.LENGTH_SHORT).show(); casa.cerrar() } }, medidas(0, dp(46), 1f, der = dp(8))); addView(c.boton("Otra MAC") { conCandado(c) { Presenta.otraMac(); Toast.makeText(c, "Entrando con otra MAC", Toast.LENGTH_SHORT).show(); casa.cerrar() } }, medidas(0, dp(46), 1f)) }) }) }
}

// ------------------------------------------------------------------ Proton y otras VPN
/** Un escudo que se dibuja solo, con los datos entrando por un lado y saliendo cifrados por el otro. */
@SuppressLint("ViewConstructor")
class EscudoView(c: Context) : View(c) {
    private var fase = 0; private var lleno = 0f; private var t = 0f; private var antes = 0L; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = Path()
    fun poner(f: Int) { if (f != fase) { fase = f; invalidate() } }
    override fun onDraw(cv: Canvas) {
        val ya = android.os.SystemClock.uptimeMillis(); val dt = if (antes == 0L) .016f else ((ya - antes) / 1000f).coerceIn(0f, .06f); antes = ya; t += dt; val anima = android.animation.ValueAnimator.areAnimatorsEnabled(); lleno += ((if (fase == 2) 1f else if (fase == 1) .35f else 0f) - lleno) * (if (anima) .07f else 1f)
        val x = width / 2f; val y = height / 2f; val u = minOf(width / 2.6f, height / 2.2f); val col = if (fase == 1) Color.AMBAR else Color.VERDE
        if (fase > 0 && anima) for (l in -1..1 step 2) for (k in 0 until 6) { val f = ((t * (if (fase == 2) .42f else .16f) + k / 6f + (if (l > 0) .08f else 0f)) % 1f); val px = if (l < 0) x - width / 2f + f * (width / 2f - u * .7f) else x + u * .7f + f * (width / 2f - u * .7f); val a = kotlin.math.sin(f * 3.1416f); p.style = Paint.Style.FILL; p.color = (if (l < 0) PALETA[0] else col) and 0xFFFFFF or ((200 * a).toInt().coerceIn(0, 255) shl 24); val py = y + kotlin.math.sin(k * 2.1f) * dp(20); if (l < 0) cv.drawCircle(px, py, dp(3).toFloat(), p) else cv.drawRoundRect(px - dp(4), py - dp(4), px + dp(4), py + dp(4), dp(2).toFloat(), dp(2).toFloat(), p) }
        if (fase > 0) { val s = 1f + .05f * kotlin.math.sin(t * 2.4f); p.style = Paint.Style.FILL; p.color = col and 0xFFFFFF or (0x1C shl 24); cv.drawCircle(x, y, u * 1.02f * s, p) }
        r.reset(); r.moveTo(x, y - u * .72f); r.cubicTo(x + u * .24f, y - u * .52f, x + u * .46f, y - u * .48f, x + u * .6f, y - u * .47f); r.cubicTo(x + u * .62f, y + u * .16f, x + u * .36f, y + u * .52f, x, y + u * .74f); r.cubicTo(x - u * .36f, y + u * .52f, x - u * .62f, y + u * .16f, x - u * .6f, y - u * .47f); r.cubicTo(x - u * .46f, y - u * .48f, x - u * .24f, y - u * .52f, x, y - u * .72f); r.close()
        p.style = Paint.Style.FILL; p.color = Color.PIEZA; cv.drawPath(r, p); cv.save(); cv.clipPath(r); val nivel = y + u * .74f - lleno * u * 1.5f; p.color = col and 0xFFFFFF or (0x55 shl 24); cv.drawRect(x - u, nivel, x + u, y + u, p); cv.restore(); p.style = Paint.Style.STROKE; p.strokeWidth = dp(4).toFloat(); p.strokeJoin = Paint.Join.ROUND; p.color = if (fase == 0) Color.SUAVE else col; cv.drawPath(r, p)
        if (lleno > .7f) { val k = ((lleno - .7f) / .3f).coerceIn(0f, 1f); p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = dp(6).toFloat(); p.color = Color.TEXTO; r.reset(); r.moveTo(x - u * .24f, y); r.lineTo(x - u * .24f + u * .18f * minOf(k * 2, 1f), y + u * .18f * minOf(k * 2, 1f)); if (k > .5f) r.lineTo(x - u * .06f + u * .32f * (k - .5f) * 2, y + u * .18f - u * .36f * (k - .5f) * 2); cv.drawPath(r, p) }
        if (isShown && anima && (fase > 0 || lleno > .01f)) postInvalidateOnAnimation()
    }
}
@SuppressLint("ViewConstructor", "SetTextI18n")
class VpnPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Proton y otras VPN", casa, 700), RecibeCopia {
    private val escudo = EscudoView(c); private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f); fontFeatureSettings = "tnum" }; private val b: TextView; private val l = c.columna(); private val cambia: View; private var visto = "?"; private val otra: TextView; private val rapido: TextView; private val aFondo: TextView; private val barra = BarraUso(c); private val lugar: View; private val apps: View; private val puerta: View
    init {
        fijar(escudo, 170); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4)))
        b = c.boton("Prender", true) { if (Vpn.lista.isEmpty()) agrega() else { if (Vpn.puesta) Vpn.apagar() else Vpn.encender(); vibrarSuave(c); latido() } }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); otra = c.boton("Cambiar de servidor ya") { Vpn.siguiente(); vibrarSuave(c); latido() }; cuerpo.addView(otra, medidas(TODO, dp(48), arriba = dp(10)))
        lugar = c.opcion(R.drawable.ic_mapa, "Proton por lugar", "…") { casa.abrir(LugaresPagina(c, casa)) }; apps = c.opcion(R.drawable.ic_apps, "Cada app en su país", "…") { casa.abrir(VpnAppsPagina(c, casa)) }; puerta = c.opcion(R.drawable.ic_puerta, "Puerta a tu casa", "…") { casa.abrir(PuertaPagina(c, casa)) }; tarjeta(14) { addView(lugar); addView(apps); addView(puerta) }
        seccion("Tus servidores"); rapido = c.boton("El más rápido", true) { mide(false) }; aFondo = c.boton("Medir velocidad") { mide(true) }; cuerpo.addView(c.fila { addView(rapido, medidas(0, dp(50), 1f, der = dp(5))); addView(aFondo, medidas(0, dp(50), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, abajo = dp(6))); cuerpo.addView(barra, medidas(TODO, dp(4), arriba = dp(4), abajo = dp(8), izq = dp(24), der = dp(24)))
        cuerpo.addView(l, medidas(TODO, JUSTO)); cuerpo.addView(c.boton("Agregar un servidor") { agrega() }, medidas(TODO, dp(50), arriba = dp(10)))
        seccion("Cómo se porta"); cambia = c.eleccion("Cambiar de servidor solo", "Así cambia la IP con la que te ven en internet. Hacen falta al menos dos guardados. Espera a que no estés jugando ni descargando.", listOf("Nunca", "10 min", "30 min", "1 h", "6 h"), CADAS.indexOf(Vpn.cada).coerceAtLeast(0)) { Vpn.cada = CADAS[it] }
        tarjeta { addView(cambia); addView(c.interruptor("Nada sale sin ella", "Si la VPN se cae, te quedas sin internet hasta que regrese. Apagado: sigues con internet y te aviso.", Vpn.estricta) { Vpn.estricta = it })
            addView(c.interruptor("Cambio sin cortes", "Si el adaptador se queda sin internet, lo mismo sigue por el Wi-Fi o los datos del teléfono y tu llamada o partida no se cae. Puede gastar de tus datos.", Puente.encendido) { Puente.encendido = it })
            addView(c.interruptor("También el Xbox y la tele", "Lo que se conecte a tu Repetidor sale por Proton, aunque ese aparato no tenga app.", Vpn.repetidor) { Vpn.repetidor = it })
            addView(c.interruptor("También sin el adaptador", "Con el Wi-Fi o los datos del teléfono, como si fuera la app de Proton.", Vpn.sinAdaptador) { si -> if (si) casa.pedirVpn { ok -> if (ok) Vpn.sinAdaptador = true else Toast.makeText(c, "Android no dio el permiso", Toast.LENGTH_SHORT).show() } else Vpn.sinAdaptador = false }) }
        seccion("Cómo ponerla con Proton"); parrafo("Android solo permite una VPN a la vez, y WiFi Driver ya usa ese lugar para que tus apps salgan por el adaptador. Por eso la app de Proton no puede estar al mismo tiempo. Aquí WiFi Driver se conecta a Proton por ti.")
        parrafo("1.  Toca «Agregar un servidor» y luego «Entrar a Proton».\n2.  Entra con tu cuenta. Sirve también la gratis, pero solo la de paga deja escoger NetShield y abrir puertos.\n3.  En Descargas busca «Configuración de WireGuard», ponle un nombre, escoge Android, lo que quieras que bloquee (NetShield) y un servidor, y toca Crear.\n4.  Toca Descargar: la app la reconoce, la guarda y le pone su tipo.\n5.  Repite para tener varios: uno rápido para tu casa y otros con todo para la calle.", 12, Color.TEXTO)
        parrafo("Solo protege lo que va por el adaptador. Lo que mandes por el Wi-Fi del teléfono en «Cada uno lo suyo» sale sin Proton. Con una VPN encima es normal ir un poco más lento.", 12).textSize = 14f
    }
    private fun agrega() = Hoja(context, "Agregar un servidor") { h -> val c = context; setPadding(dp(8), dp(22), dp(8), dp(14)); (getChildAt(0) as? TextView)?.setPadding(dp(16), 0, 0, dp(6))
        addView(c.opcion(R.drawable.ic_mundo, "Entrar a Proton", "Desde el navegador de la app: descarga la configuración y se guarda sola") { h.dismiss(); casa.abrir(NavegadorPagina(c, casa, "https://account.protonvpn.com/downloads")) }); addView(c.opcion(R.drawable.ic_bajar, "Abrir un archivo .conf", "Si ya lo descargaste") { h.dismiss(); casa.traerCopia() })
        addView(c.opcion(R.drawable.ic_copiar, "Pegar lo que copié", "El texto completo de la configuración") { h.dismiss(); val t = c.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(c)?.toString().orEmpty(); mete(t, "") }) }
    private fun mete(t: String, nombre: String) { val f = Vpn.agregar(t, nombre); Toast.makeText(context, f ?: "Guardado. Ya lo puedes prender", Toast.LENGTH_LONG).show(); visto = "?"; latido() }
    private fun mide(fondo: Boolean) {
        if (Vpn.midiendo) { Vpn.dejarDeMedir(); return }
        if (Vpn.lista.isEmpty()) { agrega(); return }; if (!Vpn.hayTubo) { Toast.makeText(context, "Conecta el adaptador a una red", Toast.LENGTH_LONG).show(); return }
        vibrarSuave(context); if (fondo) Hoja(context, "¿Medir la velocidad?") { h -> addView(context.nota("Descarga unos segundos por cada servidor. Con ${Vpn.lista.size} ${if (Vpn.lista.size == 1) "gasta" else "gastan"} hasta ${Vpn.lista.size * 12} MB."), medidas(TODO, JUSTO, arriba = dp(6))); addView(context.boton("Medir", true) { h.dismiss(); kotlin.concurrent.thread { Vpn.medir(Vpn.lista, true); post { visto = "?"; latido() } } }, medidas(TODO, dp(50), arriba = dp(16))); addView(context.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) }
        else Vpn.alMasRapido(Vpn.lista) { s -> visto = "?"; if (isAttachedToWindow) { latido(); Toast.makeText(context, if (s != null) "El más rápido es ${s.nombre}: ${s.ms} ms" else "Ninguno contestó", Toast.LENGTH_LONG).show() } }
    }
    private fun uno(s: Vpn.Servidor) = Hoja(context, s.nombre) { h -> val c = context; var tipo = s.tipo; val n = c.campo("Nombre", s.nombre); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(c.texto("¿Qué hace este?", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(16), abajo = dp(4))); val g = c.columna(); addView(g, medidas(TODO, JUSTO))
        fun pinta() { g.vaciar(); Vpn.TIPOS.forEachIndexed { i, t -> g.addView(c.fila { minimumHeight = dp(46); setPadding(dp(8), 0, dp(8), 0); addView(View(c).apply { background = placa(colorTipo(i), dp(6).toFloat()) }, medidas(dp(11), dp(11), der = dp(12))); addView(c.texto(t, 16f, if (i == tipo) Color.VERDE else Color.TEXTO, i == tipo), medidas(0, JUSTO, 1f)); if (i == tipo) addView(c.icono(R.drawable.ic_listo, Color.VERDE, 20)); isSelected = i == tipo; tocable(0, 12) { tipo = i; pinta() } }) } }; pinta()
        addView(c.nota("Es una etiqueta para que «Proton por lugar» sepa cuál usar. Lo que de verdad bloquea se escoge en la página de Proton al crear el archivo." + if (s.puerto) " Este puede abrir puertos." else ""), medidas(TODO, JUSTO, arriba = dp(6)))
        addView(c.boton("Guardar", true) { Vpn.cambiar(s, n.text.toString(), tipo); h.dismiss(); visto = "?"; latido() }, medidas(TODO, dp(50), arriba = dp(14))); addView(c.enlace("Quitarlo") { h.dismiss(); Vpn.quitar(s); visto = "?"; latido() }, medidas(TODO, JUSTO)) }
    override fun recibir(b: ByteArray) { if (b.size > 20_000) { Toast.makeText(context, "Ese archivo no es una configuración de WireGuard", Toast.LENGTH_LONG).show(); return }; mete(String(b), "") }
    override fun latido() {
        val sola = FiltroService.conVpn; val on = Motor.estado.fase == Fase.EN_LINEA || sola; val v = Vpn.lista; val e = if (Vpn.puesta && on && Vpn.dns != null) Vpn.estado() else null; val f = if (!Vpn.puesta) 0 else if (e?.fase == 2) 2 else 1; escudo.poner(f)
        titulo.di(when { v.isEmpty() -> "Todavía no agregas ninguno"; !Vpn.puesta -> "Apagada"; !on -> "Lista para cuando te conectes"; f == 2 -> "Protegido por ${Vpn.actual?.nombre}"; Vpn.falla != null -> "No contesta"; else -> "Conectando…" }); titulo.setTextColor(if (f == 2) Color.BIEN else if (Vpn.falla != null && Vpn.puesta) Color.AMBAR else Color.TEXTO)
        sub.di(when { v.isEmpty() -> "Usa tu cuenta de Proton, o cualquier VPN con WireGuard."; !Vpn.puesta -> "Tus apps salen directo, sin VPN."; !on -> if (Vpn.sinAdaptador) "Conéctate a una red." else "Conecta el adaptador a una red, o prende abajo «También sin el adaptador»."; f == 2 -> listOfNotNull(Vpn.salida?.let { "Te ven como $it" + (Vpn.pais?.let { p -> ", en $p" } ?: "") } ?: "Preguntando con qué dirección sales…", "↓ ${tamano(e!!.baja)}  ↑ ${tamano(e.sube)}", Vpn.faltan().takeIf { it >= 0 && v.size > 1 }?.let { if (it == 0L) "Cambia en cuanto te desocupes" else "Cambia en ${tiempo(it)}" }).joinToString("\n"); else -> Vpn.falla ?: "Saludando a ${Vpn.actual?.nombre}" })
        b.di(if (v.isEmpty()) "Agregar un servidor" else if (Vpn.puesta) "Apagar" else "Prender"); otra.visibility = if (Vpn.puesta && v.size > 1) VISIBLE else GONE
        val mi = Vpn.midiendo; rapido.di(if (mi) "Cancelar" else "El más rápido"); aFondo.visibility = if (mi) GONE else VISIBLE; barra.visibility = if (mi) VISIBLE else INVISIBLE; if (mi) barra.poner(Vpn.avance, Color.VERDE); rapido.visibility = if (v.isEmpty()) GONE else VISIBLE; if (v.isEmpty()) aFondo.visibility = GONE
        if (Puente.porTelefono && f == 2) { titulo.di("Sigues, por ${Puente.nombre()}"); titulo.setTextColor(Color.AMBAR) }
        lugar.findViewWithTag<TextView>("nota").di(if (!Lugares.encendido) "Uno para tu casa y otro para la calle" else if (Lugares.lugar < 0) "Prendido" else "${Lugares.NOMBRES[Lugares.lugar]}: ${Lugares.enPalabras(Lugares.planDe(Lugares.lugar)).replaceFirstChar(Char::lowercase)}"); apps.findViewWithTag<TextView>("nota").di(if (!VpnApps.encendido || VpnApps.mapa.isEmpty()) "Tu banco sin VPN, otra app por otro país" else if (VpnApps.mapa.size == 1) "1 app va aparte" else "${VpnApps.mapa.size} apps van aparte"); puerta.findViewWithTag<TextView>("nota").di(if (!Puerta.encendida) "Que tus amigos entren a tu servidor" else if (Puerta.publico > 0) "Abierta en el puerto ${Puerta.publico}" else "Esperando")
        val k = v.joinToString { "${it.id}${it.nombre}${it.tipo}${it.ms}${it.mbps}" } + Vpn.escogido + f + Vpn.mide; if (k == visto) return
        visto = k; l.vaciar(); if (v.isEmpty()) l.addView(context.nota("Agrega dos o más y podrás turnarlos."), medidas(TODO, JUSTO, izq = dp(4))) else l.addView(context.tarjeta { v.forEach { s -> val si = s.id == Vpn.escogido; addView(context.fila { setPadding(dp(18), dp(8), dp(6), dp(8)); minimumHeight = dp(62); addView(View(context).apply { background = placa(if (si && f == 2) Color.BIEN else if (si && f == 1) Color.AMBAR else Color.LINEA, dp(6).toFloat()) }, medidas(dp(11), dp(11), der = dp(14))); addView(context.columna { addView(context.texto(s.nombre, 16f, Color.TEXTO, si).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); addView(context.fila { addView(context.ficha(Vpn.TIPOS[s.tipo], colorTipo(s.tipo)), medidas(JUSTO, JUSTO, der = dp(8))); addView(context.texto(if (Vpn.mide == s.nombre) "midiendo…" else listOfNotNull(if (s.ms > 0) "${s.ms} ms" else if (s.ms < 0) "no contestó" else null, if (s.mbps > 0) "${mbps(s.mbps)} Mbps" else null, "abre puertos".takeIf { _ -> s.puerto }).joinToString(" · "), 13f, if (s.ms > 0) colorPing(s.ms.toFloat()) else Color.SUAVE).apply { maxLines = 1; fontFeatureSettings = "tnum" }) }, medidas(TODO, JUSTO, arriba = dp(4))) }, medidas(0, JUSTO, 1f)); addView(context.icono(R.drawable.ic_ajustes, Color.SUAVE, 20).apply { setPadding(dp(13), dp(13), dp(13), dp(13)); contentDescription = "Cambiar ${s.nombre}"; tocable(0, 22) { uno(s) } }, medidas(dp(46), dp(46))); tocable(0, 14) { Vpn.encender(s.id); vibrarSuave(context); latido() } }) } })
    }
    companion object { val CADAS = listOf(0, 10, 30, 60, 360) }
}

// ------------------------------------------------------------------ ¿Por qué dice que bloqueo anuncios?
@SuppressLint("ViewConstructor", "SetTextI18n")
class DetectaPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Apps que no te dejan entrar", casa::cerrar) {
    private val r = c.columna(); private val b: TextView; private var andando = false
    init {
        parrafo("Hay apps y páginas que se niegan a abrir porque creen que bloqueas los anuncios o porque ven una VPN. Aquí se busca qué lo causa.", 4); b = c.boton("Buscar la causa", true) { revisa() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(r, medidas(TODO, JUSTO))
        seccion("Arreglarlo para una app"); tarjeta {
            addView(c.opcion(R.drawable.ic_escudo, "Sin bloqueo en estas apps", "Ahí sí pasan los anuncios, aunque el bloqueo esté prendido") { casa.abrir(VariasApps(c, casa, "Sin bloqueo en estas apps", "A las que marques no se les quita ningún anuncio ni rastreador. Si ya estaba abierta, ciérrala y vuelve a abrirla.", { it.packageName in Filtro.libres }) { i, si -> Filtro.libres = if (si) Filtro.libres + i.packageName else Filtro.libres - i.packageName }) })
            addView(c.opcion(R.drawable.ic_apps, "Que no pase por la VPN", "Sale por el Wi-Fi o los datos del teléfono, no por el adaptador") { casa.abrir(AppsPagina(c, casa)) })
        }
        parrafo("Para usar el adaptador sin root, Android obliga a mostrarse como VPN, y cualquier app puede preguntar si hay una. Eso no se puede esconder. Si una app no abre por eso, lo que funciona es sacarla: sale por el internet del teléfono y no la ve.", 14).textSize = 14f
    }
    private class Causa(val titulo: String, val nota: String, val boton: String? = null, val f: () -> Unit = {})
    /** Nombres de anuncios que cualquier red normal deja abrir. */
    private val ANUNCIOS = listOf("pagead2.googlesyndication.com", "googleads.g.doubleclick.net", "adservice.google.com", "ads.mopub.com", "an.facebook.com", "app-measurement.com")
    private fun revisa() {
        if (andando) return
        andando = true; b.text = "Buscando…"; r.vaciar(); val c = context.applicationContext; thread {
            val mal = ANUNCIOS.filter { h -> runCatching { java.net.InetAddress.getAllByName(h).all { it.isAnyLocalAddress || it.isLoopbackAddress } }.getOrDefault(true) }; val bien = runCatching { java.net.InetAddress.getAllByName("www.google.com").isNotEmpty() }.getOrDefault(false)
            val on = Motor.estado.fase == Fase.EN_LINEA; val elegido = Ajustes.listaDns.getOrNull(Ajustes.dns); val pagina = runCatching { Web.texto("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", 6000).length > 1000 }.getOrDefault(false)
            val v = ArrayList<Causa>()
            if (!bien) v += Causa("No hay internet", "Conéctate y vuelve a buscar.") else {
                if (Filtro.anuncios) v += Causa("El bloqueo de anuncios de esta app está prendido", "Es la causa más probable. Déjalo prendido y marca solo la app que se queja.", "Escoger la app") { casa.abrir(VariasApps(context, casa, "Sin bloqueo en estas apps", "A las que marques no se les quita ningún anuncio.", { it.packageName in Filtro.libres }) { i, si -> Filtro.libres = if (si) Filtro.libres + i.packageName else Filtro.libres - i.packageName }) }
                if (elegido?.nombre == "AdGuard") v += Causa("Tu DNS es AdGuard", "Ese DNS quita los anuncios por su cuenta, aunque el bloqueo de la app esté apagado.", "Usar Cloudflare") { Ajustes.dns = 1; DriverService.actual?.rehacerTunel(); Toast.makeText(context, "Listo, tu DNS ya es Cloudflare", Toast.LENGTH_SHORT).show(); revisa() }
                Filtro.dnsPrivado?.let { d -> v += Causa("Android tiene puesto un DNS privado", "Es «$d». Si es de los que bloquean anuncios, cámbialo en Ajustes › Conexiones › Más ajustes › DNS privado.") }
                if (v.isEmpty() && (mal.size >= 2 || !pagina)) v += Causa("Tu red los está bloqueando", "${if (mal.isEmpty()) "Los anuncios no cargan" else "${mal.size} de ${ANUNCIOS.size} sitios de anuncios no abren"} y no es esta app: puede ser tu módem, su DNS o la compañía. Prueba con otro DNS.", "Usar Cloudflare") { Ajustes.dns = 1; DriverService.actual?.rehacerTunel(); revisa() }
                if (v.isEmpty()) v += if (on) Causa("Aquí no se bloquea ningún anuncio", "Los sitios de anuncios abren bien. Si una app insiste, casi seguro es porque ve la VPN: muchas suponen que toda VPN bloquea anuncios. Sácala del adaptador.", "Sacar una app") { casa.abrir(AppsPagina(context, casa)) } else Causa("Aquí no se bloquea ningún anuncio", "Y el adaptador no está conectado, así que esta app no tiene que ver.")
            }
            post { andando = false; if (!isAttachedToWindow) return@post; b.text = "Buscar otra vez"; r.vaciar(); v.forEach { x -> r.addView(context.columna { background = placa(Color.PIEZA, dp(20).toFloat(), Color.LINEA, dp(1)); setPadding(dp(18), dp(16), dp(18), dp(14)); addView(context.texto(x.titulo, 17f, Color.TEXTO, true)); addView(context.nota(x.nota), medidas(TODO, JUSTO, arriba = dp(4))); x.boton?.let { t -> addView(context.boton(t) { x.f() }, medidas(TODO, dp(48), arriba = dp(12))) } }, medidas(TODO, JUSTO, arriba = dp(12))) }; r.entrar() }
        }
    }
}

// ------------------------------------------------------------------ ¿Qué ven de mí?
/** Con qué dirección sales, en qué país, quién resuelve tus nombres y cómo te ve el router. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class PrivacidadPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "¿Qué ven de mí?", casa::cerrar) {
    private val b: TextView; private val r = c.columna(); private var andando = false
    init {
        parrafo("Con qué dirección te ven los sitios, en qué país creen que estás y quién sabe a qué páginas entras. Nada se guarda.", 4); b = c.boton("Revisar", true) { revisa() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(r, medidas(TODO, JUSTO, arriba = dp(12)))
        seccion("Para que te sigan menos"); tarjeta { addView(c.opcion(R.drawable.ic_escudo, "Proton y otras VPN", "Cambia la dirección con la que te ven en internet") { casa.abrir(VpnPagina(c, casa)) }); if (Motor.estado.red.isNotEmpty()) addView(c.opcion(R.drawable.ic_senal, "IP y MAC de ${Motor.estado.red}", "Cambia cómo te ve el router") { casa.abrir(AjustesRedPagina(c, casa, Motor.estado.red)) }); addView(c.opcion(R.drawable.ic_mundo, "DNS más rápido", "Quién resuelve los nombres de las páginas") { casa.abrir(DnsPagina(c, casa)) }) }
    }
    private fun rastro() = runCatching { Web.texto("https://www.cloudflare.com/cdn-cgi/trace", 7000) }.getOrNull()
    /** Le pregunta a Google quién le está preguntando: sale la dirección del que resuelve. */
    private fun quienResuelve(dns: String): String? = runCatching { java.net.DatagramSocket().use { s -> s.soTimeout = 3000
        val o = java.io.ByteArrayOutputStream(); o.write(byteArrayOf(0x5a, 0x11, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0)); "o-o.myaddr.l.google.com".split('.').forEach { o.write(it.length); o.write(it.toByteArray()) }; o.write(byteArrayOf(0, 0, 16, 0, 1)); val q = o.toByteArray()
        s.send(java.net.DatagramPacket(q, q.size, java.net.InetAddress.getByName(dns), 53)); val p = java.net.DatagramPacket(ByteArray(1024), 1024); s.receive(p); val d = p.data; var i = q.size
        // La primera respuesta que sea una dirección sola; la otra dice la red de quien preguntó
        repeat(((d[6].toInt() and 255) shl 8) or (d[7].toInt() and 255)) { i += 10; val n = ((d[i].toInt() and 255) shl 8) or (d[i + 1].toInt() and 255); i += 2; val t = String(d, i + 1, d[i].toInt() and 255); i += n; if (' ' !in t && ('.' in t || ':' in t)) return t }; null } }.getOrNull()
    private fun revisa() {
        if (andando) return
        andando = true; b.text = "Revisando…"; r.vaciar(); val e = Motor.estado; val on = e.fase == Fase.EN_LINEA; val dns = if (on) Vpn.dns ?: Ajustes.dnsElegidos().firstOrNull() ?: e.ip?.let { Ip.texto(it.dns1) } else null; val info = Motor.informacion(); val vpn = Vpn.lista_
        thread { val t = rastro(); fun saca(k: String): String? { return t?.let { Regex("(?m)^$k=(\\S+)").find(it)?.groupValues?.get(1) } }; val ip = saca("ip"); val pais = saca("loc")?.let { java.util.Locale("", it).getDisplayCountry(java.util.Locale("es")) }; val quien = quienResuelve(dns ?: "8.8.8.8")
            val sale = runCatching { Web.texto("https://ipinfo.io/json", 6000).let { org.json.JSONObject(it) } }.getOrNull(); val compania = sale?.optString("org")?.substringAfter(' ')?.takeIf { it.isNotEmpty() }; val ciudad = sale?.optString("city")?.takeIf { it.isNotEmpty() }
            post { andando = false; if (!isAttachedToWindow) return@post; b.text = "Revisar otra vez"; val c = context; r.vaciar(); if (ip == null) { r.addView(c.nota("No hay internet para revisar.")); return@post }
                r.addView(c.tarjeta { addView(c.renglon("Los sitios te ven como", ip)); addView(c.renglon("Creen que estás en", listOfNotNull(ciudad, pais).joinToString(", ").ifEmpty { "—" })); addView(c.renglon("Y que tu compañía es", compania ?: "—")) })
                r.addView(c.tarjeta { addView(c.renglon("Resuelve tus páginas", quien ?: "No dijo")); addView(c.renglon("Se lo preguntas a", dns ?: "Lo que use tu teléfono")) }, medidas(TODO, JUSTO, arriba = dp(12)))
                if (on) r.addView(c.tarjeta { addView(c.renglon("El router te ve como", Presenta.de(e.red).nombre.ifEmpty { "Sin nombre" })); addView(c.renglon("Con la MAC", info["mac"]?.uppercase() ?: "—")); addView(c.renglon("Y la IP", e.ip?.let { Ip.texto(it.direccion) } ?: "—")) }, medidas(TODO, JUSTO, arriba = dp(12)))
                r.addView(c.nota(if (vpn) "Vas por ${Vpn.actual?.nombre}: los sitios ven su dirección y no la tuya, y tu compañía solo ve que usas una VPN." else "Sin VPN, los sitios ven la dirección de tu módem y tu compañía puede ver a qué sitios entras, aunque no lo que haces adentro."), medidas(TODO, JUSTO, arriba = dp(14), izq = dp(4))); r.entrar() }
        }
    }
}

/** Todo para entrar a una red y cambiar cómo te ve, de un toque. Va en el inicio. */
@SuppressLint("ViewConstructor")
class Atajos(c: Context, private val casa: Anfitrion) : android.widget.HorizontalScrollView(c) {
    private var vpn: TextView
    init {
        isHorizontalScrollBarEnabled = false; clipToPadding = false; val red = Motor.estado.red; lateinit var w: TextView
        addView(c.fila {
            fun uno(i: Int, t: String, f: () -> Unit): TextView { val v = c.texto(t, 14f, Color.TEXTO, true); addView(c.fila { setPadding(dp(14), 0, dp(16), 0); addView(c.icono(i, Color.VERDE, 20), medidas(dp(20), dp(20), der = dp(9))); addView(v); tocable(Color.PIEZA, 22) { f() } }, medidas(JUSTO, dp(46), der = dp(8))); return v }
            uno(R.drawable.ic_ajustes, "Esta red") { casa.abrir(AjustesRedPagina(c, casa, Motor.estado.red)) }; w = uno(R.drawable.ic_escudo, "Proton") { casa.abrir(VpnPagina(c, casa)) }
            uno(R.drawable.ic_recarga, "Otra IP") { if (Presenta.de(red).fija) { Toast.makeText(c, "En esta red tienes una IP fija", Toast.LENGTH_SHORT).show(); casa.abrir(AjustesRedPagina(c, casa, red)) } else conCandado(c) { Presenta.otraIp(); Toast.makeText(c, "Pidiendo otra IP. Tarda unos segundos", Toast.LENGTH_SHORT).show() } }
            uno(R.drawable.ic_invertir, "Otra MAC") { conCandado(c) { Presenta.otraMac(); Toast.makeText(c, "Entrando con otra MAC", Toast.LENGTH_SHORT).show() } }
            uno(R.drawable.ic_ojo, "Qué ven de mí") { casa.abrir(PrivacidadPagina(c, casa)) }; uno(R.drawable.ic_pulso, "Volver a entrar") { conCandado(c) { Motor.reentrar(); Toast.makeText(c, "Volviendo a entrar", Toast.LENGTH_SHORT).show() } }
            uno(R.drawable.ic_mapa, "Por lugar") { casa.abrir(LugaresPagina(c, casa)) }; uno(R.drawable.ic_reloj, "Regresar el tiempo") { casa.abrir(RebobinaPagina(c, casa)) }; uno(R.drawable.ic_dos, "Cada uno lo suyo") { casa.abrir(SumaPagina(c, casa)) }; uno(R.drawable.ic_lupa, "No me deja entrar") { casa.abrir(DetectaPagina(c, casa)) }
        }); vpn = w; segundo()
    }
    fun segundo() = vpn.let { it.di(if (!Vpn.puesta) "Proton" else if (Vpn.lista_) "Protegido" else "Conectando…"); it.setTextColor(if (Vpn.lista_) Color.BIEN else Color.TEXTO) }
}
