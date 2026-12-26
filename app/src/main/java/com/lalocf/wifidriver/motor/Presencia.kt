package com.lalocf.wifidriver.motor

import android.content.Context
import android.os.SystemClock
import com.lalocf.wifidriver.red.Azul
import com.lalocf.wifidriver.red.Azulado
import com.lalocf.wifidriver.red.Equipo
import com.lalocf.wifidriver.red.Marcas
import com.lalocf.wifidriver.red.Medir
import kotlin.concurrent.thread
import kotlin.math.abs

/** Un aparato visto por donde se pueda: por la red, por su señal de Wi-Fi o por Bluetooth. */
class Presente(val id: String) {
    var equipo: Equipo? = null; var visita: Repetidor.Visita? = null; var azul: Azulado? = null
    /** Lo que se le oye al propio aparato, en dBm. 0: no se alcanza a oír. */
    var wifi = 0; var hace = 0L; var ms: Float? = null
    /** Cómo ha ido cambiando: más de 0, se acerca. */
    var tendencia = 0f; internal val pasado = ArrayDeque<Pair<Long, Float>>()
    val enRed get() = equipo != null || visita != null
    val senal get() = if (wifi < 0) wifi else azul?.senal ?: 0
    /** Lo que el Wi-Fi del teléfono oye de ese aparato, si es un módem. 0: nada. */
    var telefono = 0
    /** Metros con su margen, ya juntando todas las antenas que lo oyen; null si solo se sabe que está en la red. */
    var medida: Medida? = null; internal val sigue = Seguidor(); var calibrado = false; var oyen: List<String> = emptyList()
    /** Lo que midió el otro aparato enlazado, y dónde queda visto desde los dos. */
    var suya: Medida? = null; var punto: Distancia.Punto? = null
    val metros: Float? get() = punto?.r ?: medida?.metros
    val movimiento get() = when { tendencia > .5f -> "Se acerca"; tendencia < -.5f -> "Se aleja"; senal < 0 && pasado.size > 6 -> "Quieto"; else -> "" }
}

/** Lo que la app aprendió de cada aparato poniéndolo a un metro. Lo aprendido también corrige a los que no se han calibrado. */
object Calibra {
    private var general: Map<String, Float>? = null
    fun clave(a: Azulado) = (a.nombre ?: a.mac).lowercase()
    private fun lee(k: String) = Mem.s(k)?.toFloatOrNull()
    /** Qué tanto se apartan de lo de fábrica los que sí se calibraron. */
    private fun corre(t: String, base: Float): Float { val g = general ?: HashMap<String, Float>().also { m -> listOf("calw_", "calt_", "calb_").forEach { p -> val v = Mem.p.all.filter { it.key.startsWith(p) }.values.mapNotNull { (it as? String)?.toFloatOrNull() }; if (v.isNotEmpty()) m[p] = v.average().toFloat() }; general = m }; return g[t]?.let { it - base } ?: 0f }
    private fun pend(k: String, d: Float) = lee(k) ?: d
    fun wifi(mac: String) = lee("calw_$mac").let { Caida(it ?: (Distancia.WIFI.a1 + corre("calw_", Distancia.WIFI.a1)), pend("calPendW", Distancia.WIFI.cada)) to (it != null) }
    fun telefono(mac: String) = lee("calt_$mac").let { Caida(it ?: Distancia.WIFI.a1, pend("calPendW", Distancia.WIFI.cada)) to (it != null) }
    fun azul(a: Azulado) = lee("calb_${clave(a)}").let { Caida(it ?: (a.salida + corre("calb_", -59f) / 2), pend("calPendB", Distancia.AZUL.cada)) to (it != null) }
    fun tiene(p: Presente) = lee("calw_${p.id}") != null || p.azul?.let { lee("calb_${clave(it)}") } != null
    /** [w], [t], [b]: dBm a un metro. [lejos]: metros de la segunda medida, con lo que se oyó ahí. */
    fun guardar(p: Presente, w: Float?, t: Float?, b: Float?, lejos: Float?, w2: Float?, b2: Float?) {
        w?.let { Mem.pon("calw_${p.id}", "$it") }; t?.let { Mem.pon("calt_${p.id}", "$it") }; b?.let { x -> p.azul?.let { a -> Mem.pon("calb_${clave(a)}", "$x") } }
        if (lejos != null) { if (w != null && w2 != null) Mem.pon("calPendW", "${Distancia.calibrar(w, lejos, w2, Distancia.WIFI).cada}"); if (b != null && b2 != null) Mem.pon("calPendB", "${Distancia.calibrar(b, lejos, b2, Distancia.AZUL).cada}") }
        general = null; p.sigue.olvida(); Motor.anotar("radar calibrado: $w $t $b, ${Mem.s("calPendW")} ${Mem.s("calPendB")}")
    }
    fun olvidar(p: Presente) { Mem.pon("calw_${p.id}", null as String?); Mem.pon("calt_${p.id}", null as String?); p.azul?.let { Mem.pon("calb_${clave(it)}", null as String?) }; general = null; p.sigue.olvida() }
}

