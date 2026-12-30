package com.lalocf.wifidriver.motor

/** Una velocidad a la que van los paquetes entre el adaptador y el módem. */
data class Paso(val gen: Int, val ancho: Int, val mbps: Int)

/** Cuántos paquetes han ido a cada velocidad, de ida y de vuelta. Las cuentas solo suben: para un rato se resta la de antes. */
class Cuenta(val rx: Map<Paso, Long>, val tx: Map<Paso, Pair<Long, Long>>, val muestras: Int, val mal: Boolean) {
    fun menos(o: Cuenta): Cuenta {
        // Si se empezó de cero a media cuenta, lo de antes ya no sirve
        if (o.muestras > muestras || o.rx.any { (k, n) -> (rx[k] ?: 0) < n }) return this
        return Cuenta(rx.mapValues { (k, n) -> n - (o.rx[k] ?: 0) }.filter { it.value > 0 }, tx.mapValues { (k, v) -> val a = o.tx[k]; if (a == null) v else (v.first - a.first) to (v.second - a.second) }.filter { it.value.first > 0 }, muestras - o.muestras, mal)
    }
    val recibidos get() = rx.values.sum()
    val mandados get() = tx.values.sumOf { it.first }
    /** De cada cien envíos, cuántos llegaron a la primera. Null si no se ha visto ninguno. */
    val llega: Int? get() = mandados.let { n -> if (n == 0L) null else (tx.values.sumOf { it.second } * 100 / n).toInt().coerceIn(0, 100) }
    /** Lo normal en este rato: el promedio, contando más la velocidad que más se usó. */
    val baja: Int? get() = recibidos.let { n -> if (n == 0L) null else (rx.entries.sumOf { it.key.mbps * it.value } / n).toInt() }
    val sube: Int? get() = mandados.let { n -> if (n == 0L) null else (tx.entries.sumOf { it.key.mbps * it.value.first } / n).toInt() }

    companion object {
        val NADA = Cuenta(emptyMap(), emptyMap(), 0, false)
        /** Lo que dice drv_enlace_dice; en el archivo de un examen vienen los mismos renglones. */
        fun leer(l: List<String>): Cuenta {
            fun v(k: String) = l.firstOrNull { it.startsWith("$k=") }?.substringAfter('=')?.toIntOrNull() ?: 0
            val p = l.map { it.split('|') }; val rx = LinkedHashMap<Paso, Long>(); val tx = LinkedHashMap<Paso, Pair<Long, Long>>()
            runCatching { p.forEach { x -> if (x[0] == "r" && x.size == 5) rx[Paso(x[1].toInt(), x[2].toInt(), x[3].toInt())] = x[4].toLong() else if (x[0] == "t" && x.size == 7) tx[Paso(x[1].toInt(), x[2].toInt(), x[3].toInt())] = x[4].toLong() to x[5].toLong() } }
            return Cuenta(rx, tx, v("muestras"), v("mal") == 1)
        }
        fun ahora() = if (Motor.encendido) leer(Motor.enlace().lines()) else NADA
    }
    fun renglones() = rx.map { (k, n) -> "r|${k.gen}|${k.ancho}|${k.mbps}|$n" } + tx.map { (k, v) -> "t|${k.gen}|${k.ancho}|${k.mbps}|${v.first}|${v.second}|0" }
}
