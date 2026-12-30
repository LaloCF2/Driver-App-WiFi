package com.lalocf.wifidriver.ui

import android.app.TimePickerDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Resultado
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

private val ES = Locale("es", "MX")
private val DIAS = listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")

// ------------------------------------------------------------------ 20 o 40 MHz
/** Dice por qué el canal va en 20 o en 40 MHz y qué se puede hacer, con lo que anuncian el router y los vecinos. */
class AnchoPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "20 o 40 MHz", casa, 2000) {
    private class Caso(val titulo: String, val texto: String, val bien: Boolean, val pasos: List<String> = emptyList(), val estorban: List<Red> = emptyList(), val lugar: Ancho.Lugar? = null, val arreglar: Boolean = false)
    private val num = c.texto("", 56f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; includeFontPadding = false }; private val tit = c.texto("", 18f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val l = c.columna(); private var visto = ""; private val b: TextView
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(16))); cuerpo.addView(tit, medidas(TODO, JUSTO, arriba = dp(8))); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(16)))
        b = c.boton("Revisar otra vez", true) { revisar() }; cuerpo.addView(b, medidas(TODO, dp(52), arriba = dp(16)))
        cuerpo.addView(c.boton("Abrir la página del módem") { conCandado(c) { Motor.estado.ip?.let { abrirWeb(c, "http://${Ip.texto(it.puerta)}/") } } }, medidas(TODO, dp(52), arriba = dp(10)))
        seccion("Qué quiere decir 20/40 MHz"); parrafo("Es automático: el módem usa 40 cuando cree que hay lugar y se queda en 20 cuando escucha vecinos cerca de su canal. No es una falla, lo manda la norma del Wi-Fi en 2.4 GHz. El adaptador no puede obligarlo: el ancho lo decide el módem.")
    }
    /** Un rato de pings al router: sin paquetes no hay con qué saber en qué ancho llegan. Van grandes porque el driver no cuenta los chicos. */
    private fun mover() { val ip = Motor.estado.ip ?: return; if (Motor.estado.fase == Fase.EN_LINEA) thread(name = "ancho") { com.lalocf.wifidriver.red.Medir.ping(Ip.texto(ip.puerta), 60, 120, peso = 1200) { viva } } }
    override fun alMostrar() { Motor.mirar(true); super.alMostrar(); mover(); if (Motor.encendido && Motor.estado.antenas.isEmpty()) revisar() }
    override fun alOcultar() { Motor.mirar(false); super.alOcultar() }
    private fun revisar() {
        if (!Motor.encendido) return
        b.text = "Escuchando…"; mover(); if (Motor.estado.fase == Fase.EN_LINEA) Motor.mirarRouter(); postDelayed({ Motor.buscar() }, 1500); postDelayed({ b.text = "Revisar otra vez"; visto = ""; if (viva) latido() }, 7000)
    }
    private fun caso(): Caso {
        val e = Motor.estado; val i = Motor.informacion(); val m40 = i["en40"]?.toIntOrNull(); val n40 = m40 ?: 0; val f = e.frecuencia
        val mia = i["bssid"]; val vecinos = e.antenas.filter { it.bssid != mia && it.frecuencia < 3000 }; val yo = e.antenas.firstOrNull { it.bssid == mia }; val canal = canalDe(f)
        if (f > 3000) return Caso("En 5 GHz", "En 5 GHz casi no hay vecinos y el router usa el ancho que quiera. Este adaptador llega a 40 MHz.", e.ancho >= 40)
        val ofrece = i["ancho_router"] == "40"
        if (Ajustes.solo20) return Caso("La app está puesta en 20 MHz", "En Ajustes escogiste 20 MHz, o lo dejó así el afinador porque dio mejor." + if (ofrece) " Tu módem ofrece 40 en este momento." else "", false, arreglar = true)
        if (n40 >= 40) return Caso("Vas en 40 MHz", "$n40 de cada 100 paquetes llegan con el canal ancho. No hay nada que mejorar aquí.", true)
        if (ofrece && m40 == null) return Caso("Tu módem ofrece 40 MHz", "Estoy midiendo si de verdad los usa. Tarda unos segundos.", e.ancho >= 40)
        if (ofrece) return Caso("Tu módem ofrece 40, pero te manda casi todo en 20", "Eso pasa cuando la señal no alcanza para el canal ancho: con 20 MHz llega más firme. Tienes ${e.senal} dBm.", false, listOf("Acerca el adaptador al módem o ponlo a la vista, sin paredes en medio.", "Levanta las dos antenas y usa un cable corto para alejarlo del teléfono."))
        if (i["puede40"] != "1") return Caso("Tu módem no está anunciando 40 MHz", "Aunque en su página diga 20/40, al aire dice que solo sabe usar 20. El adaptador sí puede con 40.", false, listOf("En su página pon el modo Wi-Fi en «b/g/n» o «n», no en «b/g».", "Usa seguridad WPA2 con AES. Con TKIP o WEP muchos módems apagan los 40 MHz.", "Guarda y reinicia el módem: varios no hacen caso hasta que se reinician.", "Si tiene ahorro de energía del Wi-Fi, apágalo. Algunos portátiles se limitan a 20 con batería."))
        val lugar = Ancho.lugares(vecinos).firstOrNull(); val aqui = maxOf(1, canal).let { k -> listOfNotNull(if (k <= 9) Ancho.estorban(k, true, vecinos) else null, if (k >= 5) Ancho.estorban(k, false, vecinos) else null).minByOrNull { it.size } ?: emptyList() }
        if (yo?.noTolera40 == true || i["no_tolera40"] == "1") return Caso("Un aparato pide que nadie use 40 MHz", "Tu módem está avisando que hay un equipo cercano que no lo tolera, y la norma lo obliga a quedarse en 20.", false, listOf("Desconecta por un rato los aparatos viejos de tu red y revisa otra vez.", "Si sigue igual, el aparato es de un vecino y no se puede cambiar."), aqui)
        if (aqui.isNotEmpty()) {
            val libre = lugar?.takeIf { it.estorban.isEmpty() }
            return Caso("Tus vecinos lo tienen en 20", "Tu módem sabe usar 40, pero en el canal $canal ${if (aqui.size == 1) "hay 1 red que estorba" else "hay ${aqui.size} redes que estorban"} y por eso se queda en 20.", false, listOfNotNull(
                if (libre != null) "En la página del módem cambia el canal de automático a ${libre.canal}: ahí cabe un canal de 40 sin nadie encima." else "No hay ningún lugar libre para 40 MHz en este momento: hay redes en todos los canales.",
                "Si tu módem tiene «Coexistencia 20/40» o «20/40 Coexistence», apagarla hace que use 40 aunque haya vecinos. Puede ir más rápido o más inestable: mídelo después con Afinar velocidad.",
                if (libre == null) "Con tantos vecinos, 20 MHz suele ser más parejo para jugar." else null), aqui, lugar)
        }
        return Caso("Tu módem sabe, pero sigue en 20", "No veo vecinos que lo obliguen. Muchos módems solo revisan si hay lugar al encender.", false, listOf("Reinicia el módem y vuelve a revisar.", "Si sigue en 20, fija el canal en ${lugar?.canal ?: 1} en vez de automático y reinícialo otra vez."), lugar = lugar)
    }
    override fun latido() {
        val e = Motor.estado
        if (e.fase != Fase.EN_LINEA) { num.text = "—"; tit.text = "Conéctate con el adaptador"; l.vaciar(); visto = ""; return }
        val x = caso(); num.text = if (x.titulo == "Vas en 40 MHz") "40 MHz" else if (x.bien && e.ancho > 0) "${e.ancho} MHz" else if (e.frecuencia < 3000) "20 MHz" else "${e.ancho.coerceAtLeast(20)} MHz"; num.setTextColor(if (x.bien) Color.BIEN else Color.TEXTO); tit.text = x.titulo
        val k = x.titulo + x.texto + x.estorban.joinToString { it.bssid } + x.lugar?.canal; if (k == visto) return
        visto = k; l.vaciar()
        l.addView(context.texto(x.texto, 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.18f); gravity = Gravity.CENTER })
        if (x.arreglar) l.addView(context.boton("Usar 40 MHz") { conCandado(context) { Ajustes.solo20 = false; Ajustes.aplicar(); DriverService.actual?.reiniciarPorAjustes(); casa.cerrar() } }, medidas(TODO, dp(50), arriba = dp(14)))
        if (x.pasos.isNotEmpty()) l.addView(context.tarjeta { addView(context.texto("Qué puedes hacer", 15f, Color.TEXTO, true).apply { setPadding(dp(18), dp(8), dp(18), dp(4)) })
            x.pasos.forEachIndexed { n, p -> addView(context.fila { gravity = Gravity.TOP; setPadding(dp(18), dp(8), dp(18), dp(8)); addView(context.texto("${n + 1}", 15f, Color.VERDE, true), medidas(dp(22), JUSTO)); addView(context.texto(p, 15f).apply { setLineSpacing(0f, 1.15f) }, medidas(0, JUSTO, 1f)) }) } }, medidas(TODO, JUSTO, arriba = dp(16)))
        if (x.estorban.isNotEmpty()) l.addView(context.tarjeta { addView(context.texto("Los que estorban", 15f, Color.TEXTO, true).apply { setPadding(dp(18), dp(8), dp(18), dp(4)) }); x.estorban.sortedByDescending { it.senal }.take(8).forEach { r -> addView(context.renglon(r.nombre.ifEmpty { "Red oculta" }, "canal ${r.canal} · ${r.senal} dBm")) } }, medidas(TODO, JUSTO, arriba = dp(10)))
        ganancia()?.let { t -> if (!x.bien) l.addView(context.texto(t, 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4), der = dp(4))) }
        l.entrar()
    }
    /** Si el internet da menos de lo que ya aguanta el enlace de 20 MHz, el canal ancho no se notaría. */
    private fun ganancia(): String? {
        val r = Resultado.guardados().firstOrNull { it.red.startsWith("Adaptador") } ?: return "Haz una prueba de velocidad con el adaptador y aquí te digo si 40 MHz te daría más."
        val aguanta = Motor.estado.mbps * .55f; if (aguanta < 5) return null
        return if (r.bajada < aguanta * .7f) "Tu última prueba dio ${mbps(r.bajada)} Mbps y este enlace aguanta como ${aguanta.toInt()} aun en 20 MHz. El tope lo pone tu internet, así que con 40 casi no notarías cambio." else "Tu última prueba dio ${mbps(r.bajada)} Mbps, cerca de lo que aguanta este enlace en 20 MHz. Con 40 sí podrías ganar velocidad."
    }
}

