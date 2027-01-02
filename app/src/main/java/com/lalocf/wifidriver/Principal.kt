package com.lalocf.wifidriver

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.lalocf.wifidriver.motor.Suma
import com.lalocf.wifidriver.motor.Adaptador
import com.lalocf.wifidriver.motor.Ajustes
import com.lalocf.wifidriver.motor.Avisos
import com.lalocf.wifidriver.motor.CasaLejos
import com.lalocf.wifidriver.motor.Consumo
import com.lalocf.wifidriver.motor.Historial
import com.lalocf.wifidriver.red.Respaldo
import com.lalocf.wifidriver.red.Enlace
import com.lalocf.wifidriver.red.Enlaces
import com.lalocf.wifidriver.red.Transporte
import com.lalocf.wifidriver.motor.DriverService
import com.lalocf.wifidriver.motor.Filtro
import com.lalocf.wifidriver.motor.FiltroService
import com.lalocf.wifidriver.motor.Fase
import com.lalocf.wifidriver.motor.Guardado
import com.lalocf.wifidriver.motor.Hallazgo
import com.lalocf.wifidriver.motor.Caja
import com.lalocf.wifidriver.motor.Donde
import com.lalocf.wifidriver.motor.Calor
import com.lalocf.wifidriver.motor.Inicio
import com.lalocf.wifidriver.motor.Ip
import com.lalocf.wifidriver.motor.Juego
import com.lalocf.wifidriver.motor.Mem
import com.lalocf.wifidriver.motor.Perfil
import com.lalocf.wifidriver.motor.Modo
import com.lalocf.wifidriver.motor.Motor
import com.lalocf.wifidriver.motor.Records
import com.lalocf.wifidriver.motor.Red
import com.lalocf.wifidriver.motor.Clima
import com.lalocf.wifidriver.motor.Nota
import com.lalocf.wifidriver.motor.Portal
import com.lalocf.wifidriver.motor.RedTelefono
import com.lalocf.wifidriver.motor.Relevo
import com.lalocf.wifidriver.motor.Repetidor
import com.lalocf.wifidriver.motor.Seguridad
import com.lalocf.wifidriver.motor.Usb
import com.lalocf.wifidriver.ui.*

class Principal : Activity(), Anfitrion {
    private lateinit var guardado: Guardado
    private val mano = Handler(Looper.getMainLooper())

    private lateinit var dibujo: AdaptadorView
    private lateinit var redDibujo: RedView
    private lateinit var escenario: FrameLayout
    private lateinit var cambio3d: Interruptor3D
    private var volumen: Vista3D? = null
    private var enModoTel = false
    private var telClave: String? = null
    private lateinit var titulo: TextView
    private lateinit var subtitulo: TextView
    private lateinit var barra: ProgressBar
    private lateinit var botones: LinearLayout
    private lateinit var datos: LinearLayout
    private lateinit var perfiles: PerfilesView
    private lateinit var notaPerfil: TextView
    private lateinit var cajaPerfiles: LinearLayout
    private lateinit var onda: OndaView
    private var faseVista: Fase? = null
    private lateinit var cabezaRedes: LinearLayout
    private lateinit var consejo: LinearLayout
    private lateinit var consejoPila: LinearLayout
    private lateinit var lista: LinearLayout
    private lateinit var raiz: FrameLayout
    private var registro: RegistroView? = null
    private lateinit var portada: ScrollView
    private lateinit var inicio: FrameLayout; private lateinit var fijo: CabezaFija; private var atajos: Atajos? = null
    private lateinit var marco: FrameLayout
    private lateinit var nav: Barra
    private val secciones = HashMap<Int, Pagina>()
    private var parte = 0
    private val pila = ArrayList<Pagina>()
    private var orillas = listOf(0, 0, 0, 0)

    private var redesVistas: List<Red>? = null
    private var clavesBotones = ""
    private var pendiente: Pair<Red, String>? = null

