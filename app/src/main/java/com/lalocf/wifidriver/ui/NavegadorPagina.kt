package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.*
import org.json.JSONArray
import org.json.JSONTokener

/** Manchas de luz con los colores del tema que se mueven muy despacio detrás del inicio. */
@SuppressLint("ViewConstructor")
class AuroraView(c: Context) : View(c) {
    private class Mancha(val x: Float, val y: Float, val r: Float, val vel: Float, val col: () -> Int, var s: Shader? = null, var de: Int = 0)
    private val v = listOf(Mancha(.22f, .30f, .62f, .17f, { Color.VERDE }), Mancha(.82f, .18f, .55f, .13f, { PALETA[0] }), Mancha(.55f, .80f, .50f, .21f, { PALETA[5] })); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val m = Matrix()
    override fun onDraw(cv: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f; val w = width.toFloat(); val h = height.toFloat()
        for ((i, q) in v.withIndex()) { val c = q.col(); if (q.s == null || q.de != c) { q.de = c; q.s = RadialGradient(0f, 0f, 1f, intArrayOf(c and 0xFFFFFF or (0x3A shl 24), c and 0xFFFFFF or (0x14 shl 24), c and 0xFFFFFF), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP) }
            val r = q.r * w; val x = w * (q.x + .10f * kotlin.math.sin(t * q.vel + i * 2f)); val y = h * (q.y + .12f * kotlin.math.cos(t * q.vel * 1.3f + i)); m.setScale(r, r); m.postTranslate(x, y); q.s!!.setLocalMatrix(m); p.shader = q.s; cv.drawCircle(x, y, r, p) }
        if (isShown && ValueAnimator.areAnimatorsEnabled()) postInvalidateDelayed(33)
    }
}

/** La rayita de carga: avanza suave y se desvanece al terminar. */
@SuppressLint("ViewConstructor")
class CargaView(c: Context) : View(c) {
    private var meta = 0f; private var va = 0f; private var luz = 0f; private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun poner(f: Float) { if (f < meta && f < .2f) va = 0f; meta = f; invalidate() }
    override fun onDraw(cv: Canvas) {
        va += (meta - va) * .14f; luz += ((if (meta >= 1f || meta <= 0f) 0f else 1f) - luz) * .10f; if (luz < .01f) { if (meta >= 1f) va = 0f; return }
        p.color = Color.VERDE and 0xFFFFFF or ((255 * luz).toInt() shl 24); cv.drawRoundRect(-height.toFloat(), 0f, width * va, height.toFloat(), height / 2f, height / 2f, p); postInvalidateOnAnimation()
    }
}

private fun iconoTipo(tipo: String, nombre: String): Int { val e = nombre.substringAfterLast('.', "").lowercase(); return when { tipo.startsWith("image/") || e in setOf("jpg", "jpeg", "png", "gif", "webp") -> R.drawable.ic_camara; tipo.startsWith("video/") || tipo.startsWith("audio/") || e in setOf("mp4", "mkv", "webm", "mp3", "m4a", "ogg") -> R.drawable.ic_video; e == "apk" || e == "xapk" -> R.drawable.ic_apps; else -> R.drawable.ic_bajar } }

