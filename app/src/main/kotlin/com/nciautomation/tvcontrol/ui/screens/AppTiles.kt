package com.nciautomation.tvcontrol.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nciautomation.tvcontrol.ui.i18n.Text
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

/** Logo oficial de la app (de la TV o de su ficha de Google Play); si no existe, letra sobre degradado. */
@Composable
fun AppIcon(app: TvApp, vm: MainViewModel, size: Dp, active: Boolean = false) {
    val bmp by produceState(vm.cachedIcon(app), app.id, app.iconUrl) { if (value == null) value = vm.icon(app) }
    val shape = RoundedCornerShape(size * 0.26f)
    Box(
        Modifier.size(size).clip(shape).background(Color(0xFF11161F))
            .border(if (active) 2.dp else 1.dp, if (active) Nci.AuroraBrush else Brush.linearGradient(listOf(Nci.Line, Nci.Line)), shape),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(bmp, animationSpec = tween(220), label = "icon") { b: ImageBitmap? ->
            if (b != null) {
                Image(b, contentDescription = app.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                val hue = (app.title.hashCode().toUInt() % 360u).toFloat()
                Box(
                    Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.hsv(hue, 0.55f, 0.92f), Color.hsv((hue + 40f) % 360f, 0.7f, 0.55f)))),
                    contentAlignment = Alignment.Center,
                ) { Text(app.title.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp) }
            }
        }
    }
}

@Composable
fun AppTile(app: TvApp, vm: MainViewModel, active: Boolean, favorite: Boolean, modifier: Modifier = Modifier, onLongClick: () -> Unit) {
    Column(
        modifier.tap({ vm.launch(app) }, onLongClick = onLongClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box {
            AppIcon(app, vm, 66.dp, active)
            if (favorite) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-5).dp).size(20.dp).clip(CircleShape).background(Nci.Oled).padding(3.dp),
            ) { NciIconView(NciIcon.Star, Nci.Warn, size = 14.dp) }
            if (active) Box(Modifier.align(Alignment.BottomCenter).offset(y = 5.dp).size(width = 18.dp, height = 4.dp).clip(RoundedCornerShape(50)).background(Nci.AuroraBrush))
        }
        Text(app.title, color = if (active) Nci.Ice else Nci.Pearl, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
