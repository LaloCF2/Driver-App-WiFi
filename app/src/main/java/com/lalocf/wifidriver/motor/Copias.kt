package com.lalocf.wifidriver.motor

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Pasar lo guardado a texto y de regreso, con su tipo, para que nada cambie de forma en el camino. */
object Guarda {
    fun lleva(p: SharedPreferences, si: (String) -> Boolean = { true }) = JSONObject().apply { p.all.filter { si(it.key) }.forEach { (k, v) -> when (v) {
        is Boolean -> put(k, JSONArray().put("b").put(v)); is Int -> put(k, JSONArray().put("n").put(v)); is Long -> put(k, JSONArray().put("l").put(v.toString())); is Float -> put(k, JSONArray().put("f").put(v.toString())); is String -> put(k, JSONArray().put("s").put(v)); is Set<*> -> put(k, JSONArray().put("c").put(JSONArray(v.toList()))) } } }
    /** [limpia]: lo de aquí que no viene en la copia también se quita. */
    fun trae(p: SharedPreferences, o: JSONObject, limpia: ((String) -> Boolean)? = null) { val e = p.edit(); if (limpia != null) p.all.keys.filter { limpia(it) && !o.has(it) }.forEach { e.remove(it) }
        for (k in o.keys()) { val a = o.getJSONArray(k); when (a.getString(0)) { "b" -> e.putBoolean(k, a.getBoolean(1)); "n" -> e.putInt(k, a.getInt(1)); "l" -> e.putLong(k, a.getString(1).toLong()); "f" -> e.putFloat(k, a.getString(1).toFloat()); "s" -> e.putString(k, a.getString(1)); "c" -> e.putStringSet(k, a.getJSONArray(1).let { x -> (0 until x.length()).map { x.getString(it) }.toSet() }) } }; e.commit() }
}

/** Todo lo de la app en un solo paquete: contraseñas, mapas, reglas, historial y colores. */
object CopiaCompleta {
    private val CAJAS = listOf("ajustes", "cerebro", "filtro", "conocidos", "guardian", "cortes", "consumo")
    /** Lo que es de este aparato y no debe viajar. */
    private fun viaja(caja: String, k: String) = !(caja == "cerebro" && (k.startsWith("pareja") || k == "puntosRegreso" || k == "icono")) && !(caja == "ajustes" && k == "afinando") && !(caja == "filtro" && (k == "bajada" || k == "intento" || k.startsWith("tema_")))
    fun lleva(c: Context): JSONObject { val o = JSONObject(); val x = JSONObject(); CAJAS.forEach { n -> x.put(n, Guarda.lleva(c.getSharedPreferences(n, Context.MODE_PRIVATE)) { viaja(n, it) }) }; o.put("cajas", x)
        o.put("mapas", JSONArray().apply { File(c.filesDir, "mapas").listFiles()?.filter { it.isFile && it.length() < 2_000_000 }?.take(60)?.forEach { put(JSONObject().put("n", it.name).put("t", it.readText())) } })
        File(c.filesDir, "caja.csv").takeIf { it.exists() && it.length() < 9_000_000 }?.let { o.put("caja", it.readText()) }
        File(c.filesDir, "calidad.csv").takeIf { it.exists() && it.length() < 3_000_000 }?.let { o.put("calidad", it.readText()) }
        Guardado(c).secreto("repetidor")?.let { o.put("repetidor", it) }; o.put("archivos", Archivos.lleva()); return o.put("cuando", System.currentTimeMillis()).put("de", android.os.Build.MODEL) }
    /** Después hay que volver a abrir la app para que todo lo lea de nuevo. */
    fun trae(c: Context, o: JSONObject) { val x = o.getJSONObject("cajas"); CAJAS.forEach { n -> x.optJSONObject(n)?.let { Guarda.trae(c.getSharedPreferences(n, Context.MODE_PRIVATE), it) { k -> viaja(n, k) } } }
        o.optJSONArray("mapas")?.let { a -> val d = File(c.filesDir, "mapas").apply { mkdirs() }; for (i in 0 until minOf(a.length(), 60)) { val m = a.getJSONObject(i); val n = m.getString("n"); if (Regex("[A-Za-z0-9._-]{1,80}").matches(n) && !n.startsWith(".")) File(d, n).writeText(m.getString("t")) } }
        o.optJSONArray("archivos")?.let { Archivos.trae(it) }; o.optString("caja").takeIf { it.isNotEmpty() }?.let { File(c.filesDir, "caja.csv").writeText(it) }; o.optString("calidad").takeIf { it.isNotEmpty() }?.let { File(c.filesDir, "calidad.csv").writeText(it) }; o.optString("repetidor").takeIf { it.length in 8..63 }?.let { Guardado(c).secreto("repetidor", it) } }
    fun resumen(o: JSONObject): String { val m = o.optJSONArray("mapas")?.length() ?: 0; val k = o.optJSONObject("cajas")?.let { x -> x.keys().asSequence().sumOf { x.getJSONObject(it).length() } } ?: 0; val t = o.optLong("cuando"); return listOfNotNull(if (t > 0) "Del ${java.text.SimpleDateFormat("d 'de' MMMM, h:mm a", java.util.Locale("es", "MX")).format(java.util.Date(t))}, hecha en ${o.optString("de")}" else null, "$k datos guardados", if (m > 0) "$m ${if (m == 1) "mapa" else "mapas"}" else null, if (o.has("caja")) "tu historial de velocidad" else null, (o.optJSONArray("archivos")?.length() ?: 0).let { if (it > 0) "$it ${if (it == 1) "investigación" else "investigaciones"}" else null }).joinToString("\n") }
    fun reabrir(c: Context) { val i = Intent.makeRestartActivityTask(android.content.ComponentName(c, "com.lalocf.wifidriver.Principal")); c.startActivity(i); Runtime.getRuntime().exit(0) }
}

