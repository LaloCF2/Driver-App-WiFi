package com.lalocf.wifidriver

import android.app.Application
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Descargas
import com.lalocf.wifidriver.ui.Tema
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prepara todo lo que guarda datos antes de que se abra cualquier pantalla. Antes cada cosa la preparaba quien la
 * usaba primero, y las que solo preparaba el servicio cerraban la app al abrirlas sin el adaptador.
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val antes = Thread.getDefaultUncaughtExceptionHandler(); val f = File(filesDir, CAIDA)
        Thread.setDefaultUncaughtExceptionHandler { h, e -> runCatching { f.writeText("${SimpleDateFormat("d MMM, HH:mm:ss", Locale("es", "MX")).format(Date())}, ${BuildConfig.VERSION_NAME}, hilo ${h.name}\n${e.stackTraceToString().take(6000)}") }; antes?.uncaughtException(h, e) }
        runCatching { if (f.exists()) { Motor.anotar("LA ÚLTIMA VEZ SE CERRÓ SOLA\n${f.readText()}"); f.renameTo(File(filesDir, "$CAIDA.vista")) } }
        Ajustes.iniciar(this); Tema.aplicar(); Conocidos.iniciar(this); Guardian.iniciar(this); Cortes.iniciar(this); Consumo.iniciar(this); Caja.iniciar(this); com.lalocf.wifidriver.motor.Calidad.iniciar(this); Descargas.iniciar(this); Adaptador.iniciar(this); Filtro.iniciar(this); Juego.iniciar(this); com.lalocf.wifidriver.motor.Reparto.iniciar(this); com.lalocf.wifidriver.motor.Vpn.iniciar(this); com.lalocf.wifidriver.motor.VpnApps.iniciar(this); com.lalocf.wifidriver.motor.Puente.iniciar(this); com.lalocf.wifidriver.motor.Lugares.iniciar(this); Repetidor.iniciar(this); Archivos.iniciar(this); Grabacion.iniciar(this); Enfoque.programar(); com.lalocf.wifidriver.red.Pareja.iniciar(this); Donde.iniciar(this); com.lalocf.wifidriver.motor.Extras.iniciar(this); com.lalocf.wifidriver.ui.Widgets.iniciar(this)
    }
    private companion object { const val CAIDA = "caida.txt" }
}
