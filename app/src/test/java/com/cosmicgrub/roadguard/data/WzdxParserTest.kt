package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.EventShape
import com.cosmicgrub.roadguard.domain.RoadEventType
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

/** Fixtures follow the WZDx 4.x specification. */
class WzdxParserTest {
    private val now = Instant.parse("2026-10-04T18:00:00Z").toEpochMilli()
    private val line = """{"type":"LineString","coordinates":[[-97.0,31.0],[-97.01,31.01],[-97.02,31.02]]}"""

    private fun feed(
        impact: String = "some-lanes-closed",
        start: String = "2026-10-04T12:00:00Z",
        geometry: String = line,
        type: String = "work-zone",
        extra: String = ""
    ) = """{"features":[{"id":"w1","type":"Feature","geometry":$geometry,"properties":{
        "core_details":{"event_type":"$type","data_source_id":"d","road_names":["I-35"],"direction":"northbound","update_date":"2026-10-04T17:00:00Z"},
        "start_date":"$start","end_date":"2026-10-05T12:00:00Z","vehicle_impact":"$impact"$extra}}]}"""

    private fun parse(json: String) = WzdxParser.events(json, "DOT", now)

    @Test fun readsDatesAndWholeLine() {
        val e = parse(feed()).single()
        assertEquals("w1", e.id)
        assertEquals("DOT", e.source)
        assertEquals(Instant.parse("2026-10-04T12:00:00Z").toEpochMilli(), e.firstSeenEpochMs)
        assertEquals(Instant.parse("2026-10-05T12:00:00Z").toEpochMilli(), e.expiresAtEpochMs)
        assertEquals(Instant.parse("2026-10-04T17:00:00Z").toEpochMilli(), e.lastVerifiedEpochMs)
        assertEquals(3, (e.shape as EventShape.Path).points.size)
    }

    @Test fun vehicleImpactDecidesTheType() {
        assertEquals(RoadEventType.ROAD_CLOSURE, parse(feed("all-lanes-closed")).single().type)
        assertEquals(RoadEventType.LANE_CLOSURE, parse(feed("some-lanes-closed-merge-left")).single().type)
        assertEquals(RoadEventType.CONSTRUCTION, parse(feed("all-lanes-open")).single().type)
        assertEquals(RoadEventType.CONSTRUCTION, parse(feed("unknown")).single().type)
    }

    @Test fun workThatIsNotUnderWayIsIgnored() {
        assertTrue(parse(feed(start = "2026-10-04T18:00:01Z")).isEmpty())
        for (status in listOf("planned", "pending", "completed", "cancelled"))
            assertTrue(status, parse(feed(extra = ""","event_status":"$status"""")).isEmpty())
        assertEquals(1, parse(feed(extra = ""","event_status":"active"""")).size)
    }

    @Test fun listedClosureWithoutAnEndDateStaysActiveHoweverOldItsLastEdit() {
        val listed = feed("all-lanes-closed", start = "2026-08-01T00:00:00Z")
            .replace(""""end_date":"2026-10-05T12:00:00Z",""", "")
            .replace("2026-10-04T17:00:00Z", "2026-08-01T00:00:00Z")
        val now = Instant.parse("2026-10-04T18:00:00Z").toEpochMilli()
        assertTrue(WzdxParser.events(listed, "DOT", now).single().isActiveAt(now))
    }

    @Test fun acceptsMultiPoint() {
        val e = parse(feed(geometry = """{"type":"MultiPoint","coordinates":[[-97.0,31.0],[-97.02,31.02]]}""")).single()
        assertEquals(listOf(GeoPoint(31.0, -97.0), GeoPoint(31.02, -97.02)), e.shape.points)
    }

    @Test fun detourRoadIsNotTreatedAsClosed() = assertTrue(parse(feed(type = "detour")).isEmpty())
}
