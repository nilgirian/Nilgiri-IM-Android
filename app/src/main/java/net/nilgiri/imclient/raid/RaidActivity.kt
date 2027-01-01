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
import net.nilgiri.imclient.data.game.RaidBannerLedger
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
        val playerName = playerNameFrom(intent)
        setContent {
            NilgiriImTheme {
                RaidScreen(
                    playerName = playerName,
                    autoLive = intent.getBooleanExtra(EXTRA_AUTO_LIVE, false),
                    wsUrl = intent.getStringExtra(EXTRA_WS_URL).orEmpty(),
                    raidId = intent.getStringExtra(EXTRA_RAID_ID).orEmpty(),
                    joinToken = intent.getStringExtra(EXTRA_JOIN_TOKEN).orEmpty(),
                    roomId = intent.getIntExtra(EXTRA_ROOM_ID, 0),
                    playerId = intent.getStringExtra(EXTRA_PLAYER_ID).orEmpty(),
                    onClose = { finish() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        // Nilgiri-Raid #26: IM banner lines are held back while the raid is on screen.
        RaidBannerLedger.shared.setRaidPresented(true)
    }

    override fun onStop() {
        RaidBannerLedger.shared.setRaidPresented(false)
        super.onStop()
    }

    override fun onDestroy() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PLAYER = "raid.player"
        const val EXTRA_PLAYER_NAME = "raid.player_name"
        const val EXTRA_WS_URL = "raid.ws_url"
        const val EXTRA_RAID_ID = "raid.raid_id"
        const val EXTRA_JOIN_TOKEN = "raid.join_token"
        const val EXTRA_ROOM_ID = "raid.room_id"
        const val EXTRA_PLAYER_ID = "raid.player_id"
        const val EXTRA_AUTO_LIVE = "raid.auto_live"

        fun intent(context: Context, playerName: String): Intent =
            Intent(context, RaidActivity::class.java)
                .putExtra(EXTRA_PLAYER, playerName)
                .putExtra(EXTRA_PLAYER_NAME, playerName)

        fun liveIntent(context: Context, launch: RaidLaunchRequest): Intent =
            Intent(context, RaidActivity::class.java)
                .putExtra(EXTRA_PLAYER, launch.playerName)
                .putExtra(EXTRA_PLAYER_NAME, launch.playerName)
                .putExtra(EXTRA_WS_URL, launch.wsUrl)
                .putExtra(EXTRA_RAID_ID, launch.raidId)
                .putExtra(EXTRA_JOIN_TOKEN, launch.joinToken)
                .putExtra(EXTRA_ROOM_ID, launch.roomId)
                .putExtra(EXTRA_PLAYER_ID, launch.playerId.orEmpty())
                .putExtra(EXTRA_AUTO_LIVE, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)

        private fun playerNameFrom(intent: Intent): String =
            intent.getStringExtra(EXTRA_PLAYER_NAME)
                ?: intent.getStringExtra(EXTRA_PLAYER)
                ?: "player"
    }
}
