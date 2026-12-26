package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.PowerManager
import android.os.SystemClock
import com.lastwave.app.widget.WidgetSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps every SoundDrop widget fresh WITHOUT touching LastWave's own updaters.
 *
 * LastWave already persists every playback change into the widget snapshot (SharedPreferences).
 * This controller listens to that store and sends two kinds of update:
 *
 *  - FULL (heavy: cover, text, tile, colours): only when what the widget shows really changes, such
 *    as the track, play/pause, colours/theme, size, or an occasional resync. Redundant renders are
 *    dropped before anything is built.
 *  - TICK (light: progress level + chronometer anchor, a few dozen bytes, no bitmap): while
 *    something is playing and the screen is on, for the Chroma / Mono players. The position is
 *    always read from the player's clock (elapsedRealtime + position), never counted, so any lag a
 *    launcher adds snaps back to the real time.
 *
 * Ticking stops on screen-off and resumes on screen-on. Caches are released when nothing is
 * playing, when no widget is placed, and when the system asks for memory.
 *
 * Widgets: Chroma / Mono ([SdMediaWidgetViews]) and the four Dot Matrix ones ([SdNothingWidgetViews]).
 * The provider class a widget was placed from decides its look.
 */
internal object SdMediaWidgetController {
    private const val DEBOUNCE_MS = 150L
    private const val TICK_MS = 3_000L
    /** With only Decks showing progress, the longest sleep (so a seek is picked up) and the shortest. */
    private const val MAX_DECK_WAIT_MS = 30_000L
    private const val MIN_DECK_WAIT_MS = 250L
    /** Wake just after a Deck step is due rather than just before it. */
    private const val STEP_MARGIN_MS = 50L
    /** A tick-driven widget is fully redrawn at least this often, so it can never stay out of sync. */
    private const val FULL_RESYNC_MS = 120_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val renderMutex = Mutex()
    private val scheduled = AtomicBoolean(false)
    private val lock = Any()

    private var started = false
    // Strong references: SharedPreferences only keeps listeners weakly.
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var systemReceiver: BroadcastReceiver? = null
    private var tickerJob: Job? = null

    /** What each placed widget last showed in full. Only touched while holding [renderMutex]. */
    private val lastKeys = HashMap<Int, String>()
    /** The progress level each widget last showed. */
    private val lastLevels = HashMap<Int, Int>()
    /** When each widget was last fully redrawn (elapsedRealtime). */
    private val lastFull = HashMap<Int, Long>()

