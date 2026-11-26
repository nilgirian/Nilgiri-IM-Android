package net.nilgiri.imclient

import android.app.Application
import net.nilgiri.imclient.session.ImSessionManager

/**
 * Owns the single [ImSessionManager] for the process, like the iOS app's
 * `@StateObject IMSession`. The session outlives activity recreation so a
 * rotation or theme change never drops the live stream.
 */
class NilgiriImApplication : Application() {
    val sessionManager: ImSessionManager by lazy { ImSessionManager(this) }
}
