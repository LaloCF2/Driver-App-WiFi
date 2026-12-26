package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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
    val dibujo get() = escena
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

/** Solo el radar. Lo demás se abre con los tres puntitos. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class RadarPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Radar", casa::cerrar, tope = 4000) {
    private var equipos: List<Equipo> = emptyList(); private var ip: Ip? = null; private var buscando = false; private var viva = false; private var gente: List<Presente> = emptyList(); private var cual: String? = null; private val avisados = HashSet<String>()
    private val marco = FrameLayout(c); private val apunta = c.texto("", 18f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.1f) }; private val nota = c.texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER }; private val ficha = c.columna(); private val abajo = c.columna { setPadding(dp(16), 0, dp(16), dp(14)) }
    private val radar = RadarView(c, { nota().text = "Este dispositivo no pudo mostrar el 3D." }) { cual = it; escogido() }
    private fun nota() = nota
    private val aire = Aire(c); private val lados = Sectores(); private val ladosT = Sectores(); private val rumbo: Rumbo = Rumbo(c, { mira() }); private var ultima = 0L; private var ultimaT = 0; private var vueltas = 0
    private val hacia = HashMap<String, Float>(); private val sectores = HashMap<String, Sectores>()
    private val sigue get() = Mem.b("radarSigue", true); private val verVecinos get() = Mem.b("radarVecinos", true); private val verAjenos get() = Mem.b("radarAjenos", true)
    init {
        cabeza.addView(c.icono(R.drawable.ic_puntos, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Opciones del radar"; tocable(0, 24) { opciones() } }, medidas(dp(48), dp(48), der = dp(8)))
        cuerpo.setPadding(0, 0, 0, 0); marco.addView(radar, FrameLayout.LayoutParams(TODO, TODO)); abajo.addView(ficha, medidas(TODO, JUSTO, abajo = dp(10))); abajo.addView(apunta, medidas(TODO, JUSTO)); abajo.addView(nota, medidas(TODO, JUSTO, arriba = dp(4)))
        marco.addView(abajo, FrameLayout.LayoutParams(TODO, JUSTO, Gravity.BOTTOM)); cuerpo.addView(marco, medidas(TODO, 0, 1f)); radar.dibujo.zoom = 1.12f
    }
    override fun alMostrar() {
        viva = true; keepScreenOn = true; radar.dibujo.seguir = sigue && rumbo.hay; radar.dibujo.modelo = Modelo.de(aire.red() ?: ""); radar.dibujo.gusto = Modelo.gusto(aire.red() ?: ""); rumbo.empezar(); aire.empezar(); Azul.empezar(context); Oido.empezar()
        if (equipos.isEmpty()) buscar(); Presencia.animar({ gente.mapNotNull { it.visita?.ip ?: it.equipo?.ip } }) { viva }; removeCallbacks(late); post(late)
    }
    override fun alOcultar() { viva = false; keepScreenOn = false; removeCallbacks(late); rumbo.parar(); aire.parar(); Azul.parar(); Oido.parar() }
    private val late = object : Runnable { override fun run() { if (!viva) return; if (Motor.estado.fase == Fase.EN_LINEA && Oido.estado == Oido.Estado.APAGADO) Oido.empezar(); poner(); postDelayed(this, 700) } }

    /** Cada vez que el teléfono gira. La señal se lee cinco veces por segundo. */
    private fun mira() {
        val d = radar.dibujo; d.rumbo = rumbo.rumbo; d.acostado = rumbo.acostado; val t = android.os.SystemClock.elapsedRealtime(); if (t - ultima < 200) return
        ultima = t
        // De los que se oyen también se va aprendiendo de qué lado llegan
        gente.forEach { p -> fun de(k: String, s: Int?): Sectores.Hacia? { if (s == null || s >= 0) return null; val v = sectores.getOrPut(k + p.id) { Sectores() }; v.mas(rumbo.rumbo, s); return v.hacia() }
            val h = Sectores.juntar(de("w", p.wifi), de("b", p.azul?.takeIf { it.hace < 6000 }?.senal)); if (h != null) { if (h.seguro > .45f) hacia[p.id] = h.rumbo else hacia.remove(p.id) } }
        val s = aire.senal(); if (s == 0) { decir(if (gente.any { it.senal < 0 }) "" else "Conecta el adaptador o el Wi-Fi para apuntar"); return }
        lados.mas(rumbo.rumbo, s); if (aire.conAdaptador) { val x = Aereo.oye(context, Motor.estado.red); if (x < 0) { ladosT.mas(rumbo.rumbo, x); ultimaT = x } }
        d.lados = lados.v.copyOf(); val h = Sectores.juntar(lados.hacia(), ladosT.hacia())
        if (h == null) { decir("Da una vuelta despacio\n${(lados.vuelta * 100).toInt()} % de la vuelta · $s dBm"); return }
        if (h.seguro < .35f) { d.internet = null; decir("Tu internet llega casi igual de todos lados"); return }
        val g = Ubica.giro(h.rumbo - rumbo.rumbo); if (d.internet == null) { vibrarSuave(context); Motor.anotar("radar: internet ${Ubica.lado(g)}") }; d.internet = h.rumbo; d.seguro = h.seguro
        decir("Tu internet está ${Ubica.lado(g)}\n$s dBm" + (if (ladosT.vuelta > .7f) " · con las dos antenas" else "") + if (h.seguro < .6f) " · no muy seguro" else "", if (kotlin.math.abs(g) < .32f) Color.VERDE else Color.TEXTO)
    }
    private fun decir(s: String, col: Int = Color.TEXTO) { if (apunta.text.toString() != s) apunta.text = s; apunta.setTextColor(col) }
    private fun buscar() {
        if (Motor.encendido && Motor.estado.antenas.isEmpty() && !Repetidor.encendido) Motor.buscar()
        val i = Motor.estado.ip; if (Motor.estado.fase != Fase.EN_LINEA || i == null || buscando) return
        buscando = true; ip = i; thread { Equipos.buscar(context.applicationContext, Ip.texto(i.puerta)) { e, fin -> post { equipos = e; if (fin) { buscando = false; e.forEach { Conocidos.registrar(it.mac) }; Conocidos.marcarHistoria() } } } }
    }
    private fun esRouter(p: Presente) = p.equipo != null && ip?.let { Ip.texto(it.puerta) } == p.equipo?.ip
    private fun poner() {
        val on = Motor.estado.fase == Fase.EN_LINEA || Repetidor.encendido; gente = Presencia.juntar(context, if (on) equipos else emptyList()); if (Dos.sirve) { if (vueltas++ % 2 == 0) Dos.preguntar(); Dos.juntar(gente, separados()) }; val mia = if (Motor.encendido) Motor.informacion()["bssid"] else null; val v = if (Motor.encendido && verVecinos) Motor.estado.antenas.filter { it.bssid != mia }.take(12) else emptyList()
        val se = gente.filter { it.enRed || verAjenos || it.azul?.suyo == true }.sortedByDescending { it.enRed }.take(34)
        radar.poner(se.map { p -> val m = p.equipo?.mac ?: p.visita?.mac; val raro = Presencia.sospecha(p).puntos >= 3
            if (raro && m != null && avisados.add(m) && Mem.b("radarAvisa", true)) { vibrarSuave(context); Toast.makeText(context, "${Presencia.nombre(p)} no lo conozco. Tócalo para ver quién es", Toast.LENGTH_LONG).show() }
            Eco3D(p.id, Presencia.nombre(p), when { esRouter(p) -> Eco3D.Clase.ROUTER; raro -> Eco3D.Clase.COLADO; m != null && Conocidos.mio(m) || p.azul?.suyo == true -> Eco3D.Clase.MIO; m == null -> Eco3D.Clase.AZUL; Conocidos.hayHistoria() && Conocidos.nuevo(m) -> Eco3D.Clase.NUEVO; else -> Eco3D.Clase.OTRO },
                p.metros?.let { Eco3D.lugar(it) } ?: p.ms?.let { (ln(1 + it) / ln(121f)).coerceIn(.25f, 1f) } ?: .95f, p.tendencia, p.metros != null, Dos.hacia(p, hacia[p.id]) ?: hacia[p.id]) } + v.map { r -> Eco3D(r.bssid, r.nombre.ifEmpty { "Red oculta" }, Eco3D.Clase.RED, ((-35 - r.senal) / 55f).coerceIn(0f, 1f)) })
        val red = gente.count { it.enRed }; val azul = gente.count { !it.enRed }; val t = when { !Motor.encendido && azul == 0 && !Azul.oyendo -> "Conecta el adaptador, o prende el Bluetooth en los tres puntitos"; else -> listOfNotNull(if (on) "$red en tu red" else null, if (Azul.oyendo) "$azul por Bluetooth" else null, if (v.isNotEmpty()) "${v.size} redes vecinas" else null).joinToString(" · ") }
        if (nota.text.toString() != t) nota.text = t
        pintarFicha()
    }
    // ---- el que se tocó ----
    private var fila: LinearLayout? = null; private var filaDe: String? = null
    private fun escogido() { fila = null; filaDe = null; ficha.vaciar(); pintarFicha(); if (ficha.childCount > 0) ficha.entrar() }
    private fun pintarFicha() {
        val id = cual ?: return; val p = gente.firstOrNull { it.id == id }
        if (p == null) {
            if (filaDe == id) return; val r = Motor.estado.antenas.firstOrNull { it.bssid == id }; filaDe = id; ficha.vaciar(); if (r != null) ficha.addView(tarjetita(R.drawable.ic_senal, r.nombre.ifEmpty { "Red oculta" }, "Canal ${r.canal} · ${r.ancho} MHz · ${r.senal} dBm") { casa.abrir(DetalleRed(context, r, false, casa)) }); return
        }
        val s = resumen(p); val f = fila; if (f != null && filaDe == id) { f.findViewWithTag<TextView>("nota")?.let { if (it.text.toString() != s) it.text = s }; return }
        filaDe = id; ficha.vaciar(); fila = tarjetita(if (p.enRed) R.drawable.ic_equipos else R.drawable.ic_azul, Presencia.nombre(p), s) { casa.abrir(PresentePagina(context, p, ip, casa)) }.also { ficha.addView(it) }
    }
    /** Metros entre este aparato y el otro: lo que dijo la persona o lo que se oye de él. */
    private fun separados(): Float? = if (Dos.base > 0) Dos.base.toFloat() else gente.firstOrNull { elOtro(it) }?.medida?.metros
    private fun elOtro(p: Presente) = Pareja.nombre?.let { n -> Presencia.nombre(p).equals(n, true) || p.azul?.nombre.equals(n, true) } == true
    private fun resumen(p: Presente) = listOfNotNull(p.medida?.let { "a ${rango(it, p.punto?.r)}" }, p.movimiento.ifEmpty { null }, if (p.punto != null) "visto desde los dos" else if (p.oyen.size > 1) "${p.oyen.size} antenas" else if (p.senal < 0) "${p.senal} dBm" else null, if (p.enRed && p.senal == 0) "solo sé que está en tu red" else null).joinToString(" · ")
    private fun tarjetita(ic: Int, t: String, n: String, f: () -> Unit) = context.fila {
        background = placa(Color.PIEZA, dp(20).toFloat(), Color.LINEA, dp(1)); setPadding(dp(16), dp(10), dp(12), dp(10)); minimumHeight = dp(60); tocable(Color.PIEZA, 20, Color.LINEA) { f() }; addView(context.icono(ic, Color.VERDE), medidas(dp(24), dp(24)))
        addView(context.columna { addView(context.texto(t, 16f, Color.TEXTO, true).apply { maxLines = 1 }); addView(context.texto(n, 14f, Color.SUAVE).apply { tag = "nota"; fontFeatureSettings = "tnum" }) }, medidas(0, JUSTO, 1f, izq = dp(14))); addView(context.icono(R.drawable.ic_sigue, Color.SUAVE, 20), medidas(dp(20), dp(20)))
    }

    // ---- los tres puntitos ----
    private fun opciones() = Hoja(context, "Radar") { h ->
        fun si(t: String, n: String, k: String, d: Boolean, f: (Boolean) -> Unit = {}) = addView(context.interruptor(t, n, Mem.b(k, d)) { Mem.pon(k, it); f(it) })
        val col = this; val lista = context.columna(); addView(android.widget.ScrollView(context).apply { addView(lista) }, medidas(TODO, (resources.displayMetrics.heightPixels * .62f).toInt(), arriba = dp(6)))
        with(lista) {
            addView(context.interruptor("Bluetooth", "Muestra lo que hay cerca y afina la distancia de tus aparatos.", Azul.activo) { v ->
                if (!v) { Azul.parar(); Azul.activo = false } else casa.permisos(*Azul.permisos) { ok -> if (!ok) Toast.makeText(context, "Falta tu permiso para escuchar Bluetooth", Toast.LENGTH_LONG).show() else { Azul.activo = true; if (!Azul.prendido(context)) runCatching { context.startActivity(android.content.Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)) }; Azul.empezar(context) } } })
            if (AzulUsb.lotrae(context) == true) addView(context.interruptor("Bluetooth del adaptador", "En prueba. Tu adaptador lo trae: si algo se pone raro, apágalo.", AzulUsb.activo) { AzulUsb.activo = it; if (it) AzulUsb.empezar(context) else AzulUsb.parar() })
            if (rumbo.hay) addView(context.interruptor("Apuntar con el teléfono", "El radar gira contigo: lo de arriba es lo que tienes enfrente.", sigue) { Mem.pon("radarSigue", it); radar.dibujo.seguir = it })
            addView(context.interruptor("Redes vecinas", "Las antenitas de la orilla.", verVecinos) { Mem.pon("radarVecinos", it) })
            addView(context.interruptor("Bluetooth de otros", "Apágalo para ver solo lo tuyo y lo que está en tu red.", verAjenos) { Mem.pon("radarAjenos", it) })
            addView(context.interruptor("Avisar de extraños", "Vibra cuando aparece alguien raro en tu red.", Mem.b("radarAvisa", true)) { Mem.pon("radarAvisa", it) })
            addView(context.opcion(R.drawable.ic_canales, "Calibrar a un metro", "Enséñale cómo se oye algo en tu casa y mide mejor a todos") { h.dismiss(); calibrar() })
            addView(context.opcion(R.drawable.ic_dos, "Ver también desde el otro aparato", when { !Pareja.enlazada -> "Enlaza tu tablet y tu teléfono primero"; !Dos.activo -> "Apagado"; Dos.aviso.isNotEmpty() -> "${Pareja.nombre} ${Dos.aviso}"; Dos.fresco -> "${Pareja.nombre} oye ${Dos.suyas.size}"; else -> "Preguntándole a ${Pareja.nombre}…" }) { h.dismiss(); if (Pareja.enlazada) losDos() else casa.abrir(ParejaPagina(context, casa)) })
            addView(context.opcion(R.drawable.ic_lupa, "Buscar equipos otra vez", if (buscando) "Buscando…" else "${equipos.size} en la última búsqueda") { h.dismiss(); buscar() })
            addView(context.opcion(R.drawable.ic_senal, "Volver a medir los lados", "Olvida hacia dónde estaba cada cosa") { h.dismiss(); lados.borrar(); ladosT.borrar(); Dos.rumbo = null; sectores.clear(); hacia.clear(); radar.dibujo.internet = null; radar.dibujo.lados = null })
            addView(context.opcion(R.drawable.ic_calor, "Frío o caliente", "Vibra más fuerte conforme llega mejor tu internet") { h.dismiss(); casa.abrir(RastreoPagina(context, "Tu internet", casa) { aire.senal() }) })
            addView(context.opcion(R.drawable.ic_info, "Cómo leerlo", when (Oido.estado) { Oido.Estado.OYENDO -> "Oyendo a los aparatos de tu red"; Oido.Estado.PROBANDO -> "Viendo si tu adaptador puede oír a los demás"; Oido.Estado.NO_PUEDE -> "Tu adaptador no alcanza a oír a los demás"; else -> "Qué significa cada cosa" }) { h.dismiss(); ayuda() })
        }; col.addView(context.enlace("Listo") { h.dismiss() }, medidas(TODO, JUSTO))
    }
    private fun calibrar() { val l = gente.filter { it.senal < 0 && !elOtro(it) || esRouter(it) && it.senal < 0 }.sortedWith(compareByDescending<Presente> { it.enRed }.thenByDescending { it.senal }).take(14)
        Hoja(context, "¿Cuál vas a calibrar?") { h -> addView(context.texto(if (l.isEmpty()) "Ahorita no alcanzo a oír la señal de ningún aparato. Prende el Bluetooth del radar o el repetidor." else "Con uno que tengas a la mano basta para mejorar a todos. Tu módem también cuenta.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(8)))
            addView(android.widget.ScrollView(context).apply { addView(context.columna { l.forEach { p -> addView(context.opcion(if (p.enRed) R.drawable.ic_equipos else R.drawable.ic_azul, Presencia.nombre(p), if (Calibra.tiene(p)) "Ya calibrado" else "${p.senal} dBm") { h.dismiss(); casa.abrir(CalibraPagina(context, p, casa)) }) } }) }, medidas(TODO, if (l.size > 5) (resources.displayMetrics.heightPixels * .5f).toInt() else JUSTO)) } }
    private fun losDos() = Hoja(context, "Los dos a la vez") { h ->
        addView(context.texto("${Pareja.nombre} escucha a los mismos aparatos desde otro lugar, y con las dos distancias sale dónde está cada uno. Déjale la pantalla prendida con el radar abierto.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(4)))
        addView(context.interruptor("Usar los dos", "", Dos.activo) { Dos.activo = it })
        val m = listOf(0, 2, 3, 5, 8, 12); addView(context.texto("¿A cuántos metros está?", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(14), abajo = dp(8))); addView(Segmentos(context, listOf("Tú mide", "2", "3", "5", "8", "12"), m.indexOf(Dos.base).coerceAtLeast(0)) { Dos.base = m[it] }, medidas(TODO, JUSTO))
        addView(context.texto("Parado aquí y viendo hacia él, la casa queda a tu", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(16), abajo = dp(8))); addView(Segmentos(context, listOf("Izquierda", "Los dos lados", "Derecha"), Dos.lado + 1) { Dos.lado = it - 1 }, medidas(TODO, JUSTO))
        if (rumbo.hay) addView(context.boton(if (Dos.rumbo == null) "Apúntale con el teléfono y toca aquí" else "Apuntarle otra vez", true) { Dos.rumbo = rumbo.rumbo; vibrarSuave(context); h.dismiss(); Toast.makeText(context, "Listo, ya sé hacia dónde está", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(52), arriba = dp(18)))
        addView(context.enlace("Listo") { h.dismiss() }, medidas(TODO, JUSTO))
    }
    private fun ayuda() = Hoja(context, "Cómo leer el radar") { h ->
        addView(android.widget.ScrollView(context).apply { addView(context.texto("Tú estás en medio. Los círculos son metros aproximados: 2, 8 y 25.\n\nSi un aparato deja oír su señal, lo ves acercarse y alejarse de verdad, con flechitas hacia dónde va. Si solo sé que está en tu red, sale en la orilla y no se mueve.\n\nVerde: tuyo. Azul: Bluetooth. Amarillo: nuevo. Rojo: tiene varias pistas de colado.\n\nPara saber de qué lado está algo, da una vuelta completa despacio con el teléfono al frente: tu cuerpo tapa lo que viene de atrás. Las paredes desvían la señal, así que tómalo como pista.\n\nPara que atine más: calibra uno a un metro en los tres puntitos, prende el Bluetooth para medir con más de una antena, o enlaza tu tablet para verlos desde dos lugares. Con el Repetidor prendido el adaptador recibe directo a cada aparato.\n\nSolo escucho señales. No leo lo que mandan los demás ni guardo por dónde se movieron.", 15f, Color.TEXTO).apply { setLineSpacing(0f, 1.2f) }) }, medidas(TODO, (resources.displayMetrics.heightPixels * .5f).toInt(), arriba = dp(10))); addView(context.enlace("Entendido") { h.dismiss() }, medidas(TODO, JUSTO, arriba = dp(8)))
    }
}
/** "3 m, entre 2 y 4". Con mucho margen se dice, para no fingir precisión. */
fun rango(m: Medida, r: Float? = null): String {
    fun n(v: Float) = if (v < 1) "%.1f".format(v) else "%.0f".format(v)
    val x = r ?: m.metros; val k = m.metros / x; val a = n(m.de / k); val b = n(m.a / k)
    return if (a == b) metros(x) else "${n(x)} m, entre $a y $b"
}
fun metros(m: Float) = if (m < 1) "menos de 1 m" else if (m < 10) "%.0f m".format(m) else "unos ${(m / 5).toInt() * 5} m"

/** Todo lo que se sabe de un aparato, en vivo. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class PresentePagina(c: Context, private val p: Presente, private val ip: Ip?, private val casa: Anfitrion) : PaginaViva(c, Presencia.nombre(p), casa, 700) {
    private val mac = p.equipo?.mac ?: p.visita?.mac; private val grande = c.texto("", 34f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER }; private val linea = LineaView(c, 90, -95f, -30f) { "%.0f dBm".format(it) }; private val historia = Serie(90); private val datos = c.columna(); private val pistas = c.columna()
    init {
        cuerpo.addView(grande, medidas(TODO, JUSTO, arriba = dp(8))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(12))); cuerpo.addView(linea, medidas(TODO, dp(120)))
        cuerpo.addView(c.boton("Búscalo: frío o caliente", true) { casa.abrir(RastreoPagina(c, Presencia.nombre(p), casa) { p.senal }) }, medidas(TODO, dp(54), arriba = dp(14))); cuerpo.addView(c.boton(if (Calibra.tiene(p)) "Calibrar otra vez a un metro" else "Calibrar a un metro", false) { if (p.senal < 0) casa.abrir(CalibraPagina(c, p, casa)) else Toast.makeText(c, "Ahorita no alcanzo a oír su señal", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(50), arriba = dp(8))); cuerpo.addView(pistas, medidas(TODO, JUSTO)); cuerpo.addView(datos, medidas(TODO, JUSTO, arriba = dp(14)))
        if (mac != null) { seccion("Qué hacer con él"); tarjeta {
            addView(c.interruptor("Es mío", "Deja de salir como extraño.", Conocidos.mio(mac)) { Conocidos.ponerMio(mac, it) }); addView(c.opcion(R.drawable.ic_registro, "Ponerle nombre", Conocidos.etiqueta(mac) ?: "Para reconocerlo siempre") { nombrar() }); addView(c.opcion(R.drawable.ic_azul, "Unirlo con su Bluetooth", Presencia.unido(mac) ?: "Así se ve mejor por dónde se mueve") { unir() })
            p.equipo?.takeIf { it.ip.isNotEmpty() && ip != null }?.let { e -> addView(c.opcion(R.drawable.ic_equipos, "Más opciones", "Ping, puertos, página y bloqueo en el router") { casa.abrir(EquipoPagina(c, e, ip!!, casa)) }) }
            if (p.visita != null) addView(c.opcion(R.drawable.ic_cruz, "Sacarlo de tu repetidor", "Ya no podrá volver a entrar") { Repetidor.sacar(mac, true); casa.cerrar() })
        } }
    }
    override fun alMostrar() { super.alMostrar(); Azul.empezar(context); Oido.empezar() }
    override fun alOcultar() { super.alOcultar(); Azul.parar() }
    private var dicho = ""
    override fun latido() {
        Presencia.juntar(context, listOfNotNull(p.equipo)); val s = p.senal; historia.mas(if (s < 0) s.toFloat() else Float.NaN); linea.poner(LineaView.Trazo(historia.ultimos(90), Color.VERDE)); grande.text = p.metros?.let { "A ${if (p.calibrado && it < 10) "%.1f m".format(it) else metros(it)}" } ?: "En tu red"; sub.text = if (s < 0) listOf(p.medida?.let { "entre ${"%.1f".format(it.de)} y ${"%.1f".format(it.a)} m" } ?: "", "$s dBm", p.movimiento).filter { it.isNotEmpty() }.joinToString(" · ") else "No alcanzo a oír su señal, así que no sé a qué distancia está"; sub.setTextColor(if (p.movimiento == "Se acerca") Color.AMBAR else Color.SUAVE)
        val e = p.equipo; val v = p.visita; val a = p.azul; val x = Presencia.sospecha(p)
        val filas = listOfNotNull(e?.tipo?.let { "Tipo" to it } ?: a?.tipo?.let { "Tipo" to it }, e?.modelo?.let { "Modelo" to it }, (if (e?.privada == true) "Dirección inventada, como casi todos los celulares" else e?.marca ?: a?.marca)?.let { "Fabricante" to it }, (v?.ip ?: e?.ip)?.takeIf { it.isNotEmpty() }?.let { "IP" to it }, mac?.let { "MAC" to it }, p.ms?.let { "Respuesta" to mseg(it) }, if (p.wifi < 0) "Señal Wi-Fi" to "${p.wifi} dBm" else null, a?.let { "Bluetooth" to "${it.nombre ?: "sin nombre"}, ${it.senal} dBm" + if (it.delAdaptador) " (adaptador)" else "" },
            v?.let { "Ha bajado y subido" to "${tamano(it.baja)} y ${tamano(it.sube)}" }, v?.let { "Conectado hace" to tiempo(it.segundos) }, mac?.let { Conocidos.visto(it) }?.takeIf { it > 0 }?.let { "Lo vi por primera vez" to java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale("es", "MX")).format(java.util.Date(it * 1000)) }, e?.puertos?.takeIf { it.isNotEmpty() }?.let { "Puertos abiertos" to it.joinToString() })
        val k = filas.toString() + x.razones; if (k == dicho) return; dicho = k; datos.vaciar(); datos.addView(context.tarjeta { filas.forEach { addView(context.renglon(it.first, it.second)) } }); pistas.vaciar()
        if (x.puntos >= 2) pistas.addView(context.columna { background = placa(Color.PIEZA, dp(18).toFloat(), if (x.puntos >= 3) Color.ROJO else Color.AMBAR, dp(1)); setPadding(dp(18), dp(14), dp(18), dp(14)); addView(context.texto(if (x.puntos >= 3) "Puede ser un colado" else "No estoy seguro de quién es", 16f, Color.TEXTO, true)); addView(context.texto(x.razones.joinToString("\n") { "• $it" } + "\n\nSon pistas, no pruebas. Si nadie de tu casa lo reconoce, cambia la contraseña de tu Wi-Fi.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.2f) }, medidas(TODO, JUSTO, arriba = dp(6))) }, medidas(TODO, JUSTO, arriba = dp(14)))
    }
    private fun nombrar() = Hoja(context, "¿Cómo se llama?", true) { h -> val n = context.campo("Tele de la sala", Conocidos.etiqueta(mac!!) ?: ""); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(context.boton("Guardar", true) { Conocidos.etiquetar(mac, n.text.toString()); h.dismiss(); Toast.makeText(context, "Guardado", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(52), arriba = dp(14))) }
    private fun unir() = Hoja(context, "¿Cuál es su Bluetooth?") { h -> val l = Azul.cerca().filter { !it.nombre.isNullOrEmpty() }.distinctBy { it.nombre }.take(8); if (l.isEmpty()) addView(context.texto("No oigo ningún Bluetooth con nombre. Prende el Bluetooth del radar en los tres puntitos y acerca el aparato.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8)))
        l.forEach { a -> addView(context.opcion(R.drawable.ic_azul, a.nombre!!, "${listOfNotNull(a.tipo, a.marca).joinToString(", ")} a ${metros(a.metros)}") { Presencia.unir(mac!!, a.nombre); h.dismiss() }) }; if (Presencia.unido(mac!!) != null) addView(context.enlace("Separarlo") { Presencia.unir(mac, null); h.dismiss() }, medidas(TODO, JUSTO)) }
}

/** Acércate a donde llega mejor: el color y la vibración suben contigo, para no tener que ver la pantalla. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class RastreoPagina(c: Context, private val que: String, casa: Anfitrion, private val lee: () -> Int) : Pagina(c, "Frío o caliente", casa::cerrar, tope = 4000) {
    private val v = CalorView(c); private val aire = Aire(c); private val lados = Sectores(); private val rumbo: Rumbo = Rumbo(c, { v.rumbo = rumbo().rumbo }); private fun rumbo() = rumbo; private var viva = false; private var suave = Float.NaN; private var mejor = -200f; private var cuando = 0L; private var vibra = Mem.b("rastreoVibra", true)
    init {
        cuerpo.setPadding(0, 0, 0, 0); cuerpo.addView(v, medidas(TODO, 0, 1f)); v.que = que
        cabeza.addView(c.icono(R.drawable.ic_puntos, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Opciones"; tocable(0, 24) { Hoja(c, "Frío o caliente") { addView(c.interruptor("Vibrar", "Más rápido y más fuerte conforme te acercas.", vibra) { x -> vibra = x; Mem.pon("rastreoVibra", x) }); addView(c.opcion(R.drawable.ic_antes, "Empezar de cero", "Olvida el mejor lugar") { it.dismiss(); mejor = -200f; lados.borrar(); v.flecha = null }) } } }, medidas(dp(48), dp(48), der = dp(8)))
    }
    override fun alMostrar() { viva = true; keepScreenOn = true; rumbo.empezar(); aire.empezar(); Azul.empezar(context); Oido.empezar(); removeCallbacks(late); post(late) }
    override fun alOcultar() { viva = false; keepScreenOn = false; rumbo.parar(); aire.parar(); Azul.parar(); removeCallbacks(late) }
    private val late = object : Runnable { override fun run() {
        if (!viva) return; val d = lee(); if (d < 0) { suave = if (suave.isNaN()) d.toFloat() else suave + (d - suave) * .3f; mejor = maxOf(mejor, suave); lados.mas(rumbo.rumbo, d); v.flecha = lados.hacia()?.takeIf { it.seguro > .4f }?.rumbo }
        val k = if (suave.isNaN()) 0f else ((suave + 90) / 52f).coerceIn(0f, 1f); v.poner(k, if (suave.isNaN()) null else suave.toInt(), mejor.takeIf { it > -199 }?.toInt()); val t = android.os.SystemClock.elapsedRealtime()
        if (vibra && !suave.isNaN() && t - cuando > 1300 - 1130 * k) { cuando = t; golpe((30 + 40 * k).toLong(), (50 + 200 * k).toInt()) }
        postDelayed(this, 110)
    } }
    private fun golpe(ms: Long, f: Int) { runCatching { (if (android.os.Build.VERSION.SDK_INT >= 31) context.getSystemService(android.os.VibratorManager::class.java).defaultVibrator else @Suppress("DEPRECATION") context.getSystemService(android.os.Vibrator::class.java)).vibrate(android.os.VibrationEffect.createOneShot(ms, f.coerceIn(1, 255))) } }
}
@SuppressLint("ViewConstructor")
class CalorView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var k = 0f; private var visto = 0f; private var dbm: Int? = null; private var tope: Int? = null; var que = ""; @Volatile var rumbo = 0f; @Volatile var flecha: Float? = null; private var fase = 0f; private var antes = 0L; private val medio = Typeface.create("sans-serif-medium", Typeface.NORMAL); private val f = android.graphics.Path()
    init { contentDescription = "Qué tan cerca estás" }
    fun poner(x: Float, d: Int?, m: Int?) { k = x; dbm = d; tope = m; postInvalidateOnAnimation() }
    private fun mezcla(a: Int, b: Int, q: Float): Int { var r = 255 shl 24; for (s in intArrayOf(16, 8, 0)) r = r or (((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * q).toInt() shl s); return r }
    private fun color(x: Float) = when { x < .35f -> mezcla(0x3E7BFF, 0x2FD8C4, x / .35f); x < .7f -> mezcla(0x2FD8C4, 0xF5B83D, (x - .35f) / .35f); else -> mezcla(0xF5B83D, 0xFF4B3A, (x - .7f) / .3f) }
    override fun onDraw(cv: Canvas) {
        val t = android.os.SystemClock.uptimeMillis(); val dt = ((t - antes).coerceIn(0, 60)) / 1000f; antes = t; visto += (k - visto) * (1 - Math.exp(-dt * 6.0)).toFloat(); fase = (fase + dt * (.35f + 1.9f * visto)) % 1f; val w = width / 2f; val h = height * .44f; val r = minOf(width, height) * .24f; val col = color(visto)
        p.style = Paint.Style.FILL; for (i in 0..3) { val q = (i + fase) / 4f; p.color = col; p.alpha = ((1 - q) * 90).toInt(); cv.drawCircle(w, h, r * (1 + q * 1.25f), p) }; p.color = col; p.alpha = 255; cv.drawCircle(w, h, r, p)
        flecha?.let { g -> cv.save(); cv.rotate(Math.toDegrees((g - rumbo).toDouble()).toFloat(), w, h); f.reset(); f.moveTo(w, h - r * 1.42f); f.lineTo(w - r * .2f, h - r * 1.12f); f.lineTo(w + r * .2f, h - r * 1.12f); f.close(); p.color = 0xFFFFFFFF.toInt(); cv.drawPath(f, p); cv.restore() }
        p.typeface = medio; p.textAlign = Paint.Align.CENTER; p.color = 0xFF07100A.toInt(); p.textSize = r * .30f; cv.drawText(if (dbm == null) "Sin señal" else when { visto > .85f -> "¡Quema!"; visto > .66f -> "Caliente"; visto > .45f -> "Tibio"; visto > .22f -> "Frío"; else -> "Helado" }, w, h + r * .05f, p); p.textSize = r * .17f; if (dbm != null) cv.drawText("$dbm dBm", w, h + r * .34f, p)
        p.color = Color.TEXTO; p.textSize = resources.displayMetrics.scaledDensity * 20f; val b = height * .84f; cv.drawText(que, w, b, p); p.color = Color.SUAVE; p.textSize = resources.displayMetrics.scaledDensity * 15f
        val m = tope; val d = dbm; cv.drawText(if (d == null) "Conecta el adaptador, el Wi-Fi o el Bluetooth" else if (m != null && d >= m - 1) "Este es el mejor lugar hasta ahora" else "El mejor lugar tenía $m dBm", w, b + dp(26), p); if (flecha == null && d != null) cv.drawText("Da una vuelta despacio para saber de qué lado", w, b + dp(50), p)
        postInvalidateOnAnimation()
    }
}
