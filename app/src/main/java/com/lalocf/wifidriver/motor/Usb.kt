package com.lalocf.wifidriver.motor

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.SystemClock

/** En qué modo está el adaptador que hay conectado. */
enum class Modo { MEMORIA, WIFI, OTRO_CHIP }

class Hallazgo(val equipo: UsbDevice, val modo: Modo)

class Extremos(val interfaz: UsbInterface, val entradaDatos: Int, val entradaOrdenes: Int, val salidaDatos: Int, val salidaOrdenes: Int)

object Usb {
    const val PERMISO = "com.lalocf.wifidriver.PERMISO_USB"

    private const val AIC = 0xA69C
    private const val AIC2 = 0x368B
    private const val TENDA = 0x2604
    private const val TPLINK = 0x2357
    private const val TPLINK2 = 0x3625
    private const val MERCUSYS = 0x2C4E

    /** Al conectarlos se presentan como una memoria con el instalador de Windows. */
    private val memoria = setOf(0x5721, 0x5722, 0x5723, 0x5724, 0x5725, 0x5726, 0x5727, 0x572A, 0x572C, 0x572F)

    /** Adaptadores con AIC8800DC, DW o FC. Verdadero: usa los ajustes de DW. */
    private val wifi: Map<Pair<Int, Int>, Boolean> = buildMap {
        for (v in listOf(AIC, AIC2)) {
            for (p in listOf(0x88DC, 0x88E0, 0x88E1, 0x88E2, 0x88E3, 0x88E5)) put(v to p, false)
            for (p in listOf(0x88DD, 0x88DE, 0x88DF)) put(v to p, true)
        }
        for (p in 0x0013..0x001E) put(TENDA to p, false)
        put(TPLINK to 0x0147, true)
        put(TPLINK2 to 0x0110, false)
        put(MERCUSYS to 0x0114, false)
        put(MERCUSYS to 0x0126, false)
    }

    fun manager(c: Context) = c.getSystemService(Context.USB_SERVICE) as UsbManager

    fun buscar(c: Context): Hallazgo? {
        val todos = manager(c).deviceList.values
        todos.firstOrNull { (it.vendorId to it.productId) in wifi }?.let { return Hallazgo(it, Modo.WIFI) }
        todos.firstOrNull { it.vendorId == AIC && it.productId in memoria }?.let { return Hallazgo(it, Modo.MEMORIA) }
        return todos.firstOrNull { it.vendorId == AIC || it.vendorId == AIC2 }?.let { Hallazgo(it, Modo.OTRO_CHIP) }
    }

    fun esMemoria(d: UsbDevice) = d.vendorId == AIC && d.productId in memoria
    fun esDw(d: UsbDevice) = wifi[d.vendorId to d.productId] ?: false