/** Fotos de los ajustes para regresar a como estaban cuando todo iba bien. */
object Regreso {
    class Foto(val t: Long, val nombre: String, val auto: Boolean, val datos: JSONObject)
    /** De lo que recuerda la app, solo lo que es un ajuste: el historial no se toca. */
    private val MIOS = setOf("asistencia", "casaTablon", "doble", "dobleJugando", "dobleModo", "invitaNombre", "mejorSemana", "mejorSolo", "partidas", "partidasAvisa", "porteroA", "porteroAvisa", "porteroDe", "porteroHoras", "presu", "presuMb", "presuSuma", "widgetPaso", "vpnRepetidor", "vpnSola", "vpnApps", "sinCortes", "lugares", "lugarPlan_0", "lugarPlan_1", "lugarPlan_2", "lugarPlan_3", "puertaLocal", "movSensible", "movAvisa", "rebobina", "malApps", "malV", "oirPing", "oirJugando", "oirAudifonos", "oirDesde", "oirVolumen", "nombres", "nombresDe", "memoria", "cooperar", "coopCuida", "coopAprende", "coopFirme", "perfil", "acelera", "fila", "juegoAuto", "juegoReparto", "juegoSi", "juegoNo", "parejo", "suma", "sumaSolo", "reparto", "repartoTel", "repartoApps", "mejorRed", "mejorRedFuera", "canalFijo", "bajaCortesia", "bajaRevisa", "bajaDeOtro", "navLetra", "filtroLibres", "vpnCada", "vpnEstricta", "ocultas", "sumaDatos", "sumaApps", "relevo", "relevoDatos", "fuenteDatos", "horarios", "ordenes", "perfilRed", "temaNegro", "temaColor", "cielo3d", "climaReal", "sonidos", "vibrarConectar", "ondaConectar", "medico", "calor", "candado", "repSale", "repDatos", "repCanal", "repNombre", "repTopes", "radarSigue", "radarVecinos", "radarAjenos", "radarAvisa", "radarDos", "azul", "bajaConexiones", "bajaHora", "inicio", "inicioFijas", "entrada", "onda", "temaFondo", "temaOtro", "temas", "tablero", "grabaSola", "archivosCopia", "enfoqueApps", "enfoqueCalla", "enfoqueMin", "repPrimero", "repDeja", "avisaPaquete", "avisaCalla", "avisaDesde", "avisaHasta") + Avisos.TODOS.map { "avisa_${it.id}" }
    private val AJENOS = setOf("afinando", "pruebas", "hostPing")
    private fun deFiltro(k: String) = k != "bajada" && k != "intento" && !k.startsWith("d_") && !k.startsWith("tema_")
    private fun ahora(c: Context) = JSONObject().put("ajustes", Guarda.lleva(c.getSharedPreferences("ajustes", Context.MODE_PRIVATE)) { it !in AJENOS }).put("cerebro", Guarda.lleva(Mem.p) { it in MIOS }).put("filtro", Guarda.lleva(c.getSharedPreferences("filtro", Context.MODE_PRIVATE), ::deFiltro))
    fun fotos(): List<Foto> = runCatching { JSONArray(Mem.s("puntosRegreso") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Foto(it.getLong("t"), it.getString("n"), it.getBoolean("a"), it.getJSONObject("d")) } } }.getOrDefault(emptyList())
    private fun guardar(v: List<Foto>) = Mem.pon("puntosRegreso", JSONArray().apply { v.forEach { put(JSONObject().put("t", it.t).put("n", it.nombre).put("a", it.auto).put("d", it.datos)) } }.toString())
    fun tomar(c: Context, nombre: String, auto: Boolean) { val v = fotos(); val n = Foto(System.currentTimeMillis(), nombre, auto, ahora(c)); if (auto && v.any { it.auto && it.nombre == nombre && it.datos.toString() == n.datos.toString() }) return
        guardar(listOf(n) + v.filter { !it.auto }.take(5) + v.filter { it.auto && it.nombre != nombre }.take(2)) }
    fun borrar(f: Foto) = guardar(fotos().filter { it.t != f.t })
    /** En qué se distingue de como está ahora, en palabras. */
    fun distinto(c: Context, f: Foto): List<String> { val a = ahora(c); val r = LinkedHashSet<String>(); var otros = 0
        for (caja in listOf("ajustes", "cerebro", "filtro")) { val x = a.getJSONObject(caja); val y = f.datos.optJSONObject(caja) ?: continue; (x.keys().asSequence() + y.keys().asSequence()).toSet().forEach { k -> if (x.opt(k)?.toString() != y.opt(k)?.toString()) { val n = NOMBRES[k] ?: if (k.startsWith("r2|")) "Límites de apps" else null; if (n != null) r += n else otros++ } } }
        return r.toList() + if (otros > 0) listOf("$otros ${if (otros == 1) "detalle más" else "detalles más"}") else emptyList() }
    fun volver(c: Context, f: Foto) = trae(c, f.datos, "Antes de regresar", "Regresé los ajustes a «${f.nombre}».")
    /** Los ajustes de ahora, para pasarlos a otro aparato. */
    fun lleva(c: Context) = ahora(c)
    /** [antes]: con qué nombre se guarda lo que había. */
    fun trae(c: Context, datos: JSONObject, antes: String, nota: String) { tomar(c, antes, true)
        Guarda.trae(c.getSharedPreferences("ajustes", Context.MODE_PRIVATE), datos.getJSONObject("ajustes")) { it !in AJENOS }; Guarda.trae(Mem.p, datos.getJSONObject("cerebro")) { it in MIOS }; datos.optJSONObject("filtro")?.let { Guarda.trae(c.getSharedPreferences("filtro", Context.MODE_PRIVATE), it, ::deFiltro) }
        Ajustes.aplicar(); Filtro.aplicar(); Juego.segundo(); PingParejo.revisar(); Suma.aplicar(); Horarios.revisar(); Repetidor.via(); Prioridad.mandar(); DriverService.actual?.let { it.rehacerTunel(); it.refrescarAviso() }; com.lalocf.wifidriver.ui.Tema.aplicar(); Diario.anotar(Diario.ARREGLO, nota) }
    private var bien = 0
    /** Cada minuto con internet. Tras un cuarto de hora sin tropiezos se guarda solo, una vez al día. */
    fun minuto(c: Context, ok: Boolean) { bien = if (ok) bien + 1 else 0; if (bien == 15 && fotos().none { it.auto && it.nombre == BUENO && System.currentTimeMillis() - it.t < 20 * 3_600_000L }) runCatching { tomar(c, BUENO, true) } }
    const val BUENO = "Cuando todo iba bien"
    private val NOMBRES = mapOf("solo20" to "Ancho de canal", "generacion" to "Generación de Wi-Fi", "recorte" to "Potencia de la antena", "mac" to "Dirección al azar", "banda" to "Banda", "ahorro" to "Ahorrar batería", "prioridad" to "Juegos primero", "fijo" to "Punto de acceso fijado", "dns" to "DNS", "dnsPropio" to "DNS", "mtu" to "Tamaño de paquete", "fuera" to "Apps fuera del adaptador", "ipv6" to "IPv6", "vista3d" to "Dibujo en 3D", "perfil" to "Perfil", "acelera" to "Acelerador", "fila" to "Control de la fila", "juegoAuto" to "Modo juego", "juegoReparto" to "Modo juego", "parejo" to "Ping parejo", "suma" to "Sumar internet", "sumaApps" to "Sumar internet", "relevo" to "Internet de respaldo", "relevoDatos" to "Internet de respaldo", "fuenteDatos" to "Qué internet se usa", "horarios" to "Horarios", "ordenes" to "Reglas", "perfilRed" to "Perfil según la red", "temaColor" to "Colores", "temaNegro" to "Colores", "medico" to "Que se arregle sola", "calor" to "Cuidar el calor", "candado" to "Candado de velocidad", "repSale" to "Repetidor", "repDatos" to "Repetidor", "repCanal" to "Repetidor", "repNombre" to "Repetidor", "repTopes" to "Topes del repetidor", "azul" to "Bluetooth del radar", "inicio" to "Inicio", "inicioFijas" to "Inicio", "anuncios" to "Bloqueo de anuncios", "sinQuic" to "Tráfico", "sinBasura" to "Tráfico", "tope" to "Tope de apps", "si" to "Sitios permitidos", "no" to "Sitios bloqueados", "sinAdaptador" to "Anuncios sin adaptador", "temaFondo" to "Colores", "temaOtro" to "Colores", "temas" to "Temas guardados", "tablero" to "Tablero", "grabaSola" to "Grabar solo las descargas", "archivosCopia" to "Copia de investigaciones", "enfoqueApps" to "Concentración", "enfoqueCalla" to "Concentración", "enfoqueMin" to "Concentración", "repPrimero" to "Prioridad del repetidor", "repDeja" to "Prioridad del repetidor", "avisaPaquete" to "Avisos", "avisaCalla" to "Avisos", "avisaDesde" to "Avisos", "avisaHasta" to "Avisos") + Avisos.TODOS.associate { "avisa_${it.id}" to "Avisos" }
}

