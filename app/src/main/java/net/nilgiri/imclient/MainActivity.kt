package net.nilgiri.imclient

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import net.nilgiri.imclient.push.PushNotifications

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = false
        val session = (application as NilgiriImApplication).sessionManager
        // Launch resume (GET /since, then unpark). Runs once per process.
        session.restoreOnLaunch()
        // Opened from a push: OS-drawn FCM notifications put the data keys
        // here as string extras, and ours carry the same ones.
        if (savedInstanceState == null) openNotificationTarget(intent)
        // Splash only on a cold launch: the first activity of a fresh process,
        // and not a task the system restores after reclaiming the process
        // while the app sat in the background (savedInstanceState is set then).
        val app = application as NilgiriImApplication
        val showLaunchSplash = app.claimLaunchSplash() && savedInstanceState == null
        setContent {
            // Dark system-bar icons only while the white launch cover is up.
            NilgiriImApp(session, showLaunchSplash) { light ->
                bars.isAppearanceLightStatusBars = light
                bars.isAppearanceLightNavigationBars = light
            }
        }
    }

    /** singleTask: a tap while the app is open arrives here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openNotificationTarget(intent)
    }

    private fun openNotificationTarget(intent: Intent?) {
        val character = intent?.getStringExtra(PushNotifications.EXTRA_CHARACTER)
        if (character.isNullOrBlank()) return
        // Consumed: a later recreation must not switch again.
        intent?.removeExtra(PushNotifications.EXTRA_CHARACTER)
        (application as NilgiriImApplication).sessionManager.openFromNotification(character)
    }
}
