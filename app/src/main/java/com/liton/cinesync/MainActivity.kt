package com.liton.cinesync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import com.liton.cinesync.ui.CinesyncApp
import com.liton.cinesync.ui.theme.CinesyncTheme
import com.liton.cinesync.ui.theme.Ink

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false
        setContent {
            CinesyncTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
                    CinesyncApp()
                }
            }
        }
    }
}
