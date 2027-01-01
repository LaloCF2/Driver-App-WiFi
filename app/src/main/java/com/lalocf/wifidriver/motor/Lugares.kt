package com.lalocf.wifidriver.motor

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import org.json.JSONObject

/**
 * Proton según dónde se está. En casa uno rápido; en la casa de un conocido o en la red de una plaza, otro que cuide más. El lugar
 * se sabe por la red y, si es una que no se conoce, por lo que pide para entrar y por la ubicación del teléfono.
 */
object Lugares {
    const val CASA = 0; const val CONOCIDO = 1; const val PUBLICA = 2; const val DATOS = 3
    val NOMBRES = listOf("Mi casa", "Casa de un conocido", "Red pública", "Mis datos")
    const val IGUAL = 0; const val SIN = 1; const val ESTE = 2; const val RAPIDO = 3; const val TURNAR = 4
    val MODOS = listOf("No cambiar nada", "Sin VPN", "Siempre el mismo", "El más rápido", "Irlos turnando")
    /** [tipo]: de cuáles se escoge; -1, de todos. [anuncios] y [rastreo]: lo que quita la propia app mientras se está ahí: 0 como lo tenga la persona, 1 sí, 2 no. */
    data class Plan(val modo: Int, val servidor: Long = 0, val tipo: Int = -1, val cada: Int = 30, val estricta: Boolean = false, val anuncios: Int = 0, val rastreo: Int = 0, val mac: Boolean = false)
    private val DE_FABRICA = listOf(Plan(RAPIDO), Plan(RAPIDO, tipo = Vpn.TODO_JUNTO), Plan(RAPIDO, tipo = Vpn.TODO_JUNTO, anuncios = 1, mac = true), Plan(IGUAL))
    private lateinit var app: Context
    fun iniciar(c: Context) { if (::app.isInitialized) return; app = c.applicationContext; Donde.alCambiar += { revisar() } }

    var encendido get() = Mem.b("lugares", false); set(v) { Mem.pon("lugares", v); puesta = ""; if (v) revisar() else { plan = null; lugar = -1; Filtro.porLugar(0, 0); Motor.avisar() } }
    /** Con las redes nuevas ayuda a saber si se está en casa. No sale del teléfono. */
    var ubicacion get() = Mem.b("lugarGps", false); set(v) { Mem.pon("lugarGps", v); if (v) recordarSitio() }
    fun planDe(l: Int): Plan = runCatching { JSONObject(Mem.s("lugarPlan_$l")!!).let { o -> Plan(o.getInt("m"), o.optLong("s"), o.optInt("t", -1), o.optInt("c", 30), o.optBoolean("e"), o.optInt("a"), o.optInt("r"), o.optBoolean("x")) } }.getOrNull() ?: DE_FABRICA[l]
    fun poner(l: Int, p: Plan) { Mem.pon("lugarPlan_$l", JSONObject().put("m", p.modo).put("s", p.servidor).put("t", p.tipo).put("c", p.cada).put("e", p.estricta).put("a", p.anuncios).put("r", p.rastreo).put("x", p.mac).toString()); if (encendido && lugar == l) { puesta = ""; revisar() } }
    /** Los servidores que le tocan a ese plan. Si no hay del tipo que pide, cualquiera: mejor eso que nada. */
    fun sirven(p: Plan): List<Vpn.Servidor> { val v = Vpn.lista; if (p.modo == ESTE) return v.filter { it.id == p.servidor }.ifEmpty { v }; return if (p.tipo < 0) v else v.filter { it.tipo == p.tipo }.ifEmpty { v } }
    fun faltaTipo(p: Plan) = p.modo in listOf(RAPIDO, TURNAR) && p.tipo >= 0 && Vpn.lista.isNotEmpty() && Vpn.lista.none { it.tipo == p.tipo }
    fun enPalabras(p: Plan): String { val de = if (p.tipo < 0) "" else " de «${Vpn.TIPOS[p.tipo]}»"; return when (p.modo) { SIN -> "Sin VPN"; ESTE -> Vpn.lista.firstOrNull { it.id == p.servidor }?.nombre ?: "Escoge cuál"; RAPIDO -> "El más rápido$de"; TURNAR -> "Cambia cada ${com.lalocf.wifidriver.ui.tiempo(p.cada * 60L)}$de"; else -> "Lo que esté puesto" } + listOfNotNull("sin anuncios".takeIf { p.anuncios == 1 }, "sin rastreo".takeIf { p.rastreo == 1 }, "nada sale sin ella".takeIf { p.estricta && p.modo > SIN }, "otra MAC".takeIf { p.mac }).joinToString("") { " · $it" } }

