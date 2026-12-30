package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.motor.Examen.Como
import com.lalocf.wifidriver.red.Pareja
import com.lalocf.wifidriver.red.Respaldo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** El chip visto desde arriba: cada pata es una pregunta y se enciende con lo que contestó. */
@SuppressLint("ViewConstructor")
class ChipView(c: Context) : View(c) {
    private var v: List<Como> = emptyList(); private var va = -1; private var letra = ""; private var abajo = ""; private val cuando = LongArray(32); private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); fontFeatureSettings = "tnum" }
    fun poner(n: List<Como>, va: Int, letra: String, abajo: String) { val ya = android.os.SystemClock.uptimeMillis(); n.forEachIndexed { i, x -> if (v.getOrNull(i) != x) cuando[i] = if (v.isEmpty()) 0 else ya }; v = n; this.va = va; this.letra = letra; this.abajo = abajo; contentDescription = "$letra $abajo"; invalidate() }
    private fun col(x: Como?) = when (x) { Como.SI -> Color.BIEN; Como.NO, Como.VACIO -> Color.AMBAR; Como.TRABO -> Color.ROJO; Como.SIN_RED, Como.SALTADA -> Color.SUAVE; else -> Color.LINEA }
    override fun onDraw(cv: Canvas) {
        val lado = minOf(height - dp(8), width - dp(96)).toFloat(); val cx = width / 2f; val cy = height / 2f; val x0 = cx - lado / 2; val y0 = cy - lado / 2; val ms = android.os.SystemClock.uptimeMillis(); val mitad = (v.size + 1) / 2; var mueve = false
        val alto = dp(9).toFloat(); val hueco = (lado - dp(28)) / (mitad - 1).coerceAtLeast(1)
        // Se cuentan como en un chip: de arriba a abajo por la izquierda y de abajo a arriba por la derecha
        v.forEachIndexed { i, q -> val izq = i < mitad; val fila = if (izq) i else v.size - 1 - i; val y = y0 + dp(14) + hueco * fila; val k = if (cuando[i] == 0L) 1f else ((ms - cuando[i]) / 320f).coerceIn(0f, 1f); if (k < 1f) mueve = true
            val largo = dp(30) * (if (q == Como.FALTA) .72f else .72f + .28f * (1 - (1 - k) * (1 - k))); p.style = Paint.Style.FILL; p.color = col(q); if (i == va) { val l = .5f + .5f * kotlin.math.sin(ms / 160.0).toFloat(); p.color = Color.VERDE and 0xFFFFFF or ((90 + 165 * l).toInt() shl 24); mueve = true }
            val a = if (izq) x0 - largo else x0 + lado; cv.drawRoundRect(a - if (izq) 0f else dp(6).toFloat(), y - alto / 2, a + largo + if (izq) dp(6).toFloat() else 0f, y + alto / 2, dp(3).toFloat(), dp(3).toFloat(), p) }
        p.style = Paint.Style.FILL; p.color = Color.PIEZA_ALTA; cv.drawRoundRect(x0, y0, x0 + lado, y0 + lado, dp(20).toFloat(), dp(20).toFloat(), p); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.LINEA; cv.drawRoundRect(x0, y0, x0 + lado, y0 + lado, dp(20).toFloat(), dp(20).toFloat(), p)
        p.style = Paint.Style.FILL; p.color = Color.LINEA; cv.drawCircle(x0 + dp(20), y0 + dp(20), dp(5).toFloat(), p)      // la marca de la pata 1
        val s = resources.displayMetrics.scaledDensity; t.color = Color.TEXTO; t.textSize = 40 * s; while (t.measureText(letra) > lado - dp(28) && t.textSize > 14 * s) t.textSize -= s; cv.drawText(letra, cx, cy + t.textSize * .22f, t); t.color = Color.SUAVE; t.textSize = 14 * s; cv.drawText(abajo, cx, cy + dp(38), t)
        if (mueve && isShown && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation() else if (va >= 0) postInvalidateDelayed(200)
    }
}

