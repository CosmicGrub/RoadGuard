package com.cosmicgrub.roadguard.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class HereExternalNavigationService(
    private val config: ProviderConfig,
    private val http: SimpleHttpClient = SimpleHttpClient()
) : ExternalNavigationService {
    override suspend fun search(query: String, near: GeoPoint?): List<ProviderPlace> {
        val anchor = requireNotNull(near) { "HERE Discover requires location context" }
        return HereJsonParser.places(http.get(HereRequestBuilder.discover(config, query, anchor)))
    }

    override suspend fun routes(
        origin: GeoPoint,
        destination: GeoPoint,
        avoidTolls: Boolean
    ): List<ProviderRoute> {
        val json = http.get(HereRequestBuilder.route(config, origin, destination, avoidTolls))
        // Callers are on the main dispatcher; polyline decoding is CPU work.
        return withContext(Dispatchers.Default) {
            HereJsonParser.routeSections(json)
                .filter { HerePolicy.isUsable(it.criticalNoticeCodes) }
                .map {
                    ProviderRoute(
                        id = it.id,
                        distanceMeters = it.distanceMeters,
                        durationSeconds = it.durationSeconds,
                        geometry = it.geometry,
                        providerReportsToll = HerePolicy.providerReportsToll(it.noticeCodes)
                    )
                }
        }
    }
}
