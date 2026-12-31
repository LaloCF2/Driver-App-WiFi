package com.lalocf.wifidriver.motor

import android.os.SystemClock
import com.lalocf.wifidriver.ui.mbps
import com.lalocf.wifidriver.ui.tiempo
import java.time.LocalTime

/** Qué avisa la app y a qué horas se queda callada. Cada aviso se prende o se apaga por separado y ninguno se repite seguido. */
object Avisos {
    class Aviso(val id: String, val nombre: String, val nota: String, val cada: Long, val lleva: String)
    const val RED = "red"; const val LENTO = "lento"; const val PING = "ping"; const val CALOR = "calor"; const val MODEM = "modem"; const val SENAL = "senal"; const val ENLACE = "enlace"; const val CANAL = "canal"
    val TODOS = listOf(
        Aviso(RED, "Se fue o regresó el internet", "Y cuánto duró caído.", 0, "Revisar mi conexión"),
        Aviso(LENTO, "Va mucho más lento de lo normal", "Cuando una descarga va a menos de la mitad.", 6 * 3_600_000L, "¿Por qué va lento?"),
        Aviso(PING, "El ping se puso malo", "Si lleva un rato muy arriba de lo de siempre.", 3 * 3_600_000L, "¿Por qué brinca el ping?"),
        Aviso(SENAL, "La señal está floja", "El adaptador quedó lejos o algo le estorba.", 6 * 3_600_000L, "Señal en vivo"),
        Aviso(ENLACE, "El enlace se puso malo", "Si se pierden muchos envíos o baja mucho la velocidad con el módem, aunque la señal se vea bien.", 3 * 3_600_000L, "El mejor lugar"),
        Aviso(CANAL, "Tus redes se estorban", "Si dos redes tuyas quedan en canales encimados.", 12 * 3_600_000L, "Canales de tus redes"),
        Aviso(CALOR, "El adaptador está muy caliente", "Arriba de 90 °C.", 3_600_000L, "Toda la información"),
        Aviso(MODEM, "Al módem le queda poca pila", "Solo si tu módem dice cuánta tiene.", 2 * 3_600_000L, "Batería y señal del módem"))
    fun puesto(id: String) = Mem.b("avisa_$id", true)
    fun poner(id: String, si: Boolean) = Mem.pon("avisa_$id", si)
    /** Desde cuánto del paquete se avisa, en porciento. */
    var paquete get() = Mem.n("avisaPaquete", 80); set(v) { Mem.pon("avisaPaquete", v); Mem.pon("planAviso", 0) }

    // ---- horas de silencio ----
    var silencio get() = Mem.b("avisaCalla", false); set(v) = Mem.pon("avisaCalla", v)
    var desde get() = Mem.n("avisaDesde", 23 * 60); set(v) = Mem.pon("avisaDesde", v)
    var hasta get() = Mem.n("avisaHasta", 7 * 60); set(v) = Mem.pon("avisaHasta", v)
    fun callado(m: Int = LocalTime.now().let { it.hour * 60 + it.minute }) = Enfoque.activo && Enfoque.callar || silencio && (if (desde <= hasta) m in desde until hasta else m >= desde || m < hasta)

    private val ultimo = HashMap<String, Long>()
    private fun mandar(id: String, titulo: String, texto: String) {
        val a = TODOS.first { it.id == id }; val t = SystemClock.elapsedRealtime(); if (!puesto(id) || t - (ultimo[id] ?: -a.cada - 1) < a.cada) return
        ultimo[id] = t; Motor.anotar("aviso: $titulo"); Motor.enPrincipal { DriverService.actual?.avisar(titulo, texto, a.lleva) }
    }