// ------------------------------------------------------------------ Lo que hizo sola
class DiarioPagina(c: Context, casa: Anfitrion) : Pagina(c, "Lo que hizo la app", casa::cerrar) {
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    private fun armar() {
        val c = context; parrafo("Aquí queda lo que notó o arregló por su cuenta.", 4)
        tarjeta(12) {
            addView(c.interruptor("Se arregla sola", "Si el DNS falla pone otro, y si el router deja de contestar vuelve a entrar.", Medico.activo) { Medico.activo = it })
            if (Sabe.temperatura) addView(c.interruptor("Cuidar del calor", "Baja la potencia cuando el adaptador pasa de 80 °C, antes de que se trabe.", Calor.cuidar) { Calor.cuidar = it })
        }
        if (Calor.grados > 0) tarjeta(10) { addView(c.renglon("Temperatura ahora", "${Calor.grados} °C" + if (Calor.db > 0) " · potencia bajada" else "", if (Calor.grados < 72) Color.BIEN else if (Calor.grados < 86) Color.AMBAR else Color.ROJO)) }
        val n = Diario.notas(); if (n.isEmpty()) { seccion("Sin novedades"); parrafo("Todavía no ha tenido que hacer nada."); return }
        val f = SimpleDateFormat("h:mm a", ES); val d = SimpleDateFormat("EEEE d 'de' MMMM", ES)
        n.take(80).groupBy { d.format(Date(it.cuando)) }.forEach { (dia, l) -> seccion(dia.replaceFirstChar { it.uppercase() }); tarjeta { l.forEach { x -> addView(c.fila {
            gravity = Gravity.TOP; setPadding(dp(16), dp(10), dp(18), dp(10)); val (ic, col) = when (x.tipo) { Diario.ARREGLO -> R.drawable.ic_herramientas to Color.BIEN; Diario.JUEGO -> R.drawable.ic_juego to Color.VERDE; Diario.CALOR -> R.drawable.ic_calor to Color.AMBAR; Diario.VUELO -> R.drawable.ic_cohete to Color.VERDE; else -> R.drawable.ic_info to Color.SUAVE }
            addView(c.icono(ic, col, 20), medidas(dp(20), dp(20), arriba = dp(1), der = dp(12))); addView(c.columna { addView(c.texto(x.texto, 15f).apply { setLineSpacing(0f, 1.12f) }); addView(c.texto(f.format(Date(x.cuando)), 13f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(2))) }, medidas(0, JUSTO, 1f))
        }) } } }
        cuerpo.addView(c.boton("Borrar todo") { Diario.borrar(); alMostrar() }, medidas(TODO, dp(50), arriba = dp(16)))
    }
}

