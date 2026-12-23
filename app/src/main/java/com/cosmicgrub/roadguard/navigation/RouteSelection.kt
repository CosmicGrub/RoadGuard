package com.cosmicgrub.roadguard.navigation

import com.cosmicgrub.roadguard.domain.RouteEvaluator
import com.cosmicgrub.roadguard.domain.RoutePolicy

object RouteSelection {
    fun select(routes: List<RouteOption>, requestedId: String?, policy: RoutePolicy = RoutePolicy()): RouteOption? {
        if (routes.isEmpty()) return null
        return routes.firstOrNull { it.candidate.id == requestedId }
            ?: routes.minByOrNull { RouteEvaluator.score(it.candidate, policy) }
    }
}
