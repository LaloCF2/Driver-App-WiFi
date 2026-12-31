package com.lalocf.wifidriver.red

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Dice si un archivo llegó entero. Solo lee: no lo abre, no lo mueve y no saca nada de adentro. */
object Revisa {
    /** [bien]: null si el archivo no trae con qué comprobarse. */
    class Dictamen(val bien: Boolean?, val texto: String)
    private class Mal(m: String) : IOException(m)
    /** [md5]: el que dio el sitio, en hexadecimal, si dio uno. [va] recibe de 0 a 1. */
    fun archivo(c: FileChannel, nombre: String, md5: String, sigue: () -> Boolean, va: (Float) -> Unit): Dictamen {
        val n = c.size(); val e = nombre.substringAfterLast('.', "").lowercase(); if (n == 0L) return Dictamen(false, "Llegó vacío.")
        return try {
            val a = trozo(c, 0, minOf(n, 512).toInt()); val inicio = String(a, Charsets.ISO_8859_1).trimStart('\uFEFF', ' ', '\r', '\n', '\t', 'ï', '»', '¿').lowercase()
            if (e !in setOf("html", "htm", "xml", "svg", "mht", "txt", "php") && (inicio.startsWith("<!doctype html") || inicio.startsWith("<html"))) return Dictamen(false, "No es el archivo: el sitio mandó una página en su lugar.")
            if (md5.length == 32) { val m = resumen(c, sigue, va); return if (m.equals(md5, true)) Dictamen(true, "Idéntico al del sitio.") else Dictamen(false, "No es igual al del sitio.") }
            fun byte(i: Int): Int { return if (i < a.size) a[i].toInt() and 0xff else -1 }; val pk = byte(0) == 0x50 && byte(1) == 0x4b
            when {
                pk || e in setOf("zip", "apk", "jar", "xapk", "apks") -> zip(c, sigue, va)
                byte(0) == 0x37 && byte(1) == 0x7a && byte(2) == 0xbc -> siete(c)
                e == "7z" -> throw Mal("no empieza como un 7z")
                byte(0) == 0x1f && byte(1) == 0x8b -> gz(c, sigue, va)
                inicio.startsWith("rar!") -> { val v5 = byte(6) == 1; val f = trozo(c, maxOf(0, n - 32), minOf(n, 32).toInt()); val hay = if (v5) (0..f.size - 7).any { f[it + 4].toInt() == 3 && f[it + 5].toInt() == 5 } else (0..f.size - 7).any { f[it].toInt() == 0xc4 - 256 && f[it + 1].toInt() == 0x3d && f[it + 2].toInt() == 0x7b }; if (hay) Dictamen(true, "El RAR tiene principio y final.") else Dictamen(null, "Es un RAR y pesa lo que debe; por dentro no lo puedo comprobar.") }
                e == "rar" -> throw Mal("no empieza como un RAR")
                n > 12 && String(a, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> cajas(c)
                e == "pdf" -> if (!inicio.startsWith("%pdf")) throw Mal("no empieza como un PDF") else if ("%%EOF" !in String(trozo(c, maxOf(0, n - 2048), minOf(n, 2048).toInt()), Charsets.ISO_8859_1)) throw Mal("le falta el final") else Dictamen(true, "El PDF tiene principio y final.")
                byte(0) == 0x89 && inicio.length > 3 && inicio.substring(1, 4) == "png" -> if ("IEND" in String(trozo(c, maxOf(0, n - 64), minOf(n, 64).toInt()), Charsets.ISO_8859_1)) Dictamen(true, "La imagen está completa.") else throw Mal("le falta el final")
                else -> Dictamen(null, "Pesa lo que debe. Este tipo de archivo no trae con qué comprobarse por dentro.")
            }
        } catch (x: Mal) { Dictamen(false, "Está dañado: ${x.message}.") } catch (x: DataFormatException) { Dictamen(false, "Está dañado por dentro.") } catch (x: java.nio.BufferUnderflowException) { Dictamen(false, "Está cortado.") }
    }
    private fun trozo(c: FileChannel, desde: Long, n: Int): ByteArray { val b = ByteBuffer.allocate(n); var o = desde; while (b.hasRemaining()) { val k = c.read(b, o); if (k < 0) throw Mal("está cortado"); o += k }; return b.array() }
    private fun de(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    private fun corto(b: ByteBuffer, i: Int) = b.getShort(i).toInt() and 0xffff
    private fun largo(b: ByteBuffer, i: Int) = b.getInt(i).toLong() and 0xffffffffL
    private fun resumen(c: FileChannel, sigue: () -> Boolean, va: (Float) -> Unit): String { val m = MessageDigest.getInstance("MD5"); val b = ByteBuffer.allocate(1 shl 18); var o = 0L; val n = c.size(); while (o < n) { if (!sigue()) throw InterruptedException(); b.clear(); val k = c.read(b, o); if (k < 0) break; m.update(b.array(), 0, k); o += k; va(o.toFloat() / n) }; return m.digest().joinToString("") { "%02x".format(it) } }

    /** Recorre la lista del final y comprueba la suma de cada archivo de adentro, desinflando en memoria. */
    private fun zip(c: FileChannel, sigue: () -> Boolean, va: (Float) -> Unit): Dictamen {
        val n = c.size(); if (n < 22) throw Mal("está cortado"); val t = minOf(n, 65_557).toInt(); val f = trozo(c, n - t, t); val fb = de(f); var i = t - 22; while (i >= 0 && fb.getInt(i) != 0x06054b50) i--; if (i < 0) throw Mal("le falta el final")
        var cuantos = corto(fb, i + 10).toLong(); var tam = largo(fb, i + 12); var ini = largo(fb, i + 16); val finZip = n - t + i
        if ((cuantos == 0xffffL || tam == 0xffffffffL || ini == 0xffffffffL) && i >= 20 && fb.getInt(i - 20) == 0x07064b50) { val z = de(trozo(c, fb.getLong(i - 12), 56)); if (z.getInt(0) != 0x06064b50) throw Mal("su lista está dañada"); cuantos = z.getLong(32); tam = z.getLong(40); ini = z.getLong(48) }
        if (ini + tam > finZip || tam > 200_000_000) throw Mal("su lista está dañada"); val sobra = if (cuantos > 0 && de(trozo(c, ini, 4)).getInt(0) != 0x02014b50) finZip - tam - ini else 0L; if (sobra < 0) throw Mal("su lista está dañada")
        val d = de(trozo(c, ini + sobra, tam.toInt())); var o = 0; var k = 0; var clave = false; var raros = 0; val sale = ByteArray(1 shl 16); val entra = ByteBuffer.allocate(1 shl 17)
        while (o + 46 <= tam && d.getInt(o) == 0x02014b50) {
            if (!sigue()) throw InterruptedException()
            val bandera = corto(d, o + 8); val modo = corto(d, o + 10); val crc = largo(d, o + 16); var chico = largo(d, o + 20); val grande = largo(d, o + 24); val ln = corto(d, o + 28); val lx = corto(d, o + 30); val lc = corto(d, o + 32); var donde = largo(d, o + 42)
            if (chico == 0xffffffffL || donde == 0xffffffffL || grande == 0xffffffffL) { var x = o + 46 + ln; val fin = x + lx; while (x + 4 <= fin) { val id = corto(d, x); val l = corto(d, x + 2); if (id == 1) { var y = x + 4; if (grande == 0xffffffffL) y += 8; if (chico == 0xffffffffL) { chico = d.getLong(y); y += 8 }; if (donde == 0xffffffffL) donde = d.getLong(y); break }; x += 4 + l } }
            o += 46 + ln + lx + lc; k++; va(k.toFloat() / cuantos.coerceAtLeast(1))
            if (bandera and 1 == 1) { clave = true; continue }; if (modo != 0 && modo != 8) { raros++; continue }
            val h = de(trozo(c, donde + sobra, 30)); if (h.getInt(0) != 0x04034b50) throw Mal("uno de los archivos de adentro no está en su lugar")
            var p = donde + sobra + 30 + corto(h, 26) + corto(h, 28); var falta = chico; if (p + falta > n) throw Mal("está cortado"); val s = CRC32(); val inf = if (modo == 8) Inflater(true) else null
            try { while (falta > 0 && inf?.finished() != true) { if (!sigue()) throw InterruptedException(); entra.clear(); entra.limit(minOf(entra.capacity().toLong(), falta).toInt()); val q = c.read(entra, p); if (q <= 0) throw Mal("está cortado"); p += q; falta -= q
                if (inf == null) s.update(entra.array(), 0, q) else { inf.setInput(entra.array(), 0, q); while (true) { val m = inf.inflate(sale); if (m > 0) s.update(sale, 0, m) else if (inf.finished() || inf.needsInput() || inf.needsDictionary()) break } } } } finally { inf?.end() }
            if (s.value != crc) { val nom = runCatching { String(d.array(), o - 46 - ln - lx - lc + 46, ln, Charsets.UTF_8).substringAfterLast('/') }.getOrDefault(""); throw Mal("no cuadra ${if (nom.isEmpty()) "un archivo de adentro" else "«${nom.take(40)}»"}") }
        }
        if (k.toLong() != cuantos && cuantos < 0xffff) throw Mal("a su lista le faltan archivos")
        return if (clave) Dictamen(null, "Trae contraseña, así que por dentro no lo puedo comprobar. Tiene principio y final.") else Dictamen(true, if (k == 1) "Comprobé el archivo de adentro y está bien." else "Comprobé los $k archivos de adentro y están bien." + if (raros > 0) " Menos $raros, que usan otra forma de comprimir." else "")
    }
    private fun siete(c: FileChannel): Dictamen { val h = trozo(c, 0, 32); val b = de(h); val s = CRC32().apply { update(h, 12, 20) }; if (s.value != largo(b, 8)) throw Mal("su principio no cuadra"); val o = b.getLong(12); val t = b.getLong(20); if (o < 0 || t < 0 || 32 + o + t > c.size()) throw Mal("está cortado"); if (t in 1..50_000_000) { val f = trozo(c, 32 + o, t.toInt()); if (CRC32().apply { update(f) }.value != largo(b, 28)) throw Mal("su lista no cuadra") }; return Dictamen(true, "El 7z está completo y su lista cuadra.") }
    private fun gz(c: FileChannel, sigue: () -> Boolean, va: (Float) -> Unit): Dictamen {
        val n = c.size(); var o = 0L; val i = object : java.io.InputStream() { override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }; override fun read(b: ByteArray, a: Int, l: Int): Int { val k = c.read(ByteBuffer.wrap(b, a, l), o); if (k > 0) o += k; return k } }
        try { java.util.zip.GZIPInputStream(i, 1 shl 16).use { g -> val b = ByteArray(1 shl 16); while (g.read(b) >= 0) { if (!sigue()) throw InterruptedException(); va(o.toFloat() / n) } } } catch (e: IOException) { throw Mal("no cuadra por dentro") }; return Dictamen(true, "Comprobado por dentro, está bien.")
    }
    /** Los videos MP4 son cajas una tras otra: si la última se sale del archivo, está cortado. */
    private fun cajas(c: FileChannel): Dictamen { val n = c.size(); var o = 0L; var indice = false; var datos = false; while (o < n) { if (o + 8 > n) throw Mal("está cortado"); val b = ByteBuffer.wrap(trozo(c, o, 8)); var t = b.getInt(0).toLong() and 0xffffffffL; val k = String(b.array(), 4, 4, Charsets.ISO_8859_1); if (t == 1L) t = ByteBuffer.wrap(trozo(c, o + 8, 8)).getLong(0) else if (t == 0L) t = n - o; if (t < 8 || o + t > n) throw Mal("el video está cortado"); if (k == "moov" || k == "moof") indice = true; if (k == "mdat") datos = true; o += t }; return if (indice && datos) Dictamen(true, "El video está completo.") else if (!indice) throw Mal("al video le falta su índice") else Dictamen(null, "Pesa lo que debe.") }
}
