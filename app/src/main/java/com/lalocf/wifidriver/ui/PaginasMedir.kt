package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Respaldo
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

private val MX = Locale("es", "MX")
private fun f(p: String, t: Long): String = horaCorta(SimpleDateFormat(p, MX).format(Date(t)))

// ------------------------------------------------------------------ Historial
/** La velocidad, el ping y la señal en el tiempo. Se recorre con el dedo. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class HistorialPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Historial", casa::cerrar) {
    private var lapso = Historia.Lapso.DIA; private var que = 0; private var atras = 0; private var datos: Historia.Datos? = null; private var turno = 0
    private val num = c.texto("—", 40f, Color.TEXTO, true).apply { fontFeatureSettings = "tnum"; includeFontPadding = false }; private val cuando = c.texto("", 15f, Color.SUAVE); private val g = GraficaView(c) { ver(it) }; private val titulo = c.texto("", 16f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }
    private val resumen = c.columna(); private lateinit var despues: TextView
    init {
        cuerpo.addView(Segmentos(c, listOf("Velocidad", "Ping", "Señal"), 0) { que = it; pintar() }, medidas(TODO, JUSTO, arriba = dp(4)))
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(22), izq = dp(4))); cuerpo.addView(cuando, medidas(TODO, JUSTO, arriba = dp(4), izq = dp(4)))
        cuerpo.addView(g, medidas(TODO, dp(250), arriba = dp(12)))
        cuerpo.addView(Segmentos(c, Historia.Lapso.entries.map { it.nombre }, lapso.ordinal) { lapso = Historia.Lapso.entries[it]; atras = 0; cargar() }, medidas(TODO, JUSTO, arriba = dp(14)))
        cuerpo.addView(c.fila { addView(c.enlace("Antes") { atras++; cargar() }); addView(titulo, medidas(0, JUSTO, 1f)); addView(c.enlace("Después") { if (atras > 0) { atras--; cargar() } }.also { despues = it }) }, medidas(TODO, JUSTO, arriba = dp(4)))
        cuerpo.addView(resumen, medidas(TODO, JUSTO, arriba = dp(8)))
        tarjeta(14) { addView(c.opcion(R.drawable.ic_semana, "Calendario de velocidad", "Cada día con su color") { casa.abrir(CalendarioPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_diario, "Mis investigaciones", "Todo lo que has medido, guardado en archivos") { casa.abrir(ArchivosPagina(c, casa)) }) }
        parrafo("Se junta solo cada minuto mientras usas el adaptador y se queda un mes. La velocidad es lo más rápido que bajó en cada rato: si nadie descargaba nada, sale poca y no quiere decir que anduviera lento.", 14).textSize = 14f
    }
    override fun alMostrar() = cargar()
    private fun cargar() { val yo = ++turno; val l = lapso; val a = atras; thread { val d = runCatching { Historia.juntar(l, a) }.onFailure { Motor.anotar("historial: $it") }.getOrNull(); post { if (yo == turno && d != null) { datos = d; pintar() } } } }
    private fun serie(d: Historia.Datos) = when (que) { 0 -> d.rapido; 1 -> d.ping; else -> d.senal }
    private fun dice(v: Float) = when { v.isNaN() -> "Sin dato"; que == 0 -> "${mbps(v)} Mbps"; que == 1 -> mseg(v); else -> "${v.toInt()} dBm" }
    private fun pie(d: Historia.Datos, i: Int): String? { val k = Calendar.getInstance().apply { timeInMillis = d.hora(i) }; val h = k.get(Calendar.HOUR_OF_DAY); val m = k.get(Calendar.MINUTE); return when (d.lapso) { Historia.Lapso.HORA -> if (m % 10 == 0) f("h:mm", d.hora(i)) else null; Historia.Lapso.DIA -> if (m == 0 && h % 4 == 0) f("h a", d.hora(i)) else null; Historia.Lapso.SEMANA -> if (h < 3) f("EEE", d.hora(i)).take(3) else null; Historia.Lapso.MES -> if (i % 5 == 4) f("d MMM", d.hora(i)).replace(".", "") else null } }
    private fun pintar() {
        val d = datos ?: return; val s = serie(d); val col = if (que == 1) PALETA[0] else Color.VERDE; despues.visibility = if (atras > 0) VISIBLE else INVISIBLE
        titulo.text = when (d.lapso) { Historia.Lapso.HORA -> if (atras == 0) "La última hora" else f("h:mm a", d.desde) + " a " + f("h:mm a", d.hora(d.lapso.pedazos)); Historia.Lapso.DIA -> if (atras == 0) "Las últimas 24 horas" else f("EEEE d", d.desde); else -> f("d MMM", d.desde).replace(".", "") + " al " + f("d MMM", d.hora(d.lapso.pedazos - 1)).replace(".", "") }
        val v = ArrayList<GraficaView.Traza>(); if (que == 0 && d.lapso != Historia.Lapso.MES) v += GraficaView.Traza(d.sube, PALETA[0], false); v.add(0, GraficaView.Traza(s, col))
        g.poner(v, d.lapso == Historia.Lapso.MES, if (que == 2) null else 0f, d.cortes, rotulo = { dice(it) }) { pie(d, it) }; g.contentDescription = "Gráfica de ${listOf("velocidad", "ping", "señal")[que]}"
        ver(null); resumen.vaciar(); val x = s.filter { !it.isNaN() && (que != 0 || it > .1f) }.sorted()
        if (x.isEmpty()) { resumen.addView(context.nota("Aquí no hay mediciones. Se van juntando mientras usas el adaptador."), medidas(TODO, JUSTO, izq = dp(4))); return }
        resumen.addView(context.fila { fun caja(n: String, t: String, c: Int, i: Int) = addView(context.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(14), dp(12), dp(10), dp(12)); addView(context.texto(n, 14f, Color.SUAVE)); addView(context.texto(t, 18f, c, true).apply { maxLines = 1; fontFeatureSettings = "tnum" }, medidas(TODO, JUSTO, arriba = dp(2))) }, medidas(0, JUSTO, 1f, izq = if (i == 0) 0 else dp(5), der = if (i == 2) 0 else dp(5)))
            caja(if (que == 0) "Lo mejor" else "El mejor", dice(if (que == 1) x.first() else x.last()), Color.BIEN, 0); caja("En medio", dice(x[x.size / 2]), Color.TEXTO, 1); caja(if (que == 0) "Lo menos" else "El peor", dice(if (que == 1) x.last() else x.first()), if (que == 0) Color.SUAVE else Color.AMBAR, 2) })
        val frase = if (que == 0) Historia.frase(d) else null; val n = d.cortes.size; val s2 = listOfNotNull(frase, if (n > 0) "Las franjas rojas son ratos en que se fue el internet: ${if (n == 1) "hubo una" else "hubo $n"}." else null).joinToString(" "); if (s2.isNotEmpty()) resumen.addView(context.nota(s2), medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4), der = dp(4)))
        resumen.entrar()
    }
    private fun ver(i: Int?) {
        val d = datos ?: return; val s = serie(d); if (i == null) { val k = s.indexOfLast { !it.isNaN() }; num.text = if (k < 0) "—" else dice(s[k]); cuando.text = if (k < 0) "Desliza el dedo sobre la gráfica" else "Lo último, " + momento(d, k); return }
        num.text = dice(s[i]); cuando.text = momento(d, i) + (if (que == 0 && !d.sube[i].isNaN() && d.sube[i] > .05f) " · subida ${mbps(d.sube[i])}" else "") + if (i in d.cortes) " · se fue el internet" else ""
    }
    private fun momento(d: Historia.Datos, i: Int) = f(when (d.lapso) { Historia.Lapso.MES -> "EEEE d 'de' MMMM"; Historia.Lapso.SEMANA -> "EEEE d, h a"; else -> "h:mm a" }, d.hora(i))
}

// ------------------------------------------------------------------ Por qué va lento
/** Un botón, un minuto y un culpable. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class LentoPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "¿Por qué va lento?", casa::cerrar) {
    private val camino = CaminoView(c, Lento.Tramo.entries.map { it.nombre }); private val sobre = c.texto("", 15f, Color.SUAVE, true).apply { gravity = Gravity.CENTER }; private val titulo = c.texto("", 25f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.08f); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val texto = c.texto("", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }
    private val b: TextView; private val r = c.columna(); private val barra = BarraUso(c)
    init {
        cuerpo.addView(camino, medidas(TODO, dp(104), arriba = dp(14))); cuerpo.addView(sobre, medidas(TODO, JUSTO, arriba = dp(16))); cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(texto, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(6), der = dp(6)))
        cuerpo.addView(barra, medidas(TODO, dp(6), arriba = dp(18), izq = dp(28), der = dp(28))); b = c.boton("Buscar al culpable", true) { toca() }; cuerpo.addView(b, medidas(TODO, dp(56), arriba = dp(20))); cuerpo.addView(r, medidas(TODO, JUSTO))
        parrafo("Tarda como un minuto y puede gastar 40 MB o más si tu internet es rápido. Revisa lo de este momento, así que úsalo justo cuando lo sientas lento. El resultado se queda en Mis investigaciones.", 16).textSize = 14f
    }
    private fun toca() { if (Lento.corriendo) { Lento.cancelar(); b.text = "Cancelando…" } else { r.vaciar(); Lento.buscar(context) { if (isAttachedToWindow) pintar(true) }; keepScreenOn = true; pintar(true) } }
    override fun alMostrar() = pintar(false)
    override fun alOcultar() { keepScreenOn = false }
    private fun pintar(nuevo: Boolean) {
        val k = Lento.paso; barra.visibility = if (k >= 0) VISIBLE else GONE
        if (k >= 0) { camino.revisando(listOf(1, 1, 3, 4, 0, 1, 3)[k]); barra.poner((k + .5f) / Lento.PASOS.size, Color.VERDE); sobre.text = "${k + 1} de ${Lento.PASOS.size}"; titulo.text = "Buscando…"; titulo.setTextColor(Color.TEXTO); texto.text = Lento.PASOS[k]; b.text = "Cancelar"; r.vaciar(); return }
        keepScreenOn = false; val v = Lento.ultimo?.takeIf { System.currentTimeMillis() - it.t < 1_800_000 }; b.text = if (v == null && Lento.falla == null) "Buscar al culpable" else "Buscar otra vez"
        if (Lento.falla != null || v == null) { camino.vacio(); sobre.text = ""; r.vaciar(); titulo.text = if (Lento.falla != null) "No se terminó" else "Reviso todo el camino"; texto.text = Lento.falla?.replaceFirstChar(Char::uppercase) ?: "De tu teléfono al adaptador, al módem, a la compañía y a los sitios. Al final te digo quién tiene la culpa y qué hacer."; return }
        val c = v.culpable; camino.poner(Lento.Tramo.entries.map { v.grado(it) }); sobre.text = if (c != null) v.seguridad else "Todo en orden"; sobre.setTextColor(if (c == null) Color.BIEN else if (c.peso >= 55) Color.ROJO else Color.AMBAR); titulo.text = v.titulo; texto.text = v.texto
        r.vaciar(); if (c != null && c.arreglo != Lento.Arreglo.NADA) r.addView(context.boton(c.arreglo.boton, false) { arregla(c.arreglo) }, medidas(TODO, dp(52), arriba = dp(10)))
        val otras = v.pistas.filter { it !== c && it.peso >= 30 }; if (otras.isNotEmpty()) { r.addView(sec("También influye")); r.addView(context.tarjeta { otras.forEach { p -> addView(context.fila { gravity = Gravity.TOP; setPadding(dp(18), dp(11), dp(18), dp(11)); addView(View(context).apply { background = placa(if (p.peso >= 55) Color.ROJO else Color.AMBAR, dp(5).toFloat()) }, medidas(dp(10), dp(10), arriba = dp(6), der = dp(14))); addView(context.columna { addView(context.texto(p.titulo, 16f, Color.TEXTO, true)); addView(context.texto(p.porque, 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(2))) }, medidas(0, JUSTO, 1f)) ; if (p.arreglo != Lento.Arreglo.NADA) tocable(0, 14) { arregla(p.arreglo) } }) } }) }
        r.addView(sec("Lo que medí")); r.addView(context.tarjeta { v.datos.forEach { (a, d) -> addView(context.renglon(a, d)) } })
        r.addView(context.enlace("Comparar con otros días") { casa.abrir(DetectivePagina(context, casa)) }, medidas(TODO, JUSTO, arriba = dp(8))); if (nuevo) { titulo.entrar(); r.entrar(120); vibrarSuave(context) }
    }
    private fun sec(s: String) = context.texto(s, 16f, Color.TEXTO, true).apply { encabezado(); setPadding(dp(4), dp(24), 0, dp(10)) }
    private fun arregla(a: Lento.Arreglo) { val c = context; when (a) {
        Lento.Arreglo.TRAFICO -> casa.abrir(TraficoPagina(c, casa)); Lento.Arreglo.CANALES -> casa.abrir(AnchoPagina(c, casa)); Lento.Arreglo.SENAL -> casa.abrir(SenalPagina(c, casa)); Lento.Arreglo.DNS -> casa.abrir(DnsPagina(c, casa)); Lento.Arreglo.PAQUETE -> casa.abrir(PaquetePagina(c, casa)); Lento.Arreglo.DESCARGAS -> casa.abrir(DescargasPagina(c, casa)); Lento.Arreglo.BRINCOS -> casa.abrir(BrincosPagina(c, casa)); Lento.Arreglo.REPETIDOR -> casa.abrir(RepetidorPagina(c, casa))
        Lento.Arreglo.PERFIL -> { Perfil.actual = Perfil.NORMAL; if (Ajustes.ahorro) { Ajustes.ahorro = false; Ajustes.aplicar() }; Toast.makeText(c, "Listo, quedó el perfil Normal", Toast.LENGTH_SHORT).show() }
        Lento.Arreglo.AJUSTES40 -> conCandado(c) { Ajustes.solo20 = false; Ajustes.aplicar(); DriverService.actual?.reiniciarPorAjustes(); Toast.makeText(c, "El adaptador se reinicia para usar 40 MHz", Toast.LENGTH_LONG).show() }
        Lento.Arreglo.NADA -> {} } }
}

// ------------------------------------------------------------------ Mis investigaciones
fun iconoDe(tipo: String) = when (tipo) { Archivos.GRABACION -> R.drawable.ic_tablero; Archivos.VELOCIDAD -> R.drawable.ic_velocidad; Archivos.LENTO, Archivos.CAUSA -> R.drawable.ic_lupa; Archivos.PING -> R.drawable.ic_pulso; Archivos.REVISION -> R.drawable.ic_nota; Archivos.ALCANCE -> R.drawable.ic_antena; Archivos.CHIP -> R.drawable.ic_chip; else -> R.drawable.ic_diario }
/** Manda un archivo ya hecho con la hoja de compartir. */
fun mandar(c: Context, u: android.net.Uri, tipo: String, titulo: String) { val i = Intent(Intent.ACTION_SEND).setType(tipo).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); i.clipData = android.content.ClipData.newRawUri(titulo, u); runCatching { c.startActivity(Intent.createChooser(i, titulo)) } }

