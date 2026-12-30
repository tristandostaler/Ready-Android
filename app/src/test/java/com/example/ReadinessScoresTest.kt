package com.example

import com.example.data.local.HouseholdSettings
import com.example.data.model.ReadyContact
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyList
import com.example.data.model.ReadyListItem
import com.example.data.model.ReadyListWithItems
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyRecordEntity
import com.example.data.model.ReadyScenario
import com.example.data.model.ReadyScenarioStep
import com.example.data.model.ReadyScenarioWithSteps
import com.example.data.model.ReadyTask
import com.example.data.model.ServerDashboardCache
import com.example.data.repository.ReadyReadinessCalculator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.TimeZone

/** The phone's own readiness scores: the same figures as readiness() in the Hub's server/calc.mjs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReadinessScoresTest {
    private val zone = TimeZone.getDefault()

    @After
    fun back() = TimeZone.setDefault(zone)

    private fun rec(id: Long, json: String) = ReadyRecordEntity("x", id, json)

    private fun metrics(empty: Boolean = false, hub: ServerDashboardCache? = null, behind: Boolean = false): ReadyDashboardMetrics = ReadyReadinessCalculator.compute(
        settings = HouseholdSettings(targetDays = 14, cashTarget = 0.0),
        serverDash = hub,
        inventory = emptyList(), members = emptyList(), medications = emptyList(), documents = emptyList(), cashStashes = emptyList(),
        skills = emptyList(), powerDevices = emptyList(), powerStations = emptyList(), radioChannels = emptyList(),
        lists = if (empty) emptyList() else listOf(
            ReadyListWithItems(
                ReadyList.fromRecord(rec(1, """{"name":"Go-bag","kind":"kit"}""")),
                listOf(ReadyListItem.fromRecord(rec(1, """{"list_id":1,"name":"Knife","checked":true}""")), ReadyListItem.fromRecord(rec(2, """{"list_id":1,"name":"Rope"}""")))
            ),
            // Only what is packed counts as a kit.
            ReadyListWithItems(
                ReadyList.fromRecord(rec(2, """{"name":"Leaving home","kind":"checklist"}""")),
                listOf(ReadyListItem.fromRecord(rec(3, """{"list_id":2,"name":"Gas off"}""")))
            )
        ),
        scenarios = if (empty) emptyList() else listOf(
            ReadyScenarioWithSteps(
                ReadyScenario.fromRecord(rec(1, """{"name":"Blackout"}""")),
                (1..4L).map { ReadyScenarioStep.fromRecord(rec(it, """{"scenario_id":1,"phase":"prepare","text":"s","done":${it == 1L}}""")) }
            )
        ),
        tasks = if (empty) emptyList() else listOf(
            ReadyTask.fromRecord(rec(1, """{"title":"Late","due_date":"2020-01-01"}""")),
            ReadyTask.fromRecord(rec(2, """{"title":"Some day"}""")),
            ReadyTask.fromRecord(rec(3, """{"title":"Finished","done":true}"""))
        ),
        contacts = if (empty) emptyList() else listOf(ReadyContact.fromRecord(rec(1, """{"name":"Aunt","role":"out-of-area"}"""))),
        meetingPoints = if (empty) emptyList() else listOf(ReadyMeetingPoint.fromRecord(rec(1, """{"name":"Church"}"""))),
        paceCount = if (empty) 0 else 4,
        hubIsBehind = behind
    )

    private fun ReadyDashboardMetrics.score(key: String) = areas.first { it.key == key }.score

    @Test
    fun `areas are scored as on the hub`() {
        val m = metrics()
        assertEquals(0.5, m.score("kits")!!, 0.001)
        assertEquals(0.25, m.score("plans")!!, 0.001)
        assertEquals(0.5, m.score("maintenance")!!, 0.001)
        assertEquals(0.4 / 3 + 0.2 + 0.1 + 0.2, m.score("comms")!!, 0.001)
        assertEquals((0.5 * 1.5 + 0.25 * 1.5 + 0.5 * 0.5 + (0.4 / 3 + 0.5) * 1) / 4.5, m.overallScore, 0.001)
    }

    @Test
    fun `what was not started has no score instead of zero`() {
        val m = metrics(empty = true)
        listOf("plans", "kits", "documents", "maintenance", "water").forEach { assertNull(it, m.score(it)) }
    }

    @Test
    fun `the hub's scores are rounded, and set aside while changes wait to be sent`() {
        val hub = ServerDashboardCache.parse("""{"readiness":{"overall":0.57,"areas":{"kits":{"score":0.29,"detail":"of before"},"documents":{"score":0.8,"detail":"vault"}}}}""")!!
        assertEquals(57, hub.overallPercent)
        assertEquals(0.29, metrics(hub = hub).score("kits")!!, 0.0001)
        val behind = metrics(hub = hub, behind = true)
        assertEquals(0.5, behind.score("kits")!!, 0.0001)
        assertEquals("1/2 items packed", behind.areas.first { it.key == "kits" }.detail)
        assertEquals("only the hub knows the vault", 0.8, behind.score("documents")!!, 0.0001)
    }

    @Test
    fun `moments are written in universal time and shown in local time`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Toronto"))
        val now = com.example.data.model.HubAlerts.isoMillis(ReadyDateUtil.nowIsoUtc())!!
        assertTrue("off by ${System.currentTimeMillis() - now} ms", kotlin.math.abs(System.currentTimeMillis() - now) < 5_000)
        assertEquals("2026-12-30 22:15", ReadyDateUtil.localDateTime("2026-12-31T03:15:09.120Z"))
        assertEquals("2026-12-30 22:15", ReadyDateUtil.localDateTime("2026-12-30T22:15"))
        assertEquals("yesterday", ReadyDateUtil.localDateTime("yesterday"))
    }
}
