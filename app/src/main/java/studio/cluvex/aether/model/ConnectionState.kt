package studio.cluvex.aether.model

/** The single source of truth for what the UI shows. */
sealed interface ConnectionState {
    data object Idle : ConnectionState
    data object Launching : ConnectionState
    data object Connecting : ConnectionState

    /**
     * Always-on Smart Connection Gate (Aether 1.7.0 [studio.cluvex.aether.core.LiveDataProof]):
     * the local SOCKS5 listener is serving, and real bidirectional HTTP bytes are being
     * proven across the tunnel before trafficReady / Connected is announced.
     */
    data object Verifying : ConnectionState
    data class Connected(val socksAddr: String) : ConnectionState
    data class Reconnecting(val attempt: Int, val maxAttempts: Int) : ConnectionState
    data object Disconnecting : ConnectionState
    data class Error(val message: String) : ConnectionState

    companion object {
        /** Aether 1.7.0 alias for [Verifying] (Smart Connection Gate proving live data). */
        val Proving: Verifying get() = Verifying
    }
}

val ConnectionState.isConnected: Boolean
    get() = this is ConnectionState.Connected

val ConnectionState.isBusy: Boolean
    get() = this is ConnectionState.Launching ||
        this is ConnectionState.Connecting ||
        this is ConnectionState.Verifying ||
        this is ConnectionState.Reconnecting ||
        this is ConnectionState.Disconnecting