/** Un navegador chico: se busca, se entra y lo que se baja lo descarga la app en partes. */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled", "SetTextI18n")
class NavegadorPagina(c: Context, private val casa: Anfitrion, inicial: String? = null) : PaginaViva(c, "Navegador", casa, 500) {
    private val marco = FrameLayout(c); private var web: WebView? = null; private val carga = CargaView(c); private val dir = c.campo("Busca o escribe una dirección"); private val candado = c.icono(R.drawable.ic_lupa, Color.SUAVE, 18); private val recarga = c.icono(R.drawable.ic_recarga, Color.TEXTO)
    private val portada = c.columna(); private val capa = FrameLayout(c); private val pistas = c.columna(); private val tapa = ScrollView(c)
    private val barra = c.fila(); private lateinit var bAtras: View; private lateinit var bAdelante: View; private lateinit var bBajar: View; private val cuantas = c.texto("", 11f, Color.VERDE_TINTA, true)
    private val lleno = Llenado(c); private val tiraTexto = c.texto("", 14f, Color.TEXTO, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE; fontFeatureSettings = "tnum" }; private val tira = c.fila { background = lleno; clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat()) }; setPadding(dp(16), 0, dp(6), 0); visibility = GONE }
    private var pendiente: String? = inicial; private var enPortada = true; private var aqui = ""; private var escritorio = false; private var fallo: View? = null; private var pantalla: View? = null; private var alSalirPantalla: WebChromeClient.CustomViewCallback? = null; private var borrado = false; private var abajo = 0; private var teclado = 0

    init {
        // El encabezado de siempre se cambia por la barra de direcciones, y el contenido llena lo que queda
        cabeza.removeAllViews(); getChildAt(1).visibility = GONE
        cabeza.setPadding(dp(6), dp(2), dp(6), dp(8))
        cabeza.addView(c.icono(R.drawable.ic_cruz, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Regresar"; tocable(0, 24) { casa.cerrar() } }, medidas(dp(46), dp(46)))
        cabeza.addView(c.fila { background = placa(Color.PIEZA, dp(23).toFloat(), Color.LINEA, dp(1)); addView(candado, medidas(dp(18), dp(18), izq = dp(16))); dir.apply { background = null; setPadding(dp(10), 0, dp(14), 0); textSize = 15f; imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI; setSelectAllOnFocus(true) }; addView(dir, medidas(0, dp(46), 1f)) }, medidas(0, dp(46), 1f))
        cabeza.addView(recarga.apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Volver a cargar"; tocable(0, 24) { if (cargando) web?.stopLoading() else if (!enPortada) { quitaFallo(); web?.reload() } } }, medidas(dp(46), dp(46)))
        addView(carga, medidas(TODO, dp(3)))
        portada.setPadding(dp(20), dp(26), dp(20), dp(24)); tapa.isFillViewport = true; tapa.addView(Centrado(c, portada)); capa.setBackgroundColor(Color.FONDO); capa.isClickable = true; capa.addView(AuroraView(c), FrameLayout.LayoutParams(TODO, TODO)); capa.addView(tapa, FrameLayout.LayoutParams(TODO, TODO)); marco.addView(capa, FrameLayout.LayoutParams(TODO, TODO))
        pistas.apply { background = placa(Color.PIEZA, dp(18).toFloat(), Color.LINEA, dp(1)); setPadding(0, dp(6), 0, dp(6)); elevation = dp(8).toFloat(); visibility = GONE; clipToOutline = true }; marco.addView(pistas, FrameLayout.LayoutParams(TODO, JUSTO).apply { setMargins(dp(12), dp(4), dp(12), 0) }); addView(marco, medidas(TODO, 0, 1f))
        tira.addView(tiraTexto, medidas(0, JUSTO, 1f, der = dp(8))); tira.addView(c.enlace("Ver") { casa.abrir(DescargasPagina(c, casa)) }); tira.isClickable = true; tira.setOnClickListener { casa.abrir(DescargasPagina(c, casa)) }; addView(tira, medidas(TODO, dp(48), arriba = dp(6), izq = dp(12), der = dp(12)))
        fun boton(res: Int, dice: String, f: () -> Unit) = c.icono(res, Color.TEXTO).apply { setPadding(dp(14), dp(13), dp(14), dp(13)); scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE; contentDescription = dice; tocable(0, 24) { f() } }
        bAtras = boton(R.drawable.ic_atras, "Página anterior") { if (!regresar()) casa.cerrar() }; bAdelante = boton(R.drawable.ic_adelante, "Página siguiente") { web?.let { if (enPortada && aqui.isNotEmpty()) verPortada(false) else if (it.canGoForward()) it.goForward() } }
        bBajar = FrameLayout(c).apply { addView(boton(R.drawable.ic_bajar, "Tus descargas") { casa.abrir(DescargasPagina(c, casa)) }, FrameLayout.LayoutParams(TODO, TODO)); cuantas.apply { gravity = Gravity.CENTER; background = placa(Color.VERDE, dp(9).toFloat()); minWidth = dp(18); setPadding(dp(4), 0, dp(4), 0); visibility = GONE; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }; addView(cuantas, FrameLayout.LayoutParams(JUSTO, dp(18), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dp(4); leftMargin = dp(14) }) }
        barra.apply { setPadding(dp(6), dp(4), dp(6), dp(4)); listOf(bAtras, bAdelante, boton(R.drawable.ic_casa, "Inicio del navegador") { verPortada(true) }, bBajar, boton(R.drawable.ic_puntos, "Más opciones") { menu() }).forEach { addView(it, medidas(0, dp(50), 1f)) } }; addView(barra, medidas(TODO, JUSTO))

        dir.setOnEditorActionListener { _, a, e -> if (a == EditorInfo.IME_ACTION_GO || e?.keyCode == KeyEvent.KEYCODE_ENTER) { if (e == null || e.action == KeyEvent.ACTION_DOWN) dir.text.toString().trim().let { if (it.isNotEmpty()) ir(Navega.aDonde(it)) }; true } else false }
        dir.setOnFocusChangeListener { _, si -> if (si) { dir.setText(if (enPortada) "" else aqui); dir.selectAll() } else { titula(); pistas.visibility = GONE } }
        dir.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}; override fun afterTextChanged(s: Editable?) { if (dir.hasFocus()) sugiere(s.toString()) } })
        setOnApplyWindowInsetsListener { _, i -> if (Build.VERSION.SDK_INT >= 30) { teclado = i.getInsets(WindowInsets.Type.ime()).bottom; acomoda() }; i }
        armaPortada()
    }
    override fun margenes(arriba: Int, abajo: Int) { setPadding(0, arriba + dp(6), 0, 0); this.abajo = abajo; if (parent != null) acomoda() }
    /** El teclado empuja la página hacia arriba y se lleva la barra, para que quepa lo que se escribe. */
    private fun acomoda() { val t = teclado > abajo; barra.visibility = if (t) GONE else VISIBLE; barra.setPadding(dp(6), dp(4), dp(6), dp(4) + abajo); setPadding(0, paddingTop, 0, if (t) teclado else 0) }
    private fun baja() { context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); dir.clearFocus() }

    // ---- la página ----
    private var cargando = false
    private fun nueva(): WebView? = runCatching { WebView(context) }.getOrNull()?.apply {
        setBackgroundColor(if (Navega.oscuro) Color.FONDO else -1); isFocusable = true; isFocusableInTouchMode = true
        settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; allowFileAccess = false; allowContentAccess = false; setSupportMultipleWindows(false); mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE; if (Build.VERSION.SDK_INT >= 33) isAlgorithmicDarkeningAllowed = Navega.oscuro }
        CookieManager.getInstance().setAcceptCookie(true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val e = r.url.scheme?.lowercase(); if (e == "http" || e == "https" || e == "about") return false
                // Una página que quiere abrir otra app: si trae su propia dirección web, se usa esa
                val otra = if (e == "intent") runCatching { Intent.parseUri(r.url.toString(), Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") }.getOrNull() else null
                if (otra?.startsWith("http") == true) v.loadUrl(otra) else if (r.isForMainFrame && r.hasGesture()) Toast.makeText(context, "Ese enlace abre otra app", Toast.LENGTH_SHORT).show(); return true
            }
            override fun onPageStarted(v: WebView, u: String?, i: android.graphics.Bitmap?) { cargando = true; quitaFallo(); aqui = u ?: ""; recarga.setImageResource(R.drawable.ic_cruz); recarga.contentDescription = "Detener"; titula() }
            override fun doUpdateVisitedHistory(v: WebView, u: String?, otra: Boolean) { aqui = u ?: aqui; titula(); flechas() }
            override fun onPageFinished(v: WebView, u: String?) { cargando = false; carga.poner(1f); recarga.setImageResource(R.drawable.ic_recarga); recarga.contentDescription = "Volver a cargar"; aqui = u ?: aqui; if (fallo == null && aqui.startsWith("http")) Navega.visito(aqui, v.title ?: ""); titula(); flechas() }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) noAbrio(r.url.toString(), if (e.errorCode == ERROR_HOST_LOOKUP) "No existe o no hay internet." else "No contestó.") }
            override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: android.net.http.SslError) { h.cancel(); if (e.url == aqui || e.url == v.url) noAbrio(e.url, "Su certificado de seguridad no es válido, así que no entro.") }
            // Si Android mata al que dibuja la página, sin esto se cierra toda la app
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { Motor.anotar("navegador: se cerró el visor"); (v.parent as? ViewGroup)?.removeView(v); v.destroy(); if (web === v) web = null; cargando = false; noAbrio(aqui, "Android cerró la página por falta de memoria."); return true }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, n: Int) = carga.poner(n / 100f)
            override fun onShowCustomView(v: View, f: CustomViewCallback) { if (pantalla != null) { f.onCustomViewHidden(); return }; pantalla = v; alSalirPantalla = f; v.setBackgroundColor(0xFF000000.toInt()); (this@NavegadorPagina.rootView as? ViewGroup)?.addView(v, ViewGroup.LayoutParams(TODO, TODO)); v.keepScreenOn = true }
            override fun onHideCustomView() = salDePantalla()
        }
        setDownloadListener { u, agente, disp, tipo, pesa -> ofrece(u, agente ?: "", disp ?: "", tipo ?: "", pesa); if (!canGoBack() && enBlanco()) verPortada(true) }
        setOnLongClickListener { sostiene(this) }
    }
    private fun enBlanco() = web?.url.let { it == null || it == "about:blank" }
    private fun ir(u: String) {
        baja(); quitaFallo(); val w = web ?: nueva()?.also { web = it; marco.addView(it, 0, FrameLayout.LayoutParams(TODO, TODO)) } ?: return Toast.makeText(context, "Este aparato no puede mostrar páginas aquí", Toast.LENGTH_LONG).show()
        aqui = u; verPortada(false); titula(); carga.poner(.08f); w.loadUrl(u)
    }
    private fun titula() {
        if (dir.hasFocus()) return
        if (enPortada) { dir.setText(""); candado.setImageResource(R.drawable.ic_lupa); candado.imageTintList = android.content.res.ColorStateList.valueOf(Color.SUAVE) }
        else { dir.setText(Navega.casa(aqui)); val s = aqui.startsWith("https"); candado.setImageResource(if (s) R.drawable.ic_candado else R.drawable.ic_info); candado.imageTintList = android.content.res.ColorStateList.valueOf(if (s) Color.VERDE else Color.AMBAR) }
    }
    private fun flechas() { recarga.alpha = if (enPortada) .35f else 1f; bAtras.alpha = if (enPortada) .35f else 1f; bAdelante.alpha = if (enPortada && aqui.isNotEmpty() || web?.canGoForward() == true) 1f else .35f }
    private fun verPortada(si: Boolean) {
        baja(); if (si) armaPortada(); enPortada = si; capa.animate().cancel(); if (si) { capa.visibility = VISIBLE; capa.alpha = 0f; capa.animate().alpha(1f).setDuration(220).start(); web?.onPause() } else { web?.onResume(); capa.animate().alpha(0f).setDuration(180).withEndAction { capa.visibility = GONE }.start() }
        titula(); flechas()
    }
    override fun regresar(): Boolean {
        if (pantalla != null) { salDePantalla(); return true }; if (dir.hasFocus()) { baja(); return true }
        if (enPortada) return false
        val w = web; if (fallo == null && w?.canGoBack() == true) w.goBack() else { quitaFallo(); verPortada(true) }; return true
    }
    private fun salDePantalla() { val v = pantalla ?: return; pantalla = null; (v.parent as? ViewGroup)?.removeView(v); alSalirPantalla?.onCustomViewHidden(); alSalirPantalla = null }
    private fun noAbrio(u: String, que: String) {
        quitaFallo(); carga.poner(1f); val c = context; fallo = c.columna { gravity = Gravity.CENTER; setBackgroundColor(Color.FONDO); setPadding(dp(32), 0, dp(32), dp(40)); isClickable = true; addView(c.icono(R.drawable.ic_mundo, Color.SUAVE, 56), medidas(dp(56), dp(56))); addView(c.texto("No abrió ${Navega.casa(u)}", 20f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(18))); addView(c.texto(que, 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Intentar otra vez", true) { ir(u) }, medidas(dp(220), dp(52), arriba = dp(22))) }.also { marco.addView(it, marco.indexOfChild(capa), FrameLayout.LayoutParams(TODO, TODO)); it.entrar() }
    }
    private fun quitaFallo() { fallo?.let { marco.removeView(it) }; fallo = null }

    // ---- el inicio ----
    private fun armaPortada() {
        val c = context; portada.vaciar(); portada.addView(c.texto("¿Qué vas a bajar?", 27f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; encabezado() }, medidas(TODO, JUSTO, arriba = dp(16)))
        portada.addView(c.texto(if (Suma.camino == Suma.LOS_DOS) "Lo que bajes aquí usa los dos internet a la vez" else "Lo que bajes aquí va en partes, varias a la vez", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(6)))
        portada.addView(c.fila { background = placa(Color.PIEZA_ALTA, dp(28).toFloat(), Color.LINEA, dp(1)); addView(c.icono(R.drawable.ic_lupa, Color.VERDE, 22), medidas(dp(22), dp(22), izq = dp(20))); addView(c.texto("Buscar en ${Navega.BUSCADORES[Navega.buscador].first}", 17f, Color.SUAVE), medidas(0, JUSTO, 1f, izq = dp(14))); contentDescription = "Buscar"; isClickable = true; setOnClickListener { dir.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(dir, 0) } }, medidas(TODO, dp(56), arriba = dp(26)))
        val v = Navega.favoritos; var f: LinearLayout? = null; val rejilla = c.columna(); (v + null).forEachIndexed { i, s -> if (i % 4 == 0) f = c.fila { gravity = Gravity.TOP }.also { rejilla.addView(it, medidas(TODO, JUSTO, arriba = dp(if (i == 0) 0 else 14))) }; f!!.addView(ficha(s), medidas(0, JUSTO, 1f)) }; repeat((4 - (v.size + 1) % 4) % 4) { f!!.addView(View(c), medidas(0, 1, 1f)) }
        portada.addView(rejilla, medidas(TODO, JUSTO, arriba = dp(28)))
        val h = Navega.historial.take(6); val u = Navega.ultima; if (u != null && web == null) portada.addView(c.tarjeta { addView(c.opcion(R.drawable.ic_reloj, "Seguir donde ibas", Navega.casa(u)) { ir(u) }) }, medidas(TODO, JUSTO, arriba = dp(26)))
        if (h.isNotEmpty()) { portada.addView(c.fila { addView(c.texto("Hace poco", 16f, Color.TEXTO, true).apply { encabezado() }, medidas(0, JUSTO, 1f, izq = dp(4))); addView(c.enlace("Ver todo") { casa.abrir(HistorialNavegador(c, casa) { x -> casa.cerrar(); ir(x) }) }) }, medidas(TODO, JUSTO, arriba = dp(18))); portada.addView(c.tarjeta { h.forEach { s -> addView(c.opcion(R.drawable.ic_mundo, s.nombre, s.casa) { ir(s.url) }.apply { findViewWithTag<TextView>("nota")?.maxLines = 1 }) } }, medidas(TODO, JUSTO, arriba = dp(4))) }
        portada.enCascada()
    }
    /** Un favorito con su inicial. Null: el de agregar. */
    private fun ficha(s: Sitio?): View { val c = context; val col = if (s == null) Color.SUAVE else PALETA[(s.casa.hashCode() and 0x7fffffff) % PALETA.size]
        return c.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(2), dp(4), dp(2), dp(4)); addView(if (s == null) c.texto("+", 26f, Color.SUAVE).apply { gravity = Gravity.CENTER; background = placa(0, dp(20).toFloat(), Color.LINEA, dp(1)) } else c.texto(s.nombre.first().uppercase(), 24f, col, true).apply { gravity = Gravity.CENTER; background = placa(col and 0xFFFFFF or (0x2E shl 24), dp(20).toFloat()) }, medidas(dp(58), dp(58))); addView(c.texto(s?.nombre ?: "Agregar", 13f, if (s == null) Color.SUAVE else Color.TEXTO).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(TODO, JUSTO, arriba = dp(7)))
            tocable(0, 16) { if (s == null) agrega() else ir(s.url) }; if (s != null) { isLongClickable = true; setOnLongClickListener { Hoja(c, s.nombre) { h -> addView(c.texto(s.url, 13f, Color.SUAVE).apply { maxLines = 2 }, medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(8))); addView(c.opcion(R.drawable.ic_cruz, "Quitar de favoritos", "La página no se borra, solo el acceso") { h.dismiss(); Navega.favorito(s.url, s.nombre); armaPortada() }) }; true } } } }
    private fun agrega() = Hoja(context, "Nuevo favorito", true) { h -> val n = context.campo("Nombre"); val u = context.campo("direccion.com"); addView(u, medidas(TODO, JUSTO, arriba = dp(12))); addView(n, medidas(TODO, JUSTO, arriba = dp(10))); addView(context.boton("Guardar", true) { val x = u.text.toString().trim(); if ('.' !in x || ' ' in x) Toast.makeText(context, "Escribe una dirección, como gamebanana.com", Toast.LENGTH_SHORT).show() else { val d = Navega.aDonde(x); if (!Navega.esFavorito(d)) Navega.favorito(d, n.text.toString()); h.dismiss(); armaPortada() } }, medidas(TODO, dp(52), arriba = dp(14))) }
    private fun sugiere(t: String) {
        pistas.vaciar(); if (t.isBlank() || t == aqui) { pistas.visibility = GONE; return }; val c = context
        fun r(ic: Int, a: String, b: String?, f: () -> Unit) = pistas.addView(c.fila { setPadding(dp(16), dp(9), dp(16), dp(9)); minimumHeight = dp(50); tocable(0, 0) { f() }; addView(c.icono(ic, Color.SUAVE, 20), medidas(dp(20), dp(20), der = dp(14))); addView(c.columna { addView(c.texto(a, 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); if (b != null) addView(c.texto(b, 13f, Color.SUAVE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) }, medidas(0, JUSTO, 1f)) })
        val d = Navega.aDonde(t); if (!d.startsWith(Navega.BUSCADORES[Navega.buscador].second)) r(R.drawable.ic_mundo, "Ir a ${t.trim()}", null) { ir(d) }; r(R.drawable.ic_lupa, "Buscar «${t.trim()}»", null) { ir(Navega.buscar(t.trim())) }; Navega.parecidos(t).forEach { s -> r(if (Navega.esFavorito(s.url)) R.drawable.ic_estrella else R.drawable.ic_reloj, s.nombre, s.casa) { ir(s.url) } }; pistas.visibility = VISIBLE
    }

    // ---- bajar ----
    private fun ofrece(u: String, agente: String, disp: String, tipo: String, pesa: Long, viene: String = aqui) {
        val c = context; if (!u.startsWith("http")) { Hoja(c, "Este no lo puedo bajar en partes") { h -> addView(c.nota("La página arma el archivo ahí mismo, sin un enlace. Ábrela en otro navegador y bájalo desde allá."), medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Abrir en otro navegador", true) { h.dismiss(); otroNavegador() }, medidas(TODO, dp(52), arriba = dp(16))); addView(c.enlace("Cerrar") { h.dismiss() }, medidas(TODO, JUSTO)) }; return }
        val ag = agente.ifEmpty { web?.settings?.userAgentString ?: "" }; Descargas.yaEsta(u)?.let { Toast.makeText(c, "Ese ya está en tus descargas", Toast.LENGTH_SHORT).show(); if (it.estado != Descarga.Estado.BAJANDO) Descargas.seguir(it); latido(); return }
        fun va(tarde: Boolean) { Descargas.agregar(u, tarde) { this.agente = ag; this.viene = viene }; vibrarSuave(c); brinca(); latido(); if (tarde) Toast.makeText(c, "Se queda para la buena hora", Toast.LENGTH_SHORT).show() }
        if (!Navega.pregunta) { va(false); return }
        val nombre = URLUtil.guessFileName(u, disp, tipo.ifEmpty { null }); val partes = if (pesa > 0) Descargas.partes(pesa) else 0
        Hoja(c, "¿Lo bajo?") { h ->
            addView(c.fila { addView(c.icono(iconoTipo(tipo, nombre), Color.VERDE, 24).apply { background = placa(Color.PIEZA_ALTA, dp(16).toFloat()); setPadding(dp(13), dp(13), dp(13), dp(13)) }, medidas(dp(52), dp(52), der = dp(14))); addView(c.columna { addView(c.texto(nombre, 16f, Color.TEXTO, true).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); addView(c.texto(listOfNotNull(if (pesa > 0) tamano(pesa) else null, Navega.casa(u)).joinToString(" · "), 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f)) }, medidas(TODO, JUSTO, arriba = dp(16)))
            if (partes > 1) addView(c.nota("Va en $partes partes a la vez" + (if (Suma.sumandoAqui(c.packageName)) ", repartidas entre el adaptador y el Wi-Fi." else ".")), medidas(TODO, JUSTO, arriba = dp(12)))
            addView(c.boton("Bajar ahora", true) { h.dismiss(); va(false) }, medidas(TODO, dp(54), arriba = dp(18))); addView(c.fila { addView(c.boton("A buena hora") { h.dismiss(); va(true) }, medidas(0, dp(50), 1f, der = dp(5))); addView(c.boton("Copiar enlace") { h.dismiss(); copiar(c, "enlace", u) }, medidas(0, dp(50), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(10)))
        }
    }
    private fun brinca() { bBajar.animate().scaleX(1.25f).scaleY(1.25f).setDuration(140).withEndAction { bBajar.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(android.view.animation.OvershootInterpolator(4f)).start() }.start() }
    /** Dejar presionado un enlace o una imagen. */
    private fun sostiene(w: WebView): Boolean {
        val r = w.hitTestResult; val u = r.extra ?: return false; val img = r.type == WebView.HitTestResult.IMAGE_TYPE || r.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE; if (!img && r.type != WebView.HitTestResult.SRC_ANCHOR_TYPE || !u.startsWith("http")) return false; val c = context
        Hoja(c, if (img) "Imagen" else "Enlace") { h -> addView(c.texto(u, 13f, Color.SUAVE).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(8))); addView(c.opcion(R.drawable.ic_bajar, if (img) "Bajar la imagen" else "Bajar lo que hay ahí", "Con WiFi Driver") { h.dismiss(); ofrece(u, "", "", if (img) "image/*" else "", -1) }); addView(c.opcion(R.drawable.ic_mundo, "Abrir", "En esta misma página") { h.dismiss(); ir(u) }); addView(c.opcion(R.drawable.ic_copiar, "Copiar el enlace", "Para pegarlo en otro lado") { h.dismiss(); copiar(c, "enlace", u) }) }; return true
    }
    /** Los archivos con enlace directo que la página ya trae. Los videos que llegan en pedacitos, como los de YouTube, no tienen uno. */
    private fun archivos() {
        val w = web ?: return; val c = context; w.evaluateJavascript(BUSCA) { t ->
            val v = runCatching { JSONArray(JSONTokener(t).nextValue() as String).let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { Triple(it.getString(0), it.getString(1), it.getString(2)) } } } }.getOrDefault(emptyList()); if (!isAttachedToWindow) return@evaluateJavascript
            Hoja(c, if (v.isEmpty()) "No encontré archivos aquí" else if (v.size == 1) "1 archivo en esta página" else "${v.size} archivos en esta página") { h -> if (v.isEmpty()) addView(c.nota("Busco videos, música y archivos con enlace directo. Si la página tiene un botón de descarga, tócalo: también lo agarro."), medidas(TODO, JUSTO, arriba = dp(6)))
                v.forEach { (u, n, k) -> val nom = URLUtil.guessFileName(u, null, null); addView(c.opcion(iconoTipo(k, nom), n.ifEmpty { nom }, if (n.isEmpty()) Navega.casa(u) else nom) { h.dismiss(); ofrece(u, "", "", k, -1) }.apply { findViewWithTag<TextView>("nota")?.maxLines = 1 }) } } }
    }
    private fun otroNavegador() { val u = aqui.ifEmpty { return }; runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(u)), "Abrir con")) } }
    private fun menu() = Hoja(context, "Navegador") { h -> val c = context; fun x(ic: Int, a: String, b: String, f: () -> Unit) { addView(c.opcion(ic, a, b) { h.dismiss(); f() }) }; setPadding(dp(8), dp(22), dp(8), dp(14)); (getChildAt(0) as? TextView)?.setPadding(dp(16), 0, 0, dp(6))
        if (!enPortada && aqui.startsWith("http")) { val f = Navega.esFavorito(aqui); x(R.drawable.ic_lupa, "Archivos en esta página", "Videos, música y descargas con enlace") { archivos() }; x(R.drawable.ic_estrella, if (f) "Quitar de favoritos" else "Guardar en favoritos", Navega.casa(aqui)) { Navega.favorito(aqui, web?.title ?: ""); Toast.makeText(c, if (f) "Ya no está en favoritos" else "Guardada en favoritos", Toast.LENGTH_SHORT).show() }
            x(R.drawable.ic_modem, if (escritorio) "Ver como teléfono" else "Ver como computadora", "Algunas páginas esconden la descarga en el teléfono") { escritorio = !escritorio; web?.settings?.apply { userAgentString = if (escritorio) WebSettings.getDefaultUserAgent(c).replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "").replace(Regex(" Version/[\\d.]+"), "") else null }; web?.reload() }
            x(R.drawable.ic_copiar, "Copiar la dirección", "Para pegarla en otro lado") { copiar(c, "dirección", aqui) }; x(R.drawable.ic_compartir, "Abrir en otro navegador", "Chrome u otro que tengas") { otroNavegador() } }
        x(R.drawable.ic_reloj, "Historial", "Por dónde has andado") { casa.abrir(HistorialNavegador(c, casa) { u -> casa.cerrar(); ir(u) }) }; x(R.drawable.ic_ajustes, "Ajustes del navegador", "Buscador, descargas y privacidad") { casa.abrir(AjustesNavegador(c, casa) { web?.let { w -> if (Build.VERSION.SDK_INT >= 33) w.settings.isAlgorithmicDarkeningAllowed = Navega.oscuro; w.setBackgroundColor(if (Navega.oscuro) Color.FONDO else -1) } }) } }

    override fun latido() {
        val v = Descargas.activas; val n = Descargas.lista.count { it.estado == Descarga.Estado.BAJANDO || it.estado == Descarga.Estado.ESPERA }; cuantas.visibility = if (n > 0) VISIBLE else GONE; if (n > 0) cuantas.di("$n")
        val d = v.firstOrNull(); if (d == null) { if (tira.visibility == VISIBLE) tira.visibility = GONE; return }; val total = v.sumOf { it.total.coerceAtLeast(0) }; val van = v.sumOf { it.hecho }; val f = if (total > 0) van.toFloat() / total else 0f; val ps = v.sumOf { it.porSegundo }
        if (tira.visibility != VISIBLE) { tira.visibility = VISIBLE; tira.entrar() }; lleno.poner(f, true, Color.VERDE, false); tiraTexto.di((if (total > 0) "${(f * 100).toInt()} %  " else "") + (if (ps > 0) "${velocidad(ps)}  " else "") + if (v.size > 1) "${v.size} archivos" else d.nombre.ifEmpty { "Preparando" })
    }
    override fun alMostrar() { super.alMostrar(); if (!enPortada) web?.onResume(); web?.resumeTimers(); pendiente?.let { pendiente = null; ir(it) } ?: run { if (enPortada) { armaPortada(); flechas() } } }
    override fun alOcultar() { super.alOcultar(); web?.onPause(); salDePantalla() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); if (borrado) return; borrado = true; salDePantalla(); web?.let { w -> w.stopLoading(); (w.parent as? ViewGroup)?.removeView(w); w.destroy() }; web = null; if (Navega.sinRastro) borrarRastro() }

    companion object {
        fun borrarRastro() { Navega.olvidar(); runCatching { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush(); WebStorage.getInstance().deleteAllData() } }
        /** Corre dentro de la página: solo junta direcciones, no toca nada. */
        private const val BUSCA = "(function(){var v=[],s={};function m(u,t,k){if(!u||s[u]||!/^https?:/i.test(u))return;s[u]=1;v.push([u,(t||'').trim().slice(0,80),k])}document.querySelectorAll('video,audio,source').forEach(function(e){if(!/\\.m3u8|\\.mpd/i.test(e.currentSrc||e.src||''))m(e.currentSrc||e.src,'',/audio/i.test(e.tagName)?'audio/*':'video/*')});document.querySelectorAll('a[href]').forEach(function(a){if(a.hasAttribute('download')||/\\.(zip|rar|7z|tar|gz|xz|apk|xapk|exe|msi|dmg|iso|img|bin|deb|jar|pdf|epub|docx?|xlsx?|pptx?|mp4|mkv|webm|avi|mov|mp3|m4a|flac|ogg|wav|ttf|otf|mcpack|mcaddon|mcworld)(\$|[?#])/i.test(a.href))m(a.href,a.innerText,'')});return JSON.stringify(v.slice(0,40))})()"
    }
}

