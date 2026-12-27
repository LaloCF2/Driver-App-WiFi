package com.lalocf.wifidriver.motor

import com.lalocf.wifidriver.red.Resultado
import org.json.JSONObject

/**
 * Las redes de casas ajenas a las que te dejaron entrar. Cada una guarda cómo le va mejor al adaptador ahí; al llegar se
 * pone solo y al irse regresa lo tuyo. En una visita la app no vigila quién más está conectado: no es tu red.
 */
object Visitas {
    class Casa(val red: String, val lugar: String, val nota: String, val dns: Int, val mtu: Int, val perfil: Int, val ipv6: Boolean, val veces: Int, val ultima: Long, val mejor: Float, val ping: Float) {
        fun json(): JSONObject = JSONObject().put("l", lugar).put("n", nota).put("d", dns).put("m", mtu).put("p", perfil).put("i", ipv6).put("v", veces).put("t", ultima).put("b", mejor.toDouble()).put("g", ping.toDouble())
        fun con(lugar: String = this.lugar, nota: String = this.nota, dns: Int = this.dns, mtu: Int = this.mtu, perfil: Int = this.perfil, ipv6: Boolean = this.ipv6, veces: Int = this.veces, ultima: Long = this.ultima, mejor: Float = this.mejor, ping: Float = this.ping) = Casa(red, lugar, nota, dns, mtu, perfil, ipv6, veces, ultima, mejor, ping)
    }
    private fun todo() = runCatching { JSONObject(Mem.s("visitas") ?: "{}") }.getOrDefault(JSONObject())
    private fun de(red: String, o: JSONObject) = Casa(red, o.optString("l"), o.optString("n"), o.optInt("d"), o.optInt("m"), o.optInt("p"), o.optBoolean("i", true), o.optInt("v"), o.optLong("t"), o.optDouble("b", 0.0).toFloat(), o.optDouble("g", 0.0).toFloat())
    fun todas(): List<Casa> = todo().let { o -> o.keys().asSequence().map { de(it, o.getJSONObject(it)) }.sortedByDescending { it.ultima }.toList() }
    fun de(red: String): Casa? = todo().optJSONObject(red)?.let { de(red, it) }
    fun poner(c: Casa) = Mem.pon("visitas", todo().put(c.red, c.json()).toString())
    fun quitar(red: String) { Mem.pon("visitas", todo().apply { remove(red) }.toString()); if (puesta == red) irse() }
    /** La red de visita en la que se está ahora, con sus ajustes puestos. */
    var puesta: String? get() = Mem.s("visitaPuesta"); private set(v) = Mem.pon("visitaPuesta", v)
    fun enVisita() = puesta != null && puesta == Motor.estado.red
    /** Una casa nueva empieza con los ajustes neutros: lo tuyo puede no servir ahí. */
    fun nueva(red: String, lugar: String, nota: String) = Casa(red, lugar, nota, 0, 0, Perfil.NORMAL, true, 0, System.currentTimeMillis(), 0f, 0f)

    /** Al entrar a una red, antes de que se arme la VPN. */
    fun alConectar(red: String) {
        val c = de(red); if (puesta != null && puesta != red) irse(); if (c == null) return
        poner(c.con(veces = c.veces + if (puesta == red) 0 else 1, ultima = System.currentTimeMillis())); if (puesta == red) return
        Mem.pon("visitaMia", JSONObject().put("d", Ajustes.dns).put("m", Ajustes.mtu).put("p", Perfil.actual).put("i", Ajustes.ipv6).toString()); puesta = red; aplicar(c)
        Diario.anotar(Diario.AVISO, "Estás de visita en ${c.lugar}: puse los ajustes de ahí.")
    }
    private fun aplicar(c: Casa) { Ajustes.dns = c.dns; Ajustes.mtu = c.mtu; Ajustes.ipv6 = c.ipv6; if (Perfil.actual != c.perfil) Perfil.actual = c.perfil else Ajustes.aplicar() }
    /** Cambió algo de la casa en la que se está. */
    fun refrescar(c: Casa) { poner(c); if (puesta == c.red) { aplicar(c); DriverService.actual?.rehacerTunel() } }
    /** Regresa lo de la persona. */
    fun irse() { if (puesta == null) return; val lugar = puesta; puesta = null; runCatching { JSONObject(Mem.s("visitaMia") ?: return) }.getOrNull()?.let { o -> Ajustes.dns = o.optInt("d"); Ajustes.mtu = o.optInt("m"); Ajustes.ipv6 = o.optBoolean("i", true); if (Perfil.actual != o.optInt("p")) Perfil.actual = o.optInt("p") else Ajustes.aplicar() }; Mem.pon("visitaMia", null as String?); Motor.anotar("se acabó la visita en $lugar: ajustes de siempre") }
    /** Una prueba de velocidad en esa casa. */
    fun prueba(r: Resultado) { val red = r.red.substringAfter("Adaptador · ", ""); val c = de(red) ?: return; poner(c.con(mejor = maxOf(c.mejor, r.bajada), ping = if (c.ping <= 0) r.ping else minOf(c.ping, r.ping))) }
}

/** Un aparato de tu repetidor va primero: mientras use la red, los demás se reparten lo que quede. */
object Prioridad {
    /** La dirección física del escogido; vacía si nadie. */
    var mac: String get() = Mem.s("repPrimero") ?: ""; set(v) { Mem.pon("repPrimero", v.ifEmpty { null }); mandar() }
    /** Qué tanto se deja a los demás: 0 casi nada, 1 un poco, 2 la mitad. */
    var deja get() = Mem.n("repDeja", 1); set(v) { Mem.pon("repDeja", v); mandar() }
    private fun resto() = when (deja) { 0 -> 800; 2 -> Capacidad.baja / 2; else -> (Capacidad.baja * .2f).toInt().coerceAtLeast(1500) }
    private var puesto = ""
    fun mandar() { val m = mac; val k = "$m ${resto()}"; puesto = k; Motor.primero(m, resto()); Juego.segundo() }
    /** Cada segundo con el repetidor encendido: lo que da el internet cambia, y lo que se deja también. */
    fun revisar() { if (mac.isNotEmpty() && puesto != "$mac ${resto()}") mandar() }
    val cediendo get() = mac.isNotEmpty() && Repetidor.encendido && Motor.ceden()
    fun tope() = resto()
}
