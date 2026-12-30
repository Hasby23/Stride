package com.stride.monitor

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.stride.monitor.di.AppContainer
import com.stride.monitor.domain.model.AppThemeMode
import com.stride.monitor.service.MonitoringService
import com.stride.monitor.ui.navigation.StrideApp
import com.stride.monitor.ui.theme.StrideTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val appContainer: AppContainer
        get() = (application as StrideApplication).container

    private val splashExitTrigger = mutableIntStateOf(0)
    private var activeSplashAnimator: AnimatorSet? = null
    private var splashPreDrawListener: ViewTreeObserver.OnPreDrawListener? = null
    private var splashWakeupRunnable: Runnable? = null

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (Settings.canDrawOverlays(this)) {
            requestNotificationPermissionIfNeeded()
            MonitoringService.sendAction(this, MonitoringService.ACTION_START_OVERLAY)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Foreground service runs regardless; notification shows if granted. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            registerSplashExitAnimation()
        }
        setContent {
            val settings by appContainer.settingsRepository.settings.collectAsStateWithLifecycle()
            val darkTheme = when (settings.themeMode) {
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }

            val appliedDarkHolder = remember { arrayOfNulls<Boolean>(1) }
            SideEffect {
                if (appliedDarkHolder[0] != darkTheme) {
                    appliedDarkHolder[0] = darkTheme
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ) { darkTheme },
                        navigationBarStyle = SystemBarStyle.auto(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ) { darkTheme },
                    )
                }
            }

            val contentRevealScale = remember { Animatable(1f) }
            val triggerCount = splashExitTrigger.intValue
            LaunchedEffect(triggerCount) {
                if (triggerCount > 0) {
                    contentRevealScale.snapTo(0.965f)
                    contentRevealScale.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = CONTENT_REVEAL_MS,
                            easing = FastOutSlowInEasing,
                        ),
                    )
                }
            }

            StrideTheme(
                darkTheme = darkTheme,
                temperatureUnit = settings.temperatureUnit,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val scale = contentRevealScale.value
                            scaleX = scale
                            scaleY = scale
                        },
                ) {
                    StrideApp(
                        appContainer = appContainer,
                        onToggleOverlay = ::handleToggleOverlay,
                        onToggleOverlayLock = ::handleToggleOverlayLock,
                        onToggleRecording = ::handleToggleRecording,
                        onSelectPinnedApp = ::handleSelectPinnedApp,
                        onRequestShizukuPermission = ::handleRequestShizukuPermission,
                    )
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            savedInstanceState == null &&
            !hasPlayedLaunchSplash
        ) {
            hasPlayedLaunchSplash = true
            holdSplashForIntroAnimation()
        }
    }

    override fun onDestroy() {
        val contentView = findViewById<View>(android.R.id.content)
        splashWakeupRunnable?.let { contentView?.removeCallbacks(it) }
        splashPreDrawListener?.let { listener ->
            contentView?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        }
        splashWakeupRunnable = null
        splashPreDrawListener = null
        activeSplashAnimator?.cancel()
        activeSplashAnimator = null
        super.onDestroy()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun holdSplashForIntroAnimation() {
        val contentView = findViewById<View>(android.R.id.content) ?: return
        val releaseAtUptimeMs = SystemClock.uptimeMillis() + SPLASH_HOLD_MS
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (SystemClock.uptimeMillis() >= releaseAtUptimeMs) {
                    contentView.viewTreeObserver.removeOnPreDrawListener(this)
                    splashPreDrawListener = null
                    splashWakeupRunnable?.let { contentView.removeCallbacks(it) }
                    splashWakeupRunnable = null
                    return true
                }
                return false
            }
        }
        splashPreDrawListener = listener
        contentView.viewTreeObserver.addOnPreDrawListener(listener)
        val wakeup = Runnable {
            window.decorView.invalidate()
            contentView.invalidate()
        }
        splashWakeupRunnable = wakeup
        contentView.postDelayed(wakeup, SPLASH_HOLD_MS)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerSplashExitAnimation() {
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            splashExitTrigger.intValue += 1

            val emphasized = PathInterpolator(0.2f, 0f, 0f, 1f)
            val accelerate = PathInterpolator(0.4f, 0f, 1f, 1f)
            val animators = mutableListOf<Animator>()

            val backdropFade = ObjectAnimator.ofFloat(splashScreenView, View.ALPHA, 1f, 0f).apply {
                duration = SPLASH_BACKDROP_FADE_MS
                startDelay = SPLASH_BACKDROP_FADE_DELAY_MS
                interpolator = emphasized
            }
            animators.add(backdropFade)

            splashScreenView.iconView?.let { iconView ->
                val liftPx = -16f * resources.displayMetrics.density
                animators.add(
                    ObjectAnimator.ofFloat(iconView, View.SCALE_X, 1f, 1.18f).apply {
                        duration = SPLASH_ICON_EXIT_MS
                        interpolator = emphasized
                    },
                )
                animators.add(
                    ObjectAnimator.ofFloat(iconView, View.SCALE_Y, 1f, 1.18f).apply {
                        duration = SPLASH_ICON_EXIT_MS
                        interpolator = emphasized
                    },
                )
                animators.add(
                    ObjectAnimator.ofFloat(iconView, View.TRANSLATION_Y, 0f, liftPx).apply {
                        duration = SPLASH_ICON_EXIT_MS
                        interpolator = emphasized
                    },
                )
                animators.add(
                    ObjectAnimator.ofFloat(iconView, View.ALPHA, 1f, 0f).apply {
                        duration = SPLASH_ICON_FADE_MS
                        interpolator = accelerate
                    },
                )
            }

            var removed = false
            fun removeOnce() {
                if (!removed) {
                    removed = true
                    activeSplashAnimator = null
                    splashScreenView.remove()
                }
            }

            activeSplashAnimator?.cancel()
            activeSplashAnimator = AnimatorSet().apply {
                playTogether(animators)
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) = removeOnce()
                        override fun onAnimationCancel(animation: Animator) = removeOnce()
                    },
                )
                start()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appContainer.telemetryRepository.setUiForeground(true)
        // Started on every return to the foreground (not just onCreate): while the HUD and
        // recording are off the service is a plain background service, which the OS may stop
        // (or we stop in onStop). startMonitoringLoop() guards against duplicate loops.
        MonitoringService.sendAction(this, MonitoringService.ACTION_START_MONITORING)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            appContainer.telemetryRepository.setUiForeground(false)
            // Stop idle polling while backgrounded; no-op if HUD or recording is active.
            MonitoringService.sendAction(this, MonitoringService.ACTION_STOP_IF_IDLE)
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            appContainer.telemetryRepository.refreshShizukuPermission()
        }
    }

    private fun handleToggleOverlay() {
        val isOverlayActive = appContainer.telemetryRepository.controlState.value.isOverlayActive
        if (isOverlayActive) {
            MonitoringService.sendAction(this, MonitoringService.ACTION_STOP_OVERLAY)
        } else if (Settings.canDrawOverlays(this)) {
            requestNotificationPermissionIfNeeded()
            MonitoringService.sendAction(this, MonitoringService.ACTION_START_OVERLAY)
        } else {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                "package:$packageName".toUri(),
            )
            overlayPermissionLauncher.launch(intent)
        }
    }

    private fun handleToggleOverlayLock() {
        MonitoringService.sendAction(this, MonitoringService.ACTION_TOGGLE_OVERLAY_LOCK)
    }

    private fun handleToggleRecording() {
        val isRecording = appContainer.telemetryRepository.controlState.value.isRecording
        if (isRecording) {
            MonitoringService.sendAction(this, MonitoringService.ACTION_STOP_RECORDING)
        } else {
            requestNotificationPermissionIfNeeded()
            MonitoringService.sendAction(this, MonitoringService.ACTION_START_RECORDING)
        }
    }

    private fun handleSelectPinnedApp(packageName: String?) {
        MonitoringService.pinApp(this, packageName)
    }

    private fun handleRequestShizukuPermission() {
        MonitoringService.sendAction(this, MonitoringService.ACTION_REQUEST_SHIZUKU_PERMISSION)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        @Volatile
        private var hasPlayedLaunchSplash: Boolean = false

        private const val SPLASH_HOLD_MS = 440L
        private const val SPLASH_ICON_EXIT_MS = 240L
        private const val SPLASH_ICON_FADE_MS = 200L
        private const val SPLASH_BACKDROP_FADE_DELAY_MS = 55L
        private const val SPLASH_BACKDROP_FADE_MS = 260L
        private const val CONTENT_REVEAL_MS = 320
    }
}
