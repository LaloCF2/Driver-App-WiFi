package com.lalocf.wifidriver.motor

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import com.lalocf.wifidriver.red.Eco
import com.lalocf.wifidriver.red.Medir
import com.lalocf.wifidriver.red.Resultado
import com.lalocf.wifidriver.red.Sondas
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.concurrent.thread

/** Memoria de lo que decide la app sola. */
object Mem {
    lateinit var p: SharedPreferences; private set
    fun iniciar(c: Context) { if (!::p.isInitialized) p = c.applicationContext.getSharedPreferences("cerebro", Context.MODE_PRIVATE) }
    fun n(k: String, d: Int) = p.getInt(k, d)
    fun pon(k: String, v: Int) = p.edit().putInt(k, v).apply()
    fun b(k: String, d: Boolean) = p.getBoolean(k, d)
    fun pon(k: String, v: Boolean) = p.edit().putBoolean(k, v).apply()
    fun s(k: String): String? = p.getString(k, null)
    fun pon(k: String, v: String?) = p.edit().putString(k, v).apply()
    fun lista(k: String): Set<String> = p.getStringSet(k, emptySet())!!.toSet()
    fun pon(k: String, v: Set<String>) = p.edit().putStringSet(k, v).apply()
}

/** Bitácora en palabras llanas de lo que la app notó o arregló. */
object Diario {
    class Nota(val cuando: Long, val tipo: Char, val texto: String)
    const val ARREGLO = 'a'; const val AVISO = 'v'; const val JUEGO = 'j'; const val CALOR = 'c'; const val VUELO = 'f'
    fun notas(): List<Nota> = runCatching { JSONArray(Mem.s("diario") ?: "[]").let { a -> (0 until a.length()).map { val o = a.getJSONObject(it); Nota(o.getLong("t"), o.getString("k")[0], o.getString("s")) } } }.getOrDefault(emptyList())
    @Synchronized fun anotar(tipo: Char, texto: String) {
        Motor.anotar("diario: $texto"); val v = notas(); if (v.firstOrNull()?.let { it.texto == texto && System.currentTimeMillis() - it.cuando < 600_000 } == true) return
        Mem.pon("diario", JSONArray().apply { (listOf(Nota(System.currentTimeMillis(), tipo, texto)) + v).take(150).forEach { put(JSONObject().put("t", it.cuando).put("k", it.tipo.toString()).put("s", it.texto)) } }.toString())
    }
    fun borrar() = Mem.pon("diario", null)
}

/** Un toque para cambiar cómo se porta todo. No toca lo que la persona puso en Ajustes: al volver a Normal queda igual. */
object Perfil {
    const val NORMAL = 0; const val JUGAR = 1; const val DESCARGAR = 2; const val AHORRAR = 3; const val NOCHE = 4
    val nombres = listOf("Normal", "Jugar", "Descargar", "Ahorrar", "Noche")
    val notas = listOf("Usa lo que tienes en Ajustes.", "Tus juegos van primero, lo demás cede y la radio no se duerme.", "Todo el internet para lo que estés bajando, sin frenos.", "La radio duerme entre paquetes y la app revisa menos.", "Como Ahorrar, y sin avisos de la app.")
    var actual: Int
        get() = Mem.n("perfil", NORMAL)
        set(v) { Mem.pon("perfil", v); Motor.anotar("perfil ${nombres[v]}"); Ajustes.aplicar(); Juego.segundo(); DriverService.actual?.refrescarAviso(); Motor.avisar() }
    val prioridad get() = when (actual) { JUGAR -> true; DESCARGAR -> false; else -> Ajustes.prioridad }
    val ahorro get() = when (actual) { JUGAR, DESCARGAR -> false; AHORRAR, NOCHE -> true; else -> Ajustes.ahorro }
    val callado get() = actual == NOCHE
    val ligero get() = actual == AHORRAR || actual == NOCHE
}