/** Lo que oye el Wi-Fi del propio teléfono: la otra antena. Solo la señal de los módems, que se anuncian solos. */
object Aereo {
    private var pedido = 0L; private var visto = 0L; private var ultimo = 0; private var de = ""
    /** dBm con que el teléfono oye a esa red, o 0. Pide permiso de ubicación en otro lado: aquí, si no lo hay, no se usa. */
    @Suppress("DEPRECATION") fun oye(c: Context, red: String): Int {
        val t = SystemClock.elapsedRealtime(); if (red == de && t - visto < 900) return ultimo; visto = t; de = red; ultimo = 0; if (red.isEmpty()) return 0
        if (c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return 0
        val m = c.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java) ?: return 0
        ultimo = runCatching { val i = m.connectionInfo; if (i != null && i.ssid?.trim('"') == red && i.rssi in -110..-1) i.rssi else { if (t - pedido > 31_000) { pedido = t; m.startScan() }; m.scanResults.filter { it.SSID == red && t - it.timestamp / 1000 < 12_000 }.maxOfOrNull { it.level } ?: 0 } }.getOrDefault(0); return ultimo
    }
}

/** El radar visto también desde el otro aparato enlazado: oye a los mismos desde otro lugar. */
object Dos {
    var activo get() = Mem.b("radarDos", true); set(v) = Mem.pon("radarDos", v)
    /** Metros entre los dos. 0: el que se calcule por su señal. */
    var base get() = Mem.n("radarBase", 0); set(v) = Mem.pon("radarBase", v)
    /** De qué lado de la línea entre los dos queda la casa: 1 derecha, -1 izquierda, 0 no se sabe. */
    var lado get() = Mem.n("radarLado", 0); set(v) = Mem.pon("radarLado", v)
    /** Hacia dónde está el otro, en radianes del giroscopio. Se apunta cada vez, porque el cero cambia. */
    @Volatile var rumbo: Float? = null
    @Volatile var suyas: Map<String, Medida> = emptyMap(); private set
    @Volatile var aviso = ""; private set; @Volatile private var ocupado = false; private var cuando = 0L
    val sirve get() = activo && com.lalocf.wifidriver.red.Pareja.enlazada
    val fresco get() = SystemClock.elapsedRealtime() - cuando < 9000 && suyas.isNotEmpty()
    fun preguntar() {
        if (!sirve || ocupado) return; ocupado = true; thread(name = "radar de los dos") {
            val r = runCatching { com.lalocf.wifidriver.red.Pareja.habla(org.json.JSONObject().put("q", "radar"), 3000) }.getOrNull(); ocupado = false
            if (r == null) { aviso = "no contesta" } else if (r.optBoolean("apagado")) { aviso = "tiene el Bluetooth del radar apagado" } else { val m = HashMap<String, Medida>(); r.optJSONArray("v")?.let { a -> for (i in 0 until minOf(a.length(), 80)) { val x = a.getJSONObject(i); val d = x.getDouble("d").toFloat(); val u = x.getDouble("u").toFloat(); if (d in .1f..90f && u in .02f..1f) m[x.getString("m").lowercase()] = Medida(d, u) } }; suyas = m; cuando = SystemClock.elapsedRealtime(); aviso = "" }
        }
    }
    /** Lo que contesta este aparato cuando el otro lo pregunta. */
    fun contesta(c: Context): org.json.JSONObject {
        val hay = Azul.prestar(c); val a = org.json.JSONArray(); Azul.cerca().take(60).forEach { x -> val (r, k) = Calibra.azul(x); val m = Medida(r.metros(x.senal.toFloat()), Distancia.duda(r, k, x.hace)); a.put(org.json.JSONObject().put("m", x.mac).put("d", m.metros.toDouble()).put("u", m.duda.toDouble())) }
        Oido.leer().filter { it.senal < 0 && it.hace < 20_000 }.take(40).forEach { x -> val (r, k) = Calibra.wifi(x.mac.lowercase()); a.put(org.json.JSONObject().put("m", x.mac.lowercase()).put("d", r.metros(x.senal.toFloat()).toDouble()).put("u", Distancia.duda(r, k, x.hace).toDouble())) }
        return org.json.JSONObject().put("v", a).put("apagado", !hay && a.length() == 0)
    }
    /** Le pone a cada quien lo que midió el otro y, si se sabe qué tan lejos está, dónde queda. */
    fun juntar(v: List<Presente>, separados: Float?) { val s = if (fresco) suyas else emptyMap(); v.forEach { p -> p.suya = s[p.id] ?: p.azul?.let { s[it.mac.lowercase()] }; val a = p.medida; val b = p.suya; p.punto = if (a != null && b != null && separados != null && separados > .8f) Distancia.dos(separados, a, b) else null } }
    /** El lugar en radianes del giroscopio; null si no se sabe de qué lado de la línea está. [antes]: lo que se midió girando. */
    fun hacia(p: Presente, antes: Float?): Float? { val r = rumbo ?: return null; val q = p.punto ?: return null; if (q.duda > .75f) return null
        val s = if (lado != 0) lado.toFloat() else if (antes != null) { val g = Ubica.giro(antes - r); if (g >= 0) 1f else -1f } else if (q.g < .4f || q.g > 2.75f) 1f else return null
        return Ubica.giro(r + s * q.g) }
}

