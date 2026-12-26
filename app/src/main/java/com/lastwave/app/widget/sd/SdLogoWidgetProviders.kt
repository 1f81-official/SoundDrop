package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.lastwave.app.R
import com.lastwave.app.widget.WidgetActions

/** Decorative SoundDrop logo widgets: a tap opens the app, nothing else. */
abstract class SdLogoWidgetBase(private val layout: Int) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, layout)
        views.setOnClickPendingIntent(R.id.sd_logo_root, WidgetActions.openAppPending(context))
        ids.forEach { manager.updateAppWidget(it, views) }
    }
}

class SdLogoWidgetProvider : SdLogoWidgetBase(R.layout.sd_widget_logo)

class SdLogoLiveWidgetProvider : SdLogoWidgetBase(R.layout.sd_widget_logo_live)
