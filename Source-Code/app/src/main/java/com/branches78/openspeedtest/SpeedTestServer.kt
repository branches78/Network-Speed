package com.branches78.openspeedtest

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Servidor HTTP/1.1 mínimo que hace lo mismo que la configuración NGINX de OpenSpeedTest:
 *
 *  - `GET /`             → la interfaz web (index.html + assets/) empaquetada en el APK.
 *  - `GET /downloading`  → 30 MiB de datos aleatorios generados en memoria (prueba de descarga).
 *  - `POST /upload`      → lee y descarta el cuerpo (prueba de subida). `GET /upload` sirve para el ping.
 *  - `OPTIONS *`         → respuesta CORS, para que otras páginas puedan usarlo con `?Host=`.
 *
 * Se escribió a mano (sin NanoHTTPD) porque NanoHTTPD guarda los POST en archivos temporales, lo que
 * falsea la velocidad de subida. Aquí el cuerpo se lee y se descarta directamente del socket.
 */
/**
 * @param openAsset abre un archivo de la web por su ruta (p. ej. "web/index.html"), o lanza IOException.
 */
class SpeedTestServer(private val openAsset: (String) -> InputStream) {

    val activeConnections = AtomicInteger()
    val bytesSent = AtomicLong()
    val bytesReceived = AtomicLong()

    @Volatile
    var port: Int = 0
        private set

    @Volatile
    private var serverSocket: ServerSocket? = null
    private var pool: ExecutorService? = null
    private val clients: MutableSet<Socket> = Collections.newSetFromMap(ConcurrentHashMap())
    private val staticCache = ConcurrentHashMap<String, ByteArray>()

    val isRunning: Boolean get() = serverSocket?.isClosed == false

    /** Arranca en [preferredPort] o en el siguiente libre. Devuelve el puerto usado. */
    @Throws(IOException::class)
    fun start(preferredPort: Int = DEFAULT_PORT): Int {
        if (isRunning) return port
        var lastError: IOException? = null
        var socket: ServerSocket? = null
        for (candidate in preferredPort until preferredPort + 20) {
            try {
                socket = ServerSocket().apply {
                    reuseAddress = true
                    receiveBufferSize = SOCKET_BUFFER
                    bind(InetSocketAddress(candidate), 128)
                }
                break
            } catch (e: IOException) {
                lastError = e
            }
        }
        val ss = socket ?: throw (lastError ?: IOException("No free port"))
        serverSocket = ss
        port = ss.localPort
        val executor = Executors.newCachedThreadPool()
        pool = executor

        thread(name = "ost-accept", isDaemon = true) {
            while (!ss.isClosed) {
                try {
                    val client = ss.accept()
                    // Límite de conexiones: un equipo de la red no puede agotar la memoria abriendo miles.
                    // Se cuenta al aceptar (no al empezar a atender) para que una ráfaga no supere el límite.
                    if (activeConnections.incrementAndGet() > MAX_CONNECTIONS) {
                        activeConnections.decrementAndGet()
                        runCatching { client.close() }
                        continue
                    }
                    try {
                        executor.execute { serve(client) }
                    } catch (e: java.util.concurrent.RejectedExecutionException) {
                        activeConnections.decrementAndGet()
                        runCatching { client.close() }
                        throw e
                    }
                } catch (e: IOException) {
                    if (ss.isClosed) break
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    break
                }
            }
        }
        return port
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        pool?.shutdownNow()
        pool = null
    }

    // ---------------------------------------------------------------------------------------------

    private class Request(
        val method: String,
        val path: String,
        val version: String,
        val headers: Map<String, String>,
    )

