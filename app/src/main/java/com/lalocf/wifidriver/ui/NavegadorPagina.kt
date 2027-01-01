package com.lalocf.wifidriver.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import android.view.MotionEvent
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

/** Se acuerda de los archivos que arma la página, y de su nombre, por si se descargan. */
private const val JUNTA = "(function(){if(window.__wd)return;window.__wd={};var g=console.log.bind(console),o=URL.createObjectURL;URL.createObjectURL=function(b){var u=o.call(URL,b);if(b instanceof Blob&&b.size<12e6)window.__wd[u]=b;return u};var p=HTMLAnchorElement.prototype,k=HTMLElement.prototype.click,d=EventTarget.prototype.dispatchEvent;function r(a){if(!a.hasAttribute('download'))return;window.__wdn=a.download;if(a.href.indexOf('blob:')==0)g('wifidriver-baja '+a.href)}p.click=function(){r(this);return k.call(this)};p.dispatchEvent=function(e){if(e.type=='click')r(this);return d.call(this,e)};document.addEventListener('click',function(e){var a=e.target&&e.target.closest&&e.target.closest('a[download]');if(a)r(a)},true)})()"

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

/** Una página abierta. Si Android anda corto de memoria se suelta su vista y se vuelve a cargar al regresar a ella. */
private class Pestana(var url: String = "", var titulo: String = "") { var web: WebView? = null; var portada = url.isEmpty(); var foto: Bitmap? = null; var tono = 0; var escritorio = false; var cargando = false; var estado: android.os.Bundle? = null; var vista = 0L; val nombre get() = titulo.ifEmpty { if (url.isEmpty()) "Página nueva" else Navega.casa(url) } }

/** El número de pestañas dentro de su cuadrito. */
@SuppressLint("ViewConstructor")
private class Cuenta(c: Context) : View(c) {
    private var n = 1; private val p = Paint(Paint.ANTI_ALIAS_FLAG); fun poner(x: Int) { if (x != n) { n = x; if (ValueAnimator.areAnimatorsEnabled()) { scaleX = .7f; scaleY = .7f; animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start() }; invalidate() } }
    override fun onDraw(cv: Canvas) { val x = width / 2f; val y = height / 2f; val r = dp(10).toFloat(); p.style = Paint.Style.STROKE; p.strokeWidth = dp(2) * .95f; p.color = Color.TEXTO; cv.drawRoundRect(x - r, y - r, x + r, y + r, dp(5).toFloat(), dp(5).toFloat(), p); p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD); p.textSize = dp(if (n > 9) 10 else 12).toFloat(); cv.drawText(if (n > 99) "∞" else "$n", x, y + p.textSize * .36f, p) }
}

