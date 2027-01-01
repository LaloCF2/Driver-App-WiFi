package com.lalocf.wifidriver.motor

import com.lalocf.wifidriver.red.Descarga
import com.lalocf.wifidriver.red.Descargas
import org.json.JSONObject
import java.security.SecureRandom

/** Cómo se presenta el adaptador en cada red: con qué dirección física, con qué IP y con qué nombre. Cada red guarda lo suyo. */
object Presenta {
    const val FABRICA = 0; const val PROPIA = 1; const val NUEVA = 2; const val ESCRITA = 3
    /** [mac]: la de fábrica, una inventada solo para esa red, otra cada vez que entra, o la que se escribió. [cada]: minutos para pedir otra IP; 0, nunca. */
    data class Red(val mac: Int = FABRICA, val macMia: String = "", val nombre: String = NOMBRE, val fija: Boolean = false, val ip: String = "", val prefijo: Int = 24, val puerta: String = "", val dns1: String = "", val dns2: String = "", val cada: Int = 0) {
        val deSiempre get() = this == Red()
        /** Null si se puede usar, o qué le falta. */
        fun falla(): String? = when {
            mac == ESCRITA && bytesMac(macMia) == null -> "La MAC lleva 12 letras y números, como 02:1A:3B:4C:5D:6E."
            fija && !esIp(ip) -> "Escribe una IP, como 10.0.0.104."
            fija && !esIp(puerta) -> "Escribe la puerta de enlace: casi siempre es la dirección del router, como 10.0.0.1."
            fija && prefijo !in 8..30 -> "La máscara va de 8 a 30. En casa es 24."
            fija && numero(ip) ushr (32 - prefijo) != numero(puerta) ushr (32 - prefijo) -> "La IP y la puerta tienen que empezar igual, como 10.0.0.104 y 10.0.0.1."
            fija && ip == puerta -> "Esa dirección es la del router. Escoge otra."
            fija && dns1.isNotEmpty() && !esIp(dns1) || fija && dns2.isNotEmpty() && !esIp(dns2) -> "El DNS lleva cuatro números, como 1.1.1.1."
            else -> null
        }
    }
    const val NOMBRE = "android-usb-wifi"; private val azar = SecureRandom()
    fun esIp(s: String) = Regex("(\\d{1,3})(\\.(\\d{1,3})){3}").matches(s) && s.split('.').all { it.toInt() in 0..255 }
    private fun numero(s: String) = s.split('.').fold(0) { a, x -> a shl 8 or x.toInt() }
    /** En el orden en que viajan por la red. */
    fun entero(s: String) = if (!esIp(s)) 0 else Integer.reverseBytes(numero(s))
    fun bytesMac(s: String): ByteArray? { val x = s.filter { it.isLetterOrDigit() }; if (x.length != 12 || x.any { it.lowercaseChar() !in "0123456789abcdef" }) return null; return x.chunked(2).map { it.toInt(16).toByte() }.toByteArray().takeIf { it[0].toInt() and 1 == 0 && it.any { b -> b.toInt() != 0 } } }
    fun textoMac(b: ByteArray) = b.joinToString(":") { "%02X".format(it) }
    fun inventada(): ByteArray = ByteArray(6).also { azar.nextBytes(it); it[0] = (it[0].toInt() and 0xfc or 2).toByte() }

    fun de(red: String): Red = runCatching { Mem.s("presenta_$red")?.let { s -> JSONObject(s).let { o -> Red(o.optInt("m"), o.optString("x"), o.optString("n", NOMBRE), o.optBoolean("f"), o.optString("i"), o.optInt("p", 24), o.optString("g"), o.optString("d"), o.optString("e"), o.optInt("c")) } } }.getOrNull() ?: Red()
    fun poner(red: String, r: Red) { Mem.pon("presenta_$red", if (r.deSiempre) null else JSONObject().put("m", r.mac).put("x", r.macMia).put("n", r.nombre).put("f", r.fija).put("i", r.ip).put("p", r.prefijo).put("g", r.puerta).put("d", r.dns1).put("e", r.dns2).put("c", r.cada).toString()); Motor.anotar("presentación de $red: MAC ${r.mac}, ${if (r.fija) "IP fija" else "DHCP"}, cada ${r.cada} min") }

