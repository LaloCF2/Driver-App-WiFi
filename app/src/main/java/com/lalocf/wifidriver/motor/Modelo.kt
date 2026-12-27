package com.lalocf.wifidriver.motor

import android.content.Context
import com.lalocf.wifidriver.red.Marcas
import com.lalocf.wifidriver.red.Web
import com.lalocf.wifidriver.ui.ModeloModem
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Qué aparato da el internet de cada red. Lo adivina por su página, su nombre y su marca; si no acierta, la persona lo pone. */
object Modelo {
    fun aMano(red: String): ModeloModem? = Mem.s("modelo_$red")?.let { s -> ModeloModem.entries.firstOrNull { it.name == s } }
    fun poner(red: String, m: ModeloModem?) = Mem.pon("modelo_$red", m?.name)
    fun visto(red: String): ModeloModem? = Mem.s("modeloVisto_$red")?.let { s -> ModeloModem.entries.firstOrNull { it.name == s } }
    fun de(red: String) = aMano(red) ?: visto(red) ?: ModeloModem.PORTATIL
    /** Los colores y antenas que la persona le puso. Null si lo dejó como viene. */
    fun gusto(red: String): com.lalocf.wifidriver.ui.Gusto? = Mem.s("gusto_$red")?.split(',')?.map { it.toIntOrNull() }?.takeIf { it.size == 4 && it.any { x -> x != null } }?.let { com.lalocf.wifidriver.ui.Gusto(it[0], it[1], it[2], it[3]) }
    fun ponerGusto(red: String, g: com.lalocf.wifidriver.ui.Gusto) = Mem.pon("gusto_$red", listOf(g.cuerpo, g.luces, g.puntas, g.antenas).let { v -> if (v.all { it == null }) null else v.joinToString(",") { it?.toString() ?: "" } })
    fun porque(red: String) = Mem.s("modeloPorque_$red")
    @Volatile private var buscando = ""

    /** Con el adaptador en línea. Se hace una vez por red. */
    fun alConectar(c: Context) { val r = Motor.estado.red; if (visto(r) == null) detectar(c) {} }
    fun detectar(c: Context, fin: (ModeloModem?) -> Unit) {
        val red = Motor.estado.red; val ip = Motor.estado.ip; if (ip == null || red.isEmpty() || buscando == red) { fin(null); return }
        buscando = red; val app = c.applicationContext
        thread(name = "modelo") {
            val i = Motor.informacion(); val punto = i["bssid"].orEmpty(); val puerta = i["puerta_mac"].orEmpty(); val marcaPunto = Marcas.de(app, punto).orEmpty(); val marcaPuerta = Marcas.de(app, puerta).orEmpty()
            val (m, por) = adivina(red, pagina(Ip.texto(ip.puerta)), marcaPunto, marcaPuerta, punto, puerta); buscando = ""
            Motor.anotar("aparato de $red: ${m?.name ?: "no se reconoció"} ($por)"); if (m != null) { Mem.pon("modeloVisto_$red", m.name); Mem.pon("modeloPorque_$red", por) }; Motor.enPrincipal { fin(m); Motor.avisar() }
        }
    }
    /** El título y lo que dice de sí misma la página del aparato. Solo se lee lo público, sin entrar. */
    private fun pagina(ip: String): String = runCatching { val c = URL("http://$ip/").openConnection() as HttpURLConnection; c.connectTimeout = 2500; c.readTimeout = 2500; try { val s = runCatching { (if (c.responseCode < 400) c.inputStream else c.errorStream)?.use { x -> val b = ByteArray(24_000); var n = 0; while (n < b.size) { val k = x.read(b, n, b.size - n); if (k < 0) break; n += k }; String(b, 0, n) } }.getOrNull().orEmpty()
        listOfNotNull(c.getHeaderField("Server"), c.getHeaderField("WWW-Authenticate"), Regex("(?is)<title[^>]*>(.*?)</title>").find(s)?.groupValues?.get(1), Regex("(?i)(tl-[a-z0-9]{4,10}|archer [a-z0-9]{2,6}|mifi|hotspot|quamtum|gpon|ont\\b|repeater|range extender)").find(s)?.value).joinToString(" ") } finally { c.disconnect() } }.getOrDefault("")

    fun adivina(red: String, pagina: String, marcaPunto: String, marcaPuerta: String, punto: String, puerta: String): Pair<ModeloModem?, String> {
        val t = "$red $pagina".lowercase(); fun hay(r: String) = Regex(r).containsMatchIn(t)
        val casa = Regex("(?i)tp-?link|mercusys|tenda|d-?link|netgear|linksys|asus|belkin|xiaomi|mikrotik|ubiquiti|totolink|cudy"); val fibra = Regex("(?i)huawei|zte|fiberhome|arris|technicolor|sagemcom|nokia|alcatel|calix|askey|arcadyan|kaon|skyworth")
        fun par(a: String) = a.lowercase().replace(":", "").let { if (it.length == 12) it.substring(2, 10) else "" }
        return when {
            hay("repeater|repetidor|extender|_ext\\b|-ext\\b|\\bre\\d{3}|wa8\\d0re") -> ModeloModem.REPETIDOR to "su nombre dice que es un repetidor"
            hay("quamtum|quantum|mifi|hot ?spot|\\bhs4\\b|bait|\\bm7\\d{3}\\b|e5\\d{3}|\\bmf9\\d") -> ModeloModem.PORTATIL to "su página dice que es un módem portátil"
            // El punto y la puerta son aparatos distintos: en medio hay un repetidor
            par(punto).isNotEmpty() && par(puerta).isNotEmpty() && par(punto).take(6) != par(puerta).take(6) && casa.containsMatchIn(marcaPunto) -> ModeloModem.REPETIDOR to "la señal sale de un aparato distinto al que da el internet"
            hay("rog|nighthawk|gaming|archer (ax|be|c[2-9])|ax\\d{4}") -> ModeloModem.GAMER to "su página dice el modelo"
            hay("gpon|\\bont\\b|hg8\\d|eg8\\d|f6\\d\\d|totalplay|infinitum|izzi|megacable|fiberhome") -> ModeloModem.TORRE to "parece el de la compañía"
            hay("tp-?link|tl-[a-z]|wr8\\d\\d|archer|mercusys|tenda|d-?link|wireless.{0,12}router") || casa.containsMatchIn(marcaPunto) -> ModeloModem.ROUTER to if (marcaPunto.isNotEmpty()) "es de $marcaPunto" else "su página dice que es un router"
            fibra.containsMatchIn(marcaPunto) || fibra.containsMatchIn(marcaPuerta) -> ModeloModem.TORRE to "es de ${marcaPunto.ifEmpty { marcaPuerta }}"
            else -> null to "no dijo qué es"
        }
    }
}

