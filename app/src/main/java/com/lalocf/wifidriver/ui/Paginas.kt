package com.lalocf.wifidriver.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import com.lalocf.wifidriver.R
import android.widget.LinearLayout
import android.os.SystemClock

private val ES = Locale("es", "MX")

/** Una página que se repite sola mientras se ve. */
abstract class PaginaViva(c: Context, t: String, casa: Anfitrion, private val cada: Long) : Pagina(c, t, casa::cerrar) {
    private val mano = Handler(Looper.getMainLooper()); protected var viva = false
    private val r = object : Runnable { override fun run() { if (!viva) return; if (!(com.lalocf.wifidriver.BuildConfig.DEBUG && Mem.b("quieto", false))) latido(); mano.postDelayed(this, cada) } }
    abstract fun latido()
    override fun alMostrar() { viva = true; mano.removeCallbacks(r); mano.post(r) }
    override fun alOcultar() { viva = false; mano.removeCallbacks(r) }
}

// ------------------------------------------------------------------ Toda la información
class InfoPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Toda la información", casa, 1500) {
    private val v = LinkedHashMap<String, TextView>(); private var proveedor: Boolean = false
    private fun grupo(t: String, vararg n: String) { seccion(t); tarjeta { n.forEach { x -> val r = context.renglon(x, "—"); v[x] = r.dato; addView(r) } } }
    init {
        grupo("Enlace", "Estado", "Red", "Velocidad del router a ti", "Velocidad de ti al router", "Modulación", "Generación", "Conectado desde hace")
        grupo("Señal", "Intensidad", "Calidad", "Canal", "Ancho de canal", "Paquetes a 40 MHz", "Canal ocupado", "Potencia que llega")
        grupo("Router", "Punto de acceso", "Fabricante", "Seguridad", "Cifrado", "Equipos conectados", "Carga que reporta", "Encendido desde hace", "Antenas", "Prioridad para juegos", "Intervalo de aviso")
        grupo("Red local", "Tu IP", "IPv6", "Router", "Máscara", "DNS", "MTU", "Servidor DHCP", "La IP vence en")
        grupo("Internet", "Proveedor e IP pública"); cuerpo.addView(c.boton("Consultar mi IP pública") { consultar() }, medidas(TODO, dp(50), arriba = dp(10)))
        parrafo("Se le pregunta a un servidor de LibreSpeed, que ve tu IP igual que cualquier página.", 8).textSize = 13f
        grupo("Tráfico", "Bajada", "Subida", "Total de esta conexión", "Paquetes", "Paquetes perdidos", "Envíos sin confirmar")
        grupo("Adaptador", "Chip", "Firmware", "Dirección MAC", "Bandas", "Temperatura")
    }
    override fun alMostrar() { Motor.mirar(true); super.alMostrar() }
    override fun alOcultar() { Motor.mirar(false); super.alOcultar() }
    private fun p(k: String, s: String?, col: Int = Color.TEXTO) { v[k]?.let { val t = if (s.isNullOrEmpty()) "—" else s; if (it.text.toString() != t) it.text = t; it.setTextColor(col) } }

    override fun latido() {
        val e = Motor.estado; val i = if (Motor.encendido) Motor.informacion() else emptyMap(); val on = e.fase == Fase.EN_LINEA; val ip = if (on) e.ip else null; fun n(k: String) = i[k]?.toLongOrNull()
        // Lo que este adaptador no da ni se nombra
        Sabe.revisar(i); (v["Temperatura"]?.parent as? View)?.visibility = if (Sabe.temperatura) View.VISIBLE else View.GONE; (v["Canal ocupado"]?.parent as? View)?.visibility = if (Sabe.ocupado) View.VISIBLE else View.GONE
        p("Estado", when { on -> "Conectado"; !Motor.encendido -> "Adaptador apagado"; else -> "Sin conectar" }, if (on) Color.VERDE else Color.SUAVE); p("Red", if (on) e.red else null)
        p("Velocidad del router a ti", if (on && e.mbps > 0) "${e.mbps} Mbps · ${megabytes(e.mbps * 125000L)}" else if (on) "Midiendo" else null); p("Velocidad de ti al router", n("tx_mbps")?.let { "$it Mbps · ${megabytes(it * 125000)}" })
        val mod = listOf("BPSK 1/2", "QPSK 1/2", "QPSK 3/4", "16-QAM 1/2", "16-QAM 3/4", "64-QAM 2/3", "64-QAM 3/4", "64-QAM 5/6", "256-QAM 3/4", "256-QAM 5/6", "1024-QAM 3/4", "1024-QAM 5/6")
        p("Modulación", n("rx_mcs")?.let { "MCS $it · ${mod.getOrElse(it.toInt()) { "" }}" } ?: if (on) "Midiendo" else null); p("Generación", if (on && e.generacion > 0) "WiFi ${e.generacion}" + when (e.generacion) { 6 -> " (802.11ax)"; 5 -> " (802.11ac)"; else -> " (802.11n)" } else if (on) "Midiendo" else null); p("Conectado desde hace", n("en_linea_s")?.let(::tiempo))
        val s = e.senal; if (on && s < 0) { val q = (2 * (s + 100)).coerceIn(0, 100); p("Intensidad", "$s dBm", colorSenal(s)); p("Calidad", "$q % · " + when { s >= -55 -> "excelente"; s >= -65 -> "muy buena"; s >= -72 -> "buena"; s >= -80 -> "regular"; else -> "mala" }); p("Potencia que llega", "%.2f nanowatts".format(Math.pow(10.0, s / 10.0) * 1e6)) } else listOf("Intensidad", "Calidad", "Potencia que llega").forEach { p(it, null) }
        p("Encendido desde hace", if (on) Detective.largo(Caja.encendido()) else null)
        val f = n("canal_mhz")?.toInt() ?: 0; p("Canal", if (on && f > 0) "${canalDe(f)} · $f MHz" else null); p("Ancho de canal", if (on && e.ancho > 0) "${e.ancho} MHz de ${n("ancho_router")} del router" else if (on) "${n("ancho_router")} MHz" else null)
        p("Paquetes a 40 MHz", if (on) n("en40")?.let { "$it %" } else null)
        n("ocupado")?.takeIf { it >= 0 }.let { p("Canal ocupado", it?.let { x -> "$x %" }, if (it == null) Color.TEXTO else if (it < 40) Color.BIEN else if (it < 70) Color.AMBAR else Color.ROJO) }
        val b = i["bssid"]; p("Punto de acceso", if (on) b else null); if (on && b != null && v["Fabricante"]?.text.toString() == "—") thread { val m = marcaDe(context, b); post { p("Fabricante", m) } }; if (!on) p("Fabricante", null)
        p("Seguridad", if (on) (if (n("seguridad") == 0L) "Abierta" else (if ((n("akm") ?: 0) >= 8) "WPA3 personal" else "WPA2 personal") + if (n("pmf") == 1L) ", con avisos protegidos" else "") else null); p("Cifrado", if (on) (if (n("seguridad") == 0L) "Ninguno" else if (n("grupo") == 2L) "AES, con TKIP para el grupo" else "AES-CCMP") else null)
        val carga = n("carga_router") ?: -1; p("Equipos conectados", if (on) if (carga >= 0) "${n("equipos")}" else "El router no lo dice" else null); p("Carga que reporta", if (on) if (carga >= 0) "$carga %" else "El router no lo dice" else null); p("Antenas", if (on) n("antenas_router")?.toString() else null)
        p("Prioridad para juegos", if (on) if (n("prioridad") != 1L) "El router no la permite" else if (Ajustes.prioridad) "Activa" else "Disponible, está apagada" else null); p("Intervalo de aviso", if (on) n("intervalo")?.let { "$it ms" } else null)
        p("Tu IP", ip?.let { Ip.texto(it.direccion) }); p("IPv6", if (!on) null else if (!Ajustes.ipv6) "Apagado en Ajustes" else e.ip6?.let { x -> if (Medico.sin6) "El router lo da, pero no sale a internet" else x.direccion.hostAddress } ?: "Tu router no lo reparte"); p("Router", ip?.let { Ip.texto(it.puerta) }); p("Máscara", ip?.let { "/${it.prefijo}" }); p("MTU", ip?.let { "${if (Ajustes.mtu > 0) Ajustes.mtu else it.mtu}" })
        p("DNS", ip?.let { x -> Ajustes.dnsElegidos().ifEmpty { listOf(x.dns1, x.dns2).filter { it != 0 }.map(Ip::texto) }.joinToString("\n") }); p("Servidor DHCP", if (on) n("dhcp")?.let { Ip.texto(it.toInt()) } else null); p("La IP vence en", if (on) n("renta_queda_s")?.let(::tiempo) else null)
        p("Bajada", if (on) "${velocidad(e.bajadaPs)} · ${megabytes(e.bajadaPs)}" else null); p("Subida", if (on) "${velocidad(e.subidaPs)} · ${megabytes(e.subidaPs)}" else null); p("Total de esta conexión", if (on) "${tamano(e.bajada)} abajo, ${tamano(e.subida)} arriba" else null)
        p("Paquetes", n("paquetes_rx")?.let { "%,d abajo, %,d arriba".format(it, n("paquetes_tx")) }); p("Paquetes perdidos", n("perdidos")?.let { x -> val t = (n("paquetes_rx") ?: 0) + x; "%,d (%.2f %%)".format(x, if (t > 0) x * 100.0 / t else 0.0) }); p("Envíos sin confirmar", n("tx_fallidos")?.let { "%,d".format(it) })
        p("Chip", i["chip"]?.let { "AIC8800 (${it})" }); p("Firmware", i["fw"]); p("Dirección MAC", i["mac"]); p("Bandas", i["banda5"]?.let { if (it == "1") "2.4 y 5 GHz" else "Solo 2.4 GHz" }); p("Temperatura", n("temperatura")?.let { "$it °C" } , n("temperatura")?.let { if (it < 70) Color.BIEN else if (it < 90) Color.AMBAR else Color.ROJO } ?: Color.TEXTO)
    }
    private fun consultar() {
        if (proveedor) return
        proveedor = true; p("Proveedor e IP pública", "Preguntando…")
        thread { val r = runCatching { val s = Servidores.cercanos().first(); org.json.JSONObject(Web.texto("${s.ip}${if ('?' in s.ip) '&' else '?'}isp=true")).getString("processedString") }; post { proveedor = false; p("Proveedor e IP pública", r.getOrNull() ?: "No contestó. Inténtalo otra vez.") } }
    }
}
fun marcaDe(c: Context, mac: String) = if (mac.substring(0, 2).toInt(16) and 2 != 0) "Dirección propia del router" else Marcas.de(c, mac) ?: "No está en la lista"

