package com.cosmicgrub.roadguard.data

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine

open class SimpleHttpClient {
    /** Cancelling the caller disconnects the request instead of leaving it to run to its timeout. */
    open suspend fun get(url: String, headers: Map<String, String> = emptyMap()): String =
        suspendCancellableCoroutine { continuation ->
            val io = Dispatchers.IO.asExecutor()
            val connection = URL(url).openConnection() as HttpURLConnection
            continuation.invokeOnCancellation { io.execute { runCatching { connection.disconnect() } } }
            io.execute {
                if (continuation.isActive) continuation.resumeWith(runCatching { read(connection, headers) })
            }
        }

    private fun read(connection: HttpURLConnection, headers: Map<String, String>): String =
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw ProviderHttpException(code, body.take(512))
            body
        } finally {
            connection.disconnect()
        }
}

class ProviderHttpException(val statusCode: Int, message: String) :
    RuntimeException("Provider HTTP $statusCode: $message")
