package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*

internal fun Context.nota(s: String) = texto(s, 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.18f) }

// ------------------------------------------------------------------ Repetidor
/** El adaptador crea su propia red y reparte el internet del teléfono. */
@SuppressLint("SetTextI18n")
class RepetidorPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Repetidor", casa, 1000) {
    private val vista = Vista3D(c) {}; private val titulo = c.texto("", 24f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }; private val boton: TextView; private val gente = c.columna(); private val qr = c.columna(); private val inv: TextView
    private val dSale = c.texto("", 15f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }
    private lateinit var dNombre: TextView; private lateinit var dClave: TextView; private lateinit var dCanal: TextView; private var visto = ""
    init {
        vista.estado.apply { figura = Figura.ADAPTADOR; conectado = true }; cuerpo.addView(vista, medidas(TODO, dp(220))); cuerpo.addView(titulo, medidas(TODO, JUSTO)); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4)))
        boton = c.boton("Prender mi red", true) { if (Repetidor.pedido) Repetidor.apagar() else prender() }; cuerpo.addView(boton, medidas(TODO, dp(54), arriba = dp(16)))
        inv = c.boton("Red para invitados", false) { invitar() }; cuerpo.addView(inv, medidas(TODO, dp(50), arriba = dp(8))); cuerpo.addView(qr, medidas(TODO, JUSTO)); cuerpo.addView(gente, medidas(TODO, JUSTO))
        seccion("Qué internet se reparte"); cuerpo.addView(Segmentos(c, listOf("Automático", "Adaptador", "Teléfono", "Los dos"), Repetidor.sale) { i -> Repetidor.sale = i; dices(); if (Repetidor.pedido && (i == 2) == Repetidor.junto) Toast.makeText(c, "Apaga y prende tu red para que cambie por completo", Toast.LENGTH_LONG).show() }, medidas(TODO, JUSTO))
        cuerpo.addView(dSale, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4), der = dp(4)))
        tarjeta(12) { addView(c.interruptor("Usar también mis datos", "Si el teléfono no tiene Wi-Fi, reparte sus datos móviles. Se gastan de tu plan.", Repetidor.conDatos) { Repetidor.conDatos = it }) }
        seccion("Tu red"); tarjeta {
            fun op(ic: Int, t: String, f: () -> Unit): TextView { val o = c.opcion(ic, t, " ", f); addView(o); return o.findViewWithTag("nota") }
            dNombre = op(R.drawable.ic_senal, "Nombre") { cambiar(false) }; dClave = op(R.drawable.ic_llave, "Contraseña") { cambiar(true) }; dCanal = op(R.drawable.ic_canales, "Canal") { canal() }
        }
        if (Repetidor.vetados.isNotEmpty()) cuerpo.addView(c.enlace("Perdonar a los ${Repetidor.vetados.size} que saqué") { Repetidor.vetados = emptySet(); Toast.makeText(c, "Ya pueden volver a entrar", Toast.LENGTH_SHORT).show() }, medidas(TODO, JUSTO, arriba = dp(8)))
        seccion("Cómo funciona"); parrafo("Con el adaptador conectado a tu módem, recibe y reparte a la vez: este teléfono sigue navegando y los demás entran a tu red con ese mismo internet. Si el adaptador no está conectado, reparte el Wi-Fi o los datos del teléfono.")
        parrafo("Recibir y repartir con la misma antena parte la velocidad más o menos a la mitad, porque todo pasa dos veces por el aire. Si quieres lo más rápido para los demás, reparte el Wi-Fi del teléfono. Caben hasta 8 aparatos.", 10)
        parrafo("Toca a cualquiera de los conectados para que vaya primero, ponerle un tope de velocidad o de megas, verlo en el radar o sacarlo.", 10); dices()
    }
    private fun prender() {
        val s = when { !Motor.encendido -> "Conecta el adaptador primero."; Afinador.corriendo -> "Espera a que termine de afinar."; else -> null }; if (s != null) { Toast.makeText(context, s, Toast.LENGTH_LONG).show(); return }
        conCandado(context) { Repetidor.encender()?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }; latido() }
    }
    private fun invitar() {
        if (Invitados.activa) { Hoja(context, "Red de invitados") { h -> addView(context.opcion(R.drawable.ic_reloj, "Darles una hora más", "") { Invitados.alargar(60); h.dismiss(); visto = ""; latido() }); addView(context.opcion(R.drawable.ic_cruz, "Cerrarla ya", "Su contraseña deja de servir") { Repetidor.apagar(); h.dismiss(); latido() }) }; return }
        if (Repetidor.pedido) { Toast.makeText(context, "Apaga primero tu red", Toast.LENGTH_SHORT).show(); return }
        if (!Motor.encendido) { Toast.makeText(context, "Conecta el adaptador primero.", Toast.LENGTH_LONG).show(); return }
        Hoja(context, "Red para invitados") { h ->
            addView(context.nota("Lleva otra contraseña, que se inventa sola y se vence. Quien entra solo ve internet: ni tus aparatos ni tu módem."), medidas(TODO, JUSTO, arriba = dp(4)))
            var t = 0; val min = listOf(60, 180, -1, 0); addView(context.texto("¿Cuánto dura?", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(18), abajo = dp(8))); addView(Segmentos(context, listOf("1 hora", "3 horas", "Hoy", "Yo digo"), 0) { t = it }, medidas(TODO, JUSTO))
            val vel = listOf(0, 3000, 5000, 10000); addView(context.texto("Velocidad para cada invitado", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(18), abajo = dp(8))); addView(Segmentos(context, listOf("Libre", "3 Mbps", "5 Mbps", "10 Mbps"), vel.indexOf(Invitados.kbps).coerceAtLeast(0)) { Invitados.kbps = vel[it] }, medidas(TODO, JUSTO))
            val n = context.campo("Invitados", Invitados.nombre); addView(context.texto("Nombre", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(18), abajo = dp(8))); addView(n, medidas(TODO, JUSTO))
            addView(context.boton("Abrir la red", true) { val s = n.text.toString().trim(); if (s.toByteArray().size !in 1..32) { Toast.makeText(context, "El nombre va de 1 a 32 letras", Toast.LENGTH_SHORT).show(); return@boton }; Invitados.nombre = s; h.dismiss(); conCandado(context) { Invitados.abrir(min[t])?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }; latido() } }, medidas(TODO, dp(54), arriba = dp(18)))
        }
    }
    private fun dices() { dNombre.text = Repetidor.nombre; dClave.text = Repetidor.clave(); dCanal.text = if (Repetidor.junto || (!Repetidor.pedido && Repetidor.puedeJunto)) "El mismo de tu módem, el ${canalDe(Motor.estado.frecuencia)}" else if (Repetidor.canal == 0) "Automático, ahora el ${Repetidor.mejorCanal()}" else "${Repetidor.canal}"; listOf(dNombre, dClave, dCanal).forEach { it.setTextColor(Color.SUAVE) }
        dSale.text = when (Repetidor.sale) { 0 -> "El del adaptador. Si se queda sin internet, se van solos por el teléfono."; 1 -> "Siempre el del adaptador, aunque falle."; 2 -> "Solo el Wi-Fi o los datos de este teléfono."; else -> "Cada sitio sale por uno de los dos, así varias descargas a la vez van más rápido." } }
    override fun latido() {
        val on = Repetidor.encendido; val v = Repetidor.visitas.filter { it.dentro }; vista.estado.apply { antenas = on; ondas = if (on) AdaptadorOndas.EN_LINEA else if (Repetidor.pedido) AdaptadorOndas.BUSCAR else AdaptadorOndas.NINGUNA; baja = if (on) (Repetidor.bajaPs / 2e6f).coerceIn(.1f, 1f) else 0f }
        titulo.text = if (on) Repetidor.nombreEnUso else if (Repetidor.pedido) "Prendiendo tu red…" else "Tu red está apagada"
        val ad = Repetidor.junto && Motor.estado.fase == Fase.EN_LINEA && Repetidor.sale != 2 && !(Repetidor.sale == 0 && Relevo.encendido); val sinNet = on && !ad && RedTelefono.red == null
        val tel = if (RedTelefono.conDatos) "tus datos móviles" else "el Wi-Fi del teléfono"
        sub.text = when { sinNet -> "Ahora no hay internet que repartir. Conecta el adaptador a tu módem o prende el Wi-Fi del teléfono" + (if (Repetidor.conDatos) " o sus datos." else ".")
            on -> "Repartiendo ${if (ad && Repetidor.sale == 3 && RedTelefono.red != null) "«${Motor.estado.red}» y $tel" else if (ad) "el internet de «${Motor.estado.red}»" else tel}\n↓ ${velocidad(Repetidor.bajaPs)}   ↑ ${velocidad(Repetidor.subePs)}" + (if (Invitados.activa) "\n" + Invitados.queda().let { if (it < 0) "Abierta hasta que tú la cierres" else "Se cierra sola en ${tiempo(it)}" } else "")
            !Motor.encendido -> "Conecta el adaptador para usarlo como repetidor."; Repetidor.puedeJunto -> "Repartirá el internet de «${Motor.estado.red}» sin dejar de usarlo aquí."; else -> "Se verá como «${Repetidor.nombre}»." }; sub.setTextColor(if (sinNet) Color.AMBAR else Color.SUAVE)
        boton.text = if (Repetidor.pedido) (if (Invitados.activa) "Cerrar la red de invitados" else "Apagar mi red") else "Prender mi red"; inv.visibility = if (Repetidor.pedido && !Invitados.activa) GONE else VISIBLE; inv.text = if (Invitados.activa) "Darles más tiempo" else "Red para invitados"
        val cede = Prioridad.cediendo; val k = "$on $cede ${Prioridad.mac} ${Repetidor.nombreEnUso} ${v.map { listOf(it.mac, it.senal / 3, it.baja / 100_000, it.acabado) }}"; if (k == visto) return; visto = k; dices(); gente.vaciar(); if (on != (qr.childCount > 0)) { qr.vaciar(); if (on) Qr.hacer(Qr.wifi(Repetidor.nombreEnUso, Repetidor.claveEnUso(), false).toByteArray())?.let { m -> qr.addView(QrView(context, m).apply { contentDescription = "Código QR para entrar a ${Repetidor.nombreEnUso}" }, medidas(TODO, JUSTO, arriba = dp(18))); qr.addView(context.nota("Que lo escaneen con la cámara y se conectan solos." + (if (Invitados.activa) "\nO que escriban: ${Repetidor.claveEnUso()}" else "")).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(8))) }; qr.entrar() }
        if (!on) return
        gente.addView(context.texto(if (v.isEmpty()) "Nadie conectado todavía" else if (v.size == 1) "1 aparato conectado" else "${v.size} aparatos conectados", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(22), abajo = dp(10), izq = dp(4)))
        if (v.isNotEmpty()) gente.addView(context.tarjeta { v.forEach { x -> addView(context.opcion(if (x.mac == Prioridad.mac) R.drawable.ic_cohete else R.drawable.ic_equipos, nombreDe(x), if (x.mac == Prioridad.mac) "Va primero" + (if (cede) ", los demás ceden ahora" else "") + " · ${tamano(x.baja + x.sube)}" else if (x.acabado) "Se acabó sus megas de hoy" else "${x.senal} dBm · ${tamano(x.baja + x.sube)} · hace ${tiempo(x.segundos)}" + (Repetidor.tope(x.mac)?.let { t -> " · " + deTope(t) } ?: "")) { visita(x) }) } })
    }
    private fun nombreDe(x: Repetidor.Visita) = Conocidos.etiqueta(x.mac) ?: x.nombre.ifEmpty { "Aparato sin nombre" }
    private fun deTope(t: Repetidor.Tope) = listOfNotNull(if (t.kbps > 0) "${t.kbps / 1000} Mbps" else null, if (t.mb > 0) "${megas(t.mb)} al día" else null).joinToString(" y ")
    private fun megas(m: Int) = if (m >= 1000) "${m / 1000} GB" else "$m MB"
    /** Lo que se puede hacer con un aparato conectado. */
    private fun visita(x: Repetidor.Visita) = Hoja(context, nombreDe(x)) { h ->
        val deja = context.columna { visibility = if (Prioridad.mac == x.mac) android.view.View.VISIBLE else android.view.View.GONE; addView(context.texto("Cuánto les queda a los demás", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(8))); addView(Segmentos(context, listOf("Casi nada", "Un poco", "La mitad"), Prioridad.deja) { Prioridad.deja = it }, medidas(TODO, JUSTO, abajo = dp(14))) }
        addView(context.interruptor("Que vaya primero", "Mientras use la red, los demás y las descargas de este teléfono le dejan lugar. Ideal para jugar.", Prioridad.mac == x.mac) { si -> Prioridad.mac = if (si) x.mac else ""; deja.visibility = if (si) android.view.View.VISIBLE else android.view.View.GONE; visto = "" }.apply { setPadding(0, dp(10), 0, dp(10)) }); addView(deja)
        val t = Repetidor.tope(x.mac); var v = t?.kbps ?: 0; var m = t?.mb ?: 0; val vel = listOf(0, 1000, 3000, 5000, 10000); val mg = listOf(0, 200, 500, 1000, 3000); fun pon() { Repetidor.ponerTope(x.mac, v, m); visto = "" }
        addView(context.texto("Velocidad", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(8))); addView(Segmentos(context, listOf("Libre", "1", "3", "5", "10 Mbps"), vel.indexOf(v).coerceAtLeast(0)) { v = vel[it]; pon() }, medidas(TODO, JUSTO))
        addView(context.texto("Cuánto puede gastar al día", 15f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(18), abajo = dp(8))); addView(Segmentos(context, listOf("Libre", "200 MB", "500 MB", "1 GB", "3 GB"), mg.indexOf(m).coerceAtLeast(0)) { m = mg[it]; pon() }, medidas(TODO, JUSTO))
        if (x.gastado > 0) addView(context.nota("Hoy lleva ${tamano(x.gastado)}. A las 12 de la noche vuelve a empezar."), medidas(TODO, JUSTO, arriba = dp(10)))
        if (t != null && x.gastado > 0) addView(context.opcion(R.drawable.ic_antes, "Empezar de cero ahora", "Olvida lo que ya gastó hoy") { Repetidor.perdonarGasto(x.mac); h.dismiss() })
        addView(context.opcion(R.drawable.ic_radar, "Verlo en el radar", "A qué distancia está y por dónde") { h.dismiss(); Presencia.juntar(context, emptyList()).firstOrNull { it.id == x.mac }?.let { casa.abrir(PresentePagina(context, it, null, casa)) } })
        addView(context.opcion(R.drawable.ic_cruz, "Sacarlo", "Ya no podrá volver a entrar") { Repetidor.sacar(x.mac, true); h.dismiss() })
    }
    private fun cambiar(clave: Boolean) {
        if (Repetidor.pedido) { Toast.makeText(context, "Apaga tu red para cambiarlo", Toast.LENGTH_SHORT).show(); return }
        Hoja(context, if (clave) "Contraseña de tu red" else "Nombre de tu red", true) { h -> val n = context.campo(if (clave) "De 8 a 63 letras" else "Red de Lalo", if (clave) Repetidor.clave() else Repetidor.nombre); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); val e = context.nota(if (clave) "Se guarda cifrada en este teléfono." else "Así la verán los demás aparatos."); addView(e, medidas(TODO, JUSTO, arriba = dp(8)))
            if (clave) addView(context.enlace("Inventar otra") { n.setText(Repetidor.nueva()) }, medidas(TODO, JUSTO))
            addView(context.boton("Guardar", true) { val s = n.text.toString().trim(); val b = s.toByteArray().size; if (clave && (b !in 8..63 || s.any { it.code !in 32..126 })) { e.text = "De 8 a 63 caracteres, sin acentos ni ñ"; e.setTextColor(Color.ROJO) } else if (!clave && b !in 1..32) { e.text = "Hasta 32 letras"; e.setTextColor(Color.ROJO) } else { if (clave) Repetidor.ponerClave(s) else Repetidor.nombre = s; h.dismiss(); dices() } }, medidas(TODO, dp(52), arriba = dp(14))) }
    }
    private fun canal() { if (Repetidor.pedido) { Toast.makeText(context, "Apaga tu red para cambiarlo", Toast.LENGTH_SHORT).show(); return }
        Hoja(context, "Canal de tu red") { h -> addView(context.nota("Recibiendo y repartiendo a la vez siempre es el de tu módem. Cuando solo reparte, en automático escojo entre el 1, 6 y 11 el que menos estorben tus vecinos."), medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(8))); listOf(0, 1, 6, 11).forEach { k -> addView(context.texto(if (k == 0) "Automático" else "$k", 16f, if (k == Repetidor.canal) Color.VERDE else Color.TEXTO).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0); tocable(0, 12) { Repetidor.canal = k; h.dismiss(); dices() } }, medidas(TODO, dp(50))) } } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); vista.cerrar() }
}

