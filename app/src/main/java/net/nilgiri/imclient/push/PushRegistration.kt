package net.nilgiri.imclient.push

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging

/**
 * The FCM registration token for this install, port of iOS `PushRegistration`.
 *
 * Firebase is optional at build time: without `app/google-services.json` the
 * Google services plugin is not applied, no [FirebaseApp] is initialised, and
 * every call here quietly does nothing, so the app runs without push.
 */
object PushRegistration {
    /** `platform` value sent with `/device` and login (imserver PR #204). */
    const val PLATFORM = "fcm"

    @Volatile
    private var token: String? = null

    /** The token already delivered to this process, if any. */
    fun currentToken(): String? = token?.takeIf { it.isNotEmpty() }

    /** Firebase was configured from `google-services.json` for this build. */
    fun available(context: Context): Boolean =
        runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)

    /**
     * Asks Firebase for the current token. [onToken] runs on the main thread
     * with a non-empty token; failures and a missing Firebase setup are silent.
     */
    fun fetch(context: Context, onToken: (String) -> Unit) {
        if (!available(context)) return
        runCatching {
            // Deprecated with onNewToken in firebase-messaging 25.1 (Android #2):
            // the IM server still targets FCM registration tokens, not FIDs.
            @Suppress("DEPRECATION")
            val pending = FirebaseMessaging.getInstance().token
            pending.addOnCompleteListener { task ->
                val fresh = if (task.isSuccessful) runCatching { task.result }.getOrNull() else null
                if (!fresh.isNullOrEmpty()) {
                    remember(fresh)
                    onToken(fresh)
                }
            }
        }
    }

    /** `onNewToken` from [NilgiriFirebaseMessagingService], or a successful [fetch]. */
    fun remember(fresh: String) {
        if (fresh.isNotEmpty()) token = fresh
    }
}
