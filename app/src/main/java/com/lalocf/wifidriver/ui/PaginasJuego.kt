package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// ------------------------------------------------------------------ Perfiles
/** Los cinco perfiles en una fila, con una pastilla que se desliza hasta el escogido. */
class PerfilesView(c: Context, private val f: (Int) -> Unit) : LinearLayout(c) {
    private val dibujos = listOf(R.drawable.ic_antena, R.drawable.ic_juego, R.drawable.ic_bajar, R.drawable.ic_hoja, R.drawable.ic_luna)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var puesto = Perfil.actual; private var lugar = puesto.toFloat(); private var viaje: ValueAnimator? = null
    init {
        background = placa(Color.PIEZA, dp(20).toFloat()); setPadding(dp(5), dp(5), dp(5), dp(5)); setWillNotDraw(false)
        Perfil.nombres.forEachIndexed { i, n -> addView(c.columna {
            gravity = Gravity.CENTER; tocable(0, 16) { if (i != puesto) f(i) }; contentDescription = "Perfil $n"
            addView(c.icono(dibujos[i], Color.SUAVE, 22), medidas(dp(22), dp(22))); addView(c.texto(n, 12f, Color.SUAVE).apply { maxLines = 1; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }, medidas(JUSTO, JUSTO, arriba = dp(4)))
        }, medidas(0, dp(58), 1f)) }
        pintar()
    }
    fun poner(i: Int) {
        if (i == puesto) return
        puesto = i; pintar(); viaje?.cancel(); val de = lugar
        viaje = ValueAnimator.ofFloat(0f, 1f).apply { duration = 360; interpolator = android.view.animation.OvershootInterpolator(1.1f); addUpdateListener { lugar = de + (i - de) * (it.animatedValue as Float); invalidate() }; start() }
    }
    private fun pintar() { for (i in 0 until childCount) (getChildAt(i) as LinearLayout).let { v -> val si = i == puesto; v.isSelected = si; val col = if (si) Color.VERDE_TINTA else Color.SUAVE; (v.getChildAt(0) as android.widget.ImageView).imageTintList = android.content.res.ColorStateList.valueOf(col); (v.getChildAt(1) as TextView).setTextColor(col); v.isSelected = si } }
    override fun onDraw(cv: Canvas) { val an = (width - dp(10)) / Perfil.nombres.size.toFloat(); val x = dp(5) + an * lugar; p.color = Color.VERDE; cv.drawRoundRect(x, dp(5).toFloat(), x + an, height - dp(5).toFloat(), dp(16).toFloat(), dp(16).toFloat(), p) }
}

// ------------------------------------------------------------------ Escoger apps
/** Todas las apps con un interruptor cada una. */
class VariasApps(c: Context, casa: Anfitrion, titulo: String, nota: String, puesta: (ApplicationInfo) -> Boolean, private val alSalir: () -> Unit = {}, cambiar: (ApplicationInfo, Boolean) -> Unit) : Pagina(c, titulo, casa::cerrar) {
    private val l = c.columna()
    init {
        parrafo(nota, 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); l.addView(c.texto("Buscando tus apps…", 15f, Color.SUAVE))
        thread { val a = Apps.instaladas(c).map { it to Apps.vista(c, it) }.sortedWith(compareByDescending<Pair<ApplicationInfo, AppVista>> { puesta(it.first) }.thenBy { it.second.nombre.lowercase() })
            post { l.vaciar(); l.addView(c.tarjeta { a.forEach { (i, v) -> addView((c.interruptor(v.nombre, "", puesta(i)) { cambiar(i, it) } as LinearLayout).apply { addView(iconoApp(c, v.icono), 0, medidas(dp(32), dp(32), der = dp(14))) }) } }) } }
    }
    override fun alOcultar() = alSalir()
}
/** Escoger una sola. */
class UnaApp(c: Context, casa: Anfitrion, titulo: String, primero: (ApplicationInfo) -> Boolean = { false }, f: (ApplicationInfo, AppVista) -> Unit) : Pagina(c, titulo, casa::cerrar) {
    private val l = c.columna()
    init {
        cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(6))); l.addView(c.texto("Buscando tus apps…", 15f, Color.SUAVE))
        thread { val a = Apps.instaladas(c).map { it to Apps.vista(c, it) }.sortedWith(compareByDescending<Pair<ApplicationInfo, AppVista>> { primero(it.first) }.thenBy { it.second.nombre.lowercase() })
            post { l.vaciar(); l.addView(c.tarjeta { a.forEach { (i, v) -> addView(c.fila { setPadding(dp(16), dp(10), dp(16), dp(10)); minimumHeight = dp(56); addView(iconoApp(c, v.icono), medidas(dp(32), dp(32), der = dp(14))); addView(c.texto(v.nombre, 16f), medidas(0, JUSTO, 1f)); tocable(0, 14) { casa.cerrar(); f(i, v) } }) } }) } }
    }
}

