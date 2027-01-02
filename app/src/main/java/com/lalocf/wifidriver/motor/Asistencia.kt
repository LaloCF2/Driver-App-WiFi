package com.lalocf.wifidriver.motor

import android.os.SystemClock
import com.lalocf.wifidriver.red.Medir
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar
import kotlin.concurrent.thread

// ------------------------------------------------------------------ 137. Quién entra y a qué hora
/** Cada cinco minutos se ve quién contesta en tu red. Aquí se guarda por día, solo en este teléfono y una semana. */
object Asistencia {
    const val RATOS = 288; private const val DIAS = 8L
    class Uno(val mac: String, val ratos: BooleanArray) {
        /** Los teléfonos se duermen y dejan de contestar un rato: un hueco de 20 minutos no es que se fuera. */
        val lleno: BooleanArray by lazy { val r = ratos.copyOf(); var u = -1; for (i in r.indices) if (ratos[i]) { if (u >= 0 && i - u in 2..5) for (k in u + 1 until i) r[k] = true; u = i }; r }
        fun tramos(): List<IntRange> { val v = ArrayList<IntRange>(); var i = 0; while (i < RATOS) { if (!lleno[i]) { i++; continue }; var f = i; while (f + 1 < RATOS && lleno[f + 1]) f++; v += i..f; i = f + 1 }; return v }
        val minutos get() = lleno.count { it } * 5
    }
    class DiaVisto(val dia: LocalDate, val mirado: BooleanArray, val quienes: List<Uno>)
    var encendido get() = Mem.b("asistencia", false); set(v) { Mem.pon("asistencia", v) }
    private val carpeta get() = File(Extras.app.filesDir, "asistencia").apply { mkdirs() }
    private fun rato(t: Long = System.currentTimeMillis()) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).let { it.hour * 12 + it.minute / 5 }
    /** Con lo que contestó la red ahora. Solo en tu casa: en redes de otros no se apunta a nadie. */
    fun apuntar(macs: List<String>) { if (!encendido || !deCasa()) return; runCatching { synchronized(this) { File(carpeta, "${LocalDate.now()}.txt").appendText("${rato()} ${macs.joinToString(" ") { it.lowercase() }}\n") } }; val limite = LocalDate.now().minusDays(DIAS); carpeta.listFiles().orEmpty().forEach { f -> runCatching { if (LocalDate.parse(f.nameWithoutExtension) < limite) f.delete() } } }
    fun deCasa(): Boolean { val k = Donde.clave; val p = Lugares.puestoA(k); return if (p != null) p == Lugares.CASA else !Visitas.enVisita() }
    /** Fuera del hilo principal. */
    fun leer(d: LocalDate): DiaVisto { val m = BooleanArray(RATOS); val q = LinkedHashMap<String, BooleanArray>(); val f = File(carpeta, "$d.txt"); if (f.exists()) synchronized(this) { f.readLines() }.forEach { l -> val p = l.trim().split(' '); val r = p[0].toIntOrNull()?.takeIf { it in 0 until RATOS } ?: return@forEach; m[r] = true; p.drop(1).filter { it.length == 17 }.forEach { q.getOrPut(it) { BooleanArray(RATOS) }[r] = true } }; return DiaVisto(d, m, q.map { Uno(it.key, it.value) }.sortedByDescending { it.minutos }) }
    fun hora(r: Int) = Portero.hora((r * 5).coerceAtMost(1439))
    fun borrar() { carpeta.listFiles().orEmpty().forEach { it.delete() } }
    fun nombre(mac: String) = Conocidos.etiqueta(mac) ?: com.lalocf.wifidriver.red.Marcas.de(Extras.app, mac)?.let { "Aparato $it" } ?: "Aparato ${mac.takeLast(5)}"
}

