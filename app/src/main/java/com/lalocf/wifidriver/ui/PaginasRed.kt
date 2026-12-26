package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*

private fun Context.nota(s: String) = texto(s, 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.18f) }

// ------------------------------------------------------------------ Repetidor
/** El adaptador crea su propia red y reparte el internet del teléfono. */
@SuppressLint("SetTextI18n")
class RepetidorPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Repetidor", casa, 1000) {
    private val vista = Vista3D(c) {}; private val titulo = c.texto("", 24f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }; private val boton: TextView; private val gente = c.columna(); private val qr = c.columna()
    private lateinit var dNombre: TextView; private lateinit var dClave: TextView; private lateinit var dCanal: TextView; private var visto = ""
    init {
        vista.estado.apply { figura = Figura.ADAPTADOR; conectado = true }; cuerpo.addView(vista, medidas(TODO, dp(220))); cuerpo.addView(titulo, medidas(TODO, JUSTO)); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4)))
        boton = c.boton("Prender mi red", true) { if (Repetidor.pedido) Repetidor.apagar() else prender() }; cuerpo.addView(boton, medidas(TODO, dp(54), arriba = dp(16))); cuerpo.addView(qr, medidas(TODO, JUSTO)); cuerpo.addView(gente, medidas(TODO, JUSTO))
        seccion("Tu red"); tarjeta {
            fun op(ic: Int, t: String, f: () -> Unit): TextView { val o = c.opcion(ic, t, " ", f); addView(o); return o.findViewWithTag("nota") }
            dNombre = op(R.drawable.ic_senal, "Nombre") { cambiar(false) }; dClave = op(R.drawable.ic_llave, "Contraseña") { cambiar(true) }; dCanal = op(R.drawable.ic_canales, "Canal") { canal() }
            addView(c.interruptor("Usar también mis datos", "Si el teléfono no tiene Wi-Fi, reparte sus datos móviles. Se gastan de tu plan.", Repetidor.conDatos) { Repetidor.conDatos = it })
        }
        if (Repetidor.vetados.isNotEmpty()) cuerpo.addView(c.enlace("Perdonar a los ${Repetidor.vetados.size} que saqué") { Repetidor.vetados = emptySet(); Toast.makeText(c, "Ya pueden volver a entrar", Toast.LENGTH_SHORT).show() }, medidas(TODO, JUSTO, arriba = dp(8)))
        seccion("Cómo funciona"); parrafo("Tu teléfono recibe el internet con su propio Wi-Fi y el adaptador lo vuelve a repartir con otra red. Pon el teléfono a medio camino, donde todavía llegue bien tu módem, y conecta ahí la tablet, la tele o la consola.")
        parrafo("Mientras reparte, el adaptador no le da internet a este teléfono: usa el suyo. Caben hasta 8 aparatos. Va por la banda de 2.4 GHz a 20 MHz, que es la que más lejos llega y la que todos entienden. También bloquea anuncios si lo tienes prendido.", 10)
        parrafo("El radar mide a cada aparato conectado aquí directo por su señal, así que es donde más preciso funciona.", 10); dices()
    }
    private fun prender() {
        val s = when { !Motor.encendido -> "Conecta el adaptador primero."; Afinador.corriendo -> "Espera a que termine de afinar."; else -> null }; if (s != null) { Toast.makeText(context, s, Toast.LENGTH_LONG).show(); return }
        conCandado(context) { Repetidor.encender()?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }; latido() }
    }
    private fun dices() { dNombre.text = Repetidor.nombre; dClave.text = Repetidor.clave(); dCanal.text = if (Repetidor.canal == 0) "Automático, ahora el ${Repetidor.mejorCanal()}" else "${Repetidor.canal}"; if (Repetidor.pedido) listOf(dNombre, dClave, dCanal).forEach { it.setTextColor(Color.SUAVE) } }
    override fun latido() {
        val on = Repetidor.encendido; val v = Repetidor.visitas.filter { it.dentro }; vista.estado.apply { antenas = on; ondas = if (on) AdaptadorOndas.EN_LINEA else if (Repetidor.pedido) AdaptadorOndas.BUSCAR else AdaptadorOndas.NINGUNA; baja = if (on) (Repetidor.bajaPs / 2e6f).coerceIn(.1f, 1f) else 0f }
        titulo.text = if (on) Repetidor.nombre else if (Repetidor.pedido) "Prendiendo tu red…" else "Tu red está apagada"
        val sinNet = on && RedTelefono.red == null; sub.text = when { sinNet -> "Tu teléfono no tiene internet propio. Prende su Wi-Fi" + (if (Repetidor.conDatos) " o sus datos." else ", o permite usar tus datos aquí abajo."); on -> "${if (RedTelefono.conDatos) "Repartiendo tus datos móviles" else "Repartiendo el Wi-Fi del teléfono"}\n↓ ${velocidad(Repetidor.bajaPs)}   ↑ ${velocidad(Repetidor.subePs)}"; !Motor.encendido -> "Conecta el adaptador para usarlo como repetidor."; else -> "Se verá como «${Repetidor.nombre}»." }; sub.setTextColor(if (sinNet) Color.AMBAR else Color.SUAVE)
        boton.text = if (Repetidor.pedido) "Apagar mi red" else "Prender mi red"
        val k = "$on ${v.map { listOf(it.mac, it.senal / 3, it.baja / 100_000) }}"; if (k == visto) return; visto = k; dices(); gente.vaciar(); if (on != (qr.childCount > 0)) { qr.vaciar(); if (on) Qr.hacer(Qr.wifi(Repetidor.nombre, Repetidor.clave(), false).toByteArray())?.let { m -> qr.addView(QrView(context, m).apply { contentDescription = "Código QR para entrar a ${Repetidor.nombre}" }, medidas(TODO, JUSTO, arriba = dp(18))); qr.addView(context.nota("Que lo escaneen con la cámara y se conectan solos.").apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(8))) }; qr.entrar() }
        if (!on) return
        gente.addView(context.texto(if (v.isEmpty()) "Nadie conectado todavía" else if (v.size == 1) "1 aparato conectado" else "${v.size} aparatos conectados", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, arriba = dp(22), abajo = dp(10), izq = dp(4)))
        if (v.isNotEmpty()) gente.addView(context.tarjeta { v.forEach { x -> addView(context.opcion(R.drawable.ic_equipos, Conocidos.etiqueta(x.mac) ?: x.nombre.ifEmpty { "Aparato sin nombre" }, "${x.senal} dBm · ${tamano(x.baja + x.sube)} · hace ${tiempo(x.segundos)}") { casa.abrir(PresentePagina(context, Presencia.juntar(context, emptyList()).firstOrNull { it.id == x.mac } ?: return@opcion, null, casa)) }) } })
    }
    private fun cambiar(clave: Boolean) {
        if (Repetidor.pedido) { Toast.makeText(context, "Apaga tu red para cambiarlo", Toast.LENGTH_SHORT).show(); return }
        Hoja(context, if (clave) "Contraseña de tu red" else "Nombre de tu red", true) { h -> val n = context.campo(if (clave) "De 8 a 63 letras" else "Red de Lalo", if (clave) Repetidor.clave() else Repetidor.nombre); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); val e = context.nota(if (clave) "Se guarda cifrada en este teléfono." else "Así la verán los demás aparatos."); addView(e, medidas(TODO, JUSTO, arriba = dp(8)))
            if (clave) addView(context.enlace("Inventar otra") { n.setText(Repetidor.nueva()) }, medidas(TODO, JUSTO))
            addView(context.boton("Guardar", true) { val s = n.text.toString().trim(); val b = s.toByteArray().size; if (clave && (b !in 8..63 || s.any { it.code !in 32..126 })) { e.text = "De 8 a 63 caracteres, sin acentos ni ñ"; e.setTextColor(Color.ROJO) } else if (!clave && b !in 1..32) { e.text = "Hasta 32 letras"; e.setTextColor(Color.ROJO) } else { if (clave) Repetidor.ponerClave(s) else Repetidor.nombre = s; h.dismiss(); dices() } }, medidas(TODO, dp(52), arriba = dp(14))) }
    }
    private fun canal() { if (Repetidor.pedido) { Toast.makeText(context, "Apaga tu red para cambiarlo", Toast.LENGTH_SHORT).show(); return }
        Hoja(context, "Canal de tu red") { h -> addView(context.nota("En automático escojo entre el 1, 6 y 11 el que menos estorben tus vecinos."), medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(8))); listOf(0, 1, 6, 11).forEach { k -> addView(context.texto(if (k == 0) "Automático" else "$k", 16f, if (k == Repetidor.canal) Color.VERDE else Color.TEXTO).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0); tocable(0, 12) { Repetidor.canal = k; h.dismiss(); dices() } }, medidas(TODO, dp(50))) } } }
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
