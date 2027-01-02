package com.lalocf.wifidriver.motor

import android.net.Network
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.concurrent.thread

// ------------------------------------------------------------------ 132. Lo mismo por los dos lados
/**
 * Cada paquete del juego sale por el adaptador y por el teléfono. El servidor de la VPN se queda con el que llegue primero, tira el
 * repetido, y contesta por donde llegó: si un lado brinca, el otro ya había llegado. Solo sirve con la VPN puesta.
 */
object Doble {
    const val JUEGOS = 1; const val TODO = 2
    var encendido get() = Mem.b("doble", false); set(v) { Mem.pon("doble", v); revisar() }
    /** Solo mientras se juega. */
    var jugando get() = Mem.b("dobleJugando", true); set(v) { Mem.pon("dobleJugando", v); revisar() }
    var modo get() = Mem.n("dobleModo", JUEGOS); set(v) { Mem.pon("dobleModo", v); if (puesto) poner(true) }
    @Volatile var puesto = false; private set; private var con: Network? = null; private var noAntes = 0L
    /** Qué falta para que empiece, o vacío. */
    val falta: String get() = when { !Vpn.puesta -> "Prende tu VPN: ella junta los paquetes."; Motor.estado.fase != Fase.EN_LINEA -> "Conecta el adaptador a una red."; Puente.red == null -> "Prende también el Wi-Fi o los datos del teléfono."; Puente.conDatos && !Presupuesto.puede -> "Ya se usaron los datos de hoy."; Vpn.estado().fase != 2 -> "Esperando a tu VPN."; Puente.porTelefono -> "El adaptador no tiene internet: todo va por el teléfono."; jugando && Juego.jugando == null -> "Empieza cuando abras un juego."; else -> "" }
    private fun poner(si: Boolean) { val ok = Motor.vpnDoble(if (si) modo else 0); puesto = si && ok; con = if (puesto) Puente.red else null; noAntes = SystemClock.elapsedRealtime() + 3_000; Motor.anotar("doble: ${if (puesto) "por los dos lados" else if (si) "no se pudo abrir el lado del teléfono" else "apagado"}"); Motor.avisar() }
    fun revisar() {
        val si = encendido && falta.isEmpty(); val t = SystemClock.elapsedRealtime()
        if (si && t > noAntes && (!puesto || con != Puente.red || Motor.vpnCuentas()[4] == 0L)) poner(true) else if (!si && puesto) poner(false)
    }
    class Cuenta(val adaptador: Long, val telefono: Long, val dobles: Long) { val parte get() = if (adaptador + telefono == 0L) .5f else adaptador / (adaptador + telefono).toFloat() }
    /** Por dónde llegaron las respuestas: el servidor contesta por el lado que le ganó. */
    fun cuenta() = Motor.vpnCuentas().let { Cuenta(it[1], it[2], it[3]) }
}

