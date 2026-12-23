package com.cosmicgrub.roadguard.map

import com.cosmicgrub.roadguard.data.GeoPoint
import com.cosmicgrub.roadguard.domain.RouteCandidate
import com.cosmicgrub.roadguard.navigation.RouteOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraTargetTest {
    private fun option(id: String) = RouteOption(
        RouteCandidate(id, 1.0, 1.0, 0, false, 0, 0, 0.0),
        listOf(GeoPoint(1.0, 1.0), GeoPoint(2.0, 2.0)), emptyList(), true
    )

    @Test fun gpsUpdatesDoNotMoveTheCamera() {
        val model = MapUiModel(userLocation = GeoPoint(1.0, 1.0), routes = listOf(option("a"), option("b")), selectedRouteId = "a")
        val moved = model.copy(userLocation = GeoPoint(1.1, 1.1))
        assertEquals(CameraTarget.of(model).key, CameraTarget.of(moved).key)
        assertEquals(
            CameraTarget.of(model.copy(routes = emptyList())).key,
            CameraTarget.of(moved.copy(routes = emptyList())).key
        )
        assertNotEquals(CameraTarget.of(model).key, CameraTarget.of(model.copy(selectedRouteId = "b")).key)
    }

    @Test fun fallsBackToTheRequestedViewport() {
        assertTrue(CameraTarget.of(MapUiModel()) is CameraTarget.Viewport)
    }
}
