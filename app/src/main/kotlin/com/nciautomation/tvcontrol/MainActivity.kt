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
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.nciautomation.tvcontrol.ui.MainViewModel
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            NciTheme {
                val screen by vm.screen.collectAsState()
                val saved by vm.saved.collectAsState()
                val msg by vm.message.collectAsState()
                BackHandler(enabled = screen is Screen.Remote) { vm.back() }
                AmbientBackground(Modifier.fillMaxSize()) {
                    when (val s = screen) {
                        Screen.Devices -> DevicesScreen(vm)
                        is Screen.Remote -> RemoteScreen(vm, saved.firstOrNull { it.id == s.tvId })
                    }
                    msg?.let { m ->
                        LaunchedEffect(m) { delay(3500); vm.consumeMessage() }
                        Box(
                            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp).fillMaxWidth()
                                .glass(RoundedCornerShape(18.dp), strong = true)
                                .clickable { vm.consumeMessage() }.padding(16.dp),
                        ) { Text(m, color = Nci.Pearl) }
                    }
                }
            }
        }
    }
}
