package com.lalocf.wifidriver.motor

import android.content.Context
import android.os.BatteryManager
import com.lalocf.wifidriver.red.Descarga
import com.lalocf.wifidriver.red.Descargas
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

/** Si pasa esto, haz esto. Las revisa el servicio mientras el adaptador está conectado. */
class Orden(val id: Long, val si: Int, val n: Int, val texto: String, val haz: Int, val m: Int, val app: String, val prendida: Boolean)
object Ordenes {
    const val QUEDAN = 0; const val RED = 1; const val HORA = 2; const val BATERIA = 3; const val CARGANDO = 4; const val VUELA = 5; const val SIN_NET = 6; const val GASTO = 7
    const val PERFIL = 0; const val AVISAR = 1; const val PAUSAR = 2; const val SEGUIR = 3; const val BLOQUEAR = 4; const val NORMAL = 5
    val sis = listOf("Quedan menos de… GB", "Me conecto a una red", "Es cierta hora", "La batería baja de…", "Pongo a cargar", "El internet va volando", "Se va el internet", "Hoy ya gasté… GB")
    val haces = listOf("Cambiar de perfil", "Avisarme", "Pausar las descargas", "Seguir las descargas", "Dejar una app sin internet", "Regresar una app a normal")

    var lista: List<Orden>
        get() = runCatching { JSONArray(Mem.s("ordenes") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Orden(o.getLong("i"), o.getInt("s"), o.getInt("n"), o.optString("t"), o.getInt("h"), o.getInt("m"), o.optString("a"), o.optBoolean("p", true)) } } } }.getOrDefault(emptyList())
        set(v) { Mem.pon("ordenes", JSONArray().apply { v.forEach { put(JSONObject().put("i", it.id).put("s", it.si).put("n", it.n).put("t", it.texto).put("h", it.haz).put("m", it.m).put("a", it.app).put("p", it.prendida)) } }.toString()); antes.keys.retainAll(v.map { it.id }.toSet()) }

    fun frase(c: Context, o: Orden): Pair<String, String> {
        val a = when (o.si) { QUEDAN -> "Si quedan menos de ${o.n} GB"; RED -> "Si me conecto a ${o.texto}"; HORA -> "A las ${reloj(o.n)}"; BATERIA -> "Si la batería baja de ${o.n} %"; CARGANDO -> "Si pongo a cargar"; VUELA -> "Si el internet va volando"; SIN_NET -> "Si se va el internet"; else -> "Si hoy ya gasté ${o.n} GB" }
        val app by lazy { runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(o.app, 0)).toString() }.getOrDefault(o.app) }
        return a to when (o.haz) { PERFIL -> "poner el perfil ${Perfil.nombres.getOrElse(o.m) { "Normal" }}"; AVISAR -> "avisarme"; PAUSAR -> "pausar las descargas"; SEGUIR -> "seguir las descargas"; BLOQUEAR -> "dejar $app sin internet"; else -> "regresar $app a normal" }
    }
    private fun reloj(m: Int) = "${if (m / 60 % 12 == 0) 12 else m / 60 % 12}:%02d ${if (m / 60 < 12) "am" else "pm"}".format(m % 60)

    private val antes = HashMap<Long, Boolean>()
    /** Al desconectarse se olvida, para que «si me conecto a…» vuelva a contar. */
    fun olvidar() = antes.clear()
    private fun cumple(c: Context, o: Orden): Boolean? = when (o.si) {
        QUEDAN -> if (Paquete.puesto) Paquete.quedan() < o.n * 1024f else null; RED -> Motor.estado.red == o.texto; HORA -> LocalTime.now().let { it.hour * 60 + it.minute } == o.n
        BATERIA -> c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 1..100 }?.let { it < o.n }; CARGANDO -> c.getSystemService(BatteryManager::class.java).isCharging
        VUELA -> Caja.volando; SIN_NET -> Cortes.caido; GASTO -> Consumo.dia(LocalDate.now().toEpochDay()).let { it.first + it.second > o.n * 1_073_741_824L }; else -> null
    }
    /** Cada 20 segundos, en el hilo principal. Actúa solo cuando empieza a cumplirse. */
    fun revisar(c: Context, avisar: (String, String) -> Unit) {
        for (o in lista) { if (!o.prendida) continue; val x = cumple(c, o) ?: continue; val a = antes.put(o.id, x); if (!x || a == true) continue
            val hoy = LocalDate.now().toEpochDay().toInt(); if (o.haz == AVISAR && o.si in listOf(QUEDAN, GASTO)) { if (Mem.n("ordenDia_${o.id}", 0) == hoy) continue; Mem.pon("ordenDia_${o.id}", hoy) }
            val (si, haz) = frase(c, o); Motor.anotar("regla: $si, $haz")
            val hizo = when (o.haz) {
                PERFIL -> if (Perfil.actual != o.m) { Perfil.actual = o.m; true } else false; AVISAR -> true
                PAUSAR -> Descargas.lista.filter { it.estado == Descarga.Estado.BAJANDO || it.estado == Descarga.Estado.ESPERA }.onEach { Descargas.pausar(it) }.isNotEmpty(); SEGUIR -> Descargas.lista.filter { it.estado == Descarga.Estado.PAUSA }.onEach { Descargas.seguir(it) }.isNotEmpty()
                BLOQUEAR -> { Filtro.ponerModo(o.app, Filtro.BLOQUEO); true }; else -> { Filtro.ponerModo(o.app, Filtro.NORMAL); true }
            }
            if (hizo) { avisar(si.removePrefix("Si ").replaceFirstChar(Char::uppercase), if (o.haz == AVISAR) "Lo pediste en Reglas" else "Tu regla: $haz"); if (o.haz != AVISAR) Diario.anotar(Diario.ARREGLO, "$si: $haz. Tú pusiste esa regla.") }
        }
    }
}

