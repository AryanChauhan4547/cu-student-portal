package com.aryan.custudentportal.domain

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

object Logic {
    /** Classes that can still be missed while staying at/above target%. */
    fun canMiss(attended: Int, total: Int, target: Int): Int {
        if (total == 0) return 0
        val t = target / 100.0
        if (t >= 1.0) return 0
        val x = floor(attended / t - total).toInt()
        return max(0, x)
    }

    /** Consecutive classes that must be attended to reach target%. */
    fun mustAttend(attended: Int, total: Int, target: Int): Int {
        if (total == 0) return 0
        val t = target / 100.0
        if (attended.toDouble() / total >= t) return 0
        if (t >= 1.0) return Int.MAX_VALUE / 2
        return max(0, ceil((t * total - attended) / (1 - t)).toInt())
    }

    fun percentAfter(attended: Int, total: Int, missNext: Int, attendNext: Int): Double {
        val tot = total + missNext + attendNext
        return if (tot == 0) 0.0 else (attended + attendNext) * 100.0 / tot
    }

    fun isDcpd(name: String, code: String): Boolean {
        val s = "$name $code".lowercase()
        return Regex("""\bdcpd\b|soft\s*skills?|aptitude|personality\s*development|communication\s*skills?|career\s*(skills?|development)""").containsMatchIn(s)
    }

    fun targetFor(name: String, code: String, basic: Int = 75, override: Int? = null): Int =
        override ?: if (isDcpd(name, code)) 90 else basic

    fun radarAverage(percents: List<Double>): Double =
        if (percents.isEmpty()) 0.0 else percents.average()

    fun cgpa(results: List<Triple<Double, Int, Int>>): Double { // gradePoint, credits, semester
        val cr = results.sumOf { it.second }
        return if (cr == 0) 0.0 else results.sumOf { it.first * it.second } / cr
    }

    fun fmtTime(min: Int): String {
        val h24 = (min / 60) % 24; val m = min % 60
        val ap = if (h24 < 12) "AM" else "PM"
        val h = when { h24 == 0 -> 12; h24 > 12 -> h24 - 12; else -> h24 }
        return "%d:%02d %s".format(h, m, ap)
    }

    fun parseTime(s: String): Int? {
        val m = Regex("""(\d{1,2}):(\d{2})\s*([AaPp][Mm])?""").find(s) ?: return null
        var h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        val ap = m.groupValues[3].uppercase()
        if (ap == "PM" && h < 12) h += 12
        if (ap == "AM" && h == 12) h = 0
        return h * 60 + min
    }
}

data class ParsedAttendance(val name: String, val code: String, val attended: Int, val total: Int, val percent: Double?)
data class ParsedSlot(val day: Int, val startMin: Int, val endMin: Int, val subject: String, val room: String, val teacher: String, val group: String, val type: String)
data class ParsedMark(val subject: String, val code: String, val exam: String, val marks: Double, val maxMarks: Double)
data class ParseResult(
    val attendance: List<ParsedAttendance> = emptyList(),
    val slots: List<ParsedSlot> = emptyList(),
    val marks: List<ParsedMark> = emptyList(),
    val warnings: List<String> = emptyList()
)

object CuimsParser {
    private val codeRe = Regex("""\b\d{2}[A-Z]{2,6}\s*[-–]\s*\d{2,4}[A-Z]?\b|\b[A-Z]{2,7}\s*[-–]\s*\d{2,4}[A-Z]?\b""")
    private val days = mapOf("monday" to 1, "mon" to 1, "tuesday" to 2, "tue" to 2, "wednesday" to 3, "wed" to 3,
        "thursday" to 4, "thu" to 4, "friday" to 5, "fri" to 5, "saturday" to 6, "sat" to 6, "sunday" to 7, "sun" to 7)

