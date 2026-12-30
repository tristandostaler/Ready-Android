package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyPowerStation
import com.example.data.model.ReadyRecordEntity
import com.example.data.repository.ReadyNeeds
import com.example.ui.screens.PowerScreen
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How long stored power and fuel last. The expected figures and sentences were produced by the Hub's
 * server/calc.mjs (computeNeeds and readiness) from the same records.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1600dp")
class PowerPlanTest {
    @get:Rule
    val compose = createComposeRule()

    private fun rec(collection: String, id: Long, json: String) =
        ReadyRecordEntity(collection = collection, recordId = id, payloadJson = json)

    private val stations = listOf(
        """{"name":"Delta","capacity_wh":2048,"output_w":2400,"usable_percent":85,"charge_percent":60,"solar_input_w":1000,"solar_panel_w":400,"generator_charging":true,"ac_charge_w":1800}""",
        """{"name":"River","capacity_wh":256,"output_w":300,"quantity":2,"charge_percent":100,"solar_input_w":110,"solar_panel_w":300,"generator_charging":1}"""
    ).mapIndexed { i, j -> ReadyPowerStation.fromEntity(rec("power_stations", i + 1L, j)) }
    private val loads = listOf(
        """{"name":"Fridge","watts":60,"hours_per_day":24,"essential":true}""",
        """{"name":"Lights","watts":10,"hours_per_day":5,"quantity":4,"essential":true}""",
        """{"name":"Heater","watts":2600,"hours_per_day":1,"essential":false}""",
        """{"name":"Pump","watts":750,"hours_per_day":1,"source":"generator"}""",
        """{"name":"Blower","watts":600,"hours_per_day":8,"source":"generator"}"""
    ).mapIndexed { i, j -> ReadyPowerLoad.fromRecord(rec("power_loads", i + 1L, j)) }
    private val generators = listOf(
        ReadyGenerator.fromRecord(rec("generators", 1, """{"name":"Firman","kind":"inverter","fuel":"dual-fuel","runs_on":"propane","running_w":3000,"surge_w":3300}"""))
    )
    private val inventory = listOf(ReadyInventoryItem.fromRecord(rec("inventory", 1, """{"name":"Gas","category":"Fuel","qty":40,"unit":"L"}""")))
    private val settings = ReadyPlanSettings.fromJson(JSONObject("""{"solar_sun_hours":3,"generator_l_per_kwh":0.4}""")).power

    @Test
    fun `stored power matches the hub`() {
        val s = ReadyNeeds.storedPower(stations, loads, 14, settings)
        assertEquals(ReadyNeeds.PowerEnergy(59360.0, 19530.0, 2176.0, 37654.0, 0.0, 15.1, 7.8), s.energy)
        assertEquals(listOf(2176.0, 1480.0, 4240.0, 1640.0, 1395.0), listOf(s.usableWh, s.nowWh, s.dailyWh, s.essentialDailyWh, s.solarWhPerDay))
        assertEquals(listOf(0.8, 0.5, 8.9), listOf(s.daysFull, s.daysNow, s.essentialDaysFull))
        assertEquals(listOf(5550.0, 1350.0, 2400.0, 2700.0), listOf(s.generatorDailyWh, s.generatorAllAtOnceW, s.maxOutputW, s.allAtOnceW))
        assertEquals(setOf(3L), s.tooBig)
        assertFalse(s.solarCoversEssential)
    }

    @Test
    fun `more panels match the hub`() {
        val s = ReadyNeeds.storedPower(stations, loads, 14, settings, extraSolarW = 800.0)
        assertEquals(ReadyNeeds.PowerEnergy(59360.0, 44730.0, 2176.0, 12454.0, 0.0, 5.0, 17.9), s.energy)
        assertEquals(listOf(2.1, 1.4, Double.POSITIVE_INFINITY), listOf(s.daysFull, s.daysNow, s.essentialDaysFull))
        assertTrue(s.solarCoversEssential)
        assertFalse(s.solarCovers)
    }

    @Test
    fun `fuel, generator plan and readiness match the hub`() {
        val s = ReadyNeeds.storedPower(stations, loads, 14, settings)
        val f = ReadyNeeds.fuel(s, generators, inventory, 14, settings)
        assertEquals(listOf(46.2, 40.0, 31.1, 15.1), listOf(f.needL, f.haveL, f.applianceL, f.stationL))
        assertEquals(12.1, f.daysCovered!!, 0.001)
        val g = ReadyNeeds.generatorPlan(s, generators, stations, loads, 14)!!
        assertEquals(listOf(2700.0, 2970.0, 1350.0, 810.0, 3.3), listOf(g.runningW, g.surgeW, g.applianceW, g.spareW, g.rechargeHours))
        assertEquals(
            listOf(
                "On propane it gives about 2,700 W instead of 3,000 W on gasoline. Propane keeps for years without stabilizer.",
                "With the appliances running, about 810 W is left for charging. Charge one station at a time: Delta (60%), then River.",
                "Lower Delta’s AC charging to about 810 W in its app or settings, or charge it while the appliances are off.",
                "Add each station’s AC charging watts to plan charging time more precisely.",
                "Recharging the stations takes about 3.3 h of generator time a day.",
                "Use eco mode while charging to save fuel; turn it off before starting a motor such as a pump or fridge."
            ),
            g.tips
        )
        val area = ReadyNeeds.powerArea(emptyList(), inventory, stations, loads, 14, generators, settings)
        assertEquals("power stations last 99.7 of 14 days with generator recharging", area.detail)
        assertEquals(1.0, area.score!!, 0.0)
    }

