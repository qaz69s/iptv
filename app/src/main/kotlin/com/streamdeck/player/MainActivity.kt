package com.streamdeck.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.graphics.drawable.Icon
import androidx.core.content.ContextCompat
import com.streamdeck.player.core.player.PipAction
import com.streamdeck.player.feature.playerui.MiniZapper
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.streamdeck.player.core.datastore.ThemeMode
import com.streamdeck.player.core.designsystem.resolvesDark
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamdeck.player.core.data.DeepLinkBus
import com.streamdeck.player.core.datastore.AppSettings
import com.streamdeck.player.core.datastore.LocaleStore
import com.streamdeck.player.core.datastore.LogoShape
import com.streamdeck.player.core.datastore.SettingsRepository
import com.streamdeck.player.core.designsystem.StreamDeckTheme
import com.streamdeck.player.core.designsystem.isTv
import com.streamdeck.player.core.player.PipCoordinator
import com.streamdeck.player.core.player.PlayerController
import com.streamdeck.player.ui.AppNav
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var pip: PipCoordinator

    @Inject lateinit var controller: PlayerController

    @Inject lateinit var settings: SettingsRepository

    @Inject lateinit var deepLinks: DeepLinkBus

    @Inject lateinit var mini: com.streamdeck.player.core.player.MiniPlayer

    @Inject lateinit var zapper: MiniZapper

    /** Previous / play-pause / next buttons of the system PiP window. */
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_TOGGLE -> controller.togglePause()
                ACTION_PIP_PREVIOUS -> zap(forward = false)
                ACTION_PIP_NEXT -> zap(forward = true)
            }
        }
    }

    private fun zap(forward: Boolean) {
        if (pip.playerScreenVisible.value) {
            pip.actions.tryEmit(if (forward) PipAction.NEXT else PipAction.PREVIOUS)
        } else if (mini.info.value != null) {
            lifecycleScope.launch { zapper.zap(forward) }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleStore.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        rememberSplashTheme()
        addOnPictureInPictureModeChangedListener { info ->
            pip.inPip.value = info.isInPictureInPictureMode
            if (info.isInPictureInPictureMode) {
                pipFromMini = !pip.playerScreenVisible.value && mini.info.value != null
            } else {
                // Expanded from the PiP window: the activity is still started. Closing the window stops it first.
                if (pipFromMini && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) pip.expandFromPip.value = true
                pipFromMini = false
            }
        }
        if (canPip()) {
            watchPipParams()
            ContextCompat.registerReceiver(
                this, pipActionReceiver,
                IntentFilter().apply { addAction(ACTION_PIP_TOGGLE); addAction(ACTION_PIP_PREVIOUS); addAction(ACTION_PIP_NEXT) },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            // Drag down on the player: straight into the system PiP window.
            pip.enter = enter@{
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || controller.playerFlow.value == null) return@enter false
                runCatching { enterPictureInPictureMode(pipParams(autoEnter = playing.value, rect = null)) }.getOrDefault(false)
            }
        }
        setContent {
            val s by settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            val dark = s.theme.resolvesDark()
            // Status/navigation bar icons follow the app theme, not the system one (light mode had white-on-white icons).
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            StreamDeckTheme(mode = s.theme, accentIndex = s.accentIndex, fontScale = s.fontScale, logoShape = s.logoShape) { AppNav() }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    /**
     * Android 13+: the system splash is drawn before the app runs, so remember a splash style matching the chosen
     * theme + accent + icon style for the next launch. Older versions follow the system day/night resources.
     */
    private fun rememberSplashTheme() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        lifecycleScope.launch {
            settings.settings.map { Triple(it.theme, it.accentIndex, it.logoShape) }.distinctUntilChanged().collect { (mode, accent, shape) ->
                runCatching { splashScreen.setSplashScreenTheme(splashStyle(mode, accent, shape)) }
            }
        }
    }

    private fun splashStyle(mode: ThemeMode, accent: Int, shape: LogoShape): Int {
        val row = when (mode) {
            ThemeMode.SYSTEM -> 0
            ThemeMode.LIGHT -> 1
            ThemeMode.DARK -> 2
            ThemeMode.AMOLED -> 3
        }
        val styles = when (shape) {
            LogoShape.CIRCLE -> SPLASH_STYLES
            LogoShape.ROUNDED -> SPLASH_STYLES_ROUNDED
            LogoShape.SQUARE -> SPLASH_STYLES_SQUARE
        }
        return styles[row * 5 + accent.coerceIn(0, 4)]
    }

    private var pipFromMini = false

    private val playing = MutableStateFlow(false)

    private val playingListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing.value = isPlaying
        }
    }

    private fun canPip(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isTv() &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /**
     * Keeps the PiP params current: the source rect is the floating mini window, so the system PiP window grows out of
     * it (same place, same shape) instead of shrinking the whole app; Android 12+ also enters PiP on its own when
     * leaving the app while a stream plays, which animates in step with the home gesture.
     */
    private fun watchPipParams() {
        lifecycleScope.launch {
            var attached: Player? = null
            controller.playerFlow.collect { p ->
                attached?.removeListener(playingListener)
                attached = p
                p?.addListener(playingListener)
                playing.value = p?.isPlaying == true
            }
        }
        lifecycleScope.launch {
            combine(pip.playerScreenVisible, mini.info, pip.sourceRect, playing) { screen, m, rect, play ->
                Pair((screen || m != null) && play, rect.takeIf { !screen && m != null })
            }.collectLatest { (auto, rect) ->
                // The window moves every frame while dragged / animating: only hand the system its resting place.
                delay(PIP_PARAMS_SETTLE_MS)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) runCatching { setPictureInPictureParams(pipParams(auto, rect)) }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun pipParams(autoEnter: Boolean, rect: Rect?): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
        if (rect != null && !rect.isEmpty) {
            // Same shape as the mini window, so the PiP window is the mini window carried onto the home screen.
            b.setAspectRatio(Rational(rect.width(), rect.height()).coerceIn(Rational(100, 239), Rational(239, 100)))
            b.setSourceRectHint(rect)
        } else {
            b.setAspectRatio(videoRatio())
        }
        b.setActions(pipActions())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(autoEnter)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    /** Bottom row of the system PiP window: previous channel, play / pause, next channel. */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun pipActions(): List<RemoteAction> {
        fun action(id: Int, icon: Int, title: Int, act: String) = RemoteAction(
            Icon.createWithResource(this, icon), getString(title), getString(title),
            PendingIntent.getBroadcast(
                this, id, Intent(act).setPackage(packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        val playing = playing.value
        return listOf(
            action(REQ_PIP_PREVIOUS, R.drawable.ic_pip_previous, R.string.pip_previous, ACTION_PIP_PREVIOUS),
            if (playing) {
                action(REQ_PIP_TOGGLE, R.drawable.ic_pip_pause, R.string.pip_pause, ACTION_PIP_TOGGLE)
            } else {
                action(REQ_PIP_TOGGLE, R.drawable.ic_pip_play, R.string.pip_play, ACTION_PIP_TOGGLE)
            },
            action(REQ_PIP_NEXT, R.drawable.ic_pip_next, R.string.pip_next, ACTION_PIP_NEXT),
        ).take(maxNumPictureInPictureActions.coerceAtLeast(1).coerceAtMost(3))
    }

    override fun onDestroy() {
        if (canPip()) runCatching { unregisterReceiver(pipActionReceiver) }
        if (pip.enter != null) pip.enter = null
        super.onDestroy()
    }

    private fun videoRatio(): Rational {
        val size = controller.playerFlow.value?.videoSize
        return if (size != null && size.width > 0 && size.height > 0) {
            Rational(size.width, size.height).coerceIn(Rational(100, 239), Rational(239, 100))
        } else {
            Rational(16, 9)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Reminder notifications carry the target channel (spec §4.4 提醒). */
    private fun handleIntent(intent: Intent?) {
        DeepLinkBus.fromIntent(intent)?.let(deepLinks::emit)
    }

    /** Phone/tablet only: leaving the app while a stream plays enters Picture-in-Picture (spec §4.3). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+: auto-enter (see watchPipParams) already takes the window into PiP with the home gesture.
        if (!canPip() || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        // The full player or the floating mini window: either way the stream carries on in the system PiP window.
        val showing = pip.playerScreenVisible.value || mini.info.value != null
        if (!showing || controller.playerFlow.value?.isPlaying != true) return
        val rect = pip.sourceRect.value.takeIf { !pip.playerScreenVisible.value && mini.info.value != null }
        runCatching { enterPictureInPictureMode(pipParams(autoEnter = false, rect = rect)) }
    }
}

private const val PIP_PARAMS_SETTLE_MS = 150L

/** Splash styles by [theme row × accent], see res/values/splash_themes.xml. */
private val SPLASH_STYLES = intArrayOf(
    R.style.Theme_StreamDeck_Starting_S0, R.style.Theme_StreamDeck_Starting_S1, R.style.Theme_StreamDeck_Starting_S2, R.style.Theme_StreamDeck_Starting_S3, R.style.Theme_StreamDeck_Starting_S4,
    R.style.Theme_StreamDeck_Starting_L0, R.style.Theme_StreamDeck_Starting_L1, R.style.Theme_StreamDeck_Starting_L2, R.style.Theme_StreamDeck_Starting_L3, R.style.Theme_StreamDeck_Starting_L4,
    R.style.Theme_StreamDeck_Starting_D0, R.style.Theme_StreamDeck_Starting_D1, R.style.Theme_StreamDeck_Starting_D2, R.style.Theme_StreamDeck_Starting_D3, R.style.Theme_StreamDeck_Starting_D4,
    R.style.Theme_StreamDeck_Starting_A0, R.style.Theme_StreamDeck_Starting_A1, R.style.Theme_StreamDeck_Starting_A2, R.style.Theme_StreamDeck_Starting_A3, R.style.Theme_StreamDeck_Starting_A4,
)

/** Splash styles with a rounded-rectangle icon plate (icon style = rounded). */
private val SPLASH_STYLES_ROUNDED = intArrayOf(
    R.style.Theme_StreamDeck_Starting_S0R, R.style.Theme_StreamDeck_Starting_S1R, R.style.Theme_StreamDeck_Starting_S2R, R.style.Theme_StreamDeck_Starting_S3R, R.style.Theme_StreamDeck_Starting_S4R,
    R.style.Theme_StreamDeck_Starting_L0R, R.style.Theme_StreamDeck_Starting_L1R, R.style.Theme_StreamDeck_Starting_L2R, R.style.Theme_StreamDeck_Starting_L3R, R.style.Theme_StreamDeck_Starting_L4R,
    R.style.Theme_StreamDeck_Starting_D0R, R.style.Theme_StreamDeck_Starting_D1R, R.style.Theme_StreamDeck_Starting_D2R, R.style.Theme_StreamDeck_Starting_D3R, R.style.Theme_StreamDeck_Starting_D4R,
    R.style.Theme_StreamDeck_Starting_A0R, R.style.Theme_StreamDeck_Starting_A1R, R.style.Theme_StreamDeck_Starting_A2R, R.style.Theme_StreamDeck_Starting_A3R, R.style.Theme_StreamDeck_Starting_A4R,
)

/** Splash styles with a square icon plate (icon style = square). */
private val SPLASH_STYLES_SQUARE = intArrayOf(
    R.style.Theme_StreamDeck_Starting_S0Q, R.style.Theme_StreamDeck_Starting_S1Q, R.style.Theme_StreamDeck_Starting_S2Q, R.style.Theme_StreamDeck_Starting_S3Q, R.style.Theme_StreamDeck_Starting_S4Q,
    R.style.Theme_StreamDeck_Starting_L0Q, R.style.Theme_StreamDeck_Starting_L1Q, R.style.Theme_StreamDeck_Starting_L2Q, R.style.Theme_StreamDeck_Starting_L3Q, R.style.Theme_StreamDeck_Starting_L4Q,
    R.style.Theme_StreamDeck_Starting_D0Q, R.style.Theme_StreamDeck_Starting_D1Q, R.style.Theme_StreamDeck_Starting_D2Q, R.style.Theme_StreamDeck_Starting_D3Q, R.style.Theme_StreamDeck_Starting_D4Q,
    R.style.Theme_StreamDeck_Starting_A0Q, R.style.Theme_StreamDeck_Starting_A1Q, R.style.Theme_StreamDeck_Starting_A2Q, R.style.Theme_StreamDeck_Starting_A3Q, R.style.Theme_StreamDeck_Starting_A4Q,
)

private const val ACTION_PIP_PREVIOUS = "com.streamdeck.player.PIP_PREVIOUS"
private const val ACTION_PIP_TOGGLE = "com.streamdeck.player.PIP_TOGGLE"
private const val ACTION_PIP_NEXT = "com.streamdeck.player.PIP_NEXT"
private const val REQ_PIP_PREVIOUS = 101
private const val REQ_PIP_TOGGLE = 102
private const val REQ_PIP_NEXT = 103
