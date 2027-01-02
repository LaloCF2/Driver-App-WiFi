package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Lo que las pantallas le piden a la actividad. */
interface Anfitrion {
    fun abrir(p: Pagina)
    /** Pone otra en el lugar de la que está encima. */
    fun cambiar(p: Pagina)
    fun cerrar()
    fun registro()
    /** Pide el permiso con el que Android deja leer el nombre del Wi-Fi. */
    fun pedirNombre()
    /** Pide permisos y dice si la persona los dio todos. */
    fun permisos(vararg p: String, f: (Boolean) -> Unit)
    /** [todo]: la copia completa y no solo las contraseñas. */
    fun compartirCopia(todo: Boolean = false)
    fun traerCopia()
    /** Pide el permiso de VPN si falta y dice si se tiene. */
    fun pedirVpn(f: (Boolean) -> Unit)
    /** Vuelve a dibujar todo con los colores nuevos. */
    fun repintar()
}

private val ES = Locale("es", "MX")

// ------------------------------------------------------------------ Velocidad
class VelocidadSeccion(c: Context, casa: Anfitrion) : Pagina(c, "Velocidad") {
    private val medidor = MedidorView(c); private val donde = c.texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER }
    private val boton: TextView; private val resultado = c.columna(); private val lista = c.columna(); private val vivo = LineaView(c, 110, 0f, null, 2f) { "%.0f Mbps".format(it) }; private val serie = Serie(110); private val cajaVivo = c.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12)); visibility = GONE; addView(vivo, medidas(TODO, dp(96))) }; private val elige = c.opcion(R.drawable.ic_mundo, "Servidor", "El más cercano") { elegir() }
    private var prueba: PruebaVelocidad? = null; private var servidor: Servidor? = null; private var etapa = Etapa.LISTA; private var gastado = 0L

    init {
        cuerpo.addView(medidor, medidas(TODO, dp(270))); cuerpo.addView(donde, medidas(TODO, JUSTO))
        boton = c.boton("Empezar prueba", true) { if (prueba == null) empezar() else { prueba?.cancelar(); boton().text = "Cancelando…" } }
        cuerpo.addView(boton, medidas(TODO, dp(54), arriba = dp(16)))
        cuerpo.addView(Segmentos(c, listOf("Completa", "Rápida"), Mem.n("pruebaRapida", 0)) { Mem.pon("pruebaRapida", it); Toast.makeText(c, if (it == 1) "Dura la mitad y gasta menos. Es un poco menos exacta" else "La más exacta. Con internet rápido gasta más datos", Toast.LENGTH_SHORT).show() }, medidas(TODO, JUSTO, arriba = dp(12)))
        cuerpo.addView(cajaVivo, medidas(TODO, JUSTO, arriba = dp(12))); cuerpo.addView(resultado, medidas(TODO, JUSTO, arriba = dp(12)))
        tarjeta(12) { addView(c.opcion(R.drawable.ic_lupa, "¿Por qué va lento?", "Encuentra al culpable en un minuto") { casa.abrir(LentoPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_pulso, "Historial", "Tu velocidad por hora, día, semana y mes") { casa.abrir(HistorialPagina(c, casa)) }); addView(elige); addView(c.opcion(R.drawable.ic_ajustes, "Afinar velocidad", "Encuentra los ajustes que más dan en tu casa") { casa.abrir(AfinarPagina(c, casa)) }) }
        cuerpo.addView(lista, medidas(TODO, JUSTO)); pintarLista(); Resultado.guardados().firstOrNull()?.let { reposo() }
    }
    private fun boton() = boton
    private fun reposo() { medidor.titulo = "Listo"; medidor.texto = "0"; medidor.poner(0f) }
    override fun alMostrar() { if (prueba == null) donde.text = "Se mide: ${Web.redActual(context)}" }
    override fun alCambiar() = alMostrar()

    private fun empezar() {
        val red = Web.redActual(context); donde.text = "Se mide: $red"; if (red == "Sin conexión") { avisar("No hay internet para medir."); return }
        resultado.vaciar(); boton.text = "Cancelar"; medidor.texto = null; keepScreenOn = true; serie.limpiar(); vivo.poner(); cajaVivo.visibility = VISIBLE
        prueba = PruebaVelocidad(servidor, red, { e, v, a -> post {
            if (prueba == null) return@post
            if (e != etapa) { etapa = e; medidor.poner(0f) }
            medidor.color = if (e == Etapa.SUBIDA) PALETA[0] else Color.VERDE; medidor.avance = a
            medidor.titulo = when (e) { Etapa.SERVIDOR -> "Buscando servidor"; Etapa.PING -> "Midiendo ping"; Etapa.BAJADA -> "Bajada"; Etapa.SUBIDA -> "Subida"; Etapa.LISTA -> "Terminado"; Etapa.FALLO -> "No se pudo" }
            if (e == Etapa.BAJADA || e == Etapa.SUBIDA) { medidor.poner(v); serie.mas(v); vivo.poner(LineaView.Trazo(serie.ultimos(110), medidor.color)) } else medidor.invalidate()
        } }, { r, falla -> post {
            gastado = prueba?.gastado ?: 0; prueba = null; keepScreenOn = false; cajaVivo.visibility = GONE; boton.text = "Empezar prueba"; etapa = Etapa.LISTA
            if (r != null) { medidor.titulo = "Bajada"; medidor.color = Color.VERDE; medidor.texto = mbps(r.bajada); medidor.poner(r.bajada); mostrar(r); pintarLista() }
            else { reposo(); if (falla.isNotEmpty()) avisar("No se pudo medir: $falla. Revisa que haya internet e inténtalo otra vez.") }
        } }, Mem.n("pruebaRapida", 0) == 1).also { it.empezar() }
    }
    private fun avisar(s: String) { resultado.vaciar(); resultado.addView(context.texto(s, 15f, Color.ROJO).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(4))) }

    private fun mostrar(r: Resultado) {
        resultado.vaciar()
        fun cifra(n: String, v: String, sub: String, col: Int) = context.columna {
            background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(texto2(n, 14f, col)); addView(texto2(v, 22f, Color.TEXTO, true)); addView(texto2(sub, 14f, Color.SUAVE))
        }
        resultado.addView(context.fila {
            addView(cifra("Bajada", "${mbps(r.bajada)} Mbps", megabytes((r.bajada * 125000).toLong()), Color.VERDE), medidas(0, JUSTO, 1f, der = dp(5)))
            addView(cifra("Subida", "${mbps(r.subida)} Mbps", megabytes((r.subida * 125000).toLong()), PALETA[0]), medidas(0, JUSTO, 1f, izq = dp(5)))
        })
        val sube = r.conCarga - r.ping
        resultado.addView(context.tarjeta {
            addView(context.renglon("Ping", mseg(r.ping), colorPing(r.ping))); addView(context.renglon("Variación del ping", mseg(r.variacion)))
            addView(context.renglon("Ping mientras descargas", mseg(r.conCarga), colorPing(r.conCarga)))
            addView(context.renglon("Servidor", r.servidor)); if (r.proveedor.isNotEmpty()) addView(context.renglon("Tu internet", r.proveedor)); if (gastado > 0) addView(context.renglon("Gastó la prueba", tamano(gastado)))
        }, medidas(TODO, JUSTO, arriba = dp(10)))
        comparar(r)?.let { (s, col) -> resultado.addView(context.texto(s, 16f, col, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(14), abajo = dp(4))) }
        fun alcanza(n: String, si: Boolean) = context.renglon(n, if (si) "Sí" else "Justo o no", if (si) Color.BIEN else Color.AMBAR)
        resultado.addView(context.tarjeta {
            addView(context.texto("Para qué te alcanza", 15f, Color.TEXTO, true).apply { setPadding(dp(18), dp(8), dp(18), dp(4)) })
            addView(alcanza("Video en 4K", r.bajada >= 25)); addView(alcanza("Videollamadas", r.bajada >= 4 && r.subida >= 3 && r.ping < 200)); addView(alcanza("Juegos en línea", r.ping < 90 && r.variacion < 25 && r.bajada >= 3)); addView(alcanza("Subir videos", r.subida >= 10))
        }, medidas(TODO, JUSTO, arriba = dp(10)))
        if (sube > 60) resultado.addView(context.texto("El ping sube ${sube.toInt()} ms cuando se descarga algo. Para jugar, pausa descargas y actualizaciones" + (if (Ajustes.prioridad) "." else ", o prende «Juegos primero» en Ajustes."), 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4), der = dp(4)))
        resultado.entrar()
    }
    /** Contra lo que has medido antes en esa misma red. */
    private fun comparar(r: Resultado): Pair<String, Int>? { val v = Resultado.guardados().filter { it.red == r.red && it.cuando < r.cuando }.map { it.bajada }.sorted(); if (v.size < 2) return null; val m = v[v.size / 2]; val p = ((r.bajada / m - 1) * 100).toInt()
        return if (r.bajada > v.last()) "La mejor de tus ${v.size + 1} pruebas en esta red" to Color.BIEN else if (p > 12) "$p % más rápido que de costumbre" to Color.BIEN else if (p < -12) "${-p} % más lento que de costumbre" to Color.AMBAR else "Como de costumbre" to Color.TEXTO }
    private fun LinearLayout.texto2(s: String, t: Float, c: Int, n: Boolean = false) = context.texto(s, t, c, n).apply { maxLines = 1; fontFeatureSettings = "tnum" }

    private fun elegir() {
        Hoja(context, "Servidor") { h ->
            val estado = context.texto("Midiendo cuál está más cerca…", 15f, Color.SUAVE); addView(estado, medidas(TODO, JUSTO, arriba = dp(8))); val l = context.columna(); addView(l, medidas(TODO, JUSTO, arriba = dp(8)))
            fun poner(s: Servidor?) { servidor = s; elige.findViewWithTag<TextView>("nota").text = s?.nombre ?: "El más cercano"; h.dismiss() }
            l.addView(context.renglonTocable("El más cercano", "Automático") { poner(null) })
            thread { val s = runCatching { Servidores.cercanos() }.getOrDefault(emptyList()); post { estado.text = if (s.isEmpty()) "No se pudo traer la lista. Revisa tu internet." else "${s.size} servidores públicos de LibreSpeed"; s.take(20).forEach { x -> l.addView(context.renglonTocable(x.nombre, mseg(x.ms)) { poner(x) }) } } }
        }
    }

    private fun pintarLista() {
        lista.vaciar(); val g = Resultado.guardados(); if (g.isEmpty()) return
        lista.addView(context.fila { addView(context.texto("Tus pruebas", 16f, Color.TEXTO, true), medidas(0, JUSTO, 1f, izq = dp(4))); addView(context.enlace("Borrar") { Resultado.guardar(emptyList()); pintarLista() }) }, medidas(TODO, JUSTO, arriba = dp(18)))
        val f = SimpleDateFormat("d MMM, h:mm a", ES)
        lista.addView(context.tarjeta { g.take(12).forEach { r -> addView(context.columna {
            setPadding(dp(18), dp(10), dp(18), dp(10)); tocable(0, 14) { mostrar(r.also { gastado = 0 }); arriba() }
            addView(context.fila { addView(texto2("↓ ${mbps(r.bajada)}", 16f, Color.VERDE, true), medidas(0, JUSTO, 1f)); addView(texto2("↑ ${mbps(r.subida)}", 16f, PALETA[0], true), medidas(0, JUSTO, 1f)); addView(texto2("${r.ping.toInt()} ms", 16f, Color.TEXTO), medidas(JUSTO, JUSTO)) })
            addView(texto2("${f.format(Date(r.cuando))} · ${r.red}", 13f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(2)))
        }) } })
    }
}
fun Context.renglonTocable(n: String, v: String, f: () -> Unit) = fila { setPadding(dp(6), dp(12), dp(6), dp(12)); minimumHeight = dp(48); tocable(0, 12) { f() }; addView(texto(n, 15f), medidas(0, JUSTO, 1f, der = dp(10))); addView(texto(v, 14f, Color.SUAVE)) }

