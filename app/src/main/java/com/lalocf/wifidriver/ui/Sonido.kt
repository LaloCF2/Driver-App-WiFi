package com.lalocf.wifidriver.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.lalocf.wifidriver.motor.Mem
import com.lalocf.wifidriver.motor.Perfil
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Sonidos cortos hechos con cuentas, sin archivos: notas suaves, como de marimba. */
object Sonido {
    const val CONECTAR = 0; const val DESCONECTAR = 1; const val LISTA = 2
    private const val HZ = 44100
    /** Nota, cuándo entra (s) y qué tan fuerte. */
    private val notas = listOf(
        listOf(Triple(523.25f, 0f, .8f), Triple(783.99f, .11f, 1f)),
        listOf(Triple(659.26f, 0f, .8f), Triple(440f, .13f, .9f)),
        listOf(Triple(587.33f, 0f, .7f), Triple(739.99f, .09f, .8f), Triple(880f, .18f, 1f)))
    var puesto get() = Mem.b("sonidos", true); set(v) = Mem.pon("sonidos", v)

    fun onda(cual: Int): ShortArray {
        val v = FloatArray((HZ * .95f).toInt())
        for ((f, t0, a) in notas[cual]) { val n0 = (t0 * HZ).toInt(); for (n in n0 until v.size) { val t = (n - n0) / HZ.toFloat(); val g = 2 * PI.toFloat() * f * t
            // Entra en 8 ms para que no truene; los armónicos se apagan antes que la nota
            v[n] += a * min(t / .008f, 1f) * (sin(g) * exp(-t * 6f) + .28f * sin(g * 2) * exp(-t * 11f) + .10f * sin(g * 3.98f) * exp(-t * 26f)) } }
        val cola = HZ / 20; return ShortArray(v.size) { (v[it] * .16f * min((v.size - it) / cola.toFloat(), 1f) * 32767).toInt().coerceIn(-32768, 32767).toShort() }
    }
    /** No suena si el teléfono está en silencio, en vibrar o en el perfil Noche. */
    fun tocar(c: Context, cual: Int, forzar: Boolean = false) {
        val m = c.getSystemService(AudioManager::class.java); if (!forzar && (!puesto || Perfil.callado || m.ringerMode != AudioManager.RINGER_MODE_NORMAL)) return
        thread(name = "sonido") { runCatching {
            val d = onda(cual); val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(HZ).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(d.size * 2).build()
            t.write(d, 0, d.size); t.play(); Thread.sleep(d.size * 1000L / HZ + 120); t.release()
        } }
    }
}
