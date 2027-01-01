package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.multiai.app.MultiAiApplication
import com.multiai.app.XiaoApiProApp
import com.multiai.core.designsystem.components.TapSparkleOverlay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val appContainer = (application as MultiAiApplication).container
        setContent {
            TapSparkleOverlay {
                XiaoApiProApp(container = appContainer)
            }
        }
    }
}
