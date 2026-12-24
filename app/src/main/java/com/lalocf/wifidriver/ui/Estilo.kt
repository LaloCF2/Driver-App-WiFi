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

/** Colores sacados del propio adaptador: plástico negro mate y letras verdes. */
object Color {
    const val FONDO = 0xFF0C0E0D.toInt()
    const val PIEZA = 0xFF171A18.toInt()
    const val PIEZA_ALTA = 0xFF212623.toInt()
    const val LINEA = 0xFF2C332F.toInt()
    const val VERDE = 0xFF39D353.toInt()
    const val VERDE_TINTA = 0xFF04210A.toInt()
    const val TEXTO = 0xFFEDF3EE.toInt()
    const val SUAVE = 0xFFA3AFA6.toInt()
    const val AMBAR = 0xFFF5B83D.toInt()
    const val ROJO = 0xFFFF7A6B.toInt()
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