/** Cuánto gasta cada app al día, para notar a la que se dispara. */
object Tragona {
    var activa get() = Mem.b("tragona", true); set(v) = Mem.pon("tragona", v)
    private val visto = HashMap<Int, Long>(); private var dia = 0L; private var hoy = HashMap<String, Long>()
    private fun leer(d: Long): HashMap<String, Long> = HashMap<String, Long>().also { m -> runCatching { JSONObject(Mem.s("gastoApp_$d") ?: "{}").let { o -> o.keys().forEach { k -> m[k] = o.getLong(k) } } } }
    fun de(d: Long): Map<String, Long> = if (d == dia) hoy.toMap() else leer(d)
    /** El adaptador empieza su cuenta de cero cada vez que arranca. */
    fun reinicio() = visto.clear()
    /** Lo normal de una app en un día: la mitad de los días gasta menos. Null con menos de tres días. */
    fun normal(app: String, d: Long): Long? = (1..10).mapNotNull { de(d - it).takeIf { m -> m.isNotEmpty() }?.let { m -> m[app] ?: 0 } }.sorted().let { if (it.size < 3) null else it[it.size / 2] }
    /** Cada 20 segundos. */
    fun revisar(c: Context, avisar: (String, String) -> Unit) {
        val d = LocalDate.now().toEpochDay(); if (d != dia) { dia = d; hoy = leer(d); Mem.pon("gastoApp_${d - 12}", null as String?) }
        var cambio = false
        Motor.gastos().forEach { g -> if (g.uid < 10_000) return@forEach; val t = g.bajada + g.subida; val a = visto.put(g.uid, t) ?: 0; val mas = if (t >= a) t - a else t; if (mas > 0) { val k = Apps.de(c, g.uid).paquete ?: return@forEach; hoy[k] = (hoy[k] ?: 0) + mas; cambio = true } }
        if (!cambio) return
        Mem.pon("gastoApp_$d", JSONObject().apply { hoy.entries.sortedByDescending { it.value }.take(60).forEach { put(it.key, it.value) } }.toString()); if (!activa) return
        hoy.forEach { (k, v) -> if (v < 300L shl 20 || k == c.packageName || Mem.n("tragonaDia_$k", 0) == d.toInt()) return@forEach; val n = normal(k, d) ?: return@forEach; if (v < n * 3) return@forEach
            Mem.pon("tragonaDia_$k", d.toInt()); val nombre = runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(k, 0)).toString() }.getOrDefault(k); val s = "Lleva ${com.lalocf.wifidriver.ui.tamano(v)} hoy; un día normal gasta ${com.lalocf.wifidriver.ui.tamano(n)}"
            avisar("$nombre está gastando de más", "$s. Puedes frenarla en Tráfico por app."); Diario.anotar(Diario.AVISO, "$nombre está gastando de más. $s.") }
    }
}

