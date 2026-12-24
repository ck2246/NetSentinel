package com.kai.netsentinel

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.kai.netsentinel.core.SentinelRuntime
import com.kai.netsentinel.service.SentinelService
import com.kai.netsentinel.ui.HomeScreen
import com.kai.netsentinel.ui.SentinelTheme

class MainActivity : ComponentActivity() {
    private lateinit var runtime: SentinelRuntime

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        runtime = (application as SentinelApp).runtime
        runCatching { SentinelService.start(this) }
        setContent {
            SentinelTheme {
                HomeScreen(runtime)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::runtime.isInitialized) {
            runtime.refreshAppsNow()
            runtime.refreshOverlayPermission()
        }
    }
}
