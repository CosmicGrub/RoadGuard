package com.cosmicgrub.roadguard.location

/** Decides which fixes may drive navigation when GPS and network positioning run side by side. */
class FixFilter {
    private var lastGpsMs = Long.MIN_VALUE

    /** Network fixes are coarser, so they only fill in while GPS has gone quiet. */
    fun accept(fromGps: Boolean, fixMs: Long): Boolean {
        if (fromGps) {
            lastGpsMs = fixMs
            return true
        }
        return lastGpsMs == Long.MIN_VALUE || fixMs - lastGpsMs >= GPS_QUIET_MS
    }

    companion object {
        private const val GPS_QUIET_MS = 10_000L
        private const val MAX_CACHED_AGE_MS = 120_000L

        /** A cached fix older than this may be from another city and must not become a route origin. */
        fun isFresh(fixAgeMs: Long): Boolean = fixAgeMs in 0..MAX_CACHED_AGE_MS
    }
}