// ------------------------------------------------------------------ Horas buenas y malas
class HorasPagina(c: Context, casa: Anfitrion) : Pagina(c, "Horas buenas y malas", casa::cerrar) {
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    private fun armar() {
        val c = context; val d = Horas.dias; parrafo("Mide tu internet cada 5 minutos mientras usas el adaptador y encuentra a qué horas va mal.", 4)
        val det = c.texto("Toca un cuadro para ver esa hora.", 14f, Color.SUAVE).apply { minLines = 1; fontFeatureSettings = "tnum" }
        tarjeta(12) { setPadding(dp(12), dp(14), dp(14), dp(12)); addView(HorasView(c) { dia, h, x -> det.text = "${DIAS[dia]} ${hora(h * 60)}: " + if (x.n == 0) "sin medir" else "ping ${mseg(x.ping)}, se pierde ${"%.1f".format(x.perdida)} %" + if (x.nBaja > 0) ", ${mbps(x.baja)} Mbps" else "" }, medidas(TODO, dp(210))); addView(det, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4))) }
        val h = Horas.hallazgos(); seccion("Lo que se nota")
        if (h.isEmpty()) parrafo(if (d == 0) "Todavía no hay mediciones. Conecta el adaptador y deja que junte unos días." else "Lleva ${if (d == 1) "1 día" else "$d días"} midiendo. Con 3 días ya te digo algo seguro.")
        else tarjeta { h.forEach { t -> addView(c.texto(t, 15f).apply { setLineSpacing(0f, 1.15f); setPadding(dp(18), dp(9), dp(18), dp(9)) }) } }
        tarjeta(14) { addView(c.interruptor("Medir también la velocidad", "Una descarga corta cada hora. Gasta hasta 150 MB al día.", Horas.medirVelocidad) { Horas.medirVelocidad = it }) }
        if (d > 0) cuerpo.addView(c.boton("Empezar de cero") { Horas.borrar(); alMostrar() }, medidas(TODO, dp(50), arriba = dp(14)))
    }
}
private fun hora(m: Int): String { val h = m / 60; return "${if (h % 12 == 0) 12 else h % 12}${if (m % 60 == 0) "" else ":%02d".format(m % 60)} ${if (h < 12) "am" else "pm"}" }

