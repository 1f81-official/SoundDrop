package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.lastwave.app.widget.WidgetActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * SoundDrop Media widget, Dynamic mode (4x2). Lives in its own package so LastWave updates never
 * touch it. [SdMediaWidgetNormalProvider] is the Normal-mode twin; both share this code and the
 * controller picks the colour mode from whichever provider a widget was placed from.
 * Rendering is in [SdMediaWidgetViews]; refresh scheduling is in [SdMediaWidgetController].
 * Buttons reuse LastWave's own [WidgetActions] intents, handled in [onReceive] exactly like
 * the classic Now Playing widget.
 */
open class SdMediaWidgetProvider : AppWidgetProvider() {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        renderAsync(context, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        renderAsync(context, intArrayOf(appWidgetId))
    }

    override fun onRestored(context: Context, oldWidgetIds: IntArray?, newWidgetIds: IntArray?) {
        super.onRestored(context, oldWidgetIds, newWidgetIds)
        if (newWidgetIds != null && newWidgetIds.isNotEmpty()) renderAsync(context, newWidgetIds)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        SdMediaWidgetController.ensureStarted(context)
        SdMediaWidgetController.requestRender(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        // The other SoundDrop widget may still be placed; the controller stops itself if none is.
        SdMediaWidgetController.requestRender(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            WidgetActions.ACTION_TOGGLE,
            WidgetActions.ACTION_NEXT,
            WidgetActions.ACTION_PREV,
            -> {
                val action = intent.action ?: return
                val pending = goAsync()
                ioScope.launch {
                    try {
                        when (action) {
                            WidgetActions.ACTION_TOGGLE -> WidgetActions.performToggle(context)
                            WidgetActions.ACTION_NEXT -> WidgetActions.performSkip(context, next = true)
                            WidgetActions.ACTION_PREV -> WidgetActions.performSkip(context, next = false)
                        }
                    } finally {
                        runCatching { pending.finish() }
                    }
                }
                return
            }
            else -> super.onReceive(context, intent)
        }
    }

    private fun renderAsync(context: Context, ids: IntArray) {
        SdMediaWidgetController.ensureStarted(context)
        val pending = goAsync()
        ioScope.launch {
            try {
                runCatching { SdMediaWidgetController.render(context, ids) }
            } finally {
                runCatching { pending.finish() }
            }
        }
    }
}
