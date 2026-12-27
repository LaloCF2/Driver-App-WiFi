package com.lalocf.wifidriver.red

import android.content.Context
import android.util.Base64
import com.lalocf.wifidriver.motor.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/**
 * La configuración de un aparato a otro sin internet, sin Bluetooth y sin estar en la misma red: va en varios códigos QR
 * que se turnan en la pantalla y el otro los lee con la cámara, en el orden que caigan.
 */
object PorQr {
    private const val MARCA = "WFQ1:"; private const val PEDAZO = 144
    /** [claves]: con las contraseñas del Wi-Fi. Quien grabe la pantalla se las lleva, por eso se pregunta. */
    fun lleva(c: Context, claves: Boolean): JSONObject {
        val o = JSONObject().put("de", Pareja.yo()).put("a", Regreso.lleva(c)).put("con", Conocidos.lleva()); Mem.s("visitas")?.let { o.put("vis", it) }
        if (claves) { val g = Guardado(c); o.put("cla", JSONObject().apply { g.todas().forEach { (r, k) -> put(r, k) } }); g.secreto("repetidor")?.let { o.put("rep", it) } }
        return o
    }
    /** Un texto por código. El número al principio dice cuál es y de cuántos. */
    fun partir(o: JSONObject): List<String> {
        val z = ByteArrayOutputStream().also { b -> DeflaterOutputStream(b, Deflater(9)).use { it.write(o.toString().toByteArray()) } }.toByteArray(); val id = "%08x".format(CRC32().apply { update(z) }.value); val n = (z.size + PEDAZO - 1) / PEDAZO
        return (0 until n).map { i -> "$MARCA$id:$i:$n:" + Base64.encodeToString(z.copyOfRange(i * PEDAZO, minOf(z.size, (i + 1) * PEDAZO)), Base64.NO_WRAP) }
    }
    /** Va juntando lo que lee la cámara. */
    class Junta {
        private var id = ""; private var v: Array<ByteArray?> = arrayOfNulls(0)
        val van get() = v.count { it != null }; val total get() = v.size
        val faltan get() = v.indices.filter { v[it] == null }
        /** false si ese código no es de estos. */
        fun mete(s: String): Boolean {
            if (!s.startsWith(MARCA)) return false; val p = s.removePrefix(MARCA).split(':', limit = 4); if (p.size != 4) return false
            val i = p[1].toIntOrNull() ?: return false; val n = p[2].toIntOrNull() ?: return false; if (n !in 1..400 || i !in 0 until n) return false
            if (p[0] != id || n != v.size) { id = p[0]; v = arrayOfNulls(n) }       // el otro empezó de nuevo: lo de antes ya no sirve
            v[i] = runCatching { Base64.decode(p[3], Base64.NO_WRAP) }.getOrNull() ?: return false; return true
        }
        /** Null mientras falte algo o si llegó dañado. */
        fun lista(): JSONObject? { if (v.isEmpty() || v.any { it == null }) return null; val z = v.fold(ByteArrayOutputStream()) { a, b -> a.apply { write(b!!) } }.toByteArray(); if ("%08x".format(CRC32().apply { update(z) }.value) != id) { v = arrayOfNulls(0); return null }
            return runCatching { JSONObject(String(InflaterInputStream(z.inputStream()).use { it.readBytes() })) }.getOrNull() }
    }
    fun resumen(o: JSONObject): String { val a = o.optJSONObject("a"); val n = a?.let { x -> x.keys().asSequence().sumOf { x.optJSONObject(it)?.length() ?: 0 } } ?: 0; val k = o.optJSONObject("cla")?.length() ?: 0; val v = runCatching { JSONObject(o.optString("vis", "{}")).length() }.getOrDefault(0)
        return listOfNotNull("$n ajustes", if (k > 0) "$k ${if (k == 1) "contraseña" else "contraseñas"} de Wi-Fi" else null, if (v > 0) "$v ${if (v == 1) "casa de visita" else "casas de visita"}" else null, (o.optJSONObject("con")?.length() ?: 0).let { if (it > 0) "$it ${if (it == 1) "nombre de equipo" else "nombres de equipos"}" else null }).joinToString(", ") }
    /** Pone lo que llegó. Antes guarda un punto de regreso. En el hilo principal. */
    fun trae(c: Context, o: JSONObject) {
        val g = Guardado(c); o.optJSONObject("cla")?.let { k -> k.keys().forEach { r -> if (r.length % 2 == 0 && r.all { it in "0123456789abcdef" }) g.poner(r, k.getString(r)) } }; o.optString("rep").takeIf { it.length in 8..63 }?.let { g.secreto("repetidor", it) }
        o.optJSONObject("con")?.let { Conocidos.trae(it) }; o.optString("vis").takeIf { it.length > 2 }?.let { s -> runCatching { val m = JSONObject(Mem.s("visitas") ?: "{}"); val x = JSONObject(s); x.keys().forEach { if (!m.has(it)) m.put(it, x.get(it)) }; Mem.pon("visitas", m.toString()) } }
        o.optJSONObject("a")?.let { Regreso.trae(c, it, "Antes de traer la configuración", "Puse la configuración de ${o.optString("de", "otro aparato")}.") }
    }
}