/** Una semana en cuadritos: cada renglón un día, cada columna una hora. */
class HorasView(c: Context, private val tocar: (Int, Int, Horas.Celda) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.SUAVE; textSize = c.resources.displayMetrics.scaledDensity * 11f }; private val v = Horas.celdas().map { it }; private var sel = -1; private val izq = dp(30).toFloat(); private val pie = dp(18).toFloat()
    private val medio = v.filter { it.n > 0 }.map { it.ping }.sorted().let { if (it.isEmpty()) 40f else it[it.size / 2] }
    init { contentDescription = "Calidad del internet por día y hora" }
    private fun color(x: Horas.Celda): Int { if (x.n == 0) return Color.PIEZA_ALTA; val mal = ((x.ping - medio) / maxOf(medio, 25f)).coerceAtLeast(0f) + x.perdida / 8f; return if (mal < .5f) Color.BIEN else if (mal < 1.3f) Color.AMBAR else Color.ROJO }
    override fun onDraw(cv: Canvas) {
        val a = (width - izq) / 24; val h = (height - pie) / 7; val g = dp(1).toFloat()
        for (d in 0..6) { t.textAlign = Paint.Align.LEFT; cv.drawText(DIAS[d], 0f, d * h + h / 2 + t.textSize * .36f, t); for (k in 0..23) { val i = d * 24 + k; p.style = Paint.Style.FILL; p.color = color(v[i]); p.alpha = if (v[i].n == 0) 255 else (120 + 135 * minOf(v[i].n, 6) / 6); cv.drawRoundRect(izq + k * a + g, d * h + g * 2, izq + (k + 1) * a - g, (d + 1) * h - g * 2, g * 3, g * 3, p)
            if (i == sel) { p.style = Paint.Style.STROKE; p.strokeWidth = g * 2; p.color = Color.TEXTO; cv.drawRoundRect(izq + k * a, d * h + g, izq + (k + 1) * a, (d + 1) * h - g, g * 4, g * 4, p) } } }
        t.textAlign = Paint.Align.CENTER; for (k in listOf(0, 6, 12, 18)) cv.drawText(hora(k * 60), (izq + (k + .5f) * a).coerceAtLeast(izq + t.measureText("12 am") / 2), height - dp(3).toFloat(), t)
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_DOWN && e.actionMasked != MotionEvent.ACTION_MOVE) return true
        val k = ((e.x - izq) / ((width - izq) / 24)).toInt(); val d = (e.y / ((height - pie) / 7)).toInt(); if (k !in 0..23 || d !in 0..6 || e.x < izq) return true
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
        if (sel != d * 24 + k) { sel = d * 24 + k; invalidate(); tocar(d, k, v[sel]) }; return true
    }
}