/** Un número por día, para el calendario. Sale de la caja negra, que solo guarda dos semanas, y se queda más de un año. */
object Dias {
    class Dia(val mejor: Float, val usual: Float, val ratos: Int)
    private var tabla: HashMap<Long, Dia>? = null
    /** Fuera del hilo principal. */
    @Synchronized fun juntar(): Map<Long, Dia> {
        val t = tabla ?: HashMap<Long, Dia>().also { m -> runCatching { JSONObject(Mem.s("dias") ?: "{}").let { o -> o.keys().forEach { k -> o.getJSONArray(k).let { a -> m[k.toLong()] = Dia(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getInt(2)) } } } }; tabla = m }
        val z = java.time.ZoneId.systemDefault(); var cambio = false
        Caja.leer().filter { it.tope > .5f }.groupBy { java.time.Instant.ofEpochMilli(it.t).atZone(z).toLocalDate().toEpochDay() }.forEach { (d, v) -> val s = v.map { it.tope }.sorted(); if (s.size >= 3 && (t[d]?.ratos ?: 0) < s.size) { t[d] = Dia(s[(s.size * 19 / 20).coerceAtMost(s.size - 1)], s[s.size / 2], s.size); cambio = true } }
        if (cambio) { val hoy = LocalDate.now().toEpochDay(); t.keys.removeAll { it < hoy - 400 }; Mem.pon("dias", JSONObject().apply { t.forEach { (k, d) -> put("$k", JSONArray().put(d.mejor.toDouble()).put(d.usual.toDouble()).put(d.ratos)) } }.toString()) }
        return HashMap(t)
    }
    fun normal(m: Map<Long, Dia>): Float = m.entries.sortedByDescending { it.key }.take(60).map { it.value.mejor }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
}

/** De madrugada, con el teléfono cargando y nadie usándolo, busca los mejores ajustes del adaptador para cada red de casa. */
object Madrugada {
    var activa get() = Mem.b("madrugada", true); set(v) = Mem.pon("madrugada", v)
    fun revisar(c: Context) {
        val e = Motor.estado; val d = LocalDate.now().toEpochDay().toInt(); val k = "afinado_${e.red}"
        if (!activa || LocalTime.now().hour != 3 || Afinador.corriendo || Punto.corriendo || Caja.candado || Paquete.puesto || Modelo.de(e.red) == com.lalocf.wifidriver.ui.ModeloModem.PORTATIL || d - Mem.n(k, 0) < 21) return
        if (e.fase != Fase.EN_LINEA || e.bajadaPs + e.subidaPs > 50_000 || Descargas.lista.any { it.estado == Descarga.Estado.BAJANDO } || !c.getSystemService(BatteryManager::class.java).isCharging || c.getSystemService(android.os.PowerManager::class.java).isInteractive) return
        Mem.pon(k, d); Diario.anotar(Diario.ARREGLO, "Aproveché la madrugada para buscar los ajustes que más dan en ${e.red}."); Afinador.empezar()
    }
}