// ------------------------------------------------------------------ Canales
class CanalesSeccion(c: Context, private val casa: Anfitrion) : Pagina(c, "Canales") {
    private val grafica = CanalesView(c); private val consejo: TextView; private val tabla = c.columna(); private val lista = c.columna(); private var cinco = false; private val bandas = c.fila(); private var vistas: List<Red>? = null; private val buscar: TextView; private val router: View

    init {
        cabeza.addView(c.enlace("Buscar") { Motor.buscar() }.also { buscar = it }, medidas(JUSTO, dp(48), der = dp(8)))
        cuerpo.addView(bandas, medidas(TODO, JUSTO))
        tarjeta(4) { setPadding(dp(12), dp(8), dp(12), dp(6)); addView(grafica, medidas(TODO, dp(230))) }
        consejo = parrafo("", 12)
        router = c.boton("Abrir la página del router") { conCandado(context) { Motor.estado.ip?.let { abrirWeb(context, "http://${Ip.texto(it.puerta)}/") } } }; cuerpo.addView(router, medidas(TODO, dp(50), arriba = dp(12)))
        cuerpo.addView(c.boton("¿Por qué voy en 20 o 40 MHz?") { casa.abrir(AnchoPagina(c, casa)) }, medidas(TODO, dp(50), arriba = dp(10)))
        cuerpo.addView(tabla, medidas(TODO, JUSTO)); cuerpo.addView(lista, medidas(TODO, JUSTO)); alCambiar()
    }
    override fun alMostrar() { if (Motor.encendido && Motor.estado.antenas.isEmpty()) Motor.buscar(); vistas = null; alCambiar() }
    override fun alCambiar() {
        val e = Motor.estado; buscar.visibility = if (Motor.encendido) VISIBLE else INVISIBLE; router.visibility = if (e.fase == Fase.EN_LINEA && e.ip?.puerta != 0) VISIBLE else GONE
        if (vistas === e.antenas) return
        vistas = e.antenas; val hay5 = e.antenas.any { it.frecuencia > 3000 }; bandas.vaciar(); if (!hay5) cinco = false
        else bandas.addView(Segmentos(context, listOf("2.4 GHz", "5 GHz"), if (cinco) 1 else 0) { cinco = it == 1; vistas = null; alCambiar() }, medidas(TODO, JUSTO, abajo = dp(8)))
        val mia = Motor.informacion()["bssid"] ?: ""; grafica.poner(e.antenas, mia, cinco); tabla.vaciar(); lista.vaciar()
        val l = e.antenas.filter { it.frecuencia > 3000 == cinco }
        if (l.isEmpty()) { consejo.text = if (Motor.encendido) "Toca Buscar para escuchar qué redes hay cerca." else "Conecta el adaptador para ver qué canales están ocupados."; return }
        val yo = l.firstOrNull { it.bssid == mia }; val canales = if (cinco) listOf(36, 40, 44, 48, 149, 153, 157, 161) else listOf(1, 6, 11)
        val puntos = canales.map { it to estorbo(l.filter { r -> r !== yo }, it) }.sortedBy { it.second }; val mejor = puntos.first().first
        val tuyo = yo?.let { estorbo(l.filter { r -> r !== it }, it.canal) }
        consejo.text = when {
            yo == null -> "El canal más libre es el $mejor."
            yo.canal == mejor || (tuyo != null && tuyo <= puntos.first().second * 1.25f + 2) -> "Tu router está en el canal ${yo.canal}, que es de los más libres. No hace falta cambiarlo."
            else -> "Tu router está en el canal ${yo.canal}. El $mejor está más libre: cambiarlo puede darte más velocidad y mejor ping. El canal lo decide el router, así que se cambia en su página."
        }
        fun sec(s: String) = context.texto(s, 16f, Color.TEXTO, true)
        tabla.addView(sec("Qué tan ocupado está cada canal"), medidas(TODO, JUSTO, arriba = dp(24), abajo = dp(10), izq = dp(4)))
        tabla.addView(context.tarjeta { setPadding(dp(18), dp(10), dp(18), dp(10)); (if (cinco) canales else (1..13).toList()).forEach { k ->
            val x = estorbo(l.filter { it !== yo }, k); val nivel = (x / 170f).coerceIn(.02f, 1f); val col = if (nivel < .3f) Color.BIEN else if (nivel < .65f) Color.AMBAR else Color.ROJO
            addView(context.fila { addView(context.texto("$k", 14f, if (k == yo?.canal) Color.VERDE else Color.TEXTO, k == yo?.canal).apply { fontFeatureSettings = "tnum" }, medidas(dp(34), JUSTO)); addView(View(context).apply { background = placa(col, dp(4).toFloat()) }, medidas(0, dp(8), nivel)); addView(View(context), medidas(0, dp(8), 1.02f - nivel)); addView(context.texto(if (k == yo?.canal) "el tuyo" else if (k == mejor) "el mejor" else "", 13f, Color.SUAVE).apply { gravity = Gravity.END }, medidas(dp(62), JUSTO)) }, medidas(TODO, dp(26)))
        } })
        lista.addView(sec("${l.size} puntos de acceso"), medidas(TODO, JUSTO, arriba = dp(24), abajo = dp(10), izq = dp(4)))
        lista.addView(context.tarjeta { l.forEach { r -> addView(context.fila {
            setPadding(dp(16), dp(10), dp(14), dp(10)); tocable(0, 14) { casa.abrir(DetalleRed(context, r, r.bssid == mia, casa)) }
            addView(context.columna { addView(context.texto(r.nombre.ifEmpty { "Red oculta" }, 16f, if (r.bssid == mia) Color.VERDE else Color.TEXTO, r.bssid == mia).apply { maxLines = 1 }); addView(context.texto("Canal ${r.canal} · ${r.ancho} MHz" + (if (r.generacion > 0) " · WiFi ${r.generacion}" else "") + if (Ajustes.fijo == r.bssid) " · fijado" else "", 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f, der = dp(8)))
            addView(context.texto("${r.senal} dBm", 14f, colorSenal(r.senal)).apply { fontFeatureSettings = "tnum" })
        }) } })
    }
    /** Suma lo que le cae encima a un canal: cuenta más lo fuerte y lo cercano. */
    private fun estorbo(l: List<Red>, canal: Int): Float { val f = if (cinco) 5000 + 5 * canal else 2407 + 5 * canal; return l.sumOf { r ->
        val centro = r.frecuencia + if (r.ancho == 40) (if (r.lado == 3) -10 else 10) else 0; val junto = (r.ancho / 2f + 10 - kotlin.math.abs(centro - f)) / 20f
        if (junto <= 0) 0.0 else (junto.coerceAtMost(1f) * (r.senal + 95).coerceIn(2, 60) * if (r.carga >= 0) .5f + r.carga / 100f else .8f).toDouble()
    }.toFloat() }
}
fun abrirWeb(c: Context, u: String) { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }.onFailure { Toast.makeText(c, "No hay navegador para abrirlo", Toast.LENGTH_SHORT).show() } }
fun copiar(c: Context, etiqueta: String, texto: String) { runCatching { (c.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText(etiqueta, texto)); Toast.makeText(c, "Copiado: $texto", Toast.LENGTH_SHORT).show() } }

/** Un resumen de la red en texto, para guardar o mandar. */
fun reporte(c: Context) {
    val e = Motor.estado; val sb = StringBuilder()
    val f = SimpleDateFormat("d MMM yyyy, h:mm a", ES)
    sb.append("Reporte de red · WiFi Driver\n").append(f.format(Date())).append("\n\n")
    sb.append("Saliendo por: ").append(Web.redActual(c)).append("\n")
    if (e.fase == Fase.EN_LINEA) {
        sb.append("Red: ").append(e.red).append("\n")
        if (e.enlace.isNotEmpty()) sb.append("Enlace: ").append(e.enlace).append("\n")
        if (e.senal < 0) sb.append("Señal: ").append(e.senal).append(" dBm\n")
        e.ip?.let { sb.append("IP: ").append(Ip.texto(it.direccion)).append(" · Router: ").append(Ip.texto(it.puerta)).append("\n") }
        e.internet?.let { sb.append("Internet: ").append(it).append("\n") }
    } else {
        val n = Enlaces.leer(c)
        if (n.transporte == Transporte.WIFI) { sb.append("Wi-Fi: ").append(n.nombre ?: "(sin permiso de nombre)").append("\n"); if (n.senal < 0) sb.append("Señal: ").append(n.senal).append(" dBm\n"); if (n.velocidadMbps > 0) sb.append("Enlace: ").append(n.velocidadMbps).append(" Mbps\n"); if (n.frecuencia > 0) sb.append("Banda: ").append(n.banda).append(" · canal ").append(n.canal).append("\n") }
        n.ip?.let { sb.append("IP: ").append(it).append(n.puerta?.let { g -> " · Router: $g" } ?: "").append("\n") }
        if (n.dns.isNotEmpty()) sb.append("DNS: ").append(n.dns.joinToString(", ")).append("\n")
    }
    Resultado.guardados().firstOrNull()?.let { sb.append("\nÚltima prueba de velocidad:\n  Bajada ").append(mbps(it.bajada)).append(" Mbps · Subida ").append(mbps(it.subida)).append(" Mbps · Ping ").append(mseg(it.ping)).append("\n") }
    val arriba = Cortes.arriba(); val abajo = Cortes.abajo()
    if (arriba + abajo > 0) { sb.append("\nVigilancia de internet:\n  ").append("%.1f%% del tiempo con internet".format(arriba * 100.0 / (arriba + abajo))).append(if (abajo > 0) " · ${tiempo(abajo)} sin internet" else "").append("\n") }
    Filtro.bloqueadosEn(7).let { if (it > 0) sb.append("\nAnuncios bloqueados: ").append(Filtro.bloqueadosEn(1)).append(" hoy, ").append(it).append(" en 7 días\n") }
    runCatching { c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sb.toString()).putExtra(Intent.EXTRA_SUBJECT, "Reporte de red"), "Compartir el reporte")) }
}

