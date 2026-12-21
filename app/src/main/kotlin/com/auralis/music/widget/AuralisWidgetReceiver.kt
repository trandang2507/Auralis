package com.auralis.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.auralis.music.MainActivity
import com.auralis.music.R
import com.auralis.music.playback.AuralisMediaService

class AuralisWidgetReceiver : AppWidgetProvider() {

    companion object {
        const val ACTION_PLAY_PAUSE = "com.auralis.music.WIDGET_PLAY_PAUSE"
        const val ACTION_NEXT = "com.auralis.music.WIDGET_NEXT"
        const val ACTION_PREV = "com.auralis.music.WIDGET_PREV"
        const val ACTION_UPDATE = "com.auralis.music.WIDGET_UPDATE"
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            updateWidget(context, appWidgetManager, id, "Auralis", "Chạm để mở trình phát", false)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_PLAY_PAUSE, ACTION_NEXT, ACTION_PREV -> {
                val serviceIntent = Intent(context, AuralisMediaService::class.java).apply {
                    action = intent.action
                }
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(serviceIntent)
                    } else {
                        context.startService(serviceIntent)
                    }
                }
            }
            ACTION_UPDATE -> {
                val title = intent.getStringExtra("title") ?: "Auralis"
                val artist = intent.getStringExtra("artist") ?: "Chạm để phát nhạc"
                val isPlaying = intent.getBooleanExtra("isPlaying", false)
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, AuralisWidgetReceiver::class.java))
                for (id in ids) {
                    updateWidget(context, manager, id, title, artist, isPlaying)
                }
            }
        }
    }

    private fun updateWidget(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        title: String,
        artist: String,
        isPlaying: Boolean
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_auralis)
        views.setTextViewText(R.id.widget_title, title)
        views.setTextViewText(R.id.widget_artist, artist)
        views.setImageViewResource(
            R.id.widget_play_pause,
            if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )

        val openAppIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        views.setOnClickPendingIntent(R.id.widget_root, openAppIntent)
        views.setOnClickPendingIntent(R.id.widget_play_pause, serviceActionIntent(context, ACTION_PLAY_PAUSE, 1))
        views.setOnClickPendingIntent(R.id.widget_next, serviceActionIntent(context, ACTION_NEXT, 2))
        views.setOnClickPendingIntent(R.id.widget_prev, serviceActionIntent(context, ACTION_PREV, 3))

        manager.updateAppWidget(appWidgetId, views)
    }

    private fun serviceActionIntent(context: Context, action: String, reqCode: Int): PendingIntent {
        val intent = Intent(context, AuralisWidgetReceiver::class.java).apply { this.action = action }
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
