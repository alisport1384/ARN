package studio.cluvex.aether.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import studio.cluvex.aether.model.ConnectionProfile
import studio.cluvex.aether.model.CoreLogLevel
import studio.cluvex.aether.model.EndpointMode
import studio.cluvex.aether.model.GoolMode
import studio.cluvex.aether.model.IpVersion
import studio.cluvex.aether.model.Noize
import studio.cluvex.aether.model.Protocol
import studio.cluvex.aether.model.ScanMode
import studio.cluvex.aether.model.SplitMode
import studio.cluvex.aether.model.TeamAuth
import studio.cluvex.aether.model.Tls24Options

private val Context.dataStore by preferencesDataStore(name = "aether_profile")

/** Persists the user's [ConnectionProfile] across restarts. */
class ProfileStore(private val context: Context) {

    private val secrets = SecretStore(context.applicationContext)

    private object Keys {
        val protocol = stringPreferencesKey("protocol")
        val goolMode = stringPreferencesKey("gool_mode")
        val scan = stringPreferencesKey("scan_mode")
        val ip = stringPreferencesKey("ip_version")
        val quick = booleanPreferencesKey("quick_reconnect")
        val fastEndpointOnly = booleanPreferencesKey("fast_endpoint_only")
        val h2 = booleanPreferencesKey("masque_http2")
        val share = booleanPreferencesKey("lan_share")
        val noize = stringPreferencesKey("noize")
        val endpoint = stringPreferencesKey("endpoint_mode")
        val peer = stringPreferencesKey("manual_peer")
        val range = stringPreferencesKey("manual_range")
        val keepalive = intPreferencesKey("keepalive")
        val fragment = booleanPreferencesKey("fragment")
        val ech = booleanPreferencesKey("ech")
        val echConfig = stringPreferencesKey("ech_config")
        val mtu = intPreferencesKey("mtu")
        val proxy = booleanPreferencesKey("proxy_mode")
        val split = stringPreferencesKey("split_mode")
        val splitApps = stringPreferencesKey("split_apps")
        val dns = stringPreferencesKey("dns_servers")
        val team = stringPreferencesKey("team")
        val teamAuth = stringPreferencesKey("team_auth")
        val accessId = stringPreferencesKey("access_client_id")
        val accessSecretLegacy = stringPreferencesKey("access_client_secret")
        val accessEmail = stringPreferencesKey("access_email")
        val accessTokenLegacy = stringPreferencesKey("access_token")
        val gateway = booleanPreferencesKey("gateway")
        val routeBlock = stringPreferencesKey("route_block")
        val routeDirect = stringPreferencesKey("route_direct")
        val killSwitch = booleanPreferencesKey("kill_switch")
        val strictKillSwitch = booleanPreferencesKey("strict_kill_switch")
        val ipv6Leak = booleanPreferencesKey("ipv6_leak_protection")
        val smartReconnect = booleanPreferencesKey("smart_reconnect")
        val reconnectRetryLimit = intPreferencesKey("reconnect_retry_limit")
        val fragmentSize = stringPreferencesKey("fragment_size")
        val fragmentDelay = stringPreferencesKey("fragment_delay")
        val noDataCheck = booleanPreferencesKey("no_data_check")
        val tlsGroups = stringPreferencesKey("tls_groups")
        val tlsVerify = booleanPreferencesKey("tls_verify")
        val apiAddress = stringPreferencesKey("api_address")
        val tlsCiphers = stringPreferencesKey("tls_ciphers")
        val disableGrease = booleanPreferencesKey("disable_grease")
        val validateSecs = intPreferencesKey("validate_secs")
        val reconnectSecs = intPreferencesKey("reconnect_secs")
        val noProfileRetry = booleanPreferencesKey("no_profile_retry")
        val coreLogLevel = stringPreferencesKey("core_log_level")
        val blockedApps = stringPreferencesKey("blocked_apps")
        val upstreamProxy = stringPreferencesKey("upstream_proxy")
        val routeSniff = booleanPreferencesKey("route_sniff")
        val routeSniffMs = intPreferencesKey("route_sniff_ms")
        val autoReprovision = booleanPreferencesKey("auto_reprovision")

