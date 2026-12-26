package com.lalocf.wifidriver.red

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.lalocf.wifidriver.motor.Mem
import com.lalocf.wifidriver.motor.Motor
import com.lalocf.wifidriver.motor.Usb
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.pow

/** Un aparato que se anuncia por Bluetooth. Casi todos cambian de dirección cada rato para que no los sigan. */
class Azulado(val mac: String) {
    @Volatile var nombre: String? = null; @Volatile var marca: String? = null; @Volatile var tipo: String? = null
    /** dBm por 16, ya suavizado. */
    @Volatile var s16 = 0; @Volatile var visto = 0L; @Volatile var desde = 0L; @Volatile var salida = -59; @Volatile var suyo = false; @Volatile var veces = 0
    /** Lo oyó el adaptador y no el teléfono. */
    @Volatile var delAdaptador = false
    val senal get() = s16 / 16
    /** Metros, muy aproximado: el cuerpo y las paredes también bajan la señal. */
    val metros get() = 10.0.pow((salida - senal) / 24.0).coerceIn(.2, 40.0).toFloat()
    val hace get() = SystemClock.elapsedRealtime() - visto
}

/** Escucha los anuncios Bluetooth de alrededor. No se conecta a nadie ni guarda por dónde anduvo cada quien. */
@SuppressLint("MissingPermission")
object Azul {
    private val v = ConcurrentHashMap<String, Azulado>(); private var app: Context? = null; private var oyente: ScanCallback? = null; private val mano = Handler(Looper.getMainLooper()); private var piden = 0
    val permisos: Array<String> get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun permitido(c: Context) = permisos.all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    private fun chip(c: Context): BluetoothAdapter? = c.getSystemService(BluetoothManager::class.java)?.adapter
    fun prendido(c: Context) = chip(c)?.isEnabled == true
    var activo get() = Mem.b("azul", false); set(x) = Mem.pon("azul", x)
    val oyendo get() = oyente != null
    /** Los de los últimos treinta segundos. */
    fun cerca(): List<Azulado> = v.values.filter { it.hace < 30_000 && it.veces > 1 }.sortedByDescending { it.s16 }

