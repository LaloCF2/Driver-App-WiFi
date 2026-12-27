package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.BuildConfig
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.PorQr
import kotlin.concurrent.thread

// ------------------------------------------------------------------ Pasar la configuración con códigos QR
@SuppressLint("SetTextI18n", "ViewConstructor")
class PasarPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Pasar mi configuración", casa::cerrar) {
    private var claves = false; private val todo = c.columna(); private var partes: List<Array<BooleanArray>> = emptyList(); private var va = 0; private var viva = false; private var qr: QrView? = null; private var cual: TextView? = null
    init { cuerpo.addView(todo, medidas(TODO, JUSTO)); inicio() }
    private fun inicio() { val c = context; parar(); todo.vaciar()
        todo.addView(c.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(18), 0, dp(6)); addView(c.icono(R.drawable.ic_qr, Color.VERDE, 68), medidas(dp(68), dp(68))); addView(c.texto("De tu teléfono a tu tablet, por la cámara", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(14))); addView(c.texto("Pasa ajustes, colores, reglas, horarios, perfiles, topes de apps y nombres de equipos. No hace falta internet ni estar en la misma red.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(6))) })
        todo.addView(c.boton("Mostrar mis códigos", true) { mostrar() }, medidas(TODO, dp(54), arriba = dp(18))); todo.addView(c.boton("Leer los del otro") { leer() }, medidas(TODO, dp(54), arriba = dp(10)))
        todo.addView(c.tarjeta { addView(c.interruptor("Pasar también las contraseñas del Wi-Fi", "Quien grabe la pantalla se las puede llevar. Préndelo solo si nadie más está viendo.", claves) { claves = it }) }, medidas(TODO, JUSTO, arriba = dp(16)))
        todo.addView(c.tarjeta { addView(c.opcion(R.drawable.ic_dos, "Tenerlos siempre iguales", "Si los dos están en la misma red se sincronizan solos") { casa.abrir(ParejaPagina(c, casa)) }) }, medidas(TODO, JUSTO, arriba = dp(10)))
        todo.addView(c.nota("El otro guarda un punto de regreso antes de ponerla, por si no te gusta. Los mapas y tu historial no caben aquí: para eso usa la Copia completa."), medidas(TODO, JUSTO, arriba = dp(14), izq = dp(4), der = dp(4))); todo.enCascada()
    }
    private fun mostrar() { val c = context; todo.vaciar(); todo.addView(c.nota("Haciendo los códigos…"), medidas(TODO, JUSTO, arriba = dp(30))); val app = c.applicationContext; val k = claves
        thread { val t = runCatching { PorQr.partir(PorQr.lleva(app, k)) }.onFailure { Motor.anotar("por QR: $it") }.getOrDefault(emptyList()); val m = t.mapNotNull { Qr.hacer(it.toByteArray()) }; if (BuildConfig.DEBUG) comprobar(t, m)
            post { if (m.isEmpty() || m.size != t.size) { Toast.makeText(context, "No se pudieron hacer los códigos", Toast.LENGTH_LONG).show(); inicio(); return@post }; partes = m; va = 0; todo.vaciar()
                val q = QrView(context, m[0]).apply { contentDescription = "Código 1 de ${m.size}" }; qr = q; cual = context.texto("", 16f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }; todo.addView(q, medidas(TODO, JUSTO, arriba = dp(10))); todo.addView(cual, medidas(TODO, JUSTO, arriba = dp(12)))
                todo.addView(context.texto("En el otro abre esta misma pantalla, toca «Leer los del otro» y apúntale a estos códigos hasta que termine.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(6))); todo.addView(context.boton("Ya terminó") { inicio() }, medidas(TODO, dp(52), arriba = dp(18))); brillo(true); viva = true; removeCallbacks(pasa); post(pasa) } }
    }
    private val pasa = object : Runnable { override fun run() { if (!viva || partes.isEmpty()) return; qr?.poner(partes[va]); cual?.text = "${va + 1} de ${partes.size}"; va = (va + 1) % partes.size; postDelayed(this, 300) } }
    /** Con la pantalla al máximo la cámara del otro los lee a la primera. */
    private fun brillo(si: Boolean) { (context as? android.app.Activity)?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = if (si) 1f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }; keepScreenOn = si }
    private fun parar() { viva = false; removeCallbacks(pasa); brillo(false); partes = emptyList(); qr = null }
    override fun alOcultar() { if (viva) { viva = false; removeCallbacks(pasa); brillo(false) } }
    override fun alMostrar() { if (partes.isNotEmpty() && !viva) { viva = true; brillo(true); post(pasa) } }
    private fun leer() { val j = PorQr.Junta(); casa.abrir(LectorQrPagina(context, casa, seguido = { s -> if (!j.mete(s)) "Ese código no es de la otra app" else { val o = j.lista(); if (o != null) { casa.cerrar(); confirma(o); null } else "Llevo ${j.van} de ${j.total}" + (if (j.faltan.size in 1..3) ", me falta el ${j.faltan.joinToString(" y el ") { "${it + 1}" }}" else "") } })) }
    private fun confirma(o: org.json.JSONObject) = Hoja(context, "Llegó completa") { h -> addView(context.texto("De ${o.optString("de", "otro aparato")}: ${PorQr.resumen(o)}.", 16f).apply { setLineSpacing(0f, 1.2f) }, medidas(TODO, JUSTO, arriba = dp(8))); addView(context.nota("Tus ajustes de aquí se cambian por esos. Antes guardo cómo están, en Punto de regreso."), medidas(TODO, JUSTO, arriba = dp(10)))
        addView(context.boton("Ponerla", true) { h.dismiss(); val r = runCatching { PorQr.trae(context.applicationContext, o) }.onFailure { Motor.anotar("por QR: $it") }; Toast.makeText(context, if (r.isSuccess) "Listo, ya quedó igual" else "Venía dañada y no se puso completa", Toast.LENGTH_LONG).show(); casa.repintar() }, medidas(TODO, dp(52), arriba = dp(16))); addView(context.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) }
    /** Solo en la compilación de prueba: lee cada código con el mismo lector de la cámara y lo vuelve a armar. */
    private fun comprobar(t: List<String>, m: List<Array<BooleanArray>>) = runCatching {
        val j = PorQr.Junta(); var bien = 0; m.zip(t).shuffled().forEach { (x, s) -> val k = 4; val n = (x.size + 8) * k; val px = IntArray(n * n) { i -> val f = i / n / k - 4; val c = i % n / k - 4; if (f in x.indices && c in x.indices && x[f][c]) 0xFF000000.toInt() else -1 }
            val r = com.google.zxing.MultiFormatReader().decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(n, n, px))), mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)).text; if (r == s && j.mete(r)) bien++ }
        Motor.anotar("por QR: $bien de ${t.size} códigos leídos, ${if (j.lista()?.toString() == PorQr.lleva(context.applicationContext, claves).toString()) "ida y vuelta bien" else "no quedó igual"}")
    }.onFailure { Motor.anotar("por QR: $it") }
}

