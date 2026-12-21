package com.bigrocket.service

import java.io.IOException
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.util.concurrent.atomic.AtomicInteger

/**
 * A stable SOCKS target for hev, so the chain's entry point can move without killing sessions.
 *
 * THE BUG THIS EXISTS FOR (proven from a field log, see docs/DropForensics-fa.md §8):
 * hev reads its SOCKS5 target exactly once, at start. So whenever the chain's entry port moved -
 * which in the `Direct + Xray` chain happens every time the Psiphong stage becomes ready or
 * stops being ready (`1839` ↔ `1821`) - `applyUpstreamModeLocked()` had exactly one way to apply
 * the change: `HevTunnel.stop()` + `HevTunnel.start()`. That destroys EVERY open TCP and UDP
 * session at once. In the captured run the entry oscillated - two code paths disagreed about
 * what "the hop is live" means, see `XrayPsiphonHop.isTunnelReady` - and hev was restarted twelve
 * times in six minutes. The user experienced it as "it drops in the middle of what I'm doing",
 * while v2rayNG, which has no packet engine to swap, stayed connected.
 *
 * THE FIX: hev always dials THIS relay on a fixed loopback port. The relay forwards each
 * connection, byte for byte, to whatever the live chain entry is at the moment the connection
 * arrives:
 *
 *     hev ──fixed :1849──► relay ──► (1821 Psiphon hop | 1839 Xray) ──► server
 *
 * Moving the entry becomes [setTarget]: the listener, the port hev dials, and hev itself never
 * change, so a move costs nothing to sessions that are already running. An established
 * connection keeps the upstream it was born with until it closes on its own - which is exactly
 * what a real proxy does when its own upstream changes.
 *
 * WHY A SINGLE NON-BLOCKING LOOP AND NOT THREADS: this sits in the data path for every byte.
 * A device in the field ran hundreds of concurrent sessions; thread-per-session would need
 * hundreds of blocked threads (Dispatchers.IO tops out at 64) and would stall the tunnel it is
 * supposed to protect. One selector thread with two small buffers per session costs nothing when
 * idle and does not degrade with session count.
 *
 * DELIBERATELY DUMB, because it is in the data path:
 *  - no protocol parsing (SOCKS5 is just a TCP stream; splicing is enough),
 *  - NO idle/read/write timeouts of any kind - a relay that invents a timeout becomes the cause
 *    of the next drop report,
 *  - half-close preserved (`shutdownOutput` on EOF), so "request finished, response still
 *    streaming" keeps working instead of being cut off,
 *  - bounded session count with an honest log line, never silent eviction of a live stream,
 *  - a connect that cannot be established kills only that connection.
 */
