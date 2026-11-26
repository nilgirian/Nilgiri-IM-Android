package net.nilgiri.imclient

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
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

    override fun onCreate() {
        super.onCreate()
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