/** Un navegador chico: se busca, se entra y lo que se baja lo descarga la app en partes. */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled", "SetTextI18n")
class NavegadorPagina(c: Context, private val casa: Anfitrion, inicial: String? = null) : PaginaViva(c, "Navegador", casa, 500) {
    private val pestanas = ArrayList<Pestana>(); private var t = Pestana(); private var web: WebView? get() = t.web; set(v) { t.web = v }
    private val cuenta = Cuenta(c); private var mesa: View? = null; private var hallar: View? = null; private var plegada = false; private var tono = Color.FONDO
    private val marco = FrameLayout(c); private val carga = CargaView(c); private val dir = c.campo("Busca o escribe una dirección"); private val candado = c.icono(R.drawable.ic_lupa, Color.SUAVE, 18); private val recarga = c.icono(R.drawable.ic_recarga, Color.TEXTO)
    private val portada = c.columna(); private val capa = FrameLayout(c); private val pistas = c.columna(); private val tapa = ScrollView(c)
    private val barra = c.fila(); private lateinit var bAtras: View; private lateinit var bAdelante: View; private lateinit var bBajar: View; private val cuantas = c.texto("", 11f, Color.VERDE_TINTA, true)
    private val lleno = Llenado(c); private val tiraTexto = c.texto("", 14f, Color.TEXTO, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE; fontFeatureSettings = "tnum" }; private val tira = c.fila { background = lleno; clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat()) }; setPadding(dp(16), 0, dp(6), 0); visibility = GONE }
    private var pendiente: String? = inicial; private var enPortada: Boolean get() = t.portada; set(v) { t.portada = v }; private var aqui: String get() = t.url; set(v) { t.url = v }; private var escritorio: Boolean get() = t.escritorio; set(v) { t.escritorio = v }; private var fallo: View? = null; private var pantalla: View? = null; private var alSalirPantalla: WebChromeClient.CustomViewCallback? = null; private var borrado = false; private var abajo = 0; private var teclado = 0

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
        tira.addView(tiraTexto, medidas(0, JUSTO, 1f, der = dp(8))); tira.addView(c.enlace("Ver") { casa.abrir(DescargasPagina(c, casa)) }); tira.isClickable = true; tira.setOnClickListener { casa.abrir(DescargasPagina(c, casa)) }; addView(tira, medidas(TODO, dp(48), arriba = dp(8), izq = dp(12), der = dp(12)))
        fun boton(res: Int, dice: String, f: () -> Unit) = c.icono(res, Color.TEXTO).apply { setPadding(dp(14), dp(13), dp(14), dp(13)); scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE; contentDescription = dice; tocable(0, 24) { f() } }
        bAtras = boton(R.drawable.ic_atras, "Página anterior") { if (!regresar()) casa.cerrar() }; bAdelante = boton(R.drawable.ic_adelante, "Página siguiente") { web?.let { if (enPortada && aqui.isNotEmpty()) verPortada(false) else if (it.canGoForward()) it.goForward() } }
        bBajar = FrameLayout(c).apply { addView(boton(R.drawable.ic_bajar, "Tus descargas") { casa.abrir(DescargasPagina(c, casa)) }, FrameLayout.LayoutParams(TODO, TODO)); cuantas.apply { gravity = Gravity.CENTER; background = placa(Color.VERDE, dp(9).toFloat()); minWidth = dp(18); setPadding(dp(4), 0, dp(4), 0); visibility = GONE; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }; addView(cuantas, FrameLayout.LayoutParams(JUSTO, dp(18), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dp(4); leftMargin = dp(14) }) }
        cuenta.apply { contentDescription = "Pestañas"; tocable(0, 24) { verMesa() } }
        barra.apply { background = placa(Color.PIEZA, dp(27).toFloat(), Color.LINEA, dp(1)); setPadding(dp(4), dp(2), dp(4), dp(2)); listOf(bAtras, bAdelante, boton(R.drawable.ic_casa, "Inicio del navegador") { verPortada(true) }, cuenta, bBajar, boton(R.drawable.ic_puntos, "Más opciones") { menu() }).forEach { addView(it, medidas(0, dp(50), 1f)) } }; addView(Centrado(c, barra, 520), medidas(TODO, JUSTO, arriba = dp(8), izq = dp(12), der = dp(12)))

        dir.setOnEditorActionListener { _, a, e -> if (a == EditorInfo.IME_ACTION_GO || e?.keyCode == KeyEvent.KEYCODE_ENTER) { if (e == null || e.action == KeyEvent.ACTION_DOWN) dir.text.toString().trim().let { if (it.isNotEmpty()) ir(Navega.aDonde(it)) }; true } else false }
        dir.setOnFocusChangeListener { _, si -> if (si) { dir.setText(if (enPortada) "" else aqui); dir.selectAll() } else { titula(); pistas.visibility = GONE } }
        dir.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}; override fun afterTextChanged(s: Editable?) { if (dir.hasFocus()) sugiere(s.toString()) } })
        setOnApplyWindowInsetsListener { _, i -> if (Build.VERSION.SDK_INT >= 30) { teclado = i.getInsets(WindowInsets.Type.ime()).bottom; acomoda() }; i }
        pestanas += Navega.abiertas.map { Pestana(it.url, it.nombre) }; pestanas += t; cuenta.poner(pestanas.size); armaPortada()
    }
    override fun margenes(arriba: Int, abajo: Int) { setPadding(0, arriba + dp(6), 0, 0); this.abajo = abajo; if (parent != null) acomoda() }
    /** El teclado empuja la página hacia arriba y se lleva la barra, para que quepa lo que se escribe. */
    private fun acomoda() { val t = teclado > abajo; val b = barra.parent as View; b.visibility = if (t || plegada || mesa != null) GONE else VISIBLE; setPadding(0, paddingTop, 0, if (t) teclado else if (plegada || mesa != null) 0 else abajo + dp(8)) }
    /** Al leer hacia abajo la barra se quita y la página llena la pantalla; con un poquito hacia arriba regresa. */
    private var plegoEn = 0L
    private fun plegar(si: Boolean) { if (si == plegada || teclado > abajo) return; plegada = si; plegoEn = SystemClock.uptimeMillis(); val b = barra.parent as View; b.animate().cancel(); if (si) b.animate().translationY(dp(80).toFloat()).alpha(0f).setDuration(170).withEndAction { if (plegada) acomoda() }.start() else { acomoda(); b.translationY = dp(60).toFloat(); b.alpha = 0f; b.animate().translationY(0f).alpha(1f).setDuration(240).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start() } }
    private fun baja() { context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); dir.clearFocus() }

    // ---- la página ----
    private var cargando: Boolean get() = t.cargando; set(v) { t.cargando = v }
    private fun nueva(p: Pestana): WebView? = runCatching { WebView(context) }.getOrNull()?.apply {
        var recorrido = 0; setOnScrollChangeListener { _, _, y, _, antes -> if (p === t && !enPortada && SystemClock.uptimeMillis() - plegoEn > 450) { val d = y - antes; recorrido = if (d > 0 == recorrido > 0) recorrido + d else d; if (y < dp(24)) plegar(false) else if (recorrido > dp(70)) plegar(true) else if (recorrido < -dp(36)) plegar(false) } }; settings.textZoom = Navega.letra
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
            override fun onPageStarted(v: WebView, u: String?, i: android.graphics.Bitmap?) { p.cargando = true; p.url = u ?: ""; p.tono = 0; v.evaluateJavascript(JUNTA, null); if (p !== t) return; plegar(false); quitaFallo(); recarga.setImageResource(R.drawable.ic_cruz); recarga.contentDescription = "Detener"; titula() }
            override fun doUpdateVisitedHistory(v: WebView, u: String?, otra: Boolean) { p.url = u ?: p.url; if (p === t) { titula(); flechas() } }
            override fun onPageCommitVisible(v: WebView, u: String?) { v.evaluateJavascript(JUNTA, null) }        // al empezar a veces todavía está la página anterior
            override fun onPageFinished(v: WebView, u: String?) { v.evaluateJavascript(JUNTA, null); p.cargando = false; p.url = u ?: p.url; p.titulo = v.title ?: ""; tomaTono(v, p); if (p !== t) { if (p.url.startsWith("http")) Navega.visito(p.url, p.titulo); return }; guardaPestanas(); carga.poner(1f); recarga.setImageResource(R.drawable.ic_recarga); recarga.contentDescription = "Volver a cargar"; aqui = u ?: aqui; if (fallo == null && aqui.startsWith("http")) Navega.visito(aqui, v.title ?: ""); titula(); flechas() }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame && p === t) noAbrio(r.url.toString(), if (e.errorCode == ERROR_HOST_LOOKUP) "No existe o no hay internet." else "No contestó.") }
            override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: android.net.http.SslError) { h.cancel(); if (p === t) if (e.url == aqui || e.url == v.url) noAbrio(e.url, "Su certificado de seguridad no es válido, así que no entro.") }
            // Si Android mata al que dibuja la página, sin esto se cierra toda la app
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { Motor.anotar("navegador: se cerró el visor"); (v.parent as? ViewGroup)?.removeView(v); v.destroy(); if (p.web === v) p.web = null; p.cargando = false; if (p === t) noAbrio(aqui, "Android cerró la página por falta de memoria."); return true }
        }
        webChromeClient = object : WebChromeClient() {
            // Android no siempre avisa de estos archivos como descarga: lo dice la propia página
            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean { val x = m.message() ?: ""; if (x.startsWith("wifidriver-baja blob:") && p === t) junta(x.substringAfter(' '), ""); return true }
            override fun onProgressChanged(v: WebView, n: Int) { if (p === t) carga.poner(n / 100f) }
            override fun onReceivedTitle(v: WebView, s: String?) { p.titulo = s ?: "" }
            override fun onReceivedIcon(v: WebView, b: Bitmap?) { if (b != null) Navega.ponerIcono(context, Navega.casa(v.url ?: return), b) }
            override fun onShowCustomView(v: View, f: CustomViewCallback) { if (pantalla != null) { f.onCustomViewHidden(); return }; pantalla = v; alSalirPantalla = f; v.setBackgroundColor(0xFF000000.toInt()); (this@NavegadorPagina.rootView as? ViewGroup)?.addView(v, ViewGroup.LayoutParams(TODO, TODO)); v.keepScreenOn = true }
            override fun onHideCustomView() = salDePantalla()
        }
        setDownloadListener { u, agente, disp, tipo, pesa -> ofrece(u, agente ?: "", disp ?: "", tipo ?: "", pesa); if (!canGoBack() && enBlanco()) verPortada(true) }
        setOnLongClickListener { sostiene(this) }
    }
    private fun enBlanco() = web?.url.let { it == null || it == "about:blank" }
    private fun ir(u: String) {
        baja(); quitaFallo(); val w = web ?: nueva(t)?.also { web = it; marco.addView(it, 0, FrameLayout.LayoutParams(TODO, TODO)) } ?: return Toast.makeText(context, "Este aparato no puede mostrar páginas aquí", Toast.LENGTH_LONG).show()
        aqui = u; verPortada(false); titula(); carga.poner(.08f); w.loadUrl(u); guardaPestanas()
    }

    // ---- pestañas ----
    private fun guardaPestanas() { Navega.abiertas = pestanas.filter { it.url.startsWith("http") }.map { Sitio(it.url, it.nombre) }; cuenta.poner(pestanas.size); cuenta.contentDescription = if (pestanas.size == 1) "Pestañas, 1 abierta" else "Pestañas, ${pestanas.size} abiertas" }
    /** Un retrato chico de la página, para reconocerla. */
    private fun retrata(p: Pestana) { val w = p.web ?: return; if (p.portada || w.width == 0 || w.height == 0) return; runCatching { val an = 360; val e = an.toFloat() / w.width; val b = Bitmap.createBitmap(an, minOf(480, (w.height * e).toInt().coerceAtLeast(60)), Bitmap.Config.RGB_565); val cv = Canvas(b); cv.scale(e, e); cv.translate(-w.scrollX.toFloat(), -w.scrollY.toFloat()); w.draw(cv); p.foto = b } }
    /** La que está puesta en la pantalla. Mientras se ven todas, puede no ser la escogida. */
    private var montada: Pestana? = t
    private fun pasa(p: Pestana) {
        if (p === montada) { t = p; cierraMesa(); return }
        cierraHallar(); quitaFallo(); salDePantalla(); montada?.let { v -> retrata(v); v.web?.let { it.onPause(); marco.removeView(it) } }; t = p; montada = p; p.vista = SystemClock.uptimeMillis(); carga.poner(1f); cierraMesa()
        if (!p.portada) { val w = p.web; if (w != null) marco.addView(w, 0, FrameLayout.LayoutParams(TODO, TODO)) else { val u = p.url; val e = p.estado; p.estado = null; val x = nueva(p); if (x != null) { p.web = x; marco.addView(x, 0, FrameLayout.LayoutParams(TODO, TODO)); if (e == null || x.restoreState(e) == null) x.loadUrl(u) } } }
        else p.web?.let { marco.addView(it, 0, FrameLayout.LayoutParams(TODO, TODO)) }
        verPortada(p.portada); plegar(false); tine(p.tono); aligera(); guardaPestanas()
    }
    /** Solo unas cuantas páginas se quedan vivas; las demás guardan dónde iban. */
    private fun aligera() { val v = pestanas.filter { it.web != null && it !== t }.sortedByDescending { it.vista }; v.drop(4).forEach { p -> val w = p.web!!; p.estado = android.os.Bundle().also { w.saveState(it) }; p.web = null; w.destroy() } }
    /** [atras]: se abre sin quitar la que se está viendo. */
    private fun otra(u: String?, atras: Boolean = false) {
        if (atras && u != null) { val p = Pestana(u); pestanas.add(pestanas.indexOf(t) + 1, p); val w = nueva(p); p.web = w; p.vista = SystemClock.uptimeMillis(); w?.loadUrl(u); aligera(); guardaPestanas(); vibrarSuave(context); Toast.makeText(context, "Abierta en otra pestaña", Toast.LENGTH_SHORT).show(); return }
        val p = pestanas.firstOrNull { it.url.isEmpty() && it !== t && u == null } ?: Pestana().also { pestanas += it }; pasa(p); if (u != null) ir(u)
    }
    private fun cierra(p: Pestana) {
        val i = pestanas.indexOf(p); if (i < 0) return
        if (p === montada) { quitaFallo(); cierraHallar(); montada = null }; p.web?.let { it.stopLoading(); marco.removeView(it); it.destroy() }; p.web = null; pestanas.removeAt(i)
        if (p === t) { val sigue = pestanas.getOrNull(i) ?: pestanas.getOrNull(i - 1) ?: Pestana().also { pestanas += it }; t = sigue; if (mesa == null) pasa(sigue) }
        guardaPestanas()
    }
    private fun verMesa() {
        if (mesa != null) { pasa(t); return }
        baja(); retrata(t); cierraHallar(); val c = context; val l = c.columna { setPadding(dp(12), dp(6), dp(12), dp(16)) }; val titulo = c.texto("", 22f, Color.TEXTO, true).apply { encabezado() }
        fun arma(entra: Boolean) {
            titulo.text = if (pestanas.size == 1) "1 pestaña" else "${pestanas.size} pestañas"; l.vaciar(); val an = width; val n = (an / dp(210)).coerceIn(2, 5); pestanas.toList().chunked(n).forEach { f -> l.addView(c.fila { gravity = Gravity.TOP; f.forEach { p -> addView(tarjetaDe(p) { cierra(p); arma(false) }, medidas(0, JUSTO, 1f, izq = dp(5), der = dp(5))) }; repeat(n - f.size) { addView(View(c), medidas(0, 1, 1f, izq = dp(5), der = dp(5))) } }, medidas(TODO, JUSTO, abajo = dp(10))) }
            if (entra) { var k = 0; for (i in 0 until l.childCount) (l.getChildAt(i) as ViewGroup).let { f -> for (j in 0 until f.childCount) f.getChildAt(j).let { v -> v.alpha = 0f; v.scaleX = .9f; v.scaleY = .9f; v.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(k++ * 30L).setDuration(260).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start() } } }
        }
        mesa = c.columna { setBackgroundColor(Color.FONDO); isClickable = true
            addView(c.fila { setPadding(dp(18), dp(4), dp(10), dp(8)); addView(titulo, medidas(0, JUSTO, 1f)); addView(c.enlace("Cerrar todas") { pestanas.toList().filter { it !== t }.forEach(::cierra); cierra(t); pasa(t) }) }); addView(ScrollView(c).apply { addView(l) }, medidas(TODO, 0, 1f))
            addView(c.fila { setPadding(dp(16), dp(8), dp(16), dp(12) + abajo); addView(c.boton("Nueva pestaña", true) { otra(null) }, medidas(0, dp(52), 1f, der = dp(10))); addView(c.boton("Listo") { pasa(t) }, medidas(dp(110), dp(52))) }) }.also { marco.addView(it, FrameLayout.LayoutParams(TODO, TODO)); it.alpha = 0f; it.animate().alpha(1f).setDuration(180).start() }
        arma(true); cabeza.visibility = GONE; acomoda()
    }
    private fun cierraMesa() { val m = mesa ?: return; mesa = null; cabeza.visibility = VISIBLE; plegada = false; (barra.parent as View).apply { translationY = 0f; alpha = 1f }; acomoda(); m.animate().alpha(0f).setDuration(170).withEndAction { marco.removeView(m) }.start() }
    /** La pestaña en chico. Se cierra con la cruz o empujándola hacia un lado. */
    @SuppressLint("ClickableViewAccessibility") private fun tarjetaDe(p: Pestana, quita: () -> Unit): View { val c = context; val sel = p === t; val casa = Navega.casa(p.url)
        val v = c.columna { background = placa(Color.PIEZA, dp(18).toFloat(), if (sel) Color.VERDE else Color.LINEA, dp(if (sel) 2 else 1)); setPadding(dp(4), dp(2), dp(4), dp(4)); clipToOutline = true; contentDescription = p.nombre + if (sel) ", la que estás viendo" else ""; isClickable = true
            addView(c.fila { addView(iconoDe(p.url, 18), medidas(dp(18), dp(18), izq = dp(9), der = dp(7))); addView(c.texto(p.nombre, 13f, Color.TEXTO, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_cruz, Color.SUAVE, 18).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Cerrar ${p.nombre}"; tocable(0, 20) { quita() } }, medidas(dp(42), dp(42))) })
            addView(FrameLayout(c).apply { background = placa(Color.FONDO, dp(14).toFloat()); clipToOutline = true; val f = p.foto; if (f != null) addView(android.widget.ImageView(c).apply { setImageBitmap(f); scaleType = android.widget.ImageView.ScaleType.MATRIX; addOnLayoutChangeListener { _, a, _, b, _, _, _, _, _ -> val e = (b - a).toFloat() / f.width; imageMatrix = Matrix().apply { setScale(e, e) } } }, FrameLayout.LayoutParams(TODO, TODO)) else addView(c.columna { gravity = Gravity.CENTER; addView(iconoDe(p.url, 34), medidas(dp(34), dp(34))); addView(c.texto(if (p.url.isEmpty()) "Inicio" else casa, 13f, Color.SUAVE).apply { gravity = Gravity.CENTER; maxLines = 1 }, medidas(TODO, JUSTO, arriba = dp(8))) }, FrameLayout.LayoutParams(TODO, TODO)) }, medidas(TODO, dp(168))) }
        v.setOnClickListener { pasa(p) }; var x0 = 0f; var y0 = 0f; var va = false
        v.setOnTouchListener { q, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; va = false; false }; MotionEvent.ACTION_MOVE -> { val d = e.rawX - x0; if (!va && kotlin.math.abs(d) > dp(12) && kotlin.math.abs(d) > kotlin.math.abs(e.rawY - y0) * 1.5f) { va = true; q.parent.requestDisallowInterceptTouchEvent(true); q.isPressed = false }; if (va) { q.translationX = d; q.alpha = 1f - (kotlin.math.abs(d) / q.width).coerceAtMost(.8f) }; va }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (va) { if (kotlin.math.abs(q.translationX) > q.width * .4f && e.actionMasked == MotionEvent.ACTION_UP) q.animate().translationX(q.width * 1.3f * (if (q.translationX > 0) 1 else -1)).alpha(0f).setDuration(150).withEndAction { quita() }.start() else q.animate().translationX(0f).alpha(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start() }; va }; else -> va } }
        return v }
    /** El icono del sitio, o un mundo si todavía no se conoce. */
    private fun iconoDe(u: String, tam: Int): View { val b = if (u.isEmpty()) null else Navega.icono(context, Navega.casa(u)); return if (b != null) android.widget.ImageView(context).apply { setImageBitmap(b); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER } else context.icono(if (u.isEmpty()) R.drawable.ic_casa else R.drawable.ic_mundo, Color.SUAVE, tam) }

    // ---- el color del sitio ----
    private fun tomaTono(v: WebView, p: Pestana) = v.evaluateJavascript("(function(){var m=document.querySelector('meta[name=theme-color]');return m?m.content:''})()") { s -> val x = s?.trim('"')?.trim() ?: ""; val h = if (Regex("#[0-9a-fA-F]{3}").matches(x)) "#" + x.drop(1).map { "$it$it" }.joinToString("") else x; p.tono = runCatching { android.graphics.Color.parseColor(h) }.getOrDefault(0); if (p === t) tine(p.tono) }
    /** El fondo de la barra toma un poco del color de la página, siempre oscuro para que se lea. */
    private fun tine(k: Int) {
        val x = FloatArray(3); android.graphics.Color.colorToHSV(k, x); val a = if (k == 0 || enPortada || x[1] < .12f) Color.FONDO else android.graphics.Color.HSVToColor(floatArrayOf(x[0], minOf(x[1], .62f), .20f)); if (a == tono) return
        val de = tono; tono = a; if (!ValueAnimator.areAnimatorsEnabled()) { setBackgroundColor(a); return }; ValueAnimator.ofObject(android.animation.ArgbEvaluator(), de, a).apply { duration = 380; addUpdateListener { setBackgroundColor(it.animatedValue as Int) }; start() }
    }

    // ---- buscar dentro de la página ----
    private fun verHallar() {
        val w = web ?: return; cierraHallar(); val c = context; val n = c.texto("", 13f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }; val e = c.campo("Buscar en la página").apply { background = null; setPadding(dp(16), 0, dp(8), 0); textSize = 15f; imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        fun b(ic: Int, dice: String, giro: Float, f: () -> Unit) = c.icono(ic, Color.TEXTO, 20).apply { rotation = giro; setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = dice; tocable(0, 22) { f() } }
        hallar = c.fila { background = placa(Color.PIEZA, dp(24).toFloat(), Color.LINEA, dp(1)); elevation = dp(8).toFloat(); addView(e, medidas(0, dp(48), 1f)); addView(n, medidas(JUSTO, JUSTO, der = dp(4))); addView(b(R.drawable.ic_atras, "Anterior", 90f) { w.findNext(false) }, medidas(dp(44), dp(44))); addView(b(R.drawable.ic_atras, "Siguiente", -90f) { w.findNext(true) }, medidas(dp(44), dp(44))); addView(b(R.drawable.ic_cruz, "Cerrar la búsqueda", 0f) { cierraHallar() }, medidas(dp(44), dp(44))) }.also { marco.addView(it, FrameLayout.LayoutParams(TODO, dp(50)).apply { setMargins(dp(12), dp(8), dp(12), 0) }); it.entrar() }
        w.setFindListener { i, total, _ -> n.di(if (total == 0) (if (e.text.isEmpty()) "" else "nada") else "${i + 1} de $total") }; e.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}; override fun afterTextChanged(s: Editable?) { w.findAllAsync(s.toString()) } }); e.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(e, 0)
    }
    private fun cierraHallar() { val v = hallar ?: return; hallar = null; web?.clearMatches(); context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); marco.removeView(v) }

    // ---- guardar para leer sin internet ----
    private fun guardaHoja() { val w = web ?: return; val c = context.applicationContext; val u = aqui; val n = t.titulo; val id = System.currentTimeMillis(); retrata(t); val f = t.foto; Toast.makeText(c, "Guardando la página…", Toast.LENGTH_SHORT).show()
        w.saveWebArchive(Guardadas.archivo(c, id).path, false) { x -> if (x != null && Guardadas.archivo(c, id).length() > 0) { Guardadas.agregar(c, id, u, n, f); vibrarSuave(c); Toast.makeText(c, "Lista para leer sin internet. Está en el inicio del navegador", Toast.LENGTH_LONG).show() } else Toast.makeText(c, "Esta página no se dejó guardar", Toast.LENGTH_LONG).show() } }
    private fun titula() {
        if (dir.hasFocus()) return
        if (enPortada) { dir.setText(""); candado.setImageResource(R.drawable.ic_lupa); candado.imageTintList = android.content.res.ColorStateList.valueOf(Color.SUAVE) }
        else { dir.setText(Navega.casa(aqui)); val s = aqui.startsWith("https"); candado.setImageResource(if (s) R.drawable.ic_candado else R.drawable.ic_info); candado.imageTintList = android.content.res.ColorStateList.valueOf(if (s) Color.VERDE else Color.AMBAR) }
    }
    private fun flechas() { recarga.alpha = if (enPortada) .35f else 1f; bAtras.alpha = if (enPortada) .35f else 1f; bAdelante.alpha = if (enPortada && aqui.isNotEmpty() || web?.canGoForward() == true) 1f else .35f }
    private fun verPortada(si: Boolean) {
        baja(); if (si) armaPortada(); enPortada = si; capa.animate().cancel(); if (si) { capa.visibility = VISIBLE; capa.alpha = 0f; capa.animate().alpha(1f).setDuration(220).start(); web?.onPause(); plegar(false); tine(0) } else { web?.onResume(); tine(t.tono); capa.animate().alpha(0f).setDuration(180).withEndAction { capa.visibility = GONE }.start() }
        titula(); flechas()
    }
    override fun regresar(): Boolean {
        if (pantalla != null) { salDePantalla(); return true }; if (hallar != null) { cierraHallar(); return true }; if (mesa != null) { pasa(t); return true }; if (dir.hasFocus()) { baja(); return true }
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
        val abiertas = pestanas.filter { it.url.startsWith("http") && it !== t || it === t && it.url.startsWith("http") }; if (abiertas.isNotEmpty()) { portada.addView(c.fila { addView(c.texto("Siguen abiertas", 16f, Color.TEXTO, true).apply { encabezado() }, medidas(0, JUSTO, 1f, izq = dp(4))); addView(c.enlace("Ver todas") { verMesa() }) }, medidas(TODO, JUSTO, arriba = dp(18)))
            portada.addView(android.widget.HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(c.fila { abiertas.sortedByDescending { it.vista }.take(12).forEach { p -> addView(c.fila { background = null; setPadding(dp(12), 0, dp(16), 0); addView(iconoDe(p.url, 20), medidas(dp(20), dp(20), der = dp(10))); addView(c.texto(p.nombre, 14f, Color.TEXTO, true).apply { maxLines = 1; maxWidth = dp(150); ellipsize = android.text.TextUtils.TruncateAt.END }); tocable(Color.PIEZA, 20, Color.LINEA) { if (p === t) verPortada(false) else pasa(p) } }, medidas(JUSTO, dp(44), der = dp(8))) } }) }, medidas(TODO, JUSTO, arriba = dp(4))) }
        val leer = Guardadas.lista; if (leer.isNotEmpty()) portada.addView(c.tarjeta { addView(c.opcion(R.drawable.ic_libro, "Para leer sin internet", if (leer.size == 1) leer[0].nombre else "${leer.size} páginas guardadas") { casa.abrir(GuardadasPagina(c, casa) { u -> casa.cerrar(); ir(u) }) }.apply { findViewWithTag<TextView>("nota")?.maxLines = 1 }) }, medidas(TODO, JUSTO, arriba = dp(18)))
        val h = Navega.historial.take(6); val u = Navega.ultima; if (u != null && web == null && abiertas.isEmpty()) portada.addView(c.tarjeta { addView(c.opcion(R.drawable.ic_reloj, "Seguir donde ibas", Navega.casa(u)) { ir(u) }) }, medidas(TODO, JUSTO, arriba = dp(26)))
        if (h.isNotEmpty()) { portada.addView(c.fila { addView(c.texto("Hace poco", 16f, Color.TEXTO, true).apply { encabezado() }, medidas(0, JUSTO, 1f, izq = dp(4))); addView(c.enlace("Ver todo") { casa.abrir(HistorialNavegador(c, casa) { x -> casa.cerrar(); ir(x) }) }) }, medidas(TODO, JUSTO, arriba = dp(18))); portada.addView(c.tarjeta { h.forEach { s -> addView(c.opcion(R.drawable.ic_mundo, s.nombre, s.casa) { ir(s.url) }.apply { findViewWithTag<TextView>("nota")?.maxLines = 1 }) } }, medidas(TODO, JUSTO, arriba = dp(4))) }
        portada.enCascada()
    }
    /** Un favorito con su inicial. Null: el de agregar. */
    private fun ficha(s: Sitio?): View { val c = context; val col = if (s == null) Color.SUAVE else PALETA[(s.casa.hashCode() and 0x7fffffff) % PALETA.size]
        return c.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(2), dp(4), dp(2), dp(4)); addView(if (s == null) c.texto("+", 26f, Color.SUAVE).apply { gravity = Gravity.CENTER; background = placa(0, dp(20).toFloat(), Color.LINEA, dp(1)) } else Navega.icono(c, s.casa)?.let { b -> android.widget.ImageView(c).apply { setImageBitmap(b); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setPadding(dp(14), dp(14), dp(14), dp(14)); background = placa(Color.PIEZA_ALTA, dp(20).toFloat()) } } ?: c.texto(s.nombre.first().uppercase(), 24f, col, true).apply { gravity = Gravity.CENTER; background = placa(col and 0xFFFFFF or (0x2E shl 24), dp(20).toFloat()) }, medidas(dp(58), dp(58))); addView(c.texto(s?.nombre ?: "Agregar", 13f, if (s == null) Color.SUAVE else Color.TEXTO).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(TODO, JUSTO, arriba = dp(7)))
            tocable(0, 16) { if (s == null) agrega() else ir(s.url) }; if (s != null) { isLongClickable = true; setOnLongClickListener { Hoja(c, s.nombre) { h -> addView(c.texto(s.url, 13f, Color.SUAVE).apply { maxLines = 2 }, medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(8))); addView(c.opcion(R.drawable.ic_cruz, "Quitar de favoritos", "La página no se borra, solo el acceso") { h.dismiss(); Navega.favorito(s.url, s.nombre); armaPortada() }) }; true } } } }
    private fun agrega() = Hoja(context, "Nuevo favorito", true) { h -> val n = context.campo("Nombre"); val u = context.campo("direccion.com"); addView(u, medidas(TODO, JUSTO, arriba = dp(12))); addView(n, medidas(TODO, JUSTO, arriba = dp(10))); addView(context.boton("Guardar", true) { val x = u.text.toString().trim(); if ('.' !in x || ' ' in x) Toast.makeText(context, "Escribe una dirección, como gamebanana.com", Toast.LENGTH_SHORT).show() else { val d = Navega.aDonde(x); if (!Navega.esFavorito(d)) Navega.favorito(d, n.text.toString()); h.dismiss(); armaPortada() } }, medidas(TODO, dp(52), arriba = dp(14))) }
    private fun sugiere(t: String) {
        pistas.vaciar(); if (t.isBlank() || t == aqui) { pistas.visibility = GONE; return }; val c = context
        fun r(ic: Int, a: String, b: String?, f: () -> Unit) = pistas.addView(c.fila { setPadding(dp(16), dp(9), dp(16), dp(9)); minimumHeight = dp(50); tocable(0, 0) { f() }; addView(c.icono(ic, Color.SUAVE, 20), medidas(dp(20), dp(20), der = dp(14))); addView(c.columna { addView(c.texto(a, 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); if (b != null) addView(c.texto(b, 13f, Color.SUAVE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) }, medidas(0, JUSTO, 1f)) })
        val d = Navega.aDonde(t); if (!d.startsWith(Navega.BUSCADORES[Navega.buscador].second)) r(R.drawable.ic_mundo, "Ir a ${t.trim()}", null) { ir(d) }; r(R.drawable.ic_lupa, "Buscar «${t.trim()}»", null) { ir(Navega.buscar(t.trim())) }; Navega.parecidos(t).forEach { s -> r(if (Navega.esFavorito(s.url)) R.drawable.ic_estrella else R.drawable.ic_reloj, s.nombre, s.casa) { ir(s.url) } }; pistas.visibility = VISIBLE
    }

    // ---- bajar ----
    /** Lo que la página arma ahí mismo no tiene enlace: se le pide el contenido a ella. Así baja Proton su configuración. */
    private var juntado = ""; private var juntadoEn = 0L
    private fun junta(u: String, tipo: String, vez: Int = 0) {
        val w = web ?: return; if (vez == 0) { if (u == juntado && android.os.SystemClock.uptimeMillis() - juntadoEn < 4000) return; juntado = u; juntadoEn = android.os.SystemClock.uptimeMillis() }; val k = org.json.JSONObject.quote(u); if (vez == 0) Motor.anotar("navegador: la página armó un archivo, $tipo")
        if (vez == 0) w.evaluateJavascript("(function(){window.__wdr=null;var l=function(b){if(b.size>12e6){window.__wdr='!';return}var f=new FileReader();f.onload=function(){window.__wdr=f.result};f.onerror=function(){window.__wdr='!'};f.readAsDataURL(b)};try{var b=window.__wd&&window.__wd[$k];if(b)l(b);else fetch($k).then(function(r){return r.blob()}).then(l).catch(function(){window.__wdr='!'})}catch(e){window.__wdr='!'}})()", null)
        w.postDelayed({ if (w.parent == null) return@postDelayed; w.evaluateJavascript("[window.__wdr||'',window.__wdn||'']") { s ->
            val a = runCatching { org.json.JSONArray(s) }.getOrNull(); val d = a?.optString(0).orEmpty(); if (d.isEmpty() && vez < 20) { junta(u, tipo, vez + 1); return@evaluateJavascript }
            val b = if (d.startsWith("data:")) runCatching { android.util.Base64.decode(d.substringAfter(','), android.util.Base64.DEFAULT) }.getOrNull() else null; w.evaluateJavascript("window.__wdr=null", null); val c = context
            if (b == null) { Motor.anotar("navegador: no se pudo tomar (${d.take(20)}), $vez vueltas"); Toast.makeText(c, "La página no me dejó tomar ese archivo", Toast.LENGTH_LONG).show(); return@evaluateJavascript }
            val texto = if (b.size < 20_000) String(b) else ""; val nombre = a!!.optString(1).ifEmpty { URLUtil.guessFileName(u, null, tipo.ifEmpty { null }) }.replace(Regex("[/\\\\:*?\"<>|]"), "_")
            if (Vpn.parece(texto)) { val f = Vpn.agregar(texto, nombre); if (f != null) Toast.makeText(c, f, Toast.LENGTH_LONG).show() else Hoja(c, "Ya tengo tu servidor") { h -> addView(c.nota("Guardé «${Vpn.lista.last().nombre}», cifrado en tu teléfono. Puedes crear otros y turnarlos."), medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Ir a prenderlo", true) { h.dismiss(); casa.cambiar(VpnPagina(c, casa)) }, medidas(TODO, dp(52), arriba = dp(16))); addView(c.enlace("Crear otro") { h.dismiss() }, medidas(TODO, JUSTO)) }; return@evaluateJavascript }
            kotlin.concurrent.thread { val si = runCatching { Descargas.guardarYa(nombre, tipo, b) }.isSuccess; post { Toast.makeText(c, if (si) "$nombre quedó en Descargas" else "No se pudo guardar", Toast.LENGTH_LONG).show() } }
        } }, 250)
    }
    private fun ofrece(u: String, agente: String, disp: String, tipo: String, pesa: Long, viene: String = aqui) {
        val c = context; if (u.startsWith("blob:") || u.startsWith("data:")) { junta(u, tipo); return }; if (!u.startsWith("http")) { Hoja(c, "Este no lo puedo bajar en partes") { h -> addView(c.nota("La página arma el archivo ahí mismo, sin un enlace. Ábrela en otro navegador y bájalo desde allá."), medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Abrir en otro navegador", true) { h.dismiss(); otroNavegador() }, medidas(TODO, dp(52), arriba = dp(16))); addView(c.enlace("Cerrar") { h.dismiss() }, medidas(TODO, JUSTO)) }; return }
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
        Hoja(c, if (img) "Imagen" else "Enlace") { h -> addView(c.texto(u, 13f, Color.SUAVE).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }, medidas(TODO, JUSTO, arriba = dp(4), abajo = dp(8))); addView(c.opcion(R.drawable.ic_bajar, if (img) "Bajar la imagen" else "Bajar lo que hay ahí", "Con WiFi Driver") { h.dismiss(); ofrece(u, "", "", if (img) "image/*" else "", -1) }); addView(c.opcion(R.drawable.ic_pestanas, "Abrir en otra pestaña", "Sin quitar la que estás viendo") { h.dismiss(); otra(u, true) }); addView(c.opcion(R.drawable.ic_mundo, "Abrir", "En esta misma página") { h.dismiss(); ir(u) }); addView(c.opcion(R.drawable.ic_copiar, "Copiar el enlace", "Para pegarlo en otro lado") { h.dismiss(); copiar(c, "enlace", u) }) }; return true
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
        if (!enPortada && aqui.startsWith("http")) { val f = Navega.esFavorito(aqui)
            fun q(ic: Int, a: String, dice: String, puesto: Boolean = false, g: () -> Unit) = c.columna { gravity = Gravity.CENTER; contentDescription = dice; addView(c.icono(ic, if (puesto) Color.VERDE_TINTA else Color.VERDE, 22).apply { background = placa(if (puesto) Color.VERDE else Color.PIEZA_ALTA, dp(18).toFloat()); setPadding(dp(14), dp(14), dp(14), dp(14)) }, medidas(dp(50), dp(50))); addView(c.texto(a, 12f, Color.TEXTO).apply { gravity = Gravity.CENTER; maxLines = 1 }, medidas(TODO, JUSTO, arriba = dp(6))); tocable(0, 16) { h.dismiss(); g() } }
            addView(c.fila { setPadding(dp(4), dp(8), dp(4), dp(10)); addView(q(R.drawable.ic_estrella, "Favorito", if (f) "Quitar de favoritos" else "Guardar en favoritos", f) { Navega.favorito(aqui, web?.title ?: ""); Toast.makeText(c, if (f) "Ya no está en favoritos" else "Guardada en favoritos", Toast.LENGTH_SHORT).show() }, medidas(0, JUSTO, 1f)); addView(q(R.drawable.ic_libro, "Leer luego", "Guardar para leer sin internet") { guardaHoja() }, medidas(0, JUSTO, 1f)); addView(q(R.drawable.ic_lupa, "Buscar", "Buscar en la página") { verHallar() }, medidas(0, JUSTO, 1f)); addView(q(R.drawable.ic_compartir, "Compartir", "Compartir la página") { runCatching { c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, aqui), "Compartir")) } }, medidas(0, JUSTO, 1f)) })
            x(R.drawable.ic_video, "Archivos en esta página", "Videos, música y descargas con enlace") { archivos() }
            x(R.drawable.ic_modem, if (escritorio) "Ver como teléfono" else "Ver como computadora", "Algunas páginas esconden la descarga en el teléfono") { escritorio = !escritorio; web?.settings?.apply { userAgentString = if (escritorio) WebSettings.getDefaultUserAgent(c).replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "").replace(Regex(" Version/[\\d.]+"), "") else null }; web?.reload() }
            x(R.drawable.ic_copiar, "Copiar la dirección", "Para pegarla en otro lado") { copiar(c, "dirección", aqui) }; x(R.drawable.ic_compartir, "Abrir en otro navegador", "Chrome u otro que tengas") { otroNavegador() } }
        x(R.drawable.ic_libro, "Para leer sin internet", "Las páginas que guardaste") { casa.abrir(GuardadasPagina(c, casa) { u -> casa.cerrar(); ir(u) }) }; x(R.drawable.ic_reloj, "Historial", "Por dónde has andado") { casa.abrir(HistorialNavegador(c, casa) { u -> casa.cerrar(); ir(u) }) }; x(R.drawable.ic_ajustes, "Ajustes del navegador", "Buscador, descargas y privacidad") { casa.abrir(AjustesNavegador(c, casa) { pestanas.mapNotNull { it.web }.forEach { w -> w.settings.textZoom = Navega.letra; if (Build.VERSION.SDK_INT >= 33) w.settings.isAlgorithmicDarkeningAllowed = Navega.oscuro; w.setBackgroundColor(if (Navega.oscuro) Color.FONDO else -1) } }) } }

    override fun latido() {
        val v = Descargas.activas; val n = Descargas.lista.count { it.estado == Descarga.Estado.BAJANDO || it.estado == Descarga.Estado.ESPERA }; cuantas.visibility = if (n > 0) VISIBLE else GONE; if (n > 0) cuantas.di("$n")
        val d = v.firstOrNull(); if (d == null) { if (tira.visibility == VISIBLE) tira.visibility = GONE; return }; val total = v.sumOf { it.total.coerceAtLeast(0) }; val van = v.sumOf { it.hecho }; val f = if (total > 0) van.toFloat() / total else 0f; val ps = v.sumOf { it.porSegundo }
        if (tira.visibility != VISIBLE) { tira.visibility = VISIBLE; tira.entrar() }; lleno.poner(f, true, Color.VERDE, false); tiraTexto.di((if (total > 0) "${(f * 100).toInt()} %  " else "") + (if (ps > 0) "${velocidad(ps)}  " else "") + if (v.size > 1) "${v.size} archivos" else d.nombre.ifEmpty { "Preparando" })
    }
    override fun alMostrar() { super.alMostrar(); if (!enPortada) web?.onResume(); web?.resumeTimers(); pendiente?.let { pendiente = null; ir(it) } ?: run { if (enPortada) { armaPortada(); flechas() } } }
    override fun alOcultar() { super.alOcultar(); web?.onPause(); salDePantalla() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); if (borrado) return; borrado = true; salDePantalla(); guardaPestanas(); pestanas.forEach { p -> p.web?.let { w -> w.stopLoading(); (w.parent as? ViewGroup)?.removeView(w); w.destroy() }; p.web = null }; if (Navega.sinRastro) borrarRastro() }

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
        seccion("Las páginas"); tarjeta { addView(c.eleccion("Tamaño de la letra", "", listOf("Chica", "Normal", "Grande", "Más"), listOf(85, 100, 120, 145).indexOf(Navega.letra).coerceAtLeast(0)) { Navega.letra = listOf(85, 100, 120, 145)[it]; cambia() }); if (Build.VERSION.SDK_INT >= 33) addView(c.interruptor("Páginas oscuras", "Oscurece las que no traen su propio modo oscuro.", Navega.oscuro) { Navega.oscuro = it; cambia() }); addView(c.interruptor("Navegar sin rastro", "No guarda por dónde andas ni tus pestañas, y al salir borra sesiones y cookies.", Navega.sinRastro) { Navega.sinRastro = it }) }
        cuerpo.addView(c.boton("Borrar historial, sesiones y cookies") { NavegadorPagina.borrarRastro(); Toast.makeText(c, "Listo, quedó limpio", Toast.LENGTH_SHORT).show() }, medidas(TODO, dp(52), arriba = dp(18)))
        parrafo("Usa el motor web de tu Android, por eso pesa casi nada. El bloqueo de anuncios de la app también cuida estas páginas. Google no deja iniciar sesión dentro de navegadores así: si una página te pide tu cuenta de Google, ábrela en Chrome.", 16).textSize = 14f
    }
}