// ------------------------------------------------------------------ Señal en vivo
class SenalPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Señal en vivo", casa, 500) {
    private val num = c.texto("", 64f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; includeFontPadding = false }; private val que = c.texto("", 17f, Color.SUAVE).apply { gravity = Gravity.CENTER }
    private val g = LineaView(c, 120, -95f, -25f) { "-25 dBm" }; private val s = Serie(120); private var mejor = -200; private val rec: TextView
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(24))); cuerpo.addView(que, medidas(TODO, JUSTO, arriba = dp(4))); tarjeta(24) { setPadding(dp(14), dp(12), dp(14), dp(12)); addView(g, medidas(TODO, dp(200))) }
        rec = parrafo("", 16); parrafo("Levanta las dos antenas y aleja el adaptador del teléfono con un cable corto. De -30 a -60 está perfecto y -80 ya es mala. Arriba de -20 está demasiado pegado al módem y puede rendir menos.", 10)
    }
    override fun latido() {
        val e = Motor.estado; if (e.fase != Fase.EN_LINEA) { num.text = "—"; que.text = "Conéctate a una red para medirla"; return }
        Motor.medir(); val d = e.senal; if (d >= 0) return
        s.mas(d.toFloat()); mejor = maxOf(mejor, d); num.text = "$d"; num.setTextColor(if (d > -20) Color.AMBAR else colorSenal(d)); que.text = "dBm · " + when { d > -20 -> "muy pegado, sepáralo tantito"; d >= -55 -> "excelente"; d >= -65 -> "muy buena"; d >= -72 -> "buena"; d >= -80 -> "regular, acércate"; else -> "mala, acércate" }
        rec.text = "La mejor de este rato: $mejor dBm"; g.poner(LineaView.Trazo(s.ultimos(120), colorSenal(d)))
    }
}

// ------------------------------------------------------------------ Ping en vivo
class PingPagina(c: Context, casa: Anfitrion) : Pagina(c, "Ping en vivo", casa::cerrar) {
    private val num = c.texto("—", 56f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; includeFontPadding = false }; private val g = LineaView(c, 120, 0f, null, 40f) { "${it.toInt()} ms" }; private val s = Serie(120)
    private val filas = listOf("Lo normal", "Mínimo", "Los peores", "Variación", "Perdidos").associateWith { c.renglon(it, "—") }; private val nota: TextView
    private var turno = 0; private var destino = 0; private val v = ArrayList<Float?>()
    private fun destinos() = listOf("Router" to (Motor.estado.ip?.let { Ip.texto(it.puerta) } ?: ""), "Internet" to "1.1.1.1", "Google" to "8.8.8.8", "Otro" to Ajustes.hostPing)
    init {
        destino = if (Motor.estado.ip != null) 0 else 1
        lateinit var seg: Segmentos
        seg = Segmentos(c, destinos().map { it.first }, destino) { if (it == 3) otro { ok -> if (ok) cambiar(3) else seg.poner(destino) } else cambiar(it) }; cuerpo.addView(seg)
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(22))); nota = parrafo("", 2).apply { gravity = Gravity.CENTER }
        tarjeta(18) { setPadding(dp(14), dp(12), dp(14), dp(12)); addView(g, medidas(TODO, dp(180))) }; tarjeta(12) { filas.values.forEach { addView(it) } }
        parrafo("Si el router ya sale alto, el problema es el Wi-Fi: acércate o cambia de canal. Si el router sale bien e Internet alto, es tu proveedor.", 14)
        cuerpo.addView(c.enlace("¿Por qué brinca?") { casa.abrir(BrincosPagina(c, casa)) }, medidas(TODO, JUSTO, arriba = dp(6)))
    }
    private fun otro(f: (Boolean) -> Unit) { Hoja(context, "¿A dónde?", true) { h -> val e = context.campo("ejemplo.com o 200.1.2.3", Ajustes.hostPing); addView(e, medidas(TODO, JUSTO, arriba = dp(14))); h.setOnCancelListener { f(false) }
        addView(context.boton("Hacer ping", true) { val t = e.text.toString().trim().removePrefix("https://").removePrefix("http://").substringBefore('/'); if (t.isNotEmpty()) { Ajustes.hostPing = t; h.dismiss(); f(true) } }, medidas(TODO, dp(52), arriba = dp(16))) } }
    private fun cambiar(i: Int) { destino = i; alMostrar() }
    override fun alOcultar() { turno++; keepScreenOn = false; Silencio.soltar(this) }
    override fun alMostrar() {
        Silencio.pedir(this); val yo = ++turno; v.clear(); s.limpiar(); num.text = "—"; keepScreenOn = true; val h = destinos()[destino].second; nota.text = h
        if (h.isEmpty()) { nota.text = "Conéctate con el adaptador para medir tu router"; return }
        thread(name = "ping") { try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); Eco(h).use { e -> runCatching { e.medir() }; post { if (yo == turno && h != e.ip.hostAddress) nota.text = "$h · ${e.ip.hostAddress}" }; while (yo == turno) { val t = System.nanoTime(); val x = runCatching { e.medir() }.getOrNull(); post { if (yo == turno) llego(x) }; Thread.sleep((500 - (System.nanoTime() - t) / 1_000_000).coerceIn(0, 500)) } } } catch (x: Exception) { post { if (yo == turno) nota.text = "No se encontró $h" } } }
    }
    private fun llego(x: Float?) {
        v += x; if (v.size > 5000) v.removeAt(0); s.mas(x ?: Float.NaN); num.text = if (x == null) "Perdido" else mseg(x); num.setTextColor(colorPing(x)); val b = v.filterNotNull()
        fun p(k: String, t: String, c: Int = Color.TEXTO) { filas[k]!!.dato.text = t; filas[k]!!.dato.setTextColor(c) }
        val m = Ping(v); if (destino in 1..2 && b.size >= 40 && b.size % 20 == 0) m.mediana?.let { Records.ver("ping", it, true) }; if (b.isNotEmpty()) { p("Lo normal", mseg(m.mediana), colorPing(m.mediana)); p("Mínimo", mseg(m.minimo)); p("Los peores", mseg(m.malo), colorPing(m.malo)); p("Variación", mseg(m.variacion)) }
        val mal = v.size - b.size; p("Perdidos", "$mal de ${v.size} (%.1f %%)".format(mal * 100f / v.size), if (mal == 0) Color.BIEN else if (mal * 50 < v.size) Color.AMBAR else Color.ROJO); g.poner(LineaView.Trazo(s.ultimos(120), Color.VERDE))
    }
}

