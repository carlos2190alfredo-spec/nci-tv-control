package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nciautomation.tvcontrol.core.TvApp
import com.nciautomation.tvcontrol.ui.MainViewModel
import com.nciautomation.tvcontrol.ui.theme.Nci

/** Icono de la app tal como lo entrega la TV; si no hay, letra sobre degradado. */
@Composable
fun AppIcon(app: TvApp, vm: MainViewModel, size: Dp, active: Boolean = false) {
    val bmp by produceState<ImageBitmap?>(null, app.id, app.iconUrl) { value = vm.icon(app) }
    val shape = RoundedCornerShape(size * 0.24f)
    Box(
        Modifier.size(size).clip(shape).background(Nci.SurfaceHi)
            .border(if (active) 2.dp else 1.dp, if (active) Nci.Ice else Nci.Line, shape),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b, contentDescription = app.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(size * 0.08f))
        } else {
            val hue = (app.title.hashCode().toUInt() % 360u).toFloat()
            Box(
                Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.hsv(hue, 0.55f, 0.95f), Color.hsv((hue + 40f) % 360f, 0.7f, 0.6f)))),
                contentAlignment = Alignment.Center,
            ) { Text(app.title.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp) }
        }
    }
}

@Composable
fun AppTile(app: TvApp, vm: MainViewModel, active: Boolean, favorite: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier.tap({ vm.launch(app) }, onLongClick = { vm.toggleFavorite(app.id) }).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            AppIcon(app, vm, 64.dp, active)
            if (favorite) Text("★", color = Nci.Warn, fontSize = 14.sp, modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp))
        }
        Text(app.title, color = if (active) Nci.Ice else Nci.Pearl, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = 15.sp)
    }
}

/** Fila de accesos directos (favoritas) para la pantalla de control. */
@Composable
fun FavoritesStrip(apps: List<TvApp>, active: String?, vm: MainViewModel, modifier: Modifier = Modifier) {
    if (apps.isEmpty()) return
    Row(
        modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(horizontal = 10.dp, vertical = 8.dp)
            .then(Modifier),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        apps.take(5).forEach { a ->
            Box(Modifier.tap({ vm.launch(a) }).padding(4.dp)) { AppIcon(a, vm, 52.dp, active == a.id) }
        }
    }
}