/** Lo más que ha dado este internet hace poco, en kbps. Sirve para repartirlo sin adivinar. */
object Capacidad {
    private var b = 0f; private var s = 0f
    fun ver(bajaPs: Long, subePs: Long) { b = maxOf(b * .9998f, bajaPs * .008f); s = maxOf(s * .9998f, subePs * .008f) }
    private fun prueba() = Resultado.guardados().firstOrNull { it.red.startsWith("Adaptador") && System.currentTimeMillis() - it.cuando < 3 * 86_400_000L }
    val baja get() = maxOf(b, (prueba()?.bajada ?: 0f) * 900f, 6_000f).toInt()
    val sube get() = maxOf(s, (prueba()?.subida ?: 0f) * 900f, 2_000f).toInt()
}

// ------------------------------------------------------------------ Juegos
/** Nota cuándo un juego está usando la red y hace que lo demás ceda mientras dura. */
object Juego {
    private lateinit var app: Context
    @Volatile private var uids = emptyMap<Int, String>()        // uid -> paquete
    var auto get() = Mem.b("juegoAuto", true); set(v) { Mem.pon("juegoAuto", v); segundo() }
    /** Qué tanto se deja a lo demás: 0 casi nada, 1 un poco, 2 la mitad. */
    var reparto get() = Mem.n("juegoReparto", 1); set(v) { Mem.pon("juegoReparto", v); if (jugando != null) poner(true) }
    var jugando: String? = null; private set
    private var desde = 0L; private var visto = 0L; private var seguidos = 0; private var puesto = false

    fun iniciar(c: Context) { app = c.applicationContext; thread(name = "juegos") { releer() } }
    @Suppress("DEPRECATION") private fun deFabrica(i: ApplicationInfo) = i.category == ApplicationInfo.CATEGORY_GAME || i.flags and ApplicationInfo.FLAG_IS_GAME != 0
    fun es(i: ApplicationInfo) = if (i.packageName in Mem.lista("juegoSi")) true else if (i.packageName in Mem.lista("juegoNo")) false else deFabrica(i)
    fun marcar(i: ApplicationInfo, si: Boolean) { Mem.pon("juegoSi", Mem.lista("juegoSi").let { if (si) it + i.packageName else it - i.packageName }); Mem.pon("juegoNo", Mem.lista("juegoNo").let { if (si) it - i.packageName else it + i.packageName }); thread { releer() } }
    fun releer() { uids = runCatching { Apps.instaladas(app).filter { es(it) }.associate { it.uid to it.packageName } + if (com.lalocf.wifidriver.BuildConfig.DEBUG && Mem.b("juegoShell", false)) mapOf(2000 to "com.android.chrome") else emptyMap() }.getOrDefault(emptyMap()) }

    private fun tope() = when (reparto) { 0 -> 600; 2 -> Capacidad.baja / 2; else -> (Capacidad.baja * .18f).toInt().coerceAtLeast(1200) }
    private fun poner(si: Boolean) { puesto = si; Motor.juego(uids.keys.toIntArray(), if (si) tope() else 0); Fila.revisar() }

