package com.lalocf.wifidriver.ui

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import com.lalocf.wifidriver.red.Respaldo
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

private fun fecha(t: Long) = SimpleDateFormat("EEEE d 'de' MMMM, h:mm a", Locale("es", "MX")).format(Date(t)).replaceFirstChar { it.uppercase() }
private fun dia(t: Long) = SimpleDateFormat("d 'de' MMMM", Locale("es", "MX")).format(Date(t))
fun fijarEnInicio(c: Context, t: String) { val si = t !in Inicio.fijas(); Inicio.fijar(t, si); vibrarSuave(c); Toast.makeText(c, if (si) "«$t» ya está en el inicio" else "«$t» ya no está en el inicio", Toast.LENGTH_SHORT).show(); Motor.avisar() }

// ------------------------------------------------------------------ Que Samsung no la duerma
/** Lo que Android y Samsung pueden hacer para cerrar la app con la pantalla apagada, y el camino directo a quitarlo. */
object Energia {
    fun libre(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
    fun restringida(c: Context) = Build.VERSION.SDK_INT >= 28 && c.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    fun ahorrando(c: Context) = c.getSystemService(PowerManager::class.java).isPowerSaveMode
    fun samsung() = Build.MANUFACTURER.equals("samsung", true)
    @SuppressLint("BatteryLife") fun pedir(c: Context) { val p = Uri.parse("package:${c.packageName}"); listOf(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, p), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, p)).any { runCatching { c.startActivity(it) }.isSuccess } }
    /** La lista de «Apps que nunca se suspenden». Cambia de lugar según el One UI: se prueba de la más directa a la más general. */
    fun nunca(c: Context) { val l = "com.samsung.android.lool"; listOf(Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY").setPackage(l).putExtra("activity_type", 2), Intent().setComponent(ComponentName(l, "com.samsung.android.sm.battery.ui.BatteryActivity")), Intent().setComponent(ComponentName(l, "com.samsung.android.sm.ui.battery.BatteryActivity")), Intent("android.intent.action.POWER_USAGE_SUMMARY")).any { runCatching { c.startActivity(it) }.isSuccess } }
    fun ficha(c: Context) { runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) } }
    class Cierre(val t: Long, val por: String, val fue: Boolean)
    /** Las veces que el sistema cerró la app y no la persona. [Cierre.fue]: lo hizo por ahorrar. */
    fun cierres(c: Context): List<Cierre> = if (Build.VERSION.SDK_INT < 30) emptyList() else runCatching { c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 20).mapNotNull { x -> when (x.reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> Cierre(x.timestamp, "Faltaba memoria", true); ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> Cierre(x.timestamp, "Android dijo que gastaba mucho", true); ApplicationExitInfo.REASON_OTHER -> Cierre(x.timestamp, "La cerró el sistema", true)
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> Cierre(x.timestamp, "Falló la app", false); ApplicationExitInfo.REASON_ANR -> Cierre(x.timestamp, "Se quedó trabada", false); else -> null } } }.getOrDefault(emptyList())
}
@SuppressLint("SetTextI18n", "ViewConstructor")
class EnergiaPagina(c: Context, casa: Anfitrion) : Pagina(c, "Que no la duerma", casa::cerrar) {
    override fun alMostrar() { cuerpo.vaciar(); armar() }
    /** El permiso sale encima, sin tapar la app: al contestarlo se vuelve a revisar. */
    override fun onWindowFocusChanged(con: Boolean) { super.onWindowFocusChanged(con); if (con) alMostrar() }
    private fun armar() { val c = context; val libre = Energia.libre(c); val res = Energia.restringida(c); val bien = libre && !res
        cuerpo.addView(c.icono(if (bien) R.drawable.ic_escudo else R.drawable.ic_luna, if (bien) Color.VERDE else Color.AMBAR, 68), LinearLayout.LayoutParams(dp(68), dp(68)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(16) })
        cuerpo.addView(c.texto(if (bien) "Nadie la va a dormir" else "Tu teléfono la puede dormir", 23f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(14)))
        cuerpo.addView(c.texto(if (bien) "El adaptador sigue dando internet con la pantalla apagada." else "Con la pantalla apagada, el ahorro de batería puede cerrar la app y cortar el internet del adaptador.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(18)))
        if (!libre) cuerpo.addView(c.boton("Quitarle el ahorro de batería", true) { Energia.pedir(c) }, medidas(TODO, dp(54), abajo = dp(12)))
        tarjeta { fun f(n: String, ok: Boolean, si: String, no: String) = addView(c.renglon(n, if (ok) si else no, if (ok) Color.BIEN else Color.AMBAR))
            f("Ahorro de batería de la app", libre, "Sin límite", "La limita"); f("Trabajar con la pantalla apagada", !res, "Permitido", "Bloqueado"); f("Ahorro general del teléfono", !Energia.ahorrando(c), "Apagado", "Encendido")
            if (Energia.samsung()) addView(c.opcion(R.drawable.ic_luna, "Apps que nunca se suspenden", "La lista de Samsung: agrega WiFi Driver ahí") { Energia.nunca(c) })
            if (res) addView(c.opcion(R.drawable.ic_ajustes, "Permitir en segundo plano", "En Batería, escoge «Sin restricciones»") { Energia.ficha(c) }) }
        val v = Energia.cierres(c).take(6); if (v.isNotEmpty()) { seccion("Veces que se cerró"); tarjeta { v.forEach { addView(c.renglon(it.por, SimpleDateFormat("d MMM, h:mm a", Locale("es", "MX")).format(Date(it.t)))) } }; if (v.any { it.fue } && !bien) parrafo("Quitarle el ahorro ayuda a que ya no pase.", 10) }
        if (Energia.samsung()) parrafo("Samsung a veces vuelve a poner sus límites después de una actualización del sistema. Si notas que el internet se corta con la pantalla apagada, regresa aquí.", 14)
    }
}

// ------------------------------------------------------------------ Punto de regreso
@SuppressLint("SetTextI18n", "ViewConstructor")
class RegresoPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Punto de regreso", casa::cerrar) {
    init { armar() }
    private fun armar() { val c = context; cuerpo.vaciar()
        parrafo("Guarda cómo tienes todos los ajustes. Si un día le mueves a algo y empeora, regresas con un toque. Tu historial, tus mapas y tus contraseñas no se tocan.", 4)
        cuerpo.addView(c.boton("Guardar cómo está ahora", true) { Hoja(c, "¿Cómo le ponemos?", true) { h -> val n = c.campo("Mis ajustes buenos"); addView(n, medidas(TODO, JUSTO, arriba = dp(12))); addView(c.boton("Guardar", true) { Regreso.tomar(c, n.text.toString().trim().take(40).ifEmpty { "Mis ajustes" }, false); h.dismiss(); vibrarSuave(c); armar() }, medidas(TODO, dp(52), arriba = dp(14))) } }, medidas(TODO, dp(54), arriba = dp(16)))
        val v = Regreso.fotos(); seccion("Guardados"); if (v.isEmpty()) { parrafo("Todavía no hay. También guardo uno solo, cada día que tu internet lleve un buen rato sin tropiezos."); return }
        v.forEach { f -> val d = Regreso.distinto(c, f); tarjeta(10) { addView(c.columna { setPadding(dp(18), dp(12), dp(18), dp(8)); addView(c.texto(f.nombre, 17f, Color.TEXTO, true)); addView(c.texto(fecha(f.t) + if (f.auto) " · solo" else "", 14f, Color.SUAVE))
            addView(c.texto(if (d.isEmpty()) "Es igual a como está ahora" else "Cambia: ${d.take(5).joinToString(", ").lowercase()}${if (d.size > 5) " y ${d.size - 5} más" else ""}", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6)))
            addView(c.fila { gravity = Gravity.END; addView(c.enlace("Borrar") { Regreso.borrar(f); armar() }); if (d.isNotEmpty()) addView(c.enlace("Regresar a este") { conCandado(c) { Regreso.volver(c, f); Toast.makeText(c, "Listo, quedó como «${f.nombre}»", Toast.LENGTH_LONG).show(); Tema.aplicar(); casa.repintar() } }) }) }) } }
        parrafo("Antes de regresar guardo cómo estabas, por si te arrepientes.", 12)
    }
}