/** Las páginas que se guardaron completas. */
@SuppressLint("ViewConstructor")
class GuardadasPagina(c: Context, private val casa: Anfitrion, private val ir: (String) -> Unit) : Pagina(c, "Para leer sin internet", casa::cerrar) {
    private val l = c.columna()
    init { cuerpo.addView(l, medidas(TODO, JUSTO)); arma() }
    private fun arma() { val c = context; l.vaciar(); val v = Guardadas.lista; if (v.isEmpty()) { l.addView(c.texto("Todavía no guardas ninguna. En una página toca los tres puntos y luego «Leer luego».", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(40))); return }
        v.forEach { h -> l.addView(c.fila { setPadding(dp(10), dp(10), dp(6), dp(10)); val f = Guardadas.foto(c, h.id); addView(FrameLayout(c).apply { background = placa(Color.PIEZA_ALTA, dp(12).toFloat()); clipToOutline = true; if (f != null) addView(android.widget.ImageView(c).apply { setImageBitmap(f); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }, FrameLayout.LayoutParams(TODO, TODO)) else addView(c.icono(R.drawable.ic_libro, Color.SUAVE), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)) }, medidas(dp(66), dp(78), der = dp(14)))
            addView(c.columna { addView(c.texto(h.nombre, 16f, Color.TEXTO, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }); addView(c.texto("${Navega.casa(h.url)} · ${tamano(h.pesa)} · hace ${tiempo((System.currentTimeMillis() - h.id) / 1000)}", 13f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(3))) }, medidas(0, JUSTO, 1f)); addView(c.icono(R.drawable.ic_cruz, Color.SUAVE, 18).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); contentDescription = "Borrar ${h.nombre}"; tocable(0, 22) { Guardadas.quitar(c, h.id); arma() } }, medidas(dp(46), dp(46))); tocable(Color.PIEZA, 18) { casa.abrir(LeerPagina(c, casa, h, ir)) } }, medidas(TODO, JUSTO, arriba = dp(8))) }
        l.addView(c.nota("Ocupan ${tamano(v.sumOf { it.pesa })}. Se abren sin gastar internet, pero sus botones no funcionan: es la página tal como estaba ese día."), medidas(TODO, JUSTO, arriba = dp(14), izq = dp(4))) }
}
/** Una página guardada. No se conecta a nada ni corre lo que traiga adentro. */
@SuppressLint("ViewConstructor")
class LeerPagina(c: Context, casa: Anfitrion, h: Guardadas.Hoja, ir: (String) -> Unit) : Pagina(c, h.nombre, casa::cerrar) {
    private var w: WebView? = runCatching { WebView(c) }.getOrNull(); private var abajo = 0
    init {
        getChildAt(1).visibility = GONE; val v = w; cabeza.addView(c.enlace("En vivo") { casa.cerrar(); ir(h.url) }); ((cabeza.getChildAt(1)) as? TextView)?.apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        if (v == null) addView(c.nota("Este aparato no puede mostrar páginas aquí"), medidas(TODO, JUSTO, izq = dp(20), der = dp(20))) else { v.settings.apply { javaScriptEnabled = false; allowFileAccess = true; blockNetworkLoads = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; textZoom = Navega.letra; if (Build.VERSION.SDK_INT >= 33) isAlgorithmicDarkeningAllowed = Navega.oscuro }; v.webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(x: WebView, r: WebResourceRequest): Boolean { if (r.hasGesture() && r.url.scheme?.startsWith("http") == true) { casa.cerrar(); ir(r.url.toString()) }; return true } }; addView(v, medidas(TODO, 0, 1f)); v.loadUrl("file://" + Guardadas.archivo(c, h.id).path) }
    }
    override fun regresar(): Boolean = w?.canGoBack() == true && true.also { w?.goBack() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); w?.let { removeView(it); it.destroy() }; w = null }
}
