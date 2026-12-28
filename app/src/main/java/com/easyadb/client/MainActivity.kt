package com.easyadb.client

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.easyadb.client.ui.EasyAdbApp
import com.easyadb.client.ui.theme.EasyAdbTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EasyAdbTheme {
                EasyAdbApp()
            }
        }
    }
}