class ChainEntryRelay(
    private val listenPort: Int = PORT,
    /** Connect budget towards the local entry; only ever reached when the entry is wedged. */
    private val connectTimeoutMs: Int = 4_000,
    private val maxSessions: Int = 400,
    private val bufferSize: Int = 16 * 1024,
) {
    companion object {
        const val PORT = 1849
        private const val HOST = "127.0.0.1"
        private const val SELECT_TIMEOUT_MS = 500
    }

    private var selector: Selector? = null
    private var listener: ServerSocketChannel? = null
    private var loop: Thread? = null
    private val sessions = AtomicInteger(0)
    private val refused = AtomicInteger(0)
    private val repoints = AtomicInteger(0)

    @Volatile private var target: Int = 0
    @Volatile private var running = false

    val isRunning: Boolean get() = running
    val activeTarget: Int get() = target
    val sessionCount: Int get() = sessions.get()
    val refusedCount: Int get() = refused.get()
    val repointCount: Int get() = repoints.get()

    /**
     * Binds the listener and starts the splice loop. [initialTarget] is the entry port in use
     * right now; [onFailure] reports a bind error (a leftover process holding the port) so the
     * caller can fall back to dialling the entry directly - losing stability is acceptable,
     * losing connectivity is not.
     */
    fun start(initialTarget: Int, onFailure: (String) -> Unit = {}): Boolean {
        if (running) {
            setTarget(initialTarget)
            return true
        }
        target = initialTarget
        val opened = try {
            val sel = Selector.open()
            val srv = ServerSocketChannel.open()
            srv.configureBlocking(false)
            srv.setOption(StandardSocketOptions.SO_REUSEADDR, true)
            srv.bind(InetSocketAddress(HOST, listenPort), 128)
            srv.register(sel, SelectionKey.OP_ACCEPT)
            sel to srv
        } catch (e: IOException) {
            onFailure("bind $HOST:$listenPort failed: ${e.javaClass.simpleName}: ${e.message}")
            return false
        }
        selector = opened.first
        listener = opened.second
        running = true
        val thread = Thread({ runLoop(opened.first) }, "chain-entry-relay")
        thread.isDaemon = true
        thread.priority = Thread.NORM_PRIORITY + 1
        loop = thread
        thread.start()
        return true
    }

    /** New connections use [port]; established ones keep the upstream they already had. */
    fun setTarget(port: Int) {
        if (port <= 0 || port == target) return
        repoints.incrementAndGet()
        Forensics.reasons.bump("relay_entry_moves")
        val previous = target
        target = port
        Forensics.event(
            "relay",
            "chain entry moved $previous -> $port (hev NOT restarted; " +
                "${sessions.get()} session(s) keep their original upstream, new ones use $port)",
        )
    }

    fun stop() {
        running = false
        runCatching { selector?.wakeup() }
        loop?.join(1_000)
        loop = null
        runCatching { listener?.close() }
        listener = null
        runCatching { selector?.close() }
        selector = null
    }

    // ---------------------------------------------------------------------------------------
    // splice loop
    // ---------------------------------------------------------------------------------------

    /** One connection: two directions, each a buffer plus a half-close flag. */
    private class Link(val from: SocketChannel, val to: SocketChannel, bufferSize: Int) {
        val buffer: ByteBuffer = ByteBuffer.allocateDirect(bufferSize)
        var eof = false
        var pendingWrite = false
        var startedAt = System.currentTimeMillis()
        var connected = false
    }

    private fun runLoop(sel: Selector) {
        while (running) {
            val ready = try {
                sel.select(SELECT_TIMEOUT_MS.toLong())
            } catch (_: IOException) {
                if (!running) return
                continue
            } catch (_: Exception) {
                if (!running) return
                continue
            }
            if (!running) return
            // Timed-out connects: the entry was not accepting. Kill only those connections.
            expireConnects(sel)
            if (ready == 0) continue
            val keys = sel.selectedKeys()
            val it = keys.iterator()
            while (it.hasNext()) {
                val key = it.next()
                it.remove()
                try {
                    when {
                        key.isAcceptable -> acceptOne(sel, key)
                        else -> serviceLink(key)
                    }
                } catch (_: Exception) {
                    closeSession(key)
                }
            }
        }
    }

    private fun acceptOne(sel: Selector, key: SelectionKey) {
        val server = key.channel() as ServerSocketChannel
        val client = server.accept() ?: return
        if (sessions.incrementAndGet() > maxSessions) {
            sessions.decrementAndGet()
            refused.incrementAndGet()
            Forensics.reasons.bump("relay_refused_capacity")
            runCatching { client.close() }
            return
        }
        val entry = target
        if (entry <= 0) {
            sessions.decrementAndGet()
            runCatching { client.close() }
            Forensics.reasons.bump("relay_no_target")
            return
        }
        val upstream = SocketChannel.open()
        client.configureBlocking(false)
        upstream.configureBlocking(false)
        runCatching {
            client.setOption(StandardSocketOptions.TCP_NODELAY, true)
            upstream.setOption(StandardSocketOptions.TCP_NODELAY, true)
        }
        // Non-blocking connect: a wedged entry must not stall the loop that serves everyone else.
        val connecting = runCatching {
            upstream.connect(InetSocketAddress(HOST, entry))
            true
        }.getOrDefault(false)
        if (!connecting) {
            sessions.decrementAndGet()
            Forensics.reasons.bump("relay_connect_failed")
            runCatching { client.close() }
            runCatching { upstream.close() }
            return
        }
        val c2u = Link(client, upstream, bufferSize)
        val u2c = Link(upstream, client, bufferSize)
        val session = Session(client, upstream, c2u, u2c, entry)
        if (upstream.finishConnect()) {
            c2u.connected = true
            u2c.connected = true
        }
        val clientKey = client.register(sel, SelectionKey.OP_READ, session)
        val upstreamKey = upstream.register(
            sel,
            if (c2u.connected) SelectionKey.OP_READ else SelectionKey.OP_CONNECT,
            session,
        )
        session.clientKey = clientKey
        session.upstreamKey = upstreamKey
        if (!c2u.connected) {
            clientKey.interestOps(0) // nothing to read until the entry accepts
        } else {
            Forensics.detail("relay", "session open -> $entry (open=${sessions.get()})")
        }
    }

    private class Session(
        val client: SocketChannel,
        val upstream: SocketChannel,
        val c2u: Link,
        val u2c: Link,
        val entry: Int,
    ) {
        var clientKey: SelectionKey? = null
        var upstreamKey: SelectionKey? = null
        var closed = false
    }

    private fun serviceLink(key: SelectionKey) {
        val session = key.attachment() as? Session ?: return
        if (!session.c2u.connected) {
            if (key.isValid && key.isConnectable) {
                val ok = runCatching { session.upstream.finishConnect() }.getOrDefault(false)
                if (!ok) {
                    closeSession(key)
                    return
                }
                session.c2u.connected = true
                session.u2c.connected = true
                Forensics.detail("relay", "session open -> ${session.entry} (open=${sessions.get()})")
                updateInterest(session)
            }
            return
        }
        val channel = key.channel() as SocketChannel
        // Which link does this channel read for? client reads for c2u, upstream reads for u2c.
        val reader = if (channel === session.client) session.c2u else session.u2c
        val writer = if (channel === session.client) session.u2c else session.c2u
        if (key.isValid && key.isWritable && writer.pendingWrite) {
            flush(writer)
        }
        if (key.isValid && key.isReadable && !reader.pendingWrite && !reader.eof) {
            readInto(reader)
        }
        updateInterest(session)
        if (isFinished(session)) closeSession(key)
    }

    private fun readInto(link: Link) {
        link.buffer.clear()
        val read = try {
            link.from.read(link.buffer)
        } catch (_: IOException) {
            -1
        }
        if (read < 0) {
            link.eof = true
            // Half-close: tell the peer no more data is coming this way, keep the other
            // direction open. Full close here would truncate a response that is still arriving.
            runCatching { link.to.shutdownOutput() }
            return
        }
        if (read == 0) return
        link.buffer.flip()
        writeOut(link)
    }

    private fun writeOut(link: Link) {
        try {
            link.to.write(link.buffer)
        } catch (_: IOException) {
            link.eof = true
            link.buffer.clear()
            return
        }
        link.pendingWrite = link.buffer.hasRemaining()
    }

    private fun flush(link: Link) = writeOut(link)

    private fun updateInterest(session: Session) {
        val clientKey = session.clientKey ?: return
        val upstreamKey = session.upstreamKey ?: return
        if (!clientKey.isValid || !upstreamKey.isValid) return
        if (!session.c2u.connected) return
        // client: readable while its own direction is not blocked, writable while u2c has data.
        var clientOps = 0
        if (!session.c2u.eof && !session.c2u.pendingWrite) clientOps = clientOps or SelectionKey.OP_READ
        if (session.u2c.pendingWrite && !session.u2c.eof) clientOps = clientOps or SelectionKey.OP_WRITE
        // upstream: readable while u2c is not blocked, writable while c2u has data.
        var upstreamOps = 0
        if (!session.u2c.eof && !session.u2c.pendingWrite) upstreamOps = upstreamOps or SelectionKey.OP_READ
        if (session.c2u.pendingWrite && !session.c2u.eof) upstreamOps = upstreamOps or SelectionKey.OP_WRITE
        if (clientKey.interestOps() != clientOps) clientKey.interestOps(clientOps)
        if (upstreamKey.interestOps() != upstreamOps) upstreamKey.interestOps(upstreamOps)
    }

    private fun isFinished(session: Session): Boolean {
        val c2uDone = (session.c2u.eof && !session.c2u.pendingWrite)
        val u2cDone = (session.u2c.eof && !session.u2c.pendingWrite)
        return c2uDone && u2cDone
    }

    private fun expireConnects(sel: Selector) {
        val now = System.currentTimeMillis()
        val expired = sel.keys().filter { key ->
            val session = key.attachment() as? Session ?: return@filter false
            !session.c2u.connected && now - session.c2u.startedAt > connectTimeoutMs
        }
        expired.forEach { key ->
            Forensics.reasons.bump("relay_connect_failed")
            Forensics.detail("relay", "entry ${target} did not accept within ${connectTimeoutMs}ms")
            closeSession(key)
        }
    }

    private fun closeSession(key: SelectionKey) {
        val session = key.attachment() as? Session ?: run {
            runCatching { key.channel().close() }
            return
        }
        if (session.closed) return
        session.closed = true
        sessions.decrementAndGet()
        runCatching { session.clientKey?.cancel() }
        runCatching { session.upstreamKey?.cancel() }
        runCatching { session.client.close() }
        runCatching { session.upstream.close() }
    }
}
