package com.aryan.custudentportal.domain

import org.json.JSONArray
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.Locale

data class ParsedAttendanceEvent(
    val subjectCode: String,
    val subjectName: String,
    val date: String,
    val sessionKey: String,
    val status: String
)

/** Only dated rows with explicit class attendance labels; summaries and leave requests are not history. */
object AttendanceHistoryParser {
    private val dates = setOf("date", "attendance date", "class date", "lecture date", "session date", "date of attendance")
    private val codes = setOf("course code", "subject code", "subject id", "course id", "code")
    private val names = setOf("subject", "subject name", "course", "course name", "course title", "subject title")
    private val statuses = setOf("attendance", "attendance status", "attendance status p a", "class attendance",
        "lecture attendance", "attendance mark", "presence", "class status", "lecture status")
    private val ids = setOf("session id", "class id", "lecture id", "attendance id", "slot id", "period", "period no", "lecture no")
    private val times = setOf("time", "start time", "class time", "lecture time", "session time", "class timing", "time slot", "lecture timing")
    private val rejectedHeaders = setOf("leave type", "leave request", "approval status", "application status", "from date", "to date")
    private val placeholders = setOf("", "na", "n a", "none", "null", "unknown", "not available", "total", "grand total", "summary")
    private val whitespace = Regex("\\s+")
    private val labelCharacters = Regex("[^a-z0-9]+")
    private val numericDate = Regex("""(\d{1,2})([/.-])(\d{1,2})\2(\d{4})""")
    private val isoDate = Regex("""\d{4}-\d{2}-\d{2}""")
    private val namedDate = Regex("""(\d{1,2})[- /]([A-Za-z]{3,9})[- /](\d{4})""")
    private val dateFormatters = listOf("d MMM uuuu", "d MMMM uuuu").map {
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT)
    }
    private val timespan = Regex("""^(\d{1,2}):(\d{2})\s*(am|pm)?(?:\s*[-–—]\s*(\d{1,2}):(\d{2})\s*(am|pm)?)?$""", RegexOption.IGNORE_CASE)
    private val codePattern = Regex("[A-Z0-9][A-Z0-9._/-]{0,39}")
    private val sessionPattern = Regex("[a-z0-9][a-z0-9._:/ -]{0,79}")

    private data class Header(val width: Int, val date: Int, val code: Int, val name: Int, val status: Int,
                              val id: Int, val time: Int, val attendanceSpecific: Boolean)

    fun identifies(table: JSONArray): Boolean = (0 until table.length()).any { index ->
        val row = table.optJSONArray(index) ?: return@any false
        parseHeader((0 until row.length()).map { label(row.cell(it)) }) != null
    }

    fun parse(tables: JSONArray?): List<ParsedAttendanceEvent> {
        val rows = mutableListOf<ParsedAttendanceEvent>()
        for (i in 0 until (tables?.length() ?: 0)) {
            val table = tables?.optJSONArray(i) ?: continue
            var header: Header? = null
            for (j in 0 until table.length()) {
                val row = table.optJSONArray(j) ?: continue
                val labels = (0 until row.length()).map { label(row.cell(it)) }
                val found = parseHeader(labels)
                if (found != null) { header = found; continue }
                if (labels.any { it in rejectedHeaders }) { header = null; continue }
                val h = header ?: continue
                if (row.length() != h.width) continue
                val date = date(row.cell(h.date)) ?: continue
                val code = row.cell(h.code).uppercase(Locale.ROOT)
                    .takeIf { codePattern.matches(it) && label(it) !in placeholders }.orEmpty()
                val name = row.cell(h.name)
                    .takeIf { it.length <= 180 && it.any(Char::isLetter) && label(it) !in placeholders }.orEmpty()
                if (code.isEmpty() && name.isEmpty()) continue
                val raw = label(row.cell(h.status))
                if (!h.attendanceSpecific && raw !in setOf("present", "absent")) continue
                val status = when (raw) {
                    "p", "present" -> "P"
                    "a", "absent" -> "A"
                    "l", "leave", "on leave", "approved leave", "authorized leave", "authorised leave", "duty leave", "medical leave" -> "L"
                    "c", "cancelled", "canceled", "class cancelled", "class canceled" -> "C"
                    "q", "pending", "not marked", "unmarked" -> "Q"
                    else -> continue
                }
                val id = row.cell(h.id).lowercase(Locale.ROOT).takeIf { sessionPattern.matches(it) && label(it) !in placeholders }
                val key = id?.let { "id:$it" } ?: time(row.cell(h.time)).orEmpty()
                rows += ParsedAttendanceEvent(code, name, date, key, status)
            }
        }

        val codesByName = rows.filter { it.subjectCode.isNotBlank() && it.subjectName.isNotBlank() }
            .groupBy { label(it.subjectName) }.mapValues { (_, events) -> events.map { it.subjectCode }.toSet() }
        return rows.mapNotNull { row ->
            val name = label(row.subjectName)
            val knownCodes = codesByName[name].orEmpty()
            if (row.subjectCode.isEmpty() && knownCodes.size > 1) return@mapNotNull null
            val code = row.subjectCode.ifEmpty { knownCodes.singleOrNull().orEmpty() }
            val identity = if (code.isNotBlank()) "code:$code" else "name:$name"
            (identity to row.date) to row.copy(subjectCode = code)
        }.groupBy({ it.first }, { it.second }).values.flatMap { day ->
            val explicit = day.filter { it.sessionKey.isNotEmpty() }
            explicit.ifEmpty { day }.groupBy { it.sessionKey }.values
                .mapNotNull { matches -> matches.distinctBy { it.status }.singleOrNull() }
        }
    }

    private fun parseHeader(labels: List<String>): Header? {
        fun index(values: Set<String>) = labels.indices.filter { labels[it] in values }.singleOrNull() ?: -1
        val date = index(dates)
        val code = index(codes)
        val name = index(names)
        val explicitStatus = index(statuses)
        val status = if (explicitStatus >= 0) explicitStatus else index(setOf("status"))
        if (date < 0 || status < 0 || (code < 0 && name < 0) || labels.any { it in rejectedHeaders }) return null
        return Header(labels.size, date, code, name, status, index(ids), index(times),
            explicitStatus >= 0 || labels[date] != "date")
    }

    private fun JSONArray.cell(index: Int): String = if (index < 0) "" else
        (opt(index) as? String).orEmpty().replace('\u00a0', ' ').trim().replace(whitespace, " ")

    private fun label(value: String) = value.lowercase(Locale.ROOT).replace(labelCharacters, " ").trim()

    private fun date(raw: String): String? {
        val numeric = numericDate.matchEntire(raw)
        val named = namedDate.matchEntire(raw)
        val date = when {
            isoDate.matches(raw) -> runCatching { LocalDate.parse(raw) }.getOrNull()
            numeric != null -> runCatching {
                LocalDate.of(numeric.groupValues[4].toInt(), numeric.groupValues[3].toInt(), numeric.groupValues[1].toInt())
            }.getOrNull()
            named != null -> {
                val month = named.groupValues[2].let { if (it.equals("sept", true)) "Sep" else it }
                val normalized = "${named.groupValues[1]} $month ${named.groupValues[3]}"
                dateFormatters.firstNotNullOfOrNull { runCatching { LocalDate.parse(normalized, it) }.getOrNull() }
            }
            else -> null
        }
        return date?.takeIf { it.year > 0 }?.toString()
    }

    private fun time(raw: String): String? {
        val match = timespan.matchEntire(raw) ?: return null
        fun clock(h: String, m: String, amPm: String): LocalTime? {
            val number = h.toInt()
            if (amPm.isNotEmpty() && number !in 1..12) return null
            val hour = if (amPm.isEmpty()) number else number % 12 + if (amPm.equals("pm", true)) 12 else 0
            return runCatching { LocalTime.of(hour, m.toInt()) }.getOrNull()
        }
        val parts = match.groupValues
        val start = clock(parts[1], parts[2], parts[3]) ?: return null
        if (parts[4].isNotEmpty() &&
            (parts[3].isEmpty() != parts[6].isEmpty() || clock(parts[4], parts[5], parts[6]) == null)
        ) return null
        return "time:$start"
    }
}