// ------------------------------------------------------------------ Herramientas
/** Una herramienta. [palabras] son otras formas de buscarla. */
class Util(val icono: Int, val titulo: String, val nota: String, val palabras: String, val abre: () -> Unit)
/** Un renglón de la lista: una herramienta sola, o varias parecidas que se abren juntas, cada una en su pestaña. */
class Familia(val icono: Int, val titulo: String, val nota: String, val v: List<Util>)
/** Un grupo que se abre y se cierra. Solo uno abierto a la vez, para que la lista nunca se haga eterna. */
@SuppressLint("ViewConstructor")
private class Grupo(c: Context, icono: Int, val titulo: String, resumen: String, private val v: List<Familia>, private val usa: (Util) -> Unit, private val alTocar: (Grupo) -> Unit) : LinearLayout(c) {
    private val dentro = c.columna { visibility = GONE; setPadding(0, 0, 0, dp(8)) }; private val punta = c.icono(R.drawable.ic_sigue, Color.SUAVE, 20); var abierto = false; private set
    init {
        orientation = VERTICAL; background = placa(Color.PIEZA, dp(20).toFloat()); clipToOutline = true
        addView(c.fila { minimumHeight = dp(76); setPadding(dp(16), dp(12), dp(16), dp(12)); addView(android.widget.ImageView(c).apply { setImageResource(icono); imageTintList = android.content.res.ColorStateList.valueOf(Color.VERDE); background = placa(Color.PIEZA_ALTA, dp(14).toFloat()); setPadding(dp(11), dp(11), dp(11), dp(11)) }, medidas(dp(46), dp(46), der = dp(14)))
            addView(c.columna { addView(c.texto(titulo, 17f, Color.TEXTO, true)); addView(c.texto(resumen, 14f, Color.SUAVE).apply { maxLines = 2; setLineSpacing(0f, 1.08f) }) }, medidas(0, JUSTO, 1f, der = dp(10))); addView(punta, medidas(dp(20), dp(20))); contentDescription = "$titulo, ${v.sumOf { it.v.size }} herramientas"; tocable(0, 20) { alTocar(this@Grupo) } })
        addView(dentro, medidas(TODO, JUSTO))
    }
    private fun fijar(f: Familia) { if (f.v.size == 1) { fijarEnInicio(context, f.v[0].titulo); return }; Hoja(context, "¿Cuál pongo en el inicio?") { h -> f.v.forEach { u -> addView(context.opcion(u.icono, u.titulo, if (u.titulo in Inicio.fijas()) "Ya está. Toca para quitarla" else u.nota) { h.dismiss(); fijarEnInicio(context, u.titulo) }) } } }
    fun poner(si: Boolean, anima: Boolean) { if (si == abierto) return; abierto = si; if (si && dentro.childCount == 0) v.forEach { u -> dentro.addView(context.opcion(u.icono, u.titulo, u.nota) { usa(u.v[0]) }.apply { setOnLongClickListener { fijar(u); true } }) }; dentro.visibility = if (si) VISIBLE else GONE; if (anima) { punta.animate().rotation(if (si) 90f else 0f).setDuration(220).start(); if (si) for (i in 0 until dentro.childCount) dentro.getChildAt(i).entrar(i * 26L) } else punta.rotation = if (si) 90f else 0f }
}
class HerramientasSeccion(c: Context, private val casa: Anfitrion) : Pagina(c, "Herramientas", ancha = true) {
    private val todas = ArrayList<Util>(); private val dos = Columnas(c, true, c.dp(10)); private val hallado = c.columna { visibility = GONE }; private val mano = c.columna(); private val campo = c.campo("Buscar: ping, QR, anuncios…"); private val grupos = ArrayList<Grupo>()
    private val cruz = c.icono(R.drawable.ic_cruz, Color.SUAVE).apply { setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = "Borrar la búsqueda"; visibility = INVISIBLE; tocable(0, 23) { limpiar() } }
    /** Regresa a la lista completa. Falso si no había nada escrito. */
    fun limpiar(): Boolean { if (campo.text.isEmpty()) return false; campo.setText(""); campo.clearFocus(); return true }
    override fun arriba() { limpiar(); super.arriba() }
    fun abrir(titulo: String) { val x = todas.firstOrNull { it.titulo == titulo }; if (x == null) Motor.anotar("no hay herramienta «$titulo»") else x.abre() }
    fun titulos() = todas.map { it.titulo }
    fun una(titulo: String) = todas.firstOrNull { it.titulo == titulo }
    private fun sin(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
    private fun cuenta(u: Util) = Mem.pon("uso_${u.titulo}", Mem.n("uso_${u.titulo}", 0) + 1)
    fun usa(u: Util) { cuenta(u); u.abre() }
    private fun grupo(icono: Int, t: String, resumen: String, vararg u: Familia) { u.forEach { todas += it.v }; val g = Grupo(context, icono, t, resumen, u.toList(), ::usa) { x -> val si = !x.abierto; grupos.forEach { if (it !== x) it.poner(false, true) }; x.poner(si, true); Mem.pon("herrAbierto", if (si) x.titulo else "") }; grupos += g; dos.addView(g) }
    init {
        val crea = HashMap<String, () -> Pagina>()
        fun u(i: Int, t: String, n: String, w: String, p: () -> Pagina): Util { crea[t] = p; return Util(i, t, n, w) { casa.abrir(p()) } }
        fun solo(x: Util) = Familia(x.icono, x.titulo, x.nota, listOf(x))
        /** Un solo botón para varias. Se buscan, se fijan y se cuentan por separado, igual que antes. */
        fun varias(i: Int, t: String, n: String, vararg p: Pair<String, Util>): Familia {
            fun pagina(k: Int): Pagina = crea.getValue(p[k].second.titulo)().apply { pestanas(Pestanas(c, p.map { it.first }, k, { fijarEnInicio(c, p[it].second.titulo) }) { otra -> cuenta(p[otra].second); casa.cambiar(pagina(otra)) }) }
            return Familia(i, t, n, p.mapIndexed { k, (_, x) -> Util(x.icono, x.titulo, x.nota, x.palabras) { casa.abrir(pagina(k)) } })
        }
        cuerpo.addView(c.fila { background = placa(Color.PIEZA, dp(26).toFloat()); setPadding(dp(18), 0, dp(6), 0); addView(c.icono(R.drawable.ic_lupa, Color.SUAVE, 22), medidas(dp(22), dp(22))); campo.background = null; campo.setPadding(dp(12), 0, dp(8), 0); campo.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH; addView(campo, medidas(0, dp(52), 1f)); addView(cruz, medidas(dp(46), dp(46))) }, medidas(TODO, JUSTO, arriba = dp(2)))
        cuerpo.isFocusableInTouchMode = true        // si no, el buscador agarra el foco y sale el teclado solo
        cuerpo.addView(hallado, medidas(TODO, JUSTO, arriba = dp(14))); cuerpo.addView(mano, medidas(TODO, JUSTO, arriba = dp(16), abajo = dp(14))); cuerpo.addView(dos, medidas(TODO, JUSTO))
        grupo(R.drawable.ic_pulso, "Mi conexión", "Cómo anda y qué le pasa",
            solo(u(R.drawable.ic_pregunta, "Pregúntale a la app", "Escribe tu duda y te contesta con lo que ya midió", "pregunta duda ayuda chat responder porque") { PreguntaPagina(c, casa) { abrir(it) } }),
            varias(R.drawable.ic_lupa, "¿Qué le pasa a mi internet?", "Por qué va lento, qué falla y qué lo cambió",
                "Por qué va lento" to u(R.drawable.ic_lupa, "¿Por qué va lento?", "Revisa todo el camino y te dice quién tiene la culpa", "lento tarda culpable velocidad causa") { LentoPagina(c, casa) },
                "Revisar" to u(R.drawable.ic_pulso, "Revisar mi conexión", "Un chequeo que te dice qué falla y lo arregla", "diagnostico problema no sirve internet") { DiagnosticoPagina(c, casa) },
                "Por qué cambió" to u(R.drawable.ic_lupa, "¿Por qué cambió la velocidad?", "Busca la causa, un lugar a la vez", "bug lento rapido investigar detective limite tope") { DetectivePagina(c, casa) }),
            varias(R.drawable.ic_velocidad, "Tu historial", "Gráficas, calificación, horas, calendario y récords",
                "Gráficas" to u(R.drawable.ic_velocidad, "Historial", "Velocidad, ping y señal por hora, día, semana y mes", "grafica historia antes") { HistorialPagina(c, casa) },
                "Calificación" to u(R.drawable.ic_nota, "Calificación del día", "Del 0 al 10, y qué le bajó puntos", "nota puntos diario hoy") { NotaPagina(c, casa) },
                "Horas" to u(R.drawable.ic_reloj, "Horas buenas y malas", "A qué horas se pone lento tu internet", "lento horario mapa") { HorasPagina(c, casa) },
                "Calendario" to u(R.drawable.ic_semana, "Calendario de velocidad", "Cada día con su color", "mes dias historial") { CalendarioPagina(c, casa) },
                "Marcas" to u(R.drawable.ic_cohete, "Récords", "Lo más rápido, el mejor ping y la racha sin cortes", "mejor marca maximo historia") { RecordsPagina(c, casa) }),
            varias(R.drawable.ic_pulso, "Ping", "En vivo, por qué brinca y por dónde pasa",
                "En vivo" to u(R.drawable.ic_pulso, "Ping en vivo", "Retraso, variación y paquetes perdidos", "latencia lag") { PingPagina(c, casa) },
                "Por qué brinca" to u(R.drawable.ic_lupa, "¿Por qué brinca el ping?", "Encuentra de dónde salen los brincos y los empareja", "lag picos saltos parejo inestable") { BrincosPagina(c, casa) },
                "Camino" to u(R.drawable.ic_ruta, "Ruta", "Por dónde pasan tus datos y dónde se atoran", "traceroute saltos") { RutaPagina(c, casa) }),
            varias(R.drawable.ic_chip, "Tu adaptador", "Enlace en vivo, examen, salud y todos sus datos",
                "El enlace" to u(R.drawable.ic_pulso, "Enlace en vivo", "A qué velocidad van tus paquetes y cuántos llegan", "tasa mbps acuses modulacion mandar recibir perdidos") { EnlacePagina(c, casa) },
                "Examen" to u(R.drawable.ic_chip, "Examen del chip", "Pruébalo con y sin cable, en el teléfono y la tablet, y compara", "contesta cable comparar funciones firmware antenas registros prueba aic8800") { ExamenPagina(c, casa) },
                "Salud" to u(R.drawable.ic_pulso, "Salud del adaptador", "Si va empeorando, y si es el adaptador o el cable", "sano desgaste cable trabado viejo") { SaludPagina(c, casa) },
                "Todos los datos" to u(R.drawable.ic_info, "Toda la información", "Enlace, señal, router, chip, IP y proveedor", "mac direccion temperatura firmware") { InfoPagina(c, casa) }),
            solo(u(R.drawable.ic_casa, "Cortes de internet", "Cuándo y por cuánto se ha caído la conexión", "caidas se va") { CortesPagina(c, casa) }),
            solo(u(R.drawable.ic_mundo, "DNS más rápido", "Compara y usa el que abra antes las páginas", "cloudflare google adguard") { DnsPagina(c, casa) }))
        grupo(R.drawable.ic_radar, "Señal y lugar", "Radar, cámara y mapas de tu casa",
            solo(u(R.drawable.ic_radar, "Radar", "Apunta hacia tu internet con el giroscopio", "vecinos cerca direccion donde") { RadarPagina(c, casa) }),
            solo(u(R.drawable.ic_camara, "Ver la señal", "Con la cámara, pintada en tu cuarto", "realidad aumentada ar camara") { SenalCamaraPagina(c, casa) }),
            varias(R.drawable.ic_senal, "Medir la señal", "El mejor lugar, en vivo, frío o caliente y metal",
                "Mejor lugar" to u(R.drawable.ic_marca, "El mejor lugar", "Mueve el adaptador y ve dónde rinde más, no solo dónde hay señal", "donde poner colocar rinde enlace sitio") { LugarPagina(c, casa) },
                "En vivo" to u(R.drawable.ic_senal, "Señal en vivo", "Mueve el adaptador y ve dónde agarra mejor", "dbm antena") { SenalPagina(c, casa) },
                "Frío o caliente" to u(R.drawable.ic_antena, "Frío o caliente", "Camina y vibra más mientras más cerca estés", "buscar encontrar modem perdido vibrar") { RastreoPagina(c, "tu internet", casa) { if (Motor.estado.fase == Fase.EN_LINEA) { Motor.medir(); Motor.estado.senal } else Enlaces.leer(c).senal } },
                "Metal" to u(R.drawable.ic_antena, "¿Hay metal estorbando?", "Refrigeradores, tubos y bocinas tapan la señal", "iman magnetometro brujula campo") { MetalPagina(c, casa) },
                "Comparar" to u(R.drawable.ic_antes, "Antes y después", "Mide, mueve el adaptador y ve si ganaste", "comparar mover lugar") { AntesPagina(c, casa) }),
            varias(R.drawable.ic_mapa, "Mapas de tu casa", "Dónde poner el módem, por cuartos y hasta dónde llega",
                "Dónde ponerlo" to u(R.drawable.ic_mapa, "¿Dónde pongo el módem?", "Camina por tu casa y sale el mapa en 3D", "lugar mapa casa giroscopio router colocar") { MapaCasaPagina(c, casa) },
                "Por cuartos" to u(R.drawable.ic_mapa, "Mapa de señal", "Marca cada cuarto y ve dónde llega mejor", "casa plano cuartos") { MapaPagina(c, casa) },
                "Alcance" to u(R.drawable.ic_antena, "Hasta dónde llega", "Camina alejándote y mide el alcance en metros", "alcance distancia lejos rango") { AlcancePagina(c, casa) }))
        grupo(R.drawable.ic_cohete, "Velocidad y juegos", "Afinar, sumar internet, descargas y menos lag",
            varias(R.drawable.ic_cohete, "Ir más rápido", "Lo que se acomoda solo, afinar y el ancho del canal",
                "Lo automático" to u(R.drawable.ic_cohete, "Que agarre lo mejor", "Lo que la app acomoda sola para ir más rápido", "acelerador lento automatico repetidor") { AutoPagina(c, casa) },
                "Afinar" to u(R.drawable.ic_velocidad, "Afinar velocidad", "Encuentra los ajustes que más dan en tu casa", "optimizar mejorar rapido") { AfinarPagina(c, casa) },
                "20 o 40" to u(R.drawable.ic_canales, "20 o 40 MHz", "Por qué va en ese ancho y cómo subirlo", "canal ancho banda") { AnchoPagina(c, casa) }),
            varias(R.drawable.ic_suma, "Más velocidad de verdad", "Sumar dos redes, y lo más que da tu internet",
                "Sumar" to u(R.drawable.ic_suma, "Sumar dos internet", "Que se sumen, o que cada uno haga lo suyo", "juntar dos wifi datos doble doblar pelicula repartir trabajos invertir videos descargas") { SumaPagina(c, casa) },
                "Tu tope" to u(R.drawable.ic_cohete, "Tu tope de verdad", "Lo más que da tu internet, como lo mide una consola", "maximo velocidad consola xbox pico") { TopePagina(c, casa) },
                "¿Alcanza?" to u(R.drawable.ic_video, "¿Alcanza para esto?", "Película, juego o videollamada: qué puedes hacer ahora", "pelicula 4k videollamada directo suficiente") { AlcanzaPagina(c, casa) }),
            varias(R.drawable.ic_reparte, "Por los dos lados", "Cada paquete por dos caminos, y cuánto puede gastar",
                "Por los dos" to u(R.drawable.ic_reparte, "Lo mismo por los dos", "Cada paquete por el adaptador y el teléfono; gana el primero", "duplicar doble lag paquetes perdidos juego") { DoblePagina(c, casa) },
                "Presupuesto" to u(R.drawable.ic_moneda, "Presupuesto de datos", "Cuánto pueden gastar de tus datos las ayudas", "limite megas datos moviles gasto tope") { PresupuestoPagina(c, casa) }),
            varias(R.drawable.ic_bajar, "Descargas", "Bajar archivos y saber cuánto van a tardar",
                "Bajar" to u(R.drawable.ic_bajar, "Descargas", "Con varias conexiones, pausa y a buena hora", "bajar archivo enlace gestor noche") { DescargasPagina(c, casa) },
                "Cuánto tarda" to u(R.drawable.ic_reloj, "¿Cuánto va a tardar?", "Pon lo que pesa y te dice el tiempo de verdad", "tiempo descarga calcular megas gigas") { TardaPagina(c, casa) }),
            solo(u(R.drawable.ic_mundo, "Navegador", "Busca, entra y baja: el archivo lo descarga la app en partes", "google buscar internet pagina web chrome bajar") { NavegadorPagina(c, casa) }),
            varias(R.drawable.ic_juego, "Juegos", "Menos lag, por dónde jugar y qué servidor conviene",
                "Al jugar" to u(R.drawable.ic_juego, "Modo juego", "Lo demás cede solo mientras juegas", "lag gamer fila") { JuegoPagina(c, casa) },
                "Por dónde" to u(R.drawable.ic_ruta, "¿Por dónde juego mejor?", "Compara adaptador, Wi-Fi y datos", "lag comparar") { CompararPagina(c, casa) },
                "Servidores" to u(R.drawable.ic_mundo, "Ping para juegos", "Qué zona del mundo te queda más rápida", "region servidor lag") { JuegosPagina(c, casa) }),
            varias(R.drawable.ic_nota, "Tus partidas", "Cómo salió cada una, y por dónde conviene ir",
                "Partidas" to u(R.drawable.ic_nota, "Mis partidas", "Ping, brincos, en qué minuto y por qué", "resumen juego lag nota brincos") { PartidasPagina(c, casa) },
                "El camino" to u(R.drawable.ic_ruta, "El mejor camino", "Directo o por un servidor de Proton: el que tarde menos", "servidor juego vpn ruta ping") { CaminosPagina(c, casa) }))
        grupo(R.drawable.ic_modem, "Mi módem y mi red", "El dibujo de tu red, velocidad, paquete y cómo se ve",
            varias(R.drawable.ic_ruta, "Las redes de tu casa", "El dibujo, cuál es la mejor y si se estorban",
                "El dibujo" to u(R.drawable.ic_ruta, "Tu red dibujada", "Por dónde pasa tu internet y en qué tramo se atora", "mapa topologia repetidor cable router camino animado") { TuRedPagina(c, casa) },
                "La mejor" to u(R.drawable.ic_estrella, "La mejor de tus redes", "Entra a cada una, mide y se queda en la que gane", "comparar cambiar sola automatico guardadas") { MejorRedPagina(c, casa) },
                "Canales" to u(R.drawable.ic_canales, "Canales de tus redes", "Si se estorban y a cuál moverlas", "canal encimado interferencia aviso") { CanalesCasaPagina(c, casa) }),
            varias(R.drawable.ic_modem, "Tu módem", "Cómo va, cuánto lleva prendido, batería y señal",
                "Cómo va" to u(R.drawable.ic_modem, "Tu módem", "Cómo va, cuánto lleva encendido y cuándo ha volado", "caja negra candado velocidad rapido bait mifi portatil") { ModemPagina(c, casa) },
                "Lo que dice" to u(R.drawable.ic_info, "Batería y señal del módem", "Lo que el módem dice de sí mismo", "4g rsrp cargando hs4") { DatosModemPagina(c, casa) }),
            solo(u(R.drawable.ic_consumo, "Tu paquete", "Cuántos GB quedan y si te dan lo que pagas", "datos gigas plan recarga reporte pdf reclamo") { PaquetePagina(c, casa) }),
            varias(R.drawable.ic_paleta, "Cómo se ve tu módem", "Cuál es, color, luces y antenas",
                "Cuál es" to u(R.drawable.ic_modem, "¿Qué módem es?", "Escoge el dibujo 3D del tuyo", "modelo router repetidor fibra tp-link") { ModeloPagina(c, casa) },
                "A tu gusto" to u(R.drawable.ic_paleta, "Tu módem a tu gusto", "Color, luces y cuántas antenas", "personalizar pintar dibujo") { GustoPagina(c, Motor.estado.red.ifEmpty { Donde.nombre() }, casa) }))
        grupo(R.drawable.ic_reparte, "Conectar y compartir", "Repetidor, códigos QR y tu otro aparato",
            solo(u(R.drawable.ic_reparte, "Repetidor", "El adaptador crea tu propia red", "compartir hotspot zona wifi extender ampliar visitas") { RepetidorPagina(c, casa) }),
            solo(u(R.drawable.ic_doctor, "Doctor de la tele y el Xbox", "Revisa al que esté en tu Repetidor y dice qué le falla", "consola xbox tele lento traba revisar play") { DoctorPagina(c, casa) }),
            solo(u(R.drawable.ic_senal, "¿Qué internet uso?", "Adaptador, datos móviles, Bluetooth y respaldo", "respaldo relevo movil 4g bluetooth cambiar") { FuentePagina(c, casa) }),
            varias(R.drawable.ic_qr, "Códigos QR", "Entrar a una red o compartir la tuya",
                "Leer uno" to u(R.drawable.ic_camara, "Entrar con QR", "Apunta la cámara y el adaptador se conecta", "escanear codigo contrasena leer") { LectorQrPagina(c, casa) },
                "El de tu red" to u(R.drawable.ic_qr, "QR de tu red", "Para conectar a alguien sin dictar la clave", "contrasena compartir codigo clave wifi") { QrPagina(c, casa) }),
            varias(R.drawable.ic_dos, "Tu otro aparato", "Enlazar teléfono y tablet, y pasar tus ajustes",
                "Enlazados" to u(R.drawable.ic_dos, "Mi otro aparato", "Teléfono y tablet iguales, y uno maneja al otro", "sincronizar tablet s24 control remoto pareja") { ParejaPagina(c, casa) },
                "Pasar con QR" to u(R.drawable.ic_qr, "Pasar mi configuración", "A tu otro aparato con la cámara, sin internet", "qr codigo ajustes tablet copiar") { PasarPagina(c, casa) }),
            varias(R.drawable.ic_senal, "Cómo te ve la red", "Añadir una oculta, IP fija, MAC y cambios solos",
                "Añadir" to u(R.drawable.ic_senal, "Añadir red", "Una red oculta, o una que no tienes cerca", "oculta escondida manual agregar nueva ssid") { NuevaRedPagina(c, casa) },
                "IP y MAC" to u(R.drawable.ic_ajustes, "IP y MAC de tu red", "Fija o automática, al azar, y cada cuánto cambia", "dhcp estatica direccion fisica aleatoria rotar mascara puerta enlace") { AjustesRedPagina(c, casa, Motor.estado.red.ifEmpty { Guardado(c).ultima?.let { k -> String(k.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) } ?: "Tu red" }) },
                "Qué ven" to u(R.drawable.ic_ojo, "¿Qué ven de mí?", "Tu IP de afuera, tu país y quién resuelve tus páginas", "privacidad fuga dns publica rastro anonimo") { PrivacidadPagina(c, casa) }),
            varias(R.drawable.ic_llave, "Tus redes", "Guardadas, casas de otros y redes públicas",
                "Guardadas" to u(R.drawable.ic_llave, "Redes guardadas", "Contraseñas y copia para otro equipo", "contrasena clave respaldo") { ContrasenasPagina(c, casa) },
                "En otra casa" to u(R.drawable.ic_casa, "De visita", "Casas de otros: sus ajustes se ponen y se quitan solos", "visita casa ajena amigo familia") { VisitasPagina(c, casa) },
                "Públicas" to u(R.drawable.ic_puerta, "Entrar a una red pública", "Plazas, hoteles y cafés que piden aceptar", "portal cautivo iniciar sesion hotel plaza") { PortalPagina(c, casa) }))
        grupo(R.drawable.ic_escudo, "Seguridad", "Proton, colados, red falsa y anuncios",
            solo(u(R.drawable.ic_llave, "Proton y otras VPN", "WiFi Driver se conecta con tu cuenta, sin otra app", "proton vpn wireguard servidor pais cambiar ip segura rapido repetidor cortes") { VpnPagina(c, casa) }),
            varias(R.drawable.ic_mapa, "Proton a tu manera", "Según el lugar, o un servidor para cada app",
                "Por lugar" to u(R.drawable.ic_mapa, "Proton por lugar", "Uno en tu casa y otro en la calle, solo", "vpn plaza casa conocido publica ubicacion automatico rastreo anuncios") { LugaresPagina(c, casa) },
                "Por app" to u(R.drawable.ic_mundo, "Cada app en su país", "Unas por un servidor y otras por otro", "vpn banco pais tunel dividido") { VpnAppsPagina(c, casa) }),
            varias(R.drawable.ic_puerta, "Abrir tu casa", "A tus amigos, o a ti cuando andas en la calle",
                "La puerta" to u(R.drawable.ic_puerta, "Puerta a tu casa", "Que tus amigos entren a tu servidor de Minecraft", "abrir puerto nat pmp minecraft amigos proton") { PuertaPagina(c, casa) },
                "Invitar" to u(R.drawable.ic_qr, "Invitación a Minecraft", "Un código que agrega tu servidor solo", "amigos servidor qr enlace bedrock") { InvitaPagina(c, casa) },
                "Portero" to u(R.drawable.ic_persona, "Portero", "Quién entra, desde dónde, y a qué horas abre", "sacar bloquear amigos servidor horario") { PorteroPagina(c, casa) },
                "Desde la calle" to u(R.drawable.ic_casa, "Entrar a tu casa", "Tu nube y tu módem cuando no estás", "nimbo nube remoto lejos calle archivos tablet") { CasaLejosPagina(c, casa) }),
            solo(u(R.drawable.ic_puerta, "Apps que no te dejan entrar", "Dicen que bloqueas anuncios o que usas una VPN", "bloqueador detecta adblock vpn quitar") { DetectaPagina(c, casa) }),
            varias(R.drawable.ic_equipos, "Equipos", "Quién está en tu red, y encender tu PC",
                "En tu red" to u(R.drawable.ic_equipos, "Equipos en tu red", "Quién está conectado: nombre, tipo y qué ofrece", "intruso dispositivos conectados vigilar") { EquiposPagina(c, casa) },
                "A qué hora" to u(R.drawable.ic_reloj, "Quién entra y a qué hora", "El día de cada aparato de tu casa, en una raya", "llega sale horario asistencia presencia") { AsistenciaPagina(c, casa) },
                "Encender" to u(R.drawable.ic_antena, "Despertar equipos", "Enciende tu PC a distancia con Wake-on-LAN", "prender computadora wol") { DespertarPagina(c, casa) }),
            solo(u(R.drawable.ic_escudo, "¿Mi red es la de siempre?", "Avisa de redes falsas y cambios en el router", "gemela falsa robo dns router vigilar") { SeguridadPagina(c, casa) }),
            solo(u(R.drawable.ic_escudo, "Bloqueo de anuncios", "Cuántos lleva, qué bloqueó y qué dejar pasar", "publicidad rastreadores apuestas adultos virus lista") { AnunciosPagina(c, casa) }))
        grupo(R.drawable.ic_lupa, "Laboratorio", "Movimiento, regresar el tiempo, expedientes y pruebas",
            solo(u(R.drawable.ic_tocar, "Prender y apagar", "Cada función nueva con su llave", "interruptor activar desactivar opciones todo") { InterruptoresPagina(c, casa) }),
            solo(u(R.drawable.ic_radar, "Sentir movimiento", "Nota si alguien pasa cerca, sin cámara", "presencia persona alarma csi señal") { MovimientoPagina(c, casa) }),
            solo(u(R.drawable.ic_reloj, "Regresar el tiempo", "Los últimos cinco minutos, y quién causó el lag", "lag pasado atras rebobinar minutos") { RebobinaPagina(c, casa) }),
            varias(R.drawable.ic_lupa, "Mirar una app", "Con quién habla, y sus paquetes para Wireshark",
                "Expediente" to u(R.drawable.ic_lupa, "Expediente de una app", "Un minuto: con quién habla, países y cuánto manda", "espiar rastrea privacidad sin cifrar paises") { ExpedientePagina(c, casa) },
                "Captura" to u(R.drawable.ic_registro, "Captura para Wireshark", "Los paquetes de una app, en un archivo", "pcap paquetes desarrollador depurar") { CapturaPagina(c, casa) }),
            solo(u(R.drawable.ic_bajar, "Mal internet a propósito", "Lag, pérdidas y cortes en la app que escojas", "simular lento probar desarrollador 3g perdida") { MalInternetPagina(c, casa) }),
            solo(u(R.drawable.ic_campana, "Oír tu ping", "Un sonido cuando hay lag, sin dejar el juego", "sonido audio lag juego audifonos") { OirPingPagina(c, casa) }),
            varias(R.drawable.ic_casa, "Nombres y direcciones", "nube.casa, y páginas que abren antes",
                "Tu casa" to u(R.drawable.ic_casa, "Nombres de tu casa", "nube.casa en vez de una dirección con números", "dns local nimbo minecraft direccion ip") { NombresPagina(c, casa) },
                "Memoria" to u(R.drawable.ic_rayo, "Páginas que abren antes", "Recuerda las direcciones que más usas", "dns cache rapido abrir") { MemoriaPagina(c, casa) }))
        grupo(R.drawable.ic_embudo, "Apps y automático", "Quién gasta, límites, reglas y horarios",
            varias(R.drawable.ic_embudo, "Quién gasta", "Tráfico por app, datos usados y las que van aparte",
                "Por app" to u(R.drawable.ic_embudo, "Tráfico por app", "Frénalas o córtalas; cada internet guarda lo suyo", "gasta bloquear app limite") { TraficoPagina(c, casa) },
                "Por día" to u(R.drawable.ic_consumo, "Datos usados", "Cuánto ha pasado por el adaptador cada día", "consumo gasto mb") { ConsumoPagina(c, casa) },
                "Las que van aparte" to u(R.drawable.ic_apps, "Apps que no usan el adaptador", "Las que salen por el internet del teléfono", "excluir fuera vpn") { AppsPagina(c, casa) }),
            varias(R.drawable.ic_rayo, "Automático", "Reglas, horarios y perfil según la red",
                "Si pasa esto" to u(R.drawable.ic_rayo, "Reglas", "Si pasa esto, haz esto", "automatico automatizar condicion") { OrdenesPagina(c, casa) },
                "Por hora" to u(R.drawable.ic_reloj, "Horarios", "Apps sin internet a ciertas horas", "tiktok noche programar") { HorariosPagina(c, casa) },
                "Por red" to u(R.drawable.ic_senal, "Perfil según la red", "Ahorrar con el módem, Jugar en casa", "automatico cambiar") { PerfilRedPagina(c, casa) }),
            solo(u(R.drawable.ic_luna, "Concentración", "Deja sin internet a lo que te distrae, por un rato", "enfoque estudiar trabajar distraer bloquear pomodoro") { EnfoquePagina(c, casa) }),
            solo(u(R.drawable.ic_campana, "Avisos", "Qué te aviso y a qué horas me callo", "notificacion alerta caida regreso silencio") { AvisosPagina(c, casa) }))
        grupo(R.drawable.ic_mundo, "Para ver", "Tablero, 3D, colores y tu inicio",
            solo(u(R.drawable.ic_tablero, "Tablero", "Todo en grande, y graba tus descargas en un archivo", "pantalla completa monitor dex grabar sesion") { TableroPagina(c, casa) }),
            solo(u(R.drawable.ic_widget, "Widgets para tu inicio", "Velocidad en vivo y botones en la pantalla del teléfono", "widget pantalla inicio boton anillo") { WidgetsPagina(c, casa) }),
            solo(u(R.drawable.ic_reloj, "Reposo", "Reloj, adaptador en 3D y velocidad", "protector pantalla tablet descanso") { ReposoPagina(c, casa) }),
            varias(R.drawable.ic_mundo, "En 3D", "Tus datos por el mundo y tu día",
                "El mundo" to u(R.drawable.ic_mundo, "Tus datos por el mundo", "Un globo 3D con rayos a cada país", "globo paises mapa servidores donde") { MundoPagina(c, casa) },
                "Tu día" to u(R.drawable.ic_ciudad, "Tu día en 3D", "Una ciudad donde cada edificio es una hora", "ciudad horas edificios uso") { CiudadPagina(c, casa) }),
            solo(u(R.drawable.ic_semana, "Tu semana", "Una tarjeta para presumir", "resumen imagen") { SemanaPagina(c, casa) }),
            varias(R.drawable.ic_paleta, "A tu gusto", "Colores, icono y cómo se acomoda el inicio",
                "Colores" to u(R.drawable.ic_paleta, "Apariencia", "Colores, fondo, animación y sonidos", "tema negro color vibrar sonido") { AparienciaPagina(c, casa) },
                "Icono" to u(R.drawable.ic_paleta, "Icono y entrada", "Cambia el icono de la app y su animación", "icono logo animacion abrir") { IconosPagina(c, casa) },
                "El inicio" to u(R.drawable.ic_casa, "Acomodar el inicio", "Qué tarjetas salen, en qué orden y tus fijas", "ordenar quitar fijar tarjetas personalizar") { InicioPagina(c, casa) }))
        grupo(R.drawable.ic_registro, "Cuidar la app", "Archivos, copias, pila y ajustes de antes",
            solo(u(R.drawable.ic_diario, "Mis investigaciones", "Todo lo que has medido y grabado, en archivos", "grabaciones guardado historial copia zip excel csv") { ArchivosPagina(c, casa) }),
            solo(u(R.drawable.ic_info, "Glosario", "Qué quiere decir cada palabra rara", "diccionario significado terminos ayuda dbm ping") { GlosarioPagina(c, casa) }),
            varias(R.drawable.ic_luna, "Pila", "Que Samsung no la cierre y cuánta gasta",
                "Que no la cierre" to u(R.drawable.ic_luna, "Que Samsung no la duerma", "Revisa la pila y quita lo que la cierra", "bateria optimizacion suspender segundo plano cierra") { EnergiaPagina(c, casa) },
                "Cuánta gasta" to u(R.drawable.ic_rayo, "Cuánta pila gasta", "Lo que se lleva el adaptador y cómo bajarlo", "bateria consumo energia miliwatts") { PilaPagina(c, casa) }),
            varias(R.drawable.ic_copiar, "Copias", "Copia completa y punto de regreso",
                "Completa" to u(R.drawable.ic_copiar, "Copia completa", "Contraseñas, mapas, reglas, historial y colores", "respaldo guardar exportar cambiar telefono") { CopiaPagina(c, casa) },
                "Volver atrás" to u(R.drawable.ic_antes, "Punto de regreso", "Vuelve a los ajustes de cuando todo iba bien", "restaurar deshacer ajustes guardar") { RegresoPagina(c, casa) }),
            solo(u(R.drawable.ic_diario, "Lo que hizo la app", "Lo que notó y arregló sola", "diario calor arregla") { DiarioPagina(c, casa) }),
            solo(Util(R.drawable.ic_compartir, "Compartir un reporte", "Un resumen de tu red para guardar o mandar", "texto ayuda") { reporte(c) }),
            solo(Util(R.drawable.ic_registro, "Registro", "Lo que hace la app por dentro", "log error") { casa.registro() }))
        campo.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun afterTextChanged(s: android.text.Editable?) = buscar(s?.toString() ?: "") })
        Mem.s("herrAbierto").let { a -> grupos.firstOrNull { it.titulo == a }?.poner(true, false) }
    }
    override fun alMostrar() = aLaMano()
    /** Las cuatro que más se usan, a un toque. */
    private fun aLaMano() {
        val v = (todas.map { it to Mem.n("uso_${it.titulo}", 0) }.filter { it.second > 1 }.sortedByDescending { it.second }.map { it.first } + DE_INICIO.mapNotNull { t -> todas.firstOrNull { it.titulo == t } }).distinct().take(4); mano.vaciar()
        v.chunked(if (resources.configuration.screenWidthDp >= 700) 4 else 2).forEachIndexed { k, f -> mano.addView(context.fila { f.forEachIndexed { i, x -> addView(context.columna { background = placa(Color.PIEZA, dp(20).toFloat()); setPadding(dp(16), dp(14), dp(14), dp(14)); minimumHeight = dp(98); addView(context.icono(x.icono, Color.VERDE, 26), medidas(dp(26), dp(26))); addView(context.texto(x.titulo, 15f, Color.TEXTO, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.05f) }, medidas(TODO, JUSTO, arriba = dp(10))); tocable(Color.PIEZA, 20) { usa(x) } }, LayoutParams(0, TODO, 1f).apply { if (i > 0) marginStart = dp(10) }) } }, medidas(TODO, JUSTO, arriba = if (k > 0) dp(10) else 0)) }
    }
    private fun buscar(t: String) {
        val q = sin(t).split(' ').filter { it.isNotEmpty() }; dos.visibility = if (q.isEmpty()) VISIBLE else GONE; mano.visibility = dos.visibility; hallado.visibility = if (q.isEmpty()) GONE else VISIBLE; hallado.vaciar(); cruz.visibility = if (t.isEmpty()) INVISIBLE else VISIBLE; if (q.isEmpty()) return
        // Primero las que lo llevan en el nombre
        val r = todas.mapNotNull { x -> val n = sin(x.titulo); val o = sin("${x.nota} ${x.palabras}"); if (q.all { it in n || it in o }) x to (if (n.startsWith(q[0])) 0 else if (q.all { it in n }) 1 else 2) else null }.sortedBy { it.second }.map { it.first }
        if (r.isEmpty()) hallado.addView(context.texto("No hay ninguna herramienta con «${t.trim()}». Prueba con otra palabra.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, izq = dp(4)))
        else hallado.addView(context.tarjeta { r.forEach { x -> addView(context.opcion(x.icono, x.titulo, x.nota) { context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); usa(x) }) } })
    }
    private companion object { val DE_INICIO = listOf("¿Por qué va lento?", "Tablero", "Radar", "Repetidor") }
}

