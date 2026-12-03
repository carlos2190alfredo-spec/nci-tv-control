package com.nciautomation.tvcontrol

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import com.nciautomation.tvcontrol.ui.i18n.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.nciautomation.tvcontrol.ui.screens.IntroOverlay
import com.nciautomation.tvcontrol.ui.screens.UpdateSheet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.nciautomation.tvcontrol.data.LOCK_AFTER_MINUTES
import com.nciautomation.tvcontrol.ui.MainViewModel
import com.nciautomation.tvcontrol.ui.i18n.I18n
import com.nciautomation.tvcontrol.ui.i18n.LocalLang
import com.nciautomation.tvcontrol.ui.Screen
import com.nciautomation.tvcontrol.ui.screens.AmbientBackground
import com.nciautomation.tvcontrol.ui.screens.DevicesScreen
import com.nciautomation.tvcontrol.ui.screens.RemoteScreen
import com.nciautomation.tvcontrol.ui.screens.glass
import com.nciautomation.tvcontrol.ui.theme.Nci
import com.nciautomation.tvcontrol.ui.theme.NciTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onStart() { super.onStart(); vm.onAppForeground() }
    override fun onStop() { vm.onAppBackground(); super.onStop() }

    // ---- Atenuar y bloquear por inactividad (solo con la app abierta) ----
    private val idleHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastActivity = android.os.SystemClock.elapsedRealtime()
    private var lastNote = 0L
    private var dimmed = false
    private var released = false
    /** Solo en compilaciones depurables (nunca en la versión publicada): acelera los minutos para poder probar el atenuado/bloqueo. */
    private val msPerMinute: Long by lazy {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
            getSharedPreferences("nci_debug", MODE_PRIVATE).getLong("ms_per_min", 60_000L) else 60_000L
    }
    private val tickMs get() = if (msPerMinute < 60_000L) 1_000L else 10_000L
    private val idleTick = object : Runnable {
        override fun run() { evaluateIdle(); idleHandler.postDelayed(this, tickMs) }
    }

    private fun setBrightness(v: Float) {
        val lp = window.attributes; lp.screenBrightness = v; window.attributes = lp
    }

    /** La app mantiene la pantalla encendida (es un control remoto); tras dimMinutes baja el brillo y a los 20 min deja que el sistema bloquee. */
    private fun evaluateIdle() {
        val idle = android.os.SystemClock.elapsedRealtime() - lastActivity
        val dimMs = vm.ui.value.dimMinutes * msPerMinute
        if (idle >= LOCK_AFTER_MINUTES * msPerMinute) {
            if (!released) {
                released = true; dimmed = false
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                setBrightness(android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            }
        } else if (dimMs > 0 && idle >= dimMs && !dimmed && !released) {
            dimmed = true; setBrightness(0.03f)
        }
    }

    private fun userActivity() {
        val now = android.os.SystemClock.elapsedRealtime()
        lastActivity = now
        if (dimmed || released) {
            dimmed = false; released = false
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setBrightness(android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
        if (now - lastNote > 5_000) { lastNote = now; vm.noteActivity() }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { userActivity(); return super.dispatchTouchEvent(ev) }
    override fun dispatchKeyEvent(ev: android.view.KeyEvent): Boolean { userActivity(); return super.dispatchKeyEvent(ev) }

    override fun onResume() {
        super.onResume()
        lastActivity = android.os.SystemClock.elapsedRealtime(); dimmed = false; released = false
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setBrightness(android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        idleHandler.removeCallbacks(idleTick); idleHandler.postDelayed(idleTick, tickMs)
        vm.refreshSleep()
    }

    override fun onPause() {
        idleHandler.removeCallbacks(idleTick)
        setBrightness(android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        super.onPause()
    }

    private val askNotifications = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent(intent)
    }

    /** Toque en la notificación de «nueva versión»: abre la hoja de actualización. */
    private fun handleUpdateIntent(i: android.content.Intent?) {
        if (i?.getBooleanExtra(com.nciautomation.tvcontrol.update.UpdateJobService.EXTRA_OPEN_UPDATE, false) == true) {
            i.removeExtra(com.nciautomation.tvcontrol.update.UpdateJobService.EXTRA_OPEN_UPDATE)
            vm.updates.check(manual = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.nciautomation.tvcontrol.update.UpdateJobService.schedule(this)
        // Permiso de notificaciones (Android 13+): se pide una sola vez, tras explicar el motivo en la hoja de actualización no hace falta:
        // el sistema muestra su propio diálogo.
        val sp = getSharedPreferences("nci_update", MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !com.nciautomation.tvcontrol.update.UpdateJobService.canNotify(this) && !sp.getBoolean("asked_notif", false)) {
            sp.edit().putBoolean("asked_notif", true).apply()
            window.decorView.postDelayed({ askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS) }, 5_500)
        }
        handleUpdateIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // El video de bienvenida solo en un arranque en frío (no al girar la pantalla ni al volver).
        val playIntro = savedInstanceState == null && vm.ui.value.showIntro
        setContent {
            val uiPrefs by vm.ui.collectAsState()
            androidx.compose.runtime.CompositionLocalProvider(LocalLang provides I18n.resolve(uiPrefs.language)) {
            NciTheme {
                var intro by rememberSaveable { mutableStateOf(playIntro) }
                val screen by vm.screen.collectAsState()
                val saved by vm.saved.collectAsState()
                val msg by vm.message.collectAsState()
                BackHandler(enabled = screen is Screen.Remote) { vm.back() }
                AmbientBackground(Modifier.fillMaxSize()) {
                    // Transición tipo «zoom de profundidad»: el control emerge desde la tarjeta de la TV.
                    androidx.compose.animation.AnimatedContent(
                        screen, Modifier.fillMaxSize(),
                        transitionSpec = {
                            val forward = targetState is Screen.Remote
                            (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260, 60)) +
                                androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 380f), initialScale = if (forward) 0.92f else 1.06f))
                                .togetherWith(
                                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) +
                                        androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(220), targetScale = if (forward) 1.04f else 0.94f),
                                )
                        },
                        contentKey = { if (it is Screen.Remote) "remote:" + it.tvId else "devices" },
                        label = "screen",
                    ) { s ->
                        when (s) {
                            Screen.Devices -> DevicesScreen(vm)
                            is Screen.Remote -> RemoteScreen(vm, saved.firstOrNull { it.id == s.tvId })
                        }
                    }
                    msg?.let { m ->
                        LaunchedEffect(m) { delay(3500); vm.consumeMessage() }
                        Box(
                            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp).fillMaxWidth()
                                .glass(RoundedCornerShape(18.dp), strong = true)
                                .clickable { vm.consumeMessage() }.padding(16.dp),
                        ) { Text(m, color = Nci.Pearl) }
                    }
                    if (!intro) UpdateSheet(vm)
                    if (intro) IntroOverlay { intro = false }
                }
            }
            }
        }
    }
}
