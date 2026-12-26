package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.hypot

private val MX = Locale("es", "MX")

// ------------------------------------------------------------------ El mundo
/** A qué países están yendo tus datos en este momento. */
@SuppressLint("ViewConstructor")
class MundoPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Tus datos por el mundo", casa::cerrar, ancha = true) {
    private val marco = FrameLayout(c); private val nota = c.texto("Preparando el mapa…", 16f).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }; private val lista = c.columna(); private var escena: EscenaMundo? = null; private var vista: Vista3D? = null; private val nombres = Rotulos(c); private var viva = false; private var tratos: List<Paises.Trato> = emptyList(); private var elegido: String? = null; private val antes = HashMap<String, Long>()
    init {
        cuerpo.addView(marco, medidas(TODO, dp(400))); cuerpo.addView(nota, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(lista, medidas(TODO, JUSTO, arriba = dp(12)))
        parrafo("Es el país donde está registrada cada dirección. Muchas empresas gringas te contestan desde servidores más cercanos, así que el camino real puede ser más corto. La tabla de países viene dentro de la app: no se le pregunta a nadie a dónde vas.", 14).textSize = 14f
        val app = c.applicationContext; thread { val p = runCatching { Paises.cargar(app) }.getOrDefault(emptyList()); val t = runCatching { app.assets.open("mundo.bin").use { it.readBytes() } }.getOrNull(); val z = Zona.leer(app)
            val e = if (t != null && p.isNotEmpty()) EscenaMundo(t, p.map { it.codigo }) else null; post { if (e == null) { nota.text = "No se pudo abrir el mapa."; return@post }; if (!abierta) return@post
                val pais = Paises.porCodigo(Locale.getDefault().country); e.casaLat = z?.first?.toFloat() ?: pais?.lat ?: 23.9f; e.casaLon = z?.second?.toFloat() ?: pais?.lon ?: -102.5f; e.aCasa(); escena = e; val v = Vista3D(context, e) { nota.text = "Este dispositivo no pudo mostrar el 3D." }; vista = v; v.contentDescription = "El mundo en 3D con rayos a cada país"
                marco.addView(v, FrameLayout.LayoutParams(TODO, TODO)); marco.addView(nombres, FrameLayout.LayoutParams(TODO, TODO)); v.alRotular = { nombres.puntos = it; nombres.postInvalidateOnAnimation() }; v.alTocar = { x, y -> escoger(nombres.puntos.filter { it.r.id != "casa" }.minByOrNull { hypot(it.x - x, it.y - y) }?.takeIf { hypot(it.x - x, it.y - y) < dp(48) }?.r?.id) }; if (viva) lee() } }
    }
    private var abierta = true
    override fun alMostrar() { viva = true; keepScreenOn = true; if (escena != null) lee() }
    override fun alOcultar() { viva = false; keepScreenOn = false; removeCallbacks(sigue) }
    private val sigue = Runnable { lee() }
    private fun lee() { if (!viva) return; removeCallbacks(sigue); thread { val v = runCatching { Paises.ahora() }.getOrDefault(emptyList()); post { if (viva) { tratos = v; pinta(); postDelayed(sigue, 2000) } } } }
    private fun escoger(id: String?) { elegido = if (id == elegido) null else id; escena?.elegido = elegido; pinta() }
    private var dicho = false
    private fun pinta() {
        val v = tratos.take(24); if (v.isNotEmpty() && !dicho) { dicho = true; Motor.anotar("datos por el mundo: ${v.joinToString { it.pais.codigo }}") }; val mas = v.firstOrNull()?.let { it.baja + it.sube }?.coerceAtLeast(1) ?: 1; if (elegido != null && v.none { it.pais.codigo == elegido }) { elegido = null; escena?.elegido = null }
        escena?.poner(v.map { t -> val x = t.baja + t.sube; val sube = x > (antes[t.pais.codigo] ?: 0L); antes[t.pais.codigo] = x; Pais3D(t.pais.codigo, t.pais.nombre, t.pais.lat, t.pais.lon, Math.pow(x.toDouble() / mas, .35).toFloat(), sube || t.hace < 4, if (t.sube > t.baja) Acento.otro else Acento.color) })
        nota.text = when { v.isEmpty() -> if (Motor.estado.fase == Fase.EN_LINEA) "Todavía no hay nada. Abre una página o un juego." else "Conecta el adaptador para ver a dónde van tus datos."; else -> if (v.size == 1) "Hablando con 1 país" else "Hablando con ${v.size} países" }
        lista.vaciar(); if (v.isEmpty()) return
        lista.addView(context.tarjeta { v.forEach { t -> val si = t.pais.codigo == elegido; addView(context.fila { setPadding(dp(18), dp(10), dp(16), dp(10)); minimumHeight = dp(54); tocable(if (si) Color.PIEZA_ALTA else 0, 14) { escoger(t.pais.codigo) }
            addView(context.columna { addView(context.texto(t.pais.nombre, 16f, if (si) Color.VERDE else Color.TEXTO, si)); addView(context.texto(t.quien.map { Apps.de(context, it.first).nombre }.distinct().take(3).joinToString(", "), 13f, Color.SUAVE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) }, medidas(0, JUSTO, 1f, der = dp(10)))
            addView(context.texto(tamano(t.baja + t.sube), 15f, if (t.hace < 5) Color.TEXTO else Color.SUAVE).apply { fontFeatureSettings = "tnum" }) })
            if (si) t.quien.take(8).forEach { (uid, s, n) -> addView(context.fila { setPadding(dp(34), dp(6), dp(16), dp(6)); addView(context.columna { addView(context.texto(s, 14f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); addView(context.texto(Apps.de(context, uid).nombre, 12f, Color.SUAVE)) }, medidas(0, JUSTO, 1f, der = dp(8))); addView(context.texto(tamano(n), 13f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }) }) } } })
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); abierta = false; vista?.alRotular = null; vista?.cerrar() }
}

// ------------------------------------------------------------------ Tu día en 3D
@SuppressLint("ViewConstructor")
class CiudadPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Tu día en 3D", casa::cerrar, ancha = true) {
    private class Hora(val mb: Float, val tope: Float, val ping: Float, val min: Int, val corte: Int)
    private val escena = EscenaCiudad(); private val vista = Vista3D(c, escena) { detalle.text = "Este dispositivo no pudo mostrar el 3D." }; private val nombres = Rotulos(c); private val dia = c.texto("Hoy", 18f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val detalle = c.texto("", 16f).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f); minLines = 2 }
    private var cual = LocalDate.now(); private var horas = arrayOfNulls<Hora>(24); private var viva = false; private var minutos: List<Caja.Minuto> = emptyList(); private var cortes: List<LongArray> = emptyList()
    init {
        cuerpo.addView(c.fila { gravity = Gravity.CENTER; addView(c.icono(R.drawable.ic_sigue, Color.TEXTO).apply { rotation = 180f; setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Día anterior"; tocable(0, 24) { mueve(-1) } }, medidas(dp(48), dp(48))); addView(dia, medidas(dp(200), JUSTO)); addView(c.icono(R.drawable.ic_sigue, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Día siguiente"; tocable(0, 24) { mueve(1) } }, medidas(dp(48), dp(48))) }, medidas(TODO, JUSTO))
        val m = FrameLayout(c); m.addView(vista, FrameLayout.LayoutParams(TODO, TODO)); m.addView(nombres, FrameLayout.LayoutParams(TODO, TODO)); m.contentDescription = "Una ciudad donde cada edificio es una hora de tu día"; cuerpo.addView(m, medidas(TODO, dp(420))); cuerpo.addView(detalle, medidas(TODO, JUSTO, arriba = dp(4)))
        vista.alRotular = { nombres.puntos = it; nombres.postInvalidateOnAnimation() }; vista.alTocar = { x, y -> val p = escena.centros().map { it to vista.donde(it) }.minByOrNull { (_, q) -> hypot(q.x - x, q.y - y) }; val h = p?.takeIf { hypot(it.second.x - x, it.second.y - y) < dp(56) }?.first?.id?.toInt() ?: -1; escena.elegida = if (h == escena.elegida) -1 else h; cuenta() }
        seccion("Cómo leerla"); parrafo("Cada edificio es una hora, de izquierda a derecha y de atrás hacia adelante, empezando a las 12 de la noche. Más alto: usaste más internet. Más ventanas prendidas: estuviste más rato conectado. Verde es ping bueno, amarillo regular y rojo alto. Un foco rojo en la azotea es que se cayó el internet. Los coches son lo que está pasando ahora.")
    }
    override fun alMostrar() { viva = true; thread { val v = Caja.leer(); val k = Cortes.eventos(); post { minutos = v; cortes = k; arma(true) } }; late() }
    override fun alOcultar() { viva = false }
    private fun late() { if (!viva) return; val e = Motor.estado; escena.trafico = if (e.fase == Fase.EN_LINEA && cual == LocalDate.now()) ((e.bajadaPs + e.subidaPs) / 1_500_000f).coerceIn(0f, 1f) else 0f; escena.ahora = if (cual == LocalDate.now()) java.time.LocalTime.now().hour else -1; postDelayed({ late() }, 1000) }
    private fun mueve(k: Int) { val d = cual.plusDays(k.toLong()); if (d > LocalDate.now() || d < LocalDate.now().minusDays(13)) return; cual = d; escena.elegida = -1; arma(true) }
    private fun arma(otra: Boolean) {
        val z = ZoneId.systemDefault(); val a = cual.atStartOfDay(z).toInstant().toEpochMilli(); val v = minutos.filter { it.t in a until a + 86_400_000 }.groupBy { Instant.ofEpochMilli(it.t).atZone(z).hour }
        for (h in 0..23) horas[h] = v[h]?.let { m -> val p = m.map { it.ping }.filter { it > 0 }.sorted(); val x = a + h * 3_600_000L; Hora(m.sumOf { ((it.media + it.sube) * 7.5f).toDouble() }.toFloat(), m.maxOf { it.tope }, if (p.isEmpty()) -1f else p[p.size / 2], m.size, cortes.count { it[0] in x until x + 3_600_000 }) }
        val mas = horas.maxOf { it?.mb ?: 0f }.coerceAtLeast(5f); escena.poner((0..23).map { h -> val q = horas[h]; Hora3D(h, if (q == null) 0f else Math.pow((q.mb / mas).toDouble(), .5).toFloat(), (q?.min ?: 0) / 60f, if (q == null) 0 else if (q.ping < 0 || q.ping < 60) 0x39D353 else if (q.ping < 130) 0xF5B83D else 0xFF7A6B, (q?.corte ?: 0) > 0, q != null) }, otra)
        val hoy = LocalDate.now(); dia.text = when (cual) { hoy -> "Hoy"; hoy.minusDays(1) -> "Ayer"; else -> cual.dayOfWeek.getDisplayName(TextStyle.FULL, MX).replaceFirstChar { it.uppercase() } + " ${cual.dayOfMonth}" }; cuenta()
    }
    private fun cuenta() {
        val h = escena.elegida; val q = horas.getOrNull(h); val v = horas.filterNotNull()
        detalle.text = if (h >= 0) (if (q == null) "${escena.nombre(h)}: no estuvo conectado" else "${escena.nombre(h)}: ${tamano((q.mb * 1e6).toLong())}, hasta ${mbps(q.tope)} Mbps\n" + (if (q.ping > 0) "Ping ${q.ping.toInt()} ms" else "Sin ping medido") + if (q.corte > 0) if (q.corte == 1) ", 1 corte" else ", ${q.corte} cortes" else "")
        else if (v.isEmpty()) "Ese día no se usó el adaptador" else "${tamano((v.sumOf { it.mb.toDouble() } * 1e6).toLong())} en ${v.size} horas" + (horas.indices.filter { horas[it] != null }.maxByOrNull { horas[it]!!.mb }?.let { "\nLa de más uso fue a las ${escena.nombre(it)}. Toca un edificio" } ?: "")
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); vista.alRotular = null; vista.cerrar() }
}