// ------------------------------------------------------------------ Copia completa
@SuppressLint("SetTextI18n", "ViewConstructor")
class CopiaPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Copia completa", casa::cerrar), RecibeCopia {
    init {
        cuerpo.addView(c.icono(R.drawable.ic_copiar, Color.VERDE, 60), LinearLayout.LayoutParams(dp(60), dp(60)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(16) })
        cuerpo.addView(c.texto("Todo lo tuyo en un archivo", 22f, Color.TEXTO, true).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(12)))
        cuerpo.addView(c.texto("Contraseñas, mapas de tu casa, reglas, horarios, historial de velocidad, récords, nombres de tus aparatos y colores. Va cerrado con una clave que tú pones: sin ella nadie lo abre, ni yo.", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.18f) }, medidas(TODO, JUSTO, arriba = dp(6)))
        cuerpo.addView(c.boton("Hacer la copia", true) { copiar() }, medidas(TODO, dp(54), arriba = dp(20))); cuerpo.addView(c.boton("Traer una copia") { casa.traerCopia() }, medidas(TODO, dp(54), arriba = dp(10)))
        parrafo("Guárdala en Drive, mándala a tu tablet con Quick Share o déjala en tu computadora. Si pierdes la clave no hay forma de abrirla.", 16)
    }
    private fun copiar() = Hoja(context, "Ponle una clave", true) { h ->
        val e = CampoClave(context, "Clave"); val a = context.texto("Al menos 6 caracteres. Apúntala: sin ella no se puede abrir.", 14f, Color.SUAVE); addView(e, medidas(TODO, JUSTO, arriba = dp(14))); addView(a, medidas(TODO, JUSTO, arriba = dp(8)))
        lateinit var b: TextView; b = context.boton("Hacer la copia", true) { val k = e.texto; if (k.length < 6) { a.text = "Le faltan caracteres: mínimo 6."; a.setTextColor(Color.ROJO) } else { b.text = "Juntando todo…"; b.isEnabled = false; val app = context.applicationContext; thread {
            val r = runCatching { Respaldo.todo(app).writeBytes(Respaldo.cerrar(Guardado(app), k, CopiaCompleta.lleva(app))) }.onFailure { Motor.anotar("copia completa: $it") }
            post { if (r.isSuccess) { h.dismiss(); Motor.anotar("copia completa: ${Respaldo.todo(app).length() / 1024} KB"); casa.compartirCopia(true) } else { b.isEnabled = true; b.text = "Hacer la copia"; a.text = "No se pudo hacer. Inténtalo otra vez."; a.setTextColor(Color.ROJO) } } } } }; addView(b, medidas(TODO, dp(52), arriba = dp(16)))
    }
    override fun recibir(b: ByteArray) {
        if (!Respaldo.esCopia(b)) { Toast.makeText(context, "Ese archivo no es una copia de WiFi Driver", Toast.LENGTH_LONG).show(); return }
        Hoja(context, "Clave de la copia", true) { h ->
            val e = CampoClave(context, "Clave"); val a = context.texto("La que pusiste al hacerla.", 14f, Color.SUAVE); addView(e, medidas(TODO, JUSTO, arriba = dp(14))); addView(a, medidas(TODO, JUSTO, arriba = dp(8)))
            lateinit var bt: TextView; bt = context.boton("Abrir", true) { bt.text = "Abriendo…"; bt.isEnabled = false; val k = e.texto; thread { val o = runCatching { Respaldo.ver(b, k) }.onFailure { Motor.anotar("copia: $it") }.getOrNull(); post { bt.isEnabled = true; bt.text = "Abrir"; if (o == null) { a.text = "Esa clave no abre la copia."; a.setTextColor(Color.ROJO) } else { h.dismiss(); confirma(o) } } } }; addView(bt, medidas(TODO, dp(52), arriba = dp(16)))
        }
    }
    private fun confirma(o: JSONObject) { val redes = o.getJSONArray("redes").length(); val todo = o.optJSONObject("todo")
        Hoja(context, "¿La traigo?") { h -> addView(context.texto(listOfNotNull(todo?.let { CopiaCompleta.resumen(it) }, "$redes ${if (redes == 1) "contraseña" else "contraseñas"}").joinToString("\n"), 15f, Color.TEXTO).apply { setLineSpacing(0f, 1.25f) }, medidas(TODO, JUSTO, arriba = dp(8)))
            addView(context.nota(if (todo != null) "Los ajustes y el historial de este aparato se cambian por los de la copia. Tus contraseñas de aquí se quedan y se agregan las que falten. La app se vuelve a abrir." else "Es una copia de solo contraseñas: se agregan a las que ya tienes."), medidas(TODO, JUSTO, arriba = dp(10)))
            addView(context.boton("Traerla", true) { h.dismiss(); val app = context.applicationContext; val r = runCatching { Respaldo.abrir(Guardado(app), o); if (todo != null) { Regreso.tomar(app, "Antes de traer la copia", true); val p = Mem.s("puntosRegreso"); CopiaCompleta.trae(app, todo); Mem.p.edit().putString("puntosRegreso", p).commit() } }.onFailure { Motor.anotar("copia: $it") }
                if (r.isFailure) Toast.makeText(app, "La copia venía dañada y no se trajo completa", Toast.LENGTH_LONG).show() else if (todo == null) Toast.makeText(app, "Listo", Toast.LENGTH_SHORT).show() else { Toast.makeText(app, "Listo, la abro de nuevo", Toast.LENGTH_SHORT).show(); this@CopiaPagina.postDelayed({ CopiaCompleta.reabrir(app) }, 900) } }, medidas(TODO, dp(52), arriba = dp(16)))
            addView(context.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) } }
}

