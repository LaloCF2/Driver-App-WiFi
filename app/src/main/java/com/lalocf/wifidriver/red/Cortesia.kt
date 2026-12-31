package com.lalocf.wifidriver.red

import android.net.TrafficStats
import android.os.SystemClock
import com.lalocf.wifidriver.motor.*
import kotlin.concurrent.thread

/**
 * Que una descarga no le quite el internet a los demás. Cuando se juega o se ve algo, mide cuánto se tarda en contestar
 * el internet: si se está formando fila, la descarga baja la velocidad, y en cuanto se despeja la vuelve a subir.
 */
object Cortesia {
    const val NUNCA = 0; const val CUANDO_USO = 1; const val SIEMPRE = 2
    var modo get() = Mem.n("bajaCortesia", CUANDO_USO); set(v) { Mem.pon("bajaCortesia", v); revisar() }
    /** Bytes por segundo que se dejan. 0: sin tope. */
    @Volatile var limite = 0L; private set
    /** A quién se le está dejando lugar. Null: a nadie. */
    @Volatile var cede: String? = null; private set
    @Volatile private var vivo: Any? = null; private const val MINIMO = 90_000L

    // ---- las fichas que gasta cada hilo ----
    private var fichas = 0.0; private var t = 0L
    /** Lo llama cada hilo antes de guardar lo que leyó; espera lo que haga falta. */
    fun gasta(n: Int, sigue: () -> Boolean) {
        while (limite > 0 && sigue()) {
            val falta = synchronized(this) { val h = SystemClock.elapsedRealtime(); val v = limite / 1000.0; fichas = minOf(fichas + (h - t).coerceIn(0, 1000) * v, v * 250 + 65536); t = h; if (fichas >= n) { fichas -= n; return }; ((n - fichas) / v).toLong() }
            Thread.sleep(falta.coerceIn(2, 200))
        }
    }

    // ---- quién más lo está usando ----
    private var deOtras = 0L; private var hace = 0L; private var veces = 0; private var visto = 0L; private var quien = ""
    /** Una app del teléfono que lleva unos segundos pidiendo datos, o un juego. */
    private fun ocupado(): String? {
        val c = app; Juego.jugando?.let { return Juego.nombre(c ?: return "un juego") ?: "un juego" }
        val yo = android.os.Process.myUid(); val h = SystemClock.elapsedRealtime(); var n: String? = null
        if (Motor.estado.fase == Fase.EN_LINEA && !Suma.directo) Motor.gastos().filter { it.uid != yo && it.uid >= 10_000 && it.porSegundo > 30_000 }.maxByOrNull { it.porSegundo }?.let { g -> n = c?.let { x -> Apps.de(x, g.uid).nombre } ?: "otra app" }
        else { val o = TrafficStats.getTotalRxBytes() - TrafficStats.getUidRxBytes(yo); if (hace > 0 && h > hace && (o - deOtras) * 1000 / (h - hace) > 40_000 && TrafficStats.getUidRxBytes(yo) > 0) n = "otra app"; deOtras = o; hace = h }
        // Los videos piden por ratos: entre uno y otro se sigue contando como ocupado
        if (n != null) { veces++; quien = n!!; if (veces >= 2) visto = h } else if (h - visto > 20_000) veces = 0
        return if (visto > 0 && h - visto < 20_000) quien else null
    }
    private var app: android.content.Context? = null
    fun iniciar(c: android.content.Context) { app = c.applicationContext }

    fun revisar() { val si = modo != NUNCA && Descargas.activas.isNotEmpty(); if (si && vivo == null) { val yo = Any(); vivo = yo; thread(name = "cortesia") { correr(yo) } } else if (!si) { vivo = null; limite = 0; cede = null } }
    private fun correr(yo: Any) {
        var eco: Eco? = null; var base = 9999f; val ultimos = ArrayDeque<Float>(); var mudos = 0; veces = 0; visto = 0; hace = 0
        try {
            while (vivo === yo && Descargas.activas.isNotEmpty()) {
                val para = ocupado(); val si = modo == SIEMPRE || para != null
                if (eco == null) eco = runCatching { Eco("1.1.1.1", if (Suma.propiaFuera) Suma.red else null) }.getOrNull()
                val ms = runCatching { eco?.medir(800) }.getOrNull(); if (ms == null) { if (++mudos % 6 == 0) { eco?.close(); eco = null } } else { mudos = 0; base = minOf(base * 1.0008f, ms); ultimos.addLast(ms); if (ultimos.size > 3) ultimos.removeFirst() }
                val va = Descargas.activas.sumOf { it.porSegundo }
                if (!si) { limite = 0; cede = null } else {
                    (para ?: "tu casa").let { if (it != cede) Motor.anotar("descarga: le dejo lugar a $it") }; cede = para ?: "tu casa"; val sobra = if (ms == null && mudos < 6) 120f else if (ultimos.isEmpty()) 0f else ultimos.sorted()[ultimos.size / 2] - base; val tope = if (para != null && Juego.jugando != null) 35 else 60; var l = limite
                    if (l == 0L) l = if (para != null) maxOf(va / 2, MINIMO * 3) else maxOf(va, MINIMO * 4)
                    l = if (sobra > tope) maxOf((minOf(l, maxOf(va, MINIMO)) * .8f).toLong(), MINIMO) else if (sobra < tope * .45f) minOf((l * 1.10f).toLong() + 8_000, maxOf(va * 2, MINIMO * 4)) else l; limite = l
                }
                Thread.sleep(if (si) 500 else 1200)
            }
        } catch (_: InterruptedException) {} finally { eco?.close(); if (vivo === yo) { vivo = null; limite = 0; cede = null } }
    }
}