    /** Cada segundo, en el hilo principal. */
    fun segundo() {
        val quiere = (auto && Perfil.actual != Perfil.DESCARGAR) || Perfil.actual == Perfil.JUGAR
        if (Motor.estado.fase != Fase.EN_LINEA || !quiere || uids.isEmpty()) { if (jugando != null) termino(); if (puesto) poner(false); cede(); return }
        val t = SystemClock.elapsedRealtime(); val g = Motor.gastos().filter { it.uid in uids }.maxByOrNull { it.juegoPs * 1000L + it.porSegundo }
        val activo = g != null && (g.juegoPs >= 8 || (Perfil.actual == Perfil.JUGAR && g.porSegundo > 2_000))
        seguidos = if (activo) seguidos + 1 else 0; if (activo) visto = t
        if (seguidos >= 2 && jugando == null) {
            val k = uids[g!!.uid]!!; jugando = k; desde = t; poner(true); Diario.anotar(Diario.JUEGO, "Empezaste a jugar ${Apps.de(app, g.uid).nombre}: lo demás cede."); DriverService.actual?.refrescarAviso(); Motor.avisar()
        }
        if (jugando != null) {
            if (activo && (t - desde) / 1000 % 20 == 5L) Motor.destinos(g!!.uid).firstOrNull { it.hace <= 3 }?.let { Mem.pon("srv_${uids[g.uid]}", it.sitio) }
            if (t - visto > 15_000) termino()
        }
        if (Perfil.actual == Perfil.JUGAR && !puesto) poner(true) else if (Perfil.actual != Perfil.JUGAR && jugando == null && puesto) poner(false)
        cede()
    }
    /** Si un aparato del repetidor va primero, este teléfono también le deja lugar. */
    private var cedio = false
    private fun cede() { if (puesto) { cedio = false; return }; val si = Prioridad.cediendo; if (si != cedio) { cedio = si; Motor.juego(IntArray(0), if (si) Prioridad.tope() else 0) } }
    private fun termino() { val min = (SystemClock.elapsedRealtime() - desde) / 60_000; Diario.anotar(Diario.JUEGO, if (min > 0) "Terminaste de jugar, fueron $min min." else "Terminaste de jugar."); jugando = null; seguidos = 0; if (Perfil.actual != Perfil.JUGAR) poner(false); DriverService.actual?.refrescarAviso(); Motor.avisar() }
    /** El último servidor con el que habló ese juego. */
    fun servidor(paquete: String) = Mem.s("srv_$paquete")
    fun nombre(c: Context) = jugando?.let { k -> uids.entries.firstOrNull { it.value == k }?.let { Apps.de(c, it.key).nombre } }
}

/**
 * La fila que hace subir el ping se forma en el router cuando algo ocupa todo el internet. Esto mide el ping
 * mientras hay descargas y mueve un tope para quedarse justo debajo del punto donde empieza a formarse.
 */
object Fila {
    const val NUNCA = 0; const val JUGANDO = 1; const val SIEMPRE = 2
    var modo get() = Mem.n("fila", JUGANDO); set(v) { Mem.pon("fila", v); revisar() }
    @Volatile private var viva: Any? = null
    @Volatile var baja = 0; private set
    @Volatile var sube = 0; private set
    val activa get() = viva != null
    fun revisar() {
        // Midiendo el tope o sumando estorba: solo conoce al adaptador y lo frenaría por la fila que hace el otro lado
        val si = Motor.estado.fase == Fase.EN_LINEA && Perfil.actual != Perfil.DESCARGAR && !Afinador.corriendo && !Tope.corriendo && Suma.camino != Suma.LOS_DOS && (modo == SIEMPRE || (modo == JUGANDO && (Juego.jugando != null || Perfil.actual == Perfil.JUGAR)))
        if (si && viva == null) { val yo = Any(); viva = yo; thread(name = "fila") { correr(yo) } } else if (!si && viva != null) parar()
    }
    fun parar() { viva = null; baja = 0; sube = 0; Motor.fila(0, 0) }
    private fun correr(yo: Any) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        var b = Capacidad.baja * .92f; var s = Capacidad.sube * .92f; val quieto = ArrayDeque<Float>(); var eco: Eco? = null; var malos = 0
        try {
            while (viva === yo) {
                val e = Motor.estado; val db = e.bajadaPs * .008f; val ds = e.subidaPs * .008f; val carga = maxOf(db / b, ds / s); if (viva !== yo) break
                if (eco == null) eco = runCatching { Eco("1.1.1.1") }.getOrNull()
                val ms = runCatching { eco?.medir(900) }.getOrNull(); if (ms == null && ++malos > 3) { eco?.close(); eco = null; malos = 0 } else if (ms != null) malos = 0
                if (ms != null && carga < .35f) { quieto.addLast(ms); if (quieto.size > 40) quieto.removeFirst() }
                val base = if (quieto.isEmpty()) null else quieto.sorted()[quieto.size / 4]
                if (base != null && carga > .35f) {
                    val sobra = (ms ?: (base + 200f)) - base; val porSubida = ds / s > db / b
                    if (sobra > 30) { if (porSubida) s = maxOf(minOf(s, ds * 1.05f) * .88f, 500f) else b = maxOf(minOf(b, db * 1.05f) * .88f, 1500f) }
                    else if (sobra < 12 && carga > .85f) { if (porSubida) s *= 1.05f else b *= 1.05f }
                } else if (base == null && carga > .35f && ms != null) quieto.addLast(ms)
                if (viva !== yo) break
                baja = b.toInt(); sube = s.toInt(); Motor.fila(baja, sube); Thread.sleep(if (carga > .2f) 350 else 900)
            }
        } catch (_: InterruptedException) {} finally { eco?.close(); if (viva == null) Motor.fila(0, 0) }
    }
}

