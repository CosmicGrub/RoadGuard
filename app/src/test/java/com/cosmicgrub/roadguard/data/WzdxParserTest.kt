package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadEventType
import org.junit.Assert.*
import org.junit.Test

class WzdxParserTest {
    @Test fun parsesActiveLineStringWorkZone() {
        val json = """{"features":[{"id":"w1","geometry":{"type":"LineString","coordinates":[[-97.0,31.0],[-97.01,31.01],[-97.02,31.02]]},"properties":{"road_event_type":"work-zone","core_details":{"event_status":"active","description":"lane work","start_date":"2026-10-04T12:00:00Z","end_date":"2026-10-05T12:00:00Z"}}}]}"""
        val e = WzdxParser.events(json, "DOT", 1000).single()
        assertEquals("w1", e.id)
        assertEquals(RoadEventType.CONSTRUCTION, e.type)
        assertEquals(31.01, e.latitude, 0.0001)
        assertEquals(-97.01, e.longitude, 0.0001)
        assertEquals("DOT", e.source)
        assertEquals(1000, e.lastVerifiedEpochMs)
    }

    @Test fun ignoresCompletedEvents() {
        val json = """{"features":[{"id":"old","geometry":{"type":"Point","coordinates":[-97.0,31.0]},"properties":{"core_details":{"event_status":"completed"}}}]}"""
        assertTrue(WzdxParser.events(json, "DOT", 1000).isEmpty())
    }

    @Test fun classifiesClosedDescriptionAsClosure() {
        val json = """{"features":[{"id":"c","geometry":{"type":"Point","coordinates":[-97.0,31.0]},"properties":{"core_details":{"event_status":"active","description":"Road closed for bridge work"}}}]}"""
        assertEquals(RoadEventType.ROAD_CLOSURE, WzdxParser.events(json, "DOT", 1000).single().type)
    }

    private fun parse(core: String, properties: String = "", geometry: String = """{"type":"Point","coordinates":[-97.0,31.0]}""") =
        WzdxParser.events("""{"features":[{"id":"w","geometry":$geometry,"properties":{$properties"core_details":{$core}}}]}""", "DOT", 1000)

    @Test fun readsConformingClosureFields() {
        val e = parse(
            """"event_type":"work-zone","update_date":"2026-10-04T10:00:00Z"""",
            """"vehicle_impact":"all-lanes-closed","start_date":"2026-10-04T12:00:00Z","end_date":"2026-10-05T07:00:00-05:00","""
        ).single()
        assertEquals(RoadEventType.ROAD_CLOSURE, e.type)
        assertEquals(java.time.Instant.parse("2026-10-04T12:00:00Z").toEpochMilli(), e.firstSeenEpochMs)
        assertEquals(java.time.Instant.parse("2026-10-05T12:00:00Z").toEpochMilli(), e.expiresAtEpochMs)
        assertEquals(java.time.Instant.parse("2026-10-04T10:00:00Z").toEpochMilli(), e.lastVerifiedEpochMs)
    }

    @Test fun structuredImpactOutranksTheDescription() {
        val lane = parse(""""event_type":"work-zone","description":"Right lane closed"""", """"vehicle_impact":"some-lanes-closed",""")
        assertEquals(RoadEventType.LANE_CLOSURE, lane.single().type)
    }

    @Test fun detourIsNotTheClosedRoad() {
        val detour = parse(""""event_type":"detour","description":"Main St closed, follow detour"""")
        assertEquals(RoadEventType.CONSTRUCTION, detour.single().type)
    }

    @Test fun plannedEventsKeepTheirStartSoTheyCountOnceItHasPassed() {
        val e = parse(""""event_status":"planned","start_date":"2026-10-04T12:00:00Z","description":"Road closed"""").single()
        assertEquals(java.time.Instant.parse("2026-10-04T12:00:00Z").toEpochMilli(), e.firstSeenEpochMs)
        assertFalse(e.timingUncertain)
    }

    @Test fun plannedEventsWithoutAReadableStartAreUncertain() {
        assertTrue(parse("", """"event_status":"pending",""").single().timingUncertain)
        assertTrue(parse(""""event_status":"planned","start_date":"next week"""").single().timingUncertain)
        assertFalse(parse(""""event_status":"active"""").single().timingUncertain)
    }

    @Test fun keepsEveryReportedCoordinate() {
        val coordinates = "[[-97.0,31.0],[-97.01,31.01],[-97.02,31.02]]"
        val multiPoint = parse("", geometry = """{"type":"MultiPoint","coordinates":$coordinates}""").single()
        assertEquals(3, multiPoint.points.size)
        assertTrue(multiPoint.path.isEmpty())
        assertEquals(3, parse("", geometry = """{"type":"LineString","coordinates":$coordinates}""").single().path.size)
    }
}