        // Core 2.4.0 Tls24Options
        val masqueSni = stringPreferencesKey("tls24_masque_sni")
        val apiSni = stringPreferencesKey("tls24_api_sni")
        val apiHost = stringPreferencesKey("tls24_api_host")
        val tls13Ciphers = stringPreferencesKey("tls24_tls13_ciphers")
        val tlsKeyShares = stringPreferencesKey("tls24_tls_key_shares")
        val tlsSigalgs = stringPreferencesKey("tls24_tls_sigalgs")
        val tlsCertCompression = stringPreferencesKey("tls24_tls_cert_compression")
        val tlsAlps = stringPreferencesKey("tls24_tls_alps")
        val tlsTrustAnchors = stringPreferencesKey("tls24_tls_trust_anchors")
        val tlsServerPadding = intPreferencesKey("tls24_tls_server_padding")
        val enableGreaseSigalgs = booleanPreferencesKey("tls24_enable_grease_sigalgs")
        val enableEchGrease = booleanPreferencesKey("tls24_enable_ech_grease")
        val disableOcspStapling = booleanPreferencesKey("tls24_disable_ocsp_stapling")
        val disableSct = booleanPreferencesKey("tls24_disable_sct")
        val disableSessionTicket = booleanPreferencesKey("tls24_disable_session_ticket")
        val disableExtensionPermutation = booleanPreferencesKey("tls24_disable_extension_permutation")
    }

