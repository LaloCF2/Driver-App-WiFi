package com.lalocf.wifidriver.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.lalocf.wifidriver.R

/** En tablet y DeX el contenido no se estira de lado a lado. */
class Centrado(c: Context, hijo: View) : FrameLayout(c) {
    init { addView(hijo, LayoutParams(TODO, JUSTO)) }
    override fun onMeasure(w: Int, h: Int) {
        val lado = ((MeasureSpec.getSize(w) - dp(620)) / 2).coerceAtLeast(0)
        if (paddingLeft != lado) setPadding(lado, 0, lado, 0)
        super.onMeasure(w, h)
    }
}

/** Una pantalla completa: título y contenido que se desliza. Con [atras] lleva flecha y tapa a las demás. */
abstract class Pagina(c: Context, titulo: String, private val atras: (() -> Unit)? = null) : LinearLayout(c) {
    val cuerpo = c.columna()
    private val desliza = ScrollView(c).apply { isFillViewport = true; clipToPadding = false; addView(Centrado(c, cuerpo)) }
    protected val cabeza = c.fila()

    init {
        orientation = VERTICAL; setBackgroundColor(Color.FONDO); isClickable = true
        cabeza.apply {
            minimumHeight = dp(52)
            if (atras != null) addView(context.icono(R.drawable.ic_atras, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Regresar"; tocable(0, 24) { atras.invoke() } }, medidas(dp(48), dp(48), izq = dp(8)))
            addView(context.texto(titulo, if (atras == null) 22f else 18f, Color.TEXTO, true).apply { encabezado() }, medidas(0, JUSTO, 1f, izq = dp(if (atras == null) 20 else 6), der = dp(12)))
        }
        addView(Centrado(c, cabeza), medidas(TODO, JUSTO)); addView(desliza, medidas(TODO, 0, 1f)); margenes(0, 0)
        cuerpo.setPadding(dp(20), dp(6), dp(20), dp(24))
    }
    open fun margenes(arriba: Int, abajo: Int) { setPadding(0, arriba + dp(6), 0, 0); desliza.setPadding(0, 0, 0, abajo) }
    /** Se ve: aquí empieza lo que gasta (ping, consultas). */
    open fun alMostrar() {}
    open fun alOcultar() {}
    /** Cambió algo del adaptador. */
    open fun alCambiar() {}
    fun arriba() = desliza.smoothScrollTo(0, 0)
    fun salir(f: () -> Unit) { animate().alpha(0f).translationY(dp(14).toFloat()).setStartDelay(0).setDuration(180).withEndAction(f).start() }

    fun parrafo(s: String, arriba: Int = 0, color: Int = Color.SUAVE) = context.texto(s, 15f, color).apply { setLineSpacing(0f, 1.18f) }.also { cuerpo.addView(it, medidas(TODO, JUSTO, arriba = dp(arriba))) }
    fun seccion(s: String) = context.texto(s, 16f, Color.TEXTO, true).apply { encabezado() }.also { cuerpo.addView(it, medidas(TODO, JUSTO, arriba = dp(26), abajo = dp(10), izq = dp(4))) }
    fun tarjeta(arriba: Int = 0, f: LinearLayout.() -> Unit) = context.tarjeta(f).also { cuerpo.addView(it, medidas(TODO, JUSTO, arriba = dp(arriba))) }
}

fun Context.tarjeta(f: LinearLayout.() -> Unit = {}) = columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(0, dp(6), 0, dp(6)); clipToOutline = true; f() }

/** Nombre a la izquierda y dato a la derecha. El dato se puede cambiar con la etiqueta. */
fun Context.renglon(nombre: String, valor: String = "", color: Int = Color.TEXTO): LinearLayout = fila {
    setPadding(dp(18), dp(10), dp(18), dp(10))
    addView(texto(nombre, 15f, Color.SUAVE), medidas(JUSTO, JUSTO, der = dp(16)))
    addView(texto(valor, 15f, color).apply { gravity = Gravity.END; fontFeatureSettings = "tnum"; tag = "v"; setTextIsSelectable(true) }, medidas(0, JUSTO, 1f))
}
val View.dato: TextView get() = findViewWithTag("v")

fun Context.boton(t: String, fuerte: Boolean = false, f: () -> Unit) = texto(t, 16f, if (fuerte) Color.VERDE_TINTA else Color.TEXTO, true).apply {
    gravity = Gravity.CENTER; tocable(if (fuerte) Color.VERDE else Color.PIEZA_ALTA, 26, 0, if (fuerte) 0x33000000 else 0x33FFFFFF) { f() }
}
fun Context.enlace(t: String, f: () -> Unit) = texto(t, 15f, Color.VERDE, true).apply { gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); minHeight = dp(48); tocable(0, 24) { f() } }