// ------------------------------------------------------------------ 133. Presupuesto de datos
/** Cuántos datos móviles pueden gastar al día las ayudas de la app. Lo que tú uses sin el adaptador no se toca. */
object Presupuesto {
    var encendido get() = Mem.b("presu", true); set(v) { Mem.pon("presu", v); Motor.avisar() }
    var tope get() = Mem.n("presuMb", 200); set(v) { Mem.pon("presuMb", v.coerceIn(10, 20_000)); Motor.avisar() }
    /** También cuenta lo que se baja al sumar con datos. */
    var sumar get() = Mem.b("presuSuma", false); set(v) = Mem.pon("presuSuma", v)
    private var guardado = 0L; private var dia = ""; private var bytes = 0L; private var antes = -1L
    private fun leer() { val h = Dia.hoy(); if (h != dia) { if (dia.isNotEmpty()) Mem.pon("presuDia_$dia", (bytes / 1000).toInt()); dia = h; bytes = Mem.n("presuDia_$h", 0) * 1000L; guardado = bytes } }
    val usados: Long get() { leer(); return bytes }
    /** "Seguir por hoy": vale hasta la medianoche. */
    private val perdon get() = Mem.s("presuPerdon") == Dia.hoy()
    fun perdonar() { Mem.pon("presuPerdon", Dia.hoy()); Motor.avisar() }
    val perdonado get() = perdon
    val puede get() = !encendido || perdon || usados < tope * 1_000_000L
    fun dias(n: Int): List<Pair<Long, Long>> { leer(); val c = Calendar.getInstance(); val f = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US); return (0 until n).map { val k = f.format(c.time); val t = c.timeInMillis; c.add(Calendar.DAY_OF_YEAR, -1); t to (if (k == dia) bytes else Mem.n("presuDia_$k", 0) * 1000L) }.reversed() }
    /** Cada segundo. */
    fun segundo() {
        leer(); val v = Motor.vpnCuentas()[0]; val d = if (antes < 0 || v < antes) 0 else v - antes; antes = v
        // La VPN sin adaptador es tu internet de siempre, no una ayuda
        val ayuda = Puente.conDatos && (Puente.porTelefono || Doble.puesto) && !FiltroService.conVpn; var x = if (ayuda) d else 0L
        if (sumar && Suma.conDatos && Suma.camino == Suma.LOS_DOS) x += Suma.porSegundo
        if (x == 0L) return
        val era = bytes; bytes += x; if (bytes - guardado > 500_000) { guardado = bytes; Mem.pon("presuDia_$dia", (bytes / 1000).toInt()) }
        if (!encendido || perdon) return
        val t = tope * 1_000_000L; if (era < t * 8 / 10 && bytes >= t * 8 / 10) Portero.decir("Van 8 de cada 10 de tus datos de hoy", "Las ayudas de la app llevan ${com.lalocf.wifidriver.ui.tamano(bytes)} de ${tope} MB.", "Presupuesto de datos")
        if (era < t && bytes >= t) { Mem.pon("presuDia_$dia", (bytes / 1000).toInt()); if (sumar && Suma.conDatos && Suma.camino == Suma.LOS_DOS) Motor.enPrincipal { Suma.camino = Suma.ADAPTADOR }; Portero.decir("Se acabaron los datos de hoy", "El cambio sin cortes y el envío doble ya no usan tus datos hasta mañana. Toca si quieres seguir.", "Presupuesto de datos"); Motor.anotar("presupuesto: se llegó a $tope MB") }
    }
}

// ------------------------------------------------------------------ 131. Portero
/** Quién entra por tu puerta, desde qué país, cuánto se queda, y a quién no dejar pasar. */
object Portero {
    class Visita(val ip: String, val pais: String?, val segundos: Long, val quieto: Long, val entra: Long, val sale: Long, val casa: Boolean) { val dentro get() = quieto < 60 }
    class Fuera(val ip: String, val hasta: Long, val pais: String)
    class Paso(val cuando: Long, val ip: String, val pais: String, val segundos: Long, val bytes: Long)
    var avisar get() = Mem.b("porteroAvisa", true); set(v) = Mem.pon("porteroAvisa", v)
    /** Abrir solo a ciertas horas. */
    var horario get() = Mem.b("porteroHoras", false); set(v) { Mem.pon("porteroHoras", v); Puerta.revisar() }
    var de get() = Mem.n("porteroDe", 16 * 60); set(v) { Mem.pon("porteroDe", v); Puerta.revisar() }
    var a get() = Mem.n("porteroA", 22 * 60); set(v) { Mem.pon("porteroA", v); Puerta.revisar() }
    private fun ahora() = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
    fun toca(m: Int, de: Int, a: Int) = if (de <= a) m in de until a else m >= de || m < a
    fun esHora() = !horario || toca(ahora(), de, a)
    fun hora(m: Int) = "${(m / 60 + 11) % 12 + 1}:${"%02d".format(m % 60)} ${if (m < 720) "am" else "pm"}"

    var fuera: List<Fuera> get() = Mem.lista("porteroFuera").mapNotNull { x -> x.split('|').takeIf { it.size == 3 }?.let { Fuera(it[0], it[1].toLongOrNull() ?: 0, it[2]) } }.filter { it.hasta == 0L || it.hasta > System.currentTimeMillis() }.sortedBy { it.ip }
        private set(v) { Mem.pon("porteroFuera", v.map { "${it.ip}|${it.hasta}|${it.pais}" }.toSet()); mandar() }
    private var mandado = ""
    private fun mandar() { val v = fuera; mandado = v.joinToString { it.ip }; Motor.vpnFuera(v.take(64).map { Presenta.entero(it.ip) }.toIntArray()); Motor.avisar() }
    /** [minutos] 0: para siempre. */
    fun sacar(v: Visita, minutos: Int) { fuera = fuera.filter { it.ip != v.ip } + Fuera(v.ip, if (minutos == 0) 0 else System.currentTimeMillis() + minutos * 60_000L, v.pais ?: "No se sabe"); Motor.anotar("portero: fuera ${v.ip}, $minutos min") }
    fun perdonar(f: Fuera) { fuera = fuera.filter { it.ip != f.ip } }