// ------------------------------------------------------------------ Glosario
/** [ahora]: cuánto vale eso en este momento, si se puede saber. [lleva]: la herramienta donde se ve. */
class Termino(val nombre: String, val facil: String, val mas: String = "", val otros: String = "", val lleva: String = "", val ahora: () -> String? = { null })
object Glosario {
    private fun e() = Motor.estado.takeIf { it.fase == Fase.EN_LINEA }
    private fun i(k: String) = if (e() == null) null else Motor.informacion()[k]?.takeIf { it.isNotEmpty() }
    val GRUPOS: List<Pair<String, List<Termino>>> = listOf(
        "Velocidad" to listOf(
            Termino("Mbps", "Qué tan rápido baja o sube tu internet: millones de bits por segundo.", "Para saber cuánto baja de un archivo, divide entre 8: con 40 Mbps bajan unos 5 MB cada segundo.", "megas velocidad", "Prueba de velocidad") { e()?.let { "${mbps(it.bajadaPs * 8 / 1e6f)} Mbps bajando ahora" } },
            Termino("MB y GB", "Lo que pesan los archivos y lo que te cuenta tu paquete.", "Un GB son mil MB. Una hora de video en HD gasta entre 1 y 3 GB.", "gigas datos paquete", "Tu paquete") { Consumo.dia(java.time.LocalDate.now().toEpochDay()).let { "Hoy llevas ${tamano(it.first + it.second)}" } },
            Termino("Bajada y subida", "Bajada es lo que llega a tu teléfono; subida, lo que mandas.", "Ver videos usa la bajada. Hacer un en vivo o mandar un video usa la subida.", "download upload"),
            Termino("Enlace", "A qué velocidad se hablan el adaptador y tu módem por el aire.", "No es la velocidad de tu internet: de verdad pasa como la mitad de lo que dice. Si es mucho mayor que lo que contrataste, el Wi-Fi no es el problema.", "link velocidad negociada", "Toda la información") { e()?.enlace?.ifEmpty { null } },
            Termino("Tope o límite", "Cuando la compañía no deja pasar más de cierta velocidad.", "Se nota porque la gráfica se queda en línea recta. Lo pone la compañía y la app no lo puede quitar.", "bait limite velocidad", "¿Por qué va lento?") { Paquete.promete.let { if (it > 0) "Te prometen ${mbps(it)} Mbps" else null } }),
        "Ping y juegos" to listOf(
            Termino("Ping", "Lo que tarda un mensaje en ir y regresar.", "Para jugar importa más que la velocidad. Abajo de 60 ms se siente bien; arriba de 130 ya se nota el retraso.", "latencia lag ms", "Ping en vivo") { Grabacion.ping.let { if (it.isNaN() || e() == null) null else "El último: ${mseg(it)}" } },
            Termino("Variación o jitter", "Qué tanto cambia el ping de un momento a otro.", "Un ping parejo de 80 se juega mejor que uno que brinca entre 30 y 200.", "jitter brincos", "¿Por qué brinca el ping?"),
            Termino("Paquetes perdidos", "Mensajes que salieron y nunca llegaron.", "Hacen que tu personaje se teletransporte o que la llamada se corte. Si se pierden antes del módem, es el Wi-Fi; si se pierden después, es la compañía.", "packet loss", "Ping en vivo"),
            Termino("Ping parejo", "Un truco de la app para que el módem no se duerma entre paquete y paquete.", "Manda un paquete diminuto a cada rato. Gasta unos ${PingParejo.MB_HORA} MB por hora.", "keep alive", "¿Por qué brinca el ping?") { if (e() == null) null else if (PingParejo.activo) "Encendido ahora" else "Apagado ahora" },
            Termino("Fila", "Los paquetes formados esperando salir cuando algo usa todo el internet.", "Por eso sube el ping cuando alguien descarga. El modo juego deja un poco libre para que no se forme.", "bufferbloat cola", "Modo juego") { if (e() == null) null else if (Fila.activa) "La app la está cuidando" else null }),
        "La señal" to listOf(
            Termino("dBm", "Con qué fuerza llega la señal. Siempre es negativo: más cerca de cero es mejor.", "-50 es excelente, -65 es buena, -75 ya va justa y con -85 casi no conecta.", "señal fuerza potencia", "Señal en vivo") { e()?.senal?.takeIf { it < 0 }?.let { "$it dBm" } },
            Termino("Canal", "El carril por el que hablan tu módem y el adaptador.", "En 2.4 GHz solo el 1, el 6 y el 11 no se enciman. Si tus vecinos usan el mismo que tú, se estorban.", "channel", "20 o 40 MHz") { e()?.let { "Estás en el ${canalDe(it.frecuencia)}" } },
            Termino("20 y 40 MHz", "Qué tan ancho es el carril.", "Con 40 cabe el doble, pero estorba más a los vecinos. Lo decide el módem.", "ancho de canal bandwidth", "20 o 40 MHz") { e()?.ancho?.takeIf { it > 0 }?.let { "Vas en $it MHz" } },
            Termino("2.4 y 5 GHz", "Las dos bandas del Wi-Fi.", "2.4 llega más lejos y atraviesa mejor las paredes; 5 es más rápida pero de cerca. Tu adaptador usa 2.4.", "banda frecuencia") { e()?.let { if (it.frecuencia > 3000) "Estás en 5 GHz" else "Estás en 2.4 GHz" } },
            Termino("WiFi 4, 5 y 6", "Las generaciones del Wi-Fi, de la más vieja a la más nueva.", "WiFi 6 manda más por el mismo aire y aguanta mejor cuando hay muchos aparatos.", "802.11n ac ax generacion", "Toda la información") { e()?.generacion?.takeIf { it > 0 }?.let { "Vas en WiFi $it" } },
            Termino("AX300", "La clase de tu adaptador: WiFi 6 con una antena de datos.", "Su tope en el papel son 287 Mbps. En la vida real pasa como la mitad.", "aic8800 adaptador"),
            Termino("Canal ocupado", "Qué parte del tiempo hay alguien hablando en tu canal.", "Arriba de 60 % ya toca esperar turno y todo se siente lento.", "saturado", "20 o 40 MHz") { i("ocupado")?.toIntOrNull()?.takeIf { it >= 0 }?.let { "$it % ahora" } }),
        "Tu red" to listOf(
            Termino("Módem y router", "El módem trae el internet a tu casa; el router lo reparte por Wi-Fi.", "Casi siempre vienen juntos en un solo aparato, como tu módem portátil.", "modem ruteador", "Tu módem") { e()?.red },
            Termino("SSID", "El nombre de una red Wi-Fi.", otros = "nombre red") { e()?.red },
            Termino("Dirección IP", "El número de cada aparato en la red, como el número de una casa.", "Las que empiezan con 192.168 solo existen dentro de tu red.", "ipv4", "Toda la información") { e()?.ip?.let { Ip.texto(it.direccion) } },
            Termino("IPv6", "La forma nueva de numerar aparatos, porque los números viejos se acabaron.", "Si tu compañía la da y sirve, la app la usa sola.", "") { if (e() == null) null else if (Motor.estado.ip6 != null) "Tu red sí la da" else "Tu red no la da" },
            Termino("Dirección MAC", "El número de fábrica de cada antena.", "Sirve para reconocer o bloquear un aparato aunque cambie de IP. Muchos teléfonos usan una al azar.", "fisica", "Equipos en tu red"),
            Termino("Puerta de enlace", "La dirección de tu módem dentro de la red.", "Si la escribes en el navegador, sale la página de tu módem.", "gateway router", "Toda la información") { e()?.ip?.let { Ip.texto(it.puerta) } },
            Termino("DNS", "La agenda que convierte google.com en un número.", "Si es lenta, las páginas tardan en empezar a abrir aunque después bajen rápido.", "nombres servidor", "DNS más rápido") { if (e() == null) null else Ajustes.dnsElegidos().firstOrNull() ?: Motor.estado.ip?.let { Ip.texto(it.dns1) } },
            Termino("DHCP", "Quien reparte las direcciones IP al conectarse.", "Lo hace tu módem. Cuando la app dice «Pidiendo una dirección», le está hablando a él.", ""),
            Termino("MTU", "El tamaño del paquete más grande que cabe por la red.", "Casi nunca hay que moverle. Si algunas páginas no abren y otras sí, bajarlo a veces ayuda.", "tamaño paquete") { e()?.ip?.let { "${if (Ajustes.mtu > 0) Ajustes.mtu else it.mtu}" } },
            Termino("Repetidor", "Un aparato que recibe el Wi-Fi y lo vuelve a repartir más lejos.", "Tu adaptador puede hacerlo. Con una sola antena la velocidad se parte más o menos a la mitad.", "extensor hotspot", "Repetidor") { if (Repetidor.encendido) "Encendido: «${Repetidor.nombreEnUso}»" else null }),
        "Seguridad" to listOf(
            Termino("WPA2 y WPA3", "La cerradura de tu Wi-Fi.", "WPA3 es la más nueva. WPA2 con una buena clave sigue siendo segura; WEP ya no lo es.", "cifrado contraseña seguridad", "¿Mi red es la de siempre?") { e()?.let { x -> val b = Motor.informacion()["bssid"]; x.antenas.firstOrNull { it.bssid == b }?.seguridad?.name?.let(Vigilante::nombre) } },
            Termino("VPN", "Un túnel por el que pasa todo tu internet.", "La app usa esa función de Android para darle el internet del adaptador a las demás apps: por eso sale la llavecita arriba. No manda tus datos a ningún otro lado.", "llave tunel"),
            Termino("Red gemela", "Una red falsa con el mismo nombre que la tuya, para robar claves.", "La app compara la de siempre con la que encuentra y te avisa si algo no cuadra.", "evil twin falsa", "¿Mi red es la de siempre?"),
            Termino("Filtro MAC", "Una lista en tu módem que dice quién puede entrar y quién no.", "Es la forma de sacar a alguien de tu red: se pone en la página del módem.", "bloquear", "Equipos en tu red"),
            Termino("Portal cautivo", "La página que sale en hoteles y plazas antes de dejarte navegar.", otros = "hotel plaza iniciar sesion", lleva = "Entrar a una red pública")))
    val TODOS = GRUPOS.flatMap { it.second }
}
@SuppressLint("SetTextI18n", "ViewConstructor")
class GlosarioPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Glosario", casa::cerrar) {
    private val campo = c.campo("Buscar una palabra"); private val l = c.columna(); private var abierto = ""
    init { cuerpo.isFocusableInTouchMode = true; cuerpo.addView(campo, medidas(TODO, JUSTO, arriba = dp(2))); cuerpo.addView(l, medidas(TODO, JUSTO)); pintar()
        campo.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun afterTextChanged(s: android.text.Editable?) = pintar() }) }
    private fun sin(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
    private fun pintar() { l.vaciar(); val q = sin(campo.text.toString().trim()); var hay = false
        Glosario.GRUPOS.forEach { (g, v) -> val x = v.filter { q.isEmpty() || q in sin("${it.nombre} ${it.otros} ${it.facil}") }; if (x.isEmpty()) return@forEach; hay = true
            l.addView(context.texto(g, 16f, Color.TEXTO, true).apply { encabezado() }, medidas(TODO, JUSTO, arriba = dp(22), abajo = dp(10), izq = dp(4))); l.addView(context.tarjeta { x.forEach { t -> addView(termino(t, x.size == 1 && q.isNotEmpty())) } }) }
        if (!hay) l.addView(context.nota("Esa palabra no está. Prueba con otra, por ejemplo «ping», «canal» o «DNS».").apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(30))) }
    private fun termino(t: Termino, ya: Boolean) = context.columna {
        setPadding(dp(18), dp(12), dp(18), dp(12)); addView(context.texto(t.nombre, 16f, Color.TEXTO, true)); addView(context.texto(t.facil, 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.16f) }, medidas(TODO, JUSTO, arriba = dp(2)))
        val m = context.columna { visibility = GONE }; addView(m, medidas(TODO, JUSTO))
        fun abre() { if (m.childCount == 0) { if (t.mas.isNotEmpty()) m.addView(context.texto(t.mas, 15f).apply { setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(8))); runCatching { t.ahora() }.getOrNull()?.let { s -> m.addView(context.texto(s, 15f, Color.VERDE, true), medidas(TODO, JUSTO, arriba = dp(8))) }; if (t.lleva.isNotEmpty()) m.addView(context.enlace(t.lleva) { val h = HerramientasSeccion(context, casa); if (t.lleva == "Prueba de velocidad") Toast.makeText(context, "Está abajo, en la pestaña Velocidad", Toast.LENGTH_SHORT).show() else h.una(t.lleva)?.abre?.invoke() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(0, 0, dp(14), 0) }, medidas(JUSTO, JUSTO)) }
            val si = m.visibility == GONE; m.visibility = if (si) VISIBLE else GONE; if (si) m.entrar() }
        tocable(0, 14) { abre() }; contentDescription = t.nombre; if (ya) abre()
    }
}
