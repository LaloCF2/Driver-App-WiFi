package com.lalocf.wifidriver

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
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
import com.lalocf.wifidriver.motor.DriverService
import com.lalocf.wifidriver.motor.Fase
import com.lalocf.wifidriver.motor.Guardado
import com.lalocf.wifidriver.motor.Hallazgo
import com.lalocf.wifidriver.motor.Ip
import com.lalocf.wifidriver.motor.Modo
import com.lalocf.wifidriver.motor.Motor
import com.lalocf.wifidriver.motor.Red
import com.lalocf.wifidriver.motor.Seguridad
import com.lalocf.wifidriver.motor.Usb
import com.lalocf.wifidriver.ui.*

class MainActivity : Activity() {
    private lateinit var guardado: Guardado
    private val mano = Handler(Looper.getMainLooper())

    private lateinit var dibujo: AdaptadorView
    private lateinit var titulo: TextView
    private lateinit var subtitulo: TextView
    private lateinit var barra: ProgressBar
    private lateinit var botones: LinearLayout
    private lateinit var datos: LinearLayout
    private lateinit var cabezaRedes: LinearLayout
    private lateinit var lista: LinearLayout
    private lateinit var raiz: FrameLayout
    private var registro: RegistroView? = null

    private var faseVista: Fase? = null
    private var redesVistas: List<Red>? = null
    private var clavesBotones = ""
    private var permisoPedido: String? = null
    private var pendiente: Pair<Red, String>? = null
    private var expulsando = false
    private var esperaFoco = false
    private var cambioReciente = false

    private val alCambiar: () -> Unit = { pintar() }

