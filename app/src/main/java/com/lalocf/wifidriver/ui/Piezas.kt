package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.lalocf.wifidriver.R

/** En tablet y DeX el contenido no se estira de lado a lado. */
class Centrado(c: Context, hijo: View, private val maximo: Int = 620) : FrameLayout(c) {
    init { addView(hijo, LayoutParams(TODO, JUSTO)) }
    override fun onMeasure(w: Int, h: Int) {
        val lado = ((MeasureSpec.getSize(w) - dp(maximo)) / 2).coerceAtLeast(0)
        if (paddingLeft != lado) setPadding(lado, 0, lado, 0)
        super.onMeasure(w, h)
    }
}

/** Acomoda grupos en una columna, o en dos si la pantalla es ancha, siempre en la más corta. */
class Columnas(c: Context, private val parejo: Boolean = false, private val entre: Int = 0) : ViewGroup(c) {
    override fun onMeasure(w: Int, h: Int) {
        val an = MeasureSpec.getSize(w); val dos = an >= dp(760); val hueco = dp(24); val cada = if (dos) (an - hueco) / 2 else an; val alto = IntArray(2)
        for (i in 0 until childCount) getChildAt(i).let { v -> v.measure(MeasureSpec.makeMeasureSpec(cada, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)); val k = if (dos && (if (parejo) i % 2 == 1 else alto[1] < alto[0])) 1 else 0; v.tag = k * (cada + hueco) to alto[k]; alto[k] += v.measuredHeight + entre }
        setMeasuredDimension(an, maxOf(alto[0], alto[1]))
    }
    override fun onLayout(cambio: Boolean, l: Int, t: Int, r: Int, b: Int) { for (i in 0 until childCount) getChildAt(i).let { v -> val (x, y) = v.tag as Pair<*, *>; v.layout(x as Int, y as Int, x + v.measuredWidth, y + v.measuredHeight) } }
}

/** La pantalla de inicio: todo en una columna, o el dibujo a la izquierda y los datos a la derecha si cabe. */
class DosPartes(c: Context, private val una: View, private val otra: View) : ViewGroup(c) {
    init { addView(una); addView(otra) }
    override fun onMeasure(w: Int, h: Int) {
        val an = MeasureSpec.getSize(w); val libre = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED); val uno = minOf(an, dp(620)); val lado = minOf((an - dp(24)) / 2, dp(540))
        fun mide(v: View, x: Int) = v.measure(MeasureSpec.makeMeasureSpec(x, MeasureSpec.EXACTLY), libre)
        mide(otra, if (an >= dp(840)) lado else uno); partido = an >= dp(840) && otra.measuredHeight > dp(90); if (!partido) mide(otra, uno); mide(una, if (partido) lado else uno)
        setMeasuredDimension(an, maxOf(if (partido) maxOf(una.measuredHeight, otra.measuredHeight) else una.measuredHeight + otra.measuredHeight, if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else 0))
    }
    private var partido = false
    override fun onLayout(cambio: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val an = r - l
        if (partido) { val x = (an - una.measuredWidth * 2 - dp(24)) / 2; una.layout(x, 0, x + una.measuredWidth, una.measuredHeight); val y = dp(40); val x2 = x + una.measuredWidth + dp(24); otra.layout(x2, y, x2 + otra.measuredWidth, y + otra.measuredHeight) }
        else { val x = (an - una.measuredWidth) / 2; una.layout(x, 0, x + una.measuredWidth, una.measuredHeight); otra.layout(x, una.measuredHeight, x + otra.measuredWidth, una.measuredHeight + otra.measuredHeight) }
    }
}