// ------------------------------------------------------------------ Ping para juegos
class JuegosPagina(c: Context, casa: Anfitrion) : Pagina(c, "Ping para juegos", casa::cerrar) {
    private val zonas = listOf("México (Querétaro)" to "mx-central-1", "EE. UU. (Virginia)" to "us-east-1", "EE. UU. (Ohio)" to "us-east-2", "EE. UU. (California)" to "us-west-1", "EE. UU. (Oregón)" to "us-west-2", "Brasil (São Paulo)" to "sa-east-1", "Europa (Fráncfort)" to "eu-central-1", "Japón (Tokio)" to "ap-northeast-1")
    private val l = c.columna(); private var turno = 0; private val b: TextView
    init { parrafo("Mide cuánto tardas en llegar a los centros de datos de Amazon, donde se alojan muchos juegos. Escoge en tu juego la región que salga más baja.", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); b = c.boton("Medir otra vez") { medir() }; cuerpo.addView(b, medidas(TODO, dp(50), arriba = dp(14))) }
    override fun alMostrar() = medir(); override fun alOcultar() { turno++ }
    private fun medir() {
        val yo = ++turno; val r = HashMap<String, Float?>(); b.text = "Midiendo…"; pintar(r)
        // Por rondas y con la mediana: así un tropiezo de un segundo no castiga a una sola zona
        thread { val v = zonas.associate { it.second to ArrayList<Float?>() }; zonas.forEach { Sondas.tcp("dynamodb.${it.second}.amazonaws.com") }
            repeat(6) { zonas.forEach { (_, z) -> if (yo != turno) return@thread; v[z]!! += Sondas.tcp("dynamodb.$z.amazonaws.com"); val x = Ping(v[z]!!).mediana; post { if (yo == turno) { r[z] = x; pintar(r) } } } }; post { if (yo == turno) b.text = "Medir otra vez" } }
    }
    private fun pintar(r: Map<String, Float?>) { l.vaciar(); l.addView(context.tarjeta { zonas.sortedBy { r[it.second] ?: if (it.second in r) 9998f else 9999f }.forEach { (n, z) -> addView(context.renglon(n, if (z !in r) "…" else mseg(r[z]), if (z in r) colorPing(r[z]) else Color.SUAVE).apply { (getChildAt(0) as TextView).setTextColor(Color.TEXTO) }) } }) }
}

// ------------------------------------------------------------------ DNS
class DnsPagina(c: Context, casa: Anfitrion) : Pagina(c, "DNS más rápido", casa::cerrar) {
    private val l = c.columna(); private var turno = 0; private val b: TextView
    init { parrafo("Pregunta páginas conocidas a cada uno, en tres rondas, y compara lo que tardan.", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); b = c.boton("Comparar otra vez") { medir() }; cuerpo.addView(b, medidas(TODO, dp(50), arriba = dp(14))); parrafo("El que escojas se usa mientras estés conectado con el adaptador.", 10) }
    override fun alMostrar() = medir(); override fun alOcultar() { turno++ }
    private fun lista() = Ajustes.listaDns.dropLast(1).mapIndexed { i, d -> Triple(i, d.nombre, if (i == 0) Motor.estado.ip?.let { Ip.texto(it.dns1) } ?: "" else d.a) }.filter { it.third.isNotEmpty() }
    private fun medir() { val yo = ++turno; val r = HashMap<Int, Pair<Float?, Int>>(); b.text = "Comparando…"; pintar(r); thread { val q = lista(); val v = HashMap<Int, ArrayList<Float?>>(); repeat(3) { q.forEach { (i, _, ip) -> if (yo != turno) return@thread; val y = Sondas.dns(ip, 6); v.getOrPut(i) { ArrayList() } += y.first; val x = Ping(v[i]!!).mediana to y.second; post { if (yo == turno) { r[i] = x; pintar(r) } } } }; post { if (yo == turno) { b.text = "Comparar otra vez"; val n = lista(); val m = r.filter { it.value.first != null }.minByOrNull { it.value.first!! }; if (m != null) Archivos.guardar(Archivos.OTRO, "DNS más rápido", "Ganó ${n.first { it.first == m.key }.second}: ${mseg(m.value.first)}", n.map { (i, a, ip) -> "$a ($ip)" to mseg(r[i]?.first) }) } } } }
    private fun pintar(r: Map<Int, Pair<Float?, Int>>) {
        l.vaciar(); l.addView(context.tarjeta { lista().sortedBy { r[it.first]?.first ?: 9999f }.forEach { (i, n, ip) -> addView(context.fila {
            setPadding(dp(18), dp(10), dp(10), dp(10)); minimumHeight = dp(60); val x = r[i]
            addView(context.columna { addView(context.texto(n, 16f, Color.TEXTO, true)); addView(context.texto(ip, 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)); addView(context.texto(if (x == null) "…" else mseg(x.first), 15f, if (x == null) Color.SUAVE else colorPing(x.first?.times(2))).apply { fontFeatureSettings = "tnum" }, medidas(JUSTO, JUSTO, der = dp(8)))
            if (Ajustes.dns == i) addView(context.texto("En uso", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER }, medidas(dp(72), dp(48))) else addView(context.enlace("Usar") { Ajustes.dns = i; DriverService.actual?.rehacerTunel(); pintar(r) }, medidas(dp(72), dp(48)))
        }) } })
    }
}

// ------------------------------------------------------------------ Ruta
class RutaPagina(c: Context, casa: Anfitrion) : Pagina(c, "Ruta", casa::cerrar) {
    private val l = c.columna(); private var turno = 0; private val destino = c.campo("google.com", "google.com"); private val b: TextView
    init { cuerpo.addView(destino); b = c.boton("Trazar", true) { trazar() }; cuerpo.addView(b, medidas(TODO, dp(52), arriba = dp(10))); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(16))); parrafo("Cada renglón es un equipo por el que pasan tus datos. Donde el tiempo brinca y ya no baja, ahí está el retraso. Es normal que algunos no contesten.", 12) }
    override fun alOcultar() { turno++ }
    private fun trazar() {
        val yo = ++turno; l.vaciar(); val t = context.tarjeta(); l.addView(t); b.text = "Trazando…"; val saltos = java.util.Collections.synchronizedList(ArrayList<Pair<String, String>>()); val h = destino.text.toString().trim().removePrefix("https://").removePrefix("http://").substringBefore('/').ifEmpty { "google.com" }
        thread { val r = runCatching { Sondas.ruta(h, { yo == turno }) { s -> saltos += "Salto ${s.n}" to if (s.ip == null) "No contesta" else "${s.nombre ?: s.ip}, ${mseg(s.ms)}"; post { if (yo == turno) t.addView(context.fila {
            setPadding(dp(18), dp(9), dp(18), dp(9)); addView(context.texto("${s.n}", 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }, medidas(dp(30), JUSTO))
            addView(context.columna { addView(context.texto(s.ip ?: "No contesta", 15f, if (s.ip == null) Color.SUAVE else Color.TEXTO)); s.nombre?.let { addView(context.texto(it, 13f, Color.SUAVE)) } }, medidas(0, JUSTO, 1f, der = dp(8))); addView(context.texto(if (s.ip == null) "" else mseg(s.ms), 15f, colorPing(s.ms)).apply { fontFeatureSettings = "tnum" }) }.apply { entrar() }) } } }
            post { if (yo == turno) { b.text = "Trazar"; if (r.isSuccess && saltos.isNotEmpty()) Archivos.guardar(Archivos.OTRO, "Ruta a $h", "${saltos.size} saltos", saltos.toList()); if (r.isFailure || t.childCount == 0) t.addView(context.renglon("No se encontró $h", "")) } } }
    }
}

