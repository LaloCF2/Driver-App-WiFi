package com.lalocf.wifidriver.motor

import android.content.Context
import android.os.SystemClock
import com.lalocf.wifidriver.red.Azul
import com.lalocf.wifidriver.red.Azulado
import com.lalocf.wifidriver.red.Equipo
import com.lalocf.wifidriver.red.Marcas
import com.lalocf.wifidriver.red.Medir
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.pow

/** Un aparato visto por donde se pueda: por la red, por su señal de Wi-Fi o por Bluetooth. */
class Presente(val id: String) {
    var equipo: Equipo? = null; var visita: Repetidor.Visita? = null; var azul: Azulado? = null
    /** Lo que se le oye al propio aparato, en dBm. 0: no se alcanza a oír. */
    var wifi = 0; var hace = 0L; var ms: Float? = null
    /** Cómo ha ido cambiando: más de 0, se acerca. */
    var tendencia = 0f; internal val pasado = ArrayDeque<Pair<Long, Float>>()
    val enRed get() = equipo != null || visita != null
    val senal get() = if (wifi < 0) wifi else azul?.senal ?: 0
    /** Metros, muy aproximado; null si solo se sabe que está en la red. */
    val metros: Float? get() { val a = azul?.takeIf { it.hace < 15_000 }?.metros; val w = if (wifi < 0) 10.0.pow((-38 - wifi) / 27.0).coerceIn(.3, 60.0).toFloat() else null; return if (a != null && w != null) (a * 2 + w) / 3 else a ?: w }
    val movimiento get() = when { tendencia > .5f -> "Se acerca"; tendencia < -.5f -> "Se aleja"; senal < 0 && pasado.size > 6 -> "Quieto"; else -> "" }
}

/** Junta lo de la red con lo que se oye en el aire. El mismo aparato por Wi-Fi y por Bluetooth se une si se llama igual o si la persona lo dice. */
object Presencia {
    private val v = LinkedHashMap<String, Presente>()
    private fun limpio(s: String?) = s?.lowercase()?.filter { it.isLetterOrDigit() }?.takeIf { it.length > 3 }
    /** mac de la red → nombre Bluetooth con el que la persona lo unió. La dirección no sirve: cambia cada rato. */
    fun unido(mac: String) = Mem.s("une_$mac")
    fun unir(mac: String, nombre: String?) = Mem.pon("une_$mac", nombre)
    fun nombre(p: Presente): String { val m = p.equipo?.mac ?: p.visita?.mac; return m?.let { Conocidos.etiqueta(it) } ?: p.visita?.nombre?.ifEmpty { null } ?: p.equipo?.nombre ?: p.azul?.nombre ?: if (p.equipo?.ip != null && p.equipo?.ip == Motor.estado.ip?.let { Ip.texto(it.puerta) }) "Router" else p.equipo?.tipo ?: p.equipo?.marca?.substringBefore(' ') ?: p.azul?.let { a -> a.tipo ?: a.marca } ?: "Aparato" }

    /** Con la lista de equipos de la última búsqueda. Se llama seguido, en el hilo principal. */
    fun juntar(c: Context, equipos: List<Equipo>): List<Presente> {
        val t = SystemClock.elapsedRealtime(); val ecos = Oido.leer().associateBy { it.mac.lowercase() }; val azules = Azul.cerca().toMutableList(); val vivos = HashSet<String>()
        fun pon(id: String) = v.getOrPut(id) { Presente(id) }.also { vivos += id }
        Repetidor.visitas.filter { it.dentro }.forEach { x -> pon(x.mac).visita = x }
        equipos.forEach { e -> pon(e.mac.lowercase()).apply { equipo = e; ms = e.ms } }
        // Alguien que habla con el router y no contestó a la búsqueda: así se nota a un colado que se esconde
        ecos.values.filter { it.veces > 3 && it.hace < 60_000 }.forEach { x -> val k = x.mac.lowercase(); if (k !in vivos) pon(k).apply { if (equipo == null) equipo = Equipo("", k).apply { if (!privada) marca = Marcas.de(c, k) } } }
        vivos.toList().forEach { k -> val p = v[k]!!; val x = ecos[k]; p.wifi = if (x != null && x.hace < 45_000) x.senal else 0; p.hace = x?.hace ?: 0
            val quiere = limpio(unido(k)) ?: limpio(p.visita?.nombre) ?: limpio(p.equipo?.nombre) ?: limpio(Conocidos.etiqueta(k)); val a = quiere?.let { q -> azules.firstOrNull { z -> limpio(z.nombre)?.let { n -> n == q || (n.length > 5 && q.length > 5 && (n in q || q in n)) } == true } }; p.azul = a; if (a != null) azules -= a }
        azules.take(24).forEach { a -> pon("b" + a.mac).azul = a }
        v.keys.retainAll(vivos); v.values.forEach { p -> val s = p.senal; if (s < 0) mide(p, t, s.toFloat()) else { p.pasado.clear(); p.tendencia = 0f } }
        return v.values.toList()
    }
    /** Compara los últimos tres segundos con los cinco de antes: un dB suelto no es que se haya movido. */
    private fun mide(p: Presente, t: Long, s: Float) {
        p.pasado.addLast(t to s); while (p.pasado.isNotEmpty() && t - p.pasado.first().first > 9000) p.pasado.removeFirst()
        val a = p.pasado.filter { t - it.first < 3000 }.map { it.second }; val b = p.pasado.filter { t - it.first >= 3000 }.map { it.second }; if (a.size < 2 || b.size < 3) { p.tendencia *= .8f; return }
        val d = (a.average() - b.average()).toFloat(); p.tendencia = if (abs(d) < 2.5f) p.tendencia * .6f else d / 4f
    }
    /** Para oírlos tienen que hablar: se les manda un ping suave a los de la red, solo mientras se mira el radar. */
    fun animar(ips: () -> List<String>, sigue: () -> Boolean) = thread(name = "animar") { while (sigue()) { val l = ips().filter { it.isNotEmpty() }.take(24); for (x in l) { if (!sigue()) break; runCatching { Medir.ping(x, 1, 1, sigue = sigue) }; Thread.sleep(40) }; Thread.sleep(500) } }

    class Sospecha(val puntos: Int, val razones: List<String>)
    /** Qué tan raro es un aparato de tu red. Son pistas, no pruebas. */
    fun sospecha(p: Presente): Sospecha {
        val m = p.equipo?.mac ?: p.visita?.mac ?: return Sospecha(0, emptyList()); if (Conocidos.mio(m) || Conocidos.etiqueta(m) != null || nombre(p) == "Router") return Sospecha(0, emptyList())
        val r = ArrayList<String>(); var n = 0; fun mas(k: Int, s: String) { n += k; r += s }
        if (Conocidos.hayHistoria() && System.currentTimeMillis() / 1000 - Conocidos.visto(m) < 86_400 * 2) mas(3, "Es nuevo en tu red")
        if (p.equipo?.ip == "") mas(2, "Habla con tu router pero no contestó cuando pregunté quién hay")
        if (p.equipo?.nombre == null && p.visita?.nombre.isNullOrEmpty() && p.equipo?.tipo == null) mas(1, "No dice cómo se llama ni qué es")
        if (p.wifi in -110..-78) mas(2, "Su señal llega muy débil, como desde afuera de la casa")
        if (p.equipo?.privada == true) mas(0, "Usa una dirección inventada, como casi todos los celulares")
        return Sospecha(n, r)
    }
}
