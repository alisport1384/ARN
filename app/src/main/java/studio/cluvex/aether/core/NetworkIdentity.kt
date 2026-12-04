package studio.cluvex.aether.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import java.security.MessageDigest

/**
 * Stable, zero-permission privacy-preserving key for the active physical network (Aether 1.7.0).
 *
 * BigRocket-specific hardening: while `BigRocketVpnService` has its TUN interface up,
 * `ConnectivityManager.activeNetwork` can report `TRANSPORT_VPN`. [physicalNetwork]
 * resolves the underlying `NET_CAPABILITY_NOT_VPN` bearer first so Wi-Fi and cellular
 * links never collapse into a single `"vpn|..."` cache key and [onMobileData] remains
 * accurate across reconnects.
 */
object NetworkIdentity {

    const val UNKNOWN = "none"

    fun key(context: Context): String {
        val raw = runCatching { describe(context) }.getOrNull()
        if (raw.isNullOrBlank()) return UNKNOWN
        return hash(raw)
    }

    fun onMobileData(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = physicalNetwork(cm) ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    /** Returns the active non-VPN physical network, falling back cleanly if none is distinct. */
    @Suppress("DEPRECATION")
    fun physicalNetwork(cm: ConnectivityManager): Network? {
        val active = cm.activeNetwork
        val activeCaps = active?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        if (active != null && activeCaps != null &&
            activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        ) {
            return active
        }
        val candidates = runCatching { cm.allNetworks.toList() }.getOrDefault(emptyList())
        var cellularFallback: Network? = null
        for (net in candidates) {
            val caps = runCatching { cm.getNetworkCapabilities(net) }.getOrNull() ?: continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) {
                return net
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && cellularFallback == null) {
                cellularFallback = net
            }
        }
        return cellularFallback ?: active
    }

    private fun describe(context: Context): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = physicalNetwork(cm) ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        ) {
            return cellular(context)
        }
        return local(caps, cm.getLinkProperties(network))
    }

    private fun cellular(context: Context): String {
        val tm = context.getSystemService(TelephonyManager::class.java)
        val dataTm = runCatching {
            val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                SubscriptionManager.getActiveDataSubscriptionId()
            } else {
                SubscriptionManager.getDefaultDataSubscriptionId()
            }
            if (id != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                tm?.createForSubscriptionId(id)
            } else {
                null
            }
        }.getOrNull() ?: tm
        val operator = dataTm?.simOperator?.takeIf { it.isNotBlank() } ?: "sim?"
        return "cell|$operator"
    }

    private fun local(caps: NetworkCapabilities, lp: LinkProperties?): String {
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        val dns = lp?.dnsServers?.mapNotNull { it.hostAddress }?.sorted()?.joinToString(",").orEmpty()
        val domains = lp?.domains.orEmpty()
        val gateway = lp?.routes
            ?.firstOrNull { it.isDefaultRoute }
            ?.gateway
            ?.hostAddress
            .orEmpty()
        if (dns.isEmpty() && domains.isEmpty() && gateway.isEmpty()) return "$kind|bare"
        return "$kind|$gateway|$dns|$domains"
    }

    internal fun hash(raw: String): String = runCatching {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        digest.take(6).joinToString("") { "%02x".format(it) }
    }.getOrElse { UNKNOWN }
}
