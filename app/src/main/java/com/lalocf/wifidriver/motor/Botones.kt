package com.lalocf.wifidriver.motor

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.lalocf.wifidriver.Principal
import com.lalocf.wifidriver.R

/** Botón de los ajustes rápidos: enciende y apaga el adaptador, y dice cómo va. */
class BotonAdaptador : TileService() {
    private val cambia: () -> Unit = { pintar() }
    override fun onStartListening() { Ajustes.iniciar(this); Motor.escuchar(cambia); pintar() }
    override fun onStopListening() { Motor.dejar(cambia) }
    private fun pintar() {
        val t = qsTile ?: return; val e = Motor.estado; val on = e.fase == Fase.EN_LINEA
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; t.label = "Adaptador"; t.icon = Icon.createWithResource(this, R.drawable.ic_antena)
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = when (e.fase) { Fase.EN_LINEA -> e.red; Fase.SIN_ADAPTADOR -> "Sin conectar"; Fase.APAGADO -> "Apagado"; Fase.LISTO -> "Elige una red"; else -> "Conectando" }
        t.updateTile()
    }
    override fun onClick() {
        if (Motor.encendido) { DriverService.apagar(this); return }
        val i = Intent(this, Principal::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).setAction(Principal.ENCENDER)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_IMMUTABLE)) else @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(i)
    }
}
/** Cada toque pasa al siguiente perfil. */
class BotonPerfil : TileService() {
    override fun onStartListening() { Ajustes.iniciar(this); pintar() }
    private fun pintar() { val t = qsTile ?: return; val p = Perfil.actual; t.state = if (p == Perfil.NORMAL) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE; t.icon = Icon.createWithResource(this, R.drawable.ic_ajustes); if (Build.VERSION.SDK_INT >= 29) { t.label = "Perfil"; t.subtitle = Perfil.nombres[p] } else t.label = Perfil.nombres[p]; t.updateTile() }
    override fun onClick() { Perfil.actual = (Perfil.actual + 1) % Perfil.nombres.size; pintar() }
}
/** Cada toque pasa de solo el adaptador, a los dos, a solo el Wi-Fi del teléfono. */
class BotonSuma : TileService() {
    override fun onStartListening() { Ajustes.iniciar(this); pintar() }
    private fun pintar() { val t = qsTile ?: return; val c = Suma.camino; t.state = if (c == Suma.LOS_DOS) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; t.icon = Icon.createWithResource(this, R.drawable.ic_suma); if (Build.VERSION.SDK_INT >= 29) { t.label = "Sumar internet"; t.subtitle = listOf("Solo adaptador", "Los dos", "Solo Wi-Fi")[c] } else t.label = listOf("Solo adaptador", "Los dos", "Solo Wi-Fi")[c]; t.updateTile() }
    override fun onClick() { Suma.camino = (Suma.camino + 1) % 3; pintar() }
}
