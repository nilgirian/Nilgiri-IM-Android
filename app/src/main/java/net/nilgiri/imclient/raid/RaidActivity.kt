package net.nilgiri.imclient.raid

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import net.nilgiri.imclient.raid.filament.RaidFilamentNative
import net.nilgiri.imclient.ui.theme.NilgiriImTheme

class RaidActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RaidFilamentNative.ensureLoaded()
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insets = WindowInsetsControllerCompat(window, window.decorView)
        insets.hide(WindowInsetsCompat.Type.systemBars())
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val playerName = intent.getStringExtra(EXTRA_PLAYER).orEmpty().ifBlank { "player" }
        setContent {
            NilgiriImTheme {
                RaidScreen(playerName = playerName, onClose = { finish() })
            }
        }
    }

    override fun onDestroy() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PLAYER = "raid.player"

        fun intent(context: Context, playerName: String): Intent =
            Intent(context, RaidActivity::class.java).putExtra(EXTRA_PLAYER, playerName)
    }
}