/** Algo que no se desliza, puesto fuera de la lista: pasar el dedo encima hacia arriba o abajo mueve la lista igual. */
open class Arrastra(c: Context, private val lista: ScrollView) : FrameLayout(c) {
    private val roce = android.view.ViewConfiguration.get(c).scaledTouchSlop; private var x0 = 0f; private var y0 = 0f
    private val mueve = android.view.GestureDetector(c, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: android.view.MotionEvent) = true
        override fun onScroll(a: android.view.MotionEvent?, b: android.view.MotionEvent, x: Float, y: Float): Boolean { lista.scrollBy(0, y.toInt()); return true }
        override fun onFling(a: android.view.MotionEvent?, b: android.view.MotionEvent, x: Float, y: Float): Boolean { lista.fling(-y.toInt()); return true }
    })
    override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) { x0 = e.x; y0 = e.y; mueve.onTouchEvent(e); lista.fling(0) }
        return e.actionMasked == android.view.MotionEvent.ACTION_MOVE && e.pointerCount == 1 && kotlin.math.abs(e.y - y0) > roce && kotlin.math.abs(e.y - y0) > kotlin.math.abs(e.x - x0) * 1.3f
    }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: android.view.MotionEvent) = mueve.onTouchEvent(e) || true
}

/**
 * La parte de arriba del inicio: el nombre y el dibujo. Se queda a la vista aunque se deslice lo de abajo; solo se hace más chico,
 * para dejarle lugar a las opciones. Va encima de la lista, así que nada se vuelve a medir mientras se mueve.
 */
@SuppressLint("ViewConstructor")
class CabezaFija(c: Context, private val lista: ScrollView, private val arriba: View, private val dibujo: View, private val suelto: View, private val alto: Int) : Arrastra(c, lista) {
    private var margen = 0; private var corte = 0f; private val p = android.graphics.Paint(); private var ancho = 0; private var seVa = false
    val entero get() = dp(48) + dp(alto)
    init { setWillNotDraw(false); addView(arriba, LayoutParams(TODO, dp(48))); addView(dibujo, LayoutParams(TODO, dp(alto))); addView(suelto, LayoutParams(JUSTO, dp(48), Gravity.TOP or Gravity.END).apply { marginEnd = dp(20) }); lista.setOnScrollChangeListener { _, _, _, _, _ -> acomoda() } }
    fun poner(m: Int) { margen = m; arriba.translationY = m.toFloat(); layoutParams?.let { it.height = m + entero; layoutParams = it }; acomoda() }
    fun acomoda() {
        val y = lista.scrollY.toFloat(); val hay = resources.configuration.screenHeightDp; seVa = hay < 560; val chico = dp(minOf(alto, maxOf(150, hay * 21 / 100))).toFloat(); val h = if (seVa) dp(alto).toFloat() else (dp(alto) - y).coerceIn(chico, dp(alto).toFloat()); val e = h / dp(alto)
        translationY = if (seVa) -y else 0f; dibujo.pivotX = dibujo.width / 2f; dibujo.pivotY = 0f; dibujo.scaleX = e; dibujo.scaleY = e; dibujo.translationY = (margen + dp(48)).toFloat()
        corte = margen + dp(48) + h; suelto.translationY = corte - dp(48); invalidate()
    }
    override fun onLayout(b: Boolean, l: Int, t: Int, r: Int, d: Int) { super.onLayout(b, l, t, r, d); acomoda() }
    override fun onDraw(k: android.graphics.Canvas) {
        p.shader = null; p.color = Color.FONDO; k.drawRect(0f, 0f, width.toFloat(), corte, p)
        if (!seVa && lista.scrollY > 0) { val z = dp(16).toFloat(); p.shader = android.graphics.LinearGradient(0f, corte, 0f, corte + z, Color.FONDO, Color.FONDO and 0xFFFFFF, android.graphics.Shader.TileMode.CLAMP); k.drawRect(0f, corte, width.toFloat(), corte + z, p) }
    }
    /** Debajo del dibujo mandan las opciones; encima, arrastrar también las mueve. */
    override fun dispatchTouchEvent(e: android.view.MotionEvent) = if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN && e.y > corte) false else super.dispatchTouchEvent(e)
}

