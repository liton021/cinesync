package dev.cinesync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import dev.cinesync.ui.CinesyncApp
import dev.cinesync.ui.theme.CinesyncTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CinesyncTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    CinesyncApp()
                }
            }
        }
    }
}