    @Volatile var visitas: List<Visita> = emptyList(); private set; @Volatile var tocaron = 0L; private set
    private val dentro = HashMap<String, Visita>(); private var cargado = false
    var pasos: List<Paso> get() = runCatching { JSONArray(Mem.s("porteroPasos") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Paso(o.getLong("t"), o.getString("i"), o.getString("p"), o.getLong("s"), o.getLong("b")) } } } }.getOrDefault(emptyList()); private set(v) = Mem.pon("porteroPasos", JSONArray().apply { v.take(100).forEach { put(JSONObject().put("t", it.cuando).put("i", it.ip).put("p", it.pais).put("s", it.segundos).put("b", it.bytes)) } }.toString())
    fun olvidarPasos() { pasos = emptyList() }
    fun leer(s: String): Pair<Long, List<Visita>> {
        val l = s.lines(); val v = l.drop(1).mapNotNull { x -> x.split('|').takeIf { it.size == 7 } }.groupBy { it[0] }.map { (ip, r) -> Visita(ip, Paises.de(ip)?.nombre, r.maxOf { it[3].toLong() }, r.minOf { it[4].toLong() }, r.sumOf { it[5].toLong() }, r.sumOf { it[6].toLong() }, r.all { it[1] == "6" } && CasaLejos.sirve) }
        return (l.firstOrNull()?.toLongOrNull() ?: 0L) to v.sortedWith(compareBy<Visita> { !it.dentro }.thenByDescending { it.segundos })
    }
    /** Cada cinco segundos. */
    fun segundo() {
        if (fuera.joinToString { it.ip } != mandado) mandar()
        if (Puerta.publico == 0) { if (visitas.isNotEmpty()) { visitas = emptyList(); cierra(emptyList()) }; return }
        if (!cargado) { cargado = true; thread(name = "paises") { runCatching { Paises.cargar(Extras.app) } } }
        val (n, v) = leer(Motor.vpnVisitas()); tocaron = n; visitas = v
        v.filter { it.dentro && it.ip !in dentro }.forEach { x -> Motor.anotar("portero: entró ${x.ip}"); if (avisar && !x.casa) decir("Alguien entró a tu servidor", "Desde ${x.pais ?: "un lugar que no reconozco"}, ${x.ip}.", "Portero") }
        cierra(v)
    }
    private fun cierra(v: List<Visita>) { val hoy = v.filter { it.dentro }.associateBy { it.ip }; val salieron = dentro.filterKeys { it !in hoy }.values.filter { !it.casa }; if (salieron.isNotEmpty()) pasos = salieron.map { Paso(System.currentTimeMillis() - it.segundos * 1000, it.ip, it.pais ?: "No se sabe", it.segundos, it.entra + it.sale) } + pasos; dentro.clear(); dentro += hoy }
    fun decir(t: String, x: String, lleva: String? = null) { DriverService.actual?.avisar(t, x, lleva) ?: FiltroService.actual?.avisar(t, x) }
}

// ------------------------------------------------------------------ 130. Invitación a Minecraft
/** Un enlace que le agrega tu servidor al Minecraft de tu amigo. */
object Invitacion {
    var nombre get() = Mem.s("invitaNombre") ?: "Servidor de Lalo"; set(v) = Mem.pon("invitaNombre", v.trim().take(24).replace("|", " ").ifEmpty { "Servidor de Lalo" })
    /** La última que se mandó: si ya no es la misma, hay que mandar otra. */
    var mandada: String get() = Mem.s("invitaMandada") ?: ""; set(v) { Mem.pon("invitaMandada", v); Motor.avisar() }
    fun direccion() = Puerta.direccion()?.takeIf { Puerta.encendida }?.let { "${it.first}:${it.second}" }
    fun enlace(d: String) = "minecraft://?addExternalServer=" + java.net.URLEncoder.encode(nombre, "UTF-8").replace("+", "%20") + "%7C" + d
    fun texto(d: String) = "Entra a «$nombre»\n\nEn Minecraft: Jugar › Servidores › Agregar servidor\nDirección: ${d.substringBefore(':')}\nPuerto: ${d.substringAfter(':')}"
    val vieja get() = mandada.isNotEmpty() && direccion().let { it != null && it != mandada }
}