    // ---- lo que se vigila ----
    private var avisoCaida = false
    /** Cada vez que [Cortes] nota un cambio. */
    fun internet(cayo: Boolean, duro: Long) {
        if (Portal.pagina != null) return
        // Con el respaldo encendido ya se avisó que se pasó al otro internet
        if (cayo) { avisoCaida = !Relevo.encendido; if (avisoCaida) mandar(RED, "Se fue el internet", "Sigues conectado a ${Motor.estado.red}, pero no hay salida. Te aviso cuando regrese.") }
        else if (avisoCaida) { avisoCaida = false; mandar(RED, "Ya regresó el internet", "Estuvo caído ${tiempo((duro / 1000).coerceAtLeast(1))}.") }
    }
    private var lentos = 0
    /** Cada segundo, con una descarga en curso: solo entonces la velocidad dice algo. */
    fun descarga(mb: Float) { val n = Caja.normal(); lentos = if (n >= 2f && mb < n * .45f) lentos + 1 else 0; if (lentos == 60) { MejorRed.lento(); mandar(LENTO, "Va más lento de lo normal", "Esta descarga va a ${mbps(mb)} Mbps y lo normal son ${mbps(n)}. Toca para buscar al culpable.") } }
    fun sinDescarga() { lentos = 0 }
    private var malos = 0; private var usual = 0f
    /** Cada cinco minutos, con la red tranquila. */
    fun ping(ms: Float) { val n = usual; if (n > 0 && ms > maxOf(150f, n * 2.5f)) { if (++malos == 2) mandar(PING, "El ping se puso malo", "Anda en ${ms.toInt()} ms y lo normal son ${n.toInt()}. Para jugar, mejor espera un rato.") } else { malos = 0; usual = if (n == 0f) ms else n * .85f + ms * .15f } }
    private var flojas = 0; private var vuelta = 0
    /** Cada minuto, en el hilo principal. */
    fun minuto() {
        val s = Motor.estado.senal; flojas = if (s < -78) flojas + 1 else 0; if (flojas == 3) mandar(SENAL, "La señal está floja", "Llega con $s dBm. Acerca el adaptador al módem o levanta sus antenas.")
        if (vuelta % 5 == 2 && puesto(CANAL)) DriverService.actual?.let { d -> kotlin.concurrent.thread(name = "canales") { runCatching { CanalCasa.revisar(d) }.onFailure { Motor.anotar("canales: $it") } } }
        if (++vuelta % 10 == 0 && puesto(MODEM) && Mem.b("modemPila_${Motor.estado.red}", false)) kotlin.concurrent.thread(name = "pilaModem") { val l = runCatching { ModemDatos.leer() }.getOrNull(); val b = l?.bateria ?: return@thread; if (b <= 15 && l.cargando != true) mandar(MODEM, "Al módem le queda $b % de pila", "Conéctalo antes de que se apague y te quedes sin internet.") }
    }
    fun canal(titulo: String, texto: String) = mandar(CANAL, titulo, texto)
    fun enlace(que: String, senal: Int) { Diario.anotar(Diario.AVISO, "El enlace con el módem se puso malo: ${que.replaceFirstChar(Char::lowercase)}."); mandar(ENLACE, "El enlace se puso malo", "$que. " + if (senal > -20) "El adaptador está muy pegado al módem: sepáralo un metro." else if (senal < -70) "Acerca el adaptador al módem." else "Cámbialo de lugar o revisa el cable.") }
    fun calor(grados: Int) { if (grados >= 90) mandar(CALOR, "El adaptador está a $grados °C", "Dale aire o quítalo del sol. Mientras, le bajé la potencia para que no se trabe.") }
    fun olvidar() { lentos = 0; malos = 0; flojas = 0; avisoCaida = false; Calidad.olvidar() }
}

