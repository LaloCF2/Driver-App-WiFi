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
     * Lo saca del modo memoria con la orden SCSI de "expulsar disco", igual que
     * `usb_modeswitch -K`. Después de esto se desconecta solo y vuelve como Wi-Fi.
     */
    fun expulsar(c: Context, d: UsbDevice, anotar: (String) -> Unit): Boolean {
        val con: UsbDeviceConnection = manager(c).openDevice(d) ?: return false.also { anotar("no se pudo abrir la memoria") }
        try {
            val i = (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
                ?: return false.also { anotar("no tiene interfaz de memoria") }
            val sale = bulk(i).firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: return false
            val entra = bulk(i).firstOrNull { it.direction == UsbConstants.USB_DIR_IN } ?: return false
            if (!con.claimInterface(i, true)) return false.also { anotar("el sistema no soltó la memoria") }
            var ok = false
            for ((nombre, orden) in listOf("permitir expulsión" to byteArrayOf(0x1E, 0, 0, 0, 0, 0), "expulsar" to byteArrayOf(0x1B, 0, 0, 0, 2, 0))) {
                val cbw = ByteArray(31)
                "USBC".toByteArray().copyInto(cbw)
                cbw[4] = 0x12; cbw[5] = 0x34; cbw[14] = 6
                orden.copyInto(cbw, 15)
                val n = con.bulkTransfer(sale, cbw, 31, 3000)
                val r = con.bulkTransfer(entra, ByteArray(64), 64, 3000)
                anotar("$nombre: enviado $n, respuesta $r")
                ok = n == 31
            }
            return ok
        } finally {
            con.close()
        }
    }
}
