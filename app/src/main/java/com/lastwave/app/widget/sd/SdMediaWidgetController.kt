package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.PowerManager
import com.lastwave.app.widget.WidgetSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the SoundDrop Media widgets fresh WITHOUT touching LastWave's own updaters.
 *
 * LastWave already persists every playback change into the widget snapshot (SharedPreferences).
 * This controller listens to that store, so any change (track, play/pause, progress) re-renders
 * our widgets. While something is playing it also re-renders every few seconds to advance the
 * progress bar; the time label is a Chronometer and runs on its own.
 */
internal object SdMediaWidgetController {
    private const val DEBOUNCE_MS = 150L
    private const val TICK_MS = 4_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val renderMutex = Mutex()
    private val scheduled = AtomicBoolean(false)
    private val lock = Any()

    private var started = false
    // Strong reference: SharedPreferences only keeps listeners weakly.
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var tickerJob: Job? = null

    fun ensureStarted(context: Context) {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            if (started) return
            started = true
        }
        val prefs = app.getSharedPreferences(WidgetSnapshot.STORE, Context.MODE_PRIVATE)
        val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> requestRender(app) }
        listener = changeListener
        prefs.registerOnSharedPreferenceChangeListener(changeListener)
    }

    fun hasWidgets(context: Context): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context)
        manager.getAppWidgetIds(ComponentName(context, SdMediaWidgetProvider::class.java)).isNotEmpty() ||
            manager.getAppWidgetIds(ComponentName(context, SdMediaWidgetNormalProvider::class.java)).isNotEmpty()
    }.getOrDefault(false)

    /** Coalesces bursts of snapshot writes (title, art, playing) into a single render. */
    fun requestRender(context: Context) {
        val app = context.applicationContext ?: context
        if (!scheduled.compareAndSet(false, true)) return
        scope.launch {
            delay(DEBOUNCE_MS)
            scheduled.set(false)
            runCatching { render(app, null) }
        }
    }

    /** Renders [ids], or every placed widget when [ids] is null. */
    suspend fun render(context: Context, ids: IntArray?) = renderMutex.withLock {
        val app = context.applicationContext ?: context
        val manager = AppWidgetManager.getInstance(app)
        // Two widgets share one renderer: the Normal provider's ids render in Normal mode.
        val normalIds = manager.getAppWidgetIds(ComponentName(app, SdMediaWidgetNormalProvider::class.java))
        val placed = manager.getAppWidgetIds(ComponentName(app, SdMediaWidgetProvider::class.java)) + normalIds
        if (placed.isEmpty()) {
            stopTicker()
            return@withLock
        }
        val targets = if (ids == null) placed.toList() else ids.filter { it in placed }
        val model = SdMediaModel.read(app)
        for (id in targets) {
            val mode = if (id in normalIds) SdMediaMode.NORMAL else SdMediaMode.DYNAMIC
            runCatching { manager.updateAppWidget(id, SdMediaWidgetViews.build(app, id, model, mode)) }
        }
        syncTicker(app, model.usable && model.isPlaying)
    }

    fun stopTicker() {
        synchronized(lock) {
            tickerJob?.cancel()
            tickerJob = null
        }
    }

    private fun syncTicker(app: Context, playing: Boolean) {
        synchronized(lock) {
            if (!playing) {
                tickerJob?.cancel()
                tickerJob = null
                return
            }
            if (tickerJob?.isActive == true) return
            tickerJob = scope.launch {
                while (isActive) {
                    delay(TICK_MS)
                    // Skip the work while the screen is off; the next event or unlock catches up.
                    val interactive = app.getSystemService(PowerManager::class.java)?.isInteractive ?: true
                    if (interactive) runCatching { render(app, null) }
                }
            }
        }
    }
}
