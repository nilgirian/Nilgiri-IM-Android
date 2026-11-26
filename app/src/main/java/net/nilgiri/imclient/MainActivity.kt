package net.nilgiri.imclient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = false
        val session = (application as NilgiriImApplication).sessionManager
        // Launch resume (GET /since, then unpark). Runs once per process.
        session.restoreOnLaunch()
        setContent {
            NilgiriImApp(session)
        }
    }
}
