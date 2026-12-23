package com.cosmicgrub.roadguard.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class HereExternalNavigationService(
    private val config: ProviderConfig,
    private val http: SimpleHttpClient = SimpleHttpClient()
) : ExternalNavigationService {
    override suspend fun search(query: String, near: GeoPoint?): List<ProviderPlace> {
        val anchor = requireNotNull(near) { "HERE Discover requires location context" }
        val json = http.get(HereRequestBuilder.discover(config, query, anchor))
        return withContext(Dispatchers.Default) { HereJsonParser.places(json) }
    }

    override suspend fun routes(
        origin: GeoPoint,
        destination: GeoPoint,
        avoidTolls: Boolean
    ): List<ProviderRoute> {
        val json = http.get(HereRequestBuilder.route(config, origin, destination, avoidTolls))
        // A long route decodes to thousands of points, too much work for the main thread.
        return withContext(Dispatchers.Default) {
            HereJsonParser.routeSections(json).map {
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
