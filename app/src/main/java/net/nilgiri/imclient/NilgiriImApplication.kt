package net.nilgiri.imclient

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import net.nilgiri.imclient.push.PushNotifications
import net.nilgiri.imclient.push.PushRegistration
import net.nilgiri.imclient.session.ImSessionManager

/**
 * Owns the single [ImSessionManager] for the process, like the iOS app's
 * `@StateObject IMSession`. The session outlives activity recreation so a
 * rotation or theme change never drops the live stream.
 *
 * The process lifecycle stands in for the iOS scene phase: ON_STOP parks
 * (`POST /park {parked:true}`), ON_START unparks, catches up through
 * `/since`, and reopens the stream. ProcessLifecycleOwner delays ON_STOP
 * briefly, so a rotation is not a background trip.
 */
class NilgiriImApplication : Application() {
    val sessionManager: ImSessionManager by lazy { ImSessionManager(this) }

    /**
     * True once this process has put up the launch splash (or decided not
     * to). Lives here, not in the activity or its composition, so a new
     * activity in the same process (Back then the launcher icon, a trip to
     * the background, rotation, recreation) never replays the cover.
     */
    var launchSplashHandled = false
        private set

    /** Claims the launch splash for this process: true only on the first call. */
    fun claimLaunchSplash(): Boolean {
        if (launchSplashHandled) return false
        launchSplashHandled = true
        return true
    }

    override fun onCreate() {
        super.onCreate()
        PushNotifications.createChannel(this)
        // FCM token (no-op without google-services.json). Bound to every held
        // character once signed in; login also carries it.
        PushRegistration.fetch(this) { token -> sessionManager.onPushToken(token) }
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    sessionManager.onForeground()
                }

                override fun onStop(owner: LifecycleOwner) {
                    sessionManager.onBackground()
                }
            },
        )
    }
}
