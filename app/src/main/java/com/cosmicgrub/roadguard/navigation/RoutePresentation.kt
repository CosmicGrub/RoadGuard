package com.cosmicgrub.roadguard.navigation

import com.cosmicgrub.roadguard.domain.ALLOWED_BY_DRIVER
import com.cosmicgrub.roadguard.domain.FirewallStatus
import kotlin.math.roundToInt

data class RouteCardModel(
    val id: String,
    val durationMinutes: Int,
    val distanceMiles: Double,
    val verifiedZeroToll: Boolean,
    val warnings: Int,
    val blocked: Int,
    val unchecked: List<String> = emptyList()
) {
    /** Every warning is shown, whatever the toll result is. */
    val summary: String
        get() = listOfNotNull(
            if (verifiedZeroToll) "✓ $0 tolls verified" else "Tolls not verified",
            if (warnings > 0) "$warnings warning(s)" else null,
            if (unchecked.isNotEmpty()) unchecked.joinToString() + " not checked" else null
        ).joinToString(" • ")
}

object RoutePresentation {
    fun card(option: RouteOption): RouteCardModel = RouteCardModel(
        id = option.candidate.id,
        durationMinutes = (option.candidate.durationSeconds / 60.0).roundToInt(),
        distanceMiles = option.candidate.distanceMeters / 1609.344,
        verifiedZeroToll = option.zeroTollVerified,
        warnings = option.firewall.count {
            // Tolls have their own wording, so an unverified toll is not also counted as a warning.
            it.status == FirewallStatus.WARNING && it.label != "Tolls"
        },
        blocked = option.firewall.count { it.status == FirewallStatus.BLOCKED },
        unchecked = option.firewall
            .filter { it.status == FirewallStatus.NOT_CHECKED && it.detail != ALLOWED_BY_DRIVER }
            .map { it.label }
    )
}
