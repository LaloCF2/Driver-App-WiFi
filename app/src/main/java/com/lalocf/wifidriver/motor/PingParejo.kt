package com.lalocf.wifidriver.motor

import com.lalocf.wifidriver.red.Ping

/**
 * Los módems de datos apagan su antena entre un paquete y otro para ahorrar pila, y volverla a prender cuesta de 40 a 150 ms.
 * Con poco tráfico eso se ve como un ping de 30 que de la nada brinca a 150. Un paquete chiquito cada tanto no la deja dormirse.
 */
object PingParejo {
    const val NUNCA = 0; const val JUGANDO = 1; const val SIEMPRE = 2; const val CADA = 80
    /** Lo que cuesta mantenerlo despierto. */
    const val MB_HORA = 4
    var modo get() = Mem.n("parejo", JUGANDO); set(v) { Mem.pon("parejo", v); revisar() }
    /** La prueba de brincos lo prende y lo apaga a mano. */
    @Volatile var aMano: Boolean? = null; set(v) { field = v; revisar() }
    @Volatile var activo = false; private set
    fun revisar() {
        val si = Motor.estado.fase == Fase.EN_LINEA && (Movimiento.corre || aMano ?: (modo == SIEMPRE || (modo == JUGANDO && (Juego.jugando != null || Perfil.actual == Perfil.JUGAR))))
        if (si != activo) { activo = si; Motor.latido(if (si) CADA else 0); Motor.anotar("ping parejo: ${if (si) "encendido" else "apagado"}") }
    }
}

/** Mientras alguien lo pide, la app no busca redes ni pregunta por equipos: eso saca a la antena de su canal un instante y se siente. */
object Silencio {
    private val piden = java.util.Collections.synchronizedSet(HashSet<Any>())
    fun pedir(q: Any) { piden += q }
    fun soltar(q: Any) { piden -= q }
    val hay get() = piden.isNotEmpty() || Juego.jugando != null
}

/** Busca de dónde salen los brincos comparando, en el mismo instante, el ping al módem y el ping a internet. */
object Brincos {
    enum class Causa(val titulo: String, val hacer: String) {
        AIRE("El Wi-Fi entre el adaptador y el módem", "El brinco ya se ve hacia tu propio módem. Acerca el adaptador, sepáralo del teléfono con un cable corto o déjalo lejos de metal y de otros módems."),
        CARGA("Algo estaba usando el internet", "Justo entonces había una descarga o un video. Prende el modo juego: lo demás cede mientras juegas."),
        DORMIDO("El módem se duerme entre paquetes", "Hacia tu módem todo salió parejo y con el ping parejo encendido los brincos casi se van. Déjalo encendido al jugar."),
        AFUERA("Tu compañía de internet", "Hacia tu módem todo salió parejo: el retraso nace después, en la antena de la compañía o más lejos. Eso no lo puede quitar la app."),
    }
    /** Un instante de la prueba. [t] en ms. */
    class Toma(val t: Long, val ms: Float?)
    class Momento(val t: Long, val ms: Float?, val causa: Causa)
    class Tramo(val modem: List<Toma>, val afuera: List<Toma>, val carga: List<Pair<Long, Long>>)
    class Resultado(val sin: Ping, val con: Ping, val modem: Ping, val brincosSin: List<Momento>, val brincosCon: List<Momento>, val causa: Causa?, val ayuda: Boolean)

    /** Desde cuánto cuenta como brinco: bastante arriba de lo normal de esa misma conexión. */
    fun limite(p: Ping) = p.mediana?.let { maxOf(it * 1.8f, it + 40f) } ?: Float.MAX_VALUE
    fun brincos(x: Tramo): List<Momento> {
        val lim = limite(Ping(x.afuera.map { it.ms })); val limM = maxOf(limite(Ping(x.modem.map { it.ms })).coerceAtMost(200f), 25f)
        return x.afuera.filter { it.ms == null || it.ms > lim }.map { b ->
            // El paquete anduvo afuera desde que salió hasta que regresó: ahí adentro se busca al culpable
            val fin = b.t + (b.ms ?: 1000f).toLong(); val aire = x.modem.any { it.t in b.t - 150..fin + 150 && (it.ms == null || it.ms > limM) }
            val carga = x.carga.any { it.first in b.t - 1200..fin + 200 && it.second > 60_000 }
            Momento(b.t, b.ms, if (aire) Causa.AIRE else if (carga) Causa.CARGA else Causa.AFUERA)
        }
    }
    fun juzgar(sin: Tramo, con: Tramo): Resultado {
        val a = Ping(sin.afuera.map { it.ms }); val b = Ping(con.afuera.map { it.ms }); val x = brincos(sin); val y = brincos(con)
        val ps = x.size * 100f / sin.afuera.size.coerceAtLeast(1); val pc = y.size * 100f / con.afuera.size.coerceAtLeast(1)
        // Ayuda si quita buena parte de los brincos, o si lo normal mismo baja: hay módems que duermen siempre
        val ayuda = (ps >= 5f && pc < ps * .6f) || ((a.malo ?: 0f) - (b.malo ?: 0f) > 25f && (b.malo ?: 0f) < (a.malo ?: 0f) * .75f)
        val de = x.groupingBy { it.causa }.eachCount().maxByOrNull { it.value }?.key
        val causa = when { x.size < 2 && !ayuda -> null; de == Causa.AIRE || de == Causa.CARGA -> de; ayuda -> Causa.DORMIDO; else -> Causa.AFUERA }
        return Resultado(a, b, Ping((sin.modem + con.modem).map { it.ms }), x, y, causa, ayuda)
    }
}