/** Lo mejor que ha dado este internet, con su fecha. */
object Records {
    class R(val v: Float, val t: Long, val red: String)
    val TODOS = listOf("baja", "sube", "prueba", "ping", "racha", "dia", "senal", "limpio")
    fun de(k: String): R? = Mem.s("rec_$k")?.split('|')?.let { runCatching { R(it[0].toFloat(), it[1].toLong(), it.getOrElse(2) { "" }) }.getOrNull() }
    /** [menos]: gana el más chico. true si es nuevo. */
    fun ver(k: String, v: Float, menos: Boolean = false, t: Long = System.currentTimeMillis(), red: String = Motor.estado.red): Boolean {
        if (v.isNaN() || v <= 0 && k != "senal") return false; val a = de(k); if (a != null && (if (menos) v >= a.v else v <= a.v)) return false
        Mem.pon("rec_$k", "$v|$t|${red.replace("|", " ")}"); return a != null
    }
    private val b = ArrayDeque<Long>(); private val s = ArrayDeque<Long>(); private var racha = 0L; private var seg = 0; private var aviso = 0L
    private fun corrido(q: ArrayDeque<Long>, x: Long): Float { q.addLast(x); while (q.size > 5) q.removeFirst(); return if (q.size < 5) 0f else q.min() * 8 / 1e6f }        // lo que aguantó cinco segundos seguidos, no un brinco
    /** Cada segundo, en línea. */
    fun segundo(baja: Long, sube: Long) {
        val x = corrido(b, baja); val y = corrido(s, sube); val antes = de("baja"); if (x > 1f && ver("baja", x) && antes != null && x > antes.v * 1.08f && System.currentTimeMillis() - antes.t > 86_400_000 && System.currentTimeMillis() - aviso > 86_400_000) { aviso = System.currentTimeMillis(); Diario.anotar(Diario.VUELO, "Nuevo récord: ${"%.1f".format(x)} Mbps sostenidos."); DriverService.actual?.avisar("¡Nuevo récord! ${"%.1f".format(x)} Mbps", "El de antes era de ${"%.1f".format(antes.v)}.") }
        if (y > .5f) ver("sube", y); racha = if (Cortes.caido) 0 else racha + 1
        if (++seg % 60 == 0) { if (racha > 300) ver("racha", racha.toFloat()); val d = Consumo.ultimos(1)[0].second; ver("dia", (d.first + d.second) / 1e6f); ver("limpio", Filtro.bloqueadosEn(1).toFloat()); Motor.estado.senal.let { if (it < 0) ver("senal", it.toFloat()) } }
    }
    fun soltar() { if (racha > 300) ver("racha", racha.toFloat()); racha = 0; b.clear(); s.clear() }
    val rachaDeAhora get() = racha
    /** Lo que ya estaba guardado de antes también cuenta. */
    fun deAntes() { com.lalocf.wifidriver.red.Resultado.guardados().filter { it.red.startsWith("Adaptador") }.forEach { ver("prueba", it.bajada, t = it.cuando, red = it.red.substringAfter("Adaptador").trim(' ', '(', ')', '·', ',')); if (it.ping > 0) ver("ping", it.ping, true, it.cuando, "") }
        val z = java.time.ZoneId.systemDefault(); Consumo.ultimos(60).forEach { (d, x) -> ver("dia", (x.first + x.second) / 1e6f, t = java.time.LocalDate.ofEpochDay(d).atStartOfDay(z).toInstant().toEpochMilli() + 43_200_000, red = "") } }
}