// ------------------------------------------------------------------ Equipos en la red
class EquiposPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Equipos en tu red", casa::cerrar) {
    private val l = c.columna(); private val nota: TextView; private val b: TextView; private var buscando = false
    private var ultimos: List<Equipo> = emptyList(); private var ipActual: Ip? = null
    init { nota = parrafo("", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); b = c.boton("Buscar otra vez") { buscar() }; cuerpo.addView(b, medidas(TODO, dp(50), arriba = dp(14))); parrafo("Toca un equipo para ver todo y poder despertarlo, abrir su página o bloquearlo. Los equipos dormidos pueden no aparecer.", 12) }
    override fun alMostrar() { if (l.childCount == 0) buscar() else ipActual?.let { pintar(ultimos, it) } }
    private fun buscar() {
        val ip = Motor.estado.ip; if (Motor.estado.fase != Fase.EN_LINEA || ip == null) { nota.text = "Conéctate a una red con el adaptador para ver quién está en ella."; return }
        if (buscando) return
        buscando = true; ipActual = ip; nota.text = "Preguntando a toda la red. Tarda unos segundos."; b.text = "Buscando…"
        thread { Equipos.buscar(context.applicationContext, Ip.texto(ip.puerta)) { e, fin -> post { ultimos = e; pintar(e, ip); if (fin) { if (!Conocidos.hayHistoria()) { e.forEach { Conocidos.registrar(it.mac) }; Conocidos.marcarHistoria() }; buscando = false; b.text = "Buscar otra vez" } } } }
    }
    private fun pintar(e: List<Equipo>, ip: Ip) {
        nota.text = if (e.isEmpty()) "Ningún equipo contestó. Algunos routers no dejan que se vean entre sí." else "${e.size + 1} equipos, contando este"; l.vaciar()
        l.addView(context.tarjeta {
            addView(renglonEquipo("Este dispositivo", "Tu teléfono · ${Ip.texto(ip.direccion)}", null, Color.VERDE, null))
            e.forEach { x ->
                val esRouter = x.ip == Ip.texto(ip.puerta); val etq = Conocidos.etiqueta(x.mac)
                val nom = etq ?: x.nombre ?: (if (esRouter) "Router" else x.tipo ?: x.marca ?: if (x.privada) "Equipo (dirección privada)" else "Equipo")
                val sub = listOfNotNull(if (esRouter) "Router" else x.tipo, x.ip).joinToString(" · ")
                val tag = when { Conocidos.mio(x.mac) -> "Tuyo" to Color.VERDE; Conocidos.hayHistoria() && Conocidos.nuevo(x.mac) -> "Nuevo" to Color.AMBAR; else -> null }
                addView(renglonEquipo(nom, sub, x.ms, Color.TEXTO, tag) { casa.abrir(EquipoPagina(context, x, ip, casa)) })
            }
        })
    }
    private fun renglonEquipo(n: String, d: String, ms: Float?, col: Int, tag: Pair<String, Int>?, tocar: (() -> Unit)? = null) = context.fila {
        setPadding(dp(18), dp(11), dp(14), dp(11)); if (tocar != null) tocable(0, 12) { tocar() }
        addView(context.columna { addView(context.texto(n, 16f, col, true)); addView(context.texto(d, 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f, der = dp(8)))
        if (tag != null) addView(context.texto(tag.first, 13f, tag.second, true).apply { background = placa(Color.FONDO, dp(8).toFloat()); setPadding(dp(8), dp(3), dp(8), dp(3)) }, medidas(JUSTO, JUSTO, der = dp(8)))
        addView(context.texto(ms?.let(::mseg) ?: "", 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }, medidas(JUSTO, JUSTO))
        if (tocar != null) addView(context.icono(R.drawable.ic_sigue, Color.SUAVE, 18), medidas(dp(20), dp(20), izq = dp(4)))
    }
}

// ------------------------------------------------------------------ Un equipo de la red
class EquipoPagina(c: Context, private val e: Equipo, private val ip: Ip, private val casa: Anfitrion) : Pagina(c, Conocidos.etiqueta(e.mac) ?: e.nombre ?: e.tipo ?: "Equipo", casa::cerrar) {
    private val esRouter = e.ip == Ip.texto(ip.puerta); private lateinit var ping: LinearLayout
    init { Conocidos.registrar(e.mac); armar() }
    private fun servicio(p: Int) = when (p) { 80, 8080 -> "página web"; 443 -> "web segura"; 22 -> "SSH"; 445, 139 -> "archivos Windows"; 3389 -> "escritorio remoto"; 62078 -> "sincronía Apple"; 9100, 631, 515 -> "impresión"; 554, 8554, 37777 -> "cámara"; 8008, 8009 -> "Chromecast"; 32400 -> "Plex"; 8096 -> "video"; 2049, 548 -> "archivos en red"; 21 -> "FTP"; 23 -> "Telnet"; 5000 -> "servidor"; else -> "$p" }
    private fun armar() {
        cuerpo.vaciar()
        tarjeta(4) {
            fun x(n: String, v: String?, col: Int = Color.TEXTO) { if (!v.isNullOrEmpty()) addView(context.renglon(n, v, col)) }
            val etq = Conocidos.etiqueta(e.mac)
            x("Nombre", etq ?: e.nombre, if (etq != null) Color.VERDE else Color.TEXTO)
            x("Tipo", if (esRouter) "Router" else e.tipo); x("Modelo", e.modelo)
            x("IP", e.ip); x("Dirección física (MAC)", e.mac)
            x("Fabricante", if (e.privada) "Dirección privada del aparato" else e.marca ?: "No está en la lista")
            x("Servicios abiertos", if (e.puertos.isEmpty()) null else e.puertos.joinToString(", ") { servicio(it) })
            ping = context.renglon("Respuesta", e.ms?.let(::mseg) ?: "Sin respuesta al ping", if (e.ms != null) colorPing(e.ms) else Color.SUAVE); addView(ping)
            if (Conocidos.mio(e.mac)) addView(context.renglon("Marca", "Tuyo", Color.VERDE))
        }
        val web = when { 443 in e.puertos -> "https://${e.ip}/"; 80 in e.puertos -> "http://${e.ip}/"; 8080 in e.puertos -> "http://${e.ip}:8080/"; else -> null }
        if (web != null) cuerpo.addView(context.boton("Abrir su página", true) { abrirWeb(context, web) }, medidas(TODO, dp(52), arriba = dp(14)))
        cuerpo.addView(context.boton("Despertarlo (Wake-on-LAN)") { despertar() }, medidas(TODO, dp(52), arriba = dp(10)))
        cuerpo.addView(context.boton("Hacer ping") { medirPing() }, medidas(TODO, dp(52), arriba = dp(10)))
        if (!esRouter) cuerpo.addView(context.boton("Bloquearlo en el router") { bloquear() }, medidas(TODO, dp(52), arriba = dp(10)))

        seccion("De este equipo")
        tarjeta { addView(context.interruptor("Es mío", "Para reconocerlo y poder despertarlo desde Herramientas.", Conocidos.mio(e.mac)) { Conocidos.ponerMio(e.mac, it) })
            addView(context.interruptor("Avisarme si se desconecta", "También cuando regrese. Reviso cada par de minutos mientras usas el adaptador.", e.mac in Vigilados.macs) { si -> Mem.pon("nom_${e.mac}", if (si) Conocidos.etiqueta(e.mac) ?: e.nombre ?: e.tipo else null); Vigilados.macs = if (si) Vigilados.macs + e.mac else Vigilados.macs - e.mac }) }
        tarjeta(10) {
            addView(accion("Ponerle un nombre") { renombrar() })
            addView(accion("Copiar la IP") { copiar(context, "IP", e.ip) })
            addView(accion("Copiar la MAC") { copiar(context, "MAC", e.mac) })
            addView(accion("Olvidar lo que sé de él") { Conocidos.olvidar(e.mac); casa.cerrar() })
        }
    }
    private fun accion(t: String, f: () -> Unit) = context.fila { setPadding(dp(18), dp(13), dp(14), dp(13)); minimumHeight = dp(52); tocable(0, 12) { f() }; addView(context.texto(t, 16f, Color.TEXTO), medidas(0, JUSTO, 1f)); addView(context.icono(R.drawable.ic_sigue, Color.SUAVE, 18), medidas(dp(20), dp(20))) }
    private fun medirPing() {
        ping.dato.text = "Midiendo…"; ping.dato.setTextColor(Color.SUAVE)
        thread { val xs = (1..5).map { runCatching { Eco(e.ip).use { it.medir(1000) } }.getOrNull() }; val ok = xs.filterNotNull()
            post { if (ok.isEmpty()) { ping.dato.text = "Sin respuesta (0 de 5)"; ping.dato.setTextColor(Color.SUAVE) } else { val m = ok.average().toFloat(); ping.dato.text = "${mseg(m)} (${ok.size} de 5)"; ping.dato.setTextColor(colorPing(m)) } } }
    }
    private fun despertar() {
        thread { val ok = Despertar.magico(e.mac, Despertar.difusion(Ip.texto(ip.direccion), ip.prefijo)); post { Toast.makeText(context, if (ok) "Lo mandé despertar. Si no enciende, revisa que esté activado el Wake-on-LAN en ese equipo." else "No se pudo mandar la señal.", Toast.LENGTH_LONG).show() } }
    }
    private fun bloquear() {
        copiar(context, "MAC", e.mac)
        Hoja(context, "Bloquear en el router") { h ->
            addView(context.texto("Tu adaptador es un equipo más de la red, así que no puede sacar a otro por su cuenta. Quien manda es el router.\n\nYa copié la MAC ${e.mac}. En la página del router busca \"Control de acceso\", \"Filtrado MAC\" o \"Dispositivos\" y bloquéala ahí: queda fuera aunque esté conectado.", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(6)))
            if (e.privada) addView(context.texto("Ojo: este aparato usa una dirección que cambia sola, así que el bloqueo puede durar poco.", 14f, Color.AMBAR).apply { setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(12)))
            addView(context.boton("Abrir la página del router", true) { abrirWeb(context, "http://${Ip.texto(ip.puerta)}/"); h.dismiss() }, medidas(TODO, dp(52), arriba = dp(16)))
        }
    }
    private fun renombrar() { Hoja(context, "Ponerle un nombre", true) { h ->
        val campo = context.campo("Como quieras llamarlo", Conocidos.etiqueta(e.mac) ?: ""); addView(campo, medidas(TODO, JUSTO, arriba = dp(14)))
        addView(context.boton("Guardar", true) { Conocidos.etiquetar(e.mac, campo.text.toString()); h.dismiss(); armar() }, medidas(TODO, dp(52), arriba = dp(16)))
    } }
}

// ------------------------------------------------------------------ Datos usados
class ConsumoPagina(c: Context, casa: Anfitrion) : Pagina(c, "Datos usados", casa::cerrar) {
    init { armar() }
    private fun armar() {
        cuerpo.vaciar(); val h = LocalDate.now(); val f = DateTimeFormatter.ofPattern("d", ES)
        tarjeta(4) { setPadding(dp(14), dp(14), dp(14), dp(8)); addView(DiasView(context, Consumo.ultimos(14).map { (d, x) -> Triple(LocalDate.ofEpochDay(d).format(f), x.first, x.second) }), medidas(TODO, dp(190))) }
        cuerpo.addView(context.fila { fun clave(t: String, col: Int) { addView(View(context).apply { background = placa(col, dp(5).toFloat()) }, medidas(dp(10), dp(10), der = dp(6))); addView(context.texto(t, 14f, Color.SUAVE), medidas(JUSTO, JUSTO, der = dp(18))) }; clave("Bajada", Color.VERDE); clave("Subida", PALETA[0]) }, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(6)))
        fun s(p: Pair<Long, Long>) = "${tamano(p.first + p.second)}  (↓ ${tamano(p.first)}, ↑ ${tamano(p.second)})"
        val hoy = h.toEpochDay()
        tarjeta(14) { addView(context.renglon("Hoy", s(Consumo.dia(hoy)))); addView(context.renglon("Últimos 7 días", s(Consumo.desde(hoy - 6)))); addView(context.renglon("Este mes", s(Consumo.desde(h.withDayOfMonth(1).toEpochDay())))) }
        cuerpo.addView(context.boton("Borrar la cuenta") { Hoja(context, "¿Borrar la cuenta?") { x -> addView(context.texto("Se borran los totales de todos los días.", 15f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(6))); addView(context.boton("Borrar") { Consumo.borrar(); x.dismiss(); armar() }, medidas(TODO, dp(50), arriba = dp(16))) } }, medidas(TODO, dp(50), arriba = dp(14)))
    }
}

