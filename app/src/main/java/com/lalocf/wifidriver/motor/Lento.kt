package com.lalocf.wifidriver.motor

import android.content.Context
import com.lalocf.wifidriver.red.Enlaces
import com.lalocf.wifidriver.red.Medir
import com.lalocf.wifidriver.red.Servidores
import com.lalocf.wifidriver.red.Sondas
import com.lalocf.wifidriver.ui.mbps
import com.lalocf.wifidriver.ui.mseg
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Revisa de un jalón todo el camino, del teléfono a internet, y dice quién tiene la culpa. A diferencia de [Detective],
 * que compara con otros días, esto mide lo que pasa en este momento.
 */
object Lento {
    enum class Tramo(val nombre: String) { TELEFONO("Teléfono"), WIFI("Wi-Fi"), MODEM("Módem"), COMPANIA("Compañía"), SITIO("Sitios") }
    enum class Arreglo(val boton: String) { NADA(""), TRAFICO("Ver qué app es"), AJUSTES40("Permitir 40 MHz"), PERFIL("Poner el perfil Normal"), CANALES("Ver los canales"), SENAL("Buscar mejor lugar"), DNS("Cambiar el DNS"), PAQUETE("Ver mi paquete"), DESCARGAS("Usar Descargas"), BRINCOS("Buscar los brincos"), REPETIDOR("Ver el repetidor") }
    /** [peso]: de 0 a 100, qué tanto explica que vaya lento. [aparte]: se siente aunque la descarga vaya bien. */
    class Pista(val tramo: Tramo, val titulo: String, val porque: String, val peso: Int, val arreglo: Arreglo = Arreglo.NADA, val dato: String = "", val aparte: Boolean = false)
    class Veredicto(val culpable: Pista?, val pistas: List<Pista>, val datos: List<Pair<String, String>>, val mbps: Float, val normal: Float, val t: Long = System.currentTimeMillis()) {
        /** 0 bien, 1 más o menos, 2 aquí está el problema. */
        fun grado(x: Tramo) = pistas.filter { it.tramo == x }.maxOfOrNull { it.peso }.let { if (it == null || it < 30) 0 else if (it < 55) 1 else 2 }
        val seguridad get() = culpable?.let { if (it.peso >= 75) "Casi seguro" else if (it.peso >= 55) "Lo más probable" else "Puede ser" } ?: ""
        val titulo get() = culpable?.titulo ?: if (normal > 0 && mbps > 0) "Va como siempre" else "No veo nada mal"
        val texto get() = culpable?.porque ?: if (mbps <= 0) "El camino está limpio, pero no se pudo medir la velocidad. Inténtalo otra vez en un momento." else "Medí ${mbps(mbps)} Mbps" + (if (normal > 0) " y lo normal son ${mbps(normal)}" else "") + ". El Wi-Fi, el módem y la salida a internet contestan bien. Si una app o página va lenta, es de ese lado."
    }
    val PASOS = listOf("La señal y el enlace", "El tramo hasta tu módem", "La salida a internet", "Los nombres de los sitios (DNS)", "Quién más lo está usando", "Qué tan lleno está el canal", "La velocidad de verdad")
    @Volatile var paso = -1; private set
    val corriendo get() = paso >= 0
    @Volatile var ultimo: Veredicto? = null; private set
    @Volatile var falla: String? = null; private set
    @Volatile private var vivo = false
    fun cancelar() { vivo = false }

    /** [cada] se llama en el hilo principal en cada paso y al terminar. */
    fun buscar(c: Context, cada: () -> Unit) {
        if (corriendo) return
        paso = 0; vivo = true; falla = null; val app = c.applicationContext
        thread(name = "lento") {
            val r = runCatching { juzgar(medir(app) { p -> if (!vivo) error("cancelado"); paso = p; Motor.enPrincipal(cada) }) }
            val v = r.getOrNull(); if (v != null) { ultimo = v; guardar(v); Motor.anotar("lento: ${v.titulo}, ${v.culpable?.peso ?: 0}") } else if (vivo) { falla = r.exceptionOrNull()?.message ?: "falló la medición"; Motor.anotar("lento: ${r.exceptionOrNull()}") }
            paso = -1; Motor.enPrincipal(cada)
        }
    }
    private fun guardar(v: Veredicto) = Archivos.guardar(Archivos.LENTO, v.titulo, (if (v.culpable != null) "${v.seguridad}. " else "") + v.texto, v.datos + v.pistas.filter { it !== v.culpable && it.peso >= 30 }.map { "También" to "${it.titulo}. ${it.porque}" })

