package com.lalocf.wifidriver.motor

import com.lalocf.wifidriver.red.PruebaVelocidad
import com.lalocf.wifidriver.red.Servidor
import com.lalocf.wifidriver.red.Servidores
import kotlin.concurrent.thread

/**
 * Prueba los ajustes de radio en el adaptador de verdad y se queda con el que dé más. Cada uno se lee
 * al arrancar el chip, así que por cada prueba lo reinicia. Si algo sale mal, regresa todo a como estaba.
 */
object Afinador {
    data class Radio(val solo20: Boolean, val generacion: Int, val recorte: Int) {
        val nombre get() = listOf(if (solo20) "20 MHz" else "40 MHz", when (generacion) { 0 -> "WiFi 6"; else -> "WiFi $generacion" }, when (recorte) { 0 -> "potencia completa"; 3 -> "potencia media"; else -> "potencia baja" }).joinToString(" · ")
        fun poner() { Ajustes.solo20 = solo20; Ajustes.generacion = generacion; Ajustes.recorte = recorte }
        fun texto() = "$solo20,$generacion,$recorte"
        companion object {
            fun actual() = Radio(Ajustes.solo20, Ajustes.generacion, Ajustes.recorte)
            fun de(s: String) = s.split(',').let { Radio(it[0].toBoolean(), it[1].toInt(), it[2].toInt()) }
        }
    }
    /** [baja] y [sube] en Mbps; [ping] mientras se descarga. */
    class Medida(val radio: Radio, val baja: Float, val sube: Float, val ping: Float) { val puntos get() = baja + sube * .5f }
    private class Alto(m: String) : Exception(m)

    /** Lo que se le tiene que ganar a los ajustes de antes para cambiarlos: menos que eso es ruido. */
    const val VENTAJA = 1.08f

    @Volatile var corriendo = false; private set
    @Volatile var paso = ""; private set
    @Volatile var avance = 0f; private set
    @Volatile var medidas: List<Medida> = emptyList(); private set
    @Volatile var antes: Radio? = null; private set
    @Volatile var elegida: Radio? = null; private set
    @Volatile var falla: String? = null; private set
    @Volatile private var sigue = false
    @Volatile private var prueba: PruebaVelocidad? = null

    fun cancelar() { sigue = false; prueba?.cancelar(); paso = "Regresando a tus ajustes" }

    /** Android cerró la app a media prueba. */
    fun recuperar() { if (!corriendo) Ajustes.afinando?.let { s -> runCatching { Radio.de(s).poner() }; Ajustes.afinando = null } }

    fun empezar() {
        if (corriendo) return
        corriendo = true; sigue = true; medidas = emptyList(); elegida = null; falla = null; avance = 0f; paso = "Buscando servidor"
        val o = Radio.actual(); antes = o; Ajustes.afinando = o.texto(); var puesta = o
        thread(name = "afinador") {
            var hechas = 0; var total = 5
            fun probar(r: Radio, s: Servidor?): Medida {
                if (!sigue) throw Alto("")
                if (r != puesta) { paso = "Poniendo ${r.nombre}"; r.poner(); puesta = r; reiniciar() }
                paso = "Midiendo ${r.nombre}"; Motor.anotar("afinador: mide ${r.nombre}")
                val m = medir(r, s) ?: throw Alto(if (sigue) "no llegaron datos con ${r.nombre}" else "")
                hechas++; avance = hechas / total.toFloat(); Motor.anotar("afinador: ${r.nombre}: ${m.baja} abajo, ${m.sube} arriba, ping ${m.ping}"); return m
            }
            try {
                if (DriverService.actual == null || Motor.estado.fase != Fase.EN_LINEA) throw Alto("conecta primero el adaptador a tu red")
                val s = if (simulado()) null else Servidores.cercanos().firstOrNull() ?: throw Alto("ningún servidor de medición contestó")
                var base = probar(o, s); medidas = listOf(base); var mejor = base
                val anchos = Motor.informacion()["ancho_router"] == "40"; if (!anchos) total--
                fun reta(r: Radio) { val m = probar(r, s); medidas = medidas + m; if (m.puntos > mejor.puntos) mejor = m }
                if (anchos) reta(mejor.radio.copy(solo20 = !mejor.radio.solo20))
                reta(mejor.radio.copy(generacion = if (mejor.radio.generacion == 4) 0 else 4))
                reta(mejor.radio.copy(recorte = if (mejor.radio.recorte == 0) 3 else 0))
                if (mejor !== base && mejor.puntos > base.puntos * VENTAJA) {
                    // El internet sube y baja solo: se repite la de antes para no premiar a la suerte
                    val otra = probar(o, s); base = Medida(o, (base.baja + otra.baja) / 2, (base.sube + otra.sube) / 2, (base.ping + otra.ping) / 2); medidas = listOf(base) + medidas.drop(1)
                }
                val queda = if (mejor.puntos > base.puntos * VENTAJA) mejor.radio else o
                if (queda != puesta) { paso = "Dejando ${queda.nombre}"; queda.poner(); puesta = queda; reiniciar() }
                elegida = queda; avance = 1f; Motor.anotar("afinador: queda ${queda.nombre}")
                Archivos.guardar(Archivos.OTRO, "Afinar velocidad", if (queda == o) "Tus ajustes ya eran los mejores: ${o.nombre}" else "Quedó en ${queda.nombre}", medidas.map { it.radio.nombre to "↓ ${com.lalocf.wifidriver.ui.mbps(it.baja)}  ↑ ${com.lalocf.wifidriver.ui.mbps(it.sube)} Mbps, ping ${com.lalocf.wifidriver.ui.mseg(it.ping)}" }, red = Motor.estado.red)
            } catch (e: Exception) {
                falla = if (e is Alto) e.message else e.message ?: "algo falló"; Motor.anotar("afinador: se detuvo, $e")
                o.poner(); if (puesta != o) Motor.enPrincipal { DriverService.actual?.reiniciarPorAjustes() }
            }
            Ajustes.afinando = null; prueba = null; corriendo = false; paso = ""; Motor.avisar()
        }
    }

    private fun simulado() = DriverService.actual?.esSimulador == true
    private fun medir(r: Radio, s: Servidor?): Medida? {
        // En la compilación de prueba no hay internet: se inventa que 20 MHz va mejor
        if (s == null) { Thread.sleep(1200); return Medida(r, (if (r.solo20) 130f else 90f) - (if (r.generacion == 4) 30f else 0f) - r.recorte, 40f, 30f) }
        val x = PruebaVelocidad(s, "", { _, _, _ -> }, { _, _ -> }); prueba = x
        return x.corta(s)?.let { Medida(r, it[0], it[1], it[2]) }
    }
    private fun reiniciar() {
        val v = DriverService.actual ?: throw Alto("se desconectó el adaptador"); val vez = v.reiniciosPedidos
        Motor.enPrincipal { DriverService.actual?.reiniciarPorAjustes() }
        if (!esperar(8) { (DriverService.actual?.reiniciosPedidos ?: vez) != vez }) throw Alto("el adaptador no se reinició")
        if (!esperar(90) { Motor.estado.fase == Fase.EN_LINEA && (simulado() || Motor.estado.internet?.startsWith("Internet") == true) }) throw Alto(if (sigue) "el adaptador no volvió a tiempo" else "")
        Thread.sleep(1500)
    }
    private fun esperar(s: Int, f: () -> Boolean): Boolean { repeat(s * 5) { if (f()) return true; if (!sigue) return false; Thread.sleep(200) }; return f() }
}
