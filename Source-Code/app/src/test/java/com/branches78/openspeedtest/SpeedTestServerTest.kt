package com.branches78.openspeedtest

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL

class SpeedTestServerTest {

    private lateinit var server: SpeedTestServer
    private var port = 0

    @Before
    fun setUp() {
        val webRoot = File(System.getProperty("webRoot") ?: "../web")
        server = SpeedTestServer { path -> FileInputStream(File(webRoot, path.removePrefix("web/"))) }
        port = server.start(18080)
    }

    @After
    fun tearDown() = server.stop()

    private fun open(path: String, method: String = "GET"): HttpURLConnection =
        (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5000
            readTimeout = 30000
        }

    @Test
    fun servesIndexAndAssets() {
        val index = open("/")
        assertEquals(200, index.responseCode)
        assertTrue(index.contentType.startsWith("text/html"))
        assertTrue(index.inputStream.readBytes().decodeToString().contains("openSpeedTestServerList"))

        val js = open("/assets/js/app-2.5.4.min.js?v=1")
        assertEquals(200, js.responseCode)
        assertTrue(js.contentType.startsWith("application/javascript"))
        assertEquals("*", js.getHeaderField("Access-Control-Allow-Origin"))
    }

    @Test
    fun rejectsMissingAndTraversal() {
        assertEquals(404, open("/nope.html").responseCode)
        assertEquals(404, open("/../README.md").responseCode)
        assertEquals(404, open("/%2e%2e/README.md").responseCode)
    }

    @Test
    fun downloadStreams30MiB() {
        val conn = open("/downloading?n=0.123")
        assertEquals(200, conn.responseCode)
        val start = System.nanoTime()
        var total = 0L
        val buf = ByteArray(256 * 1024)
        conn.inputStream.use { while (true) { val n = it.read(buf); if (n < 0) break; total += n } }
        val secs = (System.nanoTime() - start) / 1e9
        assertEquals(30L * 1024 * 1024, total)
        println("download: %.0f Mbps (loopback)".format(total * 8 / secs / 1e6))
    }

    @Test
    fun uploadDiscardsBody() {
        val size = 40 * 1024 * 1024
        val conn = open("/upload?n=0.5", "POST").apply {
            doOutput = true
            setFixedLengthStreamingMode(size)
            setRequestProperty("Content-Type", "application/octet-stream")
        }
        val chunk = ByteArray(1024 * 1024)
        val start = System.nanoTime()
        conn.outputStream.use { out -> repeat(size / chunk.size) { out.write(chunk) } }
        assertEquals(200, conn.responseCode)
        val secs = (System.nanoTime() - start) / 1e9
        assertEquals(size.toLong(), server.bytesReceived.get())
        println("upload: %.0f Mbps (loopback)".format(size * 8 / secs / 1e6))
    }

    @Test
    fun pingAndPreflight() {
        assertEquals(200, open("/upload?n=1").responseCode)
        val options = open("/upload", "OPTIONS")
        assertEquals(204, options.responseCode)
        assertTrue(options.getHeaderField("Access-Control-Allow-Methods").contains("POST"))
    }

    @Test
    fun reachabilityProbe() {
        // Así decide la pestaña Dispositivos qué servidores recientes siguen activos.
        assertTrue(Util.isServerReachable("http://127.0.0.1:$port"))
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        assertEquals(false, Util.isServerReachable("http://127.0.0.1:$closedPort", timeoutMs = 500))
    }

    @Test
    fun keepAliveWithChunkedUpload() {
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 5000
            val out = s.getOutputStream()
            val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            // 1) POST chunked
            out.write(
                ("POST /upload HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n" +
                    "5\r\nhello\r\n3;ext=1\r\nabc\r\n0\r\n\r\n").toByteArray()
            )
            assertEquals("HTTP/1.1 200 OK", input.readLine())
            while (input.readLine().isNotEmpty()) { /* cabeceras */ }
            // 2) Segunda petición por la misma conexión
            out.write("HEAD /downloading HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
            assertEquals("HTTP/1.1 200 OK", input.readLine())
            val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
            assertTrue(headers.contains("Content-Length: 31457280"))
            assertTrue(headers.contains("Connection: keep-alive"))
        }
        assertEquals(8L, server.bytesReceived.get())
    }
}