    /** Atiende una conexión ya contada en [activeConnections] (se descuenta al terminar). */
    private fun serve(socket: Socket) {
        clients += socket
        try {
            socket.tcpNoDelay = true
            socket.sendBufferSize = SOCKET_BUFFER
            socket.receiveBufferSize = SOCKET_BUFFER
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream(), IO_BUFFER)
            val output = BufferedOutputStream(socket.getOutputStream(), IO_BUFFER)
            val scratch = ByteArray(IO_BUFFER)
            while (!socket.isClosed) {
                val request = readRequest(input) ?: break
                val keepAlive = handle(request, input, output, scratch)
                output.flush()
                if (!keepAlive) break
            }
        } catch (_: IOException) {
            // Cliente desconectado o prueba cancelada: es lo normal al terminar cada fase.
        } finally {
            activeConnections.decrementAndGet()
            clients -= socket
            runCatching { socket.close() }
        }
    }

    private fun handle(req: Request, input: InputStream, out: OutputStream, scratch: ByteArray): Boolean {
        // Siempre consumimos el cuerpo para poder reutilizar la conexión (keep-alive).
        val bodyOk = consumeBody(req, input, scratch)
        val keepAlive = bodyOk && wantsKeepAlive(req)

        when {
            req.method == "OPTIONS" ->
                writeHead(out, 204, "No Content", null, 0, keepAlive)

            req.path == "/downloading" -> when (req.method) {
                "GET" -> {
                    writeHead(out, 200, "OK", "application/octet-stream", DOWNLOAD_SIZE, keepAlive)
                    var remaining = DOWNLOAD_SIZE
                    while (remaining > 0) {
                        val n = minOf(remaining, RANDOM_CHUNK.size.toLong()).toInt()
                        out.write(RANDOM_CHUNK, 0, n)
                        bytesSent.addAndGet(n.toLong())
                        remaining -= n
                    }
                }
                "HEAD" -> writeHead(out, 200, "OK", "application/octet-stream", DOWNLOAD_SIZE, keepAlive)
                else -> return methodNotAllowed(out, keepAlive)
            }

            req.path == "/upload" ->
                writeHead(out, 200, "OK", "text/plain", 0, keepAlive)

            req.method == "GET" || req.method == "HEAD" -> {
                val body = loadStatic(req.path)
                if (body == null) {
                    writeBody(out, 404, "Not Found", "text/plain", "404 Not Found".toByteArray(), keepAlive, req.method == "HEAD")
                } else {
                    writeBody(out, 200, "OK", mimeType(req.path), body, keepAlive, req.method == "HEAD")
                }
            }

            else -> return methodNotAllowed(out, keepAlive)
        }
        return keepAlive
    }

    private fun methodNotAllowed(out: OutputStream, keepAlive: Boolean): Boolean {
        writeBody(out, 405, "Method Not Allowed", "text/plain", "405".toByteArray(), keepAlive, false)
        return keepAlive
    }

    private fun wantsKeepAlive(req: Request): Boolean {
        val connection = req.headers["connection"]?.lowercase()
        return if (req.version == "HTTP/1.0") connection == "keep-alive" else connection != "close"
    }

    /** Lee y descarta el cuerpo de la petición. Devuelve false si no se pudo delimitar. */
    private fun consumeBody(req: Request, input: InputStream, scratch: ByteArray): Boolean {
        if (req.headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            while (true) {
                val sizeLine = readLine(input) ?: return false
                val size = sizeLine.substringBefore(';').trim().toLongOrNull(16) ?: return false
                if (size == 0L) {
                    // Trailers opcionales hasta la línea vacía.
                    while (true) {
                        val trailer = readLine(input) ?: return false
                        if (trailer.isEmpty()) return true
                    }
                }
                discard(input, size, scratch)
                readLine(input) // CRLF tras cada bloque
            }
        }
        val length = req.headers["content-length"]?.trim()?.toLongOrNull() ?: return true
        discard(input, length, scratch)
        return true
    }

    private fun discard(input: InputStream, count: Long, scratch: ByteArray) {
        var remaining = count
        while (remaining > 0) {
            val n = input.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (n < 0) throw IOException("Unexpected end of body")
            bytesReceived.addAndGet(n.toLong())
            remaining -= n
        }
    }

    private fun readRequest(input: InputStream): Request? {
        var line = readLine(input) ?: return null
        while (line.isEmpty()) line = readLine(input) ?: return null // CRLF sobrantes entre peticiones
        val parts = line.split(' ')
        if (parts.size < 3) throw IOException("Bad request line")
        val headers = HashMap<String, String>()
        var headerBytes = 0
        while (true) {
            val h = readLine(input) ?: return null
            if (h.isEmpty()) break
            headerBytes += h.length
            if (headerBytes > MAX_HEADER_BYTES) throw IOException("Headers too large")
            val colon = h.indexOf(':')
            if (colon > 0) headers[h.substring(0, colon).trim().lowercase()] = h.substring(colon + 1).trim()
        }
        val rawPath = parts[1].substringBefore('?').substringBefore('#')
        val path = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)
        return Request(parts[0].uppercase(), path, parts[2].uppercase(), headers)
    }

    /** Lee una línea terminada en LF (quitando CR). Devuelve null en fin de flujo sin datos. */
    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > MAX_HEADER_BYTES) throw IOException("Line too long")
        }
        return sb.toString()
    }

    private fun loadStatic(path: String): ByteArray? {
        val clean = if (path == "/" || path.isEmpty()) "/index.html" else path
        if (clean.contains("..") || clean.contains('\\')) return null
        val assetPath = "web$clean"
        staticCache[assetPath]?.let { return it }
        return try {
            openAsset(assetPath).use { it.readBytes() }.also { staticCache[assetPath] = it }
        } catch (_: FileNotFoundException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    private fun writeBody(
        out: OutputStream, code: Int, reason: String, type: String, body: ByteArray,
        keepAlive: Boolean, headOnly: Boolean,
    ) {
        writeHead(out, code, reason, type, body.size.toLong(), keepAlive)
        if (!headOnly) {
            out.write(body)
            bytesSent.addAndGet(body.size.toLong())
        }
    }

    private fun writeHead(out: OutputStream, code: Int, reason: String, type: String?, length: Long, keepAlive: Boolean) {
        val sb = StringBuilder(320)
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        if (type != null) sb.append("Content-Type: ").append(type).append("\r\n")
        sb.append("Content-Length: ").append(length).append("\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n")
        sb.append("Access-Control-Allow-Headers: *\r\n")
        sb.append("Access-Control-Max-Age: 86400\r\n")
        sb.append("Cache-Control: no-store, no-cache, no-transform, must-revalidate\r\n")
        sb.append("Server: OpenSpeedTest-Android\r\n")
        sb.append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    companion object {
        const val DEFAULT_PORT = 8080
        private const val DOWNLOAD_SIZE = 30L * 1024 * 1024 // igual que el archivo "downloading" del repo
        private const val IO_BUFFER = 64 * 1024
        private const val SOCKET_BUFFER = 1024 * 1024
        private const val MAX_HEADER_BYTES = 16 * 1024

        /** Conexiones simultáneas máximas (cada prueba usa 6; alcanza para varios equipos a la vez). */
        private const val MAX_CONNECTIONS = 48

        /** 1 MiB aleatorio (incompresible) que se repite para formar la descarga. */
        private val RANDOM_CHUNK: ByteArray by lazy { Random(0x05EED).nextBytes(1024 * 1024) }
    }
}

/** Tipo MIME según la extensión (lo usan el servidor y la web local de la pestaña Internet). */
internal fun mimeType(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "", "html", "htm" -> "text/html; charset=utf-8"
    "css" -> "text/css; charset=utf-8"
    "js" -> "application/javascript; charset=utf-8"
    "svg" -> "image/svg+xml"
    "png" -> "image/png"
    "ico" -> "image/x-icon"
    "json", "webmanifest" -> "application/manifest+json"
    "xml" -> "application/xml"
    "woff" -> "font/woff"
    "woff2" -> "font/woff2"
    "md" -> "text/plain; charset=utf-8"
    else -> "application/octet-stream"
}