/** Examina el adaptador, guarda cada prueba con su nombre y las junta: con cable, sin cable, en el teléfono y en la tablet. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class ExamenPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Examen del chip", casa::cerrar) {
    private val dibujo = ChipView(c); private val titulo = c.texto("", 24f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.08f); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val texto = c.texto("", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }
    private val acciones = c.columna(); private val r = c.columna(); private val juntas = c.columna(); private val ajustes = c.columna(); private val cambia: () -> Unit = { if (isAttachedToWindow) pintar(true) }; private val archivos: () -> Unit = { if (isAttachedToWindow) cargar() }
    private var estaba = false; private var puesto = ""; private var todas: List<Archivo> = emptyList(); private var juntando = false
    init {
        cuerpo.addView(dibujo, medidas(TODO, dp(196), arriba = dp(14))); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(20))); cuerpo.addView(texto, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(6), der = dp(6)))
        cuerpo.addView(acciones, medidas(TODO, JUSTO, arriba = dp(18))); cuerpo.addView(juntas, medidas(TODO, JUSTO)); cuerpo.addView(ajustes, medidas(TODO, JUSTO)); cuerpo.addView(r, medidas(TODO, JUSTO))
        parrafo("Al chip solo se le pregunta: no le escribe nada, no cambia la radio ni toca tu conexión. Las pruebas se guardan sin tu dirección completa.", 16).textSize = 14f
    }
    private fun toca() { if (Examen.corriendo) return; if (!Examen.empezar(context)) { Toast.makeText(context, if (Motor.encendido) "Espera a que termine de conectarse" else "Primero conecta y enciende el adaptador", Toast.LENGTH_LONG).show(); return }; vibrarSuave(context); arriba(); pintar(true) }
    override fun alMostrar() { Examen.alCambiar += cambia; Archivos.alCambiar += archivos; opciones(); pintar(false); cargar(); junta(false) }
    override fun alOcultar() { Examen.alCambiar -= cambia; Archivos.alCambiar -= archivos }
    private fun opciones() { ajustes.vaciar(); val malas = Examen.malas; ajustes.addView(context.texto("Cómo se hace", 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(24), abajo = dp(10), izq = dp(4))); ajustes.addView(context.tarjeta {
        addView(context.interruptor("Descargar y subir algo para medir", "Gasta hasta 40 MB por prueba. Si lo apagas, solo dice qué contesta el chip.", Examen.midiendo) { Examen.midiendo = it })
        addView(context.interruptor("También las preguntas no explicadas", "Son tres que el fabricante no documenta. Van al final: si una traba el chip, te quedas unos segundos sin adaptador, la app lo reinicia y no la repite.", Examen.raras) { Examen.raras = it })
        if (malas.isNotEmpty()) addView(context.opcion(0, "Volver a intentar las que trabaron", Examen.TODAS.filter { it.k in malas }.joinToString { it.nombre }) { Examen.perdonar(); opciones() }) }) }

    /** Los botones cambian según en qué va: escoger cómo está conectado, esperar, o decidir si la prueba se queda. */
    private fun botones() {
        val c = context; val k = if (Examen.corriendo) "va" else if (Examen.pendiente) "decide" else "lista"; val como = "$k ${todas.isEmpty()} ${Examen.conCable}"; if (como == puesto) return; puesto = como; acciones.vaciar()
        when (k) {
            "va" -> acciones.addView(c.boton("Haciendo la prueba…") {}.apply { alpha = .6f }, medidas(TODO, dp(56)))
            "decide" -> { acciones.addView(c.boton("Guardar esta prueba", true) { queda() }, medidas(TODO, dp(56))); acciones.addView(c.boton("Borrarla y repetir") { Examen.tirar(); toca() }, medidas(TODO, dp(52), arriba = dp(10))); acciones.addView(c.enlace("Solo borrarla") { Examen.tirar(); vibrarSuave(c) }, medidas(TODO, JUSTO, arriba = dp(2))) }
            else -> { acciones.addView(c.texto("¿Cómo está conectado el adaptador?", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, abajo = dp(10))); acciones.addView(Segmentos(c, listOf("Sin cable", "Con cable"), if (Examen.conCable) 1 else 0) { Examen.conCable = it == 1; puesto = "$k ${todas.isEmpty()} ${Examen.conCable}" }, medidas(TODO, JUSTO)); acciones.addView(c.boton(if (todas.isEmpty()) "Examinar el chip" else "Hacer otra prueba", true) { toca() }, medidas(TODO, dp(56), arriba = dp(14))) }
        }
        acciones.enCascada()
    }
    private fun queda() {
        val x = Examen.ultimo ?: return; Examen.quedarse(); vibrarSuave(context); val yo = x.donde.equipo; val otro = !x.donde.cable
        // La que sigue: el mismo aparato, de la otra forma, si todavía no está
        if (todas.none { Pruebas.equipo(it) == yo && Pruebas.cable(it) == otro }) { Examen.conCable = otro; Toast.makeText(context, if (otro) "Guardada. Ahora conéctalo con el cable y haz la otra" else "Guardada. Ahora conéctalo sin el cable y haz la otra", Toast.LENGTH_LONG).show() } else Toast.makeText(context, "Guardada", Toast.LENGTH_SHORT).show()
        pintar(false)
    }

    // ---- las que ya están ----
    private fun cargar() { thread { val v = runCatching { Archivos.deTipo(Archivos.CHIP) }.getOrDefault(emptyList()); post { val antes = todas.size; todas = v; lista(antes != v.size && antes > 0); botones() } } }
    private fun lista(anima: Boolean) {
        val c = context; juntas.vaciar(); if (Examen.corriendo) return; val yo = Pareja.yo(); val otro = Pareja.nombre; val falta = (listOf(yo) + listOfNotNull(otro)).distinct().flatMap { e -> listOf(false, true).filter { q -> todas.none { Pruebas.equipo(it) == e && Pruebas.cable(it) == q } }.map { e to it } }
        juntas.addView(c.texto("Tus pruebas", 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(26), abajo = dp(10), izq = dp(4)))
        juntas.addView(c.tarjeta {
            todas.forEach { a -> addView(c.fila { addView(c.opcion(R.drawable.ic_chip, a.nombre, "${horaCorta(SimpleDateFormat("d MMM, h:mm a", Locale("es", "MX")).format(Date(a.desde))).replace(".", "")} · ${a.resumen}") { casa.abrir(ArchivoPagina(c, casa, a.id)) }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_cruz, Color.SUAVE).apply { setPadding(dp(13), dp(13), dp(13), dp(13)); contentDescription = "Borrar ${a.nombre}"; tocable(0, 24) { borra(a) } }, medidas(dp(48), dp(48), der = dp(6))) }) }
            falta.forEach { (e, q) -> addView(c.fila { minimumHeight = dp(56); setPadding(dp(18), dp(8), dp(18), dp(8)); alpha = .62f; addView(View(c).apply { background = placa(0, dp(9).toFloat(), Color.SUAVE, dp(2)) }, medidas(dp(18), dp(18), der = dp(18), izq = dp(2))); addView(c.texto("$e, ${if (q) "con cable" else "sin cable"}", 15f, Color.TEXTO), medidas(0, JUSTO, 1f)); addView(c.texto("Falta", 14f, Color.SUAVE)) }) }
        })
        if (todas.size > 1) juntas.addView(c.fila { addView(c.boton("Compararlas") { casa.abrir(ComparaChipPagina(c, casa)) }, medidas(0, dp(54), 1f, der = dp(5))); addView(c.boton("Mandar todas") { manda() }, medidas(0, dp(54), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(12)))
        juntas.addView(c.tarjeta {
            if (otro == null) addView(c.opcion(R.drawable.ic_dos, "Juntarlas con tu otro aparato", "Enlaza el teléfono y la tablet una vez, y las pruebas se pasan solas") { casa.abrir(ParejaPagina(c, casa)) })
            else addView(c.opcion(R.drawable.ic_dos, "Sincronizar con $otro", if (juntando) "Buscándolo…" else Mem.s("examenJunta")?.toLongOrNull()?.let { "La última vez, hace ${tiempo((System.currentTimeMillis() - it) / 1000)}" } ?: "Los dos con la app abierta y en la misma red") { junta(true) })
        }, medidas(TODO, JUSTO, arriba = dp(12))); if (anima) juntas.enCascada()
    }
    private fun borra(a: Archivo) = Hoja(context, "¿Borrar «${a.nombre}»?") { h -> addView(context.nota("${a.resumen}." + if (Pareja.enlazada) " También se borra en ${Pareja.nombre}." else ""), medidas(TODO, JUSTO, arriba = dp(6))); addView(context.boton("Borrar", true) { h.dismiss(); if (Examen.guardado == a.id) Examen.tirar(); Archivos.borrar(listOf(a.id)); Examen.sincronizar() }, medidas(TODO, dp(52), arriba = dp(16))); addView(context.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) }
    private fun junta(aviso: Boolean) { if (!Pareja.enlazada || juntando) return; juntando = true; if (aviso) { Pareja.buscarYa(); lista(false) }; Examen.sincronizar { x -> juntando = false; if (!isAttachedToWindow) return@sincronizar; lista(false); if (aviso) Toast.makeText(context, when { x == null -> "${Pareja.nombre} no contestó. Abre la app allá y revisa que los dos estén en la misma red"; x.first < 0 -> "Instala esta misma versión en ${Pareja.nombre}"; x.first + x.second == 0 -> "Ya estaban iguales"; else -> "Llegaron ${x.first} aquí y ${x.second} allá" }, Toast.LENGTH_LONG).show() } }
    private fun manda() { val app = context.applicationContext; val v = todas; thread { val si = runCatching { Respaldo.investigacion(app, false).writeText(Pruebas.texto(v)) }.isSuccess; post { if (si) mandar(context, Respaldo.uriTexto, "text/plain", "Pruebas del adaptador") } } }

    private fun pintar(nuevo: Boolean) {
        val x = Examen.ultimo; val va = Examen.corriendo; botones(); ajustes.visibility = if (va) GONE else VISIBLE; juntas.visibility = ajustes.visibility
        if (x == null) { r.vaciar(); dibujo.poner(Examen.TODAS.map { Como.FALTA }, -1, "?", "${Examen.TODAS.size} preguntas"); titulo.text = "Prueba tu adaptador"; texto.text = "Le pregunto al chip qué sabe hacer y mido cómo va. Guarda una con cable y otra sin cable para ver cuál te conviene."; return }
        if (va) {
            estaba = true; r.vaciar(); val e = Examen.etapa; val i = x.v.indexOfFirst { it.como == Como.FALTA }
            if (e == Examen.Etapa.PREGUNTA) { dibujo.poner(x.v.map { it.como }, i, "${x.v.count { it.como != Como.FALTA }}", "de ${x.v.size}"); titulo.text = x.v.getOrNull(i)?.p?.nombre ?: "Terminando" } else { dibujo.poner(x.v.map { it.como }, -1, if (e == Examen.Etapa.PING) "···" else mbps(Examen.va), if (e == Examen.Etapa.PING) "ping" else "Mbps"); titulo.text = e.dice }
            texto.text = if (Examen.midiendo) "Tarda menos de un minuto. Déjalo quieto y no uses internet para que salga parejo." else "Lleva unos segundos. Puedes seguir usando el internet."; return
        }
        val m = x.trabo; dibujo.poner(x.v.map { it.como }, -1, "${x.contesto} de ${x.preguntadas}", "contestó"); titulo.text = if (m != null) "Una pregunta lo trabó" else if (x.velocidades().isNotEmpty()) x.velocidades().joinToString("  ") else if (x.cuenta.llega != null) x.resumen() else "Contestó ${x.contesto} de ${x.preguntadas}"
        texto.text = if (m != null) "Fue «${m.p.nombre}». La app reinicia el adaptador y ya no la vuelve a hacer." else x.donde.nombre.let { if (Examen.pendiente) "$it. ¿Se queda o la repites?" else "$it. Ya está guardada." } + "\n" + cuando(x.t) + if (x.v.any { it.como == Como.SIN_RED }) ". Conéctate a una red para medir la velocidad." else ""
        r.vaciar(); resultado(x); if (nuevo && estaba) { estaba = false; opciones(); lista(false); titulo.entrar(); r.entrar(100); vibrarSuave(context) }
    }
    private fun cuando(t: Long) = horaCorta(SimpleDateFormat("EEEE d 'de' MMMM, h:mm a", Locale("es", "MX")).format(Date(t))).replaceFirstChar(Char::uppercase)
    private fun sec(s: String, nota: String = "") { r.addView(context.texto(s, 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(24), izq = dp(4), abajo = dp(if (nota.isEmpty()) 10 else 3))); if (nota.isNotEmpty()) r.addView(context.nota(nota), medidas(TODO, JUSTO, izq = dp(4), abajo = dp(10))) }
    private fun resultado(x: Examen.Informe) { val c = context
        x.medido().takeIf { it.isNotEmpty() }?.let { v -> sec("Cómo le fue"); r.addView(c.tarjeta { v.forEach { (a, d) -> addView(c.renglon(a, d)) } }) }
        x.quien().takeIf { it.isNotEmpty() }?.let { v -> sec("Quién es"); r.addView(c.tarjeta { v.forEach { (a, d) -> addView(c.renglon(a, d)) } }) }
        x.estado().takeIf { it.isNotEmpty() }?.let { v -> sec("Cómo está"); r.addView(c.tarjeta { v.forEach { (a, d) -> addView(c.renglon(a, d)) } }) }
        x.tasas().takeIf { it.isNotEmpty() }?.let { v -> sec("Cuánto le llega al módem", "De lo que mandaste, a cada velocidad. Lo dice el propio chip y es una muestra, no todo."); r.addView(c.tarjeta { v.take(6).forEach { q -> addView(c.columna { setPadding(dp(18), dp(9), dp(18), dp(9)); addView(c.fila { addView(c.texto("${q.mbps} Mbps", 15f, Color.TEXTO), medidas(0, JUSTO, 1f)); addView(c.texto("${q.llega} %", 15f, if (q.llega >= 80) Color.BIEN else if (q.llega >= 50) Color.AMBAR else Color.ROJO, true).apply { fontFeatureSettings = "tnum" }) }); addView(BarraUso(c).apply { poner(q.llega / 100f, if (q.llega >= 80) Color.BIEN else if (q.llega >= 50) Color.AMBAR else Color.ROJO) }, medidas(TODO, dp(5), arriba = dp(7))) }) } }) }
        val f = x.funciones(); if (f.isNotEmpty()) { sec("Lo que dice que sabe hacer", "Es lo que anuncia su programa. Que lo anuncie no asegura que funcione bien."); r.addView(c.tarjeta { f.filter { it.si }.forEach { addView(funcion(it)) } }); f.filter { !it.si }.takeIf { it.isNotEmpty() }?.let { v -> sec("Lo que dice que no"); r.addView(c.tarjeta { v.forEach { addView(funcion(it)) } }) } }
        sec("Pregunta por pregunta"); r.addView(c.tarjeta { x.v.forEach { q -> addView(c.columna { setPadding(dp(18), dp(10), dp(18), dp(10)); addView(c.fila { addView(c.texto(q.p.nombre, 15f, Color.TEXTO), medidas(0, JUSTO, 1f, der = dp(12))); addView(c.texto(q.como.dice, 14f, when (q.como) { Como.SI -> Color.BIEN; Como.NO, Como.VACIO -> Color.AMBAR; Como.TRABO -> Color.ROJO; else -> Color.SUAVE }, true)) }); if (q.como == Como.SI) addView(c.texto(q.crudo.let { if (it.length > 90) it.take(80) + "… (${q.bytes} bytes)" else it }, 12f, Color.SUAVE).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }, medidas(TODO, JUSTO, arriba = dp(4))) }) } })
    }
    private fun funcion(q: Examen.Funcion) = context.fila { setPadding(dp(18), dp(10), dp(18), dp(10)); addView(context.columna { addView(context.texto(q.nombre, 15f, if (q.si) Color.TEXTO else Color.SUAVE, q.si)); addView(context.texto(q.nota, 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(1))) }, medidas(0, JUSTO, 1f, der = dp(12))); if (q.si) addView(context.texto(if (q.usa) "La app lo usa" else "Sin usar", 13f, if (q.usa) Color.BIEN else Color.AMBAR, true)) }
}

