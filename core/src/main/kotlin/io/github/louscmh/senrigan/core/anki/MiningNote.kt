package io.github.louscmh.senrigan.core.anki

import io.github.louscmh.senrigan.core.present.DictionaryView
import io.github.louscmh.senrigan.core.text.Furigana
import io.github.louscmh.senrigan.core.text.Html
import io.github.louscmh.senrigan.core.present.EntryView
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** What Senrigan can fill in a mining note. Which field gets which role is a [NoteMapping]. */
enum class NoteRole(val label: String) {
    TERM("Term"),
    READING("Reading"),
    WORD_FURIGANA("Word furigana"),
    DEFINITION("Definition"),
    SENTENCE("Sentence"),
    PICTURE("Picture"),
    WORD_AUDIO("Word audio"),
    SENTENCE_AUDIO("Sentence audio"),
    SOURCE("Source"),
}

/**
 * The values of a mining note, by role (design/mining-note.md):
 *
 * | Role           | Value                                                                       |
 * |----------------|-----------------------------------------------------------------------------|
 * | Term           | dictionary form of the matched entry (戦う, not 戦って), plain text          |
 * | Reading        | its kana reading, plain text                                                |
 * | Word furigana  | Anki's bracket format, split by Yomitan's furigana distribution: 誰[だれ]も  |
 * | Definition     | the first dictionary that has the word (the next one if the first has none), |
 * |                | as Yomitan writes it ([DefinitionHtml]), with the dictionary's scoped styles |
 * | Sentence       | the full OCR sentence, escaped, the matched (inflected) text in `<b>`        |
 * | Picture        | `<img src="senrigan_<yyyyMMdd-HHmmss>.webp" style=…>` (max-width in em)       |
 * | Word audio     | empty until milestone 3 (`[sound:senrigan_<hash>.mp3]`)                     |
 * | Sentence audio | always empty (out of scope)                                                 |
 * | Source         | "<game name> · <date>", or just the date if the game isn't known            |
 *
 * Tags: `senrigan` and `senrigan::<game_slug>`. Media file names are ASCII only (some sync and
 * backup tools mishandle others).
 */
object MiningNote {
    data class Input(
        val entry: EntryView,
        /** The whole sentence as OCR read it (never trimmed). */
        val sentence: String,
        /** UTF-16 range of the matched (possibly inflected) text in [sentence], shown bold. */
        val matchStart: Int,
        val matchEnd: Int,
        /** Media file name of the screenshot in Anki's collection, if one is attached. */
        val pictureFile: String?,
        /** The game's display name (from the foreground app's package), if known. */
        val gameName: String?,
        val date: LocalDate,
        val wordAudioFile: String? = null,
    )

    fun values(input: Input): Map<NoteRole, String> = NoteRole.entries.associateWith { valueOf(it, input) }

    fun valueOf(role: NoteRole, input: Input): String = when (role) {
        NoteRole.TERM -> Html.escape(input.entry.term)
        NoteRole.READING -> Html.escape(input.entry.reading)
        NoteRole.WORD_FURIGANA -> Html.escape(Furigana.brackets(input.entry.term, input.entry.reading))
        NoteRole.DEFINITION -> definition(input.entry)
        NoteRole.SENTENCE -> sentence(input.sentence, input.matchStart, input.matchEnd)
        NoteRole.PICTURE -> input.pictureFile?.let(::picture).orEmpty()
        NoteRole.WORD_AUDIO -> input.wordAudioFile?.let { "[sound:$it]" }.orEmpty()
        NoteRole.SENTENCE_AUDIO -> ""
        NoteRole.SOURCE -> source(input.gameName, input.date)
    }

    /**
     * The picture's tag. Its displayed size is capped in em, so it scales with the card's text
     * size (and the reviewer's zoom) in any note type; never wider than the card.
     */
    fun picture(file: String): String = "<img src=\"${Html.escape(file)}\" style=\"$PICTURE_STYLE\">"

    const val PICTURE_STYLE = "max-width: min(100%, 32em); height: auto;"

    /** The first dictionary with senses; EntryView already drops dictionaries without any. */
    fun definition(entry: EntryView): String =
        entry.dictionaries.firstOrNull { !it.glossary.isEmpty }?.let(::definition).orEmpty()

    /** One dictionary's definition (the review page lets the user pick the dictionary). */
    fun definition(dictionary: DictionaryView): String = DefinitionHtml.render(dictionary)

    fun sentence(text: String, start: Int, end: Int): String {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        if (s == e) return Html.escape(text)
        return Html.escape(text.substring(0, s)) + "<b>" + Html.escape(text.substring(s, e)) + "</b>" +
            Html.escape(text.substring(e))
    }

    /**
     * The bold range after the sentence was edited from [old] to [new]: the text that was bold
     * ([old] from [start] to [end]), found again in [new], the occurrence closest to where it was.
     * Null if it's gone (the sentence is then sent without bold).
     */
    fun rebold(old: String, start: Int, end: Int, new: String): IntRange? {
        if (start !in 0..old.length || end !in start..old.length || start == end) return null
        val bold = old.substring(start, end)
        // Text before and after the edit point shifts by the length change only on the far side.
        val candidates = generateSequence(new.indexOf(bold).takeIf { it >= 0 }) { i -> new.indexOf(bold, i + 1).takeIf { it >= 0 } }
        val expected = listOf(start, start + new.length - old.length)
        val best = candidates.minByOrNull { i -> expected.minOf { kotlin.math.abs(it - i) } } ?: return null
        return best until best + bold.length
    }

    fun source(gameName: String?, date: LocalDate): String =
        listOfNotNull(gameName?.trim()?.takeIf { it.isNotEmpty() }?.let(Html::escape), date.toString()).joinToString(" · ")

    /** `senrigan`, plus `senrigan::<game>` (lowercase, spaces → _, no characters Anki splits tags on). */
    fun tags(gameName: String?): List<String> {
        val slug = gameName?.lowercase()?.trim()
            ?.replace(Regex("\\s+"), "_")
            ?.replace(Regex("[\"'`:,;]"), "")
            ?.trim('_')
            ?.takeIf { it.isNotEmpty() }
        return listOfNotNull("senrigan", slug?.let { "senrigan::$it" })
    }

    private val PICTURE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /** `senrigan_20261202-091512.webp`: ASCII, one per capture. */
    fun pictureName(time: LocalDateTime): String = "senrigan_${PICTURE_TIME.format(time)}.webp"

    /** `senrigan_<12 hex chars>.mp3`: ASCII, stable for a term + reading (milestone 3). */
    fun audioName(term: String, reading: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$term\u0000$reading".toByteArray())
        return "senrigan_" + digest.take(6).joinToString("") { "%02x".format(it) } + ".mp3"
    }
}