// ------------------------------------------------------------------ Ajustes
class AjustesSeccion(c: Context, private val casa: Anfitrion) : Pagina(c, "Ajustes", ancha = true) {
    private var pendiente: View? = null
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    override fun alCambiar() = revisar()
    private fun revisar() { pendiente?.visibility = if (Ajustes.pendiente() && Motor.encendido) VISIBLE else GONE }
    private fun aplicar() { Ajustes.aplicar(); revisar() }
    private fun tunel() { DriverService.actual?.rehacerTunel() }

    private fun armar() {
        val c = context
        pendiente = c.columna {
            background = placa(Color.PIEZA, dp(18).toFloat(), Color.VERDE, dp(1)); setPadding(dp(18), dp(14), dp(18), dp(16))
            addView(c.texto("Falta reiniciar el adaptador", 16f, Color.TEXTO, true)); addView(c.texto("Lo que cambiaste se lee al arrancar. Tarda unos 15 segundos y se vuelve a conectar solo.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(2)))
            addView(c.boton("Reiniciar ahora", true) { conCandado(c) { DriverService.actual?.reiniciarPorAjustes() } }, medidas(TODO, dp(48), arriba = dp(12)))
        }.also { cuerpo.addView(it, medidas(TODO, JUSTO, arriba = dp(4))) }

        val dos = Columnas(c); cuerpo.addView(dos, medidas(TODO, JUSTO))
        dos.grupo { seccion("Rendimiento")
        tarjeta {
            addView(c.opcion(R.drawable.ic_juego, "Modo juego", if (Juego.auto) "Automático" else "Apagado") { casa.abrir(JuegoPagina(c, casa)) })
            addView(c.interruptor("Juegos primero", "Juegos, llamadas y ping pasan antes que las descargas. Baja el ping cuando hay mucho tráfico.", Ajustes.prioridad) { Ajustes.prioridad = it; aplicar() })
            addView(c.interruptor("Ahorrar batería", "La radio duerme entre paquetes. Gasta menos, pero sube el ping y baja la velocidad.", Ajustes.ahorro) { Ajustes.ahorro = it; aplicar() })
        }
        }; dos.grupo { seccion("Radio")
        tarjeta {
            if (Motor.encendido && Motor.informacion()["banda5"] == "1") addView(c.eleccion("Banda", "5 GHz es más rápida; 2.4 GHz llega más lejos.", listOf("Automática", "2.4 GHz", "5 GHz"), listOf(0, 2, 5).indexOf(Ajustes.banda)) { Ajustes.banda = listOf(0, 2, 5)[it]; aplicar() })
            addView(c.eleccion("Ancho de canal", "40 MHz da más velocidad. Con muchos vecinos, 20 MHz puede ser más estable.", listOf("40 MHz", "20 MHz"), if (Ajustes.solo20) 1 else 0) { Ajustes.solo20 = it == 1; aplicar() })
            addView(c.opcion(R.drawable.ic_canales, "¿Por qué va en ese ancho?", "Lo que dice tu módem y qué hacer") { casa.abrir(AnchoPagina(c, casa)) })
            addView(c.eleccion("Generación", "Baja a WiFi 4 solo si un router viejo da problemas.", listOf("WiFi 6", "WiFi 5", "WiFi 4"), listOf(0, 5, 4).indexOf(Ajustes.generacion)) { Ajustes.generacion = listOf(0, 5, 4)[it]; aplicar() })
            addView(c.eleccion("Potencia de la antena", "Con el router cerca, menos potencia calienta menos el adaptador.", listOf("Completa", "Media", "Baja"), listOf(0, 3, 6).indexOf(Ajustes.recorte)) { Ajustes.recorte = listOf(0, 3, 6)[it]; aplicar() })
            addView(c.interruptor("Dirección MAC al azar", "Cambia cada vez que arranca, para que no te rastreen en redes públicas. No la uses si tu router solo deja pasar equipos conocidos.", Ajustes.macAleatoria) { Ajustes.macAleatoria = it; aplicar() })
            Ajustes.fijo?.let { f -> addView(c.opcion(R.drawable.ic_antena, "Punto de acceso fijado", f) { Ajustes.fijo = null; aplicar(); alMostrar(); Toast.makeText(c, "Ya puede usar cualquiera", Toast.LENGTH_SHORT).show() }) }
        }
        }; dos.grupo { seccion("Internet")
        tarjeta {
            addView(c.opcion(R.drawable.ic_escudo, "Bloqueo de anuncios", if (Filtro.anuncios) "Encendido" else "Apagado") { casa.abrir(AnunciosPagina(c, casa)) })
            addView(c.opcion(R.drawable.ic_embudo, "Tráfico por app", Filtro.conRegla().size.let { if (it == 0) "Frena o deja sin internet a la que gaste de más" else if (it == 1) "1 app con límite" else "$it apps con límite" }) { casa.abrir(TraficoPagina(c, casa)) })
            addView(c.opcion(R.drawable.ic_mundo, "DNS", Ajustes.listaDns[Ajustes.dns].let { it.nombre + if (it.a.isEmpty()) "" else " · ${it.a}" }) { elegirDns() })
            addView(c.opcion(R.drawable.ic_apps, "Apps que no usan el adaptador", Ajustes.fuera.size.let { if (it == 0) "Todas lo usan" else "$it van por el internet del teléfono" }) { casa.abrir(AppsPagina(c, casa)) })
            addView(c.interruptor("IPv6", "Si tu router lo reparte y de verdad sale a internet, se usa. Si no, sigue solo con IPv4.", Ajustes.ipv6) { Ajustes.ipv6 = it; aplicar(); tunel() })
            addView(c.eleccion("Tamaño de paquete (MTU)", "Déjalo en automático. Bájalo solo si algunas páginas no terminan de cargar.", listOf("Auto", "1492", "1420", "1280"), listOf(0, 1492, 1420, 1280).indexOf(Ajustes.mtu)) { Ajustes.mtu = listOf(0, 1492, 1420, 1280)[it]; tunel() })
        }
        }; val g = Guardado(c)
        dos.grupo { seccion("Contraseñas")
        tarjeta {
            addView(c.interruptor("Conectarse solo", "Usa la última red en cuanto el adaptador está listo.", g.autoconectar) { g.autoconectar = it })
            addView(c.opcion(R.drawable.ic_llave, "Redes guardadas", g.todas().size.let { if (it == 1) "1 contraseña" else "$it contraseñas" }) { casa.abrir(ContrasenasPagina(c, casa)) })
        }
        }; dos.grupo { seccion("App")
        tarjeta {
            addView(c.opcion(R.drawable.ic_paleta, "Apariencia", (Tema.mios + Tema.listos).firstOrNull(Tema::es)?.let { "Tema ${it.nombre}" } ?: "Colores a tu gusto") { casa.abrir(AparienciaPagina(c, casa)) })
            addView(c.opcion(R.drawable.ic_casa, "Acomodar el inicio", "Qué tarjetas salen y en qué orden") { casa.abrir(InicioPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_antes, "Punto de regreso", Regreso.fotos().size.let { if (it == 0) "Guarda cómo está todo ahora" else if (it == 1) "1 guardado" else "$it guardados" }) { casa.abrir(RegresoPagina(c, casa)) })
            addView(c.opcion(R.drawable.ic_copiar, "Copia completa", "Todo lo tuyo en un archivo") { casa.abrir(CopiaPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_diario, "Lo que hace sola", listOfNotNull(if (Medico.activo) "Se arregla" else null, if (Calor.cuidar && Sabe.temperatura) "Cuida el calor" else null).joinToString(" · ").ifEmpty { "Apagado" }) { casa.abrir(DiarioPagina(c, casa)) })
            addView(c.opcion(R.drawable.ic_campana, "Avisos", if (Avisos.silencio) "Con horas de silencio" else "Qué te aviso y cuándo me callo") { casa.abrir(AvisosPagina(c, casa)) }); addView(c.opcion(R.drawable.ic_diario, "Mis investigaciones", "Todo lo medido y grabado, en archivos") { casa.abrir(ArchivosPagina(c, casa)) })
            addView(c.interruptor("Velocidad en la notificación", "Muestra cuánto baja y sube en este momento.", Ajustes.velocidadEnAviso) { Ajustes.velocidadEnAviso = it })
        }
        }
        parrafo("WiFi Driver ${c.packageManager.getPackageInfo(c.packageName, 0).versionName}, por LaloCF. Software libre (GPL-2.0), basado en el driver de AICSemi para Linux.", 20).textSize = 13f
        cuerpo.addView(c.enlace("Ver el código") { abrirWeb(c, "https://github.com/LaloCF2/Driver-App-WiFi") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, medidas(JUSTO, dp(48))); revisar()
    }

    private fun elegirDns() {
        Hoja(context, "DNS") { h ->
            addView(context.texto("Traduce los nombres de las páginas. Uno más rápido hace que empiecen a cargar antes.", 14f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(8)))
            Ajustes.listaDns.forEachIndexed { i, d -> addView(context.fila {
                setPadding(dp(6), dp(10), dp(6), dp(10)); minimumHeight = dp(56); tocable(0, 12) { h.dismiss(); if (i == Ajustes.listaDns.lastIndex) propios() else poner(i) }
                addView(context.columna { addView(context.texto(d.nombre, 16f, if (i == Ajustes.dns) Color.VERDE else Color.TEXTO, i == Ajustes.dns)); addView(context.texto(d.nota, 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(context.texto(d.a, 14f, Color.SUAVE))
            }) }
        }
    }
    private fun poner(i: Int) { Ajustes.dns = i; tunel(); alMostrar() }
    private fun propios() { Hoja(context, "DNS personalizado", true) { h ->
        val c = context.campo("1.1.1.1, 8.8.8.8", Ajustes.dnsPropio); val e = context.texto("Uno o dos, separados por coma.", 14f, Color.SUAVE); addView(c, medidas(TODO, JUSTO, arriba = dp(14))); addView(e, medidas(TODO, JUSTO, arriba = dp(8)))
        addView(context.boton("Usar", true) { val t = c.text.toString(); if (t.split(',', ' ').filter { it.isNotBlank() }.let { it.isEmpty() || !it.all(Ajustes::esIp) }) { e.text = "Escribe direcciones como 1.1.1.1"; e.setTextColor(Color.ROJO) } else { Ajustes.dnsPropio = t; h.dismiss(); poner(Ajustes.listaDns.lastIndex) } }, medidas(TODO, dp(52), arriba = dp(16)))
    } }
}
