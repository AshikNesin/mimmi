package groot.mobile.data.model

import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/*
 * Record JSON (DESIGN.md §3.1). Each model keeps the JSON it was read from as `raw`, and writing overlays the
 * known fields on a copy of it, so fields and types written by a newer app survive an edit by this one.
 */

fun newId(): String = UUID.randomUUID().toString()

enum class MediaKind(val wire: String) {
    Photo("photo"), Video("video"), Voice("voice");

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.wire == s } ?: Photo
    }
}

/**
 * How a blob holds a file in a smaller, exactly reversible form (spec/README.md, "Packed photos").
 * [bytes] is the packed size; [sha256] is of the original, in lowercase hex.
 */
data class Packed(val codec: String, val bytes: Long, val sha256: String) {
    fun toJson(): JSONObject = JSONObject().put("codec", codec).put("bytes", bytes).put("sha256", sha256)

    companion object {
        const val JXL_JPEG = "jxl-jpeg"

        fun fromJson(o: JSONObject) = Packed(o.optString("codec"), o.optLong("bytes"), o.optString("sha256"))
    }
}

data class Attachment(
    val blob: String,
    val thumb: String?,
    val display: String?,
    val kind: MediaKind,
    val mime: String,
    val name: String,
    val bytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val key: String,
    val thumbKey: String?,
    val displayKey: String?,
    /** Set when [blob] holds the file packed. [mime], [name] and [bytes] always describe the original. */
    val packed: Packed? = null,
    val displayPacked: Packed? = null,
    val raw: JSONObject = JSONObject(),
) {
    fun blobIds(): List<String> = listOfNotNull(blob, thumb, display)

    fun toJson(): JSONObject = JSONObject(raw.toString()).apply {
        put("blob", blob)
        put("thumb", thumb ?: JSONObject.NULL)
        put("display", display ?: JSONObject.NULL)
        put("kind", kind.wire)
        put("mime", mime)
        put("name", name)
        put("bytes", bytes)
        put("duration_ms", durationMs)
        put("width", width)
        put("height", height)
        put("key", key)
        put("thumb_key", thumbKey ?: JSONObject.NULL)
        put("display_key", displayKey ?: JSONObject.NULL)
        packed?.let { put("packed", it.toJson()) }
        displayPacked?.let { put("display_packed", it.toJson()) }
    }

    companion object {
        fun fromJson(o: JSONObject) = Attachment(
            blob = o.getString("blob"),
            thumb = o.optStringOrNull("thumb"),
            display = o.optStringOrNull("display"),
            kind = MediaKind.of(o.optString("kind")),
            mime = o.optString("mime", "application/octet-stream"),
            name = o.optString("name", ""),
            bytes = o.optLong("bytes"),
            durationMs = o.optLong("duration_ms"),
            width = o.optInt("width"),
            height = o.optInt("height"),
            key = o.getString("key"),
            thumbKey = o.optStringOrNull("thumb_key"),
            displayKey = o.optStringOrNull("display_key"),
            packed = o.optJSONObject("packed")?.let(Packed::fromJson),
            displayPacked = o.optJSONObject("display_packed")?.let(Packed::fromJson),
            raw = o,
        )
    }
}

data class Entry(
    val id: String,
    val journal: String,
    val createdAt: OffsetDateTime,
    val editedAt: OffsetDateTime,
    val tz: String,
    val text: String,
    val tags: List<String>,
    val place: String?,
    val attachments: List<Attachment>,
    val raw: JSONObject = JSONObject(),
) {
    val title: String get() = Markdown.title(text)
    val body: String get() = Markdown.body(text)

    val zoned: ZonedDateTime
        get() = runCatching { createdAt.atZoneSameInstant(ZoneId.of(tz)) }.getOrElse { createdAt.toZonedDateTime() }

    fun blobIds(): List<String> = attachments.flatMap { it.blobIds() }

    fun toJson(): JSONObject = JSONObject(raw.toString()).apply {
        put("v", 1)
        put("type", "entry")
        put("id", id)
        put("journal", journal)
        put("created_at", createdAt.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).format(ISO))
        put("edited_at", editedAt.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).format(ISO))
        put("tz", tz)
        put("text", text)
        put("tags", JSONArray(tags))
        put("place", place ?: JSONObject.NULL)
        put("attachments", JSONArray(attachments.map { it.toJson() }))
    }

    companion object {
        fun fromJson(o: JSONObject): Entry {
            val created = parseTime(o.optString("created_at"))
            return Entry(
                id = o.getString("id"),
                journal = o.optString("journal", ""),
                createdAt = created,
                editedAt = o.optStringOrNull("edited_at")?.let(::parseTime) ?: created,
                tz = o.optString("tz", ZoneId.systemDefault().id),
                text = o.optString("text", ""),
                tags = o.optJSONArray("tags")?.strings().orEmpty(),
                place = o.optStringOrNull("place")?.takeIf { it.isNotBlank() },
                attachments = o.optJSONArray("attachments")?.let { a ->
                    (0 until a.length()).mapNotNull { runCatching { Attachment.fromJson(a.getJSONObject(it)) }.getOrNull() }
                }.orEmpty(),
                raw = o,
            )
        }

        fun blank(journal: String, now: ZonedDateTime = ZonedDateTime.now()) = Entry(
            id = newId(),
            journal = journal,
            createdAt = now.toOffsetDateTime(),
            editedAt = now.toOffsetDateTime(),
            tz = now.zone.id,
            text = "",
            tags = emptyList(),
            place = null,
            attachments = emptyList(),
        )
    }
}

