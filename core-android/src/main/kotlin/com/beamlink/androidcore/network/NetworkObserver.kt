package com.kdeonline.androidcore.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

class NetworkObserver(
    context: Context,
    private val onAvailable: () -> Unit
) {
    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            onAvailable()
        }
    }

    fun start() {
        if (registered || manager == null) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            manager?.registerNetworkCallback(request, callback)
            registered = true
        }
    }

    fun stop() {
        if (!registered || manager == null) return
        runCatching { manager?.unregisterNetworkCallback(callback) }
        registered = false
    }
}

