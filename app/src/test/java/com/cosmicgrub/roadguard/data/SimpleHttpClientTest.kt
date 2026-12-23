package com.cosmicgrub.roadguard.data

import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleHttpClientTest {
    private fun server() = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply { soTimeout = 5_000 }

    @Test fun cancellationClosesTheConnection() = runBlocking {
        server().use { server ->
            val request = launch(Dispatchers.Default) {
                SimpleHttpClient().get("http://127.0.0.1:${server.localPort}/slow")
            }
            server.accept().use { socket ->
                socket.soTimeout = 5_000
                val input = socket.getInputStream()
                val header = StringBuilder()
                while (!header.endsWith("\r\n\r\n")) header.append(input.read().toChar())
                request.cancelAndJoin()
                // A client that kept waiting would make this read time out instead of ending.
                val end = try { input.read() } catch (reset: SocketException) { -1 }
                assertEquals(-1, end)
            }
        }
    }

    @Test fun sendsHeadersAndReturnsBody() = runBlocking {
        server().use { server ->
            val header = StringBuilder()
            val peer = thread {
                server.accept().use { socket ->
                    while (!header.endsWith("\r\n\r\n")) header.append(socket.getInputStream().read().toChar())
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray())
                }
            }
            val body = SimpleHttpClient().get("http://127.0.0.1:${server.localPort}/", mapOf("User-Agent" to "RoadGuard"))
            peer.join()
            assertEquals("ok", body)
            assertTrue(header.contains("User-Agent: RoadGuard"))
        }
    }
}