// ------------------------------------------------------------------ Tu módem a tu gusto
@SuppressLint("ViewConstructor")
class GustoPagina(c: Context, private val red: String, casa: Anfitrion) : Pagina(c, "Tu módem a tu gusto", casa::cerrar) {
    private val vista = Vista3D(c) {}; private var g = Modelo.gusto(red) ?: Gusto(); private val filas = ArrayList<() -> Unit>()
    private val pintura = listOf(null, 0xE3E8E5, 0x1C2124, 0xB3302F, 0xD96C1F, 0xE0B02E, 0x2E8B57, 0x1F6FB2, 0x3B3F8F, 0x7A3FA0, 0xC74B86, 0x8A9BA3); private val foco = listOf(null, 0x39D353, 0x4DA3FF, 0xB07CFF, 0xFF5DA2, 0xFFC857, 0xFF6B4A, 0x4FE3D0, 0xFFFFFF)
    init {
        vista.estado.apply { soloModem = true; conectado = true; antenas = true; ondas = AdaptadorOndas.EN_LINEA; baja = .5f; sube = .25f; modelo = Modelo.de(red); gusto = g }; cuerpo.addView(vista, medidas(TODO, dp(290)))
        colores("Cuerpo", pintura, { g.cuerpo }) { g = Gusto(it, g.luces, g.puntas, g.antenas) }; colores("Antenas", pintura, { g.puntas }) { g = Gusto(g.cuerpo, g.luces, it, g.antenas) }; colores("Luces y ondas", foco, { g.luces }) { g = Gusto(g.cuerpo, it, g.puntas, g.antenas) }
        val n = listOf(null, 0, 1, 2, 3, 4, 6); tarjeta(20) { addView(c.eleccion("Cuántas antenas", "", listOf("Auto", "0", "1", "2", "3", "4", "6"), n.indexOf(g.antenas).coerceAtLeast(0)) { g = Gusto(g.cuerpo, g.luces, g.puntas, n[it]); guarda() }) }
        cuerpo.addView(c.boton("Dejarlo como viene") { g = Gusto(); guarda(); filas.forEach { it() } }, medidas(TODO, dp(50), arriba = dp(16))); parrafo("Así se verá en el inicio, el radar y los mapas cuando estés en «$red».", 10).textSize = 14f
    }
    private fun guarda() { Modelo.ponerGusto(red, g); vista.estado.gusto = Modelo.gusto(red) }
    private fun colores(t: String, v: List<Int?>, cual: () -> Int?, pon: (Int?) -> Unit) {
        seccion(t); val f = context.fila { setPadding(dp(2), dp(4), dp(2), dp(4)) }
        fun pinta() { f.vaciar(); v.forEach { x -> val si = cual() == x; f.addView(if (x == null) context.texto("Como viene", 14f, if (si) Color.VERDE_TINTA else Color.TEXTO, true).apply { gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); tocable(if (si) Color.VERDE else Color.PIEZA_ALTA, 22) { pon(null); guarda(); pinta() } }
            else View(context).apply { contentDescription = "$t, color ${v.indexOf(x)}${if (si) ", puesto" else ""}"; tocable(x or (255 shl 24), 22, if (si) Color.TEXTO else 0) { pon(x); guarda(); pinta() } }, medidas(if (x == null) JUSTO else dp(44), dp(44), der = dp(10))) } }
        pinta(); filas += { pinta() }; cuerpo.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(f) }, LinearLayout.LayoutParams(TODO, JUSTO))
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); vista.cerrar() }
}
