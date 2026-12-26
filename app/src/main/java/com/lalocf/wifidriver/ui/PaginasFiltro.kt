package com.lalocf.wifidriver.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.*
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

private val ES = Locale("es", "MX")
private fun miles(n: Long) = NumberFormat.getIntegerInstance(ES).format(n)
private fun hace(s: Long) = if (s < 5) "ahora" else "hace ${tiempo(s)}"
private val MODOS = listOf("Normal", "Frenar", "Sin internet")

// ------------------------------------------------------------------ Bloqueo de anuncios
class AnunciosPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Bloqueo de anuncios", casa, 1500) {
    private val hoy = c.texto("0", 44f, Color.VERDE, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }; private val nota = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private val aviso = c.texto("", 14f, Color.AMBAR).apply { setLineSpacing(0f, 1.15f); background = placa(Color.PIEZA, dp(18).toFloat()); setPadding(dp(18), dp(14), dp(18), dp(14)) }
    private val ultimos = c.columna(); private val propios = c.columna(); private val rLista = c.renglon("Lista"); private val rFecha = c.renglon("Versión"); private val renovar: TextView
    private var visto = ""

    init {
        cuerpo.addView(hoy, medidas(TODO, JUSTO, arriba = dp(6))); cuerpo.addView(nota, medidas(TODO, JUSTO, abajo = dp(14)))
        cuerpo.addView(aviso, medidas(TODO, JUSTO, abajo = dp(12)))
        tarjeta { addView(c.interruptor("Bloquear anuncios y rastreadores", "La app revisa cada nombre que piden tus apps y no deja pasar los que están en la lista.", Filtro.anuncios) { Filtro.anuncios = it; FiltroService.ajustar(c); latido() })
            addView(c.interruptor("También sin el adaptador", "Sigue bloqueando con el Wi-Fi o los datos del teléfono. Android muestra una llave arriba, y no se puede usar otra VPN al mismo tiempo.", Filtro.sinAdaptador) { si ->
                if (!si) Filtro.sinAdaptador = false else casa.pedirVpn { ok -> Filtro.sinAdaptador = ok; if (!ok) { Toast.makeText(c, "Sin ese permiso no se puede", Toast.LENGTH_SHORT).show(); casa.cerrar() } }
            })
        }
        parrafo("No quita los anuncios de YouTube, Instagram, Facebook ni TikTok: salen del mismo lugar que los videos y bloquearlos rompería la app.", 12).textSize = 14f
        seccion("Bloquear también"); tarjeta { Filtro.temas.forEach { t -> addView(c.interruptor(t.nombre, t.nota, Filtro.conTema(t)) { si ->
            if (si) Toast.makeText(c, "Descargando la lista…", Toast.LENGTH_SHORT).show()
            Filtro.ponerTema(t, si) { e -> post { FiltroService.ajustar(c); if (e != null) { Toast.makeText(c, "No se pudo: $e", Toast.LENGTH_LONG).show(); casa.cerrar() } else if (si) Toast.makeText(c, "Listo: ${t.nombre.lowercase()}", Toast.LENGTH_SHORT).show() } }
        }) } }
        seccion("Últimos bloqueados"); cuerpo.addView(ultimos, medidas(TODO, JUSTO))
        seccion("Tus sitios"); cuerpo.addView(propios, medidas(TODO, JUSTO)); cuerpo.addView(c.boton("Agregar un sitio") { agregar() }, medidas(TODO, dp(50), arriba = dp(10)))
        seccion("La lista"); tarjeta { addView(rLista); addView(rFecha) }
        renovar = c.boton("Actualizar la lista") { actualizar() }; cuerpo.addView(renovar, medidas(TODO, dp(50), arriba = dp(10)))
        parrafo("Es la lista libre de Steven Black. Se renueva sola cada semana.", 8).textSize = 13f
        pintarPropios()
    }
    override fun latido() {
        val v = Motor.cuentasFiltro(); val n = Filtro.bloqueadosEn(1); val s = miles(n); if (hoy.text != s) hoy.text = s
        hoy.setTextColor(if (Filtro.anuncios) Color.VERDE else Color.SUAVE)
        nota.text = (if (FiltroService.encendido) "Encendido sin el adaptador\n" else "") + (if (n == 1L) "bloqueado hoy" else "bloqueados hoy") + " · ${miles(Filtro.bloqueadosEn(7))} en 7 días" + if (v[0] > 20) "\n${v[1] * 100 / v[0]} % de lo que piden tus apps" else ""
        val priv = Filtro.dnsPrivado; aviso.visibility = if (priv != null) VISIBLE else GONE; if (priv != null) aviso.text = "En Android tienes fijo el DNS privado «$priv». Los nombres van cifrados y la app no puede revisarlos. Para que funcione, ponlo en Automático en Ajustes de Android › Conexiones › Más ajustes › DNS privado."
        rLista.dato.text = if (v[2] == 0L) "Cargando" else "${miles(v[2])} sitios"; rFecha.dato.text = Filtro.actualizada.let { if (it == 0L) "La que trae la app" else SimpleDateFormat("d MMM, h:mm a", ES).format(Date(it)) }
        val l = Motor.ultimosBloqueados().take(25); val k = l.joinToString { it.sitio + it.veces + "," + it.hace / 60 }; if (k == visto && k.isNotEmpty()) return
        visto = k; ultimos.vaciar()
        ultimos.addView(context.tarjeta {
            if (l.isEmpty()) addView(context.texto(if (Motor.estado.fase == Fase.EN_LINEA) "Todavía nada. Abre una página o un juego y vuelve." else if (FiltroService.encendido) "Todavía nada. Abre una página o un juego y vuelve." else "Conecta el adaptador para que empiece.", 15f, Color.SUAVE).apply { setPadding(dp(18), dp(10), dp(18), dp(10)) })
            l.forEach { b -> val s = b.sitio; val veces = b.veces; val seg = b.hace; addView(context.fila {
                setPadding(dp(18), dp(9), dp(14), dp(9)); minimumHeight = dp(52); tocable(0, 14) { tocado(s) }
                addView(context.columna { addView(context.texto(s, 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); addView(context.texto((if (veces == 1) "1 vez" else "$veces veces") + " · ${hace(seg)}" + if (b.lista > 0) " · ${Filtro.nombresListas[b.lista].lowercase()}" else "", 13f, if (b.lista == 1) Color.AMBAR else Color.SUAVE)) }, medidas(0, JUSTO, 1f, der = dp(8))); addView(context.icono(R.drawable.ic_sigue, Color.SUAVE, 18))
            }) }
        })
    }
    private fun tocado(s: String) = Hoja(context, "¿Dejar pasar este sitio?") { h ->
        addView(context.texto(s, 16f, Color.VERDE), medidas(TODO, JUSTO, arriba = dp(8))); addView(context.texto("Hazlo si una página o app dejó de funcionar. Tarda unos segundos en notarse.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(6)))
        addView(context.boton("Permitir", true) { Filtro.bloqueados -= s; Filtro.permitidos += s; h.dismiss(); pintarPropios() }, medidas(TODO, dp(52), arriba = dp(18))); addView(context.boton("Cancelar") { h.dismiss() }, medidas(TODO, dp(50), arriba = dp(8)))
    }.let { }
    private fun pintarPropios() {
        propios.vaciar(); val si = Filtro.permitidos.sorted(); val no = Filtro.bloqueados.sorted()
        propios.addView(context.tarjeta {
            if (si.isEmpty() && no.isEmpty()) addView(context.texto("Aquí salen los que permitas o bloquees tú.", 15f, Color.SUAVE).apply { setPadding(dp(18), dp(10), dp(18), dp(10)) })
            fun uno(s: String, t: String, col: Int, quitar: () -> Unit) = addView(context.fila { setPadding(dp(18), dp(4), dp(6), dp(4)); addView(context.columna { addView(context.texto(s, 15f)); addView(context.texto(t, 13f, col)) }, medidas(0, JUSTO, 1f)); addView(context.enlace("Quitar") { quitar(); pintarPropios() }) })
            si.forEach { s -> uno(s, "Permitido", Color.VERDE) { Filtro.permitidos -= s } }; no.forEach { s -> uno(s, "Bloqueado", Color.ROJO) { Filtro.bloqueados -= s } }
        })
    }
    private fun agregar() { Hoja(context, "Agregar un sitio", true) { h ->
        val t = context.campo("ejemplo.com"); val e = context.texto("También cuenta todo lo que termine así, como www.ejemplo.com.", 14f, Color.SUAVE); addView(t, medidas(TODO, JUSTO, arriba = dp(14))); addView(e, medidas(TODO, JUSTO, arriba = dp(8)))
        fun poner(permitir: Boolean) {
            val s = t.text.toString().trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore('/').trim('.')
            if (!Regex("[a-z0-9_-]+(\\.[a-z0-9_-]+)+").matches(s) || s.none { it.isLetter() }) { e.text = "Escríbelo como ejemplo.com"; e.setTextColor(Color.ROJO); return }
            if (permitir) { Filtro.bloqueados -= s; Filtro.permitidos += s } else { Filtro.permitidos -= s; Filtro.bloqueados += s }; h.dismiss(); pintarPropios()
        }
        addView(context.fila { addView(context.boton("Bloquear", true) { poner(false) }, medidas(0, dp(52), 1f, der = dp(5))); addView(context.boton("Permitir") { poner(true) }, medidas(0, dp(52), 1f, izq = dp(5))) }, medidas(TODO, JUSTO, arriba = dp(16)))
    } }
    private fun actualizar() { renovar.text = "Descargando…"; Filtro.actualizar { e -> post { renovar.text = "Actualizar la lista"; latido(); Toast.makeText(context, if (e == null) "Lista al día" else "No se pudo: $e", Toast.LENGTH_SHORT).show() } } }
}

// ------------------------------------------------------------------ Tráfico por app
class TraficoPagina(c: Context, private val casa: Anfitrion) : PaginaViva(c, "Tráfico por app", casa, 1000) {
    private class Vista(val v: LinearLayout, val dato: TextView, val sub: TextView, val barra: BarraUso)
    private val total = c.texto("0 Kbps", 34f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }; private val sub = c.texto("", 15f, Color.SUAVE).apply { gravity = Gravity.CENTER }
    private val lista = c.columna(); private val vistas = HashMap<Int, Vista>(); private var orden = ""; private val deRed = c.columna(); private var redVista = "-"

    init {
        cuerpo.addView(total, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(sub, medidas(TODO, JUSTO))
        cuerpo.addView(c.boton("Cortar descargas pesadas", true) {
            val n = Motor.cortar(-1); Toast.makeText(c, when (n) { 0 -> "No hay nada pesado en este momento"; 1 -> "Corté 1 descarga"; else -> "Corté $n descargas" }, Toast.LENGTH_SHORT).show()
        }, medidas(TODO, dp(54), arriba = dp(16)))
        parrafo("Suelta lo que esté llenando tu internet. No toca los juegos ni las llamadas. Si una app vuelve a descargar, frénala.", 8).textSize = 14f
        seccion("En este internet"); cuerpo.addView(deRed, medidas(TODO, JUSTO))
        seccion("Quién lo está usando"); cuerpo.addView(lista, medidas(TODO, JUSTO))
        cuerpo.addView(c.boton("Escoger otra app") { casa.abrir(ReglasPagina(c, casa)) }, medidas(TODO, dp(50), arriba = dp(10)))
        seccion("Ajustes")
        tarjeta {
            addView(c.interruptor("Avisarme si una app gasta de más", "Cuando pasa del triple de lo que gasta en un día normal. Aprende en tres días.", Tragona.activa) { Tragona.activa = it })
            addView(c.interruptor("Menos paquetes en descargas", "Hace que videos y páginas usen TCP en vez de QUIC. El adaptador manda menos acuses; en algunas redes va mejor y en otras no cambia.", Filtro.sinQuic) { Filtro.sinQuic = it })
            addView(c.interruptor("Sin internet basura", "No manda por el aire avisos viejos de Windows ni búsquedas a toda la red que nadie contesta. Le deja la antena a lo que sí usas.", Filtro.sinBasura) { Filtro.sinBasura = it })
        }
        if (Build.VERSION.SDK_INT < 29) parrafo("En Android 9 y anteriores el sistema no dice de qué app es cada conexión.", 10, Color.AMBAR)
    }
    /** De quién es lo que se está viendo y qué tiene puesto. */
    private fun pintarRed() {
        val r = Donde.clave; val v = Filtro.conRegla(r); val otras = Filtro.redesConReglas().filter { it != r }; val k = "$r $v $otras ${FiltroService.encendido} ${Donde.conAdaptador}"; if (k == redVista) return
        redVista = k; deRed.vaciar(); val c = context
        deRed.addView(c.tarjeta {
            addView(c.renglon("Conectado a", Donde.nombre(r) + if (r.isEmpty()) "" else if (Donde.conAdaptador) ", con el adaptador" else ", sin el adaptador"))
            if (v.isEmpty()) addView(c.texto("Aquí ninguna app tiene freno. Lo que pongas se queda en esta red y vuelve solo cada vez que te conectes a ella.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f); setPadding(dp(18), dp(4), dp(18), dp(10)) })
            v.forEach { (q, _) -> val i = runCatching { c.packageManager.getApplicationInfo(q, 0) }.getOrNull() ?: return@forEach; val a = Apps.vista(c, i); val m = Filtro.modo(q, r)
                addView(c.fila { setPadding(dp(16), dp(8), dp(16), dp(8)); minimumHeight = dp(52); addView(iconoApp(c, a.icono), medidas(dp(30), dp(30), der = dp(14))); addView(c.texto(a.nombre, 16f), medidas(0, JUSTO, 1f)); addView(c.texto(if (m == Filtro.BLOQUEO) "Sin internet" else "${Filtro.topeDe(q, r) / 1000} Mbps", 14f, if (m == Filtro.BLOQUEO) Color.ROJO else Color.AMBAR)); tocable(0, 14) { reglaDe(c, q, a.nombre, i.uid, casa) { latido() } } }) }
        })
        if (r.isNotEmpty() && otras.isNotEmpty()) deRed.addView(c.boton("Copiar lo de otra red") { Hoja(c, "¿De cuál red?") { h -> otras.forEach { o -> addView(c.texto("${Donde.nombre(o)} (${Filtro.conRegla(o).size})", 16f).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0); tocable(0, 12) { Filtro.copiarReglas(o, r); h.dismiss(); latido() } }, medidas(TODO, dp(52))) } } }, medidas(TODO, dp(50), arriba = dp(10)))
        if (!Donde.conAdaptador && v.isNotEmpty() && Filtro.sinAdaptador) deRed.addView(c.texto("Mientras haya apps con freno y sin adaptador, los anuncios se bloquean solo en esas apps. Android no permite las dos cosas completas a la vez.", 13f, Color.AMBAR).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4)))
        if (Donde.sinNombre) deRed.addView(c.texto("Android no me deja ver el nombre de este Wi-Fi. Con el permiso de ubicación, y la ubicación prendida, lo reconozco siempre.", 13f, Color.AMBAR).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(8), izq = dp(4)))
        if (Donde.sinNombre) deRed.addView(c.boton("Dar el permiso") { casa.pedirNombre() }, medidas(TODO, dp(48), arriba = dp(8)))
    }
    override fun latido() {
        pintarRed()
        val e = Motor.estado; val enlace = e.fase == Fase.EN_LINEA; val on = enlace || FiltroService.controlando; total.text = if (enlace) velocidad(e.bajadaPs + e.subidaPs) else if (Donde.clave.isEmpty()) "Sin conexión" else Donde.nombre()
        if (!enlace) sub.text = if (FiltroService.controlando) "Abajo salen solo las apps que tienen freno." else if (Donde.clave.isEmpty()) "" else "Puedes frenar apps también sin el adaptador."
        if (!on && vistas.isEmpty()) return
        thread {
            val g = if (on) Motor.gastos() else emptyList(); val l = g.filter { it.uid >= 0 || it.bajada + it.subida > 20_000 }.map { it to Apps.de(context, it.uid) }.groupBy { it.second.paquete ?: it.second.nombre }.values
                .map { x -> val m = x.maxBy { it.first.bajada + it.first.subida }; Gasto(m.first.uid, x.sumOf { it.first.subida }, x.sumOf { it.first.bajada }, x.sumOf { it.first.conexiones }, x.sumOf { it.first.porSegundo }, 0) to m.second }.sortedWith(compareByDescending<Pair<Gasto, AppVista>> { it.first.bajada + it.first.subida }).take(30)
            post { if (viva) pintar(l) }
        }
    }
    private fun pintar(l: List<Pair<Gasto, AppVista>>) {
        val con = l.sumOf { it.first.conexiones }; if (Motor.estado.fase == Fase.EN_LINEA) sub.text = if (con == 1) "1 conexión abierta" else "$con conexiones abiertas"
        // El orden solo cambia si cambian las apps, para que no se muevan debajo del dedo
        val k = l.map { it.first.uid }.sorted().joinToString()
        if (k != orden) { orden = k; vistas.clear(); lista.vaciar(); lista.addView(context.tarjeta { if (l.isEmpty()) addView(context.texto("Nada todavía. Abre una app y vuelve.", 15f, Color.SUAVE).apply { setPadding(dp(18), dp(10), dp(18), dp(10)) }); l.forEach { (g, a) -> addView(renglon(g, a)) } }) }
        val mas = l.maxOfOrNull { it.first.bajada + it.first.subida }?.coerceAtLeast(1) ?: 1
        l.forEach { (g, a) -> vistas[g.uid]?.let { v ->
            val m = a.paquete?.let(Filtro::modo) ?: 0; v.dato.text = if (g.porSegundo > 500) velocidad(g.porSegundo) else "—"; v.dato.setTextColor(if (g.porSegundo > 60_000) Color.VERDE else Color.SUAVE)
            v.sub.text = (if (m == Filtro.FRENO) "${Filtro.topeDe(a.paquete!!) / 1000} Mbps · " else if (m == Filtro.BLOQUEO) "Sin internet · " else "") + "↓ ${tamano(g.bajada)}  ↑ ${tamano(g.subida)}"; v.sub.setTextColor(if (m == Filtro.BLOQUEO) Color.ROJO else if (m == Filtro.FRENO) Color.AMBAR else Color.SUAVE)
            v.barra.poner((g.bajada + g.subida) / mas.toFloat(), if (m == Filtro.BLOQUEO) Color.ROJO else if (m == Filtro.FRENO) Color.AMBAR else Color.VERDE)
        } }
    }
    private fun renglon(g: Gasto, a: AppVista) = context.columna {
        setPadding(dp(16), dp(10), dp(16), dp(10)); val d = context.texto("—", 15f).apply { fontFeatureSettings = "tnum"; gravity = Gravity.END }; val s = context.texto("", 13f, Color.SUAVE).apply { fontFeatureSettings = "tnum"; maxLines = 1 }; val b = BarraUso(context)
        addView(context.fila { addView(iconoApp(context, a.icono), medidas(dp(34), dp(34), der = dp(14))); addView(context.columna { addView(context.texto(a.nombre, 16f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); addView(s) }, medidas(0, JUSTO, 1f, der = dp(8))); addView(d) })
        addView(b, medidas(TODO, dp(4), arriba = dp(8), izq = dp(48))); if (a.paquete != null) tocable(0, 16) { reglaDe(context, a.paquete, a.nombre, g.uid, casa) { latido() } }
        vistas[g.uid] = Vista(this, d, s, b)
    }
}
fun iconoApp(c: Context, d: android.graphics.drawable.Drawable?): View = if (d != null) ImageView(c).apply { setImageDrawable(d) } else c.icono(R.drawable.ic_apps, Color.SUAVE, 34).apply { setPadding(dp(5), dp(5), dp(5), dp(5)) }

private val TOPES = listOf(1000, 2000, 3000, 5000, 8000, 15000)
/** Lo que se le pone a una app se guarda para el internet en el que se está. */
private fun reglaDe(c: Context, paquete: String, nombre: String, uid: Int, casa: Anfitrion, listo: () -> Unit) {
    if (Donde.clave.isEmpty()) { Toast.makeText(c, "Conéctate a un internet primero: lo que pongas se guarda para esa red", Toast.LENGTH_LONG).show(); return }
    Hoja(c, nombre) { h ->
        val red = Donde.clave; var kbps = Filtro.topeDe(paquete, red); val n = c.texto("", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f); minLines = 2 }; val topes = c.columna()
        fun di(m: Int) { topes.visibility = if (m == Filtro.FRENO) View.VISIBLE else View.GONE; n.text = when (m) { Filtro.FRENO -> "No pasa de ${kbps / 1000} Mbps en ${Donde.nombre(red)}."; Filtro.BLOQUEO -> "No sale a internet en ${Donde.nombre(red)}. En las demás redes sigue igual."; else -> "Usa todo el internet que necesite en ${Donde.nombre(red)}." } }
        fun poner(m: Int) {
            fun va() { Filtro.ponerModo(paquete, m, kbps, red); if (m == Filtro.BLOQUEO && uid >= 0) Motor.cortar(uid); di(m); listo() }
            // Con el adaptador el permiso ya está; sin él hace falta la VPN de la app para poder frenarla
            if (m != Filtro.NORMAL && DriverService.actual?.conTunel != true) casa.pedirVpn { si -> if (si) va() else Toast.makeText(c, "Sin ese permiso no se puede frenar cuando no está el adaptador", Toast.LENGTH_LONG).show() } else va()
        }
        addView(Segmentos(c, MODOS, Filtro.modo(paquete, red)) { poner(it) }, medidas(TODO, JUSTO, arriba = dp(16))); addView(n, medidas(TODO, JUSTO, arriba = dp(10)))
        topes.addView(c.texto("Lo más que puede usar, en Mbps", 14f, Color.SUAVE)); topes.addView(Segmentos(c, TOPES.map { "${it / 1000}" }, TOPES.indexOf(kbps).coerceAtLeast(0)) { kbps = TOPES[it]; poner(Filtro.FRENO) }, medidas(TODO, JUSTO, arriba = dp(6))); addView(topes, medidas(TODO, JUSTO, arriba = dp(6))); di(Filtro.modo(paquete, red))
        if (uid >= 0) addView(c.boton("A dónde se conecta") { h.dismiss(); casa.abrir(DestinosPagina(c, casa, uid, nombre)) }, medidas(TODO, dp(50), arriba = dp(14)))
        if (uid >= 0) addView(c.boton("Cortar sus conexiones") { val k = Motor.cortar(uid); Toast.makeText(c, if (k == 1) "Corté 1 conexión" else "Corté $k conexiones", Toast.LENGTH_SHORT).show(); h.dismiss() }, medidas(TODO, dp(50), arriba = dp(8)))
        addView(c.boton("Listo", true) { h.dismiss() }, medidas(TODO, dp(52), arriba = dp(8)))
    }
}