// ------------------------------------------------------------------ Lo que da el chip
/**
 * Hay datos que unos adaptadores dan y otros no. Lo que nunca ha dado el conectado no se enseña, y regresa solo en
 * cuanto llega uno que sí lo da.
 */
object Sabe {
    val temperatura get() = Mem.b("sabeTemperatura", false); val ocupado get() = Mem.b("sabeOcupado", false)
    private fun pon(k: String, si: Boolean) { if (Mem.b(k, false) != si) { Mem.pon(k, si); Motor.anotar("$k: ${if (si) "sí" else "no"}") } }
    fun revisar(i: Map<String, String>) {
        if ("temperatura" in i) pon("sabeTemperatura", true) else if ("sin_temperatura" in i) pon("sabeTemperatura", false)
        if ("tx_confirmados" in i) pon("sabeOcupado", (i["ocupado"]?.toIntOrNull() ?: -1) >= 0 || ocupado) else if ("tx_mbps" in i) pon("sabeOcupado", false)
    }
}

// ------------------------------------------------------------------ Calor
/** Baja la potencia antes de que el chip se trabe por caliente, y la regresa cuando se enfría. */
object Calor {
    var cuidar get() = Mem.b("calor", true); set(v) { Mem.pon("calor", v); if (!v) poner(0) }
    var grados = 0; private set
    var db = 0; private set
    private fun poner(n: Int) { if (n != db) { db = n; Motor.enfriar(n) } }
    fun revisar() {
        val i = Motor.informacion(); Sabe.revisar(i); grados = i["temperatura"]?.toIntOrNull() ?: 0; if (!cuidar || grados == 0) return
        val antes = db; val n = when { grados >= 90 -> 6; grados >= 80 -> maxOf(3, if (grados >= 86) db else 0); grados < 72 -> 0; else -> db }
        if (n == antes) return
        poner(n); Diario.anotar(Diario.CALOR, if (n > antes) "El adaptador llegó a $grados °C: le bajé la potencia para que no se trabe." else if (n == 0) "Ya se enfrió ($grados °C): potencia normal otra vez." else "Va bajando ($grados °C)."); Avisos.calor(grados)
    }
    fun olvidar() { db = 0; grados = 0 }
}

// ------------------------------------------------------------------ Se arregla sola
/** Cuando algo falla averigua en qué tramo, y corrige lo que se puede desde aquí. */
object Medico {
    var activo get() = Mem.b("medico", true); set(v) = Mem.pon("medico", v)
    /** DNS prestado mientras el de siempre no contesta. */
    @Volatile var dnsPrestado: String? = null; private set
    /** El router da IPv6 pero no lleva a ningún lado. */
    @Volatile var sin6 = false; private set
    private var fallas = 0; private var reentro = -3_600_000L; private var sinSalida = false; @Volatile private var ocupado = false; private var lentos = 0; private var ultimoDns = 0L
    /** Se recuerda por un día en qué redes el IPv6 no sale, para no perder unos segundos cada vez que se conecta. */
    private fun marca6() = "${LocalDate.now()} ${Motor.estado.red}"
    fun nueva() { sin6 = marca6() in Mem.lista("sin6"); dnsPrestado = null; fallas = 0; sinSalida = false; lentos = 0 }

