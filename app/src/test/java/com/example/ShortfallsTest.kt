package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.HouseholdSettings
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyCashStash
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyList
import com.example.data.model.ReadyListItem
import com.example.data.model.ReadyListWithItems
import com.example.data.model.ReadyMedication
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyPowerDevice
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyRecordEntity
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.ReadyNeeds
import com.example.data.repository.ReadyReadinessCalculator
import com.example.ui.screens.ShoppingScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What is missing for the goal. The expected lines were produced by shortfalls() in the Hub's server/calc.mjs from the same records. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1200dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShortfallsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun rec(id: Long, json: String) = ReadyRecordEntity("x", id, json)
    private fun <T> rows(vararg json: String, parse: (ReadyRecordEntity) -> T) = json.mapIndexed { i, j -> parse(rec(i + 1L, j)) }

    private fun metrics(units: String): ReadyDashboardMetrics = ReadyReadinessCalculator.compute(
        settings = HouseholdSettings(targetDays = 14, units = units, currency = "CAD", cashTarget = 1000.0),
        serverDash = null,
        inventory = rows(
            """{"name":"Rice","category":"Food","qty":4,"unit":"kg","target_qty":10.5,"calories_per_unit":3600}""",
            """{"name":"Jugs","category":"Water","qty":3,"unit":"gal"}""",
            """{"name":"Bandages","category":"Medical","qty":2,"unit":"boxes","expiry_date":"2020-01-01","target_qty":3}""",
            """{"name":"AAs","category":"Batteries","qty":4,"unit":"pcs","battery_type":"AA"}""",
            parse = ReadyInventoryItem::fromRecord
        ),
        lists = emptyList(), scenarios = emptyList(), tasks = emptyList(), contacts = emptyList(), meetingPoints = emptyList(),
        radioChannels = emptyList(), documents = emptyList(), skills = emptyList(), powerStations = emptyList(),
        members = rows("""{"name":"Sam","kind":"adult"}""", """{"name":"Rex","kind":"dog"}""", parse = ReadyMember::fromRecord),
        medications = rows(
            """{"member_id":1,"name":"Metformin","qty":30,"unit":"tablets","per_day":2,"counted_on":"${ReadyDateUtil.millisToIsoDate(System.currentTimeMillis() - 10 * 86_400_000L)}"}""",
            """{"member_id":1,"name":"Ibuprofen","qty":0,"unit":"tablets","per_day":1}""",
            """{"member_id":99,"name":"Of someone removed","qty":0,"unit":"tablets","per_day":1}""",
            parse = ReadyMedication::fromRecord
        ),
        powerDevices = rows(
            """{"name":"Lantern","battery_type":"AA","batteries_per_set":4,"hours_per_day":4,"runtime_hours":20,"quantity":2}""",
            parse = ReadyPowerDevice::fromEntity
        ),
        generators = rows("""{"name":"Honda","running_w":2000}""", parse = ReadyGenerator::fromRecord),
        powerLoads = rows("""{"name":"Pump","watts":750,"hours_per_day":2,"source":"generator"}""", parse = ReadyPowerLoad::fromRecord),
        cashStashes = rows(
            """{"location":"Safe","amount":200,"currency":"CAD"}""", """{"location":"Car","amount":500,"currency":"USD"}""",
            parse = ReadyCashStash::fromRecord
        )
    )

    private fun lines(units: String) = metrics(units).shortfalls.map { "${ReadyNeeds.plain(it.qty).replace(",", "")}|${it.name}|${it.unit}|${it.category}|${it.reason}" }

    private fun expected(water: String, fuel: String) = listOf(
        "6.5|Rice|kg|Food|Below target",
        "1|Bandages|boxes|Medical|Below target",
        "2|Bandages (replace expired)|boxes|Medical|Expired 2020-01-01",
        "18|Metformin (Sam)|tablets|Medical|14-day supply",
        "14|Ibuprofen (Sam)|tablets|Medical|14-day supply",
        "$water|Water|14-day goal",
        "29000|Shelf-stable food|kcal|Food|14-day goal (~10 household-days)",
        "20|AA batteries|pcs|Batteries|14-day device runtime",
        "$fuel|Fuel|14-day generator use",
        "800|Emergency cash (small bills)|CAD|Documents & Money|Cash goal"
    )

    @Test
    fun `the list matches the hub`() {
        assertEquals(expected("63|Drinking water|L", "11|Generator fuel (stabilized)|L"), lines("metric"))
        assertEquals(expected("17|Drinking water|gal", "3|Generator fuel (stabilized)|gal"), lines("imperial"))
        assertEquals("cash in another currency does not count", 200.0, metrics("metric").cashHave, 0.0)
    }

    @Test
    fun `nothing is added twice`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        try {
            val repo = FieldsteadRepository(
                context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
                db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), ThemePreferences(context)
            )
            val all = metrics("metric").shortfalls
            assertEquals(1, repo.addShortfallsToShoppingOfflineFirst(all.filter { it.name == "Drinking water" }))
            assertEquals(all.size - 1, repo.addShortfallsToShoppingOfflineFirst(all))
            assertEquals(0, repo.addShortfallsToShoppingOfflineFirst(all))
            val items = db.readyRecordDao().getAllForCollection(ReadyCollections.LIST_ITEMS).map(ReadyListItem::fromRecord)
            val water = items.single { it.name == "Drinking water" }
            assertEquals(listOf("63.0", "L", "high", "14-day goal"), listOf(water.qty.toString(), water.unit, water.priority, water.notes))
            assertEquals(1, db.readyRecordDao().getAllForCollection(ReadyCollections.LISTS).size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `one line can be added alone and opens where it comes from`() {
        var added: ReadyNeeds.Shortfall? = null
        var opened = ""
        val list = ReadyListWithItems(
            ReadyList.fromRecord(rec(1, """{"name":"Shopping list","kind":"shopping"}""")),
            listOf(ReadyListItem.fromRecord(rec(1, """{"list_id":1,"name":"Rice","qty":6.5}""")))
        )
        compose.setContent {
            ShoppingScreen(
                shoppingLists = listOf(list), onBack = {}, shortfalls = metrics("metric").shortfalls,
                onAddShortfall = { added = it }, onOpenRoute = { opened = it },
                onToggleItem = {}, onUpdateItem = { _, _, _, _, _, _ -> }, onDeleteItem = {}, onAddItem = { _, _, _, _ -> }, onCreateShoppingList = {}
            )
        }
        compose.onNodeWithContentDescription("Rice is on the list").assertIsDisplayed()
        compose.onNodeWithContentDescription("Add Drinking water to the list").performClick()
        assertEquals("Drinking water", added?.name)
        compose.onNodeWithText("Drinking water").performClick()
        assertEquals("supplies_water", opened)
        compose.onNodeWithText("Show all 10").performClick()
        compose.onNodeWithText("Emergency cash (small bills)").assertIsDisplayed()
        saveScreen(compose, "shopping")
    }
}