/** Todas las apps, para frenar o bloquear una que todavía no ha usado la red. */
class ReglasPagina(c: Context, casa: Anfitrion) : Pagina(c, "Escoger una app", casa::cerrar) {
    private val l = c.columna()
    init {
        cuerpo.addView(l, medidas(TODO, JUSTO, arriba = dp(6))); l.addView(c.texto("Buscando tus apps…", 15f, Color.SUAVE))
        thread {
            val pm = c.packageManager; @Suppress("DEPRECATION") val a = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }.filter { it.packageName != c.packageName }
                .map { it to AppVista(pm.getApplicationLabel(it).toString(), it.packageName, runCatching { pm.getApplicationIcon(it) }.getOrNull()) }.sortedWith(compareByDescending<Pair<android.content.pm.ApplicationInfo, AppVista>> { Filtro.modo(it.first.packageName) }.thenBy { it.second.nombre.lowercase() })
            post { l.vaciar(); l.addView(c.tarjeta { a.forEach { (i, v) -> addView(c.fila {
                setPadding(dp(16), dp(10), dp(16), dp(10)); minimumHeight = dp(56); val m = c.texto("", 14f); fun di() { val x = Filtro.modo(i.packageName); m.text = if (x == 0) "" else MODOS[x]; m.setTextColor(if (x == Filtro.BLOQUEO) Color.ROJO else Color.AMBAR) }; di()
                addView(iconoApp(c, v.icono), medidas(dp(32), dp(32), der = dp(14))); addView(c.texto(v.nombre, 16f), medidas(0, JUSTO, 1f)); addView(m); tocable(0, 14) { reglaDe(c, i.packageName, v.nombre, i.uid, casa) { di() } }
            }) } }) }
        }
    }
}

