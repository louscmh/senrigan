package io.github.louscmh.senrigan.service

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.louscmh.senrigan.R

/**
 * The optional Quick Settings tile (Settings › Trigger): a button that captures, like a bubble
 * tap. The accessibility service does the work (closing the shade first, so it isn't in the
 * screenshot). With the service off, the tile is shown as unavailable and opens Accessibility
 * settings. The system binds this only while the shade is open: no idle cost.
 */
class CaptureTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val on = SenriganService.instance != null
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = if (on) "Look up text" else "Service off"
        tile.icon = Icon.createWithResource(this, R.drawable.ic_notification)
        // A button, not a switch: inactive (not "on") when available, unavailable without the service.
        tile.state = if (on) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val service = SenriganService.instance
        if (service != null) {
            service.captureFromTile()
            return
        }
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