// ------------------------------------------------------------------ Cuánta pila gasta
@SuppressLint("SetTextI18n", "ViewConstructor")
class PilaPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Cuánta pila gasta", casa::cerrar) {
    private class Paso(val id: Int, val nombre: String, val nota: String)
    private val PASOS = listOf(Paso(0, "Como lo tienes", "Midiendo sin mover nada"), Paso(1, "Con la radio dormida", "Ahorrar batería encendido"), Paso(2, "Con menos fuerza", "La antena a media potencia"), Paso(3, "Sin el adaptador", ""))
    private val num = c.texto("—", 52f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; includeFontPadding = false; fontFeatureSettings = "tnum" }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.16f) }; private val b: TextView; private val r = c.columna()
    private var viva = false; @Volatile private var mide: Any? = null; private val medido = HashMap<Int, Float>(); private val llena by lazy { Pila.capacidad(context) }
    init {
        cuerpo.addView(num, medidas(TODO, JUSTO, arriba = dp(26))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(8)))
        b = c.boton("Medir", true) { if (mide == null) empezar() else parar() }; cuerpo.addView(b, medidas(TODO, dp(54), arriba = dp(20))); cuerpo.addView(r, medidas(TODO, JUSTO))
        parrafo("Mido lo que sale de la batería cada medio segundo. Tarda un minuto y medio: no toques la pantalla ni cambies el brillo, porque eso gasta más que el adaptador. Con el cargador conectado no se puede.", 16)
    }
    override fun alMostrar() { viva = true; keepScreenOn = true; removeCallbacks(late); post(late) }
    override fun alOcultar() { viva = false; keepScreenOn = false; removeCallbacks(late); parar() }
    private fun ciento(mw: Float) = mw / llena * 100
    private val late = object : Runnable { override fun run() { if (!viva) return; if (mide == null) { val l = Pila.leer(context); num.text = l?.let { "%.1f %%".format(ciento(it.mw)) } ?: "—"; sub.text = when { l == null -> "Este teléfono no dice cuánto gasta."; l.cargando -> "Está cargando. Quita el cargador para medir."; else -> "por hora, contando pantalla y todo lo demás\n${l.mw.toInt()} miliwatts en este momento" } }; postDelayed(this, 1500) } }
    private fun parar() { if (mide == null) return; mide = null; suelta(); b.text = "Medir"; pinta() }
    private fun suelta() { if (Pila.duerme != null) { Pila.duerme = null; Ajustes.aplicar() }; Motor.enfriar(Calor.db) }
    private fun empezar() {
        val l = Pila.leer(context); if (l == null || l.cargando) { Toast.makeText(context, if (l == null) "Este teléfono no deja medir su batería" else "Quita el cargador para medir", Toast.LENGTH_LONG).show(); return }
        if (Motor.estado.fase != Fase.EN_LINEA) { Toast.makeText(context, "Primero conéctate con el adaptador", Toast.LENGTH_LONG).show(); return }
        val yo = Any(); mide = yo; medido.clear(); r.vaciar(); b.text = "Parar"; val app = context.applicationContext
        thread(name = "pila") {
            for (p in PASOS.take(3)) { if (mide !== yo) return@thread; Pila.duerme = if (p.id == 1) true else if (p.id == 0) null else false; Ajustes.aplicar(); Motor.enfriar(if (p.id == 2) 6 else 0); val x = tramo(yo, app, p) ?: return@thread; medido[p.id] = x }
            post { if (mide === yo) { suelta(); num.text = "Quítalo"; sub.text = "Desconecta el adaptador para saber cuánto se lleva él solo.\nEspero un minuto."; b.text = "Dejarlo así" } }
            val t = SystemClock.elapsedRealtime(); while (mide === yo && com.lalocf.wifidriver.motor.Usb.buscar(app) != null && SystemClock.elapsedRealtime() - t < 60_000) Thread.sleep(500)
            if (mide === yo && com.lalocf.wifidriver.motor.Usb.buscar(app) == null) tramo(yo, app, PASOS[3])?.let { medido[3] = it }
            post { if (mide === yo) parar() }
        }
    }
    /** El valor de en medio de veinte segundos, ya que se asentó. */
    private fun tramo(yo: Any, app: Context, p: Paso): Float? {
        val v = ArrayList<Float>(); val t0 = SystemClock.elapsedRealtime(); while (mide === yo) { val t = SystemClock.elapsedRealtime() - t0; if (t > 25_000) break
            Pila.leer(app)?.let { if (it.cargando) { post { Toast.makeText(app, "Se conectó un cargador: paré la medida", Toast.LENGTH_LONG).show(); parar() }; return null }; if (t > 5000) v += it.mw }
            post { if (mide === yo) { num.text = "${(25 - t / 1000).coerceAtLeast(0)}"; sub.text = p.nombre + (if (p.nota.isEmpty()) "" else "\n${p.nota}") } }; Thread.sleep(500) }
        return if (mide !== yo || v.size < 8) null else v.sorted()[v.size / 2].also { Motor.anotar("pila, ${p.nombre.lowercase()}: ${it.toInt()} mW") }
    }
    private fun pinta() { if (medido.isEmpty()) return; r.vaciar(); val base = medido[3]
        r.addView(context.tarjeta { PASOS.forEach { p -> medido[p.id]?.let { x -> addView(context.renglon(p.nombre, "%.1f %% por hora".format(ciento(x)) + if (base != null && p.id < 3) " · él solo %.1f %%".format(ciento((x - base).coerceAtLeast(0f))) else "")) } } }, medidas(TODO, JUSTO, arriba = dp(16)))
        val a = medido[0]; val c1 = medido[1]; val c2 = medido[2]; if (a == null || c1 == null || c2 == null) { r.entrar(); return }
        val g1 = a - c1; val g2 = a - c2; val nada = maxOf(g1, g2) < a * .04f
        r.addView(context.texto(if (nada) "Ningún ajuste ahorra algo que se note. Así como está, está bien." else if (g1 >= g2) "Lo que más ahorra: dejar dormir la radio, unos ${"%.1f".format(ciento(g1))} % por hora. A cambio sube un poco el ping." else "Lo que más ahorra: bajarle la potencia a la antena, unos ${"%.1f".format(ciento(g2))} % por hora. Conviene si tienes cerca el módem.", 16f, Color.TEXTO, true).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(16), izq = dp(4), der = dp(4)))
        if (!nada) r.addView(context.boton(if (g1 >= g2) (if (Ajustes.ahorro) "Ya lo tienes encendido" else "Encender el ahorro") else "Usar media potencia", false) { if (g1 >= g2) Ajustes.ahorro = true else Ajustes.recorte = 3; Ajustes.aplicar(); Toast.makeText(context, if (g1 >= g2) "Listo" else "Listo. Se aplica al reiniciar el adaptador, en Ajustes", Toast.LENGTH_LONG).show() }, medidas(TODO, dp(50), arriba = dp(12)))
        r.entrar()
    }
}

