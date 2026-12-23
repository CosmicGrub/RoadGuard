package com.cosmicgrub.roadguard.domain

enum class FirewallStatus { VERIFIED, BLOCKED, WARNING, NOT_CHECKED }
data class FirewallCheck(val label: String, val status: FirewallStatus, val detail: String)

/** The driver turned this check off. */
const val ALLOWED_BY_DRIVER = "Allowed by driver"

object RouteFirewall {
    fun inspect(route: RouteCandidate, policy: RoutePolicy): List<FirewallCheck> =
        listOf(tolls(route, policy), closures(route, policy), construction(route, policy), weather(route, policy))

    private fun tolls(route: RouteCandidate, policy: RoutePolicy) = when {
        policy.tollsAllowed -> FirewallCheck("Tolls", FirewallStatus.NOT_CHECKED, ALLOWED_BY_DRIVER)
        route.tollSegments == 0 ->
            FirewallCheck("Tolls", FirewallStatus.WARNING, "Candidate reports zero; independent verification required")
        else -> FirewallCheck("Tolls", FirewallStatus.BLOCKED, "${route.tollSegments} toll segment(s)")
    }

    private fun closures(route: RouteCandidate, policy: RoutePolicy) = when {
        !policy.avoidClosures -> FirewallCheck("Closures", FirewallStatus.NOT_CHECKED, ALLOWED_BY_DRIVER)
        route.hasClosure -> FirewallCheck("Closures", FirewallStatus.BLOCKED, "Active closure on this route")
        RoadCondition.CLOSURES in route.checked ->
            FirewallCheck("Closures", FirewallStatus.VERIFIED, "No reported closure on this route")
        else -> FirewallCheck("Closures", FirewallStatus.NOT_CHECKED, "No closure source covers this route")
    }

    private fun construction(route: RouteCandidate, policy: RoutePolicy) = when {
        !policy.avoidConstruction -> FirewallCheck("Construction", FirewallStatus.NOT_CHECKED, ALLOWED_BY_DRIVER)
        route.constructionDelaySeconds > 0 ->
            FirewallCheck("Construction", FirewallStatus.WARNING, "Work zone on this route")
        RoadCondition.CONSTRUCTION in route.checked ->
            FirewallCheck("Construction", FirewallStatus.VERIFIED, "No reported work zone on this route")
        else -> FirewallCheck("Construction", FirewallStatus.NOT_CHECKED, "No work zone source covers this route")
    }

    private fun weather(route: RouteCandidate, policy: RoutePolicy) = when {
        !policy.avoidSevereWeather -> FirewallCheck("Weather", FirewallStatus.NOT_CHECKED, ALLOWED_BY_DRIVER)
        route.weatherRisk >= 0.7 -> FirewallCheck("Weather", FirewallStatus.WARNING, "Elevated weather exposure")
        RoadCondition.WEATHER in route.checked ->
            FirewallCheck("Weather", FirewallStatus.VERIFIED, "Within configured risk threshold")
        else -> FirewallCheck("Weather", FirewallStatus.NOT_CHECKED, "Weather alerts could not be checked")
    }
}
