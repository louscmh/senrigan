package io.github.louscmh.senrigan.core.dict

/**
 * The recommended dictionaries, offered for download in onboarding and on the Dictionaries
 * screen. Nothing is bundled: each is fetched from its official source when the user asks.
 *
 * An installed dictionary belongs to an entry when it has the entry's update address, or, for
 * dictionaries imported before Senrigan stored that address (schema v4), the entry's series
 * title and author. Such a dictionary is checked for updates through the entry's [indexUrl].
 */
data class CatalogEntry(
    val id: String,
    val name: String,
    val description: String,
    /** Approximate download size, for the button ("~39 MB"); the real size comes with the download. */
    val sizeMb: Int,
    val downloadUrl: String,
    /** Where the latest index.json is published; null = no updates (a fixed snapshot). */
    val indexUrl: String?,
    val homepage: String,
    val licence: String?,
    val series: String,
    val author: String?,
) {
    fun matches(d: DictionaryInfo): Boolean =
        (indexUrl != null && d.index.indexUrl == indexUrl) ||
            d.index.downloadUrl == downloadUrl ||
            (seriesTitle(d.title) == series && (author == null || d.index.author == author))
}

object DictionaryCatalog {
    val entries = listOf(
        CatalogEntry(
            id = "jitendex",
            name = "Jitendex",
            description = "Main dictionary: detailed definitions with examples.",
            sizeMb = 39,
            downloadUrl = "https://github.com/stephenmk/stephenmk.github.io/releases/latest/download/jitendex-yomitan.zip",
            indexUrl = "https://jitendex.org/static/yomitan.json",
            homepage = "https://jitendex.org",
            licence = "CC BY-SA 4.0",
            series = "Jitendex.org",
            author = "Stephen Kraus",
        ),
        CatalogEntry(
            id = "jmdict",
            name = "JMdict (English, with examples)",
            description = "Shorter definitions.",
            sizeMb = 18,
            downloadUrl = "https://github.com/yomidevs/jmdict-yomitan/releases/latest/download/JMdict_english_with_examples.zip",
            indexUrl = "https://github.com/yomidevs/jmdict-yomitan/releases/latest/download/JMdict_english_with_examples.json",
            homepage = "https://github.com/yomidevs/jmdict-yomitan",
            licence = "EDRDG licence (CC BY-SA 4.0)",
            series = "JMdict",
            author = "yomitan-import",
        ),
        CatalogEntry(
            id = "jpdb-frequency",
            name = "JPDB frequency",
            description = "How common each word is; ranks the matches.",
            sizeMb = 6,
            downloadUrl = "https://raw.githubusercontent.com/Kuuuube/yomitan-dictionaries/main/dictionaries/JPDB_v2.2_Frequency_Kana_2024-10-13.zip",
            indexUrl = null,
            homepage = "https://github.com/Kuuuube/yomitan-dictionaries",
            licence = null,
            series = "JPDBv2㋕",
            author = null,
        ),
    )

    /** The entry [d] belongs to, if any. */
    fun entryFor(d: DictionaryInfo): CatalogEntry? = entries.firstOrNull { it.matches(d) }

    /** Where to look for a newer [d]: its own update address, else its catalog entry's. */
    fun indexUrlFor(d: DictionaryInfo): String? = d.index.indexUrl ?: entryFor(d)?.indexUrl

    /** The entries none of [installed] belongs to. */
    fun notInstalled(installed: List<DictionaryInfo>): List<CatalogEntry> =
        entries.filter { e -> installed.none(e::matches) }
}
