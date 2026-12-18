package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.session.JoyrideSessionManager

class JoyrideWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, JoyrideWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            for (id in ids) {
                updateWidget(context, manager, id)
            }
        }

        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val isActive = JoyrideSessionManager.isSessionActive.value
            val remaining = JoyrideSessionManager.formatCountdown(
                JoyrideSessionManager.remainingSeconds.value
            )

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (!isActive) {
                    putExtra(MainActivity.EXTRA_REQUEST_START, true)
                } else {
                    putExtra(MainActivity.EXTRA_OPEN_COPILOT, true)
                }
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val views = RemoteViews(context.packageName, R.layout.widget_joyride).apply {
                setOnClickPendingIntent(R.id.widget_root, pendingIntent)
                if (isActive) {
                    // Jetpack emblem launches into flight while active
                    setViewVisibility(R.id.widget_joy_avatar, View.INVISIBLE)
                    setTextViewText(R.id.widget_title, "Jetpack Live • $remaining")
                    setTextViewText(
                        R.id.widget_subtitle,
                        context.getString(R.string.widget_active_subtitle)
                    )
                } else {
                    setViewVisibility(R.id.widget_joy_avatar, View.VISIBLE)
                    setTextViewText(
                        R.id.widget_title,
                        context.getString(R.string.widget_idle_title)
                    )
                    setTextViewText(
                        R.id.widget_subtitle,
                        context.getString(R.string.widget_idle_subtitle)
                    )
                }
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
