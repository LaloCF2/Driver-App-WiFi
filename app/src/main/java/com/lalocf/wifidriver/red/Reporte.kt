package com.lalocf.wifidriver.red

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.lalocf.wifidriver.motor.Caja
import com.lalocf.wifidriver.motor.Consumo
import com.lalocf.wifidriver.motor.Cortes
import com.lalocf.wifidriver.motor.Paquete
import com.lalocf.wifidriver.ui.tamano
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Una hoja carta con lo medido, para mandarla a la compañía. Todo sale de mediciones guardadas; no se redondea a favor de nadie. */
object Reporte {
    private val ES = Locale("es", "MX")
    class Datos(val red: String, val pruebas: List<Resultado>, val minutos: List<Caja.Minuto>) {
        val b = pruebas.map { it.bajada }.sorted(); val mediana = if (b.isEmpty()) 0f else b[b.size / 2]; val promete = Paquete.promete
        val debajo = if (promete > 0) b.count { it < promete } else 0
        val veredicto = when {
            b.isEmpty() -> "Todavía no hay pruebas de velocidad con el adaptador en los últimos 30 días."
            promete <= 0 -> "Mediana de ${"%.1f".format(mediana)} Mbps en ${b.size} pruebas."
            mediana < promete * .8f -> "La mediana es de ${"%.1f".format(mediana)} Mbps, el ${(mediana * 100 / promete).toInt()} % de los ${"%.1f".format(promete)} Mbps contratados." + if (b.size > 1) " $debajo de ${b.size} pruebas quedaron por debajo." else ""
            mediana < promete -> "La mediana es de ${"%.1f".format(mediana)} Mbps, un poco menos de los ${"%.1f".format(promete)} Mbps contratados."
            else -> "La mediana es de ${"%.1f".format(mediana)} Mbps, igual o más de los ${"%.1f".format(promete)} Mbps contratados."
        }
    }
    /** Lee el archivo de la caja negra: fuera del hilo principal. */
    fun datos(): Datos { val r = Resultado.guardados().filter { it.red.startsWith("Adaptador") && System.currentTimeMillis() - it.cuando < 30 * 86_400_000L }; val red = r.firstOrNull()?.red?.substringAfter("· ") ?: ""; val m = Caja.leer(red); return Datos(red, r.filter { it.red.endsWith("· $red") }, m) }

