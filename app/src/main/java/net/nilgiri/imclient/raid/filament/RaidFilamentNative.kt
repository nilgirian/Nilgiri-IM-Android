package net.nilgiri.imclient.raid.filament

import com.google.android.filament.Filament
import com.google.android.filament.utils.Utils

/**
 * Loads `libfilament-jni.so` and `libfilament-utils-jni.so` before any Filament
 * JNI object is constructed. [Filament.init] is a no-op method; the actual
 * `System.loadLibrary("filament-jni")` runs from Filament's static initializer,
 * which [Filament.init] triggers. [Utils.init] loads the utils library after that.
 */
object RaidFilamentNative {
    @Volatile
    private var loaded = false

    @Synchronized
    fun ensureLoaded() {
        if (loaded) return
        Filament.init()
        Utils.init()
        loaded = true
    }
}
