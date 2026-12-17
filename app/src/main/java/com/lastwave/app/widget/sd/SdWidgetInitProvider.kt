package com.lastwave.app.widget.sd

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri

/**
 * Runs once when the app process starts (before Application.onCreate), the same trick
 * androidx.startup uses. If a SoundDrop Media widget is placed it attaches the snapshot
 * listener, so the widget follows playback without any change to LastWave's own code.
 * It stores no data and is not exported.
 */
class SdWidgetInitProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        val appContext = context ?: return true
        runCatching {
            if (SdMediaWidgetController.hasWidgets(appContext)) {
                SdMediaWidgetController.ensureStarted(appContext)
                // One redraw per process start, so widgets left stale by a theme change catch up.
                SdMediaWidgetController.requestRender(appContext)
            }
        }
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
