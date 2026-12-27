package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Eco
import com.lalocf.wifidriver.red.Ping
import kotlin.concurrent.thread

/** ¿Por qué brinca el ping? Mide minuto y medio al módem y a internet a la vez, con y sin ping parejo, y dice quién es. */
@SuppressLint("SetTextI18n", "ViewConstructor")
class BrincosPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "¿Por qué brinca el ping?", casa::cerrar) {
    private val g = LineaView(c, 90, 0f, null, 60f) { "%.0f ms".format(it) }; private val sm = Serie(90); private val si = Serie(90)
    private val titulo = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private val b: TextView; private val r = c.columna(); private lateinit var modo: Segmentos; @Volatile private var viva: Any? = null
    init {
        cuerpo.addView(titulo, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4)))
        tarjeta(16) { setPadding(dp(14), dp(12), dp(14), dp(12)); addView(g, medidas(TODO, dp(170))); addView(context.texto("Verde: internet.   Azul: tu módem.", 13f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(8))) }
        b = c.boton("Buscar la causa", true) { if (viva == null) empezar() else parar() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(r, medidas(TODO, JUSTO))
        seccion("Ping parejo"); modo = Segmentos(c, listOf("Nunca", "Al jugar", "Siempre"), PingParejo.modo) { PingParejo.modo = it }; cuerpo.addView(modo, medidas(TODO, JUSTO))
        parrafo("Los módems de datos apagan su antena entre paquete y paquete, y volver a prenderla se siente como un brinco. Esto manda un paquete diminuto ${1000 / PingParejo.CADA} veces por segundo para que no se duerma. Gasta unos ${PingParejo.MB_HORA} MB por hora y un poco más de pila del módem.", 10)
        antes()
    }
    private fun antes() { titulo.text = "Minuto y medio de prueba"; sub.text = "Mide a tu módem y a internet en el mismo instante. Si puedes, no descargues nada mientras." ; sub.setTextColor(Color.SUAVE) }
    override fun alOcultar() = parar()
    private fun parar() { if (viva == null) return; viva = null; PingParejo.aMano = null; Silencio.soltar(this); keepScreenOn = false; b.text = "Buscar la causa"; antes() }
    private fun empezar() {
        val ip = Motor.estado.ip?.takeIf { Motor.estado.fase == Fase.EN_LINEA } ?: run { Toast.makeText(context, "Primero conéctate con el adaptador", Toast.LENGTH_LONG).show(); return }
        val yo = Any(); viva = yo; r.vaciar(); sm.limpiar(); si.limpiar(); keepScreenOn = true; b.text = "Parar"; Silencio.pedir(this); val modem = Ip.texto(ip.puerta)
        thread(name = "brincos") {
            runCatching {
                val sin = tramo(yo, modem, false, 0); val con = tramo(yo, modem, true, 45); val q = Brincos.juzgar(sin, con)
                Motor.anotar("brincos: sin ${q.sin.mediana}/${q.sin.malo} (${q.brincosSin.size}), con ${q.con.mediana}/${q.con.malo} (${q.brincosCon.size}), módem ${q.modem.mediana}/${q.modem.malo}, causa ${q.causa}")
                post { if (viva === yo) { parar(); listo(q) } }
            }.onFailure { x -> post { if (viva === yo) { parar(); sub.text = "Se cortó la prueba: ${x.message ?: "sin conexión"}"; sub.setTextColor(Color.AMBAR) } } }
        }
    }
    private fun tramo(yo: Any, modem: String, parejo: Boolean, van: Int): Brincos.Tramo {
        fun va() = viva === yo && Motor.estado.fase == Fase.EN_LINEA
        PingParejo.aMano = parejo; post { titulo.text = if (parejo) "Ahora con ping parejo" else "Así como está" }; Thread.sleep(1500); android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val m = java.util.Collections.synchronizedList(ArrayList<Brincos.Toma>()); val a = ArrayList<Brincos.Toma>(); val carga = ArrayList<Pair<Long, Long>>(); val fin = SystemClock.elapsedRealtime() + DURA
        val otro = thread(name = "brincosModem") { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); runCatching { Eco(modem).use { e -> while (va() && SystemClock.elapsedRealtime() < fin) { val t = SystemClock.elapsedRealtime(); val x = e.medir(600); m += Brincos.Toma(t, x); Thread.sleep((150 - (SystemClock.elapsedRealtime() - t)).coerceAtLeast(0)) } } } }
        Eco("1.1.1.1").use { e -> var k = 0; while (va() && SystemClock.elapsedRealtime() < fin) {
            // Entre 600 y 900 ms, disparejo: así no cae siempre en el mismo momento del sueño del módem
            val t = SystemClock.elapsedRealtime(); val x = e.medir(1000); a += Brincos.Toma(t, x); carga += SystemClock.elapsedRealtime() to Motor.estado.bajadaPs + Motor.estado.subidaPs; val q = synchronized(m) { m.lastOrNull()?.ms }; val falta = ((fin - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0) + (if (parejo) 0 else 45)
            post { if (viva === yo) { si.mas(x ?: Float.NaN); sm.mas(q ?: Float.NaN); g.poner(LineaView.Trazo(si.ultimos(90), Color.VERDE), LineaView.Trazo(sm.ultimos(90), 0xFF5AA9FF.toInt(), false)); sub.text = "${x?.let(::mseg) ?: "Perdido"} a internet · ${q?.let(::mseg) ?: "perdido"} al módem\nFaltan $falta s" } }
            Thread.sleep((600L + (k++ * 131) % 300 - (SystemClock.elapsedRealtime() - t)).coerceAtLeast(0)) } }
        otro.join(1500); if (viva !== yo) error("parada"); if (a.size < 15) error("se perdió la conexión"); return Brincos.Tramo(synchronized(m) { m.toList() }, a, carga)
    }
    private fun listo(q: Brincos.Resultado) {
        fun d(a: Ping, k: Int) = "${mseg(a.mediana)}, el peor ${mseg(a.malo)}, $k ${if (k == 1) "brinco" else "brincos"}"
        Archivos.guardar(Archivos.PING, "¿Por qué brinca el ping?", q.causa?.let { "${it.titulo}. ${it.hacer}" } ?: "Va parejo: en ese rato casi no hubo brincos.", listOf("Como estaba" to d(q.sin, q.brincosSin.size), "Con ping parejo" to d(q.con, q.brincosCon.size), "Hasta tu módem" to "${mseg(q.modem.mediana)}, el peor ${mseg(q.modem.malo)}") + q.brincosSin.groupBy { it.causa }.map { (k, v) -> k.titulo to "${v.size} de ${q.brincosSin.size} brincos" }, System.currentTimeMillis() - 93_000, System.currentTimeMillis(), Motor.estado.red, Curva(1f, listOf("ping_ms", "ping_modem_ms"), listOf(si.ultimos(90), sm.ultimos(90))))
        titulo.text = q.causa?.titulo ?: "Va parejo"; sub.text = q.causa?.hacer ?: "En este rato casi no hubo brincos. Si vuelven, corre la prueba en ese momento."; sub.setTextColor(if (q.causa == null) Color.BIEN else Color.SUAVE)
        r.vaciar(); r.addView(context.tarjeta {
            fun f(n: String, a: Ping, k: Int) { addView(context.renglon(n, "${mseg(a.mediana)}  ·  peor ${mseg(a.malo)}  ·  $k ${if (k == 1) "brinco" else "brincos"}")) }
            f("Como estaba", q.sin, q.brincosSin.size); f("Con ping parejo", q.con, q.brincosCon.size); addView(context.renglon("Hasta tu módem", "${mseg(q.modem.mediana)}  ·  peor ${mseg(q.modem.malo)}"))
        }, medidas(TODO, JUSTO, arriba = dp(16)))
        if (q.brincosSin.isNotEmpty()) r.addView(context.nota(q.brincosSin.groupBy { it.causa }.entries.sortedByDescending { it.value.size }.joinToString("\n") { (k, v) -> "${v.size} de ${q.brincosSin.size}: ${k.titulo.replaceFirstChar { it.lowercase() }}" }), medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4)))
        if (q.ayuda && PingParejo.modo != PingParejo.SIEMPRE) r.addView(context.boton("Dejar el ping parejo siempre", false) { PingParejo.modo = PingParejo.SIEMPRE; modo.poner(2); Toast.makeText(context, "Listo", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(50), arriba = dp(12)))
        if (q.causa == Brincos.Causa.AIRE) r.addView(context.boton("Acomodar el adaptador", false) { casa.abrir(SenalPagina(context, casa)) }, medidas(TODO, dp(50), arriba = dp(12)))
        r.entrar()
    }
    private companion object { const val DURA = 45_000L }
}
