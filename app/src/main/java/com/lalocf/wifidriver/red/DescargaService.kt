package com.lalocf.wifidriver.red

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.lalocf.wifidriver.Principal
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.Ajustes
import com.lalocf.wifidriver.motor.Motor
import com.lalocf.wifidriver.ui.Color
import com.lalocf.wifidriver.ui.Sonido
import com.lalocf.wifidriver.ui.tamano
import com.lalocf.wifidriver.ui.velocidad

/** Mantiene vivas las descargas con la app cerrada y muestra cómo van. */
class DescargaService : Service() {
    private val mano = Handler(Looper.getMainLooper()); private var despierto: PowerManager.WakeLock? = null
    private val vuelta = object : Runnable { override fun run() { if (Descargas.activas.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }; getSystemService(NotificationManager::class.java).notify(NUM, aviso()); mano.postDelayed(this, 1000) } }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        Ajustes.iniciar(this); Descargas.iniciar(this); canal(this)
        if (i?.action == PAUSAR) { Descargas.activas.forEach(Descargas::pausar) }
        runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(NUM, aviso(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(NUM, aviso()) }.onFailure { Motor.anotar("descargas: servicio: $it") }
        if (despierto == null) despierto = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wifidriver:descargas").apply { setReferenceCounted(false); acquire(6 * 3_600_000L) }
        mano.removeCallbacks(vuelta); mano.post(vuelta); return START_NOT_STICKY
    }
    /** Android da seis horas al día para esto. Si se acaban, se pausa y se sigue después. */
    override fun onTimeout(startId: Int, tipo: Int) { Descargas.activas.forEach(Descargas::pausar); stopSelf() }
    override fun onDestroy() { mano.removeCallbacksAndMessages(null); despierto?.let { if (it.isHeld) it.release() }; super.onDestroy() }

    private fun aviso(): Notification {
        val v = Descargas.activas; val d = v.firstOrNull(); val total = v.sumOf { it.total.coerceAtLeast(0) }; val van = v.sumOf { it.hecho }; val ps = v.sumOf { it.porSegundo }
        val b = Notification.Builder(this, CANAL).setSmallIcon(R.drawable.ic_bajar).setContentTitle(if (v.size > 1) "Bajando ${v.size} archivos" else d?.nombre?.ifEmpty { "Preparando la descarga" } ?: "Descargas").setContentText(if (ps > 0) "${tamano(van)}${if (total > 0) " de ${tamano(total)}" else ""} · ${velocidad(ps)}" else "Conectando").setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setColor(Color.VERDE).setContentIntent(abrir(this))
        if (total > 0 && v.all { it.total > 0 }) b.setProgress(1000, (van * 1000 / total).toInt(), false) else b.setProgress(0, 0, true)
        return b.addAction(Notification.Action.Builder(null, "Pausar", PendingIntent.getService(this, 5, Intent(this, DescargaService::class.java).setAction(PAUSAR), PendingIntent.FLAG_IMMUTABLE)).build()).build()
    }
    companion object {
        private const val CANAL = "descargas"; private const val NUM = 60; private const val PAUSAR = "pausar"
        private fun abrir(c: Context) = PendingIntent.getActivity(c, 6, Intent(c, Principal::class.java).setAction(Principal.DESCARGAS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        private fun canal(c: Context) = c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CANAL, "Descargas", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        /** Desde segundo plano Android puede negarlo; las descargas siguen mientras el adaptador mantenga viva la app. */
        fun prender(c: Context) { runCatching { c.startForegroundService(Intent(c, DescargaService::class.java)) }.onFailure { Motor.anotar("descargas: sin servicio propio, ${it.javaClass.simpleName}") } }
        fun danada(c: Context, d: Descarga) { canal(c); c.getSystemService(NotificationManager::class.java).notify((d.id % 100_000).toInt() + 1000, Notification.Builder(c, CANAL).setSmallIcon(R.drawable.ic_info).setContentTitle("${d.nombre} llegó dañado").setContentText("${d.dictamen} Toca para bajarlo otra vez.").setAutoCancel(true).setColor(Color.ROJO).setContentIntent(abrir(c)).build()) }
        fun lista(c: Context, d: Descarga) { canal(c); Sonido.tocar(c, Sonido.LISTA); val i = Descargas.abrirCon(d)?.let { PendingIntent.getActivity(c, (d.id % 100_000).toInt() + 1000, it, PendingIntent.FLAG_IMMUTABLE) } ?: abrir(c)
            c.getSystemService(NotificationManager::class.java).notify((d.id % 100_000).toInt() + 1000, Notification.Builder(c, CANAL).setSmallIcon(R.drawable.ic_bajar).setContentTitle(d.nombre).setContentText("Descarga lista, ${tamano(d.total)}").setAutoCancel(true).setColor(Color.VERDE).setContentIntent(i).build()) }
    }
}
