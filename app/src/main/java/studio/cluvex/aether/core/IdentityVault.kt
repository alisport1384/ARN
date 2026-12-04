package studio.cluvex.aether.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Seals and heals the engine's `aether*.toml` identity files (Aether 1.7.0).
 *
 * Guarantees two properties:
 *  1. An identity file that is damaged (non-UTF-8 or containing NUL bytes from a torn
 *     write or mid-flight stop) is removed BEFORE `libaether.so` spawns, preventing the
 *     0.4 s `stream did not contain valid UTF-8` startup crash.
 *  2. All `prepare` / `sealAll` / `healCorrupt` calls are `synchronized(this)` so an old
 *     stopping job can never overwrite or shred an identity while a new rung is starting.
 */
object IdentityVault {

    private const val TAG = "vault"
    private const val SEALED_SUFFIX = ".enc"
    private const val CORRUPT_SUFFIX = ".corrupt"

    @Synchronized
    fun prepare(dir: File) {
        val all = dir.listFiles().orEmpty()

        for (plain in all) {
            if (!isPlainIdentity(plain)) continue
            val bytes = runCatching { plain.readBytes() }.getOrNull()
            if (bytes == null || !isValidTomlBytes(bytes)) {
                DiagnosticsLog.w(
                    TAG,
                    "discarded damaged identity ${plain.name} (${bytes?.size ?: -1}B); engine will re-enrol",
                )
                plain.delete()
                File(dir, plain.name + CORRUPT_SUFFIX).delete()
            }
        }

        for (sealed in dir.listFiles().orEmpty()) {
            if (!isSealedIdentity(sealed)) continue
            val plain = File(dir, sealed.name.removeSuffix(SEALED_SUFFIX))
            val blob = runCatching { sealed.readBytes() }.getOrNull()
            val opened = blob?.let(KeyVault::open)
            if (opened == null || !isValidTomlBytes(opened)) {
                DiagnosticsLog.w(TAG, "discarded unreadable sealed identity ${sealed.name}; engine will re-enrol")
                sealed.delete()
                continue
            }
            val tmp = File(dir, plain.name + ".tmp")
            val wrote = runCatching {
                tmp.writeBytes(opened)
                if (!tmp.renameTo(plain)) {
                    plain.writeBytes(opened)
                    tmp.delete()
                }
                true
            }.getOrDefault(false)
            if (!wrote) tmp.delete()
        }
    }

    @Synchronized
    fun sealAll(dir: File) {
        for (plain in dir.listFiles().orEmpty()) {
            if (plain.isFile && plain.name.startsWith("aether") && plain.name.endsWith(CORRUPT_SUFFIX)) {
                plain.delete()
                continue
            }
            if (!isPlainIdentity(plain)) continue
            val bytes = runCatching { plain.readBytes() }.getOrNull() ?: continue
            if (bytes.isEmpty() || !isValidTomlBytes(bytes)) {
                DiagnosticsLog.w(TAG, "removed damaged identity ${plain.name} (${bytes.size}B) during seal")
                plain.delete()
                continue
            }
            val blob = KeyVault.seal(bytes)
            if (blob == null) {
                // Keystore unavailable (custom ROM or JVM unit test): keep valid UTF-8 TOML intact.
                continue
            }
            val sealed = File(dir, plain.name + SEALED_SUFFIX)
            val tmp = File(dir, sealed.name + ".tmp")
            val ok = runCatching {
                tmp.writeBytes(blob)
                if (!tmp.renameTo(sealed)) {
                    sealed.writeBytes(blob)
                    tmp.delete()
                }
                true
            }.getOrDefault(false)
            if (!ok) {
                tmp.delete()
                continue
            }
            shredAndDelete(plain)
        }
    }

    /**
     * Triggered when [DpiBrain] detects `IDENTITY_DAMAGED` or directly before retry:
     * purges corrupt plaintext/sealed identity files while leaving valid UTF-8 identities alone.
     */
    @Synchronized
    fun healCorrupt(dir: File): Int {
        var healed = 0
        for (f in dir.listFiles().orEmpty()) {
            if (!f.isFile || !f.name.startsWith("aether")) continue
            when {
                f.name.endsWith(CORRUPT_SUFFIX) -> {
                    if (f.delete()) healed++
                }
                isPlainIdentity(f) -> {
                    val bytes = runCatching { f.readBytes() }.getOrNull()
                    if (bytes == null || !isValidTomlBytes(bytes)) {
                        DiagnosticsLog.w(TAG, "healed corrupt identity ${f.name}")
                        f.delete()
                        File(dir, f.name + SEALED_SUFFIX).delete()
                        healed++
                    }
                }
                isSealedIdentity(f) -> {
                    val opened = runCatching { f.readBytes() }.getOrNull()?.let(KeyVault::open)
                    if (opened == null || !isValidTomlBytes(opened)) {
                        DiagnosticsLog.w(TAG, "healed corrupt sealed identity ${f.name}")
                        f.delete()
                        File(dir, f.name.removeSuffix(SEALED_SUFFIX)).delete()
                        healed++
                    }
                }
            }
        }
        return healed
    }

    /** Exposed for unit tests: strict UTF-8, non-empty, no NUL bytes. */
    internal fun isValidTomlBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        if (bytes.any { it == 0.toByte() }) return false
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            val text = decoder.decode(ByteBuffer.wrap(bytes)).toString()
            text.isNotBlank()
        } catch (_: CharacterCodingException) {
            false
        }
    }

    private fun shredAndDelete(file: File) {
        runCatching {
            val len = file.length()
            if (len > 0L && len <= 1024L * 1024L) {
                RandomAccessFile(file, "rw").use { raf ->
                    raf.seek(0L)
                    raf.write(ByteArray(len.toInt()))
                    raf.fd.sync()
                }
            }
        }
        file.delete()
    }

    private fun isPlainIdentity(f: File): Boolean =
        f.isFile &&
            f.name.startsWith("aether") &&
            f.name.endsWith(".toml") &&
            !f.name.endsWith(CORRUPT_SUFFIX)

    private fun isSealedIdentity(f: File): Boolean =
        f.isFile &&
            f.name.startsWith("aether") &&
            f.name.endsWith(".toml$SEALED_SUFFIX")
}
