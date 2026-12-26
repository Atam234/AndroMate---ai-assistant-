package com.tuc6.app.head

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.tuc6.app.R
import com.tuc6.app.tuc

/** The bubble's switch in Quick Settings: on and off from any app. */
class HeadTile : TileService() {
    override fun onStartListening() = paint()

    private fun paint() {
        val head = tuc.head
        qsTile?.apply {
            state = if (head.on && !head.lacks) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = LABEL
            subtitle = if (head.lacks) "Not allowed yet" else if (head.on) "On" else "Off"
            updateTile()
        }
    }

    // Below Android 14 only the Intent form exists; 14+ takes the PendingIntent form above it.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val head = tuc.head
        head.turn(!head.on || head.lacks)
        paint()
        if (!head.on || !head.lacks) return
        val i = head.permission()
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }

    companion object {
        const val LABEL = "TUC bubble"

        /** Asks Android to put the switch into Quick Settings (Android 13 and later). */
        fun offer(ctx: Context): Boolean {
            if (Build.VERSION.SDK_INT < 33) return false
            val bar = ctx.getSystemService(StatusBarManager::class.java) ?: return false
            return runCatching { bar.requestAddTileService(ComponentName(ctx, HeadTile::class.java), LABEL, Icon.createWithResource(ctx, R.drawable.ic_bubble), ctx.mainExecutor) {} }.isSuccess
        }
    }
}
