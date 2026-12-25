package com.lalocf.wifidriver.motor

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Contraseñas recordadas, cifradas con una llave que no sale del teléfono. */
class Guardado(c: Context) {
    private val p = c.getSharedPreferences("redes", Context.MODE_PRIVATE)

    var ultima: String?
        get() = p.getString("ultima", null)
        set(v) = p.edit().putString("ultima", v).apply()
    var autoconectar: Boolean
        get() = p.getBoolean("auto", true)
        set(v) = p.edit().putBoolean("auto", v).apply()

    /** El adaptador que quedó con el firmware andando. Si la app se cierra de golpe, sirve para saber que hay que reiniciarlo. */
    var sucio: String?
        get() = p.getString("sucio", null)
        set(v) = p.edit().putString("sucio", v).apply()
    var consejoVisto: Boolean
        get() = p.getBoolean("consejo", false)
        set(v) = p.edit().putBoolean("consejo", v).apply()

    private fun llave(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    fun poner(clave: String, contrasena: String) {
        runCatching {
            val c = Cipher.getInstance(MODO).apply { init(Cipher.ENCRYPT_MODE, llave()) }
            val todo = c.iv + c.doFinal(contrasena.toByteArray())
            p.edit().putString("r_$clave", Base64.encodeToString(todo, Base64.NO_WRAP)).apply()
        }.onFailure { Motor.anotar("no se pudo guardar la contraseña: ${it.javaClass.simpleName}") }
    }

    fun sacar(clave: String): String? = p.getString("r_$clave", null)?.let { s ->
        runCatching {
            val b = Base64.decode(s, Base64.NO_WRAP)
            val c = Cipher.getInstance(MODO).apply { init(Cipher.DECRYPT_MODE, llave(), GCMParameterSpec(128, b, 0, 12)) }
            String(c.doFinal(b, 12, b.size - 12))
        }.getOrNull()
    }

    /** Red (en hexadecimal) y contraseña de todo lo guardado. */
    fun nombres(): List<String> = p.all.keys.filter { it.startsWith("r_") }.mapNotNull { k -> runCatching { String(k.substring(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray(), Charsets.UTF_8) }.getOrNull() }.sorted()
    fun todas(): List<Pair<String, String>> = p.all.keys.filter { it.startsWith("r_") }.map { it.substring(2) }.sorted().mapNotNull { k -> sacar(k)?.let { k to it } }

    fun olvidar(clave: String) {
        p.edit().remove("r_$clave").apply()
        if (ultima == clave) ultima = null
    }

    private companion object {
        const val ALIAS = "redes"
        const val MODO = "AES/GCM/NoPadding"
    }
}
