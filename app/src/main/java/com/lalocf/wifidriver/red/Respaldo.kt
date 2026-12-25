package com.lalocf.wifidriver.red

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.lalocf.wifidriver.motor.Guardado
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Copia de las contraseñas para llevarla a otro dispositivo, cerrada con una clave que pone la persona. */
object Respaldo {
    const val NOMBRE = "contrasenas.wifidriver"
    private val MARCA = "WFD1".toByteArray()
    private fun llave(clave: String, sal: ByteArray) = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(clave.toCharArray(), sal, 210_000, 256)).encoded, "AES")

    fun cerrar(g: Guardado, clave: String): ByteArray {
        val r = JSONArray(); g.todas().forEach { (red, pass) -> r.put(JSONObject().put("r", red).put("p", pass)) }
        val o = JSONObject().put("redes", r).put("ultima", g.ultima ?: "").toString().toByteArray()
        val sal = ByteArray(16).also { SecureRandom().nextBytes(it) }; val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, llave(clave, sal)); updateAAD(MARCA) }
        val b = MARCA + sal + c.iv + c.doFinal(o)
        check(leer(b, clave)?.contentEquals(o) == true) { "la copia no se puede volver a abrir" }
        return b
    }
    private fun leer(b: ByteArray, clave: String): ByteArray? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, llave(clave, b.copyOfRange(4, 20)), GCMParameterSpec(128, b, 20, 12)); c.updateAAD(MARCA); c.doFinal(b, 32, b.size - 32)
    }.onFailure { com.lalocf.wifidriver.motor.Motor.anotar("copia: ${it.javaClass.simpleName} ${it.message}") }.getOrNull()
    fun esCopia(b: ByteArray) = b.size > 48 && b.copyOf(4).contentEquals(MARCA)

    /** Cuántas redes trajo, o null si la clave no es. */
    fun abrir(g: Guardado, b: ByteArray, clave: String): Int? {
        val t = leer(b, clave)?.let { String(it) } ?: return null
        val o = JSONObject(t); val r = o.getJSONArray("redes")
        for (k in 0 until r.length()) r.getJSONObject(k).let { g.poner(it.getString("r"), it.getString("p")) }
        if (g.ultima == null) o.optString("ultima").takeIf { it.isNotEmpty() }?.let { g.ultima = it }
        return r.length()
    }
    fun archivo(c: Context) = File(c.cacheDir, NOMBRE)
    val uri: Uri = Uri.parse("content://com.lalocf.wifidriver.copia/$NOMBRE")
    fun semana(c: Context) = File(c.cacheDir, "mi-semana.png")
    val uriSemana: Uri = Uri.parse("content://com.lalocf.wifidriver.copia/mi-semana.png")
    fun reporte(c: Context) = File(c.cacheDir, "reporte-de-internet.pdf")
    val uriReporte: Uri = Uri.parse("content://com.lalocf.wifidriver.copia/reporte-de-internet.pdf")
}

/** Deja que la hoja de compartir de Android lea la copia, la tarjeta de la semana o el reporte, y nada más. */
class CopiaProvider : ContentProvider() {
    override fun onCreate() = true
    private fun cual(u: Uri): File? = when (u) { Respaldo.uri -> Respaldo.archivo(context!!); Respaldo.uriSemana -> Respaldo.semana(context!!); Respaldo.uriReporte -> Respaldo.reporte(context!!); else -> null }
    override fun getType(u: Uri) = if (u == Respaldo.uriSemana) "image/png" else if (u == Respaldo.uriReporte) "application/pdf" else "application/octet-stream"
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { cual(u)?.let { addRow(arrayOf<Any>(it.name, it.length())) } }
    override fun openFile(u: Uri, modo: String): ParcelFileDescriptor { val f = cual(u); if (f == null || modo != "r") throw java.io.FileNotFoundException(); return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) }
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
}
