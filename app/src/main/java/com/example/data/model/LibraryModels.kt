package com.example.data.model

import com.example.data.local.LibraryMap
import org.json.JSONObject

/** Something on the Library shelf: on this phone, or on the Hub ([onHub]). Field names follow the Hub's `/api/library`. */
data class LibraryItem(
    val id: Long,
    val title: String,
    /** zim, pdf, epub, text, html, image, media, mbtiles, pmtiles or other; empty while it downloads. */
    val kind: String = "",
    val author: String = "",
    val category: String = "",
    val language: String = "",
    val description: String = "",
    val name: String = "",
    val size: Long? = null,
    val received: Long = 0,
    val status: String = READY,
    val error: String = "",
    val pages: Int? = null,
    /** How many documents, for an archive that is a collection of files. */
    val docs: Int? = null,
    val favorite: Boolean = false,
    val sourceUrl: String = "",
    /** The text of an archive or PDF, for the search: ready, queued, working (or again) or off; scan, locked or failed for a PDF without any. Empty for other kinds. */
    val fulltext: String = "",
    val progress: Float? = null,
    val onHub: Boolean = false,
    // ---- Only for items on this phone ----
    /** File in the app's library folder; empty when it is read where it is ([uri]). */
    val file: String = "",
    val uri: String = "",
    val etag: String = "",
    /** The Hub's item this is a copy of. */
    val hubId: Long? = null,
    /** Where reading stopped: a page's path, or a page number. */
    val place: String = "",
    val addedAt: Long = 0,
    /** The tiles of a Kiwix map: it opens on the offline map, not in the reader. */
    val map: LibraryMap? = null,
    /** False for an archive added by a version that did not look for a map in it yet. */
    val mapChecked: Boolean = true,
    /** Its number among the Hub's maps, when the Hub shows it on its map. */
    val hubMap: Long? = null,
    /** Its way to the Hub: [QUEUED], [DOWNLOADING] (being sent) or [ERROR]; empty when it is not being sent. */
    val send: String = "",
    /** Why it was not sent, or what it waits for. */
    val sendError: String = "",
    val sent: Long = 0,
    /** The Hub's name for an upload that is not complete, to go on with it. */
    val uploadId: String = "",
    /** What is in it (`Print.key`), for one that comes from phones nearby. */
    val near: String = ""
) {
    val key: String get() = (if (onHub) "hub:" else "phone:") + id
    val isReady: Boolean get() = status == READY || (onHub && status == "indexing")
    val isMap: Boolean get() = map != null || hubMap != null
    /** The map screen's name for it (see `HubMap.sourceKey`), when it is a map. */
    val mapKey: String? get() = when { map != null -> "lib$id"; hubMap == null -> null; kind == "pdf" -> "pdf$hubMap"; else -> "hub$hubMap" }
    val sending: Boolean get() = send == QUEUED || send == DOWNLOADING
    val downloading: Boolean get() = status == QUEUED || status == DOWNLOADING

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("kind", kind).put("author", author).put("category", category).put("language", language)
        .put("description", description).put("name", name).put("size", size ?: JSONObject.NULL).put("received", received).put("status", status)
        .put("error", error).put("pages", pages ?: JSONObject.NULL).put("docs", docs ?: JSONObject.NULL).put("favorite", favorite)
        .put("source_url", sourceUrl).put("fulltext", fulltext).put("file", file).put("uri", uri).put("etag", etag)
        .put("hub_id", hubId ?: JSONObject.NULL).put("place", place).put("added_at", addedAt)
        .put("send", send).put("send_error", sendError).put("upload_id", uploadId).put("near", near)
        .put("hub_map", hubMap ?: JSONObject.NULL).apply { if (mapChecked) put("map", map?.toJson() ?: JSONObject.NULL) }

    companion object {
        const val READY = "ready"
        const val QUEUED = "queued"
        const val DOWNLOADING = "downloading"
        const val PAUSED = "paused"
        const val ERROR = "error"

        fun fromJson(o: JSONObject, onHub: Boolean = false): LibraryItem {
            fun s(k: String) = if (o.isNull(k)) "" else o.optString(k)
            fun l(k: String) = if (o.isNull(k)) null else o.optLong(k)
            return LibraryItem(
                id = o.optLong("id"), title = s("title"), kind = s("kind"), author = s("author"), category = s("category"), language = s("language"),
                description = s("description"), name = s("name"), size = l("size"), received = o.optLong("received"), status = s("status").ifEmpty { READY },
                error = s("error"), pages = l("pages")?.toInt(), docs = l("docs")?.toInt(), favorite = o.optBoolean("favorite"), sourceUrl = s("source_url"),
                fulltext = s("fulltext"), progress = if (o.isNull("progress")) null else o.optDouble("progress").toFloat().takeIf { !it.isNaN() }, onHub = onHub,
                file = s("file"), uri = s("uri"), etag = s("etag"), hubId = l("hub_id"), place = s("place"), addedAt = o.optLong("added_at"),
                map = if (onHub) null else LibraryMap.fromJson(o.optJSONObject("map")), mapChecked = onHub || o.has("map"), hubMap = l(if (onHub) "map" else "hub_map"),
                send = if (onHub) "" else s("send"), sendError = if (onHub) "" else s("send_error"), uploadId = if (onHub) "" else s("upload_id"), near = if (onHub) "" else s("near")
            )
        }
    }
}

/** A page or a document found by a search. */
data class LibraryHit(
    /** [LibraryItem.key] of what it is in. */
    val key: String,
    val itemTitle: String,
    val kind: String,
    val title: String,
    val snippet: String = "",
    val path: String? = null,
    val page: Int? = null,
    /** The item itself matches, not a page of it. */
    val whole: Boolean = false,
    /** Only some of the words are there. */
    val loose: Boolean = false,
    /** Latitude and longitude, for a place in a map. */
    val at: Pair<Double, Double>? = null
)

/** A file being copied into the library, or sent to the Hub. */
data class LibraryTransfer(val name: String, val toHub: Boolean, val fraction: Float?)
