package com.lalocf.wifidriver.red

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import com.lalocf.wifidriver.motor.*
import kotlin.concurrent.thread
import kotlin.math.atan2
import kotlin.math.sqrt

/** Solo en la compilación de prueba: una persona inventada que da vueltas o recorre una casa con el módem en un lugar conocido. */
object Falso {
    var modo = 0; @Volatile var x = 0f; @Volatile var y = 0f; @Volatile var g = 0f; const val MX = 5.8f; const val MY = 1.6f; private const val LARGO = .64f
    @Volatile var arriba = 0f; @Volatile var anda = false
    fun mover(sigue: () -> Boolean, gira: (Float) -> Unit, paso: () -> Unit) = thread(name = "falso") {
        x = 0f; y = 0f; g = 0f; arriba = 0f; if (modo == 3) { anda = false; while (sigue() && !anda) Thread.sleep(100) }; if (modo == 4) { x = MX; y = MY; var k = 0; while (sigue()) { if (k++ < 46) { y += LARGO; paso() }; Thread.sleep(260) }; return@thread }; if (modo == 1) { while (sigue() && g < 20f) { g += .05f; gira(g); Thread.sleep(50) }; return@thread }
        // Ocho metros al frente, dos a la derecha, de regreso... como quien recorre cuartos
        var k = 0; while (sigue()) { val lado = k % 2 == 1; g = if (lado) (Math.PI / 2).toFloat() else if (k / 2 % 2 == 0) 0f else Math.PI.toFloat(); repeat(if (lado) 3 else 13) { if (!sigue()) return@thread; gira(g); x += kotlin.math.sin(g) * LARGO; y += kotlin.math.cos(g) * LARGO; paso(); Thread.sleep(280) }; if (k == 3 && modo == 3) { while (sigue() && arriba < 2.9f) { arriba += .1f; Thread.sleep(60) }; Thread.sleep(5000) }; if (++k > 8) while (sigue()) { gira(g); Thread.sleep(300) } }
    }
    fun senal(): Int = if (modo == 1) (-58 + 5 * kotlin.math.cos(g - 1.2f) + Math.random() * 2 - 1).toInt() else (-38 - 28 * kotlin.math.log10(sqrt((x - MX) * (x - MX) + (y - MY) * (y - MY) + 1f)) - arriba * 3 + Math.random() * 3 - 1.5).toInt()
}

/** Hacia dónde mira el teléfono, qué tan acostado está y cuándo se da un paso. */
class Rumbo(private val c: Context, private val alMover: () -> Unit, private val alPaso: () -> Unit = {}, private val alPresion: ((Float) -> Unit)? = null) : SensorEventListener {
    private val sm = c.getSystemService(SensorManager::class.java); private val pasos = Pasos(); private val r = FloatArray(9); private val q = FloatArray(9)
    /** Primero el que usa giroscopio sin brújula: adentro de la casa el metal desvía a la brújula. */
    private val giro = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR); private val acel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER); private val aire = sm.getDefaultSensor(Sensor.TYPE_PRESSURE); private val iman = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    val falso = com.lalocf.wifidriver.BuildConfig.DEBUG && Falso.modo > 0; @Volatile private var vivo = false
    val hay get() = giro != null || falso
    val conBarometro get() = aire != null || Falso.modo == 3
    /** Microteslas alrededor. La Tierra da de 25 a 65: mucho más es que hay metal o un motor junto. */
    @Volatile var campo = 0f; private set
    val conIman get() = iman != null
    val conGiroscopio get() = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
    /** Radianes, hacia la derecha. [acostado]: 1 plano sobre la mano, 0 parado de frente. */
    @Volatile var rumbo = 0f; private set
    @Volatile var acostado = .5f; private set
    fun empezar() { if (falso) { if (!vivo) { vivo = true; val m = android.os.Handler(android.os.Looper.getMainLooper()); Falso.mover({ vivo }, { g -> m.post { if (vivo) { rumbo = Ubica.giro(g); alMover() } } }, { m.post { if (vivo) alPaso() } }); if (Falso.modo == 3 && alPresion != null) thread(name = "presion") { while (vivo) { m.post { if (vivo) alPresion.invoke(1013f - Falso.arriba / 8.43f) }; Thread.sleep(100) } } }; return }; giro?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }; acel?.let { sm.registerListener(this, it, 20_000) }; if (alPresion != null) aire?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }; iman?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) } }
    fun parar() { vivo = false; sm.unregisterListener(this) }
    @Suppress("DEPRECATION") private fun vuelta() = (if (Build.VERSION.SDK_INT >= 30) runCatching { c.display }.getOrNull() else c.getSystemService(WindowManager::class.java).defaultDisplay)?.rotation ?: Surface.ROTATION_0
    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) { if (pasos.mide(sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]), e.timestamp / 1_000_000)) alPaso(); return }
        if (e.sensor.type == Sensor.TYPE_PRESSURE) { alPresion?.invoke(e.values[0]); return }
        if (e.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) { val v = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]); campo += (v - campo) * .15f; return }
        SensorManager.getRotationMatrixFromVector(r, e.values)
        val (x, y) = when (vuelta()) { Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X; Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y; Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X; else -> SensorManager.AXIS_X to SensorManager.AXIS_Y }
        SensorManager.remapCoordinateSystem(r, x, y, q)
        // Acostado apunta la orilla de arriba; parado, la espalda. Sumar las dos sirve en cualquier inclinación
        rumbo = atan2(q[1] - q[2], q[4] - q[5]); acostado = q[8].coerceIn(0f, 1f); alMover()
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}

/** La señal del momento, con el adaptador o con el Wi-Fi del teléfono. */
class Aire(private val c: Context) {
    @Volatile private var viva = false
    val conAdaptador get() = Motor.estado.fase == Fase.EN_LINEA
    /** dBm, o 0 si no hay. */
    fun senal(): Int = if (com.lalocf.wifidriver.BuildConfig.DEBUG && Falso.modo > 0) Falso.senal() else if (conAdaptador) { Motor.medir(); Motor.estado.senal } else runCatching { Enlaces.leer(c).senal }.getOrDefault(0)
    fun red(): String? = if (conAdaptador) Motor.estado.red else Donde.clave.takeIf { it.startsWith("wifi:") || it.startsWith("puerta:") }?.let { Donde.nombre(it) }
    /** El chip solo mide cuando llega algo: se le habla seguido al router para tener lecturas frescas. */
    fun empezar() { if (viva) return; viva = true; thread(name = "aire") { while (viva) { val p = if (conAdaptador) Motor.estado.ip?.let { Ip.texto(it.puerta) } else runCatching { Enlaces.leer(c).puerta }.getOrNull(); if (p == null) Thread.sleep(1000) else runCatching { Medir.ping(p, 10, 90) { viva } }.onFailure { Thread.sleep(500) } } } }
    fun parar() { viva = false }
}
