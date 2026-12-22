package dev.livemediatranslator.app.setup

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.livemediatranslator.app.ui.MainActivity

/**
 * Quick Settings tile: turns the caption reader off and on, e.g. around a
 * banking app that will not open while an accessibility service
 * runs. Turning it on needs the adb grant ([SystemChecks.canSwitchReaderOn]);
 * without it the tile opens the app, which leads to Accessibility settings.
 */
class ReaderTileService : TileService() {

    override fun onStartListening() = update()

    override fun onClick() {
        if (SystemChecks.serviceEnabled(this)) {
            SystemChecks.turnReaderOff(this)
        } else if (!SystemChecks.turnReaderOn(this)) {
            openApp()
            return
        }
        update()
    }

    private fun update() {
        val tile = qsTile ?: return
        val on = SystemChecks.serviceEnabled(this)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = if (on) "On" else "Off"
        tile.updateTile()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
