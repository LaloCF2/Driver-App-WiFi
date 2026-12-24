package com.lalocf.wifidriver.motor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager

/**
 * Lleva al adaptador desde que se conecta hasta que el driver lo toma: permiso, salir del modo
 * memoria y arranque. Lo usan la pantalla y el servicio, siempre en el hilo principal.
 */
object Adaptador {
    const val OTRO_CHIP = 101
    const val SIGUE_MEMORIA = 102

    private lateinit var app: Context
    private val mano = Handler(Looper.getMainLooper())
    private var listo = false
    private var expulsando = false
    private var permisoPedido: String? = null
    private var esperaFoco = false
    private var cambioReciente = false
    private var memoriaVista: String? = null

    /** La pantalla la pone al mostrarse y la quita al ocultarse. Dice si tiene el foco. */
    var pantalla: (() -> Boolean)? = null

    /** Android alcanzó a abrir la memoria antes de poder expulsarla, así que avisa que se quitó. */
    var alcanzoAbrirse = false
        private set

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag") // antes de Android 13 no existe ese aviso
    fun iniciar(c: Context) {
        if (listo) return
        listo = true; app = c.applicationContext
        val f = IntentFilter(Usb.PERMISO).apply { addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(avisos, f, Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(avisos, f)
    }

    private val avisos = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Usb.PERMISO -> if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) revisar(true) else Motor.fase(Fase.SIN_PERMISO)
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> { recienConectado(); if (!expulsarYa(DriverService.dispositivo(i))) mano.postDelayed({ revisar(false) }, 300) }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> { permisoPedido = null; if (!Motor.encendido && !expulsando && !atendiendo()) mano.postDelayed({ revisar(false) }, 300) }
            }
        }
    }

    private fun atendiendo() = DriverService.actual?.recuperando == true

    /** Android abrió la app porque se conectó el adaptador. */
    fun alConectar(i: Intent?): Boolean {
        if (i?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return false
        recienConectado(); return expulsarYa(DriverService.dispositivo(i))
    }

    /** Si alguien lo acaba de enchufar es para usarlo, aunque antes se haya apagado o fallado. */
    private fun recienConectado() {
        if (!Motor.recienApagado() && !Motor.encendido && Motor.estado.fase == Fase.APAGADO) { Motor.estado.fase = Fase.SIN_ADAPTADOR; Motor.estado.codigo = 0 }
    }

    /**
     * Android tarda alrededor de un segundo en abrir una memoria nueva. Si se expulsa antes, nunca
     * la abre y no hay aviso de que se quitó sin expulsar. Una app no puede desmontarla después:
     * ese permiso es solo del sistema. Por eso aquí no se espera nada.
     */
    private fun expulsarYa(d: UsbDevice?): Boolean {
        if (d == null || expulsando || Motor.encendido || !Usb.esMemoria(d) || !Usb.manager(app).hasPermission(d)) return false
        expulsar(d); return true
    }

    fun revisar(porPersona: Boolean) {
        if (Motor.encendido || expulsando || Motor.estado.fase == Fase.CARGANDO) return
        if (pantalla == null && !atendiendo()) return           // en segundo plano no se puede preguntar nada ni arrancar
        val h = Usb.buscar(app) ?: run { if (Motor.estado.fase != Fase.SIN_ADAPTADOR && !Motor.recienApagado() && !atendiendo()) Motor.fase(Fase.SIN_ADAPTADOR); return }
        if (!porPersona && (Motor.recienApagado() || Motor.estado.fase == Fase.APAGADO)) return
        if (h.modo == Modo.OTRO_CHIP) { Motor.anotar(Usb.describir(h.equipo)); Motor.fase(Fase.APAGADO, OTRO_CHIP); return }
        if (!Usb.manager(app).hasPermission(h.equipo)) { Motor.fase(Fase.SIN_PERMISO); pedir(h.equipo, porPersona); return }
        if (h.modo == Modo.WIFI) DriverService.encender(app, h.equipo) else expulsar(h.equipo)
    }

    private fun expulsar(d: UsbDevice) {
        expulsando = true; memoriaVista = d.deviceName
        // Si la persona lo acaba de apagar, se deja en modo Wi-Fi pero sin arrancar
        val soloExpulsar = Motor.recienApagado() && !atendiendo()
        if (!soloExpulsar) Motor.fase(Fase.CAMBIANDO_MODO)
        Motor.trabajo.execute {
            val abierta = memoriaAbierta()
            Usb.expulsar(app, d) { Motor.anotar(it) }
            Motor.anotar("${Usb.describir(d)}\n  memoria ${if (abierta) "ya abierta por Android" else "expulsada antes de que Android la abriera"}")
            Motor.enPrincipal { if (abierta) alcanzoAbrirse = true; esperarWifi(0, soloExpulsar) }
        }
    }

    private fun memoriaAbierta() = runCatching {
        app.getSystemService(StorageManager::class.java).storageVolumes.any { v ->
            v.isRemovable && v.state.startsWith("mounted") && v.getDescription(app).let { it.contains("USB", true) || it.contains("AIC", true) }
        }
    }.getOrDefault(false)

    private fun esperarWifi(vuelta: Int, soloExpulsar: Boolean) {
        val h = Usb.buscar(app)
        if (h != null && h.modo != Modo.MEMORIA) { expulsando = false; cambioReciente = true; if (!soloExpulsar) revisar(true); return }
        // Volvió como memoria (lo quitaron y pusieron, o se reinició a medias): se expulsa de nuevo
        if (h != null && h.equipo.deviceName != memoriaVista) {
            if (Usb.manager(app).hasPermission(h.equipo)) { expulsar(h.equipo); return }
            expulsando = false; revisar(false); return
        }
        if (h != null) { expulsando = false; if (!soloExpulsar) Motor.fase(Fase.APAGADO, SIGUE_MEMORIA); return }
        if (vuelta >= 32) { expulsando = false; if (!soloExpulsar && !atendiendo()) Motor.fase(Fase.SIN_ADAPTADOR); return }
        mano.postDelayed({ esperarWifi(vuelta + 1, soloExpulsar) }, 250)
    }

    /**
     * Al conectar el adaptador Android ya pregunta "¿abrir con WiFi Driver?", y ese sí también
     * da el permiso. Se espera a ver si salió ese aviso (la pantalla pierde el foco) para no
     * preguntar dos veces.
     */
    private fun pedir(d: UsbDevice, porPersona: Boolean) {
        if (porPersona && !cambioReciente) { permisoPedido = d.deviceName; Usb.pedirPermiso(app, d); return }
        cambioReciente = false
        if (permisoPedido == d.deviceName) return       // ya dijo que no: se espera a que toque el botón
        mano.postDelayed({
            when {
                Usb.manager(app).hasPermission(d) -> revisar(true)
                pantalla?.invoke() == false -> esperaFoco = true
                else -> { permisoPedido = d.deviceName; Usb.pedirPermiso(app, d) }
            }
        }, if (pantalla == null) 8000 else 1200)
    }

    fun conFoco() { if (esperaFoco) { esperaFoco = false; mano.postDelayed({ revisar(false) }, 400) } }
}
