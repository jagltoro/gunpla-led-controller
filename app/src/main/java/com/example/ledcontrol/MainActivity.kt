package com.example.ledcontrol

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val model = remember { AppModel(context.applicationContext as Application, scope) }
            DisposableEffect(Unit) {
                onDispose {
                    model.ble.stopScan()
                    model.ble.closeAll()
                }
            }
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF19C37D),
                    onPrimary = Color(0xFF00200F),
                    primaryContainer = Color(0xFF0E4D36),
                    onPrimaryContainer = Color(0xFFB8F5DA),
                    secondary = Color(0xFF7FB7FF),
                    background = Color(0xFF0D0F13),
                    onBackground = Color(0xFFE8EAED),
                    surface = Color(0xFF15181D),
                    onSurface = Color(0xFFE8EAED),
                    surfaceVariant = Color(0xFF1E222A),
                    onSurfaceVariant = Color(0xFFAAB0BA),
                    outline = Color(0xFF3A404B)
                )
            ) {
                AppRoot(model)
            }
        }
    }
}