// ------------------------------------------------------------------ Modo juego
class JuegoPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Modo juego", casa, 1000) {
    private val estado = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private val rFila = c.renglon("Tope para que no suba el ping", "—"); private val juegos = c.opcion(R.drawable.ic_juego, "Tus juegos", "…") {
        casa.abrir(VariasApps(c, casa, "Tus juegos", "Android ya dice cuáles son juegos. Marca los que falten y quita los que no quieras.", Juego::es) { i, si -> Juego.marcar(i, si) })
    }
    init {
        cuerpo.addView(estado, medidas(TODO, JUSTO, arriba = dp(10))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(18)))
        tarjeta {
            addView(c.interruptor("Automático", "Cuando un juego empieza a usar el internet, todo lo demás cede. Al salir del juego se quita solo.", Juego.auto) { Juego.auto = it; latido() })
            addView(c.eleccion("Lo que se deja a las demás apps", "Mientras juegas, entre todas se reparten esto.", listOf("Casi nada", "Un poco", "La mitad"), Juego.reparto) { Juego.reparto = it })
            addView(juegos)
        }
        seccion("Fila inteligente")
        tarjeta {
            addView(c.eleccion("Cuidar el ping cuando algo descarga", "Deja libre un poco del internet para que los paquetes no hagan fila en el router. La descarga baja como 10 % y el ping casi no sube.", listOf("Nunca", "Al jugar", "Siempre"), Fila.modo) { Fila.modo = it; latido() })
            addView(rFila)
        }
        cuerpo.addView(c.boton("¿Por dónde juego mejor?") { casa.abrir(CompararPagina(c, casa)) }, medidas(TODO, dp(52), arriba = dp(16)))
        if (Build.VERSION.SDK_INT < 29) parrafo("En Android 9 y anteriores el sistema no dice de qué app es cada conexión, así que esto no puede funcionar solo.", 12, Color.AMBAR)
    }
    override fun latido() {
        val n = Juego.nombre(context); val on = Motor.estado.fase == Fase.EN_LINEA
        estado.text = if (n != null) "Jugando $n" else if (!on) "Conecta el adaptador" else if (Juego.auto || Perfil.actual == Perfil.JUGAR) "Listo para jugar" else "Apagado"; estado.setTextColor(if (n != null) Color.VERDE else Color.TEXTO)
        sub.text = if (n != null) "Lo demás está cediendo." else if (Juego.auto) "Abre tu juego: lo noto en unos segundos." else "Prende Automático o el perfil Jugar."
        rFila.dato.text = if (Fila.activa && Fila.baja > 0) "↓ ${mbps(Fila.baja / 1000f)}  ↑ ${mbps(Fila.sube / 1000f)} Mbps" else if (Fila.modo == Fila.NUNCA) "Apagada" else "En espera"
        val si = Mem.lista("juegoSi").size; juegos.findViewWithTag<TextView>("nota").text = if (si == 0) "Los que Android marca como juegos" else "Los de Android y $si más"
    }
}