    private val providerClasses: List<Class<*>> = listOf(
        SdMediaWidgetProvider::class.java,
        SdMediaWidgetNormalProvider::class.java,
        SdNothingDarkWidgetProvider::class.java,
        SdNothingLightWidgetProvider::class.java,
        SdNothingSystemWidgetProvider::class.java,
        SdNothingColorWidgetProvider::class.java,
        SdDeckDarkWidgetProvider::class.java,
        SdDeckLightWidgetProvider::class.java,
        SdDeckSystemWidgetProvider::class.java,
        SdDeckColorWidgetProvider::class.java,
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

        // Theme / font-size changes redraw; screen-off stops the ticker, screen-on resumes it.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) stopTicker() else requestRender(app)
            }
        }
        systemReceiver = receiver
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching { app.registerReceiver(receiver, filter) }

        // Give the bitmaps back when the system is short of memory; they are rebuilt on demand.
        runCatching {
            app.registerComponentCallbacks(object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                    ) {
                        trimCaches()
                    }
                }

                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                override fun onLowMemory() = trimCaches()
            })
        }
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

    /** Releases every cached bitmap. Nothing is lost: they are rebuilt the next time they are needed. */
    fun trimCaches() {
        SdMediaArtResolver.clear()
        SdMediaGraphics.clearCache()
        SdNothingGraphics.clearCache()
        SdTextBitmap.clearCache()
        SdMediaIcons.clearCache()
    }

    /**
     * Renders [ids], or every placed widget when [ids] is null. With [mediaOnly] only the widgets
     * that have a progress line are touched (used by the progress ticker). A widget whose visible
     * content has not changed is skipped; if only its progress moved it gets the light tick instead
     * of a full update. [force] (provider callbacks such as a resize) always redraws fully.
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
        val colorIds = idsOf(SdNothingColorWidgetProvider::class.java)
        val deckDarkIds = idsOf(SdDeckDarkWidgetProvider::class.java)
        val deckLightIds = idsOf(SdDeckLightWidgetProvider::class.java)
        val deckSystemIds = idsOf(SdDeckSystemWidgetProvider::class.java)
        val deckColorIds = idsOf(SdDeckColorWidgetProvider::class.java)
        val deckIds = deckDarkIds + deckLightIds + deckSystemIds + deckColorIds

        // Everything with a progress display gets light ticks: Chroma / Mono and the Decks.
        val mediaPlaced = dynamicIds + normalIds + deckIds
        val placed = mediaPlaced + darkIds + lightIds + systemIds + colorIds
        if (placed.isEmpty()) {
            lastKeys.clear()
            lastLevels.clear()
            lastFull.clear()
            stopTicker()
            trimCaches()
            return@withLock
        }
        lastKeys.keys.retainAll { it in placed }
        lastLevels.keys.retainAll { it in placed }
        lastFull.keys.retainAll { it in placed }

        val pool = if (mediaOnly) mediaPlaced else placed
        val targets = if (ids == null) pool.toList() else ids.filter { it in pool }
        val model = SdMediaModel.read(app)
        val night = SdMediaWidgetViews.isNight(app)
        val artKey = if (model.usable) SdMediaArtResolver.resolve(model.artPath).key else "none"
        val baseKey = "${model.usable}|${model.title}|${model.artist}|${model.isPlaying}|" +
            "${model.controllable}|$artKey|$night"
        val mediaKey = "$baseKey|${model.durationMs / 1000L}"
        val mediaLevel = SdMediaWidgetViews.progressLevel(model.fraction)
        val deckLevel = SdNothingWidgetViews.deckLevel(model)
        val now = SystemClock.elapsedRealtime()

        for (id in targets) {
            val isMedia = id in mediaPlaced
            val key = if (isMedia) mediaKey else baseKey
            val level = if (id in deckIds) deckLevel else mediaLevel
            val dueForResync = isMedia && now - (lastFull[id] ?: 0L) > FULL_RESYNC_MS

            if (force || dueForResync || lastKeys[id] != key) {
                val updated = runCatching {
                    val views = when (id) {
                        in normalIds -> SdMediaWidgetViews.build(app, id, model, SdMediaMode.NORMAL)
                        in darkIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.DARK)
                        in lightIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.LIGHT)
                        in systemIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.SYSTEM)
                        in colorIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.SYSTEM, grayscale = false)
                        in deckDarkIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.DARK, deck = true)
                        in deckLightIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.LIGHT, deck = true)
                        in deckSystemIds -> SdNothingWidgetViews.build(app, id, model, SdNothingMode.SYSTEM, deck = true)
                        in deckColorIds -> SdNothingWidgetViews.build(
                            app, id, model, SdNothingMode.SYSTEM, grayscale = false, deck = true,
                        )
                        else -> SdMediaWidgetViews.build(app, id, model, SdMediaMode.DYNAMIC)
                    }
                    manager.updateAppWidget(id, views)
                }.isSuccess
                if (updated) {
                    lastKeys[id] = key
                    lastLevels[id] = level
                    lastFull[id] = now
                }
            } else if (isMedia && model.usable && lastLevels[id] != level) {
                // Only the progress moved: send the light payload (no bitmap).
                val ticked = runCatching {
                    val tick = if (id in deckIds) {
                        SdNothingWidgetViews.buildDeckTick(app, model)
                    } else {
                        SdMediaWidgetViews.buildTick(app, model)
                    }
                    manager.partiallyUpdateAppWidget(id, tick)
                }.isSuccess
                if (ticked) lastLevels[id] = level else lastKeys.remove(id)
            }
        }

        // Nothing playing: the cover and its derived bitmaps are not needed any more.
        if (!model.usable) trimCaches()
        // Next wake-up: Chroma / Mono keep their fixed interval; Decks alone sleep until the next step.
        val waitMs = when {
            !model.usable || !model.isPlaying || mediaPlaced.isEmpty() -> null
            dynamicIds.isNotEmpty() || normalIds.isNotEmpty() -> TICK_MS
            else -> SdNothingWidgetViews.msUntilNextStep(model)
                ?.let { (it + STEP_MARGIN_MS).coerceIn(MIN_DECK_WAIT_MS, MAX_DECK_WAIT_MS) }
                ?: TICK_MS
        }
        syncTicker(app, waitMs)
    }

    fun stopTicker() {
        synchronized(lock) {
            tickerJob?.cancel()
            tickerJob = null
        }
    }

    private fun isInteractive(app: Context): Boolean =
        app.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    /** Re-arms the single pending tick; [waitMs] null means nothing needs ticking. */
    private fun syncTicker(app: Context, waitMs: Long?) {
        synchronized(lock) {
            tickerJob?.cancel()
            tickerJob = null
            if (waitMs == null || !isInteractive(app)) return
            tickerJob = scope.launch {
                delay(waitMs)
                // Screen-off normally stops us through the broadcast; this covers a missed one.
                if (isInteractive(app)) {
                    // A successful render arms the next tick itself; a failed one must not end them.
                    runCatching { render(app, null, mediaOnly = true) }
                        .onFailure { syncTicker(app, TICK_MS) }
                }
            }
        }
    }
}