// ------------------------------------------------------------------ Horarios
class HorariosPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Horarios", casa::cerrar) {
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    private fun armar() {
        val c = context; parrafo("Deja una app sin internet, o frenada, a ciertas horas. Por ejemplo, TikTok de 11 pm a 7 am. Cuenta mientras uses el adaptador.", 4)
        val l = Horarios.reglas
        if (l.isNotEmpty()) tarjeta(14) { l.forEachIndexed { i, r -> val a = runCatching { c.packageManager.getApplicationInfo(r.paquete, 0) }.getOrNull(); val v = a?.let { Apps.vista(c, it) }; addView(c.fila {
            setPadding(dp(16), dp(10), dp(12), dp(10)); minimumHeight = dp(64); tocable(0, 14) { editar(r, v?.nombre ?: r.paquete, i) }; addView(iconoApp(c, v?.icono), medidas(dp(34), dp(34), der = dp(14)))
            addView(c.columna { addView(c.texto(v?.nombre ?: "App desinstalada", 16f, Color.TEXTO, true)); addView(c.texto("${hora(r.desde)} a ${hora(r.hasta)} · ${dias(r.dias)}", 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f, der = dp(8)))
            addView(c.texto(if (r.modo == Filtro.BLOQUEO) "Sin internet" else "Frenada", 13f, if (!r.ahora()) Color.SUAVE else if (r.modo == Filtro.BLOQUEO) Color.ROJO else Color.AMBAR, r.ahora()))
        }) } }
        cuerpo.addView(c.boton("Agregar un horario", true) { casa.abrir(UnaApp(c, casa, "¿A qué app?") { i, v -> editar(Regla(i.packageName, 23 * 60, 7 * 60, 127, Filtro.BLOQUEO), v.nombre, -1) }) }, medidas(TODO, dp(52), arriba = dp(16)))
    }
    private fun dias(b: Int) = when (b) { 127 -> "todos los días"; 31 -> "lunes a viernes"; 96 -> "fin de semana"; else -> DIAS.filterIndexed { i, _ -> b shr i and 1 == 1 }.joinToString(", ") { it.lowercase() } }
    private fun editar(r: Regla, nombre: String, i: Int) { Hoja(context, nombre) { h ->
        val c = context; var de = r.desde; var a = r.hasta; var d = r.dias; var m = r.modo
        fun reloj(t: String, m0: () -> Int, f: (Int) -> Unit) = c.columna { background = null; val v = c.texto(hora(m0()), 22f, Color.VERDE, true); setPadding(dp(16), dp(10), dp(16), dp(10)); tocable(Color.FONDO, 16) { TimePickerDialog(c, android.R.style.Theme_Material_Dialog, { _, x, y -> f(x * 60 + y); v.text = hora(m0()) }, m0() / 60, m0() % 60, false).show() }; addView(c.texto(t, 13f, Color.SUAVE)); addView(v) }
        addView(c.fila { addView(reloj("Desde", { de }) { de = it }, medidas(0, JUSTO, 1f, der = dp(5))); addView(reloj("Hasta", { a }) { a = it }, medidas(0, JUSTO, 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(16)))
        addView(c.fila { DIAS.forEachIndexed { k, n -> val t = c.texto(n.take(1), 15f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; contentDescription = n }
            fun pinta() { val si = d shr k and 1 == 1; t.setTextColor(if (si) Color.VERDE_TINTA else Color.SUAVE); t.isSelected = si; t.tocable(if (si) Color.VERDE else Color.FONDO, 20) { d = d xor (1 shl k); pinta() } }
            pinta(); addView(t, medidas(0, dp(40), 1f, izq = dp(2), der = dp(2))) } }, medidas(TODO, JUSTO, arriba = dp(12)))
        addView(Segmentos(c, listOf("Frenada", "Sin internet"), if (m == Filtro.BLOQUEO) 1 else 0) { m = if (it == 1) Filtro.BLOQUEO else Filtro.FRENO }, medidas(TODO, JUSTO, arriba = dp(12)))
        addView(c.boton("Guardar", true) {
            if (d == 0) Toast.makeText(c, "Escoge al menos un día", Toast.LENGTH_SHORT).show() else if (de == a) Toast.makeText(c, "Las dos horas son iguales", Toast.LENGTH_SHORT).show()
            else { val n = Regla(r.paquete, de, a, d, m); Horarios.reglas = Horarios.reglas.toMutableList().apply { if (i in indices) set(i, n) else add(n) }; h.dismiss(); alMostrar() }
        }, medidas(TODO, dp(52), arriba = dp(18)))
        if (i >= 0) addView(c.boton("Quitar") { Horarios.reglas = Horarios.reglas.filterIndexed { k, _ -> k != i }; h.dismiss(); alMostrar() }, medidas(TODO, dp(50), arriba = dp(8)))
    } }
}

// ------------------------------------------------------------------ A dónde se conecta una app
class DestinosPagina(c: Context, casa: Anfitrion, private val uid: Int, private val nombre: String) : PaginaViva(c, nombre, casa, 2000) {
    private val l = c.columna(); private val sub: TextView; private var visto = ""
    init { sub = parrafo("", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); parrafo("Cuenta desde que se encendió el adaptador. Un número en vez de un nombre es una conexión directa, común en juegos y llamadas.", 12).textSize = 14f }
    override fun latido() { thread {
        val v = Motor.destinos(uid).sortedByDescending { it.bajada + it.subida }; post {
            if (!viva) return@post
            sub.text = if (v.isEmpty()) "Todavía no se conecta a nada. Úsala un momento y regresa." else "Se ha conectado a ${if (v.size == 1) "1 sitio" else "${v.size} sitios"}."
            val k = v.take(60).joinToString { it.sitio + tamano(it.bajada + it.subida) + it.hace / 10 }; if (k == visto) return@post
            visto = k; l.vaciar(); if (v.isEmpty()) return@post
            val mas = v.maxOf { it.bajada + it.subida }.coerceAtLeast(1)
            l.addView(context.tarjeta { v.take(60).forEach { d -> addView(context.columna {
                setPadding(dp(18), dp(10), dp(18), dp(10)); if (d.sitio.any(Char::isLetter)) tocable(0, 14) { preguntar(d.sitio) }
                addView(context.fila { addView(context.texto(d.sitio, 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, medidas(0, JUSTO, 1f, der = dp(8))); addView(context.texto(tamano(d.bajada + d.subida), 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }) })
                addView(BarraUso(context).apply { poner((d.bajada + d.subida) / mas.toFloat(), if (d.enLista) Color.AMBAR else Color.VERDE) }, medidas(TODO, dp(3), arriba = dp(6)))
                addView(context.texto((if (d.hace < 5) "ahora" else "hace ${tiempo(d.hace)}") + if (d.enLista) " · está en tus listas" else "", 13f, if (d.enLista) Color.AMBAR else Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(3)))
            }) } })
        }
    } }
    private fun preguntar(s: String) { Hoja(context, "¿Bloquear este sitio?") { h ->
        addView(context.texto(s, 16f, Color.VERDE), medidas(TODO, JUSTO, arriba = dp(8))); addView(context.texto("Se bloquea para todas las apps. Si algo deja de funcionar, quítalo en Bloqueo de anuncios › Tus sitios.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6)))
        addView(context.boton("Bloquear", true) { Filtro.permitidos -= s; Filtro.bloqueados += s; h.dismiss(); Toast.makeText(context, "Bloqueado", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(52), arriba = dp(18))); addView(context.boton("Cancelar") { h.dismiss() }, medidas(TODO, dp(50), arriba = dp(8)))
    } }
}

// ------------------------------------------------------------------ Apariencia
class AparienciaPagina(c: Context, casa: Anfitrion) : Pagina(c, "Apariencia", casa::cerrar) {
    /** Una bolita con su nombre para los lectores de pantalla. */
    private fun bola(n: String, col: Int, si: Boolean, borde: Int = 0, f: () -> Unit) = android.widget.FrameLayout(context).apply { contentDescription = n; isSelected = si; addView(View(context).apply { background = placa(col, dp(20).toFloat(), borde, dp(1)) }, android.widget.FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER)); if (si) addView(View(context).apply { background = placa(0, dp(24).toFloat(), Color.TEXTO, dp(2)) }, android.widget.FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER)); tocable(0, 24) { f() } }
    private fun arcoiris(c0: Int, que: String, f: (Int) -> Unit) = context.fila { val m = View(context).apply { background = placa(c0, dp(14).toFloat()) }
        addView(SeekBar(context).apply { max = 359; progress = Tema.matiz(c0).toInt(); splitTrack = false; contentDescription = que; thumbTintList = ColorStateList.valueOf(Color.TEXTO); progressDrawable = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, IntArray(13) { Tema.deMatiz(it * 30f) }).apply { cornerRadius = dp(6).toFloat(); setSize(-1, dp(12)) }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar, v: Int, yo: Boolean) { m.background = placa(Tema.deMatiz(v.toFloat()), dp(14).toFloat()) }; override fun onStartTrackingTouch(s: SeekBar) {}; override fun onStopTrackingTouch(s: SeekBar) = f(Tema.deMatiz(s.progress.toFloat())) }) }, medidas(0, dp(48), 1f)); addView(m, medidas(dp(28), dp(28), izq = dp(6))) }
    /** Un tema en chiquito: su fondo, una gráfica con sus dos colores y su nombre. */
    private fun muestra(t: Tema.Completo, casa: Anfitrion, mio: Boolean) = context.columna { val f = Tema.tonos(t.fondo, t.color); val si = Tema.es(t); contentDescription = "Tema ${t.nombre}"; isSelected = si; setPadding(dp(12), dp(12), dp(12), dp(10)); addView(MuestraView(context, t, f), medidas(TODO, dp(54))); addView(context.texto(t.nombre, 14f, Color.TEXTO, si).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(TODO, JUSTO, arriba = dp(8)))
        tocable(f[1], 18, if (si) t.color else f[3]) { Tema.poner(t); casa.repintar() }; if (mio) setOnLongClickListener { Hoja(context, "¿Quitar «${t.nombre}»?") { h -> addView(context.boton("Quitarlo", true) { h.dismiss(); Tema.mios = Tema.mios.filter { it.nombre != t.nombre }; casa.repintar() }, medidas(TODO, dp(50), arriba = dp(14))); addView(context.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) }; true } }
    private fun rejilla(v: List<Tema.Completo>, casa: Anfitrion, mios: Boolean) { val por = if (resources.configuration.screenWidthDp >= 600) 4 else 2; v.chunked(por).forEach { q -> cuerpo.addView(context.fila { q.forEachIndexed { i, t -> addView(muestra(t, casa, mios), medidas(0, JUSTO, 1f, izq = if (i == 0) 0 else dp(5), der = if (i == por - 1) 0 else dp(5))) }; repeat(por - q.size) { addView(View(context), medidas(0, 1, 1f, izq = dp(5), der = dp(5))) } }, medidas(TODO, JUSTO, abajo = dp(10))) } }
    init {
        parrafo("Cambian toda la app, las gráficas y la luz del adaptador dibujado.", 4)
        seccion("Temas"); rejilla(Tema.listos, casa, false)
        val mios = Tema.mios; if (mios.isNotEmpty()) { seccion("Los tuyos"); rejilla(mios, casa, true); parrafo("Deja el dedo sobre uno para quitarlo.").textSize = 14f }
        seccion("Color principal"); tarjeta { setPadding(dp(14), dp(16), dp(14), dp(12)); addView(c.fila { Tema.acentos.forEach { (n, col) -> addView(bola(n, col, Tema.color == col) { Tema.color = col; casa.repintar() }, medidas(0, dp(48), 1f)) } }); addView(arcoiris(Tema.color, "Tono del color") { Tema.color = it; casa.repintar() }, medidas(TODO, JUSTO, arriba = dp(8))) }
        seccion("Color de la subida"); tarjeta { setPadding(dp(14), dp(14), dp(14), dp(12)); addView(c.fila { addView(bola("Subida automática", Tema.pareja(Tema.color, 0), Tema.otro == 0) { Tema.otro = 0; casa.repintar() }, medidas(dp(52), dp(48))); addView(arcoiris(PALETA[0], "Tono de la subida") { Tema.otro = it; casa.repintar() }, medidas(0, JUSTO, 1f, izq = dp(6))) }); addView(c.texto("La bolita escoge sola uno que combine.", 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(4), izq = dp(4))) }
        seccion("Fondo"); tarjeta { setPadding(dp(14), dp(14), dp(14), dp(12)); Tema.fondos.withIndex().chunked(4).forEach { q -> addView(c.fila { q.forEach { (i, f) -> val k = Tema.tonos(i); addView(c.columna { gravity = Gravity.CENTER_HORIZONTAL; addView(bola(f.nombre, k[1], Tema.fondo == i, k[3].let { if (i == 1) 0xFF3A403C.toInt() else it }) { Tema.fondo = i; casa.repintar() }, medidas(dp(52), dp(48))); addView(c.texto(f.nombre, 12f, if (Tema.fondo == i) Color.TEXTO else Color.SUAVE).apply { gravity = Gravity.CENTER; maxLines = 1; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }, medidas(TODO, JUSTO, abajo = dp(8))) }, medidas(0, JUSTO, 1f)) } }) }; addView(c.texto("El negro puro apaga los pixeles en pantallas AMOLED y gasta menos pila.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.12f) }, medidas(TODO, JUSTO, arriba = dp(4), izq = dp(4))) }
        if ((Tema.listos + mios).none(Tema::es)) cuerpo.addView(c.boton("Guardar esta combinación", true) { Hoja(c, "¿Cómo le ponemos?", true) { h -> val n = c.campo("Mi tema"); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(c.boton("Guardar", true) { val s = n.text.toString().trim().take(20).ifEmpty { "Mi tema" }; Tema.mios = listOf(Tema.Completo(s, Tema.color, Tema.fondo, Tema.otro)) + Tema.mios.filter { it.nombre != s }; h.dismiss(); casa.repintar() }, medidas(TODO, dp(52), arriba = dp(14))) } }, medidas(TODO, dp(52), arriba = dp(16)))
        seccion("Movimiento y sonido"); tarjeta {
            addView(c.opcion(R.drawable.ic_antena, "Icono y entrada", "El icono de la app y la animación al abrirla") { casa.abrir(IconosPagina(c, casa)) })
            addView(c.interruptor("Animación al conectar", "Una onda sale del adaptador cuando entra a la red.", Mem.b("ondaConectar", true)) { Mem.pon("ondaConectar", it) })
            addView(c.interruptor("Vibrar al conectar", "Dos toques suaves.", Mem.b("vibrarConectar", true)) { Mem.pon("vibrarConectar", it); if (it) vibrarSuave(c) })
            addView(c.interruptor("Sonidos suaves", "Al conectar, al desconectar y al terminar una descarga. Respeta el modo silencio.", Sonido.puesto) { Sonido.puesto = it; if (it) Sonido.tocar(c, Sonido.CONECTAR, true) })
            addView(c.interruptor("Cielo en el dibujo 3D", "Amanece, atardece y salen las estrellas según la hora.", Mem.b("cielo3d", true)) { Mem.pon("cielo3d", it) })
            addView(c.interruptor("Clima de verdad en el cielo", "Si afuera llueve, llueve en el dibujo. Le pregunta a open-meteo.com con tu zona, no con tu ubicación exacta.", Clima.activo) { si -> Clima.activo = si; if (si) casa.permisos(android.Manifest.permission.ACCESS_COARSE_LOCATION) { if (Zona.leer(c) == null) Toast.makeText(c, "Prende la ubicación un momento para saber tu zona", Toast.LENGTH_LONG).show(); Clima.revisar(c) } })
            addView(c.opcion(R.drawable.ic_modem, "¿Qué módem es?", "Escoge el dibujo del tuyo") { casa.abrir(ModeloPagina(c, casa)) })
            addView(c.opcion(R.drawable.ic_paleta, "Tu módem a tu gusto", "Color, luces y cuántas antenas") { casa.abrir(GustoPagina(c, Motor.estado.red.ifEmpty { Donde.nombre() }, casa)) })
            addView(c.interruptor("Tu módem en el dibujo 3D", "Aparece junto al adaptador, con los datos viajando entre los dos.", Mem.b("modem3d", true)) { Mem.pon("modem3d", it) })
        }
    }
}
private class MuestraView(c: Context, private val t: Tema.Completo, private val f: IntArray) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) { val r = dp(10).toFloat(); p.style = Paint.Style.FILL; p.color = f[0]; cv.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p); val v = floatArrayOf(.35f, .55f, .42f, .8f, .62f, .95f, .7f); val a = (width - dp(20)) / v.size.toFloat(); v.forEachIndexed { i, x -> val h = (height - dp(16)) * x; p.color = if (i % 3 == 1) Tema.pareja(t.color, t.otro) else t.color; cv.drawRoundRect(dp(10) + i * a + a * .18f, height - dp(8) - h, dp(10) + (i + 1) * a - a * .18f, height - dp(8).toFloat(), dp(3).toFloat(), dp(3).toFloat(), p) } }
}
fun vibrarSuave(c: Context) { runCatching {
    val v = if (android.os.Build.VERSION.SDK_INT >= 31) c.getSystemService(android.os.VibratorManager::class.java).defaultVibrator else c.getSystemService(android.os.Vibrator::class.java)
    v.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 16, 110, 26), intArrayOf(0, 70, 0, 130), -1))
} }