// ------------------------------------------------------------------ Un punto de acceso
class DetalleRed(c: Context, private val r: Red, mia: Boolean, casa: Anfitrion) : Pagina(c, r.nombre.ifEmpty { "Red oculta" }, casa::cerrar) {
    init {
        tarjeta(4) {
            fun x(n: String, v: String, col: Int = Color.TEXTO) = addView(c.renglon(n, v, col))
            if (mia) x("Estado", "Conectado aquí", Color.VERDE)
            x("Señal", "${r.senal} dBm · ${(2 * (r.senal + 100)).coerceIn(0, 100)} %", colorSenal(r.senal)); x("Canal", "${r.canal} · ${r.frecuencia} MHz"); x("Ancho", "${r.ancho} MHz" + when (r.lado) { 1 -> ", hacia arriba"; 3 -> ", hacia abajo"; else -> "" })
            x("Generación", if (r.generacion > 0) "WiFi ${r.generacion}" else "Anterior a WiFi 4"); x("Seguridad", when (r.seguridad) { Seguridad.ABIERTA -> "Abierta"; Seguridad.WPA2 -> "WPA2"; Seguridad.WPA3 -> "WPA3"; Seguridad.EMPRESA -> "De empresa"; Seguridad.OTRA -> "Antigua (WEP o WPA)" })
            x("Antenas del router", "${r.antenas}"); x("Equipos conectados", if (r.carga >= 0) "${r.equipos}" else "El router no lo dice"); x("Canal en uso", if (r.carga >= 0) "${r.carga} %" else "El router no lo dice"); x("Dirección", r.bssid)
            val m = c.renglon("Fabricante", "…"); addView(m); thread { val t = marcaDe(c, r.bssid); post { m.dato.text = t } }
        }
        val b = c.boton("") {}; cuerpo.addView(b, medidas(TODO, dp(52), arriba = dp(16)))
        fun pintar() { b.text = if (Ajustes.fijo == r.bssid) "Dejar de fijarlo" else "Conectarme siempre a este" }
        b.setOnClickListener { Ajustes.fijo = if (Ajustes.fijo == r.bssid) null else r.bssid; Ajustes.aplicar(); pintar(); Toast.makeText(c, if (Ajustes.fijo == null) "Ya puede usar cualquiera" else "Se usa la próxima vez que te conectes", Toast.LENGTH_SHORT).show() }; pintar()
        parrafo("Sirve cuando la misma red sale de varios aparatos, como un router con repetidores, y quieres quedarte en el más cercano.", 10)
    }
}