/** Renglón que lleva a otra pantalla. */
fun Context.opcion(icono: Int, titulo: String, nota: String, f: () -> Unit) = fila {
    setPadding(dp(16), dp(12), dp(12), dp(12)); minimumHeight = dp(68); tocable(0, 14) { f() }
    if (icono != 0) addView(icono(icono, Color.VERDE), medidas(dp(24), dp(24), der = dp(16)))
    addView(columna { addView(texto(titulo, 16f, Color.TEXTO, true)); if (nota.isNotEmpty()) addView(texto(nota, 14f, Color.SUAVE).apply { tag = "nota" }, medidas(TODO, JUSTO, arriba = dp(1))) }, medidas(0, JUSTO, 1f, der = dp(8)))
    addView(icono(R.drawable.ic_sigue, Color.SUAVE, 20))
}

fun Context.interruptor(titulo: String, nota: String, puesto: Boolean, f: (Boolean) -> Unit): View = fila {
    setPadding(dp(18), dp(12), dp(14), dp(12)); minimumHeight = dp(64)
    val s = Switch(context).apply {
        isChecked = puesto; isClickable = false; isFocusable = false; background = null
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.VERDE, Color.SUAVE))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.VERDE, Color.SUAVE))
    }
    addView(columna { addView(texto(titulo, 16f)); if (nota.isNotEmpty()) addView(texto(nota, 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.12f) }, medidas(TODO, JUSTO, arriba = dp(2))) }, medidas(0, JUSTO, 1f, der = dp(12)))
    addView(s); tocable(0, 14) { s.isChecked = !s.isChecked; f(s.isChecked) }
}

/** Varias opciones, una sola puesta. */
class Segmentos(c: Context, private val textos: List<String>, inicial: Int, private val f: (Int) -> Unit) : LinearLayout(c) {
    private var puesto = inicial
    init { background = placa(Color.FONDO, dp(22).toFloat(), Color.LINEA, dp(1)); setPadding(dp(4), dp(4), dp(4), dp(4)); pintar() }
    fun poner(i: Int) { if (i != puesto) { puesto = i; pintar() } }
    private fun pintar() {
        removeAllViews()
        textos.forEachIndexed { i, t ->
            val si = i == puesto
            addView(context.texto(t, 14f, if (si) Color.VERDE_TINTA else Color.TEXTO, si).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(dp(4), 0, dp(4), 0); isSelected = si; tocable(if (si) Color.VERDE else 0, 18) { if (i != puesto) { puesto = i; pintar(); f(i) } } }, medidas(0, dp(40), 1f))
        }
    }
}
fun Context.eleccion(titulo: String, nota: String, textos: List<String>, inicial: Int, f: (Int) -> Unit): View = columna {
    setPadding(dp(18), dp(12), dp(18), dp(14)); addView(texto(titulo, 16f)); if (nota.isNotEmpty()) addView(texto(nota, 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.12f) }, medidas(TODO, JUSTO, arriba = dp(2)))
    addView(Segmentos(context, textos, inicial, f), medidas(TODO, JUSTO, arriba = dp(10)))
}