    fun pedirPermiso(c: Context, d: UsbDevice) {
        val i = Intent(PERMISO).setPackage(c.packageName)
        // Tiene que ser mutable: el sistema escribe la respuesta dentro del Intent
        val marca = if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        manager(c).requestPermission(d, PendingIntent.getBroadcast(c, 0, i, marca or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    private fun bulk(i: UsbInterface): List<UsbEndpoint> =
        (0 until i.endpointCount).map { i.getEndpoint(it) }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }

    /** El driver original toma los extremos en orden: el primero de cada sentido es de datos y el segundo de órdenes. */
    fun extremos(d: UsbDevice): Extremos? {
        for (n in 0 until d.interfaceCount) {
            val i = d.getInterface(n)
            if (i.interfaceClass != 0xFF || i.interfaceSubclass != 0xFF || i.interfaceProtocol != 0xFF) continue
            val entra = bulk(i).filter { it.direction == UsbConstants.USB_DIR_IN }.map { it.address }
            val sale = bulk(i).filter { it.direction == UsbConstants.USB_DIR_OUT }.map { it.address }
            if (entra.isEmpty() || sale.isEmpty()) continue
            return Extremos(i, entra[0], entra.getOrElse(1) { 0 }, sale[0], sale.getOrElse(1) { 0 })
        }
        return null
    }

    fun describir(d: UsbDevice) = buildString {
        append("USB %04x:%04x".format(d.vendorId, d.productId))
        append(" \"${d.manufacturerName ?: "?"}\" \"${d.productName ?: "?"}\", ${d.interfaceCount} interfaces")
        for (n in 0 until d.interfaceCount) {
            val i = d.getInterface(n)
            append("\n  interfaz ${i.id}: clase %02x/%02x/%02x".format(i.interfaceClass, i.interfaceSubclass, i.interfaceProtocol))
            for (e in 0 until i.endpointCount) i.getEndpoint(e).let { append("  %02x(t%d,%d)".format(it.address, it.type, it.maxPacketSize)) }
        }
    }

    /**
     * Lo saca del modo memoria con la orden SCSI de "expulsar disco", igual que `usb_modeswitch -K`.
     *
     * Recién conectado el adaptador todavía no atiende órdenes, o se quedó a medias con una del
     * sistema. Por eso se le pregunta si está listo, se limpia la conversación cuando no contesta y
     * se insiste hasta que cambie. Mientras tanto la app no suelta la memoria: así Android no llega a
     * abrirla y no avisa que se quitó sin expulsar.
     */
    fun expulsar(c: Context, d: UsbDevice, anotar: (String) -> Unit): Boolean {
        val m = manager(c); val inicio = SystemClock.elapsedRealtime()
        fun t() = SystemClock.elapsedRealtime() - inicio
        fun sigue() = m.deviceList.containsKey(d.deviceName)
        val i = (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
            ?: return false.also { anotar("no tiene interfaz de memoria") }
        val sale = bulk(i).firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: return false
        val entra = bulk(i).firstOrNull { it.direction == UsbConstants.USB_DIR_IN } ?: return false
        var con: UsbDeviceConnection? = null; var vuelta = 0
        try {
            while (t() < 30_000 && sigue()) {
                vuelta++
                // Cada tercer intento se deja que Android la salude, porque algunos chips no obedecen hasta
                // entonces, y se recupera antes de que alcance a abrirla
                if (vuelta % 3 == 0) con?.let { runCatching { it.releaseInterface(i) }; Thread.sleep(1300) }
                val k = con ?: runCatching { m.openDevice(d) }.getOrNull().also { con = it }
                if (k == null || !k.claimInterface(i, true)) { Thread.sleep(150); continue }
                val s = Scsi(k, i, sale, entra)
                if (vuelta > 1) s.saludar()
                var listo = s.orden(LISTO)
                if (listo < 0) { s.limpiar(); listo = s.orden(LISTO) }
                if (listo > 0) s.orden(SENTIDO, 18)                      // recoge el motivo, si no algunos no siguen
                val permitir = s.orden(PERMITIR); val fuera = s.orden(EXPULSAR)
                anotar("expulsar, intento $vuelta a los ${t()} ms: lista $listo, permitir $permitir, expulsar $fuera")
                val tope = SystemClock.elapsedRealtime() + if (fuera == 0) 2500 else 500
                while (SystemClock.elapsedRealtime() < tope && sigue()) Thread.sleep(40)
                if (!sigue()) break
                if (vuelta % 4 == 0) { anotar("reinicio del puerto: ${Motor.reiniciarPuerto(k.fileDescriptor)}"); Thread.sleep(500) }
            }
        } catch (e: Exception) { anotar("expulsar: $e") } finally { con?.close() }
        val ok = !sigue()
        anotar(if (ok) "salió del modo memoria a los ${t()} ms" else "no salió del modo memoria en ${t()} ms")
        return ok
    }

    private val LISTO = byteArrayOf(0, 0, 0, 0, 0, 0)
    private val SENTIDO = byteArrayOf(3, 0, 0, 0, 18, 0)
    private val PERMITIR = byteArrayOf(0x1E, 0, 0, 0, 0, 0)
    private val EXPULSAR = byteArrayOf(0x1B, 0, 0, 0, 2, 0)

    /** Lo mínimo del protocolo de memorias USB (Bulk-Only Transport). */
    private class Scsi(val con: UsbDeviceConnection, val i: UsbInterface, val sale: UsbEndpoint, val entra: UsbEndpoint) {
        private var ficha = 0x100

        /** 0 si la aceptó, 1 si la rechazó, -1 si no contestó. */
        fun orden(cdb: ByteArray, leer: Int = 0): Int {
            val id = ++ficha; val b = ByteArray(31)
            "USBC".toByteArray().copyInto(b)
            for (k in 0..3) { b[4 + k] = (id ushr 8 * k).toByte(); b[8 + k] = (leer ushr 8 * k).toByte() }
            if (leer > 0) b[12] = 0x80.toByte()
            b[14] = cdb.size.toByte(); cdb.copyInto(b, 15)
            if (con.bulkTransfer(sale, b, 31, 1000) != 31) { Motor.limpiarExtremo(con.fileDescriptor, sale.address); return -1 }
            if (leer > 0 && con.bulkTransfer(entra, ByteArray(512), 512, 1000) < 0) Motor.limpiarExtremo(con.fileDescriptor, entra.address)
            val r = ByteArray(512)
            repeat(3) {
                val n = con.bulkTransfer(entra, r, 512, 500)
                if (n < 0) { Motor.limpiarExtremo(con.fileDescriptor, entra.address); return@repeat }
                val suya = n >= 13 && String(r, 0, 4) == "USBS" && (0..3).all { k -> r[4 + k] == (id ushr 8 * k).toByte() }
                if (suya) return if (r[12].toInt() == 0) 0 else 1    // lo que no sea suyo era de la orden anterior
            }
            return -1
        }

        /** Lo mismo que pregunta un sistema al encontrar una memoria nueva. */
        fun saludar() { con.controlTransfer(0xA1, 0xFE, 0, i.id, ByteArray(1), 1, 500); orden(byteArrayOf(0x12, 0, 0, 0, 36, 0), 36); orden(byteArrayOf(0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0), 8) }

        fun limpiar() {
            con.controlTransfer(0x21, 0xFF, 0, i.id, null, 0, 500)
            Motor.limpiarExtremo(con.fileDescriptor, entra.address); Motor.limpiarExtremo(con.fileDescriptor, sale.address)
        }
    }
}
