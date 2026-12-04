package studio.cluvex.aether.core

import android.content.Context
import studio.cluvex.aether.model.GoolMode
import studio.cluvex.aether.model.Noize
import studio.cluvex.aether.model.Protocol

/**
 * Remembers the Smart tactic that actually passed [LiveDataProof] on each network and
 * mobile operator (Aether 1.7.0).
 *
 * Keyed by privacy-preserving truncated SHA-256 hashes (`NetworkIdentity.key` and
 * `Fingerprint.operatorKey`); stores at most [MAX_NETWORKS] entries with automatic LRU
 * eviction and invalidates immediately if a remembered tactic fails on reconnect.
 */
object SmartPlusMemory {

    private const val PREFS = "aether_smart_plus_v17"
    private const val MAX_NETWORKS = 32
    private const val NET_PREFIX = "net_"
    private const val OP_PREFIX = "op_"

    data class Entry(
        val protocol: Protocol,
        val goolMode: GoolMode = GoolMode.MODERN,
        val masqueHttp2: Boolean,
        val fragment: Boolean,
        val noize: Noize,
        val updatedAtMs: Long = System.currentTimeMillis(),
    ) {
        fun encode(): String =
            listOf(protocol.name, goolMode.name, masqueHttp2, fragment, noize.name, updatedAtMs)
                .joinToString("|")

        companion object {
            fun decode(raw: String): Entry? = runCatching {
                val p = raw.split('|')
                if (p.size < 6) return null
                val proto = Protocol.valueOf(p[0])
                if (proto == Protocol.AUTO) return null
                Entry(
                    protocol = proto,
                    goolMode = runCatching { GoolMode.valueOf(p[1]) }.getOrDefault(GoolMode.MODERN),
                    masqueHttp2 = p[2].toBooleanStrict(),
                    fragment = p[3].toBooleanStrict(),
                    noize = Noize.valueOf(p[4]),
                    updatedAtMs = p[5].toLong(),
                )
            }.getOrNull()
        }
    }

    fun recall(context: Context, networkKey: String, operatorKey: String): Entry? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (networkKey != NetworkIdentity.UNKNOWN) {
            prefs.getString(NET_PREFIX + networkKey, null)?.let(Entry::decode)?.let { return it }
        }
        if (operatorKey != NetworkIdentity.UNKNOWN) {
            prefs.getString(OP_PREFIX + operatorKey, null)?.let(Entry::decode)?.let { return it }
        }
        return null
    }

    fun remember(
        context: Context,
        networkKey: String,
        operatorKey: String,
        entry: Entry,
    ) {
        if (entry.protocol == Protocol.AUTO) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = prefs.all
        val netEntries = all.entries
            .filter { it.key.startsWith(NET_PREFIX) }
            .mapNotNull { (k, v) -> (v as? String)?.let(Entry::decode)?.let { k to it } }
            .sortedByDescending { it.second.updatedAtMs }

        val editor = prefs.edit()
        if (networkKey != NetworkIdentity.UNKNOWN) {
            editor.putString(NET_PREFIX + networkKey, entry.encode())
        }
        if (operatorKey != NetworkIdentity.UNKNOWN) {
            editor.putString(OP_PREFIX + operatorKey, entry.encode())
        }
        if (netEntries.size >= MAX_NETWORKS) {
            for ((oldKey, _) in netEntries.drop(MAX_NETWORKS - 1)) {
                if (oldKey != NET_PREFIX + networkKey) editor.remove(oldKey)
            }
        }
        editor.apply()
    }

    fun forgetNetwork(context: Context, networkKey: String) {
        if (networkKey == NetworkIdentity.UNKNOWN) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(NET_PREFIX + networkKey)
            .apply()
    }
}