    fun parse(text: String): ParseResult {
        val att = mutableListOf<ParsedAttendance>(); val slots = mutableListOf<ParsedSlot>()
        val marks = mutableListOf<ParsedMark>(); val warn = mutableListOf<String>()
        for (raw in text.lines()) {
            val line = raw.replace("\t", "  ").trim()
            if (line.length < 4) continue
            val low = line.lowercase()
            // Timetable line: contains a day name and a time range
            val dayEntry = days.entries.firstOrNull { Regex("""\b${it.key}\b""").containsMatchIn(low) }
            val times = Regex("""\d{1,2}:\d{2}\s*(?:[AaPp][Mm])?""").findAll(line).map { it.value }.toList()
            if (dayEntry != null && times.size >= 2) {
                val start = Logic.parseTime(times[0]); val end = Logic.parseTime(times[1])
                if (start != null && end != null) {
                    val room = Regex("""(?i)(block[-\s]?[A-Z0-9-]+|room\s*[A-Z0-9-]+)""").find(line)?.value ?: ""
                    val group = Regex("""(?i)GP[-\s]?(A|B|All|\d+)""").find(line)?.value ?: ""
                    val type = listOf("Practical", "Tutorial", "Lecture", "Lab").firstOrNull { low.contains(it.lowercase()) } ?: "Lecture"
                    var subj = line.replace(Regex("""(?i)\b${dayEntry.key}\b"""), "")
                        .replace(Regex("""\d{1,2}:\d{2}\s*(?:[AaPp][Mm])?"""), " ")
                        .replace(room, " ").replace(group, " ").replace(Regex("""(?i)\b(practical|tutorial|lecture|lab)\b"""), " ")
                        .replace(Regex("""[-–|•·]"""), " ").replace(Regex("""\s+"""), " ").trim()
                    if (subj.isNotBlank()) slots += ParsedSlot(dayEntry.value, start, end, subj, room, "", group, type)
                    continue
                }
            }
            // Marks line: a/b pattern
            val frac = Regex("""(\d+(?:\.\d+)?)\s*/\s*(\d+(?:\.\d+)?)""").find(line)
            val code = codeRe.find(line)?.value?.replace(" ", "") ?: ""
            if (frac != null && (low.contains("mst") || low.contains("quiz") || low.contains("test") || low.contains("exam") || low.contains("assignment") || code.isNotEmpty())) {
                val namePart = line.substringBefore(frac.value).let { if (code.isEmpty()) it else it.replace(code, " ") }.replace(Regex("""[-–|•·]"""), " ")
                    .replace(Regex("""\s+"""), " ").trim()
                if (namePart.isNotBlank()) {
                    marks += ParsedMark(namePart, code, "Exam", frac.groupValues[1].toDouble(), frac.groupValues[2].toDouble())
                    continue
                }
            }
            // Attendance line: name [code] numbers... percent?
            val nums = Regex("""\d+(?:\.\d+)?""").findAll(if (code.isEmpty()) line else line.replace(code, " ")).map { it.value.toDouble() }.toList()
            val pct = Regex("""(\d+(?:\.\d+)?)\s*%""").find(line)?.groupValues?.get(1)?.toDoubleOrNull()
            val ints = nums.filter { it == floor(it) && it < 1000 }.map { it.toInt() }
            if (ints.size >= 2) {
                // Common CUIMS orders: total attended absent %  OR  attended total %
                var attended = -1; var total = -1
                if (ints.size >= 3 && ints[0] >= ints[1] && ints[0] - ints[1] == ints[2]) { total = ints[0]; attended = ints[1] }
                else if (ints[0] <= ints[1]) { attended = ints[0]; total = ints[1] }
                else { total = ints[0]; attended = ints[1] }
                if (total > 0 && attended in 0..total) {
                    var name = (if (code.isEmpty()) line else line.replace(code, " "))
                        .replace(Regex("""\d+(?:\.\d+)?\s*%?"""), " ")
                        .replace(Regex("""[-–|•·]"""), " ").replace(Regex("""\s+"""), " ").trim()
                    // strip trailing header words
                    name = name.replace(Regex("""(?i)\b(present|absent|total|attended|held|percentage|attendance)\b"""), " ")
                        .replace(Regex("""\s+"""), " ").trim()
                    if (name.length >= 3 && !low.startsWith("subject") && !low.contains("course code")) {
                        val calc = attended * 100.0 / total
                        if (pct != null && kotlin.math.abs(calc - pct) > 1.5)
                            warn += "$name: portal % ($pct) attended/total se match nahi karta (${"%.1f".format(calc)}%) — review me check karo"
                        att += ParsedAttendance(name, code, attended, total, pct)
                    }
                }
            }
        }
        // dedupe attendance by code/name keeping last
        val attDedup = att.associateBy { (it.code.ifBlank { it.name }).lowercase() }.values.toList()
        return ParseResult(attDedup, slots, marks, warn)
    }

    /** JS injected into the logged-in CUIMS WebView. Read-only: visible tables only,
     *  never reads input/password fields, no network calls. Returns JSON string. */
    val EXTRACT_JS = """
(function(){
  try{
    var out={source:'cuims-webview',exported_at:new Date().toISOString(),page_title:document.title,url:location.href,tables:[]};
    var tables=document.querySelectorAll('table');
    for(var i=0;i<tables.length && out.tables.length<12;i++){
      var rows=[];var trs=tables[i].querySelectorAll('tr');
      for(var j=0;j<trs.length && rows.length<200;j++){
        var cells=[];var tds=trs[j].querySelectorAll('th,td');
        for(var k=0;k<tds.length;k++){cells.push((tds[k].innerText||'').replace(/\s+/g,' ').trim());}
        if(cells.some(function(c){return c.length>0;}))rows.push(cells);
      }
      if(rows.length>1)out.tables.push(rows);
    }
    out.text=(document.body?document.body.innerText:'').slice(0,60000);
    return JSON.stringify(out);
  }catch(e){return JSON.stringify({error:String(e)});}
})()
""".trimIndent()

    /** Convert extractor JSON (tables + text) into ParseResult via text parser on rows. */
    fun parseExtractorJson(json: String): ParseResult {
        return try {
            val obj = org.json.JSONObject(json)
            if (obj.has("error")) return ParseResult(warnings = listOf("Extractor error: " + obj.optString("error")))
            val sb = StringBuilder()
            val tables = obj.optJSONArray("tables")
            if (tables != null) for (i in 0 until tables.length()) {
                val rows = tables.optJSONArray(i) ?: continue
                for (j in 0 until rows.length()) {
                    val cells = rows.optJSONArray(j) ?: continue
                    val parts = (0 until cells.length()).map { cells.optString(it) }
                    sb.append(parts.joinToString("  ")).append('\n')
                }
            }
            val fromTables = parse(sb.toString())
            if (fromTables.attendance.isNotEmpty() || fromTables.slots.isNotEmpty() || fromTables.marks.isNotEmpty()) fromTables
            else parse(obj.optString("text"))
        } catch (e: Exception) {
            ParseResult(warnings = listOf("Data parse nahi hua: ${e.message}"))
        }
    }
}