// ------------------------------------------------------------------ Récords
@SuppressLint("SetTextI18n", "ViewConstructor")
class RecordsPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Récords", casa, 2000) {
    private val l = Columnas(c, true, c.dp(10)); private var visto = ""; private val racha = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    init { cuerpo.addView(racha, medidas(TODO, JUSTO, arriba = dp(6), abajo = dp(14))); cuerpo.addView(l, medidas(TODO, JUSTO)); parrafo("La bajada y la subida cuentan lo que aguantó cinco segundos seguidos, no un brinco. Todo se guarda solo mientras usas el adaptador.", 16)
        cuerpo.addView(c.enlace("Borrar mis récords") { Hoja(c, "¿Empezar de cero?") { h -> addView(c.nota("Se borran todos los récords. Lo demás no se toca."), medidas(TODO, JUSTO, arriba = dp(6))); addView(c.boton("Borrarlos", true) { Records.TODOS.forEach { Mem.pon("rec_$it", null as String?) }; h.dismiss(); visto = ""; latido() }, medidas(TODO, dp(50), arriba = dp(16))); addView(c.enlace("Mejor no") { h.dismiss() }, medidas(TODO, JUSTO)) } }, medidas(TODO, JUSTO, arriba = dp(6))); Records.deAntes() }
    override fun latido() {
        val a = Records.rachaDeAhora; racha.text = if (a > 60) "Ahorita llevas ${tiempo(a)} sin un solo corte" else "Lo mejor que ha dado tu internet"
        val v = listOf(Fila("baja", R.drawable.ic_cohete, "Bajada más alta") { "${mbps(it)} Mbps" }, Fila("sube", R.drawable.ic_velocidad, "Subida más alta") { "${mbps(it)} Mbps" }, Fila("prueba", R.drawable.ic_velocidad, "Mejor prueba de velocidad") { "${mbps(it)} Mbps" }, Fila("ping", R.drawable.ic_pulso, "Mejor ping a internet") { mseg(it) }, Fila("racha", R.drawable.ic_reloj, "Más tiempo sin cortes") { tiempo(it.toLong()) }, Fila("dia", R.drawable.ic_consumo, "El día que más usaste") { tamano((it * 1e6f).toLong()) }, Fila("senal", R.drawable.ic_antena, "Mejor señal") { "${it.toInt()} dBm" }, Fila("limpio", R.drawable.ic_escudo, "Más anuncios bloqueados en un día") { "%,d".format(Locale("es", "MX"), it.toLong()) })
        val k = v.joinToString { "${Records.de(it.k)?.v}" }; if (k == visto) return; visto = k; l.removeAllViews()
        v.forEach { f -> val x = Records.de(f.k); l.addView(context.fila { background = placa(Color.PIEZA, dp(20).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(14)); minimumHeight = dp(84); addView(context.icono(f.icono, if (x == null) Color.SUAVE else Color.VERDE, 28), medidas(dp(28), dp(28), der = dp(16)))
            addView(context.columna { addView(context.texto(f.nombre, 14f, Color.SUAVE)); addView(context.texto(x?.let { f.dice(it.v) } ?: "Todavía no", if (x == null) 17f else 23f, if (x == null) Color.SUAVE else Color.TEXTO, true).apply { fontFeatureSettings = "tnum" }); if (x != null) addView(context.texto(listOf(dia(x.t), x.red).filter { it.isNotEmpty() }.joinToString(" · "), 14f, Color.SUAVE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) }, medidas(0, JUSTO, 1f)) }) }
    }
    private class Fila(val k: String, val icono: Int, val nombre: String, val dice: (Float) -> String)
}

