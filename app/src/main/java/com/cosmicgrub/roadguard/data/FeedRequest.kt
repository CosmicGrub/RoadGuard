package com.cosmicgrub.roadguard.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal const val FEED_DEADLINE_MS = 15_000L

/** Isolates a failed or slow feed as null, while the caller's own cancellation still propagates. */
internal suspend fun <T : Any> feedOrNull(deadlineMs: Long = FEED_DEADLINE_MS, request: suspend () -> T): T? =
    try {
        withTimeoutOrNull(deadlineMs) { request() }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        null
    }

/** Feed timestamps carry a zone offset, which Instant.parse rejects on older Android versions. */
internal fun feedInstant(value: String): Long? =
    value.takeIf { it.isNotBlank() }?.let {
        runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
    }
