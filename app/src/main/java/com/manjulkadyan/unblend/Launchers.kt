package com.manjulkadyan.unblend

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/** Shortcuts into the app that open the image picker straight away. */
object Launchers {
    const val ACTION_PICK = "com.manjulkadyan.unblend.action.PICK"

    fun pickIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_PICK)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun pickPending(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 1, pickIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Quick Settings tile: Clean an image. */
class PickTileService : TileService() {

    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(Launchers.pickPending(this))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(Launchers.pickIntent(this))
        }
    }
}

/** Home-screen widget: one button that opens the picker. */
class PickWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_pick).apply {
            setOnClickPendingIntent(R.id.widget_root, Launchers.pickPending(context))
        }
        ids.forEach { manager.updateAppWidget(it, views) }
    }
}
