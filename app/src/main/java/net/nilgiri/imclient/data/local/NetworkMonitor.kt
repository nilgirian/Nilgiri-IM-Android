package net.nilgiri.imclient.data.local

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Whether the device has a network at all. iOS keeps "no network"
 * (`URLError.notConnectedToInternet`) out of the outage dialog; Android
 * reports both cases as `UnknownHostException`, so this tells them apart.
 */
class NetworkMonitor(context: Context) {
    private val connectivity =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    fun isOnline(): Boolean {
        val cm = connectivity ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