/** Una investigación guardada, como texto. */
fun mandarTexto(c: Context, id: Long) { val app = c.applicationContext; thread { val a = Archivos.leer(id)?.first; val si = a != null && runCatching { Respaldo.investigacion(app, false).writeText(Archivos.texto(a)) }.isSuccess; Motor.enPrincipal { if (si) mandar(c, Respaldo.uriTexto, "text/plain", a!!.nombre) else Toast.makeText(c, "No se pudo preparar el archivo", Toast.LENGTH_SHORT).show() } } }

@SuppressLint("SetTextI18n", "ViewConstructor")
class ArchivosPagina(c: Context, private val casa: Anfitrion, private var tipo: String? = null) : Pagina(c, "Mis investigaciones", casa::cerrar) {
    private val chips = c.fila(); private val l = c.columna(); private val pie = c.texto("", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.18f) }; private val campo = c.campo("Buscar por nombre o red"); private var todos: List<Archivo> = emptyList(); private var ver = 40; private lateinit var copia: TextView
    private val cambia: () -> Unit = { cargar() }
    init {
        cuerpo.addView(campo, medidas(TODO, JUSTO, arriba = dp(2))); cuerpo.isFocusableInTouchMode = true
        cuerpo.addView(android.widget.HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(chips) }, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(6)))
        seccion("Para no perderlas"); tarjeta {
            addView(c.interruptor("Copia sola cada día", "Un ZIP en Descargas/WiFi Driver, que se queda aunque quites la app. No lleva contraseñas.", Archivos.copiaSola) { Archivos.copiaSola = it })
            addView(c.opcion(R.drawable.ic_bajar, "Guardar la copia ahora", "…") { guardaCopia() }.also { copia = it.findViewWithTag("nota") }); addView(c.opcion(R.drawable.ic_compartir, "Compartir todo en un ZIP", "Se abre en cualquier computadora") { compartir() })
        }
        cuerpo.addView(pie, medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4), der = dp(4)))
        campo.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun afterTextChanged(s: android.text.Editable?) { ver = 40; pintar(false) } })
    }
    override fun alMostrar() { Archivos.alCambiar += cambia; cargar() }
    override fun alOcultar() { Archivos.alCambiar -= cambia }
    private fun cargar() { thread { val v = runCatching { Archivos.todos() }.getOrDefault(emptyList()); val p = Archivos.peso(); post { val primera = todos.isEmpty(); todos = v; pintar(primera); pie.text = "${if (v.size == 1) "1 archivo" else "${v.size} archivos"}, ${tamano(p)}. También van en la Copia completa, y de ahí se pueden traer de regreso. Las descargas que se graban solas se quedan las últimas 150; lo demás no se borra hasta que tú quieras." ; dices() } } }
    private fun dices() { copia.text = if (Archivos.ultimaCopia == 0L) "Todavía no hay ninguna" else "La última: ${f("EEEE d 'de' MMMM, h:mm a", Archivos.ultimaCopia)}" }
    private fun guardaCopia() { copia.text = "Guardando…"; thread { val si = Archivos.enDescargas(); post { dices(); Toast.makeText(context, if (si) "Listo, está en Descargas/WiFi Driver" else "No se pudo guardar", Toast.LENGTH_LONG).show() } } }
    private fun compartir() { val app = context.applicationContext; if (todos.isEmpty()) { Toast.makeText(context, "Todavía no hay nada que compartir", Toast.LENGTH_SHORT).show(); return }; Toast.makeText(context, "Juntando todo…", Toast.LENGTH_SHORT).show(); thread { val si = runCatching { Respaldo.zip(app).outputStream().use { Archivos.zip(it) } }.onFailure { Motor.anotar("zip: $it") }.isSuccess; post { if (si) mandar(context, Respaldo.uriZip, "application/zip", "Mandar tus investigaciones") else Toast.makeText(context, "No se pudo armar el ZIP", Toast.LENGTH_SHORT).show() } } }
    private fun sin(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
    private fun pintar(anima: Boolean) {
        val c = context; chips.vaciar(); val hay = todos.groupingBy { it.tipo }.eachCount(); if (tipo != null && tipo !in hay && todos.isNotEmpty()) tipo = null
        fun chip(t: String?, n: String) { val si = t == tipo; chips.addView(c.texto(n, 14f, if (si) Color.VERDE_TINTA else Color.TEXTO, si).apply { gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); isSelected = si; tocable(if (si) Color.VERDE else Color.PIEZA, 20) { tipo = t; ver = 40; pintar(false) } }, medidas(JUSTO, dp(40), der = dp(8))) }
        if (hay.size > 1) { chip(null, "Todas"); Archivos.TIPOS.forEach { (k, n) -> hay[k]?.let { chip(k, "$n $it") } } }
        l.vaciar(); val q = sin(campo.text.toString().trim()); val v = todos.filter { (tipo == null || it.tipo == tipo) && (q.isEmpty() || q in sin(it.nombre + " " + it.red + " " + it.resumen)) }
        if (v.isEmpty()) { l.addView(c.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(16), dp(40), dp(16), dp(30)); addView(c.icono(R.drawable.ic_diario, Color.SUAVE, 52), medidas(dp(52), dp(52))); addView(c.texto(if (todos.isEmpty()) "Aquí se guarda todo lo que midas" else "Nada con ese nombre", 18f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(14))); if (todos.isEmpty()) addView(c.texto("Haz una prueba de velocidad, graba con el Tablero o pregunta por qué va lento, y aparece aquí solo.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(6))) }); return }
        val hoy = f("yyyyMMdd", System.currentTimeMillis()); val ayer = f("yyyyMMdd", System.currentTimeMillis() - 86_400_000)
        v.take(ver).groupBy { f("yyyyMMdd", it.desde) }.forEach { (d, x) -> l.addView(c.texto(if (d == hoy) "Hoy" else if (d == ayer) "Ayer" else f("EEEE d 'de' MMMM", x[0].desde).replaceFirstChar(Char::uppercase), 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(16), abajo = dp(10), izq = dp(4)))
            l.addView(c.tarjeta { x.forEach { a -> addView(c.opcion(iconoDe(a.tipo), a.nombre, "${f("h:mm a", a.desde)} · ${a.resumen.ifEmpty { Archivos.TIPOS[a.tipo] ?: "" }}") { casa.abrir(ArchivoPagina(c, casa, a.id)) }.apply { findViewWithTag<TextView>("nota")?.apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END } }) } }) }
        if (v.size > ver) l.addView(c.boton("Ver más") { ver += 60; pintar(false) }, medidas(TODO, dp(50), arriba = dp(12))); if (anima) l.entrar()
    }
}

/** Una investigación completa: su gráfica, sus datos y qué hacer con ella. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class ArchivoPagina(c: Context, private val casa: Anfitrion, private val cualId: Long) : Pagina(c, "Investigación", casa::cerrar) {
    private var a: Archivo? = null; private var u: Curva? = null; private val caja = c.columna()
    init { cuerpo.addView(caja, medidas(TODO, JUSTO)); cargar() }
    private fun cargar() { thread { val r = Archivos.leer(cualId); post { if (r == null) { caja.vaciar(); caja.addView(context.nota("Este archivo ya no está.")) } else { a = r.first; u = r.second; pintar() } } } }
    private fun pintar() {
        val x = a ?: return; val c = context; caja.vaciar()
        caja.addView(c.fila { addView(c.icono(iconoDe(x.tipo), Color.VERDE, 26), medidas(dp(26), dp(26), der = dp(14))); addView(c.columna { addView(c.texto(x.nombre, 22f, Color.TEXTO, true)); addView(c.texto(Archivos.TIPOS[x.tipo] ?: "", 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(c.enlace("Nombre") { nombrar() }) }, medidas(TODO, JUSTO, arriba = dp(6), izq = dp(4)))
        if (x.resumen.isNotEmpty()) caja.addView(c.texto(x.resumen, 16f, Color.TEXTO).apply { setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(14), izq = dp(4), der = dp(4)))
        u?.let { grafica(x, it) }
        caja.addView(c.tarjeta { addView(c.renglon("Empezó", f("d MMM, h:mm:ss a", x.desde))); if (x.hasta - x.desde > 1500) addView(c.renglon("Terminó", f("d MMM, h:mm:ss a", x.hasta))); if (x.red.isNotEmpty()) addView(c.renglon("Red", x.red)); if (x.marcas.isNotEmpty()) x.marcas.forEachIndexed { i, (t, m) -> addView(c.renglon("${i + 1}. $m", f("h:mm:ss a", t), Color.AMBAR)) }; x.datos.forEach { (n, v) -> if (v.length > 46) addView(c.columna { setPadding(dp(18), dp(10), dp(18), dp(10)); addView(c.texto(n, 14f, Color.SUAVE)); addView(c.texto(v, 15f).apply { setLineSpacing(0f, 1.15f); setTextIsSelectable(true) }, medidas(TODO, JUSTO, arriba = dp(2))) }) else addView(c.renglon(n, v)) } }, medidas(TODO, JUSTO, arriba = dp(16)))
        caja.addView(c.fila { addView(c.boton("Comparar") { casa.abrir(EscogeOtraPagina(c, casa, x)) }, medidas(0, dp(54), 1f, der = dp(5))); addView(c.boton("Compartir", true) { compartir() }, medidas(0, dp(54), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(16))); caja.addView(c.enlace("Borrar") { Hoja(c, "¿Borrar «${x.nombre}»?") { h -> addView(c.nota("No se puede recuperar, salvo que esté en una copia."), medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Borrar", true) { h.dismiss(); Archivos.borrar(listOf(cualId)); casa.cerrar() }, medidas(TODO, dp(50), arriba = dp(16))); addView(c.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) } }, medidas(TODO, JUSTO, arriba = dp(6))); caja.enCascada()
    }
    private fun grafica(x: Archivo, z: Curva) {
        val c = context; val metros = x.tipo == Archivos.ALCANCE; val nombres = listOf("bajada_mbps" to "Velocidad", "ping_ms" to "Ping", "senal_dbm" to "Señal").filter { (k, _) -> z.de(k)?.count { !it.isNaN() }?.let { it > 1 } == true }; if (nombres.isEmpty()) return
        val num = c.texto("", 15f, Color.SUAVE).apply { fontFeatureSettings = "tnum"; minLines = 1 }; var cual = nombres[0].first
        fun dice(k: String, v: Float) = when { v.isNaN() -> "sin dato"; k == "ping_ms" -> mseg(v); k == "senal_dbm" -> "${v.toInt()} dBm"; else -> "${mbps(v)} Mbps" }
        fun donde(i: Int): String = if (metros) "a ${"%.0f".format(z.de("metros")?.getOrNull(i) ?: 0f)} m" else f("h:mm:ss a", x.desde + (i * z.cada * 1000).toLong())
        val g = GraficaView(c) { i -> num.text = if (i == null) "Desliza el dedo para ver cada momento" else "${dice(cual, z.de(cual)!![i])}, ${donde(i)}" }
        fun pon() { val v = arrayListOf(GraficaView.Traza(z.de(cual)!!, if (cual == "ping_ms") PALETA[0] else Color.VERDE)); if (cual == "bajada_mbps") z.de("subida_mbps")?.let { v += GraficaView.Traza(it, PALETA[0], false) }; val cada = (z.n / 4).coerceAtLeast(1); g.poner(v, false, if (cual == "senal_dbm") null else 0f, emptyList(), x.marcas.map { (t, m) -> ((t - x.desde) / (z.cada * 1000)).toInt() to m }, { dice(cual, it) }) { i -> if (i % cada == 0) donde(i).let { d -> if (z.n * z.cada < 240) d.replace(Regex(" (am|pm)"), "") else d.replace(Regex(":\\d\\d (am|pm)"), " $1") }.removePrefix("a ") else null } }
        caja.addView(c.tarjeta { setPadding(dp(14), dp(14), dp(14), dp(12)); if (nombres.size > 1) addView(Segmentos(c, nombres.map { it.second }, 0) { cual = nombres[it].first; pon() }, medidas(TODO, JUSTO, abajo = dp(12))); addView(g, medidas(TODO, dp(210))); addView(num, medidas(TODO, JUSTO, arriba = dp(8))) }, medidas(TODO, JUSTO, arriba = dp(16))); pon()
    }
    private fun nombrar() { val x = a ?: return; Hoja(context, "¿Cómo le ponemos?", true) { h -> val n = context.campo("Nombre", x.nombre).apply { setSelectAllOnFocus(true) }; addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(context.boton("Guardar", true) { val s = n.text.toString().trim(); if (s.isNotEmpty()) { a = x.con(s); Archivos.renombrar(cualId, s); pintar() }; h.dismiss() }, medidas(TODO, dp(52), arriba = dp(14))) } }
    private fun compartir() { val x = a ?: return; val z = u; val app = context.applicationContext; fun va(csv: Boolean) { thread { val si = runCatching { Respaldo.investigacion(app, csv).writeText(if (csv) Archivos.csv(x, z!!) else Archivos.texto(x)) }.isSuccess; post { if (si) mandar(context, if (csv) Respaldo.uriCsv else Respaldo.uriTexto, if (csv) "text/csv" else "text/plain", x.nombre) } } }
        if (z == null) { va(false); return }; Hoja(context, "Compartir como…") { h -> addView(context.opcion(R.drawable.ic_nota, "Resumen", "Un texto con todos los datos") { h.dismiss(); va(false) }); addView(context.opcion(R.drawable.ic_tablero, "Tabla para Excel", "${z.n} mediciones, cada una con su hora") { h.dismiss(); va(true) }) } }
}

/** Con cuál compararla: primero las de la misma clase. */
@SuppressLint("ViewConstructor")
class EscogeOtraPagina(c: Context, private val casa: Anfitrion, private val a: Archivo) : Pagina(c, "¿Con cuál la comparo?", casa::cerrar) {
    init { thread { val v = Archivos.todos().filter { it.id != a.id && it.tipo == a.tipo }.take(80); post {
        if (v.isEmpty()) parrafo("Todavía no hay otra de «${(Archivos.TIPOS[a.tipo] ?: "este tipo").lowercase()}». Cuando tengas dos, aquí las pones frente a frente.", 10) else tarjeta(6) { v.forEach { b -> addView(c.opcion(iconoDe(b.tipo), b.nombre, "${f("EEE d MMM, h:mm a", b.desde).replace(".", "")} · ${b.resumen}") { casa.cerrar(); casa.abrir(FrentePagina(c, casa, a.id, b.id)) }.apply { findViewWithTag<TextView>("nota")?.apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END } }) } } } } }
}
/** Dos investigaciones encimadas desde el mismo arranque, y sus datos frente a frente. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class FrentePagina(c: Context, casa: Anfitrion, a: Long, b: Long) : Pagina(c, "Frente a frente", casa::cerrar) {
    private val otro = PALETA[0]
    init { thread { val x = Archivos.leer(a); val y = Archivos.leer(b); post { if (x == null || y == null) parrafo("Una de las dos ya no está.", 10) else pintar(x.first, x.second, y.first, y.second) } } }
    private fun pintar(x: Archivo, u: Curva?, y: Archivo, w: Curva?) {
        val c = context; fun quien(q: Archivo, col: Int) = c.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(14), dp(12), dp(12), dp(12)); addView(View(c).apply { background = placa(col, dp(3).toFloat()) }, medidas(dp(28), dp(5), abajo = dp(8))); addView(c.texto(q.nombre, 16f, Color.TEXTO, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }); addView(c.texto(f("d MMM, h:mm a", q.desde).replace(".", ""), 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(2))) }
        cuerpo.addView(c.fila { gravity = Gravity.TOP; addView(quien(x, Color.VERDE), medidas(0, JUSTO, 1f, der = dp(5))); addView(quien(y, otro), medidas(0, JUSTO, 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(6)))
        if (u != null && w != null && "metros" !in u.columnas) curva(u, w) else if (u != null && w != null) curva(u, w, true)
        // Solo lo que las dos tienen; lo demás no se puede comparar
        val m = y.datos.toMap(); val filas = x.datos.filter { it.first in m && it.second.length <= 40 && (m[it.first]?.length ?: 99) <= 40 }; if (filas.isEmpty()) { parrafo("No tienen datos en común.", 14); return }
        tarjeta(14) { filas.forEach { (k, v) -> val o = m[k]!!; val g = gana(k, v, o); addView(c.columna { setPadding(dp(18), dp(9), dp(18), dp(9)); addView(c.texto(k, 14f, Color.SUAVE)); addView(c.fila { addView(c.texto(v, 16f, if (g > 0) Color.BIEN else Color.TEXTO, g > 0).apply { fontFeatureSettings = "tnum" }, medidas(0, JUSTO, 1f, der = dp(8))); addView(c.texto(o, 16f, if (g < 0) Color.BIEN else Color.TEXTO, g < 0).apply { fontFeatureSettings = "tnum" }, medidas(0, JUSTO, 1f, izq = dp(8))) }, medidas(TODO, JUSTO, arriba = dp(2))) }) } }
        parrafo("En verde, la que salió mejor. Diferencias chicas son normales entre una medición y otra.", 14).textSize = 14f; cuerpo.enCascada()
    }
    /** 1 si gana la primera, -1 la segunda, 0 si no se puede decir o van casi iguales. */
    private fun gana(k: String, a: String, b: String): Int { val n = k.lowercase(); val menos = "ping" in n || "variación" in n || "dns" in n || "tarda" in n || "se pierde" in n; val mas = n.startsWith("llega al módem") || "mbps" in a.lowercase() && "mbps" in b.lowercase() || "señal" == n; if (!menos && !mas || "normal" in n || "enlace" in n) return 0
        fun num(s: String) = Regex("-?[0-9]+(\\.[0-9]+)?").find(s)?.value?.toFloatOrNull()
        val x = num(a) ?: return 0; val y = num(b) ?: return 0; if (kotlin.math.abs(x - y) < maxOf(kotlin.math.abs(x), kotlin.math.abs(y)) * .06f) return 0; return if ((x > y) != menos) 1 else -1 }
    private fun curva(u: Curva, w: Curva, metros: Boolean = false) {
        val c = context; val hay = listOf("bajada_mbps" to "Velocidad", "ping_ms" to "Ping", "senal_dbm" to "Señal").filter { (k, _) -> listOf(u, w).all { z -> z.de(k)?.count { !it.isNaN() }?.let { it > 1 } == true } }; if (hay.isEmpty()) return
        val paso = maxOf(u.cada, w.cada); val n = maxOf(u.n * u.cada, w.n * w.cada).div(paso).toInt().coerceIn(2, 1800); var cual = hay[0].first; val num = c.texto("", 15f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }
        /** Las dos con el mismo paso, contando desde que cada una empezó. */
        fun parejo(z: Curva) = z.de(cual)!!.let { v -> FloatArray(n) { i -> val k = (i * paso / z.cada).toInt(); if (metros) v.getOrElse(i) { Float.NaN } else v.getOrElse(k) { Float.NaN } } }
        fun dice(v: Float) = when { v.isNaN() -> "nada"; cual == "ping_ms" -> mseg(v); cual == "senal_dbm" -> "${v.toInt()} dBm"; else -> "${mbps(v)} Mbps" }
        fun a(i: Int) = if (metros) "$i m" else (i * paso).toInt().let { if (it < 60) "$it s" else "${it / 60}:${"%02d".format(it % 60)}" }
        var p = parejo(u); var q = parejo(w); val g = GraficaView(c) { i -> num.text = if (i == null) "Desliza el dedo para comparar cada momento" else "${dice(p[i])} contra ${dice(q[i])}, a ${a(i)}" }
        fun pon() { p = parejo(u); q = parejo(w); val cada = (n / 4).coerceAtLeast(1); g.poner(listOf(GraficaView.Traza(p, Color.VERDE, false), GraficaView.Traza(q, otro, false)), false, if (cual == "senal_dbm") null else 0f, rotulo = { dice(it) }) { i -> if (i % cada == 0) a(i) else null } }
        tarjeta(12) { setPadding(dp(14), dp(14), dp(14), dp(12)); if (hay.size > 1) addView(Segmentos(c, hay.map { it.second }, 0) { cual = hay[it].first; pon() }, medidas(TODO, JUSTO, abajo = dp(12))); addView(g, medidas(TODO, dp(210))); addView(num, medidas(TODO, JUSTO, arriba = dp(8))) }; pon()
    }
}

