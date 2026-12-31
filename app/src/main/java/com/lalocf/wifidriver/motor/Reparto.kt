package com.lalocf.wifidriver.motor

import android.content.Context
import android.content.pm.ApplicationInfo
import com.lalocf.wifidriver.R
import kotlin.concurrent.thread

/**
 * Con dos internet, cada uno hace lo suyo: uno los videos, el otro las descargas, o como la persona quiera. Las apps que
 * van por el teléfono quedan fuera de la VPN, así que salen directo y a toda su velocidad.
 */
object Reparto {
    class Trabajo(val id: String, val nombre: String, val nota: String, val icono: Int)
    const val VIDEO = "video"; const val BAJAR = "bajar"; const val JUGAR = "jugar"; const val MUSICA = "musica"; const val SOCIAL = "social"; const val NAVEGAR = "navegar"; const val RESTO = "resto"
    val TRABAJOS = listOf(Trabajo(VIDEO, "Videos y series", "YouTube, Netflix y parecidas", R.drawable.ic_video), Trabajo(BAJAR, "Descargas", "Tiendas y lo que bajas en esta app", R.drawable.ic_bajar), Trabajo(JUGAR, "Juegos", "Lo que Android dice que es juego", R.drawable.ic_juego),
        Trabajo(MUSICA, "Música", "Spotify y parecidas", R.drawable.ic_pulso), Trabajo(SOCIAL, "Redes y mensajes", "WhatsApp, Facebook, TikTok", R.drawable.ic_equipos), Trabajo(NAVEGAR, "Navegar", "Chrome y otros navegadores", R.drawable.ic_mundo), Trabajo(RESTO, "Todo lo demás", "Las que no son de los otros grupos", R.drawable.ic_apps))
    class Mezcla(val nombre: String, val nota: String, val telefono: Set<String>)
    val MEZCLAS = listOf(Mezcla("Descargas aparte", "El Wi-Fi descarga; el adaptador hace todo lo demás", setOf(BAJAR)), Mezcla("Videos aparte", "El adaptador es solo para ver videos; el Wi-Fi hace lo demás", TRABAJOS.map { it.id }.toSet() - VIDEO), Mezcla("Juegos aparte", "El adaptador es solo para jugar; el Wi-Fi hace lo demás", TRABAJOS.map { it.id }.toSet() - JUGAR),
        Mezcla("Todo al adaptador", "El Wi-Fi descansa, listo para cubrirlo", emptySet()), Mezcla("Todo al Wi-Fi", "El adaptador descansa, listo para cubrirlo", TRABAJOS.map { it.id }.toSet()))

    private lateinit var app: Context
    fun iniciar(c: Context) { if (!::app.isInitialized) app = c.applicationContext }
    var encendido get() = Mem.b("reparto", false); set(v) { Mem.pon("reparto", v); if (v) calcular() else Suma.aplicar(); DriverService.actual?.refrescarAviso() }
    /** Los trabajos que hace el teléfono. Los demás son del adaptador. */
    var telefono: Set<String> get() = Mem.s("repartoTel")?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: setOf(BAJAR); private set(v) = Mem.pon("repartoTel", v.joinToString(","))
    /** Lo escogido app por app: gana sobre su grupo. true: por el teléfono. */
    var aMano: Map<String, Boolean> get() = Mem.lista("repartoApps").associate { it.dropLast(2) to it.endsWith("=T") }; private set(v) = Mem.pon("repartoApps", v.map { (k, t) -> "$k=${if (t) "T" else "A"}" }.toSet())
    fun vaTelefono(trabajo: String) = trabajo in telefono
    /** Lo que baja esta app sale por el teléfono. */
    val bajaTelefono get() = encendido && vaTelefono(BAJAR)

    private fun queda() { guarda(); if (encendido) calcular(); DriverService.actual?.refrescarAviso() }
    fun poner(trabajo: String, alTelefono: Boolean) { telefono = if (alTelefono) telefono + trabajo else telefono - trabajo; Motor.anotar("reparto: $trabajo por el ${if (alTelefono) "teléfono" else "adaptador"}"); queda() }
    fun poner(m: Mezcla) { telefono = m.telefono; aMano = emptyMap(); Motor.anotar("reparto: ${m.nombre}"); queda() }
    fun ponerApp(i: ApplicationInfo, alTelefono: Boolean) { aMano = if (alTelefono == vaTelefono(trabajo(i))) aMano - i.packageName else aMano + (i.packageName to alTelefono); queda() }
    /** Lo que hacía uno ahora lo hace el otro. */
    fun invertir() { telefono = TRABAJOS.map { it.id }.toSet() - telefono; aMano = aMano.mapValues { !it.value }; Motor.anotar("reparto: invertido, el teléfono hace ${telefono.joinToString()}"); queda() }

    // ---- se acuerda por red ----
    private fun clave(red: String) = "repartoDe_$red"
    private fun guarda() { val r = Motor.estado.red; if (r.isNotEmpty() && Motor.estado.fase == Fase.EN_LINEA) Mem.pon(clave(r), "${telefono.joinToString(",")}|${Mem.lista("repartoApps").joinToString(";")}") }
    /** Al entrar a una red regresa lo que se puso la última vez con ella. */
    fun alConectar(red: String) { val s = Mem.s(clave(red)) ?: return; val p = s.split('|'); telefono = p[0].split(',').filter { it.isNotEmpty() }.toSet(); Mem.pon("repartoApps", p.getOrElse(1) { "" }.split(';').filter { it.isNotEmpty() }.toSet()); if (encendido) calcular() }

