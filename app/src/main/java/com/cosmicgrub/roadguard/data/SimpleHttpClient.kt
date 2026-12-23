package com.cosmicgrub.roadguard.data

import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

open class SimpleHttpClient {
    open suspend fun get(url: String, headers: Map<String, String> = emptyMap()): String =
        cancellableRequest(url) { connection ->
            connection.requestMethod = "GET"
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            headers.forEach(connection::setRequestProperty)
            connection.readBody()
        }
}

/** Runs a blocking request off the main thread and drops the connection when the caller is cancelled. */
internal suspend fun cancellableRequest(url: String, request: (HttpURLConnection) -> String): String =
    withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { connection.disconnect() }
            val result = runCatching { request(connection) }
            connection.disconnect()
            result.fold(continuation::resume, continuation::resumeWithException)
        }
    }

internal fun HttpURLConnection.readBody(): String {
    val code = responseCode
    val stream = if (code in 200..299) inputStream else errorStream
    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    if (code !in 200..299) throw ProviderHttpException(code, body.take(512))
    return body
}

class ProviderHttpException(val statusCode: Int, message: String) :
    RuntimeException("Provider HTTP $statusCode: $message")