    fun hacer(c: Context): Datos {
        val d = datos(); val doc = PdfDocument(); val pag = doc.startPage(PdfDocument.PageInfo.Builder(612, 792, 1).create()); dibujar(pag.canvas, d); doc.finishPage(pag); Respaldo.reporte(c).outputStream().use { doc.writeTo(it) }; doc.close(); return d
    }
    private fun dibujar(cv: Canvas, d: Datos) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val normal = Typeface.create("sans-serif", Typeface.NORMAL); val medio = Typeface.create("sans-serif-medium", Typeface.NORMAL); val tinta = 0xFF17201B.toInt(); val gris = 0xFF5C6961.toInt(); val verde = 0xFF178A36.toInt(); val iz = 48f; val de = 564f
        fun t(s: String, x: Float, y: Float, tam: Float, col: Int = tinta, fuerte: Boolean = false, al: Paint.Align = Paint.Align.LEFT) { p.style = Paint.Style.FILL; p.color = col; p.textSize = tam; p.typeface = if (fuerte) medio else normal; p.textAlign = al; cv.drawText(s, x, y, p) }
        /** Parte el texto en renglones y regresa dónde quedó. */
        fun largo(s: String, y0: Float, tam: Float, col: Int): Float { p.textSize = tam; p.typeface = normal; var y = y0; var l = ""; for (w in s.split(' ')) { if (p.measureText("$l $w") > de - iz && l.isNotEmpty()) { t(l, iz, y, tam, col); y += tam * 1.4f; l = w } else l = if (l.isEmpty()) w else "$l $w"; p.textSize = tam; p.typeface = normal }; t(l, iz, y, tam, col); return y + tam * 1.4f }
        fun raya(y: Float) { p.color = 0xFFD5DCD7.toInt(); p.strokeWidth = .7f; cv.drawLine(iz, y, de, y, p) }
        val dia = SimpleDateFormat("d 'de' MMMM 'de' yyyy", ES); val corta = SimpleDateFormat("d MMM, h:mm a", ES)
        t("Mediciones de mi internet", iz, 66f, 22f, tinta, true); t("Hecho el ${dia.format(Date())} con WiFi Driver", iz, 84f, 10.5f, gris); raya(98f)
        var y = largo(d.veredicto, 122f, 13f, tinta) + 8
        val pr = d.pruebas; val x = listOf("Pruebas" to "${pr.size}", "Mejor" to if (d.b.isEmpty()) "-" else "${"%.1f".format(d.b.last())} Mbps", "Peor" to if (d.b.isEmpty()) "-" else "${"%.1f".format(d.b.first())} Mbps", "Subida" to if (pr.isEmpty()) "-" else "${"%.1f".format(pr.map { it.subida }.sorted()[pr.size / 2])} Mbps", "Ping" to if (pr.isEmpty()) "-" else "${pr.map { it.ping }.sorted()[pr.size / 2].toInt()} ms")
        x.forEachIndexed { i, (a, b) -> val q = iz + i * 103f; t(a, q, y, 10.5f, gris); t(b, q, y + 18, 15f, tinta, true) }; y += 44
        val h = Caja.porHora(d.minutos); if (h.count { it != null } >= 4) { t("Lo mejor que dio cada hora (Mbps, promedio de los días medidos)", iz, y, 11f, tinta, true); y += 12; val alto = 92f; val mas = maxOf(h.maxOf { it ?: 0f }, d.promete, 1f) * 1.08f; val an = (de - iz) / 24
            h.forEachIndexed { i, v -> val a = iz + i * an; if (v != null) { p.color = verde; val z = alto * v / mas; cv.drawRoundRect(a + 2, y + alto - z, a + an - 2, y + alto, 2f, 2f, p) }; if (i % 3 == 0) t("${if (i % 12 == 0) 12 else i % 12} ${if (i < 12) "am" else "pm"}", a + an / 2, y + alto + 12, 8f, gris, al = Paint.Align.CENTER) }
            if (d.promete > 0) { val z = y + alto - alto * d.promete / mas; p.color = 0xFFC0392B.toInt(); p.strokeWidth = 1f; cv.drawLine(iz, z, de, z, p); t("contratado: ${"%.1f".format(d.promete)}", de, z - 3, 8.5f, 0xFFC0392B.toInt(), al = Paint.Align.RIGHT) }
            y += alto + 32 }
        if (pr.isNotEmpty()) { t("Pruebas de velocidad", iz, y, 11f, tinta, true); y += 16; listOf(iz to "Fecha", 180f to "Bajada", 252f to "Subida", 324f to "Ping", 384f to "Servidor").forEach { (a, s) -> t(s, a, y, 9.5f, gris) }; y += 5; raya(y); y += 14
            val caben = ((620 - y) / 15).toInt().coerceIn(3, 18); pr.take(caben).forEach { r -> t(corta.format(Date(r.cuando)), iz, y, 10f); t("${"%.1f".format(r.bajada)} Mbps", 180f, y, 10f, if (d.promete > 0 && r.bajada < d.promete) 0xFFC0392B.toInt() else tinta); t("${"%.1f".format(r.subida)} Mbps", 252f, y, 10f); t("${r.ping.toInt()} ms", 324f, y, 10f); t(r.servidor.take(34), 384f, y, 10f); y += 15 }
            if (pr.size > caben) { t("y ${pr.size - caben} más, contadas en los totales de arriba", iz, y, 9.5f, gris); y += 15 } }
        y += 12; val arr = Cortes.arriba(); val aba = Cortes.abajo(); if (arr + aba > 3600) { t("Cortes: ${Cortes.eventos().size} registrados. Con internet el ${"%.1f".format(arr * 100.0 / (arr + aba))} % del tiempo vigilado (${(arr + aba) / 3600} h).", iz, y, 10f); y += 15 }
        val g = Consumo.desde(java.time.LocalDate.now().toEpochDay() - 29); t("Datos usados con el adaptador en 30 días: ${tamano(g.first + g.second)}.", iz, y, 10f)
        largo("Las pruebas usan servidores públicos de LibreSpeed con seis conexiones y descartan el arranque. Se midió por Wi-Fi con un adaptador AIC8800, a través del módem.", 742f, 8.5f, gris)
    }
}
