package com.lalocf.wifidriver.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lalocf.wifidriver.motor.Mem

/**
 * Colores sacados del propio adaptador: plástico negro mate y letras verdes. [Tema] puede cambiar los
 * primeros; VERDE es el color de acento, sea cual sea. BIEN siempre es verde: quiere decir "va bien".
 */
object Color {
    var FONDO = 0xFF0C0E0D.toInt(); private set
    var PIEZA = 0xFF171A18.toInt(); private set
    var PIEZA_ALTA = 0xFF212623.toInt(); private set
    var LINEA = 0xFF2C332F.toInt(); private set
    var VERDE = 0xFF39D353.toInt(); private set
    var VERDE_TINTA = 0xFF04210A.toInt(); private set
    const val BIEN = 0xFF39D353.toInt()
    fun poner(acento: Int, tinta: Int, f: IntArray) { VERDE = acento; VERDE_TINTA = tinta; FONDO = f[0]; PIEZA = f[1]; PIEZA_ALTA = f[2]; LINEA = f[3] }
    const val TEXTO = 0xFFEDF3EE.toInt()
    const val SUAVE = 0xFFA3AFA6.toInt()
    const val AMBAR = 0xFFF5B83D.toInt()
    const val ROJO = 0xFFFF7A6B.toInt()
}

/** Los colores que escogió la persona: el principal, el de la subida y el fondo. */
object Tema {
    val acentos = listOf("Verde" to 0xFF39D353.toInt(), "Azul" to 0xFF4DA3FF.toInt(), "Turquesa" to 0xFF2FD8C4.toInt(), "Morado" to 0xFFB18CFF.toInt(), "Rosa" to 0xFFFF7EB6.toInt(), "Blanco" to 0xFFE8EFEA.toInt())
    /** [tono]: de 0 a 360, o negativo si no lleva color. */
    class Fondo(val nombre: String, val tono: Float, val fuerza: Float)
    /** Los dos primeros son los de siempre. El último toma el tono del color principal. */
    val fondos = listOf(Fondo("Carbón", -1f, 0f), Fondo("Negro puro", -2f, 0f), Fondo("Medianoche", 222f, .52f), Fondo("Bosque", 150f, .5f), Fondo("Vino", 345f, .46f), Fondo("Ciruela", 280f, .44f), Fondo("Café", 28f, .42f), Fondo("Del color", -3f, .5f))
    /** Un tema completo. [otro]: el color de la subida, 0 el que combine solo. */
    class Completo(val nombre: String, val color: Int, val fondo: Int, val otro: Int = 0)
    val listos = listOf(Completo("Adaptador", 0xFF39D353.toInt(), 0), Completo("Océano", 0xFF38C6F4.toInt(), 2, 0xFFFFB45C.toInt()), Completo("Atardecer", 0xFFFF8A5C.toInt(), 4, 0xFFFFD166.toInt()), Completo("Neón", 0xFFD16BFF.toInt(), 1, 0xFF3DF5E6.toInt()), Completo("Selva", 0xFFB6E34B.toInt(), 3, 0xFF5CD6C0.toInt()), Completo("Cafecito", 0xFFE8B27A.toInt(), 6, 0xFF9CC7A5.toInt()), Completo("Hielo", 0xFFDCEBFF.toInt(), 1, 0xFF7FB2FF.toInt()), Completo("Chicle", 0xFFFF7EB6.toInt(), 5, 0xFF8FD3FF.toInt()))
    var fondo: Int get() = Mem.n("temaFondo", if (Mem.b("temaNegro", false)) 1 else 0).coerceIn(0, fondos.lastIndex); set(v) { Mem.pon("temaFondo", v); Mem.pon("temaNegro", v == 1); aplicar() }
    val negro get() = fondo == 1
    var color get() = Mem.n("temaColor", acentos[0].second); set(v) { Mem.pon("temaColor", v); aplicar() }
    var otro get() = Mem.n("temaOtro", 0); set(v) { Mem.pon("temaOtro", v); aplicar() }
    fun poner(t: Completo) { Mem.pon("temaColor", t.color); Mem.pon("temaOtro", t.otro); fondo = t.fondo }
    fun es(t: Completo) = color == t.color && fondo == t.fondo && otro == t.otro
    /** Los que la persona guardó con nombre. */
    var mios: List<Completo>
        get() = runCatching { org.json.JSONArray(Mem.s("temas") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Completo(o.getString("n"), o.getInt("c"), o.getInt("f"), o.getInt("o")) } } } }.getOrDefault(emptyList())
        set(v) = Mem.pon("temas", org.json.JSONArray().apply { v.take(24).forEach { put(org.json.JSONObject().put("n", it.nombre).put("c", it.color).put("f", it.fondo).put("o", it.otro)) } }.toString())
    fun deMatiz(h: Float) = android.graphics.Color.HSVToColor(floatArrayOf(h, .62f, .97f))
    fun matiz(c: Int = color) = FloatArray(3).also { android.graphics.Color.colorToHSV(c, it) }[0]
    /** Fondo, pieza, pieza alta y línea. El brillo es siempre el mismo, para que el texto se lea igual en todos. */
    fun tonos(i: Int, c: Int = color): IntArray {
        val f = fondos[i]; if (f.tono == -1f) return intArrayOf(0xFF0C0E0D.toInt(), 0xFF171A18.toInt(), 0xFF212623.toInt(), 0xFF2C332F.toInt()); if (f.tono == -2f) return intArrayOf(0xFF000000.toInt(), 0xFF0E100F.toInt(), 0xFF1A1E1C.toInt(), 0xFF262C29.toInt())
        val h = if (f.tono == -3f) matiz(c) else f.tono; return floatArrayOf(.066f, .115f, .165f, .225f).map { android.graphics.Color.HSVToColor(floatArrayOf(h, f.fuerza, it)) }.toIntArray()
    }
    fun tinta(c: Int): Int { val x = FloatArray(3); android.graphics.Color.colorToHSV(c, x); return if (c == acentos[0].second) 0xFF04210A.toInt() else android.graphics.Color.HSVToColor(floatArrayOf(x[0], minOf(x[1] * 1.4f, .9f), .15f)) }
    /** Bajada y subida siempre se distinguen: si el principal ya es azul, la subida va en ámbar. */
    fun pareja(c: Int, o: Int): Int { if (o != 0) return o; val x = FloatArray(3); android.graphics.Color.colorToHSV(c, x); return if (x[1] > .3f && x[0] in 165f..250f) 0xFFF5B83D.toInt() else 0xFF6FB7FF.toInt() }
    fun aplicar() { Color.poner(color, tinta(color), tonos(fondo)); PALETA[0] = pareja(color, otro); Acento.color = color and 0xFFFFFF; Acento.otro = PALETA[0] and 0xFFFFFF }
}