/** Junta lo de la red con lo que se oye en el aire. El mismo aparato por Wi-Fi y por Bluetooth se une si se llama igual o si la persona lo dice. */
object Presencia {
    private val v = LinkedHashMap<String, Presente>()
    private fun limpio(s: String?) = s?.lowercase()?.filter { it.isLetterOrDigit() }?.takeIf { it.length > 3 }
    /** mac de la red → nombre Bluetooth con el que la persona lo unió. La dirección no sirve: cambia cada rato. */
    fun unido(mac: String) = Mem.s("une_$mac")
    fun unir(mac: String, nombre: String?) = Mem.pon("une_$mac", nombre)
    fun nombre(p: Presente): String { val m = p.equipo?.mac ?: p.visita?.mac; return m?.let { Conocidos.etiqueta(it) } ?: p.visita?.nombre?.ifEmpty { null } ?: p.equipo?.nombre ?: p.azul?.nombre ?: if (p.equipo?.ip != null && p.equipo?.ip == Motor.estado.ip?.let { Ip.texto(it.puerta) }) "Router" else p.equipo?.tipo ?: p.equipo?.marca?.substringBefore(' ') ?: p.azul?.let { a -> a.tipo ?: a.marca } ?: "Aparato" }

    /** Con la lista de equipos de la última búsqueda. Se llama seguido, en el hilo principal. */
    fun juntar(c: Context, equipos: List<Equipo>): List<Presente> {
        val t = SystemClock.elapsedRealtime(); val ecos = Oido.leer().associateBy { it.mac.lowercase() }; val azules = Azul.cerca().toMutableList(); val vivos = HashSet<String>()
        fun pon(id: String) = v.getOrPut(id) { Presente(id) }.also { vivos += id }
        val on = Motor.estado.fase == Fase.EN_LINEA; val modem = if (on) Motor.estado.ip?.let { Ip.texto(it.puerta) } else null; val tel = if (on) Aereo.oye(c, Motor.estado.red) else 0
        Repetidor.visitas.filter { it.dentro }.forEach { x -> pon(x.mac).visita = x }
        equipos.forEach { e -> pon(e.mac.lowercase()).apply { equipo = e; ms = e.ms } }
        // Alguien que habla con el router y no contestó a la búsqueda: así se nota a un colado que se esconde
        ecos.values.filter { it.veces > 3 && it.hace < 60_000 }.forEach { x -> val k = x.mac.lowercase(); if (k !in vivos) pon(k).apply { if (equipo == null) equipo = Equipo("", k).apply { if (!privada) marca = Marcas.de(c, k) } } }
        vivos.toList().forEach { k -> val p = v[k]!!; val x = ecos[k]; p.wifi = if (x != null && x.hace < 45_000) x.senal else 0; p.hace = x?.hace ?: 0
            if (p.equipo?.ip?.isNotEmpty() == true && p.equipo?.ip == modem) { p.wifi = Motor.estado.senal; p.hace = 0; p.telefono = tel }
            val quiere = limpio(unido(k)) ?: limpio(p.visita?.nombre) ?: limpio(p.equipo?.nombre) ?: limpio(Conocidos.etiqueta(k)); val a = quiere?.let { q -> azules.firstOrNull { z -> limpio(z.nombre)?.let { n -> n == q || (n.length > 5 && q.length > 5 && (n in q || q in n)) } == true } }; p.azul = a; if (a != null) azules -= a }
        azules.take(24).forEach { a -> pon("b" + a.mac).azul = a }
        v.keys.retainAll(vivos); v.values.forEach { p -> distancia(p, t); val s = p.senal; if (s < 0) mide(p, t, s.toFloat()) else { p.pasado.clear(); p.tendencia = 0f } }
        return v.values.toList()
    }
    private fun distancia(p: Presente, t: Long) {
        val m = ArrayList<Medida>(3); val q = ArrayList<String>(3); val (w, cw) = Calibra.wifi(p.id); var cal = false
        if (p.wifi < 0 && p.hace < 15_000) { m += Medida(w.metros(p.wifi.toFloat()), Distancia.duda(w, cw, p.hace)); q += "adaptador"; cal = cw }
        if (p.telefono < 0) { val (x, cx) = Calibra.telefono(p.id); m += Medida(x.metros(p.telefono.toFloat()), Distancia.duda(x, cx, 2000)); q += "Wi-Fi del teléfono"; cal = cal || cx }
        p.azul?.takeIf { it.hace < 15_000 }?.let { a -> val (x, cx) = Calibra.azul(a); m += Medida(x.metros(a.senal.toFloat()), Distancia.duda(x, cx, a.hace)); q += "Bluetooth"; cal = cal || cx }
        val j = Distancia.juntar(m); if (j != null) { p.sigue.mas(j, t); p.calibrado = cal; p.oyen = q; p.medida = p.sigue.medida(if (cal) .06f else .16f) } else if (p.senal == 0) { p.sigue.olvida(); p.medida = null; p.oyen = emptyList(); p.punto = null }
    }
    /** Compara los últimos tres segundos con los cinco de antes: un dB suelto no es que se haya movido. */
    private fun mide(p: Presente, t: Long, s: Float) {
        p.pasado.addLast(t to s); while (p.pasado.isNotEmpty() && t - p.pasado.first().first > 9000) p.pasado.removeFirst()
        val a = p.pasado.filter { t - it.first < 3000 }.map { it.second }; val b = p.pasado.filter { t - it.first >= 3000 }.map { it.second }; if (a.size < 2 || b.size < 3) { p.tendencia *= .8f; return }
        val d = (a.average() - b.average()).toFloat(); p.tendencia = if (abs(d) < 2.5f) p.tendencia * .6f else d / 4f
    }
    /** Para oírlos tienen que hablar: se les manda un ping suave a los de la red, solo mientras se mira el radar. */
    fun animar(ips: () -> List<String>, sigue: () -> Boolean) = thread(name = "animar") { while (sigue()) { val l = ips().filter { it.isNotEmpty() }.take(24); for (x in l) { if (!sigue()) break; runCatching { Medir.ping(x, 1, 1, sigue = sigue) }; Thread.sleep(40) }; Thread.sleep(500) } }

