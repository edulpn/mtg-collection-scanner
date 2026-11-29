package dev.edulpn.cardscanner.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.edulpn.cardscanner.domain.catalog.NetworkStatus

class AndroidNetworkStatus(context: Context) : NetworkStatus {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override fun isUnmetered(): Boolean {
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