/** Una pantalla completa: título y contenido que se desliza. Con [atras] lleva flecha y tapa a las demás. */
abstract class Pagina(c: Context, titulo: String, private val atras: (() -> Unit)? = null, ancha: Boolean = false, private val tope: Int = if (ancha) 1160 else 620) : LinearLayout(c) {
    val cuerpo = c.columna()
    private val desliza = ScrollView(c).apply { isFillViewport = true; clipToPadding = false; addView(Centrado(c, cuerpo, tope)) }
    /** Donde caen [seccion], [tarjeta] y [parrafo]. */
    private var destino: LinearLayout = cuerpo
    fun Columnas.grupo(f: () -> Unit) { val g = context.columna(); addView(g); val a = destino; destino = g; f(); destino = a }
    protected val cabeza = c.fila()

    init {
        orientation = VERTICAL; setBackgroundColor(Color.FONDO); isClickable = true
        cabeza.apply {
            minimumHeight = dp(52)
            if (atras != null) addView(context.icono(R.drawable.ic_atras, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Regresar"; tocable(0, 24) { atras.invoke() } }, medidas(dp(48), dp(48), izq = dp(8)))
            addView(context.texto(titulo, if (atras == null) 22f else 18f, Color.TEXTO, true).apply { encabezado() }, medidas(0, JUSTO, 1f, izq = dp(if (atras == null) 20 else 6), der = dp(12)))
        }
        addView(Centrado(c, cabeza, tope), medidas(TODO, JUSTO)); addView(desliza, medidas(TODO, 0, 1f)); margenes(0, 0)
        cuerpo.setPadding(dp(20), dp(6), dp(20), dp(24))
    }
    /** Un dibujo que se queda arriba mientras lo demás se desliza. En una pantalla bajita va con lo demás, para que quepa. */
    fun fijar(v: View, alto: Int) { val hay = resources.configuration.screenHeightDp; if (hay < 560) { cuerpo.addView(v, medidas(TODO, dp(alto))); return }; desliza.isVerticalFadingEdgeEnabled = true; desliza.setFadingEdgeLength(dp(18)); addView(Centrado(context, Arrastra(context, desliza).apply { addView(v, FrameLayout.LayoutParams(TODO, dp(minOf(alto, hay * 36 / 100))).apply { marginStart = dp(20); marginEnd = dp(20) }) }, tope), indexOfChild(desliza), medidas(TODO, JUSTO)) }
    /** Herramientas parecidas, una junto a otra, debajo del título. */
    fun pestanas(v: View) = addView(Centrado(context, v, tope), 1, medidas(TODO, JUSTO))
    open fun margenes(arriba: Int, abajo: Int) { setPadding(0, arriba + dp(6), 0, 0); desliza.setPadding(0, 0, 0, abajo) }
    /** Se ve: aquí empieza lo que gasta (ping, consultas). */
    open fun alMostrar() {}
    open fun alOcultar() {}
    /** El botón de regresar del teléfono. True: la página lo usó y sigue abierta. */
    open fun regresar() = false
    /** Cambió algo del adaptador. */
    open fun alCambiar() {}
    open fun arriba() = desliza.smoothScrollTo(0, 0)
    fun salir(f: () -> Unit) { animate().alpha(0f).translationX(dp(56).toFloat()).setStartDelay(0).setDuration(200).setInterpolator(android.view.animation.AccelerateInterpolator(1.4f)).withEndAction(f).start() }

    fun parrafo(s: String, arriba: Int = 0, color: Int = Color.SUAVE) = context.texto(s, 15f, color).apply { setLineSpacing(0f, 1.18f) }.also { destino.addView(it, medidas(TODO, JUSTO, arriba = dp(arriba))) }
    fun seccion(s: String) = context.texto(s, 16f, Color.TEXTO, true).apply { encabezado() }.also { destino.addView(it, medidas(TODO, JUSTO, arriba = dp(26), abajo = dp(10), izq = dp(4))) }
    fun tarjeta(arriba: Int = 0, f: LinearLayout.() -> Unit) = context.tarjeta(f).also { destino.addView(it, medidas(TODO, JUSTO, arriba = dp(arriba))) }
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

/** Las partes de una herramienta. La escogida queda a la vista aunque no quepan todas. */
@android.annotation.SuppressLint("ViewConstructor")
class Pestanas(c: Context, textos: List<String>, puesta: Int, alFijar: (Int) -> Unit, f: (Int) -> Unit) : android.widget.HorizontalScrollView(c) {
    init {
        isHorizontalScrollBarEnabled = false; clipToPadding = false; setPadding(dp(16), dp(2), dp(8), dp(8)); val l = c.fila()
        textos.forEachIndexed { i, t -> val si = i == puesta; l.addView(c.texto(t, 14f, if (si) Color.VERDE_TINTA else Color.TEXTO, si).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(dp(16), 0, dp(16), 0); isSelected = si; tocable(if (si) Color.VERDE else Color.PIEZA, 21) { if (!si) f(i) }; setOnLongClickListener { alFijar(i); true } }, medidas(JUSTO, dp(42), der = dp(8))) }
        addView(l); post { l.getChildAt(puesta)?.let { scrollTo((it.left - (width - it.width) / 2).coerceAtLeast(0), 0) } }
    }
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

/** Barra de abajo. La pastilla se desliza hasta la parte escogida. */
class Barra(c: Context, private val partes: List<Pair<Int, String>>, private val f: (Int) -> Unit) : LinearLayout(c) {
    private var puesto = 0; private var lugar = 0f; private var estira = 0f; private var viaje: ValueAnimator? = null; private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconos = ArrayList<ImageView>(); private val letras = ArrayList<TextView>()
    init {
        setBackgroundColor(Color.PIEZA); gravity = Gravity.CENTER_HORIZONTAL; setWillNotDraw(false)
        partes.forEachIndexed { i, (ic, t) ->
            val a = context.icono(ic, Color.SUAVE); val b = context.texto(t, 12f, Color.SUAVE).apply { gravity = Gravity.CENTER; maxLines = 1; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }; iconos += a; letras += b
            addView(context.columna { gravity = Gravity.CENTER; tocable(0, 16) { f(i) }; contentDescription = t; addView(a, medidas(dp(24), dp(24))); addView(b, medidas(JUSTO, JUSTO, arriba = dp(6))) }, medidas(0, dp(66), 1f))
        }
        pintar()
    }
    fun poner(i: Int) {
        if (i == puesto) return
        puesto = i; pintar(); viaje?.cancel(); val de = lugar
        iconos[i].apply { scaleX = .78f; scaleY = .78f; animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(OvershootInterpolator(2.6f)).start() }
        viaje = ValueAnimator.ofFloat(0f, 1f).apply { duration = 340; interpolator = android.view.animation.PathInterpolator(.3f, 0f, .1f, 1f); addUpdateListener { val t = it.animatedValue as Float; lugar = de + (i - de) * t; estira = kotlin.math.sin(t * Math.PI).toFloat() * minOf(kotlin.math.abs(i - de), 1.5f); invalidate() }; start() }
    }
    private fun pintar() { for (i in partes.indices) { val si = i == puesto; val col = if (si) Color.VERDE else Color.SUAVE; iconos[i].imageTintList = ColorStateList.valueOf(col); letras[i].setTextColor(col); letras[i].typeface = Typeface.create(if (si) "sans-serif-medium" else "sans-serif", Typeface.NORMAL); getChildAt(i).isSelected = si } }
    override fun onDraw(cv: Canvas) {
        if (childCount == 0) return
        val a = getChildAt(lugar.toInt().coerceIn(0, childCount - 1)); val x = a.left + a.width * (lugar - lugar.toInt().coerceIn(0, childCount - 1)) + a.width / 2f; val y = a.top + iconos[0].top + dp(12).toFloat(); val m = dp(27) + estira * dp(12)
        p.color = Color.VERDE and 0xFFFFFF or 0x26000000; cv.drawRoundRect(x - m, y - dp(16), x + m, y + dp(16), dp(16).toFloat(), dp(16).toFloat(), p)
    }
    override fun onMeasure(w: Int, h: Int) { val lado = ((MeasureSpec.getSize(w) - dp(620)) / 2).coerceAtLeast(dp(4)); if (paddingLeft != lado) setPadding(lado, paddingTop, lado, paddingBottom); super.onMeasure(w, h) }
}

/** Escoge entre el dibujo plano y el de volumen. */
class Interruptor3D(c: Context, puesto: Boolean, private val f: (Boolean) -> Unit) : LinearLayout(c) {
    private var tres = puesto; private var lugar = if (puesto) 1f else 0f; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val t = listOf("2D", "3D").mapIndexed { i, s -> c.texto(s, 13f, Color.SUAVE, true).apply { gravity = Gravity.CENTER; contentDescription = if (i == 0) "Dibujo plano" else "Dibujo en 3D"; isClickable = true; isFocusable = true; setOnClickListener { cambiar(i == 1) } } }
    init { setWillNotDraw(false); t.forEach { addView(it, LayoutParams(dp(42), dp(48))) }; pintar() }
    fun cambiar(a: Boolean, avisar: Boolean = true) {
        if (a == tres) return
        tres = a; pintar(); ValueAnimator.ofFloat(lugar, if (a) 1f else 0f).apply { duration = 300; interpolator = OvershootInterpolator(1.4f); addUpdateListener { lugar = it.animatedValue as Float; invalidate() }; start() }; if (avisar) f(a)
    }
    private fun pintar() = t.forEachIndexed { i, v -> val si = (i == 1) == tres; v.setTextColor(if (si) Color.VERDE_TINTA else Color.SUAVE); v.isSelected = si }
    override fun onDraw(cv: Canvas) {
        val arr = dp(8).toFloat(); val aba = height - arr; val r = (aba - arr) / 2; p.color = Color.PIEZA; cv.drawRoundRect(0f, arr, width.toFloat(), aba, r, r, p)
        val m = dp(3).toFloat(); val an = width / 2f; val x = an * lugar.coerceIn(-.05f, 1.05f); p.color = Color.VERDE; cv.drawRoundRect(x + m, arr + m, x + an - m, aba - m, r - m, r - m, p)
    }
}

fun ViewGroup.vaciar() = removeAllViews()
/** Solo si cambió: poner lo mismo también hace que se vuelva a medir y que el lector de pantalla lo repita. */
fun TextView.di(s: String) { if (text.toString() != s) text = s }
fun megabytes(bytesPs: Long) = (bytesPs / 1e6).let { if (it < 10) "%.2f MB/s".format(it) else "%.1f MB/s".format(it) }
fun mbps(x: Float) = when { x < 10 -> "%.2f".format(x); x < 100 -> "%.1f".format(x); else -> "%.0f".format(x) }
fun mseg(x: Float?) = if (x == null) "sin respuesta" else if (x < 10) "%.1f ms".format(x) else "%.0f ms".format(x)
fun tiempo(s: Long) = when { s < 60 -> "$s s"; s < 3600 -> "${s / 60} min"; s < 86400 -> "${s / 3600} h ${s % 3600 / 60} min"; else -> "${s / 86400} d ${s % 86400 / 3600} h" }
/** Verde, ámbar o rojo según qué tan bueno es un retraso. */
fun colorPing(x: Float?) = when { x == null -> Color.ROJO; x < 60 -> Color.BIEN; x < 130 -> Color.AMBAR; else -> Color.ROJO }
fun colorSenal(d: Int) = when { d >= -65 -> Color.BIEN; d >= -77 -> Color.AMBAR; else -> Color.ROJO }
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
