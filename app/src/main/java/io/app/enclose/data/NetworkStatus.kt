package io.app.enclose.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the device has a network that reaches the internet, as a flow.
 *
 * For lookups that would otherwise find out the slow way — two 15-second
 * timeouts — and for retrying the moment a connection comes back rather than
 * on the next screen visit. [onRestored] runs before [online] turns true, so
 * anything collecting [online] already sees failures forgiven.
 */
class NetworkStatus(context: Context, private val onRestored: () -> Unit = {}) {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val _online = MutableStateFlow(isConnectedNow())
    val online: StateFlow<Boolean> = _online.asStateFlow()

    init {
        connectivity?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    update(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                }

                override fun onLost(network: Network) = update(false)
            },
        )
    }

    private fun update(connected: Boolean) {
        if (connected && !_online.value) onRestored()
        _online.value = connected
    }

    private fun isConnectedNow(): Boolean {
        val caps = connectivity?.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