    /** Después de cada revisión del internet. */
    fun internet(ok: Boolean) {
        if (ok) { if (sinSalida) { sinSalida = false; Diario.anotar(Diario.AVISO, "Regresó el internet.") }; fallas = 0; revisarDns(); return }
        if (++fallas < 2 || !activo || ocupado || Afinador.corriendo) return
        ocupado = true; val ip = Motor.estado.ip ?: return.also { ocupado = false }
        thread(name = "medico") {
            try {
                val router = Medir.ping(Ip.texto(ip.puerta), 4, 500).perdidos < 100
                if (!router) {
                    if ((!Caja.candado || fallas > 5) && SystemClock.elapsedRealtime() - reentro > 300_000) { reentro = SystemClock.elapsedRealtime(); Diario.anotar(Diario.ARREGLO, "El router dejó de contestar: volví a entrar a la red."); Motor.reentrar() }
                    return@thread
                }
                val fuera = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9").any { Sondas.tcp(it, 443, 2000) != null }
                if (!fuera) { if (!sinSalida) { sinSalida = true; Diario.anotar(Diario.AVISO, "Tu módem está conectado, pero se quedó sin internet. Eso es del proveedor: aquí no hay nada que arreglar.") }; return@thread }
                val mio = servidorDns(ip); if (mio != null && Sondas.dns(mio, 3).second == 0) prestar(mio, "no contesta")
            } finally { ocupado = false }
        }
    }
    private fun servidorDns(ip: Ip) = dnsPrestado ?: Ajustes.dnsElegidos().firstOrNull() ?: ip.dns1.takeIf { it != 0 }?.let { Ip.texto(it) }
    private fun prestar(malo: String, por: String) {
        val r = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9").filter { it != malo }.mapNotNull { s -> Sondas.dns(s, 4).takeIf { it.second > 0 }?.let { s to it.first!! } }.minByOrNull { it.second } ?: return
        dnsPrestado = r.first; Diario.anotar(Diario.ARREGLO, "Tu DNS ($malo) $por: puse ${r.first} mientras sigas conectado."); Motor.enPrincipal { DriverService.actual?.rehacerTunel() }
    }
    /** Cada cuarto de hora: tres veces seguidas muy lento, y otro va mucho mejor. */
    private fun revisarDns() {
        val t = SystemClock.elapsedRealtime(); val ip = Motor.estado.ip ?: return
        val cada = if (lentos > 0) 120_000 else 900_000
        if (!activo || ocupado || dnsPrestado != null || t - ultimoDns < cada || Juego.jugando != null || Perfil.ligero) return
        ultimoDns = t; ocupado = true
        thread(name = "medico") { try {
            val mio = servidorDns(ip) ?: return@thread; val m = Sondas.dns(mio, 4).first; if (m == null || m < 250) { lentos = 0; return@thread }
            if (++lentos >= 3) { lentos = 0; val otro = Sondas.dns(if (mio == "1.1.1.1") "8.8.8.8" else "1.1.1.1", 4).first; if (otro != null && otro < m / 2) prestar(mio, "tardaba ${m.toInt()} ms") }
        } finally { ocupado = false } }
    }
    /** IPv6 solo se deja si de verdad sale a internet: si no, las páginas tardarían en abrir. */
    fun revisar6() { thread(name = "ipv6") {
        Thread.sleep(1200); if (Motor.estado.ip6 == null || sin6) return@thread
        val ok = (1..2).any { listOf("2606:4700:4700::1111", "2001:4860:4860::8888").any { h -> Sondas.tcp(h, 443, 2500) != null } }
        if (ok) { Motor.anotar("IPv6 sale a internet"); return@thread }
        if (Motor.estado.fase == Fase.EN_LINEA && Motor.estado.ip6 != null) { sin6 = true; Mem.pon("sin6", Mem.lista("sin6").filter { it.startsWith("${LocalDate.now()} ") }.toSet() + marca6()); Diario.anotar(Diario.ARREGLO, "Tu router reparte IPv6 pero no sale a internet: sigo solo con IPv4."); Motor.enPrincipal { DriverService.actual?.rehacerTunel() } }
    } }
}