    /** Todo lo que se midió, sin opinar todavía: así [juzgar] se puede probar con números inventados. */
    class Medidas {
        var conAdaptador = true; var portatil = false
        var senal = 0; var enlace = 0; var ancho = 0; var ofrece40 = false; var solo20 = false; var ahorra = false; var potencia = 0; var calor = 0
        var pingModem: Float? = null; var variaModem = 0f; var pierdeModem = 0f; var pingFuera: Float? = null; var variaFuera = 0f; var pierdeFuera = 0f
        var dns: Float? = null; var dnsMejor: Float? = null
        var otra = ""; var otraMbps = 0f; var visitasMbps = 0f; var frenada = 0
        var ocupado = -1; var encimadas = 0; var canal = 0; var canalMejor = 0
        var una = 0f; var varias = 0f; var brinca = 1f
        var normal = 0f; var promete = 0f; var paqueteAcabado = false; var horaMala = false; var mejorHora = 0f
        /** Lo que de verdad pasa por el enlace es como la mitad de lo que dice. */
        val aguanta get() = enlace * .55f
    }

    private fun medir(c: Context, va: (Int) -> Unit): Medidas {
        val m = Medidas(); val e = Motor.estado; m.conAdaptador = e.fase == Fase.EN_LINEA; val tel = if (m.conAdaptador) null else Enlaces.leer(c)
        va(0); if (m.conAdaptador) { Motor.mirarRouter(); Thread.sleep(1500) }
        val i = if (m.conAdaptador) Motor.informacion() else emptyMap(); m.senal = tel?.senal ?: e.senal; m.enlace = tel?.velocidadMbps ?: e.mbps; m.ancho = if (m.conAdaptador) e.ancho else 0; m.ofrece40 = i["ancho_router"] == "40"; m.solo20 = m.conAdaptador && Ajustes.solo20; m.ahorra = m.conAdaptador && Perfil.ahorro; m.potencia = if (m.conAdaptador) Ajustes.recorte + Calor.db else 0; m.calor = if (m.conAdaptador) Calor.grados else 0
        m.portatil = m.conAdaptador && Modelo.de(e.red) == com.lalocf.wifidriver.ui.ModeloModem.PORTATIL
        val puerta = if (m.conAdaptador) e.ip?.let { Ip.texto(it.puerta) } else tel?.puerta
        va(1); if (puerta != null) Medir.ping(puerta, 30, 70) { vivo }.let { m.pingModem = it.mediana; m.variaModem = it.variacion; m.pierdeModem = if (it.mediana == null) 0f else it.perdidos }
        va(2); Medir.ping("1.1.1.1", 25, 90) { vivo }.let { m.pingFuera = it.mediana; m.variaFuera = it.variacion; m.pierdeFuera = it.perdidos }; if (m.pingFuera == null) error("no hay salida a internet. Revisa «Revisar mi conexión»")
        va(3); val mio = (if (m.conAdaptador) Medico.dnsPrestado?.let(::listOf) ?: Ajustes.dnsElegidos().ifEmpty { e.ip?.let { listOf(Ip.texto(it.dns1)) }.orEmpty() } else tel?.dns.orEmpty()).firstOrNull { it != "0.0.0.0" && ':' !in it }; if (mio != null) m.dns = Sondas.dns(mio, 5).first; m.dnsMejor = listOf("1.1.1.1", "8.8.8.8").filter { it != mio }.mapNotNull { Sondas.dns(it, 5).first }.minOrNull()
        va(4); if (m.conAdaptador) { val yo = android.os.Process.myUid(); val s = HashMap<Int, Long>(); repeat(6) { Motor.gastos().forEach { g -> if (g.uid != yo && g.uid >= 0) s[g.uid] = (s[g.uid] ?: 0) + g.porSegundo }; Thread.sleep(400) }; s.maxByOrNull { it.value }?.let { (u, b) -> m.otraMbps = b / 6 * 8 / 1e6f; m.otra = Apps.de(c, u).nombre }; m.visitasMbps = if (Repetidor.encendido) (Repetidor.bajaPs + Repetidor.subePs) * 8 / 1e6f else 0f; m.frenada = Fila.baja }
        va(5); if (m.conAdaptador) { val v = e.antenas.filter { it.bssid != i["bssid"] && it.frecuencia < 3000 && it.senal > -85 }; m.canal = canalDe(e.frecuencia); m.ocupado = i["ocupado"]?.toIntOrNull() ?: -1; m.encimadas = v.count { kotlin.math.abs(it.canal - m.canal) <= 4 && it.senal > -70 }; m.canalMejor = listOf(1, 6, 11).minByOrNull { k -> v.filter { kotlin.math.abs(it.canal - k) <= 4 }.sumOf { it.senal + 95 } } ?: 0 }
        va(6); val s = Servidores.cercanos().firstOrNull(); if (s != null) { m.una = Medir.parejo(Medir.tramos(s, 1, 5500) { vivo }); val v = Medir.tramos(s, 6, 7500) { vivo }; m.varias = Medir.parejo(v); m.brinca = brinco(v.chunked(4).filter { it.size == 4 }.map { it.average().toFloat() }) }
        if (m.conAdaptador) { m.normal = Caja.normal(); m.promete = Paquete.promete; m.paqueteAcabado = Paquete.puesto && Paquete.quedan() < 5; val h = Caja.porHora(Caja.leer(e.red)); val ya = h[java.time.LocalTime.now().hour]; m.mejorHora = h.maxOf { it ?: 0f }; m.horaMala = ya != null && h.count { it != null } >= 8 && ya < m.mejorHora * .6f }
        if (!vivo) error("cancelado"); return m
    }
    private fun brinco(v: List<Float>): Float { if (v.size < 4) return 1f; val m = v.average(); return if (m <= 0) 1f else (sqrt(v.sumOf { (it - m) * (it - m) } / v.size) / m).toFloat() }