    // ---- lo que se le pasa al driver ----
    private val sesion = HashMap<String, ByteArray>(); private var pedida = HashMap<String, ByteArray>()
    /** La inventada para esa red es siempre la misma, para que el router la reconozca. */
    fun macDe(red: String, r: Red = de(red)): ByteArray? = when (r.mac) { PROPIA -> Mem.s("macRed_$red")?.let(::bytesMac) ?: inventada().also { Mem.pon("macRed_$red", textoMac(it)) }; NUEVA -> sesion.getOrPut(red) { inventada() }; ESCRITA -> bytesMac(r.macMia); else -> null }
    /** Antes de entrar a una red. [otra]: con una MAC nueva si así lo tiene puesto. */
    fun mandar(red: String, otra: Boolean) {
        val r = de(red); if (otra && r.mac == NUEVA) sesion.remove(red); val n = ByteArray(6)
        Motor.presentar(macDe(red, r) ?: n, pedida[red] ?: n, r.nombre.toByteArray().let { if (it.size > 32) it.copyOf(32) else it }, if (r.fija && r.falla() == null) intArrayOf(entero(r.ip), r.prefijo, entero(r.puerta), entero(r.dns1.ifEmpty { r.puerta }), entero(r.dns2), 1500) else IntArray(6))
    }
    /** Al momento, en la red de ahora. Corta un par de segundos. */
    fun aplicarYa() { if (Motor.estado.fase == Fase.EN_LINEA) { mandar(Motor.estado.red, false); Motor.reentrar(); desde = System.currentTimeMillis() } }
    /** Le pide al router otra dirección, presentándose como si fuera otro aparato. */
    fun otraIp() { val red = Motor.estado.red; pedida[red] = inventada(); if (de(red).mac == NUEVA) sesion.remove(red); Motor.anotar("se pide otra IP"); aplicarYa() }
    fun otraMac() { val red = Motor.estado.red; val r = de(red); when (r.mac) { PROPIA -> Mem.pon("macRed_$red", textoMac(inventada())); NUEVA -> sesion.remove(red); else -> { poner(red, r.copy(mac = PROPIA)); Mem.pon("macRed_$red", textoMac(inventada())) } }; Motor.anotar("se cambia la MAC"); aplicarYa() }
    fun olvidar(red: String) { Mem.pon("presenta_$red", null as String?); Mem.pon("macRed_$red", null as String?); sesion.remove(red); pedida.remove(red) }

    // ---- cambiarla cada cierto tiempo ----
    private var desde = 0L; var repetida = false; private set
    fun alConectar() { desde = System.currentTimeMillis(); repetida = false }
    fun falta(): Long { val c = de(Motor.estado.red).cada; return if (c == 0) -1 else ((desde + c * 60_000L - System.currentTimeMillis()) / 1000).coerceAtLeast(0) }
    /** Cada minuto. Espera a que no se esté usando, para no cortar nada a la mitad. */
    fun minuto() {
        val e = Motor.estado; if (e.fase != Fase.EN_LINEA) return; val r = de(e.red)
        if (r.fija && !repetida && Motor.informacion()["ip_repetida"] == "1") { repetida = true; Diario.anotar(Diario.AVISO, "Otro aparato ya usa la IP ${r.ip} en ${e.red}."); DriverService.actual?.avisar("Otro aparato usa tu misma IP", "Las dos conexiones van a fallar. Cambia ${r.ip} por otra en los ajustes de ${e.red}.") }
        if (r.fija || r.cada == 0 || System.currentTimeMillis() - desde < r.cada * 60_000L || Caja.candado || Juego.jugando != null || Afinador.corriendo || MejorRed.corriendo || Repetidor.pedido || e.bajadaPs + e.subidaPs > 40_000 || Descargas.lista.any { it.estado == Descarga.Estado.BAJANDO }) return
        otraIp(); Diario.anotar(Diario.ARREGLO, "Cambié la IP del adaptador en ${e.red}, como lo pediste.")
    }
}
