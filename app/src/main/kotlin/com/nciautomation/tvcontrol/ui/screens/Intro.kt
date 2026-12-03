package com.nciautomation.tvcontrol.ui.screens

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import com.nciautomation.tvcontrol.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nciautomation.tvcontrol.R
import com.nciautomation.tvcontrol.ui.theme.Nci
import kotlinx.coroutines.delay

/**
 * Video de bienvenida (6 s, 60 fps, res/raw/nci_intro.mp4, sin audio).
 * - TextureView (no SurfaceView) para poder fundirlo con la interfaz.
 * - Recorte centrado: llena cualquier pantalla sin deformar; el contenido está dentro de la zona segura.
 * - Toque = saltar. Si el video no se puede reproducir, se cierra al instante (nunca bloquea la app).
 */
@Composable
fun IntroOverlay(onFinished: () -> Unit) {
    val alpha = remember { Animatable(1f) }
    var done by remember { mutableStateOf(false) }
    val finish by rememberUpdatedState(onFinished)

    LaunchedEffect(done) {
        if (done) {
            alpha.animateTo(0f, tween(380, easing = FastOutSlowInEasing))
            finish()
        }
    }
    // Red de seguridad: si el reproductor no arranca en 3,5 s se salta; si arrancó, se cierra
    // como mucho 1,5 s después de su duración. Nunca deja la app bloqueada.
    var startedAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(startedAt) {
        val st = startedAt
        if (st == null) { delay(3_500); if (startedAt == null) done = true } else { delay(INTRO_MS + 1_500); done = true }
    }

    Box(
        Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }.background(Nci.Oled)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { done = true },
    ) {
        var player by remember { mutableStateOf<MediaPlayer?>(null) }
        DisposableEffect(Unit) { onDispose { runCatching { player?.release() }; player = null } }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = false
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            // Preparación asíncrona: el decodificador se abre fuera del hilo de la interfaz
                            // y la reproducción arranca solo cuando el primer fotograma está listo (sin tirones).
                            val surface = Surface(st)
                            val mp = runCatching {
                                MediaPlayer().also { m ->
                                    ctx.resources.openRawResourceFd(R.raw.nci_intro).use { afd ->
                                        m.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                                    }
                                    m.setSurface(surface)
                                    m.setVolume(0f, 0f)
                                    m.isLooping = false
                                    m.setOnVideoSizeChangedListener { _, vw, vh -> centerCrop(this@apply, vw, vh, width, height) }
                                    m.setOnCompletionListener { done = true }
                                    m.setOnErrorListener { _, _, _ -> done = true; true }
                                    m.setOnPreparedListener { p ->
                                        centerCrop(this@apply, p.videoWidth, p.videoHeight, width, height)
                                        p.start()
                                        startedAt = System.currentTimeMillis()
                                    }
                                }
                            }.getOrNull()
                            if (mp == null) { done = true; return }
                            player = mp
                            runCatching { mp.prepareAsync() }.onFailure { done = true }
                        }
                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                            player?.let { centerCrop(this@apply, it.videoWidth, it.videoHeight, w, h) }
                        }
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { runCatching { player?.release() }; player = null; return true }
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                    }
                }
            },
        )
        Text(
            "Toca para saltar", color = Nci.Subtle.copy(alpha = 0.55f), fontSize = 11.sp, letterSpacing = 1.sp,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 22.dp),
        )
    }
}

private const val INTRO_MS = 6_000L

private fun centerCrop(v: TextureView, vw: Int, vh: Int, w: Int, h: Int) {
    if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return
    // Vertical (teléfono): recorte centrado que llena la pantalla. Horizontal o tableta ancha: se ajusta
    // entero (el fondo del video es el mismo negro de la app, así que no se ven bandas).
    val crop = h.toFloat() / w >= 1.3f
    val scale = if (crop) maxOf(w.toFloat() / vw, h.toFloat() / vh) else minOf(w.toFloat() / vw, h.toFloat() / vh)
    val m = Matrix()
    m.setScale(vw * scale / w, vh * scale / h, w / 2f, h / 2f)
    v.setTransform(m)
}