// ------------------------------------------------------------------ Contraseñas
/** Páginas que saben qué hacer con el archivo que la persona escogió. */
interface RecibeCopia { fun recibir(b: ByteArray) }
class ContrasenasPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Redes guardadas", casa::cerrar), RecibeCopia {
    private val g = Guardado(c)
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    private fun armar() {
        parrafo("Las guarda la app en este dispositivo, cifradas. El adaptador no tiene dónde: su memoria es de solo lectura y únicamente trae el instalador de Windows.", 4)
        val l = g.todas()
        if (l.isNotEmpty()) tarjeta(14) { l.forEach { (red, clave) -> val n = String(red.chunked(2).map { it.toInt(16).toByte() }.toByteArray()); addView(context.fila {
            setPadding(dp(18), dp(8), dp(8), dp(8)); var ver = false; val t = context.texto(if (clave.isEmpty()) "Abierta" else "••••••••", 14f, Color.SUAVE).apply { setTextIsSelectable(true) }
            addView(context.columna { addView(context.texto(n, 16f, Color.TEXTO, true)); addView(t) }, medidas(0, JUSTO, 1f))
            if (clave.isNotEmpty()) addView(context.enlace("Ver") {}.apply { setOnClickListener { ver = !ver; t.text = if (ver) clave else "••••••••"; text = if (ver) "Ocultar" else "Ver" } })
            if (clave.isNotEmpty()) addView(context.enlace("QR") { casa.abrir(QrPagina(context, casa, red)) })
            addView(context.enlace("Olvidar") { g.olvidar(red); alMostrar() })
        }) } }
        seccion("Llevarlas a otro dispositivo")
        parrafo("Haz una copia aquí, mándala a tu tablet con Quick Share y ábrela allá desde esta misma pantalla. Va cerrada con una clave que tú pones.")
        if (l.isNotEmpty()) cuerpo.addView(context.boton("Hacer una copia", true) { copiar() }, medidas(TODO, dp(52), arriba = dp(14)))
        cuerpo.addView(context.boton("Traer una copia") { casa.traerCopia() }, medidas(TODO, dp(52), arriba = dp(10)))
        cuerpo.addView(context.enlace("Mejor una copia de todo") { casa.abrir(CopiaPagina(context, casa)) }, medidas(TODO, JUSTO, arriba = dp(4)))
    }
    private fun copiar() { Hoja(context, "Ponle una clave", true) { h ->
        val e = CampoClave(context, "Clave"); val a = context.texto("Al menos 6 caracteres. Te la va a pedir el otro dispositivo.", 14f, Color.SUAVE); addView(e, medidas(TODO, JUSTO, arriba = dp(14))); addView(a, medidas(TODO, JUSTO, arriba = dp(8)))
        lateinit var b: TextView; b = context.boton("Hacer la copia", true) { val k = e.texto; if (k.length < 6) { a.text = "Le faltan caracteres: mínimo 6."; a.setTextColor(Color.ROJO) } else { b.text = "Cerrando…"; b.isEnabled = false; thread { val r = runCatching { Respaldo.archivo(context.applicationContext).writeBytes(Respaldo.cerrar(g, k)) }.onFailure { Motor.anotar("copia: $it") }; post { if (r.isSuccess) { h.dismiss(); casa.compartirCopia() } else { b.isEnabled = true; b.text = "Hacer la copia"; a.text = "No se pudo hacer. Inténtalo otra vez."; a.setTextColor(Color.ROJO) } } } } }; addView(b, medidas(TODO, dp(52), arriba = dp(16)))
    } }
    override fun recibir(b: ByteArray) {
        if (!Respaldo.esCopia(b)) { Toast.makeText(context, "Ese archivo no es una copia de WiFi Driver", Toast.LENGTH_LONG).show(); return }
        Hoja(context, "Clave de la copia", true) { h ->
            val e = CampoClave(context, "Clave"); val a = context.texto("La que pusiste al hacerla.", 14f, Color.SUAVE); addView(e, medidas(TODO, JUSTO, arriba = dp(14))); addView(a, medidas(TODO, JUSTO, arriba = dp(8)))
            lateinit var bt: TextView; bt = context.boton("Traer contraseñas", true) { bt.text = "Abriendo…"; bt.isEnabled = false; val k = e.texto; thread { val n = runCatching { Respaldo.abrir(g, b, k) }.onFailure { Motor.anotar("copia: $it") }.getOrNull(); post { bt.isEnabled = true; bt.text = "Traer contraseñas"; if (n == null) { a.text = "Esa clave no abre la copia."; a.setTextColor(Color.ROJO) } else { h.dismiss(); alMostrar(); Toast.makeText(context, if (n == 1) "Se guardó 1 red" else "Se guardaron $n redes", Toast.LENGTH_LONG).show() } } } }; addView(bt, medidas(TODO, dp(52), arriba = dp(16)))
        }
    }
}