/** Ventana chica con contenido propio. */
class Hoja(c: Context, titulo: String, teclado: Boolean = false, f: LinearLayout.(Hoja) -> Unit) : Dialog(c, android.R.style.Theme_Material_Dialog_NoActionBar) {
    init {
        val ctx = context
        val col = ctx.columna { setPadding(dp(24), dp(22), dp(24), dp(18)); background = placa(Color.PIEZA, dp(28).toFloat()); addView(ctx.texto(titulo, 20f, Color.TEXTO, true)); f(this@Hoja) }
        setContentView(ScrollView(ctx).apply { addView(col) })
        window?.run {
            setBackgroundDrawable(ColorDrawable(0)); setDimAmount(.6f); val m = ctx.resources.displayMetrics; setLayout(minOf(m.widthPixels - ctx.dp(24), ctx.dp(460)), JUSTO)
            if (teclado) setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        col.entrar(); show()
    }
}
fun Context.campo(pista: String, valor: String = "", secreto: Boolean = false) = EditText(this).apply {
    setText(valor); setSelection(text.length); hint = pista; textSize = 17f; setTextColor(Color.TEXTO); setHintTextColor(Color.SUAVE); isSingleLine = true
    background = placa(Color.FONDO, dp(16).toFloat(), Color.LINEA, dp(1)); setPadding(dp(18), dp(15), dp(18), dp(15)); inputType = InputType.TYPE_CLASS_TEXT or if (secreto) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
}

/** Barra de abajo. */
class Barra(c: Context, private val partes: List<Pair<Int, String>>, private val f: (Int) -> Unit) : LinearLayout(c) {
    private var puesto = 0
    init { setBackgroundColor(Color.PIEZA); gravity = Gravity.CENTER_HORIZONTAL; pintar() }
    fun poner(i: Int) { puesto = i; pintar() }
    private fun pintar() {
        removeAllViews()
        partes.forEachIndexed { i, (ic, t) ->
            val col = if (i == puesto) Color.VERDE else Color.SUAVE
            addView(context.columna {
                gravity = Gravity.CENTER; tocable(0, 16) { f(i) }; isSelected = i == puesto; contentDescription = t
                addView(context.icono(ic, col), medidas(dp(24), dp(24))); addView(context.texto(t, 12f, col, i == puesto).apply { gravity = Gravity.CENTER; maxLines = 1; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }, medidas(JUSTO, JUSTO, arriba = dp(3)))
            }, medidas(0, dp(62), 1f).apply { })
        }
        for (i in 0 until childCount) (getChildAt(i).layoutParams as LayoutParams).let { it.width = 0 }
    }
    override fun onMeasure(w: Int, h: Int) { val lado = ((MeasureSpec.getSize(w) - dp(620)) / 2).coerceAtLeast(dp(4)); if (paddingLeft != lado) setPadding(lado, paddingTop, lado, paddingBottom); super.onMeasure(w, h) }
}

fun ViewGroup.vaciar() = removeAllViews()
fun megabytes(bytesPs: Long) = (bytesPs / 1e6).let { if (it < 10) "%.2f MB/s".format(it) else "%.1f MB/s".format(it) }
fun mbps(x: Float) = when { x < 10 -> "%.2f".format(x); x < 100 -> "%.1f".format(x); else -> "%.0f".format(x) }
fun mseg(x: Float?) = if (x == null) "sin respuesta" else if (x < 10) "%.1f ms".format(x) else "%.0f ms".format(x)
fun tiempo(s: Long) = when { s < 60 -> "$s s"; s < 3600 -> "${s / 60} min"; s < 86400 -> "${s / 3600} h ${s % 3600 / 60} min"; else -> "${s / 86400} d ${s % 86400 / 3600} h" }
/** Verde, ámbar o rojo según qué tan bueno es un retraso. */
fun colorPing(x: Float?) = when { x == null -> Color.ROJO; x < 60 -> Color.VERDE; x < 130 -> Color.AMBAR; else -> Color.ROJO }
fun colorSenal(d: Int) = when { d >= -65 -> Color.VERDE; d >= -77 -> Color.AMBAR; else -> Color.ROJO }
/** Para que los lectores de pantalla brinquen de título en título. */
fun View.encabezado() { if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }

/** Campo de clave con el ojo para verla. */
class CampoClave(c: Context, pista: String) : LinearLayout(c) {
    private val campo = c.campo(pista, secreto = true).apply { background = null; typeface = android.graphics.Typeface.DEFAULT }
    val texto get() = campo.text.toString()
    init {
        gravity = Gravity.CENTER_VERTICAL; background = placa(Color.FONDO, dp(16).toFloat(), Color.LINEA, dp(1)); addView(campo, medidas(0, JUSTO, 1f)); var ver = false
        addView(c.icono(R.drawable.ic_ojo, Color.SUAVE).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Mostrar clave"
            tocable(0, 24) {
                ver = !ver; val s = campo.selectionStart; campo.inputType = InputType.TYPE_CLASS_TEXT or if (ver) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
                campo.typeface = android.graphics.Typeface.DEFAULT; campo.setSelection(s); imageTintList = ColorStateList.valueOf(if (ver) Color.VERDE else Color.SUAVE)
            }
        }, medidas(dp(48), dp(48), der = dp(4)))
    }
}
