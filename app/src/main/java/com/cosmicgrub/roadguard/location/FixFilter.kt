package com.cosmicgrub.roadguard.location

/** Decides which fixes may drive navigation when GPS and network positioning run side by side. */
class FixFilter {
    private var lastGpsMs = Long.MIN_VALUE
    private var lastGpsAccuracy = 0f

    /**
     * Network fixes are coarser, so they only fill in while GPS has gone quiet, and a much coarser one only once the last
     * GPS fix is itself too old to trust. [accuracyMeters] is the radius the fix claims, null when it claims none.
     */
    fun accept(fromGps: Boolean, fixMs: Long, accuracyMeters: Float?): Boolean {
        if (fromGps) {
            lastGpsMs = fixMs
            lastGpsAccuracy = accuracyMeters ?: 0f
            return true
        }
        if (lastGpsMs == Long.MIN_VALUE) return true
        val quietMs = fixMs - lastGpsMs
        if (quietMs < GPS_QUIET_MS) return false
        return !isFresh(quietMs) ||
            (accuracyMeters != null && accuracyMeters <= maxOf(COMPARABLE_METERS, lastGpsAccuracy * COMPARABLE_FACTOR))
    }

    companion object {
        private const val GPS_QUIET_MS = 10_000L
        /** A network fix this good, or this close to the last GPS accuracy, is worth following. */
        private const val COMPARABLE_METERS = 50f
        private const val COMPARABLE_FACTOR = 3f
        private const val MAX_CACHED_AGE_MS = 120_000L

        /** A cached fix older than this may be from another city and must not become a route origin. */
        fun isFresh(fixAgeMs: Long): Boolean = fixAgeMs in 0..MAX_CACHED_AGE_MS
    }
}
