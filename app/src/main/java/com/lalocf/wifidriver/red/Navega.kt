package com.lalocf.wifidriver.red

import com.lalocf.wifidriver.motor.Mem
import org.json.JSONArray
import java.net.URLEncoder

class Sitio(val url: String, val nombre: String) { val casa get() = Navega.casa(url) }

/** Lo que recuerda el navegador de la app: favoritos, por dónde has andado y cómo le gusta a la persona. */
object Navega {
    val BUSCADORES = listOf("Google" to "https://www.google.com/search?q=", "DuckDuckGo" to "https://duckduckgo.com/?q=", "Bing" to "https://www.bing.com/search?q=")
    var buscador get() = Mem.n("navBusca", 0).coerceIn(BUSCADORES.indices); set(v) = Mem.pon("navBusca", v)
    /** Enseña qué es el archivo antes de bajarlo. */
    var pregunta get() = Mem.b("navPregunta", true); set(v) = Mem.pon("navPregunta", v)
    /** No guarda por dónde se anduvo, y al salir borra las cookies. */
    var sinRastro get() = Mem.b("navSinRastro", false); set(v) { Mem.pon("navSinRastro", v); if (v) olvidar() }
    var oscuro get() = Mem.b("navOscuro", false); set(v) = Mem.pon("navOscuro", v)
    /** La última página, para seguir donde se quedó. */
    var ultima: String? get() = Mem.s("navUltima"); set(v) { if (!sinRastro || v == null) Mem.pon("navUltima", v) }

    fun casa(u: String) = runCatching { java.net.URI(u).host }.getOrNull()?.removePrefix("www.") ?: u.substringAfter("://").substringBefore('/').removePrefix("www.")
    private fun lee(k: String): List<Sitio>? = Mem.s(k)?.let { t -> runCatching { JSONArray(t).let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { Sitio(it.getString(0), it.getString(1)) } } } }.getOrNull() }
    private fun guarda(k: String, v: List<Sitio>) = Mem.pon(k, JSONArray().apply { v.forEach { put(JSONArray().put(it.url).put(it.nombre)) } }.toString())

    private val DE_FABRICA = listOf(Sitio("https://www.google.com/", "Google"), Sitio("https://lalocf-ports.xubi.org/", "Mi página"), Sitio("https://gamebanana.com/", "GameBanana"), Sitio("https://github.com/", "GitHub"), Sitio("https://www.mediafire.com/", "MediaFire"), Sitio("https://itch.io/", "itch.io"), Sitio("https://archive.org/", "Archive"))
    var favoritos: List<Sitio> get() = lee("navFavoritos") ?: DE_FABRICA; set(v) = guarda("navFavoritos", v.take(40))
    fun esFavorito(u: String) = favoritos.any { it.url == u }
    fun favorito(u: String, nombre: String) { favoritos = if (esFavorito(u)) favoritos.filterNot { it.url == u } else favoritos + Sitio(u, nombre.trim().take(40).ifEmpty { casa(u) }) }

    val historial: List<Sitio> get() = lee("navHistorial") ?: emptyList()
    fun visito(u: String, nombre: String) { if (sinRastro || !u.startsWith("http")) return; ultima = u; guarda("navHistorial", (listOf(Sitio(u, nombre.trim().take(80).ifEmpty { casa(u) })) + historial.filterNot { it.url == u }).take(150)) }
    fun quitar(u: String) = guarda("navHistorial", historial.filterNot { it.url == u })
    fun olvidar() { Mem.pon("navHistorial", null as String?); Mem.pon("navUltima", null as String?) }

    /** Lo que se escribió, como dirección o como búsqueda. */
    fun aDonde(t: String): String {
        val s = t.trim(); if (Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(s)) return s
        return if (Regex("^[\\w-]+(\\.[\\w-]+)*\\.[a-zA-Z]{2,}(:\\d+)?([/?#]\\S*)?$").matches(s)) "https://$s" else if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/\\S*)?$").matches(s)) "http://$s" else buscar(s)
    }
    fun buscar(s: String) = BUSCADORES[buscador].second + URLEncoder.encode(s, "UTF-8")
    /** Lo que se parece a lo que se va escribiendo. */
    fun parecidos(t: String): List<Sitio> { val s = t.trim().lowercase(); return if (s.length < 2) emptyList() else (favoritos + historial).filter { s in it.nombre.lowercase() || s in it.url.lowercase().substringAfter("://") }.distinctBy { it.url }.take(4) }
}