    fun empezar(c: Context) {
        piden++; val a = c.applicationContext; app = a; if (oyente != null || !activo || !permitido(a)) return
        val s = chip(a)?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return
        val o = object : ScanCallback() {
            override fun onScanResult(t: Int, r: ScanResult) = llega(r.device.address, r.rssi, r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull(), r.scanRecord?.manufacturerSpecificData?.let { m -> (0 until m.size()).firstNotNullOfOrNull { MARCAS[m.keyAt(it)] } }, r.scanRecord?.txPowerLevel ?: Int.MIN_VALUE, runCatching { clase(r.device.bluetoothClass) }.getOrNull(), false)
            override fun onScanFailed(e: Int) { Motor.anotar("Bluetooth: la escucha falló ($e)"); oyente = null }
        }
        oyente = o; runCatching { s.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), o) }.onFailure { Motor.anotar("Bluetooth: $it"); oyente = null }
        // Los de Bluetooth clásico, como las bocinas y los estéreos, solo salen en esta búsqueda
        val f = IntentFilter(BluetoothDevice.ACTION_FOUND); if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(clasico, f, Context.RECEIVER_EXPORTED) else a.registerReceiver(clasico, f); mano.post(ronda); AzulUsb.empezar(a)
    }
    fun parar() {
        piden = (piden - 1).coerceAtLeast(0); if (piden > 0) return
        val a = app ?: return; val o = oyente ?: return; oyente = null; mano.removeCallbacks(ronda); runCatching { chip(a)?.bluetoothLeScanner?.stopScan(o) }; runCatching { chip(a)?.cancelDiscovery() }; runCatching { a.unregisterReceiver(clasico) }; AzulUsb.parar()
    }
    private var prestado = false; private val devuelve = Runnable { if (prestado) { prestado = false; parar() } }
    /** El otro aparato pregunta qué se oye aquí: se escucha un rato y, si deja de preguntar, se apaga solo. */
    fun prestar(c: Context): Boolean { if (!activo || !permitido(c) || !prendido(c)) return false; mano.post { if (!prestado) { prestado = true; empezar(c) }; mano.removeCallbacks(devuelve); mano.postDelayed(devuelve, 25_000) }; return true }
    private val ronda = object : Runnable { override fun run() { if (oyente == null) return; runCatching { app?.let { chip(it)?.startDiscovery() } }; v.values.removeAll { it.hace > 180_000 }; mano.postDelayed(this, 40_000) } }
    private val clasico = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) {
        val d = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
        llega(d.address, i.getShortExtra(BluetoothDevice.EXTRA_RSSI, -90).toInt(), i.getStringExtra(BluetoothDevice.EXTRA_NAME), null, Int.MIN_VALUE, runCatching { clase(d.bluetoothClass) }.getOrNull(), false); v[d.address]?.let { it.veces += 2 }
    } }

    internal fun llega(mac: String, dbm: Int, nombre: String?, marca: String?, tx: Int, tipo: String?, adaptador: Boolean) {
        if (dbm >= 0 || dbm < -110) return
        val t = SystemClock.elapsedRealtime(); val x = v.getOrPut(mac) { Azulado(mac).apply { s16 = dbm * 16; desde = t; suyo = runCatching { app?.let { c -> chip(c)?.bondedDevices?.any { it.address == mac } } }.getOrNull() == true } }
        x.s16 += (dbm * 16 - x.s16) / 5; x.visto = t; x.veces++; x.delAdaptador = adaptador; if (!nombre.isNullOrBlank()) x.nombre = nombre.trim().take(32); if (marca != null) x.marca = marca; if (tipo != null) x.tipo = tipo; if (tx in -20..20) x.salida = tx - 41 - 18
    }
    private fun clase(c: BluetoothClass?): String? = when (c?.majorDeviceClass) {
        BluetoothClass.Device.Major.PHONE -> "Teléfono"; BluetoothClass.Device.Major.COMPUTER -> "Computadora"; BluetoothClass.Device.Major.WEARABLE -> "Reloj o pulsera"; BluetoothClass.Device.Major.PERIPHERAL -> "Control, teclado o mouse"; BluetoothClass.Device.Major.TOY -> "Juguete"; BluetoothClass.Device.Major.HEALTH -> "Aparato de salud"
        BluetoothClass.Device.Major.AUDIO_VIDEO -> when (c.deviceClass) { BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES, BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET -> "Audífonos"; BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO, BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> "Estéreo de auto"; BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER -> "Televisión"; else -> "Bocina o audio" }
        else -> null
    }
    /** Números que asigna Bluetooth SIG a cada fabricante. */
    internal val MARCAS = mapOf(0x004C to "Apple", 0x0075 to "Samsung", 0x00E0 to "Google", 0x0006 to "Microsoft", 0x038F to "Xiaomi", 0x027D to "Huawei", 0x0171 to "Amazon", 0x0087 to "Garmin", 0x00C4 to "LG", 0x012D to "Sony", 0x009E to "Bose", 0x0057 to "Harman (JBL)", 0x0157 to "Huami (Amazfit)", 0x01DA to "Logitech", 0x0499 to "Ruuvi", 0x02E5 to "Espressif", 0x0059 to "Nordic", 0x000F to "Broadcom", 0x000A to "Qualcomm", 0x0002 to "Intel", 0x0553 to "Nintendo")
}

/**
 * El Bluetooth del propio adaptador, si su chip lo trae: los de identificador 88DC lo anuncian como otra interfaz USB,
 * los demás son solo Wi-Fi. Se le habla directo (HCI) y solo para escuchar. En prueba: se prende aparte.
 */