/** Por dónde se ha andado. */
@SuppressLint("ViewConstructor")
class HistorialNavegador(c: Context, casa: Anfitrion, private val ir: (String) -> Unit) : Pagina(c, "Historial", casa::cerrar) {
    private val l = c.columna()
    init { cuerpo.addView(l, medidas(TODO, JUSTO)); arma() }
    private fun arma() { val c = context; l.vaciar(); val v = Navega.historial; if (v.isEmpty()) { l.addView(c.texto(if (Navega.sinRastro) "No se guarda nada: tienes puesto navegar sin rastro." else "Todavía no has entrado a ninguna página.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(40))); return }
        l.addView(c.tarjeta { v.forEach { s -> addView(c.opcion(R.drawable.ic_mundo, s.nombre, s.casa) { ir(s.url) }.apply { findViewWithTag<TextView>("nota")?.maxLines = 1; isLongClickable = true; setOnLongClickListener { Navega.quitar(s.url); arma(); true } }) } }, medidas(TODO, JUSTO, arriba = dp(6))); l.addView(c.nota("Deja presionada una para quitarla."), medidas(TODO, JUSTO, arriba = dp(10), izq = dp(4))); l.addView(c.boton("Borrar todo") { Navega.olvidar(); arma() }, medidas(TODO, dp(50), arriba = dp(14))) }
}

@SuppressLint("ViewConstructor")
class AjustesNavegador(c: Context, casa: Anfitrion, private val cambia: () -> Unit) : Pagina(c, "Ajustes del navegador", casa::cerrar) {
    init {
        tarjeta(6) { addView(c.eleccion("Buscador", "Con cuál se busca al escribir arriba.", Navega.BUSCADORES.map { it.first }, Navega.buscador) { Navega.buscador = it }) }
        seccion("Al bajar"); tarjeta { addView(c.interruptor("Preguntar antes de bajar", "Enseña el nombre, cuánto pesa y en cuántas partes va.", Navega.pregunta) { Navega.pregunta = it }); addView(c.eleccion("En cuántas partes", "«Auto» lo decide por lo que pesa.", listOf("Auto", "2", "4", "8", "16"), listOf(0, 2, 4, 8, 16).indexOf(Descargas.conexiones).coerceAtLeast(0)) { Descargas.conexiones = listOf(0, 2, 4, 8, 16)[it] }) }
        seccion("Las páginas"); tarjeta { if (Build.VERSION.SDK_INT >= 33) addView(c.interruptor("Páginas oscuras", "Oscurece las que no traen su propio modo oscuro.", Navega.oscuro) { Navega.oscuro = it; cambia() }); addView(c.interruptor("Navegar sin rastro", "No guarda por dónde andas, y al salir borra sesiones y cookies.", Navega.sinRastro) { Navega.sinRastro = it }) }
        cuerpo.addView(c.boton("Borrar historial, sesiones y cookies") { NavegadorPagina.borrarRastro(); Toast.makeText(c, "Listo, quedó limpio", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(52), arriba = dp(18)))
        parrafo("Usa el motor web de tu Android, por eso pesa casi nada. El bloqueo de anuncios de la app también cuida estas páginas. Google no deja iniciar sesión dentro de navegadores así: si una página te pide tu cuenta de Google, ábrela en Chrome.", 16).textSize = 14f
    }
}