    val profile: Flow<ConnectionProfile> = context.dataStore.data.map { prefs ->
        val legacySecret = prefs[Keys.accessSecretLegacy].orEmpty()
        val legacyToken = prefs[Keys.accessTokenLegacy].orEmpty()
        if (legacySecret.isNotEmpty() || legacyToken.isNotEmpty()) {
            if (legacySecret.isNotEmpty() && secrets.read(SecretStore.ACCESS_SECRET).isEmpty()) {
                secrets.write(SecretStore.ACCESS_SECRET, legacySecret)
            }
            if (legacyToken.isNotEmpty() && secrets.read(SecretStore.ACCESS_TOKEN).isEmpty()) {
                secrets.write(SecretStore.ACCESS_TOKEN, legacyToken)
            }
            runCatching {
                context.dataStore.edit {
                    it.remove(Keys.accessSecretLegacy)
                    it.remove(Keys.accessTokenLegacy)
                }
            }
        }

        ConnectionProfile(
            protocol = prefs[Keys.protocol]
                ?.let { runCatching { Protocol.valueOf(it) }.getOrNull() }
                ?: Protocol.AUTO,
            goolMode = prefs[Keys.goolMode]
                ?.let { runCatching { GoolMode.valueOf(it) }.getOrNull() }
                ?: GoolMode.MODERN,
            scanMode = prefs[Keys.scan]
                ?.let { runCatching { ScanMode.valueOf(it) }.getOrNull() }
                ?: ScanMode.BALANCED,
            ipVersion = prefs[Keys.ip]
                ?.let { runCatching { IpVersion.valueOf(it) }.getOrNull() }
                ?: IpVersion.V4,
            quickReconnect = prefs[Keys.quick] ?: true,
            fastEndpointOnly = prefs[Keys.fastEndpointOnly] ?: false,
            masqueHttp2 = prefs[Keys.h2] ?: false,
            lanShare = prefs[Keys.share] ?: false,
            noize = prefs[Keys.noize]
                ?.let { runCatching { Noize.valueOf(it) }.getOrNull() }
                ?: Noize.OFF,
            endpointMode = prefs[Keys.endpoint]
                ?.let { runCatching { EndpointMode.valueOf(it) }.getOrNull() }
                ?: EndpointMode.AUTO,
            manualPeer = prefs[Keys.peer] ?: "",
            manualRange = prefs[Keys.range] ?: "",
            keepalive = prefs[Keys.keepalive] ?: 0,
            fragment = prefs[Keys.fragment] ?: false,
            ech = prefs[Keys.ech] ?: false,
            echConfig = prefs[Keys.echConfig] ?: "",
            mtu = prefs[Keys.mtu] ?: ConnectionProfile.DEFAULT_MTU,
            proxyMode = prefs[Keys.proxy] ?: false,
            splitMode = prefs[Keys.split]
                ?.let { runCatching { SplitMode.valueOf(it) }.getOrNull() }
                ?: SplitMode.OFF,
            splitApps = prefs[Keys.splitApps]
                ?.split(',')
                ?.filter { it.isNotBlank() }
                ?.toSet()
                ?: emptySet(),
            dnsServers = prefs[Keys.dns] ?: "",
            team = prefs[Keys.team] ?: "",
            teamAuth = prefs[Keys.teamAuth]
                ?.let { runCatching { TeamAuth.valueOf(it) }.getOrNull() }
                ?: TeamAuth.OFF,
            accessClientId = prefs[Keys.accessId] ?: "",
            accessClientSecret = secrets.read(SecretStore.ACCESS_SECRET).ifEmpty { legacySecret },
            accessEmail = prefs[Keys.accessEmail] ?: "",
            accessToken = secrets.read(SecretStore.ACCESS_TOKEN).ifEmpty { legacyToken },
            gateway = prefs[Keys.gateway] ?: false,
            routeBlock = prefs[Keys.routeBlock] ?: "",
            routeDirect = prefs[Keys.routeDirect] ?: "",
            killSwitch = prefs[Keys.killSwitch] ?: true,
            strictKillSwitch = prefs[Keys.strictKillSwitch] ?: false,
            ipv6LeakProtection = prefs[Keys.ipv6Leak] ?: true,
            smartReconnect = prefs[Keys.smartReconnect] ?: true,
            reconnectRetryLimit = prefs[Keys.reconnectRetryLimit] ?: 0,
            fragmentSize = prefs[Keys.fragmentSize] ?: "",
            fragmentDelay = prefs[Keys.fragmentDelay] ?: "",
            noDataCheck = prefs[Keys.noDataCheck] ?: false,
            tlsGroups = prefs[Keys.tlsGroups] ?: "",
            tlsVerify = prefs[Keys.tlsVerify] ?: false,
            apiAddress = prefs[Keys.apiAddress] ?: "",
            tlsCiphers = prefs[Keys.tlsCiphers] ?: "",
            disableGrease = prefs[Keys.disableGrease] ?: false,
            validateSecs = prefs[Keys.validateSecs] ?: 0,
            reconnectSecs = prefs[Keys.reconnectSecs] ?: 0,
            noProfileRetry = prefs[Keys.noProfileRetry] ?: false,
            coreLogLevel = prefs[Keys.coreLogLevel]
                ?.let { runCatching { CoreLogLevel.valueOf(it) }.getOrNull() }
                ?: CoreLogLevel.WARN,
            blockedApps = prefs[Keys.blockedApps]
                ?.split(',')
                ?.filter { it.isNotBlank() }
                ?.toSet()
                ?: emptySet(),
            upstreamProxy = prefs[Keys.upstreamProxy] ?: "",
            routeSniff = prefs[Keys.routeSniff] ?: true,
            routeSniffMs = prefs[Keys.routeSniffMs] ?: 0,
            autoReprovision = prefs[Keys.autoReprovision] ?: true,
            tls24 = Tls24Options(
                masqueSni = prefs[Keys.masqueSni] ?: "",
                apiSni = prefs[Keys.apiSni] ?: "",
                apiHost = prefs[Keys.apiHost] ?: "",
                tls13Ciphers = prefs[Keys.tls13Ciphers] ?: "",
                tlsKeyShares = prefs[Keys.tlsKeyShares] ?: "",
                tlsSigalgs = prefs[Keys.tlsSigalgs] ?: "",
                tlsCertCompression = prefs[Keys.tlsCertCompression] ?: "",
                tlsAlps = prefs[Keys.tlsAlps] ?: "",
                tlsTrustAnchors = prefs[Keys.tlsTrustAnchors] ?: "",
                tlsServerPadding = prefs[Keys.tlsServerPadding] ?: -1,
                enableGreaseSigalgs = prefs[Keys.enableGreaseSigalgs] ?: false,
                enableEchGrease = prefs[Keys.enableEchGrease] ?: false,
                disableOcspStapling = prefs[Keys.disableOcspStapling] ?: false,
                disableSct = prefs[Keys.disableSct] ?: false,
                disableSessionTicket = prefs[Keys.disableSessionTicket] ?: false,
                disableExtensionPermutation = prefs[Keys.disableExtensionPermutation] ?: false,
            ),
        )
    }