// ------------------------------------------------------------------ Apps fuera del adaptador
class AppsPagina(c: Context, casa: Anfitrion) : Pagina(c, "Apps que no usan el adaptador", casa::cerrar) {
    private var cambio = false; private val l = c.columna()
    init {
        parrafo("Las que prendas salen por el Wi-Fi o los datos del teléfono. Así usas los dos internet al mismo tiempo, por ejemplo: el juego por el adaptador y las descargas por el otro.", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); l.addView(c.texto("Buscando tus apps…", 15f, Color.SUAVE))
        thread { val pm = c.packageManager; @Suppress("DEPRECATION") val a = pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }.filter { it.packageName != c.packageName }.map { Triple(it.packageName, pm.getApplicationLabel(it).toString(), runCatching { pm.getApplicationIcon(it) }.getOrNull()) }.sortedWith(compareByDescending<Triple<String, String, *>> { it.first in Ajustes.fuera }.thenBy { it.second.lowercase() })
            post { l.vaciar(); l.addView(c.tarjeta { a.forEach { (p, n, ic) -> val f = c.interruptor(n, "", p in Ajustes.fuera) { si -> Ajustes.fuera = if (si) Ajustes.fuera + p else Ajustes.fuera - p; cambio = true } as android.widget.LinearLayout; if (ic != null) f.addView(android.widget.ImageView(c).apply { setImageDrawable(ic) }, 0, medidas(dp(32), dp(32), der = dp(14))); addView(f) } }) } }
    }
    override fun alOcultar() { if (cambio) { cambio = false; DriverService.actual?.rehacerTunel() } }
}

// ------------------------------------------------------------------ Cortes de internet
class CortesPagina(c: Context, casa: Anfitrion) : Pagina(c, "Cortes de internet", casa::cerrar) {
    private val fmt = SimpleDateFormat("d MMM, HH:mm", ES)
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    private fun armar() {
        val on = Cortes.vigilando()
        parrafo(if (on) "El adaptador revisa el internet cada minuto y anota cuándo se cae, aunque la app esté cerrada." else "Conéctate con el adaptador para que empiece a vigilar el internet.", 4)
        val arriba = Cortes.arriba(); val abajo = Cortes.abajo(); val total = arriba + abajo
        tarjeta(10) {
            addView(context.renglon("Estado ahora", if (!on) "Sin vigilar" else if (Cortes.caido) "Sin internet" else "Con internet", if (!on) Color.SUAVE else if (Cortes.caido) Color.ROJO else Color.VERDE))
            if (total > 0) { val pct = arriba * 100.0 / total; addView(context.renglon("Tiempo con internet", "%.1f %%".format(pct), if (pct >= 99) Color.BIEN else if (pct >= 95) Color.AMBAR else Color.ROJO)); addView(context.renglon("Vigilado en total", tiempo(total))); if (abajo > 0) addView(context.renglon("Sin internet en total", tiempo(abajo), Color.AMBAR)) }
        }
        val ev = Cortes.eventos()
        seccion(if (ev.isEmpty()) "Sin cortes" else "Cortes recientes")
        if (ev.isEmpty()) parrafo("No se ha caído desde que lo vigila.")
        else tarjeta { ev.forEach { x -> val dur = if (x[1] == 0L) -1L else (x[1] - x[0]) / 1000; addView(context.renglon(fmt.format(Date(x[0])), if (dur < 0) "sigue caído" else tiempo(dur.coerceAtLeast(1)), if (dur < 0) Color.ROJO else Color.TEXTO)) } }
        if (ev.isNotEmpty() || total > 0) cuerpo.addView(context.boton("Borrar el historial") { Cortes.borrar(); cuerpo.vaciar(); armar() }, medidas(TODO, dp(50), arriba = dp(14)))
    }
}

// ------------------------------------------------------------------ Revisar mi conexión (diagnóstico)
class DiagnosticoPagina(c: Context, casa: Anfitrion) : Pagina(c, "Revisar mi conexión", casa::cerrar) {
    private val rRut: LinearLayout; private val rNet: LinearLayout; private val rEst: LinearLayout; private val rDns: LinearLayout
    private val resumen = c.columna(); private val boton: TextView; private var corriendo = false; private var primera = true
    private val candidatos = listOf("Cloudflare" to "1.1.1.1", "Google" to "8.8.8.8", "AdGuard (quita anuncios)" to "94.140.14.14", "Quad9" to "9.9.9.9")

    init {
        parrafo("Reviso tu internet de punta a punta: si hay salida, qué tan estable va y si el DNS te está frenando.", 4)
        rRut = c.renglon("Hasta tu router", "—", Color.SUAVE); rNet = c.renglon("Internet", "—", Color.SUAVE); rEst = c.renglon("Estabilidad", "—", Color.SUAVE); rDns = c.renglon("DNS", "—", Color.SUAVE)
        tarjeta(10) { addView(rRut); addView(rNet); addView(rEst); addView(rDns) }
        boton = c.boton("Revisar") { if (!corriendo) revisar() }; cuerpo.addView(boton, medidas(TODO, dp(52), arriba = dp(14)))
        cuerpo.addView(resumen, medidas(TODO, JUSTO, arriba = dp(8)))
    }
    override fun alMostrar() { if (primera) { primera = false; revisar() } }

    private fun fijo(r: LinearLayout, v: String, col: Int) { r.dato.text = v; r.dato.setTextColor(col) }

    private fun revisar() {
        corriendo = true; boton.text = "Revisando…"; resumen.vaciar()
        fijo(rRut, "Midiendo…", Color.SUAVE); fijo(rNet, "—", Color.SUAVE); fijo(rEst, "—", Color.SUAVE); fijo(rDns, "—", Color.SUAVE)
        thread {
            val puerta = Motor.estado.ip?.takeIf { Motor.estado.fase == Fase.EN_LINEA }?.let { Ip.texto(it.puerta) } ?: Enlaces.leer(context).puerta
            val rut = puerta?.let { Medir.ping(it, 15, 80) }
            post { fijo(rRut, if (rut == null) "No hay" else if (rut.mediana == null) "No contesta el ping" else "${mseg(rut.mediana)} · variación ${mseg(rut.variacion)} · ${"%.0f".format(rut.perdidos)}% perdido", if (rut?.mediana == null) Color.SUAVE else if (rut.perdidos > 10 || rut.mediana > 60) Color.ROJO else if (rut.perdidos > 0 || rut.mediana > 25) Color.AMBAR else Color.BIEN); fijo(rNet, "Midiendo…", Color.SUAVE) }
            val (net, netMs) = internet()
            post { fijo(rNet, when (net) { 0 -> "Hay internet · ${netMs} ms"; 1 -> "Pide iniciar sesión"; else -> "Sin salida" }, if (net == 0) Color.BIEN else if (net == 1) Color.AMBAR else Color.ROJO); fijo(rEst, "Midiendo…", Color.SUAVE) }
            val (prom, jitter, perdida) = estabilidad()
            post { fijo(rEst, if (prom == null) "Sin respuesta" else "${mseg(prom)} · variación ${mseg(jitter)} · ${perdida}% perdido", if (prom == null || perdida > 10) Color.ROJO else if (jitter > 30 || perdida > 0) Color.AMBAR else Color.VERDE); fijo(rDns, "Midiendo…", Color.SUAVE) }
            val (actual, mejor) = revisarDns()
            post {
                fijo(rDns, if (mejor == null) "No contestó" else "tú ${actual?.let { mseg(it) } ?: "—"} · mejor ${mseg(mejor.second)} (${mejor.first.first})", if (actual == null && mejor == null) Color.ROJO else Color.VERDE)
                armarResumen(net, prom, jitter, perdida, actual, mejor, rut); corriendo = false; boton.text = "Revisar otra vez"
            }
        }
    }