    class Sospecha(val puntos: Int, val razones: List<String>)
    /** Qué tan raro es un aparato de tu red. Son pistas, no pruebas. */
    fun sospecha(p: Presente): Sospecha {
        val m = p.equipo?.mac ?: p.visita?.mac ?: return Sospecha(0, emptyList()); if (Conocidos.mio(m) || Conocidos.etiqueta(m) != null || nombre(p) == "Router") return Sospecha(0, emptyList())
        val r = ArrayList<String>(); var n = 0; fun mas(k: Int, s: String) { n += k; r += s }
        if (Conocidos.hayHistoria() && System.currentTimeMillis() / 1000 - Conocidos.visto(m) < 86_400 * 2) mas(3, "Es nuevo en tu red")
        if (p.equipo?.ip == "") mas(2, "Habla con tu router pero no contestó cuando pregunté quién hay")
        if (p.equipo?.nombre == null && p.visita?.nombre.isNullOrEmpty() && p.equipo?.tipo == null) mas(1, "No dice cómo se llama ni qué es")
        if (p.wifi in -110..-78) mas(2, "Su señal llega muy débil, como desde afuera de la casa")
        if (p.equipo?.privada == true) mas(0, "Usa una dirección inventada, como casi todos los celulares")
        return Sospecha(n, r)
    }
}