    suspend fun save(profile: ConnectionProfile) {
        context.dataStore.edit { prefs ->
            prefs[Keys.protocol] = profile.protocol.name
            prefs[Keys.goolMode] = profile.goolMode.name
            prefs[Keys.scan] = profile.scanMode.name
            prefs[Keys.ip] = profile.ipVersion.name
            prefs[Keys.quick] = profile.quickReconnect
            prefs[Keys.fastEndpointOnly] = profile.fastEndpointOnly
            prefs[Keys.h2] = profile.masqueHttp2
            prefs[Keys.share] = profile.lanShare
            prefs[Keys.noize] = profile.noize.name
            prefs[Keys.endpoint] = profile.endpointMode.name
            prefs[Keys.peer] = profile.manualPeer
            prefs[Keys.range] = profile.manualRange
            prefs[Keys.keepalive] = profile.keepalive
            prefs[Keys.fragment] = profile.fragment
            prefs[Keys.ech] = profile.ech
            prefs[Keys.echConfig] = profile.echConfig
            prefs[Keys.mtu] = profile.mtu
            prefs[Keys.proxy] = profile.proxyMode
            prefs[Keys.split] = profile.splitMode.name
            prefs[Keys.splitApps] = profile.splitApps.joinToString(",")
            prefs[Keys.dns] = profile.dnsServers
            prefs[Keys.team] = profile.team
            prefs[Keys.teamAuth] = profile.teamAuth.name
            prefs[Keys.accessId] = profile.accessClientId
            prefs[Keys.accessEmail] = profile.accessEmail
            prefs[Keys.gateway] = profile.gateway
            prefs[Keys.routeBlock] = profile.routeBlock
            prefs[Keys.routeDirect] = profile.routeDirect
            prefs[Keys.killSwitch] = profile.killSwitch
            prefs[Keys.strictKillSwitch] = profile.strictKillSwitch
            prefs[Keys.ipv6Leak] = profile.ipv6LeakProtection
            prefs[Keys.smartReconnect] = profile.smartReconnect
            prefs[Keys.reconnectRetryLimit] = profile.reconnectRetryLimit
            prefs[Keys.fragmentSize] = profile.fragmentSize
            prefs[Keys.fragmentDelay] = profile.fragmentDelay
            prefs[Keys.noDataCheck] = profile.noDataCheck
            prefs[Keys.tlsGroups] = profile.tlsGroups
            prefs[Keys.tlsVerify] = profile.tlsVerify
            prefs[Keys.apiAddress] = profile.apiAddress
            prefs[Keys.tlsCiphers] = profile.tlsCiphers
            prefs[Keys.disableGrease] = profile.disableGrease
            prefs[Keys.validateSecs] = profile.validateSecs
            prefs[Keys.reconnectSecs] = profile.reconnectSecs
            prefs[Keys.noProfileRetry] = profile.noProfileRetry
            prefs[Keys.coreLogLevel] = profile.coreLogLevel.name
            prefs[Keys.blockedApps] = profile.blockedApps.joinToString(",")
            prefs[Keys.upstreamProxy] = profile.upstreamProxy
            prefs[Keys.routeSniff] = profile.routeSniff
            prefs[Keys.routeSniffMs] = profile.routeSniffMs
            prefs[Keys.autoReprovision] = profile.autoReprovision

            prefs[Keys.masqueSni] = profile.tls24.masqueSni
            prefs[Keys.apiSni] = profile.tls24.apiSni
            prefs[Keys.apiHost] = profile.tls24.apiHost
            prefs[Keys.tls13Ciphers] = profile.tls24.tls13Ciphers
            prefs[Keys.tlsKeyShares] = profile.tls24.tlsKeyShares
            prefs[Keys.tlsSigalgs] = profile.tls24.tlsSigalgs
            prefs[Keys.tlsCertCompression] = profile.tls24.tlsCertCompression
            prefs[Keys.tlsAlps] = profile.tls24.tlsAlps
            prefs[Keys.tlsTrustAnchors] = profile.tls24.tlsTrustAnchors
            prefs[Keys.tlsServerPadding] = profile.tls24.tlsServerPadding
            prefs[Keys.enableGreaseSigalgs] = profile.tls24.enableGreaseSigalgs
            prefs[Keys.enableEchGrease] = profile.tls24.enableEchGrease
            prefs[Keys.disableOcspStapling] = profile.tls24.disableOcspStapling
            prefs[Keys.disableSct] = profile.tls24.disableSct
            prefs[Keys.disableSessionTicket] = profile.tls24.disableSessionTicket
            prefs[Keys.disableExtensionPermutation] = profile.tls24.disableExtensionPermutation
        }
        secrets.write(SecretStore.ACCESS_SECRET, profile.accessClientSecret)
        secrets.write(SecretStore.ACCESS_TOKEN, profile.accessToken)
    }

    /** Wipes the sealed Zero Trust secrets (used by "Reset settings"). */
    fun clearSecrets() = secrets.clear()
}