// ------------------------------------------------------------------ 20 y 40 MHz
/** Por qué un router va en 20 MHz aunque sepa ir en 40, y qué hacer. Sigue las reglas de convivencia de 802.11 en 2.4 GHz. */
object Ancho {
    class Lugar(val canal: Int, val arriba: Boolean, val estorban: List<Red>)
    /** Los vecinos que, según la norma, obligan a quedarse en 20 MHz si se usa [canal] con el extra arriba o abajo. */
    fun estorban(canal: Int, arriba: Boolean, vecinos: List<Red>): List<Red> {
        val otro = canal + if (arriba) 4 else -4; val centro = (canal + otro) / 2f
        return vecinos.filter { r -> r.frecuencia < 3000 && r.senal > -88 && r.canal in 1..13 && when {
            r.ancho == 40 -> { val o = r.canal + if (r.lado == 3) -4 else 4; kotlin.math.abs((r.canal + o) / 2f - centro) < 9 && !(r.canal == canal && o == otro) }
            else -> kotlin.math.abs(r.canal - centro) <= 5 && r.canal != canal
        } }
    }
    /** Dónde podría caber, de mejor a peor. */
    fun lugares(vecinos: List<Red>): List<Lugar> = (1..11).flatMap { c -> listOfNotNull(if (c <= 7) Lugar(c, true, estorban(c, true, vecinos)) else null, if (c >= 5) Lugar(c, false, estorban(c, false, vecinos)) else null) }
        .sortedWith(compareBy<Lugar> { it.estorban.size }.thenBy { l -> l.estorban.sumOf { it.senal + 100 } }.thenBy { if (it.canal in listOf(1, 6, 11)) 0 else 1 })

    var ultimo = -3_600_000L; private set
    private var reentro = -3_600_000L
    /** Cada tantos minutos, con la red tranquila: si el router ya ofrece 40 y seguimos en 20, se vuelve a entrar. */
    fun revisar() {
        val t = SystemClock.elapsedRealtime(); val e = Motor.estado
        val cada = if (Perfil.ligero) 900_000 else 240_000
        if (Ajustes.solo20 || Caja.candado || t - ultimo < cada || Silencio.hay || Afinador.corriendo || e.bajadaPs + e.subidaPs > 250_000) return
        val i = Motor.informacion(); if (e.frecuencia > 3000 || i["puede40"] != "1" || (i["en40"]?.toIntOrNull() ?: 0) > 0) return
        ultimo = t; Motor.mirarRouter()
        thread(name = "ancho") { Thread.sleep(2500); if (Motor.informacion()["ancho_router"] != "40" || e.ancho != 20 || t - reentro <= 1_800_000) return@thread; val ip = e.ip ?: return@thread
            Medir.ping(Ip.texto(ip.puerta), 50, 120, peso = 1200)        // sin tráfico no hay con qué saber en qué ancho llega
            if (Motor.informacion()["en40"] == "0" && Motor.estado.fase == Fase.EN_LINEA) {
            reentro = t; Diario.anotar(Diario.ARREGLO, "Tu router ya ofrece 40 MHz: volví a entrar para aprovecharlos."); Motor.reentrar()
        } }
    }
}

