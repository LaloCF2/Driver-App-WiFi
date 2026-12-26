package com.lalocf.wifidriver.motor

import android.content.Context
import android.content.SharedPreferences

/** Lo que la persona escoge. Se lee en cualquier hilo. */
object Ajustes {
    private lateinit var p: SharedPreferences
    fun iniciar(c: Context) { if (!::p.isInitialized) { p = c.applicationContext.getSharedPreferences("ajustes", Context.MODE_PRIVATE); Mem.iniciar(c); Afinador.recuperar() } }

    private fun n(k: String, d: Int) = p.getInt(k, d)
    private fun pon(k: String, v: Int) = p.edit().putInt(k, v).apply()
    private fun b(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun pon(k: String, v: Boolean) = p.edit().putBoolean(k, v).apply()

    // Se aplican al arrancar el adaptador
    var solo20 get() = b("solo20", false); set(v) = pon("solo20", v)
    var generacion get() = n("generacion", 0); set(v) = pon("generacion", v)
    var recorte get() = n("recorte", 0); set(v) = pon("recorte", v)
    var macAleatoria get() = b("mac", false); set(v) = pon("mac", v)
    // Se aplican al momento
    var banda get() = n("banda", 0); set(v) = pon("banda", v)
    var ahorro get() = b("ahorro", false); set(v) = pon("ahorro", v)
    var prioridad get() = b("prioridad", true); set(v) = pon("prioridad", v)
    /** Punto de acceso fijado, "aa:bb:cc:dd:ee:ff". */
    var fijo: String? get() = p.getString("fijo", null); set(v) = p.edit().putString("fijo", v).apply()
    // Rehacen la VPN sin soltar el Wi-Fi
    /** 0: los del router. */
    var dns get() = n("dns", 0); set(v) = pon("dns", v)
    var dnsPropio: String get() = p.getString("dnsPropio", "") ?: ""; set(v) = p.edit().putString("dnsPropio", v).apply()
    /** 0: el que diga el router. */
    var mtu get() = n("mtu", 0); set(v) = pon("mtu", v)
    var fuera: Set<String> get() = p.getStringSet("fuera", emptySet())?.toSet() ?: emptySet(); set(v) = p.edit().putStringSet("fuera", v).apply()
    var ipv6 get() = b("ipv6", true); set(v) = pon("ipv6", v)
    // Solo de la app
    var velocidadEnAviso get() = b("aviso", true); set(v) = pon("aviso", v)
    var avisarEquipos get() = b("avisarEquipos", true); set(v) = pon("avisarEquipos", v)
    /** El dibujo de Conexión en volumen. */
    var vista3d get() = b("vista3d", false); set(v) = pon("vista3d", v)
    /** Los ajustes de antes mientras el afinador prueba otros. */
    var afinando: String? get() = p.getString("afinando", null); set(v) = p.edit().putString("afinando", v).apply()
    var hostPing: String get() = p.getString("hostPing", "") ?: ""; set(v) = p.edit().putString("hostPing", v).apply()
    var pruebas: String get() = p.getString("pruebas", "[]") ?: "[]"; set(v) = p.edit().putString("pruebas", v).apply()

    class Dns(val nombre: String, val a: String, val b: String, val nota: String)
    val listaDns = listOf(
        Dns("Del router", "", "", "Los que da tu proveedor"),
        Dns("Cloudflare", "1.1.1.1", "1.0.0.1", "Rápido y sin guardar historial"),
        Dns("Google", "8.8.8.8", "8.8.4.4", "Muy estable"),
        Dns("Quad9", "9.9.9.9", "149.112.112.112", "Bloquea sitios peligrosos"),
        Dns("AdGuard", "94.140.14.14", "94.140.15.15", "Bloquea anuncios y rastreadores"),
        Dns("Personalizado", "", "", "Escribe los tuyos"),
    )
    /** Vacía si se usan los del router. */
    fun dnsElegidos(): List<String> = when (dns) {
        0 -> emptyList()
        listaDns.lastIndex -> dnsPropio.split(',', ' ').map { it.trim() }.filter { esIp(it) }.take(2)
        else -> listaDns.getOrNull(dns)?.let { listOf(it.a, it.b) } ?: emptyList()
    }
    fun esIp(s: String) = s.split('.').let { q -> q.size == 4 && q.all { x -> x.isNotEmpty() && x.length <= 3 && x.all(Char::isDigit) && x.toInt() in 0..255 } }

    /** Lo que solo cambia al reiniciar el adaptador. Sirve para saber si hay algo pendiente. */
    fun firma() = "$solo20 $generacion $recorte $macAleatoria"
    @Volatile var firmaPuesta: String? = null
    fun pendiente() = firmaPuesta != null && firmaPuesta != firma()

    fun aplicar() {
        val f = ByteArray(6); (fijo ?: Punto.elegido())?.split(':')?.forEachIndexed { i, x -> if (i < 6) f[i] = x.toInt(16).toByte() }
        Motor.opciones(intArrayOf(banda, if (solo20) 1 else 0, generacion, recorte, if (macAleatoria) 1 else 0, if (Pila.duerme ?: Perfil.ahorro) 1 else 0, if (Perfil.prioridad) 1 else 0, if (ipv6) 1 else 0), f)
    }
}