/** La onda que sale del adaptador al conectarse. Se pinta encima del dibujo, sin tocarlo, y se va sola. */
class OndaView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var t = 1f; private val azar = java.util.Random(7); private val chispas = List(18) { Triple(azar.nextFloat() * 6.283f, .5f + azar.nextFloat() * .6f, 1.5f + azar.nextFloat() * 2.5f) }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; visibility = GONE }
    fun salir() {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return
        visibility = VISIBLE; android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 1500; interpolator = android.view.animation.LinearInterpolator(); addUpdateListener { t = it.animatedValue as Float; invalidate(); if (t >= 1f) visibility = GONE }; start() }
    }
    override fun onDraw(cv: Canvas) {
        val cx = width / 2f; val cy = height * .5f; val r = minOf(width, height) * .95f; val col = Color.VERDE and 0xFFFFFF; fun sale(x: Float) = 1 - (1 - x) * (1 - x) * (1 - x)
        p.style = Paint.Style.STROKE
        for (k in 0..2) { val x = ((t - k * .13f) / .72f); if (x <= 0 || x >= 1) continue; val q = sale(x); p.strokeWidth = dp(5) * (1 - q) + 1f; p.color = col or ((((1 - x) * .55f) * 255).toInt() shl 24); cv.drawCircle(cx, cy, r * (.18f + .82f * q), p) }
        p.style = Paint.Style.FILL
        val x = (t / .85f).coerceAtMost(1f); val q = sale(x); for ((a, d, g) in chispas) { p.color = col or (((1 - x) * 230).toInt() shl 24); cv.drawCircle(cx + kotlin.math.cos(a) * r * d * (.2f + .8f * q), cy + kotlin.math.sin(a) * r * d * (.2f + .8f * q), dp(1) * g * (1 - x * .5f), p) }
    }
}