/** Un rato sin distracciones: las apps escogidas se quedan sin internet y regresan solas al terminar. No toca las reglas de siempre. */
object Enfoque {
    private val mano = android.os.Handler(android.os.Looper.getMainLooper())
    var apps: Set<String> get() = Mem.lista("enfoqueApps"); set(v) { Mem.pon("enfoqueApps", v); if (activo) aplicar() }
    var callar get() = Mem.b("enfoqueCalla", true); set(v) = Mem.pon("enfoqueCalla", v)
    var minutos get() = Mem.n("enfoqueMin", 50); set(v) = Mem.pon("enfoqueMin", v)
    var hasta: Long get() = Mem.s("enfoqueHasta")?.toLongOrNull() ?: 0L; private set(v) = Mem.pon("enfoqueHasta", if (v == 0L) null else "$v")
    var desde: Long get() = Mem.s("enfoqueDesde")?.toLongOrNull() ?: 0L; private set(v) = Mem.pon("enfoqueDesde", "$v")
    /** Si el reloj del teléfono se movió hacia atrás, no se queda encendido para siempre. */
    val activo get() = System.currentTimeMillis().let { it in (desde - 60_000)..<hasta }
    fun queda() = ((hasta - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
    fun avance() = if (!activo) 0f else ((System.currentTimeMillis() - desde).toFloat() / (hasta - desde).coerceAtLeast(1)).coerceIn(0f, 1f)
    fun controla(): Map<String, Int> = if (activo) apps.associateWith { Filtro.BLOQUEO } else emptyMap()
    private fun aplicar() { Filtro.refrescar(); Motor.avisar() }
    fun empezar(min: Int) { minutos = min; desde = System.currentTimeMillis(); hasta = desde + min * 60_000L; aplicar(); Diario.anotar(Diario.AVISO, "Empezaste a concentrarte por ${tiempo(min * 60L)}."); programar() }
    fun masTiempo(min: Int) { if (activo) { hasta += min * 60_000L; programar(); Motor.avisar() } }
    /** Vuelve a poner la alarma después de que la app se cierra. */
    fun programar() { mano.removeCallbacks(fin); if (hasta > 0) mano.postDelayed(fin, (hasta - System.currentTimeMillis()).coerceAtLeast(0) + 200) }
    private val fin = Runnable { if (!activo && hasta > 0) terminar(true) }
    fun terminar(completo: Boolean) {
        if (hasta == 0L) return
        val hizo = ((minOf(System.currentTimeMillis(), hasta) - desde) / 60_000).toInt().coerceAtLeast(0); hasta = 0L; mano.removeCallbacks(fin); aplicar()
        val hoy = java.time.LocalDate.now().toEpochDay(); Mem.pon("enfoqueDia_$hoy", Mem.n("enfoqueDia_$hoy", 0) + hizo)
        Diario.anotar(Diario.AVISO, if (completo) "Terminaste de concentrarte: ${tiempo(hizo * 60L)}. Tus apps ya tienen internet." else "Dejaste de concentrarte a los ${tiempo(hizo * 60L)}."); if (completo) DriverService.actual?.avisar("Listo, terminaste", "Fueron ${tiempo(hizo * 60L)}. Tus apps ya tienen internet otra vez.")
    }
    /** Por si Android retrasó la alarma: también lo revisa quien ya late cada rato. */
    fun revisar() { if (hasta > 0 && !activo) terminar(true) }
    fun semana() = java.time.LocalDate.now().toEpochDay().let { h -> (0..6).sumOf { Mem.n("enfoqueDia_${h - it}", 0) } }
    /** Las que casi siempre distraen, para no empezar con la lista vacía. */
    private val TIPICAS = listOf("musically", "trill", "tiktok", "instagram", "facebook.katana", "youtube", "twitter", "snapchat", "netflix", "reddit", "twitch", "pinterest", "disney", "primevideo", "avod", "hbomax", "wbd.stream", "kwai", "roblox", "threads", "discord")
    fun distrae(i: android.content.pm.ApplicationInfo) = TIPICAS.any { it in i.packageName } || i.category == android.content.pm.ApplicationInfo.CATEGORY_SOCIAL && "whatsapp" !in i.packageName
}
