package com.cosmicgrub.roadguard.data

/** Shortest west-to-east span covering a set of longitudes. [east] exceeds 180 when it crosses the antimeridian. */
data class LongitudeInterval(val west: Double, val east: Double) {
    companion object {
        fun covering(longitudes: List<Double>): LongitudeInterval? {
            if (longitudes.isEmpty()) return null
            val sorted = longitudes.sorted()
            val widest = (0 until sorted.lastIndex).maxByOrNull { sorted[it + 1] - sorted[it] }
            val wrapGap = sorted.first() + 360.0 - sorted.last()
            return if (widest == null || sorted[widest + 1] - sorted[widest] <= wrapGap) {
                LongitudeInterval(sorted.first(), sorted.last())
            } else {
                LongitudeInterval(sorted[widest + 1], sorted[widest] + 360.0)
            }
        }
    }
}
