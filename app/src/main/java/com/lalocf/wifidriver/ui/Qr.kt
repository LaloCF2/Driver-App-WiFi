package com.lalocf.wifidriver.ui

/** Códigos QR (ISO 18004) en modo de bytes con corrección M, versiones 1 a 12. No usa nada de Android. */
object Qr {
    // Por versión: bytes de corrección por bloque, y bloques de datos (cuántos, de qué largo)
    private val EC = intArrayOf(0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22)
    private val BLOQUES = arrayOf(intArrayOf(), intArrayOf(1, 16), intArrayOf(1, 28), intArrayOf(1, 44), intArrayOf(2, 32), intArrayOf(2, 43), intArrayOf(4, 27), intArrayOf(4, 31), intArrayOf(2, 38, 2, 39), intArrayOf(3, 36, 2, 37), intArrayOf(4, 43, 1, 44), intArrayOf(1, 50, 4, 51), intArrayOf(6, 36, 2, 37))
    private val ALINEA = arrayOf(intArrayOf(), intArrayOf(), intArrayOf(6, 18), intArrayOf(6, 22), intArrayOf(6, 26), intArrayOf(6, 30), intArrayOf(6, 34), intArrayOf(6, 22, 38), intArrayOf(6, 24, 42), intArrayOf(6, 26, 46), intArrayOf(6, 28, 50), intArrayOf(6, 30, 54), intArrayOf(6, 32, 58))
    private val exp = IntArray(512); private val log = IntArray(256)
    init { var x = 1; for (i in 0 until 255) { exp[i] = x; log[x] = i; x = x shl 1; if (x > 255) x = x xor 0x11d }; for (i in 255 until 512) exp[i] = exp[i - 255] }
    private fun por(a: Int, b: Int) = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]
    private fun largos(v: Int) = BLOQUES[v].let { b -> (b.indices step 2).flatMap { i -> List(b[i]) { _ -> b[i + 1] } } }

    private fun correccion(d: IntArray, n: Int): IntArray {
        var g = intArrayOf(1); for (i in 0 until n) { val q = IntArray(g.size + 1); for (j in g.indices) { q[j] = q[j] xor g[j]; q[j + 1] = q[j + 1] xor por(g[j], exp[i]) }; g = q }
        val r = IntArray(d.size + n); d.copyInto(r); for (i in d.indices) { val k = r[i]; if (k != 0) for (j in g.indices) r[i + j] = r[i + j] xor por(g[j], k) }; return r.copyOfRange(d.size, r.size)
    }

    /** Una casilla true es negra. Null si no cabe. */
    fun hacer(datos: ByteArray): Array<BooleanArray>? {
        val v = (1..12).firstOrNull { v -> datos.size + (if (v < 10) 2 else 3) <= largos(v).sum() } ?: return null
        val bits = ArrayList<Boolean>(); fun mete(x: Int, n: Int) { for (i in n - 1 downTo 0) bits += x shr i and 1 == 1 }
        val cap = largos(v).sum() * 8; mete(4, 4); mete(datos.size, if (v < 10) 8 else 16); datos.forEach { mete(it.toInt() and 255, 8) }
        mete(0, minOf(4, cap - bits.size)); while (bits.size % 8 != 0) bits += false; var r = 0xEC; while (bits.size < cap) { mete(r, 8); r = r xor 0xFD }
        val todo = IntArray(cap / 8) { i -> (0..7).fold(0) { a, k -> a * 2 + if (bits[i * 8 + k]) 1 else 0 } }
        var o = 0; val bl = largos(v).map { n -> todo.copyOfRange(o, o + n).also { o += n } }; val ec = bl.map { correccion(it, EC[v]) }
        val sale = ArrayList<Int>(); for (i in 0 until bl.maxOf { it.size }) bl.forEach { if (i < it.size) sale += it[i] }; for (i in 0 until EC[v]) ec.forEach { sale += it[i] }

        val n = 17 + 4 * v; val m = Array(n) { BooleanArray(n) }; val fijo = Array(n) { BooleanArray(n) }
        fun pon(f: Int, c: Int, x: Boolean) { m[f][c] = x; fijo[f][c] = true }
        for ((f0, c0) in listOf(0 to 0, 0 to n - 7, n - 7 to 0)) for (f in -1..7) for (c in -1..7) if (f0 + f in 0 until n && c0 + c in 0 until n) pon(f0 + f, c0 + c, f in 0..6 && c in 0..6 && (f == 0 || f == 6 || c == 0 || c == 6 || (f in 2..4 && c in 2..4)))
        for (f in ALINEA[v]) for (c in ALINEA[v]) if (!fijo[f][c] || (f == 6) != (c == 6)) { if ((f == 6 && (c == 6 || c == n - 7)) || (c == 6 && f == n - 7)) continue; for (a in -2..2) for (b in -2..2) pon(f + a, c + b, maxOf(kotlin.math.abs(a), kotlin.math.abs(b)) != 1) }
        for (i in 8 until n - 8) { if (!fijo[6][i]) pon(6, i, i % 2 == 0); if (!fijo[i][6]) pon(i, 6, i % 2 == 0) }
        pon(n - 8, 8, true); for (i in 0..8) { if (!fijo[8][i]) pon(8, i, false); if (!fijo[i][8]) pon(i, 8, false) }; for (i in 0..7) { if (!fijo[8][n - 1 - i]) pon(8, n - 1 - i, false); if (!fijo[n - 1 - i][8]) pon(n - 1 - i, 8, false) }
        if (v >= 7) { var q = v; repeat(12) { q = q shl 1 xor (q shr 11) * 0x1f25 }; val w = v shl 12 or q; for (i in 0..17) { val x = w shr i and 1 == 1; pon(i / 3, n - 11 + i % 3, x); pon(n - 11 + i % 3, i / 3, x) } }
        var k = 0; var c = n - 1; var sube = true
        while (c > 0) { if (c == 6) c--; for (j in 0 until n) { val f = if (sube) n - 1 - j else j; for (d in 0..1) if (!fijo[f][c - d]) { m[f][c - d] = k / 8 < sale.size && sale[k / 8] shr (7 - k % 8) and 1 == 1; k++ } }; sube = !sube; c -= 2 }

        fun tapa(q: Int, f: Int, c: Int) = when (q) { 0 -> (f + c) % 2; 1 -> f % 2; 2 -> c % 3; 3 -> (f + c) % 3; 4 -> (f / 2 + c / 3) % 2; 5 -> f * c % 2 + f * c % 3; 6 -> (f * c % 2 + f * c % 3) % 2; else -> ((f + c) % 2 + f * c % 3) % 2 } == 0
        fun con(q: Int): Array<BooleanArray> {
            val r2 = Array(n) { f -> BooleanArray(n) { c2 -> m[f][c2] xor (!fijo[f][c2] && tapa(q, f, c2)) } }
            var w = q; repeat(10) { w = w shl 1 xor (w shr 9) * 0x537 }; val f = (q shl 10 or w) xor 0x5412         // corrección M: 00
            fun b(i: Int) = f shr i and 1 == 1
            for (i in 0..5) r2[i][8] = b(i); r2[7][8] = b(6); r2[8][8] = b(7); r2[8][7] = b(8); for (i in 9..14) r2[8][14 - i] = b(i)
            for (i in 0..7) r2[8][n - 1 - i] = b(i); for (i in 8..14) r2[n - 15 + i][8] = b(i); r2[n - 8][8] = true; return r2
        }
        return (0..7).map(::con).minByOrNull(::castigo)
    }
    /** Qué tan difícil es de leer: rachas largas, manchas, dibujos parecidos a las esquinas y desbalance. */
    private fun castigo(m: Array<BooleanArray>): Int {
        val n = m.size; var s = 0; val a = "10111010000"; val b = "00001011101"
        for (vuelta in 0..1) for (f in 0 until n) { val l = BooleanArray(n) { if (vuelta == 0) m[f][it] else m[it][f] }; var i = 0; while (i < n) { var j = i; while (j < n && l[j] == l[i]) j++; if (j - i >= 5) s += j - i - 2; i = j }; val t = String(CharArray(n) { if (l[it]) '1' else '0' }); for (k in 0..n - 11) if (t.startsWith(a, k) || t.startsWith(b, k)) s += 40 }
        for (f in 0 until n - 1) for (c in 0 until n - 1) if (m[f][c] == m[f][c + 1] && m[f][c] == m[f + 1][c] && m[f][c] == m[f + 1][c + 1]) s += 3
        return s + kotlin.math.abs(m.sumOf { l -> l.count { it } } * 20 - n * n * 10) / (n * n) * 10
    }
    /** El texto que entienden las cámaras para conectarse. */
    fun wifi(red: String, clave: String, wpa3: Boolean): String { 
        fun e(s: String) = s.map { if (it in "\\;,:\"") "\\$it" else "$it" }.joinToString("")
        return "WIFI:T:${if (clave.isEmpty()) "nopass" else if (wpa3) "SAE" else "WPA"};S:${e(red)};${if (clave.isEmpty()) "" else "P:${e(clave)};"};" }
}