/** Rayita que crece suave hasta su lugar. */
class BarraUso(c: Context) : View(c) {
    private var va = 0f; private var meta = 0f; private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); private var col = Color.VERDE
    fun poner(x: Float, color: Int) { if (x != meta || color != col) { meta = x.coerceIn(0f, 1f); col = color; invalidate() } }
    override fun onDraw(cv: android.graphics.Canvas) {
        va = if (android.animation.ValueAnimator.areAnimatorsEnabled()) va + (meta - va) * .14f else meta; val r = height / 2f
        p.color = Color.LINEA; cv.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p); p.color = col; if (va > .004f) cv.drawRoundRect(0f, 0f, (width * va).coerceAtLeast(height.toFloat()), height.toFloat(), r, r, p)
        if (kotlin.math.abs(meta - va) > .002f) postInvalidateOnAnimation()
    }
}

// ------------------------------------------------------------------ Afinar la velocidad
class AfinarPagina(c: Context, casa: Anfitrion) : PaginaViva(c, "Afinar velocidad", casa, 400) {
    private val estado = c.texto("", 18f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; minLines = 1 }; private val sub = c.texto("", 14f, Color.SUAVE).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private val barra = BarraUso(c); private val boton: TextView; private val tabla = c.columna(); private var visto = "?"
    init {
        parrafo("Mide tu adaptador con distintos anchos de canal, generaciones y potencias, y deja los ajustes que den más en tu casa.", 4)
        cuerpo.addView(estado, medidas(TODO, JUSTO, arriba = dp(26))); cuerpo.addView(sub, medidas(TODO, JUSTO, arriba = dp(4))); cuerpo.addView(barra, medidas(TODO, dp(6), arriba = dp(18), izq = dp(28), der = dp(28)))
        boton = c.boton("Empezar", true) { if (Afinador.corriendo) { Afinador.cancelar(); latido() } else conCandado(c) { Afinador.empezar(); latido() } }; cuerpo.addView(boton, medidas(TODO, dp(54), arriba = dp(22))); cuerpo.addView(tabla, medidas(TODO, JUSTO, arriba = dp(14)))
        parrafo("Deja el teléfono quieto y sin descargas mientras mide. El internet se corta unos segundos en cada cambio.", 14).textSize = 14f
    }
    override fun latido() {
        val a = Afinador; keepScreenOn = a.corriendo; barra.visibility = if (a.corriendo) VISIBLE else INVISIBLE; barra.poner(a.avance, Color.VERDE); boton.text = if (a.corriendo) "Cancelar" else if (a.medidas.isEmpty()) "Empezar" else "Medir otra vez"
        val listo = Motor.estado.fase == Fase.EN_LINEA; val puede = a.corriendo || listo; boton.isEnabled = puede; boton.alpha = if (puede) 1f else .45f; val e = a.elegida; val f = a.falla
        val (t, s) = when {
            a.corriendo -> a.paso to "Puedes salir de aquí, sigue midiendo."
            f != null -> "No se terminó" to (if (f.isEmpty()) "Lo cancelaste. " else f.replaceFirstChar { it.uppercase() } + ". ") + "Tus ajustes quedaron como estaban."
            e != null && e != a.antes -> "Quedó en ${e.nombre}" to "Fue la que más dio, también al repetir la medición."
            e != null -> "Tus ajustes ya son los mejores" to "Nada le ganó por más de 8 %. " + if (parejas()) "Todas salieron casi iguales: el tope lo pone tu internet, no el adaptador." else ""
            !listo -> "Conecta el adaptador" to "Tiene que estar en tu red para medir."
            else -> "Listo para medir" to "Tarda unos 4 minutos y puede gastar más de 500 MB si tu internet es rápido."
        }
        if (estado.text != t) { estado.text = t; estado.entrar() }; if (sub.text != s) sub.text = s
        val k = a.medidas.joinToString { "${it.radio}${it.baja}" } + e; if (k == visto) return
        visto = k; tabla.vaciar(); if (a.medidas.isEmpty()) return
        val mas = a.medidas.maxOf { it.baja }.coerceAtLeast(1f)
        tabla.addView(context.tarjeta { a.medidas.forEach { m -> val esta = m.radio == e; addView(context.columna {
            setPadding(dp(18), dp(11), dp(18), dp(11)); addView(context.fila { addView(context.texto(m.radio.nombre, 15f, if (esta) Color.VERDE else Color.TEXTO, esta), medidas(0, JUSTO, 1f)); if (m.radio == a.antes) addView(context.texto("la de antes", 13f, Color.SUAVE)) })
            addView(BarraUso(context).apply { poner(m.baja / mas, if (esta) Color.VERDE else Color.SUAVE) }, medidas(TODO, dp(4), arriba = dp(7)))
            addView(context.texto("↓ ${mbps(m.baja)}   ↑ ${mbps(m.sube)} Mbps   ping ${mseg(m.ping)}", 14f, Color.SUAVE).apply { fontFeatureSettings = "tnum" }, medidas(TODO, JUSTO, arriba = dp(6)))
        }) } })
    }
    private fun parejas() = Afinador.medidas.let { l -> l.size > 1 && l.minOf { it.baja } > l.maxOf { it.baja } * .85f }
}
