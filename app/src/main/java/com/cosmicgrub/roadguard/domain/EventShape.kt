package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoPoint

/** Where an event applies. Matching needs the real extent, not one representative point. */
sealed interface EventShape {
    val points: List<GeoPoint>

    /** One or more places, each reaching [radiusMeters] around it. */
    data class Places(override val points: List<GeoPoint>, val radiusMeters: Double = 0.0) : EventShape

    /** A stretch of road, ordered in the direction of travel it affects. */
    data class Path(override val points: List<GeoPoint>) : EventShape

    /** Outer rings of one or more polygons. */
    data class Area(val rings: List<List<GeoPoint>>) : EventShape {
        override val points: List<GeoPoint> get() = rings.flatten()
    }
}
