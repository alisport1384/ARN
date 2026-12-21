package com.bigrocket.service

import android.content.Context
import com.bigrocket.config.ConfigParseException
import com.bigrocket.config.ProtonWireGuardConfig
import com.bigrocket.config.ProtonWireGuardParser

/**
 * The optional **Proton exit**: a free Proton VPN WireGuard profile used as the exit the
 * internet sees, instead of the Aether/WARP transport or Psiphon.
 *
 * ## What it is, and what it is not
 *
 * Proton Free gives unlimited data, a user-chosen country and a real WireGuard `.conf`, which
 * is what makes it the one free exit that is both fast and location-pinned (see
 * docs/FreeExit-Options-fa.md). What it cannot be is a hop *inside* the existing chain: a
 * WireGuard tunnel is UDP to a fixed peer, and neither Aether's tunnel (TCP) nor the
 * Psiphon-style SOCKS chaining can carry it. So while Proton is armed it becomes the outer
 * transport of the device - the same role WARP plays in `direct + aether`, reached through
 * the profile the user pasted instead of Cloudflare's registration.
 *
 * ## Defaults and exclusivity (as requested)
 *
 *  - OFF by default. With the switch off, nothing about any chain changes: [appliesTo] is
 *    only consulted by the code that would start it.
 *  - Armning Proton turns the Psiphon stage OFF ([write] enforces it). Both are exit
 *    mechanisms: Psiphon's whole point is that it sits inside a tunnel that Proton replaces,
 *    so leaving the other switch on would promise a hop that will not exist. The UI mirrors
 *    the same rule in the other direction.
 *
 * ## The pasted profile
 *
 * Stored encrypted at rest with [SecureTextCipher] (it contains a PrivateKey), and never
 * logged: [Settings.signature] is a hash, and [describe] prints only the public endpoint.
 */
object ProtonHop {

    /**
     * What the user chose. [config] is the raw `.conf` text ("" = nothing pasted yet).
     */
    data class Settings(val enabled: Boolean = false, val config: String = "") {
        /** True when the profile can actually be parsed. */
        val configured: Boolean get() = config.isNotBlank()

        /**
         * Stable identity of a launch, so a live exit can tell it was configured
         * differently. A hash, never the profile itself: this string reaches the log.
         */
        val signature: String
            get() = if (!enabled) "off" else "on:" + Integer.toHexString(config.hashCode())

        companion object {
            val OFF = Settings(false, "")
        }
    }

    /** Result of turning the pasted profile into something the core can dial. */
    data class Parsed(val config: ProtonWireGuardConfig?, val error: String = "") {
        val ok: Boolean get() = config != null
    }

    private const val PREFS = "bigrocket_proton_hop"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_CONF_ENC = "conf_enc"

    /** Loopback SOCKS5 the Proton exit serves the chain on (Psiphon's sibling: 1821 -> 1823). */
    const val PORT = 1823

    const val HOST = "127.0.0.1"

    /**
     * How long the exit may take to prove itself. A WireGuard handshake is one round trip, so
     * a healthy peer answers in well under a second; a peer answering nothing at all means the
     * UDP path is blocked somewhere, which on an Iranian mobile network is the normal failure
     * and must be reported in seconds with that reason - not left as "still connecting".
     */
    const val READY_TIMEOUT_MS = 25_000L

    /** Extra time on top of the chain's own budget while the exit is armed. */
    const val LAUNCH_SLACK_MS = 50_000L

    fun read(context: Context): Settings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = prefs.getString(KEY_CONF_ENC, null)
        // A profile that cannot be decrypted (Keystore key lost after a restore) reads as
        // "not configured" rather than as a broken exit: the user pastes it again.
        val config = encrypted?.let { SecureTextCipher.decrypt(it) }.orEmpty()
        return Settings(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            config = config,
        )
    }

    /**
     * Persists the choice. Arming Proton disarms the Psiphon stage (see the class doc);
     * disarming does not touch the Psiphon switch, so turning Proton off never silently
     * re-enables a hop the user had turned off himself.
     *
     * @throws java.security.GeneralSecurityException when the Keystore cannot encrypt.
     */
    fun write(context: Context, settings: Settings) {
        val app = context.applicationContext
        val editor = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, settings.enabled)
        if (settings.config.isBlank()) {
            editor.remove(KEY_CONF_ENC)
        } else {
            editor.putString(KEY_CONF_ENC, SecureTextCipher.encrypt(settings.config.trim()))
        }
        editor.apply()
        if (settings.enabled && PsiphonHop.read(app).enabled) {
            PsiphonHop.write(app, PsiphonHop.Settings.OFF)
            AppLogger.log(TAG, "Proton armed - the Psiphon stage was turned off (one exit at a time)")
        }
    }

    /** The saved profile, parsed. Never throws: a bad profile comes back as [Parsed.error]. */
    fun parse(settings: Settings): Parsed {
        if (settings.config.isBlank()) {
            return Parsed(null, "کانفیگ Proton ثبت نشده - فایل .conf را از سایت پروتون بگیرید و اینجا بچسبانید")
        }
        return try {
            Parsed(ProtonWireGuardParser.parse(settings.config))
        } catch (e: ConfigParseException) {
            Parsed(null, e.message ?: "کانفیگ Proton قابل خواندن نیست")
        } catch (e: Throwable) {
            Parsed(null, "کانفیگ Proton قابل خواندن نیست")
        }
    }

    /**
     * The exit exists for every chain that carries traffic through a local SOCKS entry -
     * that is all of them. `NONE` has no entry to move, so it must never show the switch.
     */
    fun appliesTo(choice: EmbeddedAetherRuntime.UpstreamChoice): Boolean =
        choice != EmbeddedAetherRuntime.UpstreamChoice.NONE

    /** The settings that actually apply to [choice] right now. */
    fun effective(context: Context, choice: EmbeddedAetherRuntime.UpstreamChoice): Settings =
        if (appliesTo(choice)) read(context) else Settings.OFF

    /** Human-readable, key-free summary for logs and the status line. */
    fun describe(settings: Settings): String {
        if (!settings.enabled) return "off"
        val parsed = parse(settings)
        return if (parsed.ok) "on, exit=${parsed.config?.endpoint ?: "?"}" else "on, profile unusable: ${parsed.error}"
    }

    private const val TAG = "ProtonHop"
}
