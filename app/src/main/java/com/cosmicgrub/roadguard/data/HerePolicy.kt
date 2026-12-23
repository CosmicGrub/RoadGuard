package com.cosmicgrub.roadguard.data

object HerePolicy {
    private val tollViolationCodes = setOf("avoidTollRoad", "violatedAvoidTollRoad")

    fun providerReportsToll(noticeCodes: Collection<String>): Boolean =
        noticeCodes.any(::isTollViolation)

    /**
     * HERE requires that a section with a critical notice the client does not handle is not used.
     * Toll violations are handled: they are reported as a toll and judged by the Route Firewall.
     */
    fun isUsable(criticalNoticeCodes: Collection<String>): Boolean =
        criticalNoticeCodes.all(::isTollViolation)

    private fun isTollViolation(code: String): Boolean =
        code in tollViolationCodes ||
            (code.contains("toll", ignoreCase = true) && code.contains("avoid", ignoreCase = true))
}
