package com.example.data.local

/**
 * A map downloaded tile by tile and kept on the phone as it is viewed. [key] is its map source key, and the folder
 * its tiles are in; [hubKey] is what the Hub calls it in its default map setting.
 */
data class OnlineMap(
    val key: String,
    val name: String,
    /** Who makes it, and what it shows. */
    val by: String,
    val about: String,
    val maxZoom: Int,
    /** About how large one tile is, for estimates. */
    val tileBytes: Long,
    val attribution: String,
    private val url: String,
    /** See-through tiles with the names, drawn over the map. */
    private val labels: String? = null,
    /** Some places have no picture at the closest zooms (the service answers 404 there). */
    val hasGaps: Boolean = false,
    val hubKey: String = key
) {
    fun tileUrl(z: Int, x: Int, y: Int) = fill(url, z, x, y)
    fun labelsUrl(z: Int, x: Int, y: Int) = labels?.let { fill(it, z, x, y) }
    private fun fill(t: String, z: Int, x: Int, y: Int) = t.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
}

/** The online maps to choose from. Ported from the Hub's `ONLINE_MAPS` in `shared/maptiles.mjs`: change both. */
object OnlineMaps {
    /** New tiles one "Save this area" may download, as on the Hub (`AREA_TILE_LIMIT`): the online map services do not allow bulk downloads. */
    const val AREA_TILE_LIMIT = 10_000

    /** Saving an area stops once the map service has refused this many tiles in a row, as on the Hub (`REFUSALS_LIMIT`). */
    const val REFUSALS_LIMIT = 20

    private const val ESRI = "https://services.arcgisonline.com/arcgis/rest/services"
    // Without blankTile=false Esri sends a "Map data not yet available" picture where it has nothing.
    private const val ESRI_TILE = "MapServer/tile/{z}/{y}/{x}?blankTile=false"

    val STREET = OnlineMap(
        "osm", "Street map", "OpenStreetMap", "streets and places", 19, 20_000L, "© OpenStreetMap contributors",
        "https://tile.openstreetmap.org/{z}/{x}/{y}.png", hubKey = "online"
    )

    val ALL = listOf(
        STREET,
        OnlineMap(
            "opentopo", "Topographic map", "OpenTopoMap", "contour lines, trails and relief", 17, 40_000L,
            "Map data: © OpenStreetMap contributors, SRTM | Map style: © OpenTopoMap (CC-BY-SA)",
            "https://a.tile.opentopomap.org/{z}/{x}/{y}.png"
        ),
        OnlineMap(
            "esri-dark", "Dark map", "Esri", "easy on the eyes at night", 16, 12_000L,
            "Powered by Esri | Esri, HERE, Garmin, © OpenStreetMap contributors, and the GIS user community",
            "$ESRI/Canvas/World_Dark_Gray_Base/$ESRI_TILE", "$ESRI/Canvas/World_Dark_Gray_Reference/$ESRI_TILE", hasGaps = true
        ),
        OnlineMap(
            "esri-satellite", "Satellite", "Esri", "pictures from above", 19, 20_000L,
            "Powered by Esri | Esri, Vantor, Earthstar Geographics, and the GIS User Community",
            "$ESRI/World_Imagery/$ESRI_TILE", hasGaps = true
        )
    )

    fun byKey(key: String): OnlineMap? = ALL.firstOrNull { it.key == key }
    fun byHubKey(key: String): OnlineMap? = ALL.firstOrNull { it.hubKey == key }
}
