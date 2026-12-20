package com.bigrocket.service

import android.content.Context

/**
 * Persists [XrayTuning]. SharedPreferences and synchronous on purpose, for the same reason
 * [XrayConfigStore] is: the Service must be able to read it from its own coroutine, with no
 * async window in which a default is visible to one reader and the stored value to another.
 *
 * A missing key means "use the default", so an app upgraded from a version that predates
 * this store starts on [XrayTuning]'s defaults (the v2rayNG-parity profile) instead of an
 * empty tuning that would generate a config with no DNS at all.
 */
object XrayTuningStore {
    private const val PREFS = "bigrocket_xray_tuning"
    private const val KEY_DNS_URL = "dns_url"
    private const val KEY_DNS_FALLBACK = "dns_url_fallback"
    private const val KEY_BLOCK_UDP = "block_udp"
    private const val KEY_ROUTE_PRIVATE = "route_private_direct"
    private const val KEY_SNIFF = "sniff_destination"

    fun read(context: Context): XrayTuning {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val defaults = XrayTuning()
        return XrayTuning(
            dnsUrl = prefs.getString(KEY_DNS_URL, null) ?: defaults.dnsUrl,
            fallbackDnsUrl = if (prefs.contains(KEY_DNS_FALLBACK)) {
                prefs.getString(KEY_DNS_FALLBACK, null)
            } else {
                defaults.fallbackDnsUrl
            },
            blockUdp = prefs.getBoolean(KEY_BLOCK_UDP, defaults.blockUdp),
            routePrivateDirectly = prefs.getBoolean(KEY_ROUTE_PRIVATE, defaults.routePrivateDirectly),
            sniffDestination = prefs.getBoolean(KEY_SNIFF, defaults.sniffDestination),
        ).normalized()
    }

    fun save(context: Context, tuning: XrayTuning) {
        val clean = tuning.normalized()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_DNS_URL, clean.dnsUrl)
            .putString(KEY_DNS_FALLBACK, clean.fallbackDnsUrl ?: "")
            .putBoolean(KEY_BLOCK_UDP, clean.blockUdp)
            .putBoolean(KEY_ROUTE_PRIVATE, clean.routePrivateDirectly)
            .putBoolean(KEY_SNIFF, clean.sniffDestination)
            .apply()
    }

    /** Drops every stored value; the next [read] returns [XrayTuning]'s defaults. */
    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