fun Context.dp(v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()
fun Context.dp(v: Int): Int = dp(v.toFloat())
fun View.dp(v: Int): Int = context.dp(v)

fun placa(color: Int, radio: Float, borde: Int = 0, ancho: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radio
    if (borde != 0) setStroke(ancho, borde)
}

fun View.tocable(color: Int, radio: Int, borde: Int = 0, onda: Int = 0x33FFFFFF, accion: () -> Unit) {
    val r = dp(radio).toFloat()
    background = RippleDrawable(ColorStateList.valueOf(onda), placa(color, r, borde, dp(1)), placa(-1, r))
    isClickable = true; isFocusable = true; if (color != 0) stateListAnimator = hundir()
    setOnClickListener { accion() }
}

/** Los botones se hunden un poquito al tocarlos y regresan con rebote. */
private fun View.hundir() = StateListAnimator().apply {
    fun a(e: Float, ms: Long, i: android.animation.TimeInterpolator) = ObjectAnimator.ofPropertyValuesHolder(this@hundir, PropertyValuesHolder.ofFloat(View.SCALE_X, e), PropertyValuesHolder.ofFloat(View.SCALE_Y, e)).apply { duration = ms; interpolator = i }
    addState(intArrayOf(android.R.attr.state_pressed), a(.965f, 110, android.view.animation.DecelerateInterpolator())); addState(intArrayOf(), a(1f, 320, android.view.animation.OvershootInterpolator(2.4f)))
}

fun Context.texto(s: String, tam: Float, color: Int = Color.TEXTO, negrita: Boolean = false) = TextView(this).apply {
    text = s; textSize = tam; setTextColor(color)
    typeface = if (negrita) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
}

fun Context.icono(res: Int, color: Int, tam: Int = 24) = ImageView(this).apply {
    setImageResource(res); imageTintList = ColorStateList.valueOf(color)
    layoutParams = LinearLayout.LayoutParams(dp(tam), dp(tam))
}

fun Context.columna(f: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; f() }
fun Context.fila(f: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; f() }

fun medidas(ancho: Int, alto: Int, peso: Float = 0f, arriba: Int = 0, abajo: Int = 0, izq: Int = 0, der: Int = 0) =
    LinearLayout.LayoutParams(ancho, alto, peso).apply { setMargins(izq, arriba, der, abajo) }

const val TODO = ViewGroup.LayoutParams.MATCH_PARENT
const val JUSTO = ViewGroup.LayoutParams.WRAP_CONTENT

/** Aparece subiendo un poco. Respeta el ajuste del sistema para quitar animaciones. */
fun View.entrar(retraso: Long = 0) {
    alpha = 0f; translationY = dp(14).toFloat()
    animate().alpha(1f).translationY(0f).setStartDelay(retraso).setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start()
}

/** Entra deslizándose desde un lado. [desde] en dp; negativo es desde la izquierda. */
fun View.deLado(desde: Int, ms: Long = 280) {
    alpha = 0f; translationX = dp(desde).toFloat(); translationY = 0f
    animate().alpha(1f).translationX(0f).setStartDelay(0).setDuration(ms).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
}
/** Las piezas aparecen una tras otra. */
fun ViewGroup.enCascada() { for (i in 0 until minOf(childCount, 9)) getChildAt(i).let { if (it is Columnas) it.enCascada() else it.entrar(i * 38L) } }

fun tamano(b: Long): String = when {
    b < 1000 -> "$b B"
    b < 1_000_000 -> "%.0f KB".format(b / 1e3)
    b < 1_000_000_000 -> "%.1f MB".format(b / 1e6)
    else -> "%.2f GB".format(b / 1e9)
}

fun velocidad(bytesPorSegundo: Long): String = (bytesPorSegundo * 8).let { if (it < 1_000_000) "%.0f Kbps".format(it / 1e3) else "%.1f Mbps".format(it / 1e6) }
