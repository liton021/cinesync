package com.liton.cinesync.web

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * A very small loopback proxy that resolves every hostname through
 * [DohResolver] instead of the phone's default resolver.
 *
 * It speaks just enough HTTP to satisfy a WebView:
 *  - `CONNECT host:port` → resolve, connect, then blindly relay bytes (HTTPS).
 *  - absolute-form or origin-form requests → resolve, connect, forward with
 *    `Connection: close`, relay the response back (plain HTTP).
 *
 * Anything it cannot resolve is answered with 403 so the request fails instead
 * of silently falling back to the system resolver. The socket is bound to
 * 127.0.0.1 only and is never exposed to the network.
 */
internal object LocalDoHProxy {

    private const val TAG = "CinesyncProxy"
    private const val MAX_HEAD_BYTES = 16 * 1024
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val IO_TIMEOUT_MS = 20_000
    private const val BUFFER_BYTES = 16 * 1024

    private val pool = ThreadPoolExecutor(
        4,
        32,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(64),
    ) { runnable ->
        Thread(runnable, "cinesync-proxy").apply { isDaemon = true }
    }

    @Volatile
    private var serverSocket: ServerSocket? = null

    /** Starts the proxy if needed and returns the loopback port it listens on. */
    @Synchronized
    fun start(): Int {
        serverSocket?.let { existing ->
            if (!existing.isClosed) return existing.localPort
        }
        val socket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        Thread({ acceptLoop(socket) }, "cinesync-proxy-accept").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "DoH proxy listening on 127.0.0.1:${socket.localPort}")
        return socket.localPort
    }

    @Synchronized
    fun stop() {
        val socket = serverSocket ?: return
        serverSocket = null
        try {
            socket.close()
        } catch (e: Exception) {
            Log.w(TAG, "could not close proxy socket: ${e.message}")
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            try {
                val client = socket.accept()
                try {
                    pool.execute { serve(client) }
                } catch (e: Exception) {
                    // Pool saturated: drop this connection instead of the accept loop.
                    closeQuietly(client)
                }
            } catch (e: Exception) {
                if (!socket.isClosed) Log.w(TAG, "accept failed: ${e.message}")
                return
            }
        }
    }

    private fun serve(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.soTimeout = IO_TIMEOUT_MS
            val input = client.getInputStream()
            val head = readHead(input) ?: return
            val text = String(head, Charsets.ISO_8859_1)
            val requestLine = text.lineSequence().firstOrNull()?.trim().orEmpty()
            val parts = requestLine.split(Regex("\\s+"))
            if (parts.size < 3) {
                respond(client, "400 Bad Request")
                return
            }
            val method = parts[0].uppercase()
            val target = parts[1]
            when (method) {
                "CONNECT" -> connectTunnel(client, target)
                "GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS" ->
                    forwardPlain(client, text, method, target)
                else -> respond(client, "405 Method Not Allowed")
            }
        } catch (e: Exception) {
            Log.w(TAG, "request failed: ${e.message}")
        } finally {
            try {
                client.close()
            } catch (_: Exception) {
                // Already gone.
            }
        }
    }

    /** Reads up to the blank line that ends the request head. */
    private fun readHead(input: InputStream): ByteArray? {
        val buffer = ByteArrayOutputStream()
        var matched = 0
        while (matched < 4) {
            val value = input.read()
            if (value == -1) return if (buffer.size() == 0) null else buffer.toByteArray()
            buffer.write(value)
            matched = when {
                matched == 0 && value == '\r'.code -> 1
                matched == 1 && value == '\n'.code -> 2
                matched == 2 && value == '\r'.code -> 3
                matched == 3 && value == '\n'.code -> 4
                else -> 0
            }
            if (buffer.size() > MAX_HEAD_BYTES) return null
        }
        return buffer.toByteArray()
    }

    private fun connectTunnel(client: Socket, target: String) {
        val separator = target.lastIndexOf(':')
        if (separator <= 0 || separator == target.length - 1) {
            respond(client, "400 Bad Request")
            return
        }
        val host = target.substring(0, separator).removePrefix("[").removeSuffix("]")
        val port = target.substring(separator + 1).toIntOrNull() ?: 443
        val address = DohResolver.resolve(host)
        if (address == null) {
            Log.i(TAG, "blocked CONNECT $host")
            respond(client, "403 Forbidden")
            return
        }
        val remote = try {
            Socket().apply {
                connect(InetSocketAddress(InetAddress.getByName(address[0]), port), CONNECT_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "connect to $host failed: ${e.message}")
            respond(client, "502 Bad Gateway")
            return
        }
        try {
            remote.tcpNoDelay = true
            remote.soTimeout = 0
            client.soTimeout = 0
            val out = client.getOutputStream()
            out.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            out.flush()
            pump(client, remote)
        } catch (e: Exception) {
            Log.w(TAG, "tunnel to $host failed: ${e.message}")
        } finally {
            closeQuietly(remote)
        }
    }

    private fun forwardPlain(client: Socket, head: String, method: String, target: String) {
        val headers = head.lineSequence()
            .drop(1)
            .map { line -> line.trim() }
            .filter { line -> line.isNotEmpty() }
            .toList()

        val hostHeader = headers
            .firstOrNull { line -> line.startsWith("Host:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
            .orEmpty()

        val uri = if (target.startsWith("http://", true) || target.startsWith("https://", true)) {
            try {
                URI(target)
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }

        val scheme = uri?.scheme?.lowercase() ?: "http"
        if (scheme != "http") {
            respond(client, "400 Bad Request")
            return
        }

        val host = uri?.host ?: hostHeader.substringBefore(':')
        if (host.isBlank()) {
            respond(client, "400 Bad Request")
            return
        }

        val address = DohResolver.resolve(host)
        if (address == null) {
            Log.i(TAG, "blocked GET $host")
            respond(client, "403 Forbidden")
            return
        }

        val path: String
        val query: String?
        if (uri != null) {
            path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            query = uri.rawQuery
        } else {
            val mark = target.indexOf('?')
            path = (if (mark >= 0) target.substring(0, mark) else target).ifEmpty { "/" }
            query = if (mark >= 0) target.substring(mark + 1) else null
        }
        val requestTarget = if (query.isNullOrEmpty()) path else "$path?$query"

        val request = StringBuilder()
        request.append(method).append(' ').append(requestTarget).append(" HTTP/1.1\r\n")
        var hostWritten = false
        for (line in headers) {
            when {
                line.startsWith("Proxy-Connection:", ignoreCase = true) -> Unit
                line.startsWith("Connection:", ignoreCase = true) -> Unit
                line.startsWith("Host:", ignoreCase = true) -> {
                    request.append("Host: ").append(hostHeader.ifBlank { host }).append("\r\n")
                    hostWritten = true
                }
                else -> request.append(line).append("\r\n")
            }
        }
        if (!hostWritten) request.append("Host: ").append(hostHeader.ifBlank { host }).append("\r\n")
        request.append("Connection: close\r\n\r\n")

        val remote = try {
            Socket().apply {
                connect(InetSocketAddress(InetAddress.getByName(address[0]), 80), CONNECT_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "connect to $host failed: ${e.message}")
            respond(client, "502 Bad Gateway")
            return
        }

        try {
            remote.soTimeout = 0
            val out = remote.getOutputStream()
            out.write(request.toString().toByteArray(Charsets.ISO_8859_1))
            out.flush()

            val input = remote.getInputStream()
            val clientOut = client.getOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            var count = input.read(buffer)
            while (count != -1) {
                clientOut.write(buffer, 0, count)
                clientOut.flush()
                count = input.read(buffer)
            }
        } catch (e: Exception) {
            Log.w(TAG, "forward to $host failed: ${e.message}")
        } finally {
            closeQuietly(remote)
        }
    }

    /** Two-way byte relay used after a successful CONNECT. */
    private fun pump(client: Socket, remote: Socket) {
        val upstream = Thread({
            try {
                val input = client.getInputStream()
                val output = remote.getOutputStream()
                val buffer = ByteArray(BUFFER_BYTES)
                var count = input.read(buffer)
                while (count != -1) {
                    output.write(buffer, 0, count)
                    output.flush()
                    count = input.read(buffer)
                }
            } catch (_: Exception) {
                // Client closed or timed out; the downstream loop will unwind.
            } finally {
                try {
                    remote.shutdownOutput()
                } catch (_: Exception) {
                    // Socket already closed.
                }
            }
        }, "cinesync-proxy-up").apply { isDaemon = true }
        upstream.start()

        try {
            val input = remote.getInputStream()
            val output = client.getOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            var count = input.read(buffer)
            while (count != -1) {
                output.write(buffer, 0, count)
                output.flush()
                count = input.read(buffer)
            }
        } catch (_: Exception) {
            // Remote closed or failed; nothing more to forward.
        } finally {
            closeQuietly(client)
        }
    }

    private fun respond(client: Socket, status: String) {
        try {
            val payload = ("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                .toByteArray(Charsets.ISO_8859_1)
            val out = client.getOutputStream()
            out.write(payload)
            out.flush()
        } catch (_: Exception) {
            // Client is gone.
        }
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (_: Exception) {
            // Already closed.
        }
    }
}