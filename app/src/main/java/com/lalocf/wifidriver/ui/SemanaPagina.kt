package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.widget.Toast
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Respaldo
import com.lalocf.wifidriver.red.Resultado
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.concurrent.thread

private val ES = Locale("es", "MX")

/** Los números de los últimos siete días. */
class Semana {
    val dias = Consumo.ultimos(7).map { (d, x) -> LocalDate.ofEpochDay(d) to x.first + x.second }
    val total = dias.sumOf { it.second }; val bloqueados = Filtro.bloqueadosEn(7)
    private val pruebas = Resultado.guardados().filter { System.currentTimeMillis() - it.cuando < 7 * 86_400_000L && it.red.startsWith("Adaptador") }
    val mejor = pruebas.maxOfOrNull { it.bajada }; val ping = pruebas.minOfOrNull { it.ping }
    val partidas = Diario.notas().count { it.tipo == Diario.JUEGO && it.texto.startsWith("Empezaste") && System.currentTimeMillis() - it.cuando < 7 * 86_400_000L }
    val fechas = DateTimeFormatter.ofPattern("d MMM", ES).let { f -> "${dias.first().first.format(f)} al ${dias.last().first.format(f)}".replace(".", "") }
}

/** La tarjeta. Mide 1080 x 1350 y se pinta a cualquier tamaño, así la imagen que se comparte es la misma que se ve. */
class SemanaView(c: Context, private val s: Semana) : View(c) {
    private var t = 0f; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val medio = Typeface.create("sans-serif-medium", Typeface.NORMAL); private val normal = Typeface.create("sans-serif", Typeface.NORMAL)
    init { contentDescription = "Tu semana: ${tamano(s.total)} usados y ${s.bloqueados} bloqueados" }
    fun animar() { ValueAnimator.ofFloat(0f, 1f).apply { duration = if (ValueAnimator.areAnimatorsEnabled()) 1900 else 1; interpolator = android.view.animation.LinearInterpolator(); addUpdateListener { t = it.animatedValue as Float; invalidate() }; start() } }
    override fun onMeasure(w: Int, h: Int) { val a = MeasureSpec.getSize(w); setMeasuredDimension(a, a * 5 / 4) }
    override fun onDraw(cv: Canvas) { val r = dp(24).toFloat(); val ruta = android.graphics.Path().apply { addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, android.graphics.Path.Direction.CW) }; cv.save(); cv.clipPath(ruta); cv.scale(width / 1080f, width / 1080f); tarjeta(cv, t); cv.restore() }
    fun imagen(): Bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888).also { tarjeta(Canvas(it), 1f) }

    /** Cada cosa entra a su tiempo. */
    private fun fase(t: Float, de: Float, a: Float): Float { val x = ((t - de) / (a - de)).coerceIn(0f, 1f); return 1 - (1 - x) * (1 - x) * (1 - x) }
    private fun letra(cv: Canvas, s: String, x: Float, y: Float, tam: Float, col: Int, fuerte: Boolean, a: Float = 1f, centro: Paint.Align = Paint.Align.LEFT) { p.shader = null; p.style = Paint.Style.FILL; p.typeface = if (fuerte) medio else normal; p.textSize = tam; p.textAlign = centro; p.color = col; p.alpha = (a * 255).toInt(); cv.drawText(s, x, y, p); p.alpha = 255 }
    private fun tarjeta(cv: Canvas, t: Float) {
        val ac = Color.VERDE; cv.drawColor(if (Tema.fondo == 0) 0xFF101412.toInt() else if (Tema.negro) 0xFF050605.toInt() else Color.FONDO)
        p.style = Paint.Style.FILL; p.shader = RadialGradient(860f, 210f, 760f, intArrayOf(ac and 0xFFFFFF or (0x4A shl 24), ac and 0xFFFFFF), null, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, 1080f, 1350f, p); p.shader = null
        antena(cv, fase(t, 0f, .5f))
        val a = fase(t, 0f, .3f); letra(cv, "Mi semana", 80f, 150f + 30 * (1 - a), 64f, Color.TEXTO, true, a); letra(cv, s.fechas, 80f, 206f + 30 * (1 - a), 36f, Color.SUAVE, false, a)
        val k = fase(t, .1f, .65f); val (num, uni) = tamano((s.total * k).toLong()).split(' ').let { it[0] to it.getOrElse(1) { "" } }
        letra(cv, num, 72f, 480f, 210f, ac, true, a); val w = p.measureText(num); letra(cv, uni, 72f + w + 24, 480f, 80f, ac, true, a); letra(cv, "de internet por el adaptador", 80f, 548f, 40f, Color.SUAVE, false, a)
        // Una columna por día
        val mas = s.dias.maxOf { it.second }.coerceAtLeast(1); val base = 870f; val alto = 230f; val cada = 920f / 7
        s.dias.forEachIndexed { i, (d, b) -> val e = fase(t, .2f + i * .06f, .55f + i * .06f); val h = maxOf(alto * b / mas * e, 10f); val x = 80f + i * cada; p.color = if (b == mas) ac else ac and 0xFFFFFF or (0x59 shl 24); cv.drawRoundRect(x + 12, base - h, x + cada - 12, base, 16f, 16f, p)
            letra(cv, d.format(DateTimeFormatter.ofPattern("EEE", ES)).take(3).replaceFirstChar { it.uppercase() }, x + cada / 2, base + 48, 30f, Color.SUAVE, false, 1f, Paint.Align.CENTER) }
        // Las cifras
        val n = NumberFormat.getIntegerInstance(ES); val x = listOfNotNull(n.format((s.bloqueados * k).toLong()) to "bloqueados", s.mejor?.let { mbps(it * k) to "Mbps, lo mejor" }, s.ping?.let { "${it.toInt()}" to "ms, el mejor ping" } ?: if (s.partidas > 0) "${s.partidas}" to "veces jugaste" else null)
        val an = (920f - 24 * (x.size - 1)) / x.size
        x.forEachIndexed { i, (v, q) -> val e = fase(t, .5f + i * .08f, .85f + i * .07f); val iz = 80f + i * (an + 24); val y = 980f + 40 * (1 - e); p.color = 0xFFFFFF or ((18 * e).toInt() shl 24); cv.drawRoundRect(iz, y, iz + an, y + 200, 36f, 36f, p); var tam = 74f; p.typeface = medio; p.textSize = tam; while (p.measureText(v) > an - 48 && tam > 30) { tam -= 4; p.textSize = tam }; letra(cv, v, iz + 28, y + 104, tam, Color.TEXTO, true, e); letra(cv, q, iz + 28, y + 158, 30f, Color.SUAVE, false, e) }
        letra(cv, "WiFi Driver", 80f, 1276f, 36f, Color.TEXTO, true, a); letra(cv, "por LaloCF", 1000f, 1276f, 34f, Color.SUAVE, false, a, Paint.Align.RIGHT)
    }
    private fun antena(cv: Canvas, e: Float) {
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; val c = Color.VERDE and 0xFFFFFF
        cv.save(); cv.translate(890f, 330f)
        for (s in intArrayOf(-1, 1)) { p.color = 0xFF3A433E.toInt(); p.strokeWidth = 18f; val ax = s * (26 + 62 * e); val ay = -10 - 150 * e; cv.drawLine(s * 34f, 10f, ax, ay, p); for (k in 0..1) { p.color = c or (((.75f - .32f * k) * e * 255).toInt() shl 24); p.strokeWidth = 9f; val r = 34f + 28 * k; cv.drawArc(ax - r, ay - r, ax + r, ay + r, if (s < 0) 190f else 290f, 60f, false, p) } }
        p.style = Paint.Style.FILL; p.color = 0xFF2A312D.toInt(); cv.drawRoundRect(-58f, 0f, 58f, 150f, 22f, 22f, p); p.color = 0xFFAEB8B1.toInt(); cv.drawRoundRect(-32f, 154f, 32f, 200f, 6f, 6f, p); p.color = Color.VERDE; cv.drawCircle(0f, 48f, 9f, p); p.strokeCap = Paint.Cap.BUTT; cv.restore()
    }
}

class SemanaPagina(c: Context, casa: Anfitrion) : Pagina(c, "Tu semana", casa::cerrar) {
    private val v = SemanaView(c, Semana())
    init {
        cuerpo.addView(v, medidas(TODO, JUSTO, arriba = dp(6)))
        cuerpo.addView(c.boton("Compartir como imagen", true) { compartir() }, medidas(TODO, dp(52), arriba = dp(16))); cuerpo.addView(c.boton("Verla otra vez") { v.animar() }, medidas(TODO, dp(50), arriba = dp(10)))
        parrafo("Solo lleva los números que ves: ni el nombre de tu red ni tus direcciones.", 10).textSize = 14f
    }
    override fun alMostrar() { postDelayed({ v.animar() }, 260) }
    private fun compartir() { val b = v.imagen(); thread {
        val ok = runCatching { Respaldo.semana(context.applicationContext).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.isSuccess
        post { if (!ok) Toast.makeText(context, "No se pudo hacer la imagen", Toast.LENGTH_SHORT).show() else { val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, Respaldo.uriSemana).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); i.clipData = android.content.ClipData.newRawUri("semana", Respaldo.uriSemana); context.startActivity(Intent.createChooser(i, "Compartir tu semana")) } }
    } }
}