    /** 0 hay internet, 1 portal cautivo, 2 nada. Segundo valor: ms. */
    private fun internet(): Pair<Int, Long> {
        val t = SystemClock.elapsedRealtime()
        val r = runCatching { (java.net.URL("https://connectivitycheck.gstatic.com/generate_204").openConnection() as java.net.HttpURLConnection).run { connectTimeout = 5000; readTimeout = 5000; instanceFollowRedirects = false; useCaches = false; try { responseCode } finally { disconnect() } } }.getOrNull()
        val ms = SystemClock.elapsedRealtime() - t
        return when (r) { 204 -> 0 to ms; null -> 2 to ms; else -> 1 to ms }
    }
    private fun estabilidad(): Triple<Float?, Float, Int> {
        val r = Medir.ping("1.1.1.1", 25, 100); return Triple(r.mediana, r.variacion, Math.round(r.perdidos))
    }
    private fun revisarDns(): Pair<Float?, Pair<Pair<String, String>, Float>?> {
        val actuales = (if (Motor.estado.fase == Fase.EN_LINEA) Ajustes.dnsElegidos() else emptyList()).ifEmpty { null } ?: Motor.estado.ip?.let { listOf(Ip.texto(it.dns1), Ip.texto(it.dns2)) }?.filter { it != "0.0.0.0" }
            ?: Enlaces.leer(context).let { listOfNotNull(it.puerta) + it.dns }
        val actual = actuales.firstNotNullOfOrNull { Sondas.dns(it).first }
        val medido = candidatos.mapNotNull { cns -> Sondas.dns(cns.second).first?.let { cns to it } }
        return actual to medido.minByOrNull { it.second }
    }

    private fun armarResumen(net: Int, prom: Float?, jitter: Float, perdida: Int, actualDns: Float?, mejor: Pair<Pair<String, String>, Float>?, rut: Ping?) {
        resumen.vaciar()
        val lineas = ArrayList<Pair<String, Int>>()
        when (net) { 0 -> lineas += "Tienes salida a internet." to Color.VERDE; 1 -> lineas += "La red te manda a una página para iniciar sesión (Wi-Fi público)." to Color.AMBAR; else -> lineas += "No hay salida a internet ahora mismo." to Color.ROJO }
        if (prom == null) lineas += "No contesta el ping; puede estar bloqueado o muy caído." to Color.AMBAR
        else {
            // Lo que ya se pierde o varía antes del router es del Wi-Fi; lo que aparece después, del proveedor
            val esWifi = rut?.mediana != null && (rut.perdidos >= perdida * .6f && perdida > 0 || rut.variacion > jitter * .6f && jitter > 30)
            if (perdida > 0) lineas += (if (esWifi) "Pierdes $perdida% de los paquetes entre tu equipo y el router: es el Wi-Fi. Acércate, cambia de canal o prueba 20 MHz." else if (rut?.mediana != null) "Pierdes $perdida% de los paquetes después del router: es tu proveedor, no el Wi-Fi." else "Pierdes $perdida% de los paquetes: suele ser señal débil o interferencia. Acércate al router.") to if (perdida > 10) Color.ROJO else Color.AMBAR
            if (jitter > 30) lineas += "El ping varía mucho (${mseg(jitter)}): malo para juegos y llamadas. " + (if (esWifi) "Viene del Wi-Fi: acércate o cambia de canal." else "Viene de después del router: pausa descargas o prende la Fila inteligente en Modo juego.") to Color.AMBAR
            if (perdida == 0 && jitter <= 30) lineas += "La conexión va estable." to Color.VERDE
        }
        val baja = mejor != null && (actualDns == null || mejor.second < actualDns - 15)
        if (baja) lineas += "Tu DNS va lento. El más rápido ahora es ${mejor!!.first.first} (${mejor.first.second}), ${mseg(mejor.second)}." to Color.AMBAR
        else lineas += "Tu DNS responde bien." to Color.VERDE

        val peor = lineas.firstOrNull { it.second == Color.ROJO } ?: lineas.firstOrNull { it.second == Color.AMBAR }
        Archivos.guardar(Archivos.REVISION, "Revisión de mi conexión", peor?.first ?: "Todo bien: hay internet, va estable y el DNS contesta.", listOf("Hasta tu router" to rRut.dato.text.toString(), "Internet" to rNet.dato.text.toString(), "Estabilidad" to rEst.dato.text.toString(), "DNS" to rDns.dato.text.toString()) + lineas.map { "Encontré" to it.first })
        tarjetaEn(resumen) { lineas.forEach { (t, col) -> addView(context.fila { setPadding(dp(16), dp(9), dp(16), dp(9))
            addView(context.texto("•", 15f, col), medidas(JUSTO, JUSTO, der = dp(10))); addView(context.texto(t, 15f, Color.TEXTO).apply { setLineSpacing(0f, 1.15f) }, medidas(0, JUSTO, 1f)) }) } }

        if (baja && mejor != null) {
            val idx = Ajustes.listaDns.indexOfFirst { it.a == mejor.first.second }
            if (Motor.estado.fase == Fase.EN_LINEA && idx > 0) resumen.addView(context.boton("Usar ${mejor.first.first} en el adaptador", true) { Ajustes.dns = idx; DriverService.actual?.rehacerTunel(); Toast.makeText(context, "Listo, DNS cambiado a ${mejor.first.first}", Toast.LENGTH_SHORT).show(); revisar() }, medidas(TODO, dp(52), arriba = dp(12)))
            else resumen.addView(context.texto("Para usarlo: ponlo en Ajustes del adaptador, o en Android en Ajustes › Red › DNS privado (${mejor.first.second}).", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4), der = dp(4)))
        }
        resumen.entrar()
    }
    private fun tarjetaEn(l: LinearLayout, f: LinearLayout.() -> Unit) = l.addView(context.columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(0, dp(6), 0, dp(6)); f() }, medidas(TODO, JUSTO, arriba = dp(4)))
}

// ------------------------------------------------------------------ Despertar equipos (Wake-on-LAN)
class DespertarPagina(c: Context, casa: Anfitrion) : Pagina(c, "Despertar equipos", casa::cerrar) {
    init { armar() }
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    private fun armar() {
        parrafo("Wake-on-LAN enciende una computadora dormida mandándole una señal por la red. Actívalo primero en ese equipo (en la BIOS y en su tarjeta de red); por cable funciona mejor.", 4)
        val ip = Motor.estado.ip; val mios = Conocidos.mios(); val tel = if (ip == null) runCatching { Enlaces.leer(context) }.getOrNull()?.takeIf { it.transporte == Transporte.WIFI || it.transporte == Transporte.CABLE }?.ip else null
        if (mios.isEmpty()) { parrafo("Marca un equipo como tuyo en \"Equipos en tu red\" y aparecerá aquí para despertarlo con un toque, aunque esté apagado.", 10); return }
        tarjeta(6) { mios.forEach { mac -> val n = Conocidos.etiqueta(mac) ?: mac
            addView(context.fila { setPadding(dp(18), dp(10), dp(12), dp(10)); minimumHeight = dp(56)
                addView(context.columna { addView(context.texto(n, 16f, Color.TEXTO, true)); addView(context.texto(mac, 13f, Color.SUAVE)) }, medidas(0, JUSTO, 1f, der = dp(8)))
                addView(context.enlace("Despertar") { if (ip == null && tel == null) Toast.makeText(context, "Conéctate a su misma red para despertarlo.", Toast.LENGTH_SHORT).show() else thread { val ok = Despertar.magico(mac, if (ip != null) Despertar.difusion(Ip.texto(ip.direccion), ip.prefijo) else Despertar.difusion(tel!!, 24)); post { Toast.makeText(context, if (ok) "Señal enviada a $n." else "No se pudo.", Toast.LENGTH_SHORT).show() } } })
            }) } }
        if (ip == null && tel == null) parrafo("Ahora mismo no estás en ninguna red, así que no se puede mandar la señal.", 10, Color.AMBAR)
    }
}
