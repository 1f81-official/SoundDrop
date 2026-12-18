package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
 * Keeps every SoundDrop widget fresh WITHOUT touching LastWave's own updaters.
 *
 * LastWave already persists every playback change into the widget snapshot (SharedPreferences).
 * This controller listens to that store, so any change (track, play/pause, progress) re-renders
 * our widgets. While something is playing and a progress-line widget (SoundDrop Media) is placed,
 * it also re-renders every few seconds to advance the line; the Nothing widgets have no progress
 * line and are only rendered on real changes.
 *
 * Each widget remembers what it last showed, and a render that would draw the very same thing is
 * skipped, so nothing is rebuilt or sent to the launcher for no reason.
 *
 * Widgets: SoundDrop Media Dynamic/Normal ([SdMediaWidgetViews]) and Nothing Media
 * Dark/Light/System ([SdNothingWidgetViews]). The provider class a widget was placed from
 * decides its look.
 */
internal object SdMediaWidgetController {
    private const val DEBOUNCE_MS = 150L
    private const val TICK_MS = 4_000L
    /** Progress is drawn in steps of a quarter percent; finer changes are invisible. */
    private const val PROGRESS_STEPS = 250f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val renderMutex = Mutex()
    private val scheduled = AtomicBoolean(false)
    private val lock = Any()

    private var started = false
    // Strong references: SharedPreferences only keeps listeners weakly.
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var configReceiver: BroadcastReceiver? = null
    private var tickerJob: Job? = null

    /** What each placed widget last showed. Only touched while holding [renderMutex]. */
    private val lastKeys = HashMap<Int, String>()

    private val providerClasses: List<Class<*>> = listOf(
        SdMediaWidgetProvider::class.java,
        SdMediaWidgetNormalProvider::class.java,
        SdNothingDarkWidgetProvider::class.java,
        SdNothingLightWidgetProvider::class.java,
        SdNothingSystemWidgetProvider::class.java,
    )

    /** Runs [block] on the shared background scope (one scope for all providers). */
    fun launch(block: suspend () -> Unit) {
        scope.launch { block() }
    }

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

        // Theme / font-size changes: redraw so baked colours (Normal text, bitmaps) match the new theme.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = requestRender(app)
        }
        configReceiver = receiver
        runCatching { app.registerReceiver(receiver, IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED)) }
    }

    fun hasWidgets(context: Context): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context)
        providerClasses.any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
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

    /**
     * Renders [ids], or every placed widget when [ids] is null. With [mediaOnly] only the widgets
     * that have a progress line are touched (used by the progress ticker). A widget whose content
     * has not changed is skipped unless [force] is set (provider callbacks such as a resize).
     */
    suspend fun render(
        context: Context,
        ids: IntArray?,
        mediaOnly: Boolean = false,
        force: Boolean = false,
    ) = renderMutex.withLock {
        val app = context.applicationContext ?: context
        val manager = AppWidgetManager.getInstance(app)
        fun idsOf(provider: Class<*>): IntArray = manager.getAppWidgetIds(ComponentName(app, provider))

        val dynamicIds = idsOf(SdMediaWidgetProvider::class.java)
        val normalIds = idsOf(SdMediaWidgetNormalProvider::class.java)
        val darkIds = idsOf(SdNothingDarkWidgetProvider::class.java)
        val lightIds = idsOf(SdNothingLightWidgetProvider::class.java)
        val systemIds = idsOf(SdNothingSystemWidgetProvider::class.java)

        val mediaPlaced = dynamicIds + normalIds
        val placed = mediaPlaced + darkIds + lightIds + systemIds
        if (placed.isEmpty()) {
            lastKeys.clear()
            stopTicker()
            return@withLock
        }
        lastKeys.keys.retainAll { it in placed }

        val pool = if (mediaOnly) mediaPlaced else placed
        val targets = if (ids == null) pool.toList() else ids.filter { it in pool }
        val model = SdMediaModel.read(app)
        val night = SdMediaWidgetViews.isNight(app)
        val artKey = if (model.usable) SdMediaArtResolver.resolve(model.artPath).key else "none"
        val baseKey = "${model.usable}|${model.title}|${model.artist}|${model.isPlaying}|" +
            "${model.controllable}|$artKey|$night"
        val mediaKey = "$baseKey|${(model.fraction * PROGRESS_STEPS).toInt()}|${model.durationMs / 1000L}"

        for (id in targets) {
            val key = if (id in mediaPlaced) mediaKey else baseKey
            if (!force && lastKeys[id] == key) continue
            val updated = runCatching {
                val views = when (id) {
                    in normalIds -> SdMediaWidgetViews.build(app, id, model, SdMediaMode.NORMAL)
                    in darkIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.DARK)
                    in lightIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.LIGHT)
                    in systemIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.SYSTEM)
                    else -> SdMediaWidgetViews.build(app, id, model, SdMediaMode.DYNAMIC)
                }
                manager.updateAppWidget(id, views)
            }.isSuccess
            if (updated) lastKeys[id] = key
        }
        syncTicker(app, model.usable && model.isPlaying && mediaPlaced.isNotEmpty())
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
                    if (interactive) runCatching { render(app, null, mediaOnly = true) }
                }
            }
        }
    }
}
