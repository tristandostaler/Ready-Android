package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ReadyPlanSettings
import com.example.data.repository.FieldsteadRepository.HubMap
import com.example.ui.screens.MapFocus
import com.example.ui.screens.MapMath
import com.example.ui.screens.OfflineMapScreen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections
import kotlin.math.floor

/** The map opens on where the phone is, or on home when that is not known. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineMapOpeningTest {
    @get:Rule
    val compose = createComposeRule()

    private val home = 45.5017 to -73.5673
    private val me = 46.8139 to -71.2080
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val locations = shadowOf(app.getSystemService(Context.LOCATION_SERVICE) as LocationManager)
    /** Every tile the map looked for: which places it has shown. */
    private val asked: MutableSet<Triple<Int, Int, Int>> = Collections.synchronizedSet(HashSet())

    private fun allow() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        locations.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
    }

    private fun fix(at: Pair<Double, Double>, ageMs: Long = 0) = Location(LocationManager.GPS_PROVIDER).apply {
        latitude = at.first; longitude = at.second; accuracy = 5f; time = System.currentTimeMillis() - ageMs
    }

    private fun showed(at: Pair<Double, Double>, z: Int): Boolean {
        compose.waitForIdle()
        val n = 1 shl z
        return Triple(z, floor(MapMath.lonToMx(at.second) * n).toInt(), floor(MapMath.latToMy(at.first) * n).toInt()) in asked
    }

    @Composable
    private fun Screen(focus: MapFocus? = null, maps: List<HubMap> = emptyList(), homeAt: Pair<Double, Double>? = home) {
        OfflineMapScreen(
            planSettings = ReadyPlanSettings(homeLat = homeAt?.first, homeLon = homeAt?.second),
            meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = emptyList(), localMaps = maps,
            onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {},
            isTileCached = { _, z, x, y -> asked += Triple(z, x, y); false },
            loadSavedTile = { _, _, _, _ -> null }, loadTile = { _, _, _, _ -> null },
            tileCacheSize = { 0L }, onClearTileCache = {},
            isOnline = false, onBack = {}, onRefreshHubMaps = {},
            onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
            onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
            onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
            onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
            geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {}, focus = focus
        )
    }

    private fun eventually(what: () -> Boolean) = compose.waitUntil(10_000) { what() }

    private fun arrives(at: Pair<Double, Double>) { compose.runOnUiThread { locations.simulateLocation(fix(at)) }; compose.waitForIdle() }

    @Test
    fun opensOnThePhone() {
        allow(); locations.setLastKnownLocation(LocationManager.GPS_PROVIDER, fix(me, 5 * 60_000))
        compose.setContent { Screen() }
        eventually { showed(me, 15) }
    }

    @Test
    fun opensOnHomeWithoutPermission() {
        locations.setLastKnownLocation(LocationManager.GPS_PROVIDER, fix(me))
        compose.setContent { Screen() }
        eventually { showed(home, 13) }
        assertFalse(showed(me, 15))
    }

    @Test
    fun opensOnHomeUntilThereIsAPosition() {
        allow(); locations.setLastKnownLocation(LocationManager.GPS_PROVIDER, fix(me, 24 * 60 * 60_000L)) // yesterday's
        compose.setContent { Screen() }
        eventually { showed(home, 13) }
        assertFalse(showed(me, 15))
        arrives(me)
        eventually { showed(me, 15) }
        // Only the first one: the map does not run after the phone.
        val later = 47.5 to -70.5
        arrives(later)
        assertFalse(showed(later, 15))
    }

    @Test
    fun staysWhereTheUserMovedIt() {
        allow()
        compose.setContent { Screen() }
        eventually { showed(home, 13) }
        compose.onNodeWithContentDescription("Zoom in").performClick()
        arrives(me)
        assertFalse(showed(me, 15))
    }

    @Test
    fun staysOnThePlaceAskedFor() {
        allow(); locations.setLastKnownLocation(LocationManager.GPS_PROVIDER, fix(me))
        val place = 44.0 to -75.0
        val focus = mutableStateOf<MapFocus?>(MapFocus(label = "Cabin", lat = place.first, lon = place.second))
        compose.setContent { Screen(focus.value) }
        eventually { showed(place, 15) }
        focus.value = null
        arrives(me)
        assertFalse(showed(me, 15))
    }

    @Test
    fun opensOnHomeWhenThePhoneIsOutsideTheMap() {
        allow(); locations.setLastKnownLocation(LocationManager.GPS_PROVIDER, fix(me))
        val town = HubMap(
            id = 1, name = "Town", kind = "mbtiles", format = "png", minZoom = 0, maxZoom = 16,
            bounds = doubleArrayOf(-74.0, 45.0, -73.0, 46.0), centerLat = 45.5, centerLon = -73.5, centerZoom = 10, attribution = "", local = true
        )
        compose.setContent { Screen(maps = listOf(town)) }
        eventually { showed(home, 13) }
        assertFalse(showed(me, 15))
    }

    @Test
    fun opensOnThePhoneWithoutAHome() {
        allow(); locations.setLastKnownLocation(LocationManager.GPS_PROVIDER, fix(me))
        compose.setContent { Screen(homeAt = null) }
        eventually { showed(me, 15) }
        assertTrue(showed(me, 15))
    }
}