object AzulUsb {
    fun interfaz(d: UsbDevice) = (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull { it.interfaceClass == 0xE0 && it.interfaceSubclass == 1 && it.interfaceProtocol == 1 && it.endpointCount > 0 }
    fun lotrae(c: Context): Boolean? = Usb.buscar(c)?.takeIf { it.modo == com.lalocf.wifidriver.motor.Modo.WIFI }?.let { interfaz(it.equipo) != null }
    var activo get() = Mem.b("azulUsb", false); set(x) = Mem.pon("azulUsb", x)
    @Volatile private var vivo = false; @Volatile var estado = ""; private set
    fun parar() { vivo = false }
    fun empezar(c: Context) {
        if (!activo || vivo) return
        val d = Usb.buscar(c)?.equipo ?: return; val i = interfaz(d) ?: return; val e = (0 until i.endpointCount).map { i.getEndpoint(it) }.firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_INT && it.direction == UsbConstants.USB_DIR_IN } ?: return
        if (!Usb.manager(c).hasPermission(d)) return
        vivo = true; thread(name = "bluetooth del adaptador") {
            val con = runCatching { Usb.manager(c).openDevice(d) }.getOrNull(); if (con == null || !con.claimInterface(i, true)) { con?.close(); vivo = false; estado = "Android no dejó abrirlo"; return@thread }
            fun orden(op: Int, vararg p: Int) { val b = ByteArray(3 + p.size); b[0] = op.toByte(); b[1] = (op shr 8).toByte(); b[2] = p.size.toByte(); p.forEachIndexed { k, x -> b[3 + k] = x.toByte() }; con.controlTransfer(0x20, 0, 0, 0, b, b.size, 500) }
            try {
                orden(0x0C03); Thread.sleep(250); orden(0x0C01, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0x3f); orden(0x200B, 0, 0x60, 0, 0x30, 0, 0, 0); orden(0x200C, 1, 0)       // reinicia, avisa de todo, escucha y arranca
                val b = ByteArray(260); val todo = java.io.ByteArrayOutputStream(); var oidos = 0; val t0 = SystemClock.elapsedRealtime(); estado = "Esperando"
                while (vivo) {
                    val n = con.bulkTransfer(e, b, e.maxPacketSize.coerceIn(16, 256), 400); if (n > 0) todo.write(b, 0, n)
                    val x = todo.toByteArray(); if (x.size >= 2 && x.size >= 2 + (x[1].toInt() and 255)) { val l = 2 + (x[1].toInt() and 255); todo.reset(); if (x.size > l) todo.write(x, l, x.size - l); if (x[0].toInt() == 0x3E) oidos += anuncios(x, l) } else if (n <= 0) todo.reset()
                    if (oidos > 0) estado = "Escuchando" else if (SystemClock.elapsedRealtime() - t0 > 12_000) { estado = "No contestó"; Motor.anotar("el Bluetooth del adaptador no contestó"); break }
                }
                orden(0x200C, 0, 0)
            } catch (x: Exception) { Motor.anotar("Bluetooth del adaptador: $x") } finally { runCatching { con.releaseInterface(i) }; con.close(); vivo = false }
        }
    }
    /** Evento de anuncios LE: tipo, clase de dirección, dirección al revés, largo, datos y señal. */
    internal fun anuncios(x: ByteArray, l: Int): Int {
        if (l < 14 || x[2].toInt() != 2) return 0
        var i = 4; var k = 0; repeat(x[3].toInt() and 255) {
            if (i + 9 > l) return k
            val mac = (7 downTo 2).joinToString(":") { "%02X".format(x[i + it]) }; val n = x[i + 8].toInt() and 255; val d = i + 9; if (d + n >= l) return k
            var nombre: String? = null; var marca: String? = null; var j = d; while (j + 1 < d + n) { val t = x[j].toInt() and 255; if (t == 0 || j + t >= d + n) break; when (x[j + 1].toInt() and 255) { 8, 9 -> nombre = String(x, j + 2, t - 1, Charsets.UTF_8); 0xff -> if (t >= 3) marca = Azul.MARCAS[(x[j + 2].toInt() and 255) or (x[j + 3].toInt() and 255 shl 8)] }; j += t + 1 }
            Azul.llega(mac, x[d + n].toInt(), nombre, marca, Int.MIN_VALUE, null, true); k++; i = d + n + 1
        }
        return k
    }
}