    /** Reparte culpas. Cada regla dice en qué se basa y cuánto pesa; gana la que más explica. */
    fun juzgar(m: Medidas): Veredicto {
        val p = ArrayList<Pista>(); val v = m.varias; val hay = v > 0; val espera = maxOf(m.normal, m.promete * .8f); // Lo que se llevan otras apps y los del repetidor también es internet que sí llegó
        val total = v + m.otraMbps + m.visitasMbps; val lento = hay && espera > 0 && total < espera * .75f; val bien = hay && espera > 0 && v >= espera * .85f
        // ---- el teléfono y la app
        if (m.otraMbps > 1 && m.otraMbps > total * .3f) p += Pista(Tramo.TELEFONO, "${m.otra} se está llevando el internet", "Ahora mismo usa ${mbps(m.otraMbps)} Mbps, más de la tercera parte de lo que hay.", minOf(95, 45 + (m.otraMbps / total * 60).toInt()), Arreglo.TRAFICO, "${mbps(m.otraMbps)} Mbps")
        if (m.visitasMbps > 1 && m.visitasMbps > total * .3f) p += Pista(Tramo.TELEFONO, "Los de tu repetidor lo están usando", "Entre todos llevan ${mbps(m.visitasMbps)} Mbps, y repartir con una sola antena parte la velocidad a la mitad.", 72, Arreglo.REPETIDOR, "${mbps(m.visitasMbps)} Mbps")
        if (m.frenada in 1..(v * 1150).toInt().coerceAtLeast(1) && hay) p += Pista(Tramo.TELEFONO, "El modo juego lo está frenando", "Deja un tope de ${mbps(m.frenada / 1000f)} Mbps para que no suba el ping. Al cambiar de perfil se quita.", 60, Arreglo.PERFIL)
        if (m.ahorra) p += Pista(Tramo.TELEFONO, "El ahorro de batería está encendido", "La antena se duerme entre paquetes. Se siente más al abrir páginas y al jugar.", if (lento) 42 else 20, Arreglo.PERFIL)
        if (m.calor >= 86) p += Pista(Tramo.TELEFONO, "El adaptador está muy caliente", "Está a ${m.calor} °C y le bajé la fuerza para que no se trabe. Dale aire un rato.", 58, dato = "${m.calor} °C")
        // ---- el Wi-Fi
        if (m.pierdeModem > 3) p += Pista(Tramo.WIFI, "Tu Wi-Fi pierde paquetes", "Se pierde ${m.pierdeModem.toInt()} % antes de llegar al módem, y todo se tiene que mandar otra vez.", minOf(92, 55 + (m.pierdeModem * 2).toInt()), Arreglo.SENAL, "${m.pierdeModem.toInt()} % perdido")
        if (m.senal in -99..-72) p += Pista(Tramo.WIFI, "La señal llega floja", "Llega con ${m.senal} dBm. Lo bueno empieza en -65: acércate al módem o quita lo que estorbe.", minOf(85, 50 + (-72 - m.senal) * 3), Arreglo.SENAL, "${m.senal} dBm")
        if (hay && m.aguanta in 1f..(v * 1.35f)) p += Pista(Tramo.WIFI, if (m.solo20 && m.ofrece40) "Tienes la app en 20 MHz" else "El Wi-Fi ya no da más", if (m.solo20 && m.ofrece40) "Tu módem ofrece 40 MHz y la app está puesta en 20, así que el enlace se queda corto." else "El enlace de ${m.enlace} Mbps aguanta de verdad unos ${mbps(m.aguanta)}, y ya vas en ${mbps(v)}.", if (m.solo20 && m.ofrece40) 74 else 64, if (m.solo20 && m.ofrece40) Arreglo.AJUSTES40 else Arreglo.SENAL)
        if (m.ocupado > 60 || m.encimadas >= 3) p += Pista(Tramo.WIFI, "Tu canal está lleno", (if (m.ocupado > 60) "Está ocupado el ${m.ocupado} % del tiempo" else "Hay ${m.encimadas} redes fuertes encimadas") + (if (m.canalMejor != m.canal && m.canalMejor > 0) ". El ${m.canalMejor} está más libre: se cambia en la página del módem." else " y es el más libre que hay."), if (lento || m.pierdeModem > 1) 57 else 34, Arreglo.CANALES, if (m.ocupado >= 0) "${m.ocupado} % ocupado" else "")
        // ---- el módem
        val pm = m.pingModem; if (pm != null && m.senal > -72 && m.pierdeModem <= 3 && (pm > 40 || m.variaModem > 30)) p += Pista(Tramo.MODEM, "Tu módem tarda en contestar", "La señal es buena, pero tarda ${mseg(pm)} y varía ${mseg(m.variaModem)}. Suele quitarse apagándolo y prendiéndolo.", 62, Arreglo.BRINCOS, mseg(pm))
        // ---- la compañía
        val limpio = m.pierdeModem <= 3 && (m.senal == 0 || m.senal > -72) && (pm == null || pm <= 40) && (m.aguanta <= 0 || m.aguanta > v * 1.5f)
        if (m.paqueteAcabado) p += Pista(Tramo.COMPANIA, "Se acabó tu paquete", "Según mi cuenta ya no te quedan GB. Muchas compañías bajan la velocidad hasta que recargas.", 90, Arreglo.PAQUETE)
        if (hay && limpio && lento) p += if (m.brinca < .12f) Pista(Tramo.COMPANIA, "Tu compañía puso un tope de ${mbps(v)} Mbps", "La velocidad va casi en línea recta aunque tu Wi-Fi podría con ${mbps(m.aguanta)}. Así se ve un límite de la compañía. La app no lo puede quitar.", 82, Arreglo.PAQUETE, "${mbps(v)} Mbps")
            else Pista(Tramo.COMPANIA, "Es el internet que le llega a tu módem", "Hasta el módem todo va limpio, pero de ahí solo salen ${mbps(v)} Mbps y ${if (m.normal >= m.promete * .8f) "lo normal son ${mbps(m.normal)}" else "te prometieron ${mbps(m.promete)}"}." + if (m.portatil) " Con un módem portátil depende de la antena de la compañía: prueba junto a una ventana." else "", 70, if (m.promete > 0) Arreglo.PAQUETE else Arreglo.NADA, "${mbps(v)} Mbps")
        val pf = m.pingFuera; if (m.pierdeFuera > 4 && m.pierdeModem <= 1) p += Pista(Tramo.COMPANIA, "Se pierden paquetes después de tu módem", "Llegan bien hasta el módem y se pierde ${m.pierdeFuera.toInt()} % más allá. Eso es de la compañía.", minOf(80, 52 + (m.pierdeFuera * 2).toInt()), dato = "${m.pierdeFuera.toInt()} % perdido", aparte = true)
        else if (pf != null && pf > 150 && (pm ?: 0f) < 40) p += Pista(Tramo.COMPANIA, "Internet contesta muy tarde", "De tu módem para afuera tarda ${mseg(pf)}. Las páginas se sienten lentas aunque la descarga sea buena.", 56, dato = mseg(pf), aparte = true)
        if (m.horaMala && !bien) p += Pista(Tramo.COMPANIA, "Es una mala hora", "A esta hora tu internet suele dar mucho menos que en la mejor, que llega a ${mbps(m.mejorHora)} Mbps. Hay más gente usando la misma antena.", 50)
        // ---- los sitios
        val d = m.dns; if (d != null && d > 180 && (m.dnsMejor ?: d) < d * .6f) p += Pista(Tramo.SITIO, "Tu DNS tarda en encontrar los sitios", "Tarda ${mseg(d)} y otro lo hace en ${mseg(m.dnsMejor)}. Las páginas tardan en empezar, no en bajar.", 48, Arreglo.DNS, mseg(d), true)
        if (hay && v > m.una * 1.6f && v > m.una + 2) p += Pista(Tramo.SITIO, "Con una sola conexión baja poco", "Con una bajan ${mbps(m.una)} Mbps y con seis ${mbps(v)}. Muchos sitios te atienden con una sola.", 40, Arreglo.DESCARGAS)

        val orden = p.sortedByDescending { it.peso }
        // Si la velocidad está bien, los detalles se enseñan pero no se culpa a nadie, salvo que de verdad estorben
        val c = orden.firstOrNull { it.peso >= if (bien && !it.aparte) 66 else 40 }
        val x = ArrayList<Pair<String, String>>(); if (hay) { x += "Velocidad" to "${mbps(v)} Mbps"; x += "Con una conexión" to "${mbps(m.una)} Mbps" }; if (m.normal > 0) x += "Lo normal" to "${mbps(m.normal)} Mbps"; if (m.promete > 0) x += "Te prometen" to "${mbps(m.promete)} Mbps"; if (m.senal < 0) x += "Señal" to "${m.senal} dBm"
        if (m.enlace > 0) x += "Enlace" to "${m.enlace} Mbps" + (if (m.ancho > 0) " en ${m.ancho} MHz" else ""); if (pm != null) x += "Ping al módem" to "${mseg(pm)}, se pierde ${m.pierdeModem.toInt()} %"; if (pf != null) x += "Ping a internet" to "${mseg(pf)}, se pierde ${m.pierdeFuera.toInt()} %"; if (d != null) x += "DNS" to mseg(d); if (m.ocupado >= 0) x += "Canal ocupado" to "${m.ocupado} %"; if (m.otraMbps > .3f) x += "La que más usa" to "${m.otra}, ${mbps(m.otraMbps)} Mbps"
        return Veredicto(c, orden, x, v, m.normal)
    }
}
