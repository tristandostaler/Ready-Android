package com.example

import com.example.data.model.ReadyRecordEntity
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyTask
import com.example.data.repository.GeneratorRuns
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The same cases as the Hub's test/generatorruns.test.mjs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GeneratorRunsTest {
    private val today = "2026-12-24"

    private fun record(collection: String, id: Long, fields: JSONObject, o: Array<out Pair<String, Any?>>) = ReadyRecordEntity(
        collection = collection, recordId = id, payloadJson = o.fold(fields) { j, (k, v) -> j.put(k, v ?: JSONObject.NULL) }.toString()
    )
    private fun g(vararg o: Pair<String, Any?>) = ReadyGenerator.fromRecord(
        record("generators", 1, JSONObject().put("name", "Firman").put("last_run", "2026-10-01").put("created_at", "2026-01-01 10:00:00"), o)
    )
    private fun t(vararg o: Pair<String, Any?>, id: Long = 1) = ReadyTask.fromRecord(
        record("tasks", id, JSONObject().put("title", "Run generator under load for 20 min").put("interval_days", 365).put("done", false), o)
    )

    @Test
    fun `without a setting or a task every 30 days`() {
        assertEquals(GeneratorRuns(30, null, "2026-10-01", "2026-10-31", isDue = true, late = true), GeneratorRuns.of(g(), emptyList(), today))
        assertFalse(GeneratorRuns.of(g("last_run" to "2026-11-14"), emptyList(), today).late)
        assertFalse(GeneratorRuns.of(g("last_run" to today), emptyList(), today).isDue)
    }

    @Test
    fun `follows the recurring task and its date`() {
        val r = GeneratorRuns.of(g(), listOf(t()), today)
        assertEquals(365, r.every)
        assertEquals("2027-10-01", r.due)
        assertFalse(r.isDue)
        assertEquals("Test every 365 days (from your task) · next 2027-10-01", r.text)
        assertEquals("2026-11-30", GeneratorRuns.of(g(), listOf(t("interval_days" to 60)), today).due)
        assertEquals("2027-05-01", GeneratorRuns.of(g("last_run" to null), listOf(t("due_date" to "2027-05-01")), today).due)
        assertEquals("ticking off the task is a run", "2027-12-01", GeneratorRuns.of(g("last_run" to "2025-01-01"), listOf(t("last_done" to "2026-12-01")), today).due)
    }

    @Test
    fun `the generator's own setting wins and 0 turns reminders off`() {
        val own = GeneratorRuns.of(g("run_every_days" to 90), listOf(t()), today)
        assertEquals(90, own.every)
        assertNull(own.task)
        assertEquals("2026-12-30", own.due)
        assertNull(GeneratorRuns.of(g("run_every_days" to 0), emptyList(), today).due)
    }

    @Test
    fun `which task counts`() {
        assertNull(GeneratorRuns.runTask(g(), listOf(t("title" to "Change generator oil"))))
        assertNull(GeneratorRuns.runTask(g(), listOf(t("interval_days" to null))))
        assertNull(GeneratorRuns.runTask(g(), listOf(t("done" to true))))
        assertEquals(1L, GeneratorRuns.runTask(g(), listOf(t("title" to "Démarrer la génératrice")))?.id)
        assertEquals("the one that names it", 2L, GeneratorRuns.runTask(g(), listOf(t(), t("title" to "Test Firman", "interval_days" to 400, id = 2)))?.id)
    }

    @Test
    fun `never run gives a new one two weeks`() {
        assertTrue(GeneratorRuns.of(g("last_run" to null), emptyList(), today).isDue)
        assertNull(GeneratorRuns.of(g("last_run" to null, "created_at" to "2026-12-20 10:00:00"), emptyList(), today).due)
    }
}