/** Qué sale en el inicio y en qué orden. */
object Inicio {
    class Tarjeta(val id: String, val nombre: String, val nota: String)
    val TODAS = listOf(Tarjeta("atajos", "Atajos de tu red", "IP, MAC, Proton y volver a entrar"), Tarjeta("perfiles", "Perfiles", "Normal, Jugar, Descargar…"), Tarjeta("fijas", "Tus herramientas", "Las que tú fijes, a un toque"), Tarjeta("cifras", "Bajada y subida", "La velocidad de este momento"), Tarjeta("grafica", "Gráfica", "El último minuto"), Tarjeta("reparte", "Repetidor", "Quién está en tu red, cuando la prendes"), Tarjeta("consumo", "Lo que llevas gastado", "Hoy y en la semana"), Tarjeta("records", "Récords", "Lo mejor que ha dado"), Tarjeta("detalles", "Detalles", "Señal, enlace, módem, calificación y anuncios"))
    private val DE_FABRICA = "atajos,perfiles,-fijas,cifras,grafica,reparte,-consumo,-records,detalles"
    /** Todas, en su orden. El segundo dice si se ve. */
    fun orden(): List<Pair<Tarjeta, Boolean>> { val v = (Mem.s("inicio") ?: DE_FABRICA).split(',').mapNotNull { x -> TODAS.firstOrNull { it.id == x.removePrefix("-") }?.let { it to !x.startsWith("-") } }; val n = TODAS.filter { t -> v.none { it.first === t } }; return n.filter { it.id == "atajos" }.map { it to true } + v + n.filter { it.id != "atajos" }.map { it to false } }
    fun poner(v: List<Pair<Tarjeta, Boolean>>) = Mem.pon("inicio", v.joinToString(",") { (if (it.second) "" else "-") + it.first.id })
    fun deFabrica() { Mem.pon("inicio", null as String?) }
    /** Títulos de las herramientas fijadas, en orden. */
    fun fijas(): List<String> = (Mem.s("inicioFijas") ?: "").split('\n').filter { it.isNotEmpty() }
    fun fijar(t: String, si: Boolean) { val v = fijas() - t; Mem.pon("inicioFijas", (if (si) (v + t).takeLast(8) else v).joinToString("\n")); if (si) poner(orden().map { if (it.first.id == "fijas") it.first to true else it }) }
    fun firma() = (Mem.s("inicio") ?: "") + "|" + (Mem.s("inicioFijas") ?: "")
}

/** Cuánta pila se está yendo. */
object Pila {
    /** Mientras dura la prueba manda sobre el ajuste de ahorrar batería. */
    @Volatile var duerme: Boolean? = null
    class Lectura(val mw: Float, val cargando: Boolean)
    fun leer(c: Context): Lectura? {
        val i = c.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null; val mv = i.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, 0).let { if (it in 1..100) it * 1000 else it }
        val m = c.getSystemService(android.os.BatteryManager::class.java); val a = m.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW); if (a == 0L || a == Long.MIN_VALUE || mv <= 0) return null
        val ma = kotlin.math.abs(a).let { if (it < 15_000) it.toFloat() else it / 1000f }       // unos Samsung lo dan en miliamperes y otros en microamperes
        return Lectura(ma * mv / 1000f, i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }
    /** Miliwatts-hora de la pila llena, para decirlo en porciento. */
    fun capacidad(c: Context): Float { val m = c.getSystemService(android.os.BatteryManager::class.java); val q = m.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER); val p = m.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY); val mah = if (q > 0 && p in 5..100) q / 1000f * 100 / p else 0f; return (if (mah in 1500f..15_000f) mah else 4000f) * 3.86f }
}