// ------------------------------------------------------------------ 138. Doctor de la tele y el Xbox
/** Mira veinte segundos a un aparato de tu Repetidor mientras lo usas, y dice qué le falta. */
object Doctor {
    const val CONSOLA = 0; const val TELE = 1; const val OTRO = 2
    class Pista(val titulo: String, val porque: String, val grado: Int)      // 0 bien, 1 ojo, 2 mal
    class Parte(val pistas: List<Pista>, val baja: FloatArray, val sube: FloatArray, val senal: Int, val ping: Float?, val varia: Float, val pierde: Float)
    const val DURA = 20
    fun adivina(n: String) = n.lowercase().let { s -> if (listOf("xbox", "playstation", "ps4", "ps5", "switch", "nintendo").any { it in s }) CONSOLA else if (listOf("tv", "roku", "chromecast", "fire", "tele", "bravia", "webos", "tizen").any { it in s }) TELE else OTRO }
    @Volatile var va = 0; private set; @Volatile var corre = false; private set; @Volatile private var alto = false; val baja = ArrayList<Float>(); val sube = ArrayList<Float>()
    fun cancelar() { alto = true }
    fun revisar(mac: String, tipo: Int, fin: (Parte?) -> Unit) {
        if (corre) return; corre = true; alto = false; va = 0; synchronized(baja) { baja.clear(); sube.clear() }
        thread(name = "doctor") {
            var ping = com.lalocf.wifidriver.red.Ping(emptyList()); val h = thread { ping = Medir.ping("1.1.1.1", 40, 350) { !alto } }; fun el(): Repetidor.Visita? { return Repetidor.visitas.firstOrNull { it.mac == mac } }; var a = el(); var t = SystemClock.elapsedRealtime(); val senales = ArrayList<Int>(); var fuera = 0
            while (va < DURA && !alto) { Thread.sleep(1000); val b = el(); val y = SystemClock.elapsedRealtime(); if (a != null && b != null) synchronized(baja) { baja += (b.baja - a!!.baja).coerceAtLeast(0) * 8f / (y - t) / 1000; sube += (b.sube - a!!.sube).coerceAtLeast(0) * 8f / (y - t) / 1000 }; if (b?.dentro == true) { if (b.senal < 0) senales += b.senal } else fuera++; a = b; t = y; va++ }
            h.join(1500); val x = el(); val s = if (senales.isEmpty()) 0 else senales.sorted()[senales.size / 2]; val (d, u) = synchronized(baja) { baja.toFloatArray() to sube.toFloatArray() }
            val r = if (alto) null else Parte(juzga(tipo, d, u, s, if (senales.isEmpty()) 0 else senales.max() - senales.min(), ping.mediana, ping.variacion, ping.perdidos, fuera, x?.acabado == true, Repetidor.tope(mac)?.kbps ?: 0, Repetidor.junto), d, u, s, ping.mediana, ping.variacion, ping.perdidos); corre = false; Motor.enPrincipal { fin(r) }
        }
    }
    fun juzga(tipo: Int, baja: FloatArray, sube: FloatArray, senal: Int, brinca: Int, ping: Float?, varia: Float, pierde: Float, fuera: Int, acabado: Boolean, tope: Int, junto: Boolean): List<Pista> {
        val v = ArrayList<Pista>(); val alto = baja.maxOrNull() ?: 0f; val medio = if (baja.isEmpty()) 0f else baja.average().toFloat(); fun p(t: String, q: String, g: Int) { v += Pista(t, q, g) }
        if (fuera > 2) p("Se desconecta", "De 20 segundos, $fuera estuvo fuera de tu red. Acércalo, o acerca el adaptador.", 2)
        if (acabado) p("Ya se le acabaron sus megas", "Le pusiste un límite por día en Repetidor.", 2)
        if (tope > 0 && alto > tope / 1000f * .8f) p("Lo frena tu propio tope", "Le diste ${com.lalocf.wifidriver.ui.mbps(tope / 1000f)} Mbps y los está usando todos.", 2)
        if (senal < 0) { if (senal < -75) p("Le llega muy poca señal", "$senal dBm. Con menos de -75 todo va a tropezones: muévelos para que se vean de frente.", 2) else if (senal < -67) p("La señal es regular", "$senal dBm. Alcanza, pero un poco más cerca iría mejor.", 1) else p("Le llega buena señal", "$senal dBm.", 0) }
        if (brinca > 14) p("La señal le brinca", "Subió y bajó $brinca dB en 20 segundos: algo se atraviesa o el adaptador se mueve.", 1)
        val juega = tipo == CONSOLA; if (ping == null) p("Tu internet no contesta", "No es del aparato: tampoco hay internet desde el teléfono.", 2) else { if (ping > (if (juega) 120 else 300)) p("Tu internet tarda", "${"%.0f".format(ping)} ms. ${if (juega) "Para jugar se siente." else "Los videos tardan en empezar."}", if (juega) 2 else 1) else p("Tu internet contesta bien", "${"%.0f".format(ping)} ms.", 0); if (juega && varia > 25) p("El ping brinca", "Varía ${"%.0f".format(varia)} ms: eso es lo que se siente como lag. Prende «Que vaya primero» para este aparato.", 2); if (pierde > 3) p("Se pierden paquetes", "El ${"%.0f".format(pierde)} %.", 2) }
        if (tipo == TELE) { if (medio < .15f) p("No está pidiendo nada", "Pon un video y repite, para ver cuánto jala.", 1) else { val n = when { alto >= 18 -> "4K"; alto >= 6 -> "Full HD"; alto >= 3 -> "HD"; else -> "calidad baja" }; p("Jala hasta ${com.lalocf.wifidriver.ui.mbps(alto)} Mbps", "Da para $n.", if (alto >= 3) 0 else 1); val huecos = baja.count { it < alto * .05f }; if (huecos in 3..14 && alto > 3) p("Baja a pedazos", "Es lo normal en los videos: llena y descansa.", 0) } }
        if (juega) p(if (junto) "Verás NAT moderado o estricto" else "Puede salir NAT estricto", "Pasa por tu adaptador y luego por tu módem. Jugar sí se puede; lo que a veces falla es el chat de voz o ser anfitrión.", 1)
        if (junto && alto > 8) p("Comparte la antena", "El adaptador recibe y reparte a la vez, así que da más o menos la mitad.", 1)
        return v.sortedByDescending { it.grado }
    }
}

