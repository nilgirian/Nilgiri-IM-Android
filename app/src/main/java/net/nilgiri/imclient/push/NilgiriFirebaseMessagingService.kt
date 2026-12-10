package net.nilgiri.imclient.push

import android.os.Handler
import android.os.Looper
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import net.nilgiri.imclient.NilgiriImApplication

/**
 * FCM entry points (registered in the manifest, `exported="false"`).
 * Only reached when `google-services.json` configured Firebase for the build.
 *
 * Firebase calls both methods on a worker thread; the session manager lives
 * on the main thread, so the work is handed there.
 */
class NilgiriFirebaseMessagingService : FirebaseMessagingService() {
    private val main = Handler(Looper.getMainLooper())

    // firebase-messaging 25.1 deprecates the FCM-token API in favour of
    // Installation-ID registration (onRegistered / register). The IM server
    // sends to FCM registration tokens, so this stays until the server can
    // target an FID (Android #2).
    @Deprecated("FCM registration tokens; see onRegistered once the IM server targets FIDs.")
    override fun onNewToken(token: String) {
        PushRegistration.remember(token)
        val app = application as? NilgiriImApplication ?: return
        main.post { app.sessionManager.onPushToken(token) }
    }

    /**
     * A push while the app runs (any data-carrying push, or a notification
     * push in the foreground). Shown unless that character is the one on
     * screen with the app in front, which already displays the line.
     */
    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val notification = message.notification
        val character = data[PushNotifications.EXTRA_CHARACTER]?.takeIf { it.isNotBlank() }
            ?: notification?.title?.takeIf { it.isNotBlank() }
        val title = notification?.title?.takeIf { it.isNotBlank() } ?: character ?: return
        val body = notification?.body ?: data["body"] ?: return
        val sessionId = data[PushNotifications.EXTRA_SESSION_ID]
        val kind = data[PushNotifications.EXTRA_KIND]
        val app = application as? NilgiriImApplication ?: return
        main.post {
            if (app.sessionManager.isShowing(character)) return@post
            PushNotifications.post(app, title, body, character, sessionId, kind)
        }
    }
}