    // ---- qué es cada red ----
    fun puestoA(red: String): Int? = Mem.n("lugar_$red", -1).takeIf { it >= 0 }
    fun esDe(red: String, l: Int) { Mem.pon("lugar_$red", l); recordarSitio(); if (red == Donde.clave) { puesta = ""; revisar() }; Motor.avisar() }
    fun redes(l: Int) = Mem.p.all.filter { it.key.startsWith("lugar_") && it.value == l }.keys.map { it.substring(6) }
    fun olvidar(red: String) { Mem.p.edit().remove("lugar_$red").remove("sitio_$red").apply(); if (red == Donde.clave) { puesta = ""; revisar() } }
    /** Se entró sin contraseña. Null: Android no lo dice. */
    private fun abierta(): Boolean? = if (Motor.estado.fase == Fase.EN_LINEA) Motor.intento?.second?.isEmpty() else if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { @Suppress("DEPRECATION") app.getSystemService(android.net.wifi.WifiManager::class.java).connectionInfo.currentSecurityType.let { if (it < 0) null else it == 0 || it == 6 } }.getOrNull() else null
    /** Por qué se decidió así, para decírselo a la persona. */
    @Volatile var razon = ""; private set
    private fun cual(red: String): Int {
        puestoA(red)?.let { razon = "Tú la marcaste así."; return it }
        if (red == Donde.DATOS) { razon = "Son los datos de tu teléfono."; return DATOS }
        if (abierta() == true) { razon = "Entra cualquiera: no pide contraseña."; return PUBLICA }
        if (Visitas.de(red.removePrefix("wifi:")) != null) { razon = "La tienes en «De visita»."; return CONOCIDO }
        val m = metros(); if (m != null && m < 120) { razon = "Estás a unos ${m.toInt()} m de tu casa."; return CASA }
        razon = if (m != null) "No es de las tuyas, y tu casa queda a ${if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000)}." else "Pide contraseña y todavía no me dices qué es."; return CONOCIDO
    }

    // ---- ubicación ----
    fun conPermiso() = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    @SuppressLint("MissingPermission") private fun aqui(): Location? { if (!ubicacion || !conPermiso()) return null; val m = app.getSystemService(LocationManager::class.java); return m.allProviders.mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.filter { System.currentTimeMillis() - it.time < 20 * 60_000L && it.accuracy < 200 }.maxByOrNull { it.time } }
    /** El sitio de una red que la persona ya marcó, para reconocer las nuevas de ahí mismo. */
    private fun recordarSitio() { val r = Donde.clave; if (r.isEmpty() || r == Donde.DATOS || puestoA(r) == null) return; aqui()?.let { Mem.pon("sitio_$r", "${it.latitude},${it.longitude}") } }
    private fun metros(): Float? { val a = aqui() ?: return null; return redes(CASA).mapNotNull { r -> Mem.s("sitio_$r")?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }?.let { (x, y) -> FloatArray(1).also { f -> Location.distanceBetween(a.latitude, a.longitude, x, y, f) }[0] } }.minOrNull() }

    // ---- ponerlo ----
    @Volatile var lugar = -1; private set
    /** El plan que manda ahora. Null: nadie manda, vale lo que la persona puso en la VPN. */
    @Volatile var plan: Plan? = null; private set
    private var puesta = ""
    fun revisar() {
        if (!::app.isInitialized || !encendido) return
        val red = Donde.clave; if (red.isEmpty()) return; if (!Donde.conAdaptador && Motor.estado.fase in listOf(Fase.CONECTANDO, Fase.VERIFICANDO, Fase.PIDIENDO_IP, Fase.PERDIDO, Fase.CARGANDO)) return
        // Mientras la VPN se sostiene por el teléfono no se está en otro lugar: el adaptador ya va a regresar
        if (Puente.activo) return
        val k = "$red ${Donde.conAdaptador}"; if (k == puesta) return
        puesta = k; val l = cual(red); val p = planDe(l); val nueva = puestoA(red) == null && red != Donde.DATOS; lugar = l; plan = p; recordarSitio(); Motor.anotar("lugar: ${NOMBRES[l]}, ${enPalabras(p)}"); Filtro.porLugar(p.anuncios, p.rastreo)
        val sirve = Donde.conAdaptador || Vpn.sinAdaptador; val v = sirven(p)
        when (p.modo) {
            SIN -> if (Vpn.puesta) Vpn.apagar()
            ESTE -> if (v.isNotEmpty() && sirve) { if (!Vpn.puesta || Vpn.escogido != v[0].id || !Vpn.lista_) Vpn.encender(v[0].id) }
            RAPIDO, TURNAR -> if (v.isNotEmpty() && sirve) {
                // Primero el que se sabe que va bien, para estar protegido cuanto antes; luego se mide y se pasa al mejor
                val ya = Vpn.conocido(v)!!; if (!Vpn.puesta || Vpn.actual !in v) Vpn.encender(ya.id)
                if (p.modo == RAPIDO && v.size > 1 && Mem.s("vpnMedido")?.split('|')?.let { it[0] == red && System.currentTimeMillis() - (it[1].toLongOrNull() ?: 0) < 6 * 3_600_000L } != true) Motor.enPrincipal { android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (k == puesta) Vpn.alMasRapido(v) }, 6000) }
            }
        }
        if (nueva || l != Mem.n("lugarDicho", -1)) { Mem.pon("lugarDicho", l); val t = if (nueva) "¿Qué red es ${Donde.nombre(red)}?" else "Estás en: ${NOMBRES[l].lowercase()}"; val x = (if (nueva) "La traté como ${NOMBRES[l].lowercase()}. $razon Toca para cambiarlo. " else "") + "Puse: ${enPalabras(p).replaceFirstChar(Char::lowercase)}."; DriverService.actual?.avisar(t, x, "Proton por lugar") ?: FiltroService.actual?.avisar(t, x) }
        Motor.avisar()
    }
    /** En una red pública se entra con una MAC inventada, si así está el plan y a esa red no se le puso otra cosa. */
    fun antesDeEntrar(red: String, sinClave: Boolean) { if (!encendido) return; val l = puestoA("wifi:$red") ?: if (sinClave) PUBLICA else return; if (planDe(l).mac && Presenta.de(red).deSiempre) Presenta.poner(red, Presenta.Red(mac = Presenta.PROPIA)) }
}