// ------------------------------------------------------------------ ¿Por dónde juego mejor?
class CompararPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "¿Por dónde juego mejor?", casa::cerrar) {
    private class Camino(val nombre: String, val red: Network?, val v: ArrayList<Float?> = ArrayList())
    private var juego: Pair<ApplicationInfo, AppVista>? = null; private var turno = 0; private val l = c.columna(); private val hacia = c.texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private val cm = c.getSystemService(ConnectivityManager::class.java); private val pedidas = java.util.concurrent.CopyOnWriteArrayList<ConnectivityManager.NetworkCallback>()
    private val cual = c.opcion(R.drawable.ic_juego, "Juego", "Cualquiera") { casa.abrir(UnaApp(c, casa, "Escoge el juego", Juego::es) { i, v -> juego = i to v; decir(); medir() }) }; private val b: TextView
    private fun decir() { cual.findViewWithTag<TextView>("nota").text = juego?.second?.nombre ?: "Cualquiera" }
    init {
        parrafo("Mide el mismo servidor por el adaptador, por el Wi-Fi del teléfono y por tus datos, por turnos, para que sea parejo.", 4)
        tarjeta(14) { addView(cual) }; cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); cuerpo.addView(hacia, medidas(TODO, JUSTO, arriba = dp(10)))
        b = c.boton("Medir", true) { medir() }; cuerpo.addView(b, medidas(TODO, dp(52), arriba = dp(16))); parrafo("Con los datos gasta menos de 1 MB. Si juegas una partida con el adaptador antes, se mide con el servidor de ese juego.", 12).textSize = 14f
    }
    override fun alOcultar() { turno++; b.text = "Medir"; soltar() }
    private fun soltar() { pedidas.forEach { o -> runCatching { cm.unregisterNetworkCallback(o) } }; pedidas.clear() }

    private fun pedir(t: Int): Network? {
        val listo = CountDownLatch(1); var n: Network? = null
        val o = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(x: Network) { n = x; listo.countDown() }; override fun onUnavailable() { listo.countDown() } }
        val r = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).addTransportType(t).build()
        runCatching { cm.requestNetwork(r, o, 6000); pedidas += o }.onFailure { return null }
        listo.await(7, TimeUnit.SECONDS); return n
    }
    /** El del juego si se conoce y contesta; si no, el centro de datos más cercano. */
    private fun servidor(redes: List<Camino>): Pair<String, String> {
        juego?.let { (i, v) -> Juego.servidor(i.packageName)?.let { s -> if (redes.any { Medir.ping(s, 3, 60, it.red).perdidos < 100 }) return s to "el servidor de ${v.nombre}" } }
        val z = listOf("Querétaro" to "mx-central-1", "Virginia" to "us-east-1", "Oregón" to "us-west-2", "São Paulo" to "sa-east-1").map { (n, z) -> n to "dynamodb.$z.amazonaws.com" }
        val m = z.minByOrNull { (_, h) -> redes.mapNotNull { r -> Sondas.tcp(h, 443, 1500, r.red) }.minOrNull() ?: 9999f }!!; return m.second to "el centro de datos de ${m.first}"
    }
    private fun medir() {
        val yo = ++turno; soltar(); l.vaciar(); b.text = "Buscando tus conexiones…"; hacia.text = ""
        thread(name = "comparar") {
            val v = ArrayList<Camino>(); if (Motor.estado.fase == Fase.EN_LINEA) v += Camino("Adaptador", null)
            pedir(NetworkCapabilities.TRANSPORT_WIFI)?.let { v += Camino("Wi-Fi del teléfono", it) }; if (yo != turno) return@thread
            pedir(NetworkCapabilities.TRANSPORT_CELLULAR)?.let { v += Camino("Datos móviles", it) }; if (yo != turno) return@thread
            if (v.isEmpty()) { post { if (yo == turno) { b.text = "Medir"; hacia.text = "No hay ninguna conexión con internet." } }; return@thread }
            post { if (yo == turno) { b.text = "Midiendo…"; pintar(v, false) } }
            val (h, que) = servidor(v); post { if (yo == turno) hacia.text = "Midiendo hacia $que" }
            repeat(4) { v.forEach { x -> if (yo != turno) return@thread; x.v += Medir.ping(h, 7, 90, x.red) { yo == turno }.v; post { if (yo == turno) pintar(v, false) } } }
            post { if (yo == turno) { b.text = "Medir otra vez"; hacia.text = "Medido hacia $que"; pintar(v, true); soltar() } }
        }
    }
    /** Para jugar pesa más que varíe o que se pierda un paquete que unos milisegundos de ping. */
    private fun nota(p: Ping) = (p.mediana ?: 900f) + p.variacion * 2 + p.perdidos * 8
    private fun pintar(v: List<Camino>, fin: Boolean) {
        l.vaciar(); val r = v.map { it to Ping(it.v) }; val orden = r.sortedBy { nota(it.second) }; val gana = orden.first()
        l.addView(context.tarjeta { r.forEach { (x, p) -> val si = fin && x === gana.first && v.size > 1; addView(context.columna {
            setPadding(dp(18), dp(12), dp(18), dp(12))
            addView(context.fila { addView(context.texto(x.nombre, 16f, if (si) Color.VERDE else Color.TEXTO, true), medidas(0, JUSTO, 1f)); addView(context.texto(if (x.v.isEmpty()) "…" else mseg(p.mediana), 20f, if (x.v.isEmpty()) Color.SUAVE else colorPing(p.mediana), true).apply { fontFeatureSettings = "tnum" }) })
            if (x.v.isNotEmpty()) addView(context.texto("Varía ${mseg(p.variacion)} · se pierde ${"%.0f".format(p.perdidos)} %", 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }, medidas(TODO, JUSTO, arriba = dp(2)))
        }) } })
        if (!fin) return
        val otro = orden.getOrNull(1); val parejo = otro != null && nota(otro.second) - nota(gana.second) < 6
        val t = when { otro == null -> "Solo tienes una conexión para medir. Prende también el Wi-Fi o los datos del teléfono y repite."; parejo -> "Van casi igual. Usa la que no gaste tus datos."; else -> "Juega por: ${gana.first.nombre}." }
        Archivos.guardar(Archivos.OTRO, "¿Por dónde juego mejor?", t, r.map { (x, p) -> x.nombre to "${mseg(p.mediana)}, varía ${mseg(p.variacion)}, se pierde ${"%.0f".format(p.perdidos)} %" } + (juego?.let { listOf("Juego" to it.second.nombre) } ?: emptyList())); l.addView(context.texto(t, 17f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; entrar() }, medidas(TODO, JUSTO, arriba = dp(16)))
        val j = juego ?: return; val k = j.first.packageName; val quiereFuera = gana.first.red != null
        if (otro == null || parejo || Motor.estado.fase != Fase.EN_LINEA || (k in Ajustes.fuera) == quiereFuera) return
        l.addView(context.boton(if (quiereFuera) "Usar el internet del teléfono para ${j.second.nombre}" else "Usar el adaptador para ${j.second.nombre}", true) {
            Ajustes.fuera = if (quiereFuera) Ajustes.fuera + k else Ajustes.fuera - k; DriverService.actual?.rehacerTunel(); Toast.makeText(context, "Listo. Si ya estaba abierto, ciérralo y ábrelo otra vez.", Toast.LENGTH_LONG).show()
        }.apply { textSize = 15f }, medidas(TODO, dp(54), arriba = dp(12)))
        if (gana.first.nombre == "Datos móviles") l.addView(context.texto("Para que salga por tus datos, apaga el Wi-Fi del teléfono: Android siempre prefiere el Wi-Fi.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4), der = dp(4)))
    }
}

// ------------------------------------------------------------------ Sumar dos internet
class SumaPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Sumar dos internet", casa, 1000) {
    private val est = c.renglon("Segundo internet", "—"); private val vel = c.renglon("Pasa por él", "—"); private val tot = c.renglon("En total", "—"); private val aviso = c.texto("", 14f, Color.AMBAR).apply { setLineSpacing(0f, 1.15f) }
    private val apps = c.opcion(R.drawable.ic_apps, "Apps que usan los dos", "…") { casa.abrir(VariasApps(c, casa, "Apps que usan los dos", "Escoge las que descargan: tienda, navegador, gestor de descargas. No pongas juegos ni bancos, porque verían dos direcciones distintas.", { it.packageName in Suma.apps }) { i, si -> Suma.apps = if (si) Suma.apps + i.packageName else Suma.apps - i.packageName }) }
    init {
        parrafo("Usa el adaptador y el internet propio del teléfono al mismo tiempo. Reparte las conexiones entre los dos: una descarga con varias conexiones va más rápido, una sola no.", 4)
        tarjeta(14) {
            addView(c.interruptor("Sumar", "Solo para las apps que escojas abajo.", Suma.encendida) { Suma.encendida = it; latido() })
            addView(c.eleccion("El segundo internet", "Con datos móviles se gasta tu plan.", listOf("Wi-Fi del teléfono", "Datos móviles"), if (Suma.conDatos) 1 else 0) { Suma.conDatos = it == 1; latido() })
            addView(apps)
        }
        tarjeta(12) { addView(est); addView(vel); addView(tot) }; cuerpo.addView(aviso, medidas(TODO, JUSTO, arriba = dp(12), izq = dp(4), der = dp(4)))
        parrafo("Es una función de prueba. Si una app se comporta raro, quítala de la lista.", 12).textSize = 14f
    }
    override fun latido() {
        val on = Motor.estado.fase == Fase.EN_LINEA; apps.findViewWithTag<TextView>("nota").text = Suma.apps.size.let { if (it == 0) "Ninguna todavía" else if (it == 1) "1 app" else "$it apps" }
        est.dato.text = when { !Suma.encendida -> "Apagado"; !on -> "Conecta el adaptador"; Suma.red == null -> "Buscándolo"; else -> "Conectado" }; est.dato.setTextColor(if (Suma.encendida && on && Suma.red != null) Color.BIEN else Color.SUAVE); vel.dato.text = velocidad(Suma.porSegundo); val v = Motor.cuentasSuma(); tot.dato.text = "${tamano(v[0] + v[1])} en ${v[3]} ${if (v[3] == 1L) "conexión" else "conexiones"}"
        aviso.text = when { !Suma.encendida -> ""; Suma.apps.isEmpty() -> "Escoge al menos una app."; on && Suma.red == null && !Suma.conDatos -> "Conecta el Wi-Fi del teléfono a otra red."; Suma.mismoRouter() -> "Las dos conexiones salen por el mismo router, así que comparten el mismo internet y no vas a ganar velocidad. Sirve con dos internet distintos."; else -> "" }
    }
}