// ------------------------------------------------------------------ Horas malas
/** Cómo va el internet a cada hora de cada día de la semana. */
object Horas {
    class Celda(var n: Int = 0, var ping: Float = 0f, var perdida: Float = 0f, var baja: Float = 0f, var nBaja: Int = 0)
    /** Una descarga corta por hora, para saber la velocidad y no solo el ping. Gasta unos 150 MB al día. */
    var medirVelocidad get() = Mem.b("horasVelocidad", false); set(v) = Mem.pon("horasVelocidad", v)
    private var tabla: Array<Celda>? = null; private var ultimo = -600_000L; private var ultimaBaja = -3_600_000L; @Volatile private var midiendo = false
    @Synchronized fun celdas(): Array<Celda> = tabla ?: Array(168) { Celda() }.also { t ->
        runCatching { val a = JSONArray(Mem.s("horas") ?: "[]"); for (i in 0 until minOf(a.length(), 168)) a.getJSONArray(i).let { t[i] = Celda(it.getInt(0), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(), it.getDouble(3).toFloat(), it.getInt(4)) } }; tabla = t
    }
    @Synchronized private fun guardar() = Mem.pon("horas", JSONArray().apply { celdas().forEach { put(JSONArray().put(it.n).put(it.ping.toDouble()).put(it.perdida.toDouble()).put(it.baja.toDouble()).put(it.nBaja)) } }.toString())
    fun borrar() { tabla = Array(168) { Celda() }; guardar(); Mem.pon("horasDias", emptySet<String>()) }
    val dias get() = Mem.lista("horasDias").size
    fun ahora() = LocalDateTime.now().let { (it.dayOfWeek.value - 1) * 24 + it.hour }

    fun revisar() {
        val t = SystemClock.elapsedRealtime(); val e = Motor.estado
        val cada = if (Perfil.ligero) 900_000 else 300_000
        if (midiendo || t - ultimo < cada || Afinador.corriendo || e.bajadaPs + e.subidaPs > 400_000) return       // con algo descargando el ping no dice nada
        ultimo = t; midiendo = true
        thread(name = "horas") { try {
            val r = Medir.ping("1.1.1.1", 12, 250); if (r.mediana == null) return@thread; Avisos.ping(r.mediana)
            var mb: Float? = null; if (medirVelocidad && Juego.jugando == null && t - ultimaBaja > 3_500_000) { ultimaBaja = t; mb = Medir.bajadaCorta(6_000_000) }
            fun mezcla(a: Float, b: Float, n: Int) = a + (b - a) / minOf(n + 1, 40)
            synchronized(this) { val c = celdas()[ahora()]; c.ping = mezcla(c.ping, r.mediana, c.n); c.perdida = mezcla(c.perdida, r.perdidos, c.n); c.n++; if (mb != null) { c.baja = mezcla(c.baja, mb, c.nBaja); c.nBaja++ } }
            guardar(); Mem.pon("horasDias", (Mem.lista("horasDias") + LocalDate.now().toString()).sorted().takeLast(60).toSet())
        } finally { midiendo = false } }
    }
    /** Lo que se nota, en frases. Vacío si todavía no alcanza para afirmar algo. */
    fun hallazgos(): List<String> {
        if (dias < 3) return emptyList()
        val c = celdas(); val porHora = (0..23).map { h -> val x = (0..6).map { c[it * 24 + h] }.filter { it.n > 0 }; if (x.sumOf { it.n } < 4) null else Triple(x.sumOf { (it.ping * it.n).toDouble() } / x.sumOf { it.n }, x.sumOf { (it.perdida * it.n).toDouble() } / x.sumOf { it.n }, x.filter { it.nBaja > 0 }.let { y -> if (y.isEmpty()) null else y.map { it.baja }.average() }) }
        val v = ArrayList<String>(); fun medio(x: List<Double>) = x.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
        fun h(x: Int) = "${if (x % 12 == 0) 12 else x % 12} ${if (x % 24 < 12) "am" else "pm"}"
        fun tramo(malas: List<Int>): String { val s = malas.sorted(); val a = s.first(); val b = s.last(); return if (b - a + 1 == s.size) "de ${h(a)} a ${h(b + 1)}" else "a las " + s.joinToString(", ") { h(it) } }
        val pm = medio(porHora.mapNotNull { it?.first }); val lentas = porHora.indices.filter { i -> porHora[i]?.let { it.first > pm * 1.6 && it.first > pm + 15 } == true }
        if (lentas.isNotEmpty()) v += "El ping sube ${tramo(lentas)}: ${lentas.maxOf { porHora[it]!!.first }.toInt()} ms contra ${pm.toInt()} ms normal."
        val sueltas = porHora.indices.filter { i -> porHora[i]?.let { it.second > 3 } == true }; if (sueltas.isNotEmpty()) v += "Se pierden paquetes ${tramo(sueltas)}."
        val bm = medio(porHora.mapNotNull { it?.third }); val bajas = porHora.indices.filter { i -> porHora[i]?.third?.let { it < bm * .65 } == true }; if (bajas.isNotEmpty()) v += "La velocidad baja ${tramo(bajas)}: ${bajas.minOf { porHora[it]!!.third!! }.toInt()} Mbps contra ${bm.toInt()} normal."
        if (v.isEmpty()) v += "Tu internet va parejo a todas horas."
        return v
    }
}

