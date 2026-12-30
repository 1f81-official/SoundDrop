package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.lastwave.app.widget.WidgetActions
import kotlinx.coroutines.delay

/**
 * SoundDrop Media widget, Dynamic mode (4x2). Lives in its own package so LastWave updates never
 * touch it. [SdMediaWidgetNormalProvider] is the Normal-mode twin and the three Nothing Media
 * providers also extend this class; all share this code, and [SdMediaWidgetController] picks the
 * look from whichever provider a widget was placed from.
 *
 * The buttons control SoundDrop's own player only ([SdOwnPlayer]).
 */
open class SdMediaWidgetProvider : AppWidgetProvider() {

    internal companion object {
        const val ACTION_SD_LIKE = "com.lastwave.app.widget.sd.action.LIKE"
        private const val LIKE_SETTLE_MS = 600L
    }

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
        // The other SoundDrop widgets may still be placed; the controller stops itself if none is.
        SdMediaWidgetController.requestRender(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == ACTION_SD_LIKE ||
            action == WidgetActions.ACTION_TOGGLE ||
            action == WidgetActions.ACTION_NEXT ||
            action == WidgetActions.ACTION_PREV
        ) {
            val pending = goAsync()
            SdMediaWidgetController.launch {
                try {
                    when (action) {
                        ACTION_SD_LIKE -> {
                            SdOwnPlayer.like(context)
                            // Liking changes no saved playback data, so redraw once the player has applied it.
                            delay(LIKE_SETTLE_MS)
                            runCatching { SdMediaWidgetController.render(context, null, mediaOnly = true) }
                        }
                        WidgetActions.ACTION_TOGGLE -> SdOwnPlayer.toggle(context)
                        WidgetActions.ACTION_NEXT -> SdOwnPlayer.skip(context, next = true)
                        WidgetActions.ACTION_PREV -> SdOwnPlayer.skip(context, next = false)
                        else -> Unit
                    }
                } finally {
                    runCatching { pending.finish() }
                }
            }
            return
        }
        super.onReceive(context, intent)
    }

    /** System callbacks (placed, resized, restored) always redraw, even if the content is unchanged. */
    private fun renderAsync(context: Context, ids: IntArray) {
        SdMediaWidgetController.ensureStarted(context)
        val pending = goAsync()
        SdMediaWidgetController.launch {
            try {
                runCatching { SdMediaWidgetController.render(context, ids, force = true) }
            } finally {
                runCatching { pending.finish() }
            }
        }
    }
}
