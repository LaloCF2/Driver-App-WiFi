package com.lalocf.wifidriver.red

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.lalocf.wifidriver.motor.Mem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Páginas guardadas completas, con sus imágenes, para leerlas sin internet. Se quedan dentro de la app. */
object Guardadas {
    class Hoja(val id: Long, val url: String, val nombre: String, val pesa: Long)
    private fun carpeta(c: Context) = File(c.filesDir, "leer").apply { mkdirs() }
    fun archivo(c: Context, id: Long) = File(carpeta(c), "$id.mht")
    private fun dibujo(c: Context, id: Long) = File(carpeta(c), "$id.jpg")
    val lista: List<Hoja> get() = runCatching { JSONArray(Mem.s("navLeer") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Hoja(o.getLong("i"), o.getString("u"), o.getString("n"), o.getLong("p")) } } } }.getOrDefault(emptyList())
    private fun guarda(v: List<Hoja>) = Mem.pon("navLeer", JSONArray().apply { v.forEach { put(JSONObject().put("i", it.id).put("u", it.url).put("n", it.nombre).put("p", it.pesa)) } }.toString())
    /** Con el archivo ya escrito. Si esa página ya estaba, se queda la nueva. */
    fun agregar(c: Context, id: Long, url: String, nombre: String, foto: Bitmap?) { lista.firstOrNull { it.url == url }?.let { quitar(c, it.id) }; foto?.let { b -> runCatching { dibujo(c, id).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) } } }; guarda(listOf(Hoja(id, url, nombre.trim().take(80).ifEmpty { Navega.casa(url) }, archivo(c, id).length())) + lista) }
    fun quitar(c: Context, id: Long) { archivo(c, id).delete(); dibujo(c, id).delete(); guarda(lista.filterNot { it.id == id }) }
    fun foto(c: Context, id: Long): Bitmap? = runCatching { BitmapFactory.decodeFile(dibujo(c, id).path) }.getOrNull()
}