// ------------------------------------------------------------------ Horarios
class Regla(val paquete: String, val desde: Int, val hasta: Int, val dias: Int, val modo: Int) {
    /** [desde] y [hasta] en minutos del día; si termina antes de empezar, cruza la medianoche. Bit 0: lunes. */
    fun ahora(t: LocalDateTime = LocalDateTime.now()): Boolean {
        val m = t.hour * 60 + t.minute; val hoy = t.dayOfWeek.value - 1; val ayer = (hoy + 6) % 7
        return if (desde < hasta) m in desde until hasta && dias shr hoy and 1 == 1 else (m >= desde && dias shr hoy and 1 == 1) || (m < hasta && dias shr ayer and 1 == 1)
    }
}
object Horarios {
    var reglas: List<Regla>
        get() = runCatching { JSONArray(Mem.s("horarios") ?: "[]").let { a -> (0 until a.length()).map { val o = a.getJSONObject(it); Regla(o.getString("p"), o.getInt("d"), o.getInt("h"), o.getInt("s"), o.getInt("m")) } } }.getOrDefault(emptyList())
        set(v) { Mem.pon("horarios", JSONArray().apply { v.forEach { put(JSONObject().put("p", it.paquete).put("d", it.desde).put("h", it.hasta).put("s", it.dias).put("m", it.modo)) } }.toString()); puestas = null; revisar() }
    private var puestas: Map<String, Int>? = null
    fun activas(): Map<String, Int> = reglas.filter { it.ahora() }.groupBy { it.paquete }.mapValues { x -> x.value.maxOf { it.modo } }
    fun revisar() { val a = activas(); if (a != puestas) { puestas = a; Filtro.aplicar(); DriverService.actual ?: Filtro.revisarServicio() } }
}

// ------------------------------------------------------------------ Equipos vigilados
/** Avisa cuando se va o regresa un equipo que la persona escogió. */
object Vigilados {
    private val faltas = HashMap<String, Int>(); private val fuera = HashSet<String>(); private var ultimo = -600_000L; @Volatile private var viendo = false
    var macs: Set<String> get() = Mem.lista("vigilados"); set(v) { Mem.pon("vigilados", v); faltas.keys.retainAll(v); fuera.retainAll(v) }
    fun esta(mac: String) = mac !in fuera
    fun revisar(avisar: (String, String) -> Unit) {
        val t = SystemClock.elapsedRealtime(); val v = macs; if (v.isEmpty() || viendo || t - ultimo < 90_000 || Afinador.corriendo) return
        ultimo = t; viendo = true
        Motor.trabajo.execute { val hay = Motor.equipos().lineSequence().filter { '|' in it }.map { it.substringAfter('|') }.toSet()
            Motor.enPrincipal { viendo = false; if (hay.isNotEmpty()) v.forEach { m ->
                val n = Conocidos.etiqueta(m) ?: Mem.s("nom_$m") ?: m
                if (m in hay) { faltas[m] = 0; if (fuera.remove(m)) { avisar("$n ya regresó", "Otra vez está en tu red"); Diario.anotar(Diario.AVISO, "$n regresó a la red.") } }
                else { val k = (faltas[m] ?: 0) + 1; faltas[m] = k; if (k == 3 && fuera.add(m)) { avisar("$n se desconectó", "Ya no contesta en tu red"); Diario.anotar(Diario.AVISO, "$n dejó de contestar en la red.") } }
            } }
        }
    }
}