    private val alCambiar: () -> Unit = { pintar() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        Ajustes.iniciar(this); Tema.aplicar(); Consumo.iniciar(this); Caja.iniciar(this); com.lalocf.wifidriver.red.Descargas.iniciar(this); Adaptador.iniciar(this); Adaptador.alConectar(intent)      // lo primero: le gana a Android a abrir la memoria
        guardado = Guardado(this); Filtro.iniciar(this)
        armar()
        Motor.escuchar(alCambiar)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && b == null)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        faseVista = Motor.estado.fase; pintar(); b?.getInt("parte")?.takeIf { it > 0 }?.let { ir(it) }; if (b?.getBoolean("apariencia") == true) herramientas().abrir("Apariencia")
        if (b == null && intent?.action == Intent.ACTION_MAIN && Entrada.toca()) raiz.addView(Entrada(this) { v -> raiz.removeView(v) }, FrameLayout.LayoutParams(TODO, TODO))
        FiltroService.ajustar(this)
        if (simulador(intent) || encender(intent)) return
        if (b == null && descargas(intent)) return
        mano.postDelayed({ Adaptador.revisar(false) }, 250)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (!Adaptador.alConectar(i) && !simulador(i) && !encender(i) && !descargas(i)) mano.postDelayed({ Adaptador.revisar(false) }, 300) }
    override fun onStart() { super.onStart(); Clima.revisar(this); com.lalocf.wifidriver.red.Pareja.atender("app", true); mano.postDelayed({ com.lalocf.wifidriver.red.Pareja.solo() }, 9000); Adaptador.pantalla = { hasWindowFocus() }; mano.post(reloj); aLaVista()?.alMostrar(); telClave = null; pintar(); vigilarRed(true); mano.postDelayed({ Adaptador.revisar(false) }, 400) }
    override fun onStop() { com.lalocf.wifidriver.red.Pareja.atender("app", false); Adaptador.pantalla = null; aLaVista()?.alOcultar(); mano.removeCallbacks(reloj); vigilarRed(false); super.onStop(); if (!isChangingConfigurations && pila.lastOrNull() !is RecibeCopia) Iconos.aplicar(this) }

    private var vigilando = false
    private val redCambios = object : android.net.ConnectivityManager.NetworkCallback() {
        private fun refresca() { mano.post { if (enModoTel || Motor.estado.fase == Fase.SIN_ADAPTADOR) { telClave = null; pintar() } } }
        override fun onAvailable(n: android.net.Network) = refresca()
        override fun onLost(n: android.net.Network) = refresca()
        override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) = refresca()
    }
    private fun vigilarRed(si: Boolean) {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        runCatching { if (si && !vigilando) { cm.registerDefaultNetworkCallback(redCambios); vigilando = true } else if (!si && vigilando) { cm.unregisterNetworkCallback(redCambios); vigilando = false } }
    }
    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); b.putInt("parte", parte); b.putBoolean("apariencia", pila.lastOrNull() is AparienciaPagina) }
    override fun onDestroy() { volumen?.cerrar(); Motor.dejar(alCambiar); mano.removeCallbacksAndMessages(null); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val r = registro
        when {
            r != null -> { registro = null; r.salir { raiz.removeView(r) } }
            pila.isNotEmpty() -> if (!pila.last().regresar()) cerrar()
            (secciones[parte] as? HerramientasSeccion)?.limpiar() == true -> {}
            parte != 0 -> ir(0)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    override fun onWindowFocusChanged(con: Boolean) {
        super.onWindowFocusChanged(con)
        if (con) Adaptador.conFoco()
    }

    private fun encender(i: Intent?): Boolean { if (i?.action != ENCENDER) return false; i.action = null; mano.postDelayed({ accion("Encender") }, 300); return true }

    /** Un enlace compartido desde otra app, o el toque en la notificación de las descargas. */
    private fun descargas(i: Intent?): Boolean {
        if (i?.action != DESCARGAS && i?.action != Intent.ACTION_SEND) return false
        val u = if (i.action == Intent.ACTION_SEND) com.lalocf.wifidriver.red.Descargas.enlace(i.getStringExtra(Intent.EXTRA_TEXT)) else null
        if (i.action == Intent.ACTION_SEND && u == null) android.widget.Toast.makeText(this, "Ahí no viene ningún enlace", android.widget.Toast.LENGTH_SHORT).show()
        i.action = null; mano.post { if (u != null) { com.lalocf.wifidriver.red.Descargas.compartida(u); android.widget.Toast.makeText(this, "Ya empezó a bajar", android.widget.Toast.LENGTH_SHORT).show() }; if (pila.lastOrNull() !is DescargasPagina) abrir(DescargasPagina(this, this)) }; return true
    }

    /** El toque en un aviso: abre la herramienta que lo resuelve. Solo reconoce las que la app usa en sus avisos. */
    private fun lleva(i: Intent?) {
        if (i?.action != LLEVA) return
        i.action = null; val t = i.getStringExtra("lleva") ?: return; if (t !in herramientas().titulos()) return
        mano.post { while (pila.isNotEmpty()) cerrar(); herramientas().abrir(t) }
    }

    private fun simulador(i: Intent?): Boolean {
        lleva(i)
        if (BuildConfig.DEBUG) com.lalocf.wifidriver.red.Falso.modo = i?.getIntExtra("falso", 0) ?: 0
        if (BuildConfig.DEBUG) i?.getStringExtra("herramienta")?.let { t -> while (pila.isNotEmpty()) cerrar(); if (parte != 3) ir(3); (secciones[3] as? HerramientasSeccion)?.abrir(t); return true }
        if (BuildConfig.DEBUG) i?.getStringExtra("vpnconf")?.let { x -> val f = com.lalocf.wifidriver.motor.Vpn.agregar(String(android.util.Base64.decode(x, android.util.Base64.DEFAULT)), i.getStringExtra("vpnnombre") ?: ""); Motor.anotar("vpn de prueba: ${f ?: "guardada"}"); return true }
        if (BuildConfig.DEBUG && i?.hasExtra("normal") == true) { Caja.dePrueba = i.getIntExtra("normal", 0).toFloat(); if (Caja.dePrueba == 0f) Caja.corte(); return true }
        if (BuildConfig.DEBUG) i?.getStringExtra("mem")?.let { x -> x.split(';').forEach { val (k, v) = it.split('='); when (v[0]) { 'n' -> Mem.pon(k, v.drop(1).toInt()); 'b' -> Mem.pon(k, v == "b1"); else -> Mem.pon(k, v.drop(1)) } }; Juego.releer(); return true }
        if (BuildConfig.DEBUG) i?.getStringExtra("casaprueba")?.let { x -> com.lalocf.wifidriver.red.Pareja.dePrueba(); CasaLejos.dePrueba(x); return true }
        if (!BuildConfig.DEBUG || i?.hasExtra(DriverService.SIMULADOR) != true) return false
        startForegroundService(Intent(this, DriverService::class.java).putExtra(DriverService.SIMULADOR, i.getIntExtra(DriverService.SIMULADOR, 0)))
        return true
    }

    // ---------- redes ----------
    private fun tocar(r: Red) {
        if (!r.compatible) return
        if (r.seguridad == Seguridad.ABIERTA) { conectar(r, ""); return }
        ContrasenaDialog(this, r, guardado.sacar(r.clave), { p -> conectar(r, p) }, { guardado.olvidar(r.clave) }).show()
    }

    private fun conectar(r: Red, contrasena: String) {
        val i = VpnService.prepare(this)
        if (i != null) { pendiente = r to contrasena; @Suppress("DEPRECATION") startActivityForResult(i, VPN); return }
        Motor.conectar(r.ssid, contrasena)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(pide: Int, resultado: Int, d: Intent?) {
        if (pide == COPIA) {
            val b = d?.data?.let { u -> runCatching { contentResolver.openInputStream(u)?.use { x -> x.readBytes().takeIf { it.size < 30_000_000 } } }.getOrNull() } ?: return
            (pila.lastOrNull() as? RecibeCopia)?.recibir(b); return
        }
        if (pide == VPN_FILTRO) { alPedirVpn?.invoke(resultado == RESULT_OK); alPedirVpn = null; return }
        if (pide != VPN) return
        val p = pendiente; pendiente = null
        if (resultado == RESULT_OK && p != null) conectar(p.first, p.second) else Motor.fase(Fase.LISTO, DriverService.SIN_VPN)
    }

    // ---------- pantalla ----------
    private fun armar() {
        window.setDecorFitsSystemWindowsCompat(); window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.FONDO))
        val nombre = fila {
                addView(texto("WiFi Driver", 18f, Color.TEXTO, true), medidas(0, JUSTO, 1f))
                addView(icono(R.drawable.ic_registro, Color.SUAVE).apply {
                    tocable(0, 24) { abrirRegistro() }; contentDescription = "Ver registro"; setPadding(dp(12), dp(12), dp(12), dp(12))
                }, medidas(dp(48), dp(48)))
                setPadding(dp(20), 0, dp(8), 0)
        }
        val una = columna {
            dibujo = AdaptadorView(context); redDibujo = RedView(context).apply { visibility = View.GONE }
            cambio3d = Interruptor3D(context, Ajustes.vista3d) { Ajustes.vista3d = it; cambiarDibujo(it) }
            escenario = FrameLayout(context).apply {
                addView(dibujo, FrameLayout.LayoutParams(TODO, TODO)); addView(redDibujo, FrameLayout.LayoutParams(TODO, TODO))
            }
            onda = OndaView(context); escenario.addView(onda, FrameLayout.LayoutParams(TODO, TODO)); addView(View(context), medidas(TODO, dp(48 + 272)))        // el lugar del dibujo, que va fijo encima
            titulo = texto("", 27f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            addView(titulo, medidas(TODO, JUSTO, arriba = dp(16), izq = dp(24), der = dp(24)))
            subtitulo = texto("", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
            addView(subtitulo, medidas(TODO, JUSTO, arriba = dp(6), izq = dp(28), der = dp(28)))
            barra = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progressDrawable = getDrawable(R.drawable.barra); progressTintList = android.content.res.ColorStateList.valueOf(Color.VERDE); visibility = View.GONE
            }
            addView(barra, medidas(TODO, dp(6), arriba = dp(20), izq = dp(48), der = dp(48)))
            botones = columna(); addView(botones, medidas(TODO, JUSTO, arriba = dp(22), izq = dp(20), der = dp(20)))
        }
        val otra = columna {
            perfiles = PerfilesView(context) { Perfil.actual = it; notaPerfil.text = Perfil.notas[it] }; notaPerfil = texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER }
            cajaPerfiles = columna { addView(perfiles, medidas(TODO, JUSTO)); addView(notaPerfil, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4), der = dp(4))) }
            datos = columna(); addView(datos, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(20), der = dp(20)))
            consejo = columna {
                background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(18), dp(14), dp(8), dp(4)); visibility = View.GONE
                addView(texto("¿Android avisó que quitaste una memoria?", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, der = dp(10)))
                addView(texto("No se dañó nada: es el instalador de Windows que trae el adaptador. Para que no salga, la próxima vez que lo conectes marca la casilla de abrir siempre con WiFi Driver. Así la app lo expulsa antes de que Android lo abra.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(4), der = dp(10)))
                addView(fila { gravity = Gravity.END; addView(texto("Entendido", 15f, Color.VERDE, true).apply { gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); tocable(0, 24) { guardado.consejoVisto = true; pintar() } }, medidas(JUSTO, dp(48))) })
            }
            addView(consejo, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(20), der = dp(20)))
            consejoPila = columna {
                background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(18), dp(14), dp(8), dp(4)); visibility = View.GONE
                addView(texto("El ahorro de batería puede cortar tu internet", 16f, Color.TEXTO, true), medidas(TODO, JUSTO, der = dp(10)))
                addView(texto("Con la pantalla apagada, tu teléfono puede cerrar la app y se va el internet del adaptador. Se quita con un toque.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(4), der = dp(10)))
                addView(fila { gravity = Gravity.END; addView(enlace("Ahora no") { Mem.pon("pilaAviso", true); pintar() }); addView(enlace("Quitarlo") { Mem.pon("pilaAviso", true); abrir(EnergiaPagina(this@Principal, this@Principal)); Energia.pedir(this@Principal) }) })
            }
            addView(consejoPila, medidas(TODO, JUSTO, arriba = dp(10), izq = dp(20), der = dp(20)))
            cabezaRedes = fila {
                addView(texto("Redes", 18f, Color.TEXTO, true), medidas(0, JUSTO, 1f))
                addView(texto("Añadir red", 15f, Color.VERDE, true).apply { gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); tocable(0, 24) { abrir(NuevaRedPagina(context, this@Principal)) } }, medidas(JUSTO, dp(48)))
                addView(texto("Buscar", 15f, Color.VERDE, true).apply { gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); tocable(0, 24) { Motor.buscar() }; tag = "buscar" }, medidas(JUSTO, dp(48)))
            }
            addView(cabezaRedes, medidas(TODO, JUSTO, arriba = dp(20), izq = dp(24), der = dp(12)))
            lista = columna(); addView(lista, medidas(TODO, JUSTO, izq = dp(12), der = dp(12)))
        }
        portada = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; addView(DosPartes(context, una, otra)) }
        fijo = CabezaFija(this, portada, nombre, escenario, cambio3d, 272)
        inicio = FrameLayout(this).apply { addView(portada, FrameLayout.LayoutParams(TODO, TODO)); addView(fijo, FrameLayout.LayoutParams(TODO, fijo.entero)) }
        // En pantalla ancha el dibujo va solo sobre su mitad
        una.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ -> val p = fijo.layoutParams as FrameLayout.LayoutParams; if (p.leftMargin != l || p.width != r - l) { p.leftMargin = l; p.width = r - l; fijo.post { fijo.layoutParams = p } } }
        marco = FrameLayout(this).apply { addView(inicio) }
        nav = Barra(this, listOf(R.drawable.ic_antena to "Conexión", R.drawable.ic_velocidad to "Velocidad", R.drawable.ic_canales to "Canales", R.drawable.ic_herramientas to "Herramientas", R.drawable.ic_ajustes to "Ajustes")) { ir(it) }
        raiz = FrameLayout(this).apply { setBackgroundColor(Color.FONDO); addView(columna { addView(marco, medidas(TODO, 0, 1f)); addView(nav, medidas(TODO, JUSTO)) }, FrameLayout.LayoutParams(TODO, TODO)) }
        raiz.setOnApplyWindowInsetsListener { _, i -> orillas = i.bordes(); acomodar(); i }
        setContentView(raiz)
    }

    // ---------- dibujo plano o en volumen ----------
    private fun enVolumen(): Vista3D? {
        if (!Ajustes.vista3d) return null
        return volumen ?: Vista3D(this) { // este equipo no puede con OpenGL
            Ajustes.vista3d = false; cambio3d.cambiar(false, false); volumen?.let { escenario.removeView(it); it.cerrar() }; volumen = null; telClave = null; pintar()
            android.widget.Toast.makeText(this, "Este dispositivo no pudo mostrar el 3D", android.widget.Toast.LENGTH_SHORT).show()
        }.also { volumen = it; escenario.addView(it, 0, FrameLayout.LayoutParams(TODO, TODO)) }
    }
    private fun cambiarDibujo(tres: Boolean) {
        val sale = if (tres) (if (enModoTel) redDibujo else dibujo) else volumen; telClave = null; pintar(); val entra = if (tres) volumen else if (enModoTel) redDibujo else dibujo
        // Uno se va girando y el otro llega del mismo giro
        sale?.apply { visibility = View.VISIBLE; animate().cancel(); animate().alpha(0f).scaleX(.72f).setDuration(170).withEndAction { alpha = 1f; scaleX = 1f; mostrarDibujo(enModoTel) }.start() }
        entra?.apply { animate().cancel(); alpha = 0f; scaleX = .72f; animate().alpha(1f).scaleX(1f).setStartDelay(130).setDuration(320).setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start() }
    }
    private fun mostrarDibujo(tel: Boolean) {
        val v = enVolumen(); volumen?.visibility = if (v != null) View.VISIBLE else View.GONE
        dibujo.visibility = if (v == null && !tel) View.VISIBLE else View.GONE; redDibujo.visibility = if (v == null && tel) View.VISIBLE else View.GONE
    }

    private fun acomodar() {
        val (arr, aba, iz, de) = orillas
        raiz.setPadding(iz, 0, de, 0); portada.setPadding(0, arr + dp(6), 0, dp(20)); fijo.poner(arr + dp(6)); nav.setPadding(nav.paddingLeft, 0, nav.paddingRight, aba)
        secciones.values.forEach { it.margenes(arr, 0) }; pila.forEach { it.margenes(arr, aba) }; registro?.margenes(arr, aba)
    }

    // ---------- secciones y páginas ----------
    private fun aLaVista(): Pagina? = pila.lastOrNull() ?: secciones[parte]
    private fun ir(i: Int) {
        if (i == parte) { if (i == 0) portada.smoothScrollTo(0, 0) else secciones[i]?.arriba(); return }
        if (pila.isEmpty()) secciones[parte]?.alOcultar()
        (secciones[parte] as? HerramientasSeccion)?.limpiar(); val lado = if (i > parte) 26 else -26; parte = i; nav.poner(i); marco.removeAllViews(); val nueva = i != 0 && i !in secciones
        val v: View = if (i == 0) inicio else secciones.getOrPut(i) { when (i) { 1 -> VelocidadSeccion(this, this); 2 -> CanalesSeccion(this, this); 3 -> herramientas(); else -> AjustesSeccion(this, this) } }
        marco.addView(v); acomodar(); (v as? Pagina)?.alMostrar(); v.deLado(lado); if (nueva) (v as? Pagina)?.cuerpo?.enCascada()
    }
    override fun abrir(p: Pagina) { val d = debajo(); aLaVista()?.alOcultar(); pila += p; raiz.addView(p, FrameLayout.LayoutParams(TODO, TODO)); acomodar(); p.deLado(56, 320); p.cuerpo.enCascada(); d.animate().scaleX(.95f).scaleY(.95f).setDuration(300).start(); p.alMostrar() }
    /** Cambia la página de encima por otra de la misma familia: el título y las pestañas no se mueven. */
    override fun cambiar(p: Pagina) { val v = pila.removeLastOrNull() ?: return abrir(p); v.alOcultar(); ocultarTeclado(); pila += p; raiz.addView(p, FrameLayout.LayoutParams(TODO, TODO)); raiz.removeView(v); acomodar(); p.cuerpo.enCascada(); p.alMostrar() }
    /** Lo que queda atrás de la página que se abre o se cierra: se aleja y regresa. */
    private fun debajo(): View = pila.lastOrNull() ?: raiz.getChildAt(0)
    override fun cerrar() { val p = pila.removeLastOrNull() ?: return; p.alOcultar(); p.salir { raiz.removeView(p) }; debajo().animate().scaleX(1f).scaleY(1f).setDuration(260).start(); ocultarTeclado(); aLaVista()?.alMostrar() }
    override fun registro() = abrirRegistro()
    private var alPedirVpn: ((Boolean) -> Unit)? = null
    override fun pedirVpn(f: (Boolean) -> Unit) { val i = VpnService.prepare(this); if (i == null) f(true) else { alPedirVpn = f; @Suppress("DEPRECATION") startActivityForResult(i, VPN_FILTRO) } }
    override fun repintar() { recreate() }
    private fun ocultarTeclado() { getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(raiz.windowToken, 0) }

    override fun compartirCopia(todo: Boolean) {
        val u = if (todo) Respaldo.uriTodo else Respaldo.uri; val i = Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri(Respaldo.NOMBRE, u); startActivity(Intent.createChooser(i, "Mandar la copia"))
    }
    override fun traerCopia() { @Suppress("DEPRECATION") runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), COPIA) } }

    private fun abrirRegistro() {
        if (registro != null) return
        val r = RegistroView(this, version()) { @Suppress("DEPRECATION") onBackPressed() }
        registro = r; raiz.addView(r, FrameLayout.LayoutParams(TODO, TODO)); raiz.requestApplyInsets(); r.entrar()
    }

    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"

    private fun pintar() {
        val e = Motor.estado; val antes = faseVista; faseVista = e.fase
        if (e.fase == Fase.EN_LINEA && antes in setOf(Fase.CONECTANDO, Fase.VERIFICANDO, Fase.PIDIENDO_IP)) alConectarse()
        perfiles.visibility = if (e.fase == Fase.EN_LINEA) View.VISIBLE else View.GONE; perfiles.poner(Perfil.actual)
        notaPerfil.visibility = perfiles.visibility; notaPerfil.text = Juego.nombre(this)?.let { "Jugando $it: lo demás cede" } ?: Perfil.notas[Perfil.actual]

        val tel = if (e.fase == Fase.SIN_ADAPTADOR) Enlaces.leer(this).takeIf { it.transporte == Transporte.WIFI || it.transporte == Transporte.CABLE } else null
        if (tel != null) { pintarTelefono(tel); return }
        if (enModoTel) { enModoTel = false; telClave = null; clavesBotones = ""; ipVista = null; datosVistos = ""; redesVistas = null; botones.removeAllViews(); datos.removeAllViews() }
        mostrarDibujo(false)

        val (t, s) = textos()
        if (titulo.text != t) { titulo.text = t; titulo.entrar() }
        if (subtitulo.text != s) subtitulo.text = s
        subtitulo.setTextColor(if (e.codigo != 0 && e.codigo != 12 && (e.fase == Fase.LISTO || e.fase == Fase.APAGADO)) Color.ROJO else if (e.fase == Fase.PERDIDO) Color.AMBAR else Color.SUAVE)

        val conectado = e.fase != Fase.SIN_ADAPTADOR
        val ondas = when (e.fase) {
            Fase.BUSCANDO -> AdaptadorView.Ondas.BUSCAR
            Fase.CONECTANDO, Fase.VERIFICANDO, Fase.PIDIENDO_IP, Fase.PERDIDO, Fase.CARGANDO, Fase.CAMBIANDO_MODO, Fase.RECUPERANDO -> AdaptadorView.Ondas.CONECTAR
            Fase.EN_LINEA -> AdaptadorView.Ondas.EN_LINEA
            Fase.APAGADO -> if (e.codigo != 0) AdaptadorView.Ondas.FALLA else AdaptadorView.Ondas.NINGUNA
            else -> AdaptadorView.Ondas.NINGUNA
        }
        val antenas = conectado && e.fase !in setOf(Fase.SIN_PERMISO, Fase.APAGADO, Fase.CAMBIANDO_MODO, Fase.CARGANDO, Fase.RECUPERANDO)
        dibujo.poner(conectado, antenas, ondas)
        volumen?.estado?.let { it.figura = Figura.ADAPTADOR; it.conectado = conectado; it.antenas = antenas; it.ondas = AdaptadorOndas.valueOf(ondas.name); it.deMotor() }

        val cargando = e.fase == Fase.CARGANDO
        barra.visibility = if (cargando) View.VISIBLE else View.GONE
        if (cargando) barra.setProgress(e.paso * 1000 / e.pasos, true) else barra.progress = 0

        pintarBotones(); pintarDatos(); aLaVista()?.alCambiar()
        consejo.visibility = if (Adaptador.alcanzoAbrirse && !guardado.consejoVisto && (e.fase == Fase.LISTO || e.fase == Fase.EN_LINEA)) View.VISIBLE else View.GONE
        consejoPila.visibility = if (e.fase == Fase.EN_LINEA && consejo.visibility != View.VISIBLE && !Mem.b("pilaAviso", false) && !Energia.libre(this)) View.VISIBLE else View.GONE
        val conRedes = e.fase in setOf(Fase.LISTO, Fase.BUSCANDO, Fase.EN_LINEA)
        cabezaRedes.visibility = if (conRedes) View.VISIBLE else View.GONE
        lista.visibility = cabezaRedes.visibility
        cabezaRedes.findViewWithTag<View>("buscar").visibility = if (e.fase == Fase.BUSCANDO) View.INVISIBLE else View.VISIBLE
        if (redesVistas !== e.redes) { redesVistas = e.redes; pintarRedes(e.redes) }
    }

    private fun alConectarse() {
        if (Mem.b("ondaConectar", true) && aLaVista() == null) { onda.salir(); volumen?.vuelta() }
        if (Mem.b("vibrarConectar", true) && hasWindowFocus()) vibrarSuave(this)
    }

    private fun pintarTelefono(tel: Enlace) {
        val wifi = tel.transporte == Transporte.WIFI
        mostrarDibujo(true); volumen?.estado?.let { it.figura = if (wifi) Figura.WIFI else Figura.CABLE; it.nivel = tel.barras; it.trafico = 0f; it.deMotor() }
        redDibujo.poner(if (wifi) RedView.Clase.WIFI else RedView.Clase.CABLE, tel.barras)
        val clave = "$wifi|${tel.nombre}|${tel.senal}|${tel.velocidadMbps}|${tel.frecuencia}|${tel.generacion}|${tel.ip}|${tel.puerta}|${tel.dns}|${tel.faltaPermiso}"
        if (enModoTel && clave == telClave) return
        enModoTel = true; telClave = clave

        val t = if (wifi) (tel.nombre ?: "Wi-Fi del teléfono") else "Cable de red"
        if (titulo.text != t) { titulo.text = t; titulo.entrar() }
        subtitulo.text = "Tu teléfono está en esta red. Conecta el adaptador para administrarla a fondo."
        subtitulo.setTextColor(Color.SUAVE)
        barra.visibility = View.GONE; consejo.visibility = View.GONE; consejoPila.visibility = View.GONE; cabezaRedes.visibility = View.GONE; lista.visibility = View.GONE

        clavesBotones = "tel"; botones.removeAllViews()
        botones.addView(texto("Revisar mi conexión", 17f, Color.VERDE_TINTA, true).apply {
            gravity = Gravity.CENTER; tocable(Color.VERDE, 27, 0, 0x33000000) { abrir(DiagnosticoPagina(context, this@Principal)) }
        }, medidas(TODO, dp(54), abajo = dp(10)))

        ipVista = null; datosVistos = ""; datos.removeAllViews(); fijas()?.let { datos.addView(it, medidas(TODO, JUSTO, arriba = dp(4))) }
        fun renglon(n: String, v: String) = fila { setPadding(dp(18), dp(11), dp(18), dp(11)); addView(texto(n, 15f, Color.SUAVE), medidas(0, JUSTO, 1f, der = dp(10))); addView(texto(v, 15f).apply { fontFeatureSettings = "tnum"; setTextIsSelectable(true) }) }
        datos.addView(columna {
            background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(0, dp(5), 0, dp(5))
            if (wifi) {
                addView(renglon("Señal", if (tel.senal < 0) "${tel.barras} de 4 · ${tel.senal} dBm" else "${tel.barras} de 4"))
                if (tel.velocidadMbps > 0) addView(renglon("Enlace", "${tel.velocidadMbps} Mbps" + if (tel.generacion > 0) " · WiFi ${tel.generacion}" else ""))
                if (tel.frecuencia > 0) addView(renglon("Banda y canal", "${tel.banda} · canal ${tel.canal}"))
                if (tel.faltaPermiso) addView(fila { setPadding(dp(18), dp(11), dp(18), dp(11)); minimumHeight = dp(48); tocable(0, 12) { pedirUbicacion() }; addView(texto("Ver el nombre de la red", 15f, Color.VERDE), medidas(0, JUSTO, 1f)); addView(icono(R.drawable.ic_sigue, Color.SUAVE, 18)) })
            } else {
                addView(renglon("Tipo", "Cable de red (Ethernet)"))
                if (tel.velocidadMbps > 0) addView(renglon("Enlace", "${tel.velocidadMbps} Mbps"))
            }
            tel.ip?.let { addView(renglon("Tu dirección", it)) }
            tel.puerta?.let { addView(renglon("Puerta de enlace", it)) }
            if (tel.dns.isNotEmpty()) addView(renglon("DNS", tel.dns.joinToString(", ")))
            tel.puerta?.let { addView(enlace("Abrir la página del router") { abrirWeb(context, "http://$it/") }, medidas(TODO, dp(48))) }
        }, medidas(TODO, JUSTO, arriba = dp(10)))
        datos.entrar(); aLaVista()?.alCambiar()
    }

    override fun pedirNombre() = pedirUbicacion()
    private fun pedirUbicacion() {
        val p = Manifest.permission.ACCESS_FINE_LOCATION
        if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(p, Manifest.permission.ACCESS_COARSE_LOCATION), 2) else pintar()
    }

    private var alPermitir: ((Boolean) -> Unit)? = null
    override fun permisos(vararg p: String, f: (Boolean) -> Unit) { if (p.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) f(true) else { alPermitir = f; requestPermissions(arrayOf(*p), 3) } }
    override fun onRequestPermissionsResult(codigo: Int, permisos: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(codigo, permisos, r)
        if (codigo == 3) { val f = alPermitir; alPermitir = null; f?.invoke(r.isNotEmpty() && r.all { it == PackageManager.PERMISSION_GRANTED }) }
        if (codigo == 2) { telClave = null; Donde.pronto(0); pintar() }
    }

    private fun textos(): Pair<String, String> {
        val e = Motor.estado
        return when (e.fase) {
            Fase.REPARTE -> "Repartiendo internet" to "Tu red «${Repetidor.nombreEnUso}» está prendida."
            Fase.SIN_ADAPTADOR -> "Conecta tu adaptador" to "Enchúfalo al USB-C del teléfono o la tablet."
            Fase.SIN_PERMISO -> "Falta tu permiso" to "Marca la casilla de abrir siempre: así Android no vuelve a preguntar ni avisa de la memoria."
            Fase.CAMBIANDO_MODO -> "Pasando a modo Wi-Fi" to "Lo saco del modo memoria. Tarda unos segundos, no lo quites."
            Fase.CARGANDO -> "Preparando el adaptador" to e.queHace
            Fase.RECUPERANDO -> "Reiniciando el adaptador" to "Dejó de contestar. Lo levanto y vuelvo a conectarte, no hace falta quitarlo."
            Fase.BUSCANDO -> "Buscando redes" to "Tarda unos segundos."
            Fase.CONECTANDO -> "Conectando a ${e.red}" to "Buscando al router"
            Fase.VERIFICANDO -> "Conectando a ${e.red}" to "Comprobando la contraseña"
            Fase.PIDIENDO_IP -> "Conectando a ${e.red}" to "Pidiendo una dirección"
            Fase.EN_LINEA -> "Conectado a ${e.red}" to if (Suma.directo) "En espera: tus apps van por ${if (Suma.conDatos) "tus datos" else "el Wi-Fi del teléfono"}" else if (Caja.volando) "¡Va volando! Hasta ${Caja.topeVuelo.toInt()} Mbps, no le muevas" else if (Relevo.encendido) "Usando ${if (RedTelefono.conDatos) "tus datos móviles" else "el Wi-Fi del teléfono"}" + (if (Relevo.aMano) "" else " mientras regresa tu módem") else (e.internet ?: "Abriendo el paso a las demás apps")
            Fase.PERDIDO -> "Se cortó la conexión" to "Volviendo a conectar a ${e.red}"
            Fase.LISTO -> when (e.codigo) {
                5 -> if (e.detalle == "banda") "${e.red} no está en esa banda" to "En Ajustes escogiste ${Ajustes.banda.let { if (it == 2) "2.4" else "5" }} GHz. Ponla en Automática." else "No encontré ${e.red}" to "Acércate al router y vuelve a buscar."
                6 -> "No puedo usar ${e.red}" to "Esa red usa una seguridad que la app todavía no maneja. Sirve con WPA2, WPA3 o redes abiertas."
                7 -> "${e.red} no aceptó la conexión" to "Inténtalo otra vez. Si sigue igual, reinicia el router." + detalle()
                8 -> "Contraseña incorrecta" to "Toca ${e.red} y escríbela de nuevo."
                9 -> "${e.red} no dio dirección" to "Se conectó, pero el router no contestó el DHCP."
                10 -> "Se perdió ${e.red}" to "Lo intenté varias veces y no volvió." + detalle()
                DriverService.SIN_VPN -> "Falta un permiso" to "Sin el permiso de VPN las demás apps no pueden usar el adaptador. Toca la red para intentarlo otra vez."
                else -> "Adaptador listo" to "Elige una red."
            }
            Fase.APAGADO -> when (e.codigo) {
                0 -> "Adaptador apagado" to "Enciéndelo cuando lo necesites."
                1 -> "El adaptador no contesta" to "Desconéctalo, espera unos segundos y vuelve a conectarlo."
                4 -> "Se cortó el USB" to "Reviso si el adaptador sigue conectado."
                2 -> "No se pudo cargar el firmware" to "Desconéctalo, vuelve a conectarlo e inténtalo otra vez. Si se repite, comparte el registro."
                3, Adaptador.OTRO_CHIP -> "Este adaptador usa otro chip" to "La app funciona con AIC8800DC, DW y FC. Comparte el registro para saber cuál es."
                Adaptador.SIGUE_MEMORIA -> "No salió del modo memoria" to "Desconéctalo, vuelve a conectarlo e inténtalo otra vez."
                11, 13 -> "El adaptador se trabó" to "Lo reinicié varias veces y no quedó. Desconéctalo, déjalo enfriar un minuto y comparte el registro."
                else -> "Algo falló" to "Comparte el registro para revisarlo (${e.codigo})."
            }
        }
    }
    private fun detalle() = Motor.estado.detalle.let { if (it.isEmpty()) "" else " (código $it)" }

    private fun pintarBotones() {
        val e = Motor.estado
        val b = when (e.fase) {
            Fase.SIN_PERMISO -> listOf("Dar permiso" to true)
            Fase.APAGADO -> listOfNotNull("Encender" to true, if (e.codigo != 0) "Ver registro" to false else null)
            Fase.CONECTANDO, Fase.VERIFICANDO, Fase.PIDIENDO_IP, Fase.PERDIDO -> listOf("Cancelar" to false)
            Fase.RECUPERANDO -> listOf("Apagar adaptador" to false)
            Fase.EN_LINEA -> if (Portal.pagina != null) listOf("Entrar a esta red" to true, "Desconectar" to false) else listOf("Desconectar" to false)
            Fase.REPARTE -> listOf("Ver quién está" to true, "Dejar de repartir" to false)
            Fase.LISTO -> listOf("Entrar con QR" to false, "Apagar adaptador" to false)
            else -> emptyList()
        }
        val k = b.joinToString { it.first }; if (k == clavesBotones) return
        clavesBotones = k; botones.removeAllViews()
        b.forEachIndexed { n, (t, fuerte) ->
            botones.addView(texto(t, 17f, if (fuerte) Color.VERDE_TINTA else Color.TEXTO, true).apply {
                gravity = Gravity.CENTER
                tocable(if (fuerte) Color.VERDE else Color.PIEZA_ALTA, 27, 0, if (fuerte) 0x33000000 else 0x33FFFFFF) { accion(t) }
                entrar(n * 40L)
            }, medidas(TODO, dp(54), abajo = dp(10)))
        }
    }

    private fun accion(t: String) {
        when (t) {
            "Dar permiso", "Encender" -> { if (Usb.buscar(this) == null) Motor.fase(Fase.SIN_ADAPTADOR) else { Motor.apagadoEn = -60_000; Adaptador.revisar(true) } }
            "Cancelar" -> Motor.desconectar()
            "Desconectar" -> conCandado(this) { Motor.desconectar() }
            "Apagar adaptador" -> DriverService.apagar(this)
            "Entrar a esta red" -> abrir(PortalPagina(this, this)); "Entrar con QR" -> abrir(LectorQrPagina(this, this)); "Ver quién está" -> abrir(RepetidorPagina(this, this)); "Dejar de repartir" -> Repetidor.apagar()
            "Ver registro" -> abrirRegistro()
        }
    }

    // ---------- datos en vivo ----------
    private var vBaja: TextView? = null; private var vSube: TextView? = null; private var vSenal: TextView? = null; private var vTotal: TextView? = null; private var vEnlace: TextView? = null; private var mBaja: TextView? = null; private var mSube: TextView? = null; private var vivo: LineaView? = null; private var vAnuncios: TextView? = null; private var vModem: TextView? = null
    private var ipVista: Ip? = null

    private var datosVistos = ""; private var vReparte: TextView? = null; private var vHoy: TextView? = null
    /** Las herramientas que la persona fijó, de dos en dos. */
    private fun fijas(): View? {
        if (Inicio.orden().none { it.first.id == "fijas" && it.second }) return null
        val h = herramientas(); val v = Inicio.fijas().mapNotNull { h.una(it) }; if (v.isEmpty()) return null
        return columna { v.chunked(2).forEachIndexed { k, f -> addView(fila { f.forEachIndexed { i, x -> addView(this@Principal.fila { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(14), dp(10), dp(12), dp(10)); minimumHeight = dp(60); addView(icono(x.icono, Color.VERDE), medidas(dp(24), dp(24), der = dp(12))); addView(texto(x.titulo, 15f, Color.TEXTO, true).apply { maxLines = 2; setLineSpacing(0f, 1.05f) }, medidas(0, JUSTO, 1f)); tocable(Color.PIEZA, 18) { h.usa(x) }
            setOnLongClickListener { abrir(InicioPagina(context, this@Principal)); true } }, medidas(0, dp(64), 1f, izq = if (i == 1) dp(5) else 0, der = if (i == 0) dp(5) else 0)) }; if (f.size == 1) addView(View(context), medidas(0, 1, 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = if (k == 0) 0 else dp(10))) } }
    }
    private fun herramientas() = secciones.getOrPut(3) { HerramientasSeccion(this, this) } as HerramientasSeccion

    private fun pintarDatos() {
        val e = Motor.estado; val ip = if (e.fase == Fase.EN_LINEA) e.ip else null; val k = "${ip?.let { System.identityHashCode(it) }} ${Inicio.firma()} ${Repetidor.pedido} ${ip == null && e.fase in setOf(Fase.SIN_ADAPTADOR, Fase.LISTO, Fase.APAGADO, Fase.REPARTE)}"
        if (k == datosVistos) return
        datosVistos = k; ipVista = ip; datos.removeAllViews(); vBaja = null; vSube = null; vivo = null; vReparte = null; vHoy = null; atajos = null
        if (ip == null) { if (k.endsWith("true")) fijas()?.let { datos.addView(it) }; return }
        for ((t, si) in Inicio.orden()) if (si) tarjetaDe(t.id, ip)?.let { datos.addView(it, medidas(TODO, JUSTO, arriba = if (datos.childCount == 0) 0 else dp(10))) }
        datos.addView(texto("Acomodar el inicio", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER; tocable(0, 24) { abrir(InicioPagina(context, this@Principal)) } }, medidas(TODO, dp(48), arriba = dp(2)))
        datos.entrar(); medirYPintar()
    }
    private fun tarjetaDe(id: String, ip: Ip): View? {
        fun cifra(nombre: String, col: Int, f: (TextView) -> Unit, g: (TextView) -> Unit) = columna {
            background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(18), dp(14), dp(18), dp(14))
            addView(texto(nombre, 14f, col)); addView(texto("0 Kbps", 22f, Color.TEXTO, true).also { it.fontFeatureSettings = "tnum"; it.maxLines = 1; f(it) }); addView(texto("0.00 MB/s", 14f, Color.SUAVE).also { it.fontFeatureSettings = "tnum"; g(it) })
        }
        if (id == "perfiles") { (cajaPerfiles.parent as? android.view.ViewGroup)?.removeView(cajaPerfiles); return cajaPerfiles }
        if (id == "fijas") return fijas()
        if (id == "atajos") return Atajos(this, this).also { atajos = it }
        if (id == "cifras") return fila {
            addView(cifra("Bajada", Color.VERDE, { vBaja = it }) { mBaja = it }, medidas(0, JUSTO, 1f, der = dp(5))); addView(cifra("Subida", PALETA[0], { vSube = it }) { mSube = it }, medidas(0, JUSTO, 1f, izq = dp(5)))
        }
        if (id == "grafica") return columna {
            background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(LineaView(context, 60, 0f, null, 1f) { if (it < 10) "%.1f Mbps".format(it) else "%.0f Mbps".format(it) }.also { it.fluida = true; vivo = it }, medidas(TODO, dp(110)))
        }
        fun renglon(n: String, v: String) = fila {
            setPadding(dp(18), dp(11), dp(18), dp(11)); addView(texto(n, 15f, Color.SUAVE), medidas(0, JUSTO, 1f))
            addView(texto(v, 15f).apply { fontFeatureSettings = "tnum"; tag = "v"; setTextIsSelectable(true) })
        }
        fun abre(n: String, v: String, f: () -> Unit) = renglon(n, v).also { r -> r.minimumHeight = dp(48); r.findViewWithTag<TextView>("v").setTextIsSelectable(false); r.tocable(0, 12) { f() } }
        fun caja(f: LinearLayout.() -> Unit) = columna { background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(0, dp(5), 0, dp(5)); f() }
        if (id == "reparte") return if (!Repetidor.pedido) null else caja { addView(abre("Tu red «${Repetidor.nombreEnUso}»", "…") { abrir(RepetidorPagina(context, this@Principal)) }.also { vReparte = it.findViewWithTag("v") }) }
        if (id == "consumo") return caja { addView(abre("Gastado hoy", "") { abrir(ConsumoPagina(context, this@Principal)) }.also { vHoy = it.findViewWithTag("v") }); addView(abre("En la semana", Consumo.ultimos(7).sumOf { it.second.first + it.second.second }.let(::tamano)) { abrir(ConsumoPagina(context, this@Principal)) }) }
        if (id == "records") return caja { val l = listOfNotNull(Records.de("baja")?.let { "Bajada más alta" to "${mbps(it.v)} Mbps" }, Records.de("ping")?.let { "Mejor ping" to mseg(it.v) }, Records.de("racha")?.let { "Más tiempo sin cortes" to tiempo(it.v.toLong()) }); (l.ifEmpty { listOf("Récords" to "Todavía no hay") }).forEach { (a, b) -> addView(abre(a, b) { abrir(RecordsPagina(context, this@Principal)) }) } }
        if (id == "detalles") return columna {
            background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(0, dp(5), 0, dp(5))
            addView(renglon("Señal", "").also { vSenal = it.findViewWithTag("v") }); addView(renglon("Enlace", "").also { vEnlace = it.findViewWithTag("v") }); addView(renglon("Usado", "").also { vTotal = it.findViewWithTag("v") })
            addView(renglon("Tu módem", "Cómo va").also { r -> vModem = r.findViewWithTag<TextView>("v").apply { setTextIsSelectable(false) }; r.minimumHeight = dp(48); r.tocable(0, 12) { abrir(ModemPagina(context, this@Principal)) } })
            addView(renglon("Calificación de hoy", "…").also { r -> r.minimumHeight = dp(48); val v = r.findViewWithTag<TextView>("v").apply { setTextIsSelectable(false) }; r.tocable(0, 12) { abrir(NotaPagina(context, this@Principal)) }; kotlin.concurrent.thread { val n = runCatching { Nota.dias(8).last().second }.getOrNull(); mano.post { v.text = n?.let { "%.1f".format(it.nota) + ", " + Nota.palabra(it.nota).lowercase() } ?: "Falta un rato"; v.setTextColor(if (n == null) Color.SUAVE else if (n.nota >= 8) Color.BIEN else if (n.nota >= 6) Color.AMBAR else Color.ROJO) } } })
            addView(renglon("Tu dirección", Ip.texto(ip.direccion)))
            addView(renglon("Anuncios bloqueados hoy", "").also { r -> vAnuncios = r.findViewWithTag<TextView>("v").apply { setTextIsSelectable(false) }; r.minimumHeight = dp(48); r.tocable(0, 12) { abrir(AnunciosPagina(context, this@Principal)) } })
            addView(enlace("Ver toda la información") { abrir(InfoPagina(context, this@Principal)) }, medidas(TODO, dp(48)))
        }
        return null
    }

    /** Para el dibujo: que se note desde poquito y no se dispare con mucho. */
    private fun nivel(bps: Long) = (kotlin.math.ln(1 + bps / 20_000f) / kotlin.math.ln(1 + 5_000_000 / 20_000f)).coerceIn(0f, 1f)
    private val reloj = object : Runnable { override fun run() { medirYPintar(); mano.postDelayed(this, 1000) } }

    private fun medirYPintar() {
        val e = Motor.estado; if (e.fase != Fase.EN_LINEA) return
        val b = e.bajadaPs; val u = e.subidaPs; atajos?.segundo()
        vReparte?.text = if (!Repetidor.encendido) "Prendiendo…" else Repetidor.visitas.count { it.dentro }.let { if (it == 0) "Nadie todavía" else if (it == 1) "1 aparato" else "$it aparatos" }; vHoy?.text = Consumo.ultimos(1)[0].second.let { tamano(it.first + it.second) }
        vBaja?.text = velocidad(b); vSube?.text = velocidad(u); mBaja?.text = megabytes(b); mSube?.text = megabytes(u); dibujo.trafico = ((b + u) / 2_500_000f).coerceIn(0f, 1f); volumen?.estado?.let { it.trafico = dibujo.trafico; it.deMotor() }; Clima.revisar(this)
        vModem?.let { it.text = if (Caja.volando) "¡Va volando!" else Caja.normal().let { n -> if (n > 0) "Normal: ${mbps(n)} Mbps" else "Aprendiendo" }; it.setTextColor(if (Caja.volando) Color.VERDE else Color.TEXTO) }
        vAnuncios?.text = if (Filtro.anuncios) "%,d".format(java.util.Locale("es", "MX"), Filtro.bloqueadosEn(1)) else "Apagado"
        vivo?.poner(LineaView.Trazo(Historial.subida.ultimos(60), PALETA[0], false), LineaView.Trazo(Historial.bajada.ultimos(60), Color.VERDE))
        val banda = if (e.frecuencia > 3000) "5 GHz" else "2.4 GHz"
        vSenal?.text = if (e.senal < 0) "${e.senal} dBm, $banda" else banda
        vTotal?.text = tamano(e.bajada + e.subida); vEnlace?.text = e.enlace.ifEmpty { "Midiendo" }
    }

    private fun pintarRedes(r: List<Red>) {
        lista.removeAllViews()
        if (r.isEmpty()) {
            lista.addView(texto(if (Motor.estado.fase == Fase.BUSCANDO) "Escuchando los canales…" else "Todavía no hay redes en la lista.", 15f, Color.SUAVE), medidas(TODO, JUSTO, arriba = dp(6), izq = dp(12)))
            return
        }
        r.forEachIndexed { n, red ->
            val f = fila {
                setPadding(dp(12), dp(11), dp(14), dp(11)); minimumHeight = dp(64)
                addView(SenalView(context, red.barras, if (red.compatible) Color.VERDE else Color.SUAVE), medidas(dp(28), dp(28), der = dp(14)))
                addView(columna {
                    addView(texto(red.nombre, 17f, if (red.compatible) Color.TEXTO else Color.SUAVE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    val d = when (red.seguridad) {
                        Seguridad.ABIERTA -> "Abierta"; Seguridad.WPA2 -> if (guardado.sacar(red.clave) != null) "Contraseña guardada" else "WPA2"
                        Seguridad.WPA3 -> if (guardado.sacar(red.clave) != null) "Contraseña guardada" else "WPA3"; Seguridad.EMPRESA -> "Red de empresa, no disponible"; Seguridad.OTRA -> "Seguridad antigua, no disponible"
                    }
                    addView(texto("$d · ${red.banda}" + if (red.generacion == 6) " · WiFi 6" else "", 14f, Color.SUAVE))
                }, medidas(0, JUSTO, 1f))
                if (red.seguridad != Seguridad.ABIERTA) addView(icono(R.drawable.ic_candado, Color.SUAVE, 20))
                if (red.compatible) { setPadding(dp(12), dp(8), dp(4), dp(8)); addView(icono(R.drawable.ic_ajustes, Color.SUAVE, 20).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); contentDescription = "Ajustes de ${red.nombre}"; tocable(0, 24) { abrir(AjustesRedPagina(context, this@Principal, red.nombre)) } }, medidas(dp(48), dp(48))) }
                if (red.compatible) tocable(0, 16) { tocar(red) }
                contentDescription = "${red.nombre}, señal ${red.barras} de 4"
            }
            lista.addView(f, medidas(TODO, JUSTO)); if (n < 14) f.entrar(n * 28L)
        }
        // Las que se agregaron a mano y no se anuncian
        Mem.lista("ocultas").filter { o -> r.none { it.nombre == o } }.sorted().forEach { o -> val k = o.toByteArray().joinToString("") { "%02x".format(it) }
            lista.addView(fila { setPadding(dp(12), dp(8), dp(4), dp(8)); minimumHeight = dp(64); addView(icono(R.drawable.ic_ojo, Color.SUAVE, 24), medidas(dp(28), dp(28), der = dp(14))); addView(columna { addView(texto(o, 17f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); addView(texto("Oculta · la agregaste tú", 14f, Color.SUAVE)) }, medidas(0, JUSTO, 1f))
                addView(icono(R.drawable.ic_ajustes, Color.SUAVE, 20).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); contentDescription = "Ajustes de $o"; tocable(0, 24) { abrir(AjustesRedPagina(context, this@Principal, o)) } }, medidas(dp(48), dp(48)))
                tocable(0, 16) { pedirVpn { si -> if (si) conCandado(context) { Motor.conectar(o.toByteArray(), guardado.sacar(k) ?: "") } } } }, medidas(TODO, JUSTO)) }
    }

    companion object {
        private const val VPN = 7
        private const val VPN_FILTRO = 9
        /** Viene del botón de los ajustes rápidos. */
        const val ENCENDER = "com.lalocf.wifidriver.ENCENDER"
        const val LLEVA = "com.lalocf.wifidriver.LLEVA"
        private const val COPIA = 8
        const val DESCARGAS = "com.lalocf.wifidriver.DESCARGAS"
    }
}

private fun android.view.Window.setDecorFitsSystemWindowsCompat() {
    if (Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
    else @Suppress("DEPRECATION") { decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
}

private fun WindowInsets.bordes(): List<Int> =
    if (Build.VERSION.SDK_INT >= 30) getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { listOf(it.top, it.bottom, it.left, it.right) }
    else @Suppress("DEPRECATION") listOf(systemWindowInsetTop, systemWindowInsetBottom, systemWindowInsetLeft, systemWindowInsetRight)
