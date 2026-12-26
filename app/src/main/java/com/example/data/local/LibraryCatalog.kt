package com.example.data.local

/** Something the Library page suggests to download. The list itself is generated: LibrarySuggestions.kt. */
data class LibrarySuggestion(
    val key: String,
    val title: String,
    val about: String,
    val category: String,
    val icon: String,
    /** Name in the Kiwix catalogue: looked up when chosen, because file names carry a date and old ones disappear. */
    val kiwix: String? = null,
    val flavour: String? = null,
    val url: String? = null,
    /** Size when the list was made, to help choosing. */
    val mb: Int? = null,
    val lang: String? = null
)

/** An archive of the public Kiwix catalogue. */
data class KiwixArchive(
    val name: String, val flavour: String, val title: String, val about: String, val lang: String,
    val size: Long?, val url: String, val articles: Long?, val updated: String, val category: String
)

/** The Kiwix catalogue. Ported from the Hub's `shared/library-catalog.mjs`: change both. */
object LibraryCatalog {
    const val ORIGIN = "https://opds.library.kiwix.org"

    private fun inner(xml: String, name: String): String =
        Regex("<(?:\\w+:)?$name\\b[^>]*>([\\s\\S]*?)</(?:\\w+:)?$name>", RegexOption.IGNORE_CASE).find(xml)?.let { plainText(it.groupValues[1]) }.orEmpty()

    /** Entries of a catalogue page (OPDS, an Atom feed), and how many there are in all. */
    fun parse(xml: String): Pair<Int, List<KiwixArchive>> {
        val total = inner(xml.split(Regex("<entry\\b", RegexOption.IGNORE_CASE), 2)[0], "totalResults").toIntOrNull() ?: 0
        val items = Regex("<entry\\b[^>]*>([\\s\\S]*?)</entry>", RegexOption.IGNORE_CASE).findAll(xml).mapNotNull { m ->
            val e = m.groupValues[1]
            val link = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(e).map { it.value }
                .firstOrNull { it.contains("opds-spec.org/acquisition", true) || it.contains("application/x-zim", true) } ?: return@mapNotNull null
            val url = attrOf(link, "href").orEmpty().replace(Regex("\\.(meta4|metalink|torrent)$", RegexOption.IGNORE_CASE), "")
            if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) return@mapNotNull null
            KiwixArchive(
                name = inner(e, "name"), flavour = inner(e, "flavour"), title = inner(e, "title"), about = inner(e, "summary"), lang = inner(e, "language"),
                size = attrOf(link, "length")?.toLongOrNull()?.takeIf { it > 0 }, url = url, articles = inner(e, "articleCount").toLongOrNull(),
                updated = inner(e, "issued").ifEmpty { inner(e, "updated") }.take(10), category = inner(e, "category")
            )
        }.toList()
        return maxOf(total, items.size) to items
    }
}