/** Todas las pruebas, dato por dato: una barra por prueba, y en verde la mejor. */
@SuppressLint("ViewConstructor")
class ComparaChipPagina(c: Context, casa: Anfitrion) : Pagina(c, "Comparar las pruebas", casa::cerrar) {
    init { thread { val v = Archivos.deTipo(Archivos.CHIP).sortedWith(compareBy({ Pruebas.equipo(it) ?: "~" }, { Pruebas.cable(it) }, { it.desde })); post { pinta(v) } } }
    private fun pinta(v: List<Archivo>) {
        val c = context; val rep = v.groupingBy { it.nombre }.eachCount(); val hora = SimpleDateFormat("h:mm a", Locale("es", "MX")); fun n(a: Archivo) = a.nombre + if ((rep[a.nombre] ?: 0) > 1) " · ${horaCorta(hora.format(Date(a.desde)))}" else ""
        cuerpo.addView(c.columna { background = placa(Color.PIEZA, dp(20).toFloat()); setPadding(dp(18), dp(16), dp(18), dp(16)); Pruebas.veredicto(v).forEachIndexed { i, s -> addView(c.texto(s, if (i == 0) 18f else 15f, if (i == 0) Color.TEXTO else Color.SUAVE, i == 0).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = if (i == 0) 0 else dp(8))) } }, medidas(TODO, JUSTO, arriba = dp(6)))
        Pruebas.COSAS.forEach { q -> val d = v.mapNotNull { a -> Pruebas.num(a, q.k)?.let { a to it } }; if (d.size < 2) return@forEach
            val alto = d.maxOf { it.second }; val bajo = d.minOf { it.second }; val gana = if (q.mas) alto else bajo; val parejas = kotlin.math.abs(alto - bajo) <= kotlin.math.abs(alto) * .05f
            seccion(q.k).apply { (layoutParams as android.widget.LinearLayout.LayoutParams).bottomMargin = dp(2) }; cuerpo.addView(c.nota(q.nota), medidas(TODO, JUSTO, izq = dp(4), abajo = dp(10)))
            tarjeta { d.forEach { (a, x) -> val mejor = x == gana && !parejas; val largo = if (q.k == "Señal") (x + 90) / 60f else if (alto <= 0) 0f else x / alto
                addView(c.columna { setPadding(dp(18), dp(9), dp(18), dp(9)); addView(c.fila { addView(c.texto(n(a), 15f, Color.TEXTO), medidas(0, JUSTO, 1f, der = dp(10))); addView(c.texto(Pruebas.dato(a, q.k) ?: "", 15f, if (mejor) Color.BIEN else Color.TEXTO, true).apply { fontFeatureSettings = "tnum" }) }); addView(BarraUso(c).apply { poner(largo, if (mejor) Color.BIEN else PALETA[0]) }, medidas(TODO, dp(6), arriba = dp(7))) }) } }
        }
        parrafo("Una sola prueba puede salir bien o mal de casualidad. Si la diferencia es chica, haz otra de cada una antes de decidir.", 16).textSize = 14f; cuerpo.enCascada()
    }
}