// ------------------------------------------------------------------ Acomodar el inicio
@SuppressLint("SetTextI18n", "ViewConstructor")
class InicioPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Acomodar el inicio", casa::cerrar) {
    private val l = c.columna(); private val f = c.columna()
    init {
        parrafo("Prende lo que quieras ver y súbelo o bájalo con las flechas.", 4); cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(14))); seccion("Tus herramientas"); cuerpo.addView(f, medidas(TODO, JUSTO))
        cuerpo.addView(c.boton("Agregar una herramienta") { agregar() }, medidas(TODO, dp(50), arriba = dp(12))); parrafo("También puedes dejar el dedo sobre cualquiera en Herramientas para fijarla o quitarla.", 10)
        cuerpo.addView(c.enlace("Dejarlo como venía") { Inicio.deFabrica(); pinta() }, medidas(TODO, JUSTO, arriba = dp(8)))
    }
    override fun alMostrar() = pinta()
    private fun flecha(baja: Boolean, puede: Boolean, que: String, g: () -> Unit) = context.icono(R.drawable.ic_sigue, if (puede) Color.TEXTO else Color.LINEA, 22).apply { rotation = if (baja) 90f else -90f; setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = que; if (puede) tocable(0, 22) { g(); vibrarSuave(context) } else isEnabled = false }
    private fun pinta() { val v = Inicio.orden().toMutableList(); l.vaciar(); Motor.avisar()
        l.addView(context.tarjeta { v.forEachIndexed { i, (t, si) -> addView(context.fila { setPadding(dp(6), dp(4), dp(4), dp(4)); minimumHeight = dp(64)
            fun mueve(d: Int) { val x = v.removeAt(i); v.add(i + d, x); Inicio.poner(v); pinta() }
            addView(flecha(false, i > 0, "Subir ${t.nombre}") { mueve(-1) }, medidas(dp(44), dp(44))); addView(flecha(true, i < v.size - 1, "Bajar ${t.nombre}") { mueve(1) }, medidas(dp(44), dp(44)))
            addView(context.interruptor(t.nombre, t.nota, si) { x -> v[i] = t to x; Inicio.poner(v); Motor.avisar(); if (x && t.id == "fijas" && Inicio.fijas().isEmpty()) agregar() }, medidas(0, JUSTO, 1f)) }) } })
        val h = Inicio.fijas(); f.vaciar(); if (h.isEmpty()) f.addView(context.nota("Ninguna todavía. Fija las que más uses y quedan a un toque.")) else f.addView(context.tarjeta { h.forEach { t -> addView(context.fila { setPadding(dp(18), 0, dp(4), 0); addView(context.texto(t, 16f, Color.TEXTO), medidas(0, JUSTO, 1f)); addView(context.icono(R.drawable.ic_cruz, Color.SUAVE).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Quitar $t"; tocable(0, 24) { Inicio.fijar(t, false); pinta() } }, medidas(dp(48), dp(48))) }) } })
    }
    private fun agregar() { val ya = Inicio.fijas(); val v = HerramientasSeccion(context, casa).titulos().filter { it !in ya }
        Hoja(context, "¿Cuál fijamos?") { h -> addView(android.widget.ScrollView(context).apply { addView(context.columna { v.forEach { t -> addView(context.texto(t, 16f, Color.TEXTO).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0); tocable(0, 12) { Inicio.fijar(t, true); h.dismiss(); pinta() } }, medidas(TODO, dp(50))) } }) }, medidas(TODO, (resources.displayMetrics.heightPixels * .55f).toInt(), arriba = dp(8))); addView(context.enlace("Cerrar") { h.dismiss() }, medidas(TODO, JUSTO)) } }
}

// ------------------------------------------------------------------ Icono y entrada
object Iconos {
    class Icono(val alias: String, val nombre: String, val dibujo: Int)
    val TODOS = listOf(Icono("MainActivity", "Clásico", R.mipmap.ic_launcher), Icono("IconoNoche", "Noche", R.mipmap.ic_launcher_noche), Icono("IconoAurora", "Aurora", R.mipmap.ic_launcher_aurora), Icono("IconoRadar", "Radar", R.mipmap.ic_launcher_radar), Icono("IconoFuego", "Fuego", R.mipmap.ic_launcher_fuego), Icono("IconoClaro", "Claro", R.mipmap.ic_launcher_claro))
    private fun parte(c: Context, i: Icono) = ComponentName(c, "com.lalocf.wifidriver.${i.alias}")
    /** El que se escogió, aunque todavía no se haya cambiado. */
    fun escogido(c: Context) = TODOS.firstOrNull { it.alias == Mem.s("icono") } ?: puesto(c)
    fun pedir(i: Icono) = Mem.pon("icono", i.alias)
    /** Android cierra la pantalla que se abrió con el icono viejo: por eso se cambia hasta que la persona sale de la app. */
    fun aplicar(c: Context) { val i = TODOS.firstOrNull { it.alias == Mem.s("icono") } ?: return; Mem.pon("icono", null as String?); if (i !== puesto(c)) runCatching { poner(c, i) }.onFailure { Motor.anotar("icono: $it") } }
    private fun puesto(c: Context) = TODOS.firstOrNull { c.packageManager.getComponentEnabledSetting(parte(c, it)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED } ?: TODOS[0]
    /** Primero se prende el nuevo y luego se apagan los demás, para que nunca se quede sin icono. */
    private fun poner(c: Context, i: Icono) { val p = c.packageManager; p.setComponentEnabledSetting(parte(c, i), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP); TODOS.filter { it !== i }.forEach { p.setComponentEnabledSetting(parte(c, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }; Motor.anotar("icono: ${i.nombre}") }
}
@SuppressLint("SetTextI18n", "ViewConstructor")
class IconosPagina(c: Context, private val casa: Anfitrion) : Pagina(c, "Icono y entrada", casa::cerrar) {
    private val l = c.columna()
    init {
        seccion("Icono"); cuerpo.addView(l, medidas(TODO, JUSTO)); parrafo("Se cambia cuando sales de la app y tarda unos segundos. Si lo tenías en una carpeta o en el dock, puede que Samsung lo regrese al final y haya que volver a acomodarlo.", 12); pinta()
        seccion("Animación al abrir"); cuerpo.addView(Segmentos(c, listOf("Siempre", "Una vez al día", "Nunca"), Mem.n("entrada", 0)) { Mem.pon("entrada", it) }, medidas(TODO, JUSTO))
        cuerpo.addView(c.boton("Verla") { val r = rootView as? android.view.ViewGroup ?: return@boton; val e = Entrada(c) { v -> r.removeView(v) }; r.addView(e, FrameLayout.LayoutParams(TODO, TODO)) }, medidas(TODO, dp(50), arriba = dp(12))); parrafo("Dura menos de dos segundos y con un toque se la salta. No sale cuando la app se abre sola al conectar el adaptador.", 10)
    }
    private fun pinta() { val c = context; val ya = Iconos.escogido(c); l.vaciar(); Iconos.TODOS.chunked(3).forEach { f -> l.addView(c.fila { f.forEach { i -> addView(c.columna { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(4), dp(14), dp(4), dp(12)); contentDescription = i.nombre; isSelected = i === ya
        addView(ImageView(c).apply { setImageResource(i.dibujo) }, medidas(dp(64), dp(64))); addView(c.texto(i.nombre, 14f, if (i === ya) Color.VERDE else Color.TEXTO, i === ya).apply { gravity = Gravity.CENTER }, medidas(TODO, JUSTO, arriba = dp(8)))
        tocable(if (i === ya) Color.PIEZA_ALTA else Color.PIEZA, 20, if (i === ya) Color.VERDE else 0) { if (i !== ya) { Iconos.pedir(i); vibrarSuave(c); pinta(); Toast.makeText(c, "Se cambia en cuanto salgas de la app", Toast.LENGTH_SHORT).show() } } }, medidas(0, JUSTO, 1f, izq = dp(4), der = dp(4))) } }, medidas(TODO, JUSTO, abajo = dp(8))) } }
}

/** Al abrir la app: el adaptador llega girando, levanta sus antenas y suelta la señal. Un toque se la salta. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Entrada(c: Context, private val alFin: (View) -> Unit) : FrameLayout(c) {
    private var acabo = false; private val nombre = c.texto("WiFi Driver", 34f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; alpha = 0f; letterSpacing = .3f }; private val vista: Vista3D
    init {
        setBackgroundColor(Color.FONDO); isClickable = true; contentDescription = "WiFi Driver"; vista = Vista3D(c) { post { fuera() } }; vista.estado.apply { figura = Figura.ADAPTADOR; conectado = false; antenas = false; ondas = AdaptadorOndas.NINGUNA }; vista.alpha = 0f
        addView(vista, LayoutParams(TODO, dp(360), Gravity.CENTER).apply { bottomMargin = dp(70) }); addView(nombre, LayoutParams(TODO, JUSTO, Gravity.CENTER).apply { topMargin = dp(170) }); setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_UP) fuera(); true }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow()
        vista.animate().alpha(1f).setDuration(220).start(); vista.scaleX = .82f; vista.scaleY = .82f; vista.animate().scaleX(1f).scaleY(1f).setDuration(900).setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start()
        postDelayed({ vista.estado.conectado = true; vista.vuelta() }, 120); postDelayed({ vista.estado.antenas = true }, 560); postDelayed({ vista.estado.ondas = AdaptadorOndas.EN_LINEA; vista.estado.baja = .7f }, 900)
        nombre.animate().alpha(1f).setStartDelay(520).setDuration(420).start(); android.animation.ValueAnimator.ofFloat(.3f, 0f).apply { startDelay = 520; duration = 620; interpolator = android.view.animation.DecelerateInterpolator(2f); addUpdateListener { nombre.letterSpacing = it.animatedValue as Float }; start() }
        postDelayed({ fuera() }, 1850)
    }
    private fun fuera() { if (acabo) return; acabo = true; animate().alpha(0f).setDuration(260).withEndAction { vista.cerrar(); alFin(this) }.start(); vista.animate().scaleX(1.25f).scaleY(1.25f).setStartDelay(0).setDuration(260).start() }
    companion object {
        /** Si esta vez toca verla. */
        fun toca(): Boolean { if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return false; val h = java.time.LocalDate.now().toString(); return when (Mem.n("entrada", 0)) { 0 -> true; 1 -> (Mem.s("entradaDia") != h).also { Mem.pon("entradaDia", h) }; else -> false } }
    }
}
