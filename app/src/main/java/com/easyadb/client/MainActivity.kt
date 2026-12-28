package com.easyadb.client

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.easyadb.client.ui.EasyAdbApp
import com.easyadb.client.ui.MainViewModel
import com.easyadb.client.ui.theme.AppThemeMode
import com.easyadb.client.ui.theme.EasyAdbTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            val state by vm.state.collectAsState()
            val isPapyrus = state.themeMode == AppThemeMode.PAPYRUS

            LaunchedEffect(isPapyrus) {
                enableEdgeToEdge(
                    statusBarStyle = if (isPapyrus) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isPapyrus) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    }
                )
            }

            EasyAdbTheme(themeMode = state.themeMode) {
                EasyAdbApp(vm = vm)
            }
        }
    }
}