    private val usb = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Usb.PERMISO -> if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) revisar(true) else Motor.fase(Fase.SIN_PERMISO)
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> mano.postDelayed({ revisar(false) }, 300)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> { permisoPedido = null; if (!Motor.encendido && !expulsando) mano.postDelayed({ revisar(false) }, 300) }
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag") // antes de Android 13 no existe ese aviso
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        guardado = Guardado(this)
        armar()
        val f = IntentFilter(Usb.PERMISO).apply { addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usb, f, RECEIVER_NOT_EXPORTED) else registerReceiver(usb, f)
        Motor.escuchar(alCambiar)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && b == null)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        pintar()
        if (simulador(intent)) return
        mano.postDelayed({ revisar(false) }, 250)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (!simulador(i)) mano.postDelayed({ revisar(false) }, 300) }
    override fun onStart() { super.onStart(); mano.post(reloj) }
    override fun onStop() { mano.removeCallbacks(reloj); super.onStop() }
    override fun onDestroy() { Motor.dejar(alCambiar); unregisterReceiver(usb); mano.removeCallbacksAndMessages(null); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val r = registro
        if (r != null) { registro = null; r.salir { raiz.removeView(r) } } else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onWindowFocusChanged(con: Boolean) {
        super.onWindowFocusChanged(con)
        if (con && esperaFoco) { esperaFoco = false; mano.postDelayed({ revisar(false) }, 400) }
    }

    private fun simulador(i: Intent?): Boolean {
        if (!BuildConfig.DEBUG || i?.hasExtra(DriverService.SIMULADOR) != true) return false
        startForegroundService(Intent(this, DriverService::class.java).putExtra(DriverService.SIMULADOR, i.getIntExtra(DriverService.SIMULADOR, 0)))
        return true
    }

    // ---------- adaptador ----------
    private fun revisar(porPersona: Boolean) {
        if (Motor.encendido || expulsando || Motor.estado.fase == Fase.CARGANDO) return
        val h: Hallazgo = Usb.buscar(this) ?: run { if (Motor.estado.fase != Fase.SIN_ADAPTADOR && !Motor.recienApagado()) Motor.fase(Fase.SIN_ADAPTADOR); return }
        if (!porPersona && (Motor.recienApagado() || Motor.estado.fase == Fase.APAGADO)) return
        if (h.modo == Modo.OTRO_CHIP) { Motor.anotar(Usb.describir(h.equipo)); Motor.fase(Fase.APAGADO, OTRO_CHIP); return }
        if (!Usb.manager(this).hasPermission(h.equipo)) {
            Motor.fase(Fase.SIN_PERMISO)
            pedir(h.equipo, porPersona)
            return
        }
        if (h.modo == Modo.WIFI) { DriverService.encender(this, h.equipo); return }
        expulsando = true
        Motor.fase(Fase.CAMBIANDO_MODO)
        Motor.trabajo.execute {
            Motor.anotar(Usb.describir(h.equipo))
            Usb.expulsar(this, h.equipo) { Motor.anotar(it) }
            Motor.enPrincipal { esperarWifi(0) }
        }
    }

    /**
     * Al conectar el adaptador Android ya pregunta "¿abrir con WiFi Driver?", y ese sí también
     * da el permiso. Se espera a ver si salió ese aviso (la pantalla pierde el foco) para no
     * preguntar dos veces.
     */
    private fun pedir(d: UsbDevice, porPersona: Boolean) {
        if (porPersona && !cambioReciente) { permisoPedido = d.deviceName; Usb.pedirPermiso(this, d); return }
        cambioReciente = false
        if (permisoPedido == d.deviceName) return       // ya dijo que no: se espera a que toque el botón
        mano.postDelayed({
            when {
                Usb.manager(this).hasPermission(d) -> revisar(true)
                !hasWindowFocus() -> esperaFoco = true
                else -> { permisoPedido = d.deviceName; Usb.pedirPermiso(this, d) }
            }
        }, 1200)
    }

    private fun esperarWifi(vuelta: Int) {
        val h = Usb.buscar(this)
        if (h != null && h.modo != Modo.MEMORIA) { expulsando = false; cambioReciente = true; revisar(true); return }
        if (vuelta >= 20) { expulsando = false; Motor.fase(Fase.APAGADO, SIGUE_MEMORIA); return }
        mano.postDelayed({ esperarWifi(vuelta + 1) }, 500)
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
        intento = r to contrasena
        Motor.conectar(r.ssid, contrasena)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(pide: Int, resultado: Int, d: Intent?) {
        if (pide != VPN) return
        val p = pendiente; pendiente = null
        if (resultado == RESULT_OK && p != null) conectar(p.first, p.second) else Motor.fase(Fase.LISTO, DriverService.SIN_VPN)
    }

    private fun alEstarListo() {
        val u = guardado.ultima
        val p = if (guardado.autoconectar && u != null) guardado.sacar(u) else null
        if (u != null && p != null && VpnService.prepare(this) == null) {
            val r = Red(u.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), 0, 0, if (p.isEmpty()) Seguridad.ABIERTA else Seguridad.WPA2, 1)
            conectar(r, p)
        } else Motor.buscar()
    }

    // ---------- pantalla ----------
    private fun armar() {
        window.setDecorFitsSystemWindowsCompat()
        val col = columna {
            addView(fila {
                addView(texto("WiFi Driver", 18f, Color.TEXTO, true), medidas(0, JUSTO, 1f))
                addView(icono(R.drawable.ic_registro, Color.SUAVE).apply {
                    tocable(0, 24) { abrirRegistro() }; contentDescription = "Ver registro"; setPadding(dp(12), dp(12), dp(12), dp(12))
                }, medidas(dp(48), dp(48)))
            }, medidas(TODO, JUSTO, izq = dp(20), der = dp(8)))
            dibujo = AdaptadorView(context); addView(dibujo, medidas(TODO, dp(272)))
            titulo = texto("", 27f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            addView(titulo, medidas(TODO, JUSTO, arriba = dp(16), izq = dp(24), der = dp(24)))
            subtitulo = texto("", 16f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
            addView(subtitulo, medidas(TODO, JUSTO, arriba = dp(6), izq = dp(28), der = dp(28)))
            barra = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progressDrawable = getDrawable(R.drawable.barra); visibility = View.GONE
            }
            addView(barra, medidas(TODO, dp(6), arriba = dp(20), izq = dp(48), der = dp(48)))
            botones = columna(); addView(botones, medidas(TODO, JUSTO, arriba = dp(22), izq = dp(20), der = dp(20)))
            datos = columna(); addView(datos, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(20), der = dp(20)))
            cabezaRedes = fila {
                addView(texto("Redes", 18f, Color.TEXTO, true), medidas(0, JUSTO, 1f))
                addView(texto("Buscar", 15f, Color.VERDE, true).apply { gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); tocable(0, 24) { Motor.buscar() }; tag = "buscar" }, medidas(JUSTO, dp(48)))
            }
            addView(cabezaRedes, medidas(TODO, JUSTO, arriba = dp(20), izq = dp(24), der = dp(12)))
            lista = columna(); addView(lista, medidas(TODO, JUSTO, izq = dp(12), der = dp(12)))
        }
        val centrado = object : FrameLayout(this) {
            // En tablet y DeX el contenido no se estira de lado a lado
            override fun onMeasure(w: Int, h: Int) {
                val lado = ((View.MeasureSpec.getSize(w) - dp(620)) / 2).coerceAtLeast(0)
                if (paddingLeft != lado) setPadding(lado, 0, lado, 0)
                super.onMeasure(w, h)
            }
        }.apply { addView(col, FrameLayout.LayoutParams(TODO, JUSTO)) }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; addView(centrado) }
        raiz = FrameLayout(this).apply { setBackgroundColor(Color.FONDO); addView(scroll) }
        raiz.setOnApplyWindowInsetsListener { _, i ->
            val (arr, aba, iz, de) = i.bordes()
            scroll.setPadding(iz, arr + dp(6), de, aba + dp(24)); registro?.margenes(arr, aba)
            i
        }
        setContentView(raiz)
    }

    private fun abrirRegistro() {
        if (registro != null) return
        val r = RegistroView(this, version()) { @Suppress("DEPRECATION") onBackPressed() }
        registro = r; raiz.addView(r, FrameLayout.LayoutParams(TODO, TODO)); raiz.requestApplyInsets(); r.entrar()
    }

    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"

    private fun pintar() {
        val e = Motor.estado
        val antes = faseVista; faseVista = e.fase
        if (e.fase == Fase.LISTO && antes == Fase.CARGANDO) mano.post { alEstarListo() }
        if (e.fase == Fase.EN_LINEA && antes != Fase.EN_LINEA) recordar()
        if (e.fase == Fase.LISTO && e.codigo == 8 && antes != Fase.LISTO) guardado.ultima = null

        val (t, s) = textos()
        if (titulo.text != t) { titulo.text = t; titulo.entrar() }
        if (subtitulo.text != s) subtitulo.text = s
        subtitulo.setTextColor(if (e.codigo != 0 && e.codigo != 12 && (e.fase == Fase.LISTO || e.fase == Fase.APAGADO)) Color.ROJO else if (e.fase == Fase.PERDIDO) Color.AMBAR else Color.SUAVE)

        val conectado = e.fase != Fase.SIN_ADAPTADOR
        val ondas = when (e.fase) {
            Fase.BUSCANDO -> AdaptadorView.Ondas.BUSCAR
            Fase.CONECTANDO, Fase.VERIFICANDO, Fase.PIDIENDO_IP, Fase.PERDIDO, Fase.CARGANDO, Fase.CAMBIANDO_MODO -> AdaptadorView.Ondas.CONECTAR
            Fase.EN_LINEA -> AdaptadorView.Ondas.EN_LINEA
            Fase.APAGADO -> if (e.codigo != 0) AdaptadorView.Ondas.FALLA else AdaptadorView.Ondas.NINGUNA
            else -> AdaptadorView.Ondas.NINGUNA
        }
        dibujo.poner(conectado, conectado && e.fase !in setOf(Fase.SIN_PERMISO, Fase.APAGADO, Fase.CAMBIANDO_MODO, Fase.CARGANDO), ondas)

        val cargando = e.fase == Fase.CARGANDO
        barra.visibility = if (cargando) View.VISIBLE else View.GONE
        if (cargando) barra.setProgress(e.paso * 1000 / e.pasos, true) else barra.progress = 0

        pintarBotones(); pintarDatos()
        val conRedes = e.fase in setOf(Fase.LISTO, Fase.BUSCANDO, Fase.EN_LINEA)
        cabezaRedes.visibility = if (conRedes) View.VISIBLE else View.GONE
        lista.visibility = cabezaRedes.visibility
        cabezaRedes.findViewWithTag<View>("buscar").visibility = if (e.fase == Fase.BUSCANDO) View.INVISIBLE else View.VISIBLE
        if (redesVistas !== e.redes) { redesVistas = e.redes; pintarRedes(e.redes) }
    }

    private fun textos(): Pair<String, String> {
        val e = Motor.estado
        return when (e.fase) {
            Fase.SIN_ADAPTADOR -> "Conecta tu adaptador" to "Enchúfalo al USB-C del teléfono o la tablet."
            Fase.SIN_PERMISO -> "Falta tu permiso" to "Android pregunta si la app puede usar el adaptador. Marca la casilla para que no vuelva a preguntar."
            Fase.CAMBIANDO_MODO -> "Pasando a modo Wi-Fi" to "De fábrica se presenta como una memoria con el instalador de Windows."
            Fase.CARGANDO -> "Preparando el adaptador" to e.queHace
            Fase.BUSCANDO -> "Buscando redes" to "Tarda unos segundos."
            Fase.CONECTANDO -> "Conectando a ${e.red}" to "Buscando al router"
            Fase.VERIFICANDO -> "Conectando a ${e.red}" to "Comprobando la contraseña"
            Fase.PIDIENDO_IP -> "Conectando a ${e.red}" to "Pidiendo una dirección"
            Fase.EN_LINEA -> "Conectado a ${e.red}" to (e.internet ?: "Abriendo el paso a las demás apps")
            Fase.PERDIDO -> "Se cortó la conexión" to "Volviendo a conectar a ${e.red}"
            Fase.LISTO -> when (e.codigo) {
                5 -> "No encontré ${e.red}" to "Acércate al router y vuelve a buscar."
                6 -> "No puedo usar ${e.red}" to "Esa red usa una seguridad que la app todavía no maneja. Sirve con WPA2 o con redes abiertas."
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
                2 -> "No se pudo cargar el firmware" to "Desconéctalo, vuelve a conectarlo e inténtalo otra vez. Si se repite, comparte el registro."
                3, OTRO_CHIP -> "Este adaptador usa otro chip" to "La app funciona con AIC8800DC, DW y FC. Comparte el registro para saber cuál es."
                SIGUE_MEMORIA -> "No salió del modo memoria" to "Desconéctalo, vuelve a conectarlo e inténtalo otra vez."
                11 -> "El adaptador se trabó" to "Desconéctalo y vuelve a conectarlo. Si se repite, comparte el registro."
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
            Fase.EN_LINEA -> listOf("Desconectar" to false)
            Fase.LISTO -> listOf("Apagar adaptador" to false)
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
            "Dar permiso", "Encender" -> { if (Usb.buscar(this) == null) Motor.fase(Fase.SIN_ADAPTADOR) else { Motor.apagadoEn = -60_000; revisar(true) } }
            "Cancelar", "Desconectar" -> Motor.desconectar()
            "Apagar adaptador" -> DriverService.apagar(this)
            "Ver registro" -> abrirRegistro()
        }
    }

    // ---------- datos en vivo ----------
    private var vBaja: TextView? = null; private var vSube: TextView? = null; private var vSenal: TextView? = null; private var vTotal: TextView? = null
    private var ultB = 0L; private var ultS = 0L; private var ultT = 0L; private var ipVista: Ip? = null

    private fun pintarDatos() {
        val e = Motor.estado; val ip = if (e.fase == Fase.EN_LINEA) e.ip else null
        if (ip === ipVista) return
        ipVista = ip; datos.removeAllViews(); ultT = 0
        if (ip == null) return
        fun cifra(nombre: String, f: (TextView) -> Unit) = columna {
            background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(18), dp(14), dp(18), dp(14))
            addView(texto(nombre, 14f, Color.SUAVE)); addView(texto("0 Kbps", 22f, Color.TEXTO, true).also { it.fontFeatureSettings = "tnum"; f(it) })
        }
        datos.addView(fila {
            addView(cifra("Bajada") { vBaja = it }, medidas(0, JUSTO, 1f, der = dp(5))); addView(cifra("Subida") { vSube = it }, medidas(0, JUSTO, 1f, izq = dp(5)))
        })
        fun renglon(n: String, v: String) = fila {
            setPadding(dp(18), dp(11), dp(18), dp(11)); addView(texto(n, 15f, Color.SUAVE), medidas(0, JUSTO, 1f))
            addView(texto(v, 15f).apply { fontFeatureSettings = "tnum"; tag = "v"; setTextIsSelectable(true) })
        }
        datos.addView(columna {
            background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(0, dp(5), 0, dp(5))
            addView(renglon("Señal", "").also { vSenal = it.findViewWithTag("v") }); addView(renglon("Usado", "").also { vTotal = it.findViewWithTag("v") })
            addView(renglon("Tu dirección", Ip.texto(ip.direccion))); addView(renglon("Router", Ip.texto(ip.puerta)))
            addView(renglon("DNS", listOf(ip.dns1, ip.dns2).filter { it != 0 }.joinToString { Ip.texto(it) }.ifEmpty { "1.1.1.1" }))
        }, medidas(TODO, JUSTO, arriba = dp(10)))
        datos.entrar(); medirYPintar()
    }

    private val reloj = object : Runnable { override fun run() { medirYPintar(); mano.postDelayed(this, 1000) } }

    private fun medirYPintar() {
        val e = Motor.estado; if (e.fase != Fase.EN_LINEA) return
        Motor.medir(); val t = android.os.SystemClock.elapsedRealtime()
        if (ultT > 0 && t > ultT + 200) {
            val b = (e.bajada - ultB).coerceAtLeast(0) * 1000 / (t - ultT); val s = (e.subida - ultS).coerceAtLeast(0) * 1000 / (t - ultT)
            vBaja?.text = velocidad(b); vSube?.text = velocidad(s); dibujo.trafico = ((b + s) / 2_500_000f).coerceIn(0f, 1f)
        }
        ultB = e.bajada; ultS = e.subida; ultT = t
        val banda = if (e.frecuencia > 3000) "5 GHz" else "2.4 GHz"
        vSenal?.text = if (e.senal < 0) "${e.senal} dBm, $banda" else banda
        vTotal?.text = tamano(e.bajada + e.subida)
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
                        Seguridad.WPA3 -> "Solo WPA3, todavía no disponible"; Seguridad.EMPRESA -> "Red de empresa, no disponible"; Seguridad.OTRA -> "Seguridad antigua, no disponible"
                    }
                    addView(texto("$d · ${red.banda}", 14f, Color.SUAVE))
                }, medidas(0, JUSTO, 1f))
                if (red.seguridad != Seguridad.ABIERTA) addView(icono(R.drawable.ic_candado, Color.SUAVE, 20))
                if (red.compatible) tocable(0, 16) { tocar(red) }
                contentDescription = "${red.nombre}, señal ${red.barras} de 4"
            }
            lista.addView(f, medidas(TODO, JUSTO)); if (n < 14) f.entrar(n * 28L)
        }
    }

    private fun recordar() {
        val i = intento ?: return
        guardado.poner(i.first.clave, i.second); guardado.ultima = i.first.clave
    }

    companion object {
        private const val VPN = 7
        private const val OTRO_CHIP = 101
        private const val SIGUE_MEMORIA = 102

        /** Con qué se está conectando, para guardarlo solo si funciona. */
        private var intento: Pair<Red, String>? = null
    }
}

private fun android.view.Window.setDecorFitsSystemWindowsCompat() {
    if (Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
    else @Suppress("DEPRECATION") { decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
}

private fun WindowInsets.bordes(): List<Int> =
    if (Build.VERSION.SDK_INT >= 30) getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { listOf(it.top, it.bottom, it.left, it.right) }
    else @Suppress("DEPRECATION") listOf(systemWindowInsetTop, systemWindowInsetBottom, systemWindowInsetLeft, systemWindowInsetRight)