/** Lo que el módem cuenta de sí mismo: batería, señal 4G y cuántos hay conectados. Solo se lee, nunca se cambia nada. */
object ModemDatos {
    class Lectura(val bateria: Int? = null, val cargando: Boolean? = null, val barras: Int? = null, val dbm: Int? = null, val tipo: String? = null, val equipos: Int? = null, val cuando: Long = System.currentTimeMillis(), val red: String = Motor.estado.red) { val vacia get() = bateria == null && barras == null && dbm == null }
    @Volatile var ultima: Lectura? = null
    fun fresca() = ultima?.takeIf { it.red == Motor.estado.red && System.currentTimeMillis() - it.cuando < 600_000 }

    /** Prueba las formas en que varios módems portátiles lo dicen sin pedir contraseña. Null si este no. Fuera del hilo principal. */
    fun leer(): Lectura? {
        val p = Motor.estado.ip?.let { Ip.texto(it.puerta) } ?: return null; val v = listOf(::zte, ::huawei).firstNotNullOfOrNull { f -> runCatching { f(p) }.getOrNull()?.takeIf { !it.vacia } }; if (v != null) { ultima = v; if (v.bateria != null) Mem.pon("modemPila_${Motor.estado.red}", true) }; return v
    }
    private fun pide(u: String, cab: Map<String, String> = emptyMap()): String { val c = Web.abrir(u, 2500); cab.forEach { (k, x) -> c.setRequestProperty(k, x) }; return try { if (c.responseCode != 200) throw java.io.IOException("${c.responseCode}"); c.inputStream.bufferedReader().use { it.readText().take(20_000) } } finally { c.disconnect() } }
    private fun zte(p: String): Lectura {
        val s = org.json.JSONObject(pide("http://$p/goform/goform_get_cmd_process?isTest=false&multi_data=1&cmd=battery_vol_percent,battery_charging,signalbar,network_type,lte_rsrp,sta_count", mapOf("Referer" to "http://$p/index.html")))
        fun n(k: String) = s.optString(k).toIntOrNull()
        return Lectura(n("battery_vol_percent")?.takeIf { it in 1..100 }, n("battery_charging")?.let { it == 1 }, n("signalbar")?.coerceIn(0, 5), n("lte_rsrp")?.takeIf { it in -150..-30 }, s.optString("network_type").takeIf { it.isNotBlank() }, n("sta_count"))
    }
    private fun huawei(p: String): Lectura {
        val tok = pide("http://$p/api/webserver/SesTokInfo"); fun x(s: String, k: String) = Regex("<$k>(.*?)</$k>").find(s)?.groupValues?.get(1)
        val cab = mapOf("Cookie" to (x(tok, "SesInfo") ?: ""), "__RequestVerificationToken" to (x(tok, "TokInfo") ?: ""))
        val s = pide("http://$p/api/monitoring/status", cab); val tipo = when (x(s, "CurrentNetworkType")?.toIntOrNull()) { null -> null; 19, 101 -> "4G"; in 100..200 -> "5G"; in 4..46 -> "3G"; else -> null }
        return Lectura(x(s, "BatteryPercent")?.toIntOrNull()?.takeIf { it in 1..100 }, x(s, "BatteryStatus")?.let { it == "1" }, x(s, "SignalIcon")?.toIntOrNull(), null, tipo, x(s, "CurrentWifiUser")?.toIntOrNull())
    }
    /** De lo que se ve en su página. Solo se toman estos datos; lo demás, como números de serie o del chip, ni se guarda. */
    fun deTexto(t: String): Lectura {
        fun n(r: String) = Regex(r, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t)?.groupValues?.get(1)?.toIntOrNull()
        return Lectura(n("(?:bater[ií]a|battery)\\D{0,30}(\\d{1,3})\\s*%")?.takeIf { it in 0..100 } ?: n("(\\d{1,3})\\s*%\\s*(?:bater[ií]a|battery)")?.takeIf { it in 0..100 }, null, null,
            n("RSRP\\D{0,20}(-\\d{2,3})") ?: n("(?:señal|signal|RSSI)[^\\d-]{0,30}(-\\d{2,3})\\s*dBm"), Regex("\\b(5G|4G\\+?|LTE|3G)\\b").find(t)?.value, n("(?:usuarios|dispositivos|equipos|clientes|clients|connected users|conectados)\\D{0,20}(\\d{1,2})\\b"))
    }
}