/** The eight journal colours (DESIGN.md §10.1); drawn from each app's own tokens. */
val JournalColors = listOf("blue", "teal", "green", "olive", "orange", "red", "pink", "violet")

data class Journal(
    val id: String,
    val name: String,
    val color: String,
    val order: Int,
    val raw: JSONObject = JSONObject(),
) {
    fun toJson(): JSONObject = JSONObject(raw.toString()).apply {
        put("v", 1)
        put("type", "journal")
        put("id", id)
        put("name", name)
        put("color", color)
        put("order", order)
    }

    companion object {
        fun fromJson(o: JSONObject) = Journal(
            id = o.getString("id"),
            name = o.optString("name", "Journal"),
            color = o.optString("color", "blue"),
            order = o.optInt("order"),
            raw = o,
        )
    }
}

data class Template(
    val id: String,
    val name: String,
    val text: String,
    val tags: List<String>,
    val journal: String?,
    val order: Int,
    val raw: JSONObject = JSONObject(),
) {
    fun toJson(): JSONObject = JSONObject(raw.toString()).apply {
        put("v", 1)
        put("type", "template")
        put("id", id)
        put("name", name)
        put("text", text)
        put("tags", JSONArray(tags))
        put("journal", journal ?: JSONObject.NULL)
        put("order", order)
    }

    companion object {
        fun fromJson(o: JSONObject) = Template(
            id = o.getString("id"),
            name = o.optString("name", "Template"),
            text = o.optString("text", ""),
            tags = o.optJSONArray("tags")?.strings().orEmpty(),
            journal = o.optStringOrNull("journal"),
            order = o.optInt("order"),
            raw = o,
        )

        /** First-run templates (W7). */
        fun starters(): List<Template> = listOf(
            Template(newId(), "Daily note", "Today\n\n## What happened\n\n## How I feel\n\n## Tomorrow\n\n- [ ] ", listOf("daily"), null, 0),
            Template(newId(), "Gratitude", "Grateful for\n\n1. \n2. \n3. \n", listOf("gratitude"), null, 1),
            Template(newId(), "Weekly review", "Weekly review\n\n## Wins\n\n- \n\n## Lessons\n\n- \n\n## Next week\n\n- [ ] ", listOf("weekly"), null, 2),
        )
    }
}

val ISO: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

fun parseTime(s: String): OffsetDateTime = runCatching { OffsetDateTime.parse(s) }
    .recoverCatching { java.time.Instant.parse(s).atOffset(java.time.ZoneOffset.UTC) }
    .getOrElse { OffsetDateTime.now() }

fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key) || !has(key)) null else optString(key)

fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

/**
 * Lowercase, trimmed, no leading '#', no commas, inner spaces joined with '-' (DESIGN.md §8.3); the same rule as
 * `normalizeTag` in web/src/data/model.ts.
 */
fun normalizeTag(t: String): String =
    t.replace(',', ' ').trim().trimStart('#').trim().replace(Regex("""\s+"""), "-").lowercase()

/** The tags in what was typed into a tag field: split on spaces and commas, normalised, without repeats. */
fun splitTags(typed: String): List<String> = typed.split(Regex("""[\s,]+""")).map(::normalizeTag).filter { it.isNotEmpty() }.distinct()

/** Reads the record type without committing to a model. */
fun recordType(o: JSONObject): String = o.optString("type")