// ------------------------------------------------------------------ 140. Pregúntale a la app
/** Contesta con lo que la app ya midió. No hay inteligencia en la nube: son reglas, y nada sale del teléfono. */
object Pregunta {
    class Respuesta(val texto: String, val filas: List<Pair<String, String>> = emptyList(), val pagina: String? = null)
    class Rato(val desde: Long, val hasta: Long, val dicho: String)
    val EJEMPLOS = listOf("¿Por qué se trabó hace rato?", "¿Cómo va mi internet?", "¿A qué hora va más rápido?", "¿Se cortó hoy?", "¿Cuánto he gastado?", "¿Qué app gasta más?", "¿Cómo estuvo mi última partida?", "¿Quién está en mi red?", "¿Alcanza para una película?", "¿Por dónde va Proton?", "¿Cuánto lleva prendido el módem?", "¿Alguien entró a mi servidor?")
    fun limpio(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("[^a-z0-9: ]+"), " ").replace(Regex("\\s+"), " ").trim()
    private val NUM = mapOf("una" to 1, "un" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "media" to 30, "quince" to 15, "veinte" to 20)
    /** De qué rato habla la pregunta. [q] ya limpia. Null si no dijo. */
    fun cuando(q: String, ahora: Long = System.currentTimeMillis()): Rato? {
        val min = 60_000L; val c = Calendar.getInstance().apply { timeInMillis = ahora }; fun dia(atras: Int): Long { return (c.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -atras); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis }; fun n(s: String): Int? { return s.toIntOrNull() ?: NUM[s] }
        Regex("hace (\\w+) ?(minutos?|min|horas?|h)\\b").find(q)?.let { m -> val k = n(m.groupValues[1]); if (k != null) { val ms = k * if (m.groupValues[2].startsWith("h") && m.groupValues[1] != "media") 60 * min else min; return Rato(ahora - ms - 6 * min, minOf(ahora, ahora - ms + 6 * min), "hace ${com.lalocf.wifidriver.ui.tiempo(ms / 1000)}") } }
        if ("hace media hora" in q) return Rato(ahora - 36 * min, ahora - 24 * min, "hace media hora")
        val ayer = Regex("\\bayer\\b|\\banoche\\b").containsMatchIn(q); val d = dia(if (ayer) 1 else 0)
        Regex("\\ba las? (\\w+)(?::(\\d\\d))?(?: y (media|cuarto))?(?: de la (manana|tarde|noche)| ?(am|pm|a m|p m))?").find(q)?.let { m -> var h = n(m.groupValues[1])?.takeIf { it in 0..23 } ?: return@let; val mi = m.groupValues[2].toIntOrNull() ?: when (m.groupValues[3]) { "media" -> 30; "cuarto" -> 15; else -> 0 }; val parte = m.groupValues[4] + m.groupValues[5]
            val t: Long = if (h <= 12) { val am = d + (h % 12 * 60 + mi) * min; val pm = am + 720 * min; when { parte.startsWith("m") || parte.startsWith("a") -> am; parte.isNotEmpty() || "anoche" in q -> pm; else -> if (ayer) pm else listOf(pm, am, pm - 1440 * min).first { it <= ahora } } } else d + (h * 60 + mi) * min; val u = if (t > ahora) t - 1440 * min else t
            val k = Calendar.getInstance().apply { timeInMillis = u }; h = k.get(Calendar.HOUR_OF_DAY); return Rato(u - 8 * min, minOf(u + 12 * min, ahora), "a las ${Portero.hora(h * 60 + mi)}${if (u < dia(0)) " de ayer" else ""}") }
        if ("anoche" in q) return Rato(dia(1) + 19 * 60 * min, minOf(dia(0) + 120 * min, ahora), "anoche"); if (Regex("en la (manana|tarde|noche)").containsMatchIn(q)) { val (x, y, t) = if ("manana" in q) Triple(5, 12, "en la mañana") else if ("tarde" in q) Triple(12, 19, "en la tarde") else Triple(19, 24, "en la noche"); return Rato(d + x * 60 * min, minOf(d + y * 60 * min, maxOf(ahora, d + x * 60 * min + 1)), t + if (ayer) " de ayer" else "") }
        if (ayer) return Rato(dia(1), dia(0), "ayer"); if ("hace rato" in q || "hace poco" in q || "ahorita" in q || "ahora" in q.split(' ') || "hace un rato" in q) return Rato(ahora - 45 * min, ahora, "en los últimos 45 minutos"); if (Regex("\\bhoy\\b").containsMatchIn(q)) return Rato(dia(0), ahora, "hoy"); if ("semana" in q) return Rato(ahora - 7 * 1440 * min, ahora, "esta semana"); if (Regex("\\bmes\\b").containsMatchIn(q)) return Rato(ahora - 30 * 1440 * min, ahora, "este mes"); return null
    }
    private fun hay(q: String, vararg p: String) = p.any { Regex("\\b$it").containsMatchIn(q) }
    private fun h(t: Long): String { val c = Calendar.getInstance().apply { timeInMillis = t }; val hoy = Calendar.getInstance(); return (if (c.get(Calendar.DAY_OF_YEAR) != hoy.get(Calendar.DAY_OF_YEAR)) java.text.SimpleDateFormat("EEEE d, ", java.util.Locale("es", "MX")).format(c.time) else "") + Portero.hora(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)) }
    private fun mb(x: Float) = "${com.lalocf.wifidriver.ui.mbps(x)} Mbps"; private fun ms(x: Float) = "${"%.0f".format(x)} ms"
    /** Fuera del hilo principal. */
    fun contesta(s: String): Respuesta {
        val q = limpio(s); val r = cuando(q); if (q.length < 2) return Respuesta("Escríbeme algo como «¿por qué se trabó a las 8?».")
        return when {
            hay(q, "partida", "jugando", "jugue", "mi juego") -> partida()
            hay(q, "alcanza", "aguanta", "pelicula", "4k", "videollamada") -> alcanza()
            hay(q, "servidor", "minecraft", "puerta") && hay(q, "quien", "alguien", "entr", "cuantos") -> portero()
            hay(q, "proton", "vpn", "mi ip", "pais") -> proton()
            hay(q, "modem") && hay(q, "prendid", "encendid", "lleva", "reinici", "apag") -> modem()
            hay(q, "mejor hora", "que hora", "a que horas", "cuando va mas", "cuando conviene") -> horas()
            hay(q, "cort", "cayo", "caido", "se fue", "sin internet", "desconect") -> cortes(r)
            hay(q, "lent", "lag", "trab", "tard", "ping", "peg", "pas[oa] ", "fallo", "mal ") -> lento(r)
            hay(q, "app", "aplicacion") && hay(q, "gast", "usa", "consum", "come") -> apps()
            hay(q, "gast", "datos", "gb", "gigas", "megas", "consum", "paquete", "quedan") -> gasto(r)
            hay(q, "quien", "aparatos", "conectad", "entr[oa]", "llego") -> quien(r)
            hay(q, "anuncio", "bloque", "rastre") -> Respuesta("Hoy bloqueé ${Filtro.bloqueadosEn(1)} anuncios y rastreadores. En la semana van ${Filtro.bloqueadosEn(7)}.", pagina = "Bloqueo de anuncios")
            hay(q, "rapid", "veloc", "mbps", "vuela", "volando") -> veloz(r)
            hay(q, "como va", "como esta", "como anda", "que tal", "estado", "internet") -> ahora()
            else -> Respuesta("Eso todavía no lo sé contestar. Puedo hablarte de lentitud, cortes, velocidad, datos, partidas, tu módem, Proton y quién está en tu red.")
        }
    }
    private fun minutos(r: Rato) = Caja.leer().filter { it.t in r.desde..r.hasta }
    private fun media(v: List<Float>) = if (v.isEmpty()) null else v.sorted()[v.size / 2]
    private fun lento(r0: Rato?): Respuesta {
        val r = r0 ?: cuando("hace rato")!!; val v = minutos(r); val cortes = Cortes.eventos().filter { it[0] <= r.hasta && (it[1] == 0L || it[1] >= r.desde) }; val todo = Caja.leer(v.lastOrNull()?.red); val normal = media(todo.takeLast(3000).mapNotNull { it.ping.takeIf { p -> p > 0 } }); val notas = Diario.notas().filter { it.cuando in r.desde..r.hasta }
        // Los últimos cinco minutos se tienen segundo por segundo
        val fino = Rebobina.todos().filter { it.cuando in r.desde..r.hasta }; if (fino.size > 30) { val i = Rebobina.peor(fino); val m = fino[i]; if ((m.internet ?: 999f) > 90) return Respuesta("Lo peor fue a las ${h(m.cuando)}. " + Rebobina.porque(fino, i) { u -> Apps.de(Extras.app, u).nombre }, listOf("Ping en ese segundo" to (m.internet?.let(::ms) ?: "sin respuesta"), "Bajaba" to com.lalocf.wifidriver.ui.velocidad(m.baja)), "Regresar el tiempo") }
        if (cortes.isNotEmpty()) { val c = cortes.maxByOrNull { (if (it[1] == 0L) System.currentTimeMillis() else it[1]) - it[0] }!!; return Respuesta("Tu internet se cortó a las ${h(c[0])}" + (if (c[1] > 0) " y regresó en ${com.lalocf.wifidriver.ui.tiempo((c[1] - c[0]) / 1000)}." else " y sigue caído.") + if (cortes.size > 1) " En ese rato hubo ${cortes.size} cortes." else "", pagina = "Cortes de internet") }
        if (v.isEmpty()) return Respuesta("No tengo nada apuntado ${r.dicho}: el adaptador no estaba en línea.", pagina = "Historial")
        val peor = v.filter { it.ping > 0 }.maxByOrNull { it.ping }; val lleno = v.maxByOrNull { it.media }!!; val senal = media(v.filter { it.senal < 0 }.map { it.senal.toFloat() }); val filas = listOfNotNull(peor?.let { "Peor ping" to "${ms(it.ping)}, ${h(it.t)}" }, normal?.let { "Lo normal" to ms(it) }, senal?.let { "Señal" to "%.0f dBm".format(it) }, "Lo más que bajó" to mb(v.maxOf { it.tope })) + notas.take(3).map { h(it.cuando) to it.texto }
        val n = normal ?: 60f; val t = when { peor == null -> "No alcancé a medir el ping ${r.dicho}."; peor.ping < n * 1.6f + 25 -> "${r.dicho.replaceFirstChar(Char::uppercase)} no vi nada raro: el ping se quedó en lo normal. Si se trabó una sola app, pudo ser su servidor."; senal != null && senal < -74 -> "El ping subió a ${ms(peor.ping)} a las ${h(peor.t)}, y la señal estaba baja. Casi seguro fue el Wi-Fi."; abs(lleno.t - peor.t) <= 120_000 && lleno.media > 2 -> "A las ${h(peor.t)} el ping subió a ${ms(peor.ping)} justo cuando algo bajaba a ${mb(lleno.media)}. Una descarga o un video llenó tu internet."; else -> "A las ${h(peor.t)} el ping subió a ${ms(peor.ping)}, con buena señal y sin descargas aquí. Venía de tu línea o de otro aparato de la casa." }
        return Respuesta(t, filas, if (Rebobina.encendido) "¿Por qué va lento?" else "Regresar el tiempo")
    }
    private fun cortes(r0: Rato?): Respuesta { val r = r0 ?: cuando("hoy")!!; val v = Cortes.eventos().filter { it[0] in r.desde..r.hasta }; val s = v.sumOf { ((if (it[1] == 0L) System.currentTimeMillis() else it[1]) - it[0]) / 1000 }; return Respuesta(if (v.isEmpty()) "No vi cortes ${r.dicho}, mientras el adaptador estuvo conectado." else "${r.dicho.replaceFirstChar(Char::uppercase)} hubo ${v.size} ${if (v.size == 1) "corte" else "cortes"}, ${com.lalocf.wifidriver.ui.tiempo(s)} en total.", v.take(8).map { h(it[0]) to if (it[1] == 0L) "sigue caído" else com.lalocf.wifidriver.ui.tiempo((it[1] - it[0]) / 1000) }, "Cortes de internet") }
    private fun horas(): Respuesta { val v = Caja.porHora(Caja.leer(Motor.estado.red.ifEmpty { null })).withIndex().filter { it.value != null }; if (v.size < 4) return Respuesta("Todavía junto muy pocas horas para saberlo. Pregúntame en un par de días.", pagina = "Horas buenas y malas"); val a = v.maxByOrNull { it.value!! }!!; val b = v.minByOrNull { it.value!! }!!; fun x(i: Int): String { return Portero.hora(i * 60) }; return Respuesta("Lo más rápido suele ser a las ${x(a.index)}, con ${mb(a.value!!)}. Lo más lento, a las ${x(b.index)}, con ${mb(b.value!!)}.", v.sortedByDescending { it.value }.take(4).map { x(it.index) to mb(it.value!!) }, "Horas buenas y malas") }
    private fun veloz(r0: Rato?): Respuesta { val r = r0 ?: cuando("hoy")!!; val v = minutos(r).filter { it.tope > .5f }; if (v.isEmpty()) return Respuesta("No hubo descargas ${r.dicho}, así que no sé qué tan rápido iba.", pagina = "Historial"); val m = v.maxByOrNull { it.tope }!!; return Respuesta("Lo más rápido ${r.dicho} fue ${mb(m.tope)}, ${h(m.t)}, en ${m.red}.", listOf("Lo de costumbre" to mb(media(v.map { it.tope })!!), "Subida más alta" to mb(v.maxOf { it.sube })), "Historial") }
    private fun gasto(r: Rato?): Respuesta { val d = when { r?.dicho == "esta semana" -> 7; r?.dicho == "este mes" -> 30; r?.dicho == "ayer" -> -1; else -> 1 }; val v = Consumo.ultimos(if (d == -1) 2 else d).let { if (d == -1) it.take(1) else it }; val a = v.sumOf { it.second.first }; val b = v.sumOf { it.second.second }; return Respuesta("${(r?.dicho ?: "hoy").replaceFirstChar(Char::uppercase)} pasaron ${com.lalocf.wifidriver.ui.tamano(a + b)} por el adaptador.", listOf("Bajada" to com.lalocf.wifidriver.ui.tamano(a), "Subida" to com.lalocf.wifidriver.ui.tamano(b), "De tus datos, en ayudas de hoy" to com.lalocf.wifidriver.ui.tamano(Presupuesto.usados)), "Datos usados") }
    private fun apps(): Respuesta { val v = Motor.gastos().map { it to it.bajada + it.subida }.filter { it.second > 0 }.sortedByDescending { it.second }; if (v.isEmpty()) return Respuesta("Desde que te conectaste no he visto apps usando internet.", pagina = "Tráfico por app"); return Respuesta("Desde que te conectaste, la que más lleva es ${Apps.de(Extras.app, v[0].first.uid).nombre}, con ${com.lalocf.wifidriver.ui.tamano(v[0].second)}.", v.take(5).map { Apps.de(Extras.app, it.first.uid).nombre to com.lalocf.wifidriver.ui.tamano(it.second) }, "Tráfico por app") }
    private fun partida(): Respuesta { val p = Partidas.todas.firstOrNull() ?: return Respuesta(if (Partidas.encendido) "Todavía no tengo ninguna partida. Juega con el adaptador conectado y pregúntame al terminar." else "Prende «Mis partidas» para que empiece a apuntarlas.", pagina = "Mis partidas"); return Respuesta("Tu última partida fue de ${p.juego}, ${h(p.t)}: ${p.nota} de 10. " + if (p.brincos.isEmpty()) "Sin brincos." else "Hubo ${p.brincos.size} ${if (p.brincos.size == 1) "brinco" else "brincos"}; el peor fue de ${ms(p.brincos.maxOf { it.peor })}. ${p.brincos.maxByOrNull { it.peor }!!.porque}", listOf("Duró" to com.lalocf.wifidriver.ui.tiempo(p.segundos.toLong()), "Ping" to ms(p.ping), "Se perdió" to "%.1f %%".format(p.pierde)), "Mis partidas") }
    private fun portero(): Respuesta { val d = Portero.visitas.filter { it.dentro && !it.casa }; val p = Portero.pasos; return Respuesta(when { d.isNotEmpty() -> "Ahora mismo hay ${d.size} ${if (d.size == 1) "persona" else "personas"} en tu servidor."; p.isNotEmpty() -> "Ahora no hay nadie. El último entró ${h(p[0].cuando)}${if (p[0].pais == "No se sabe") "" else " desde ${p[0].pais}"}."; else -> "Nadie ha entrado por tu puerta." }, (d.map { (it.pais ?: it.ip) to com.lalocf.wifidriver.ui.tiempo(it.segundos) } + p.take(4).map { "${it.pais}, ${h(it.cuando)}" to com.lalocf.wifidriver.ui.tiempo(it.segundos) }).take(6), "Portero") }
    private fun proton(): Respuesta { if (!Vpn.puesta) return Respuesta("Tu VPN está apagada: sales directo por ${Donde.nombre()}.", pagina = "Proton y otras VPN"); val e = Vpn.estado(); return Respuesta(if (e.fase == 2) "Vas por ${Vpn.actual?.nombre}${Vpn.pais?.let { ", en $it" } ?: ""}." else "Estoy buscando a ${Vpn.actual?.nombre}, todavía no contesta.", listOfNotNull(Vpn.salida?.let { "Te ven como" to it }, if (e.ms > 0) "Su respuesta" to "${e.ms} ms" else null, if (Puente.porTelefono) "Ahora va por" to Puente.nombre() else null), "Proton y otras VPN") }
    private fun modem(): Respuesta { val s = Caja.encendido(); return if (s <= 0) Respuesta("Tu módem no me lo dice, o el adaptador no está conectado a él.", pagina = "Tu módem") else Respuesta("Su Wi-Fi lleva ${com.lalocf.wifidriver.ui.tiempo(s)} encendido." + if (s > 15 * 86_400) " Un reinicio de vez en cuando no le cae mal." else "", pagina = "Tu módem") }
    private fun alcanza(): Respuesta { val (t, l) = Alcanza.ultimo ?: return Respuesta("Para saberlo hay que medir unos segundos.", pagina = "¿Alcanza para esto?"); return Respuesta("La última vez que medí, ${h(t)}:", Alcanza.COSAS.map { c -> Alcanza.mejor(c, l).let { d -> c.nombre to if (d.grado == 0) "No" else "${if (d.grado == 2) "Sí" else "Justo"}${if (d.nivel != "bien") ", ${d.nivel}" else ""}" } }, "¿Alcanza para esto?") }
    private fun quien(r: Rato?): Respuesta { val hoy = Asistencia.leer(LocalDate.now()); if (Asistencia.encendido && hoy.quienes.isNotEmpty()) { val a = r?.let { x -> if (x.dicho == "hoy" || x.hasta - x.desde > 3 * 3_600_000) null else ((x.desde + x.hasta) / 2).let { t -> Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.HOUR_OF_DAY) * 12 + it.get(Calendar.MINUTE) / 5 } } }; val v = if (a == null) hoy.quienes else hoy.quienes.filter { it.lleno[a] }; return Respuesta(if (a == null) "Hoy he visto ${v.size} aparatos en tu red." else "${r.dicho.replaceFirstChar(Char::uppercase)} había ${v.size}.", v.take(8).map { u -> Asistencia.nombre(u.mac) to u.tramos().last().let { if (it.first == it.last) Asistencia.hora(it.first) else "de ${Asistencia.hora(it.first)} a ${Asistencia.hora(it.last)}" } }, "Quién entra y a qué hora") }
        if (!Asistencia.encendido) return Respuesta("No lo apunto todavía. Préndelo y desde hoy te digo quién entró y a qué hora.", pagina = "Quién entra y a qué hora"); return Respuesta("Hoy no he visto a nadie. Hace falta estar en tu red con el adaptador.", pagina = "Equipos en tu red") }
    private fun ahora(): Respuesta { val e = Motor.estado; if (e.fase != Fase.EN_LINEA) return Respuesta("El adaptador no está en línea ahora.", pagina = "Revisar mi conexión"); val p = Medir.ping("1.1.1.1", 6, 120); return Respuesta(when { p.mediana == null -> "Estás conectado a ${e.red}, pero internet no contesta."; p.mediana!! < 60 && p.perdidos < 5 -> "Va bien: ${ms(p.mediana!!)} de espera y buena conexión."; p.mediana!! < 140 -> "Va normal, con ${ms(p.mediana!!)} de espera."; else -> "Anda lento: ${ms(p.mediana!!)} de espera." }, listOf("Red" to e.red, "Señal" to "${e.senal} dBm", "Bajando" to com.lalocf.wifidriver.ui.velocidad(e.bajadaPs)), "Revisar mi conexión") }
    private fun abs(x: Long) = kotlin.math.abs(x)
}