// ------------------------------------------------------------------ Por dónde sale el internet
/** Wi-Fi del adaptador o datos móviles, con o sin Bluetooth, y qué hacer si la red del adaptador se queda sin internet. */
@SuppressLint("SetTextI18n")
class FuentePagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "¿Qué internet uso?", casa, 1500) {
    private val ahora = c.texto("", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val detalle = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }; private val s: Segmentos
    init {
        cuerpo.addView(ahora, medidas(TODO, JUSTO, arriba = dp(10))); cuerpo.addView(detalle, medidas(TODO, JUSTO, arriba = dp(6)))
        s = Segmentos(c, listOf("Wi-Fi del adaptador", "Datos móviles"), if (Relevo.aMano) 1 else 0) { i -> if (i == 1 && Motor.estado.fase != Fase.EN_LINEA) Toast.makeText(c, "Se usará en cuanto conectes el adaptador", Toast.LENGTH_SHORT).show(); Relevo.aMano = i == 1; latido() }; cuerpo.addView(s, medidas(TODO, JUSTO, arriba = dp(18)))
        tarjeta(12) { addView(c.interruptor("Bluetooth", "Se puede usar junto con cualquiera de los dos. Sirve para el radar.", Azul.activo) { v -> if (!v) { Azul.parar(); Azul.activo = false } else casa.permisos(*Azul.permisos) { ok -> if (ok) Azul.activo = true else Toast.makeText(c, "Falta tu permiso para escuchar Bluetooth", Toast.LENGTH_LONG).show() } })
            if (AzulUsb.lotrae(c) == true) addView(c.interruptor("Bluetooth del adaptador", "En prueba. ${AzulUsb.estado}", AzulUsb.activo) { AzulUsb.activo = it }) }
        parrafo(when (AzulUsb.lotrae(c)) { true -> "Tu adaptador sí trae Bluetooth."; false -> "Tu adaptador solo trae Wi-Fi, así que el Bluetooth es el del teléfono."; else -> "Conecta el adaptador para ver si trae Bluetooth. Mientras, se usa el del teléfono." } + " Los datos móviles siempre son los del teléfono: el adaptador no tiene dónde poner un chip de celular.", 10).textSize = 14f
        seccion("Internet de respaldo"); tarjeta {
            addView(c.interruptor("Cambiar solo si se va el internet", "Si tu red sigue conectada pero se quedó sin internet, uso el del teléfono y regreso cuando vuelva.", Relevo.activo) { Relevo.activo = it })
            addView(c.interruptor("Puede gastar mis datos", "Apagado, solo usa el Wi-Fi del teléfono si está conectado a otra red.", Relevo.datos) { Relevo.datos = it })
        }
        parrafo("Lo que ya estaba abierto se vuelve a conectar al cambiar, así que una llamada o partida se puede cortar un momento. Si quitas el adaptador no hace falta: Android sigue solo con lo suyo.", 10).textSize = 14f
    }
    override fun latido() {
        val on = Motor.estado.fase == Fase.EN_LINEA; ahora.text = if (Relevo.encendido) (if (RedTelefono.conDatos) "Datos móviles" else "Wi-Fi del teléfono") else if (on) Motor.estado.red else Donde.nombre()
        detalle.text = when { Relevo.encendido && Relevo.aMano -> "Lo escogiste tú. Tu red de casa sigue por el adaptador."; Relevo.encendido -> "Respaldo: la red del adaptador se quedó sin internet."; Relevo.aMano && on -> "Esperando a que los datos móviles estén listos…"; on -> "Por el adaptador"; else -> "Sin el adaptador" }; detalle.setTextColor(if (Relevo.encendido && !Relevo.aMano) Color.AMBAR else Color.SUAVE)
    }
}