    // ---- de qué es cada app ----
    private val DE = listOf(
        BAJAR to listOf("com.android.vending", "providers.downloads", "samsungapps", "updatecenter", "mega.privacy", "mediafire", "android.apps.docs", "dropbox", "skydrive", "downloader", "download.manager", "idm.internet", "torrent", "epicgames.launcher", "epicgames.portal", "steam", "xbox", "gamehub.appstore", "com.aurora.store", "fdroid", "uptodown", "apkpure", "terabox"),
        MUSICA to listOf("spotify", "youtube.music", "deezer", "soundcloud", "amazon.mp3", "tidal", "apple.android.music", "shazam", "musicplayer", "tunein"),
        VIDEO to listOf("youtube", "netflix", "disney", "primevideo", "avod", "hbomax", "wbd.stream", "paramount", "vix", "crunchyroll", "twitch", "plex", "kodi", "videolan", "mxtech", "pluto", "tubitv", "clarovideo", "blim", "stremio", "jellyfin", "funimation", "googlevideo", "android.videos", "univision", "azteca", "iptv", "kick.mobile"),
        NAVEGAR to listOf("com.android.chrome", "chrome.beta", "sbrowser", "firefox", "brave.browser", "emmx", "opera", "duckduckgo", "vivaldi", "kiwibrowser", "googlequicksearchbox"),
        SOCIAL to listOf("whatsapp", "facebook", "instagram", "messenger", "telegram", "musically", "trill", "tiktok", "twitter", "snapchat", "discord", "reddit", "threads", "barcelona", "pinterest", "signal", "kwai", "android.gm", "outlook", "android.apps.messaging", "samsung.android.messaging", "zoom.videomeetings", "apps.tachyon", "linkedin"))
    fun trabajo(i: ApplicationInfo): String { val k = i.packageName.lowercase(); DE.firstOrNull { (_, v) -> v.any { it in k } }?.let { return it.first }
        return if (Juego.es(i)) JUGAR else when (i.category) { ApplicationInfo.CATEGORY_VIDEO -> VIDEO; ApplicationInfo.CATEGORY_AUDIO -> MUSICA; ApplicationInfo.CATEGORY_SOCIAL -> SOCIAL; else -> RESTO } }
    fun esTelefono(i: ApplicationInfo) = aMano[i.packageName] ?: vaTelefono(trabajo(i))

    /** Las que salen por el teléfono, ya calculadas. */
    @Volatile var fuera: Set<String> = emptySet(); private set
    /** Cuántas apps hay de cada trabajo. */
    @Volatile var cuantas: Map<String, Int> = emptyMap(); private set
    private var turno = 0
    /** Las que descargan sin tener icono en el menú. */
    private val CALLADAS = listOf("com.android.providers.downloads", "com.sec.android.app.samsungapps", "com.samsung.android.app.updatecenter")
    fun calcular() {
        if (!::app.isInitialized) return
        val yo = ++turno
        thread(name = "reparto") {
            val v = runCatching { Apps.instaladas(app) }.getOrDefault(emptyList()); val otras = CALLADAS.mapNotNull { k -> if (v.any { it.packageName == k }) null else runCatching { app.packageManager.getApplicationInfo(k, 0) }.getOrNull() }
            val f = (v + otras).filter(::esTelefono).map { it.packageName }.toSet(); val n = v.groupingBy(::trabajo).eachCount()
            Motor.enPrincipal { if (yo == turno) { fuera = f; cuantas = n; Suma.aplicar(); Motor.avisar() } }
        }
    }

    // ---- que la app decida ----
    class Consejo(val telefono: Set<String>, val texto: String)
    @Volatile var midiendo = false; private set
    /** Fuera del hilo principal. El lado más parejo se queda lo que se nota al instante; el otro, las descargas. */
    fun aconsejar(): Consejo? {
        if (midiendo) return null
        midiendo = true; try {
            val a = Suma.tiempos(false); val t = Suma.tiempos(true); val tel = if (Suma.conDatos) "teléfono" else "Wi-Fi"; val todos = TRABAJOS.map { it.id }.toSet()
            if (a.size < 3 && t.size < 3) return null
            if (t.size < 3) return Consejo(emptySet(), "El $tel no contestó bien, así que todo se queda en el adaptador."); if (a.size < 3) return Consejo(todos, "El adaptador no contestó bien, así que todo se va al $tel.")
            // Lo que cuenta es la respuesta usual y qué tan seguido se tarda de más
            fun nota(v: List<Int>): Float { val s = v.sorted(); return s[s.size / 2] + (s[s.size * 3 / 4] - s[s.size / 4]) * .8f + (8 - s.size).coerceAtLeast(0) * 120 }
            val na = nota(a); val nt = nota(t); fun medio(v: List<Int>): Int { return v.sorted()[v.size / 2] }; val dice = "El adaptador contesta en ${medio(a)} ms y el $tel en ${medio(t)} ms" + (if ((na <= nt) == (medio(a) <= medio(t))) "." else ", pero brinca menos el que tarda más.")
            return if (na <= nt) Consejo(setOf(BAJAR), "$dice El adaptador va más parejo: se queda con videos y juegos, y el $tel con las descargas.") else Consejo(todos - BAJAR, "$dice El $tel va más parejo: se queda con videos y juegos, y el adaptador con las descargas.")
        } finally { midiendo = false }
    }
    fun poner(c: Consejo) { telefono = c.telefono; aMano = emptyMap(); queda() }
}
