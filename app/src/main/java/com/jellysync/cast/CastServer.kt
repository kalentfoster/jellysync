package com.jellysync.cast

import android.content.Context
import android.net.ConnectivityManager
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * A tiny web server on the tablet that hands downloaded files to the TV while casting.
 * Only files registered for the current cast are served, each under a random address,
 * and the server stops when the player closes.
 */
object CastServer {
    private var server: ServerSocket? = null
    private val files = ConcurrentHashMap<String, Pair<File, String>>()
    private val tokensByPath = ConcurrentHashMap<String, String>()
    private val pool = Executors.newCachedThreadPool()

    @Synchronized
    private fun ensureStarted(): Int {
        server?.let { if (!it.isClosed) return it.localPort }
        val s = ServerSocket(0)
        server = s
        Thread({
            while (!s.isClosed) {
                val client = try {
                    s.accept()
                } catch (e: Exception) {
                    break
                }
                pool.execute { handle(client) }
            }
        }, "JellySync cast server").apply { isDaemon = true }.start()
        return s.localPort
    }

    @Synchronized
    fun stop() {
        try {
            server?.close()
        } catch (e: Exception) {
            // already closed
        }
        server = null
        files.clear()
        tokensByPath.clear()
    }

    /** Address the TV can fetch [file] from, or null if the tablet isn't on a local network. */
    fun urlFor(context: Context, file: File, mimeType: String): String? {
        val ip = localIpv4(context) ?: return null
        val port = ensureStarted()
        val token = tokensByPath.getOrPut(file.absolutePath) { UUID.randomUUID().toString().replace("-", "") }
        files[token] = Pair(file, mimeType)
        val name = URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
        return "http://$ip:$port/f/$token/$name"
    }

    fun localIpv4(context: Context): String? {
        try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val props = cm?.getLinkProperties(cm.activeNetwork)
            val fromActive = props?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?.hostAddress
            if (fromActive != null) return fromActive
        } catch (e: Exception) {
            // fall through to the interface scan
        }
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }

    // ---- HTTP ----

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 60_000
                val input = s.getInputStream()
                val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val path = parts[1]
                var range: String? = null
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0 && line.substring(0, colon).trim().equals("Range", ignoreCase = true)) {
                        range = line.substring(colon + 1).trim()
                    }
                }

                if (method == "OPTIONS") {
                    writeHead(out, "204 No Content", null, 0, null)
                    out.flush()
                    return
                }
                val token = path.split('/').getOrNull(2)
                val entry = token?.let { files[it] }
                if (entry == null || !entry.first.isFile || (method != "GET" && method != "HEAD")) {
                    writeHead(out, "404 Not Found", "text/plain", 0, null)
                    out.flush()
                    return
                }
                val file = entry.first

                val total = file.length()
                var start = 0L
                var end = total - 1
                var partial = false
                val r = range
                if (r != null && r.startsWith("bytes=")) {
                    val spec = r.removePrefix("bytes=").substringBefore(',').trim()
                    val a = spec.substringBefore('-').trim()
                    val b = spec.substringAfter('-', "").trim()
                    if (a.isEmpty() && b.isNotEmpty()) {
                        start = (total - (b.toLongOrNull() ?: total)).coerceAtLeast(0)
                    } else {
                        start = a.toLongOrNull() ?: 0L
                        if (b.isNotEmpty()) end = (b.toLongOrNull() ?: end).coerceAtMost(total - 1)
                    }
                    if (start >= total || start > end) {
                        writeHead(out, "416 Range Not Satisfiable", entry.second, 0, "bytes */$total")
                        out.flush()
                        return
                    }
                    partial = true
                }
                val length = end - start + 1
                writeHead(
                    out,
                    if (partial) "206 Partial Content" else "200 OK",
                    entry.second,
                    length,
                    if (partial) "bytes $start-$end/$total" else null,
                )
                if (method == "HEAD") {
                    out.flush()
                    return
                }
                RandomAccessFile(file, "r").use { raf ->
                    raf.seek(start)
                    val buffer = ByteArray(256 * 1024)
                    var remaining = length
                    while (remaining > 0) {
                        val n = raf.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        remaining -= n
                    }
                }
                out.flush()
            }
        } catch (e: Exception) {
            // The TV often closes connections mid-file while seeking; that's normal.
        }
    }

    private fun writeHead(out: OutputStream, status: String, type: String?, length: Long, contentRange: String?) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(status).append("\r\n")
        if (type != null) sb.append("Content-Type: ").append(type).append("\r\n")
        sb.append("Content-Length: ").append(length).append("\r\n")
        sb.append("Accept-Ranges: bytes\r\n")
        if (contentRange != null) sb.append("Content-Range: ").append(contentRange).append("\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
        sb.append("Access-Control-Allow-Headers: Range, Content-Type\r\n")
        sb.append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }
}