    @Test
    fun `burn rate sizes the fuel when nothing runs from the generator`() {
        val none = ReadyNeeds.storedPower(emptyList(), emptyList(), 10)
        assertNull(ReadyNeeds.fuel(none, emptyList(), inventory, 10).daysCovered)
        assertFalse(ReadyNeeds.fuel(none, emptyList(), inventory, 10).planned)
        val f = ReadyNeeds.fuel(none, emptyList(), inventory, 10, ReadyNeeds.PowerSettings(fuelLPerHour = 1.0))
        assertEquals(60.0, f.needL, 0.0)
        assertEquals(6.7, f.daysCovered!!, 0.0)
    }

    private val saved = mutableListOf<Triple<String, Long?, JSONObject>>()

    private fun show() = compose.setContent {
        PowerScreen(
            powerStations = stations, generators = generators, powerLoads = loads, powerDevices = emptyList(),
            onBack = {}, onSaveRecord = { c, id, f -> saved += Triple(c, id, f) }, onUpdateStationCharge = { _, _ -> },
            onDeleteStation = {}, onExerciseGenerator = {}, onDeleteGenerator = {}, onDeletePowerLoad = {},
            onCreateDevice = { _, _, _, _, _, _ -> }, onUpdateDevice = { _, _, _, _, _, _, _ -> }, onDeleteDevice = {},
            inventory = inventory, targetDays = 14, powerSettings = settings
        )
    }

    private fun scrollTo(tag: String) = compose.onNodeWithTag("power_list").performScrollToNode(hasTestTag(tag))

    @Test
    fun `the page opens on how long it lasts`() {
        show()
        compose.onNodeWithText("8.9 of 14 days").assertIsDisplayed()
        compose.onNodeWithText("Recharged from the generator (15.1 L fuel)").assertExists()
        scrollTo("power_plan_generator")
        compose.onNodeWithText("12.1 of 14 days").assertExists()
        scrollTo("power_plan_loads")
        compose.onNodeWithText("On stored power").assertExists()
        compose.onNodeWithText("On the generator").assertExists()
    }

    // A text field in a dialog never goes idle under Robolectric on the tall screen used above.
    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun `a load can be moved to the generator`() {
        show()
        scrollTo("power_plan_loads")
        compose.onNodeWithText("Fridge").performClick()
        compose.onNodeWithText("Generator").performScrollTo().performClick()
        compose.onNodeWithTag("power_editor_save").performClick()
        compose.onNodeWithTag("power_editor_save").assertDoesNotExist()
        val (collection, id, fields) = saved.single()
        assertEquals(ReadyCollections.POWER_LOADS, collection)
        assertEquals(1L, id)
        assertEquals("generator", fields.getString("source"))
        assertEquals(60.0, fields.getDouble("watts"), 0.0)
    }

    @Test
    fun `extra panels are simulated and not saved`() {
        show()
        compose.onNodeWithTag("power_extra_solar").performScrollTo().performTextInput("800")
        assertEquals(1, compose.onAllNodesWithText("∞ of 14 days").fetchSemanticsNodes().size)
        assertTrue(saved.isEmpty())
    }

    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun `editing a station keeps its panels, solar limit and generator charging apart`() {
        show()
        compose.onNodeWithText("Stations (2)").performClick()
        compose.onNodeWithTag("station_edit_1").performClick()
        compose.onNodeWithTag("station_generator_charging").performScrollTo().performClick()
        compose.onNodeWithTag("power_editor_save").performClick()
        val (collection, id, fields) = saved.single()
        assertEquals(ReadyCollections.POWER_STATIONS, collection)
        assertEquals(1L, id)
        assertFalse(fields.getBoolean("generator_charging"))
        assertEquals(listOf(400.0, 1000.0, 1800.0, 2048.0), listOf("solar_panel_w", "solar_input_w", "ac_charge_w", "capacity_wh").map(fields::getDouble))
        assertTrue(fields.isNull("surge_w"))
        assertFalse(fields.has("last_charged"))
    }
}
