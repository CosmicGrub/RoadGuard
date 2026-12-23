package com.cosmicgrub.roadguard.location

/** Chooses between fixes from GPS, the network and the system cache. */
object LocationQuality {
    private const val MAX_CACHED_AGE_MS = 2 * 60_000L
    private const val MAX_CACHED_ERROR_METERS = 1_000f
    private const val REPLACE_AFTER_MS = 10_000L

    /** A cached fix can be hours old, from another city. Routing from it would be wrong. */
    fun isUsableCached(fix: DriverLocation, nowEpochMs: Long): Boolean =
        nowEpochMs - fix.timestampEpochMs in 0..MAX_CACHED_AGE_MS && fix.accuracyMeters <= MAX_CACHED_ERROR_METERS

    /** Keeps an accurate fix over a coarse one until the accurate source goes quiet. */
    fun prefer(current: DriverLocation?, candidate: DriverLocation): Boolean {
        if (current == null) return true
        val newerBy = candidate.timestampEpochMs - current.timestampEpochMs
        if (newerBy < 0) return false
        return newerBy > REPLACE_AFTER_MS || candidate.accuracyMeters <= current.accuracyMeters * 1.5f
    }
}