// ------------------------------------------------------------------ Cuánto va a tardar
/** Lo que tarda un archivo con la velocidad que de verdad da tu internet. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class TardaPagina(c: Context, casa: Anfitrion) : Pagina(c, "¿Cuánto va a tardar?", casa::cerrar) {
    private val campo = c.campoNumero("500", Mem.s("tardaPesa") ?: ""); private var gigas = Mem.b("tardaGB", false); private val num = c.texto("", 44f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; includeFontPadding = false; accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }; private val sub = c.texto("", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }; private val r = c.columna()
    private var normal = 0f; private var deSiempre = true; private var mejor = 0f; private var hora = -1
    init {
        parrafo("¿Cuánto pesa lo que quieres bajar?", 4)
        cuerpo.addView(c.fila { addView(campo, medidas(0, JUSTO, 1f, der = dp(10))); addView(Segmentos(c, listOf("MB", "GB"), if (gigas) 1 else 0) { gigas = it == 1; Mem.pon("tardaGB", gigas); pintar() }, medidas(dp(140), JUSTO)) }, medidas(TODO, JUSTO, arriba = dp(12)))
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(34))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(8), der = dp(8))); cuerpo.addView(r, medidas(TODO, JUSTO, arriba = dp(10)))
        parrafo("Sale de lo que tu internet ha dado de verdad, no de lo que prometen. Si el sitio es lento, tarda más: eso no lo decide tu red.", 16).textSize = 14f
        campo.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun afterTextChanged(s: android.text.Editable?) { Mem.pon("tardaPesa", s.toString()); pintar() } })
    }
    override fun alMostrar() { thread { val v = Caja.leer(Motor.estado.red.ifEmpty { null }); val h = Caja.porHora(v); val n = Caja.normal(); val p = com.lalocf.wifidriver.red.Resultado.guardados().firstOrNull()?.bajada ?: 0f
        // Sin pruebas de velocidad todavía hay de dónde: el último «¿Por qué va lento?» o lo que ya se ha descargado
        val otra = if (n > 0 || p > 0) 0f else Archivos.todos().firstOrNull { it.tipo == Archivos.LENTO }?.datos?.firstOrNull { it.first == "Velocidad" }?.second?.substringBefore(" ")?.toFloatOrNull() ?: h.filterNotNull().maxOrNull() ?: 0f
        post { deSiempre = n > 0; normal = if (n > 0) n else if (p > 0) p else otra; val b = h.withIndex().filter { it.value != null }.maxByOrNull { it.value!! }; mejor = b?.value ?: 0f; hora = b?.index ?: -1; pintar() } } }
    private fun dura(mb: Float, vel: Float) = (mb * 8 / vel).toLong().coerceAtLeast(1).let { if (it < 600) Grabacion.justo(it) else tiempo(it) }
    private fun pintar() { r.vaciar(); val x = campo.text.toString().replace(',', '.').toFloatOrNull() ?: 0f; val mb = x * if (gigas) 1024 else 1
        if (normal <= 0) { num.text = "—"; sub.text = "Todavía no sé qué velocidad te da tu internet. Haz una prueba de velocidad y regresa."; return }
        if (mb <= 0) { num.text = "—"; sub.text = "Escribe el peso. Lo dice la página donde lo vas a bajar."; return }
        num.text = dura(mb, normal); sub.text = (if (deSiempre) "a tu velocidad de siempre" else "a la velocidad que te medí la última vez") + ", ${mbps(normal)} Mbps"
        r.addView(context.tarjeta { if (hora >= 0 && mejor > normal * 1.15f) addView(context.renglon("A tu mejor hora, como a las ${if (hora % 12 == 0) 12 else hora % 12} ${if (hora < 12) "am" else "pm"}", dura(mb, mejor), Color.BIEN))
            addView(context.renglon("Baja por segundo", "${"%.1f".format(normal / 8)} MB")); if (Paquete.puesto) { val q = Paquete.quedan(); addView(context.renglon("De lo que te queda", if (q <= 0) "Ya no te quedan GB" else if (mb > q) "No te alcanza: quedan ${"%.1f".format(q / 1024)} GB" else "Usa el ${"%.0f".format(mb / q * 100)} %", if (mb > q) Color.ROJO else Color.TEXTO)) } }) }
}
