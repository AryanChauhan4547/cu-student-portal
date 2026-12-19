package com.aryan.custudentportal.domain

/** -1 is internal missing evidence in the existing NOT NULL Room columns; zero is a real value. */
object ResultEvidence {
    const val NO_CREDITS = -1
    const val NO_POINTS = -1.0
    val terms = 1..12
    const val TERM_MISSING = "semester not reported"
    const val ROW_UNCLEAR = "result columns unclear"
    const val GRADE_MISSING = "grade not reported"
    const val CONFLICT = "conflicting result rows"

    private val compoundCode = Regex("""(?i)(\d{2}[a-z]{2,6}|[a-z]{2,7})\s*[-–]\s*(\d{2,4}[a-z]?)""")
    fun courseCode(raw: String): String = compoundCode.matchEntire(raw.trim())?.let {
        it.groupValues[1] + "-" + it.groupValues[2]
    } ?: raw.trim()
    private val wholeCredit = Regex("""\d+(?:\.0+)?""")
    private val gradeNumber = Regex("""\d+(?:\.\d+)?""")
    fun credits(raw: String): Int? = raw.trim().takeIf(wholeCredit::matches)
        ?.substringBefore('.')?.toIntOrNull()
    fun points(raw: String): Double? = raw.trim().takeIf(gradeNumber::matches)
        ?.toDoubleOrNull()?.takeIf { it in 0.0..10.0 }
    private val termLabel = Regex("""(?i)^(?:(?:semester|sem|term)\s*[-:]?\s*(\d{1,2})|(\d{1,2})(?:st|nd|rd|th)?\s+(?:semester|term))(?:\s+(?:exam(?:ination)?\s+)?results?)?$""")
    fun labeledTerm(value: String): Int? = termLabel.matchEntire(value.trim())?.let {
        (it.groupValues[1].ifBlank { it.groupValues[2] }).toIntOrNull()?.takeIf(terms::contains)
    }
    fun termCell(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf(terms::contains) ?: labeledTerm(raw)

    /** An incomplete contributing row makes the average unavailable. A reported zero-credit row has no weight. */
    fun weightedAverage(rows: List<Pair<Int, Double>>): Double? {
        if (rows.any { (credit, point) -> credit < 0 || (credit > 0 && point !in 0.0..10.0) }) return null
        val contributing = rows.filter { it.first > 0 }
        val credits = contributing.sumOf { it.first.toLong() }
        return if (credits == 0L) null else contributing.sumOf { it.first * it.second } / credits
    }

    data class Key(val term: Int, val course: String)
    private val nameSpaces = Regex("""\s+""")
    private fun nameKey(row: ParsedResultRow) = Key(row.semester, "n:" + row.subject.trim().replace(nameSpaces," ").lowercase())
    private fun key(row: ParsedResultRow) = if (row.code.isBlank()) nameKey(row)
        else Key(row.semester, "c:" + courseCode(row.code).lowercase())
    data class Batch(val rows: List<ParsedResultRow>, val gaps: Set<String>, val conflicts: Set<Key>)
    /** Same grade/identity may be observed through table + text; never let a thinner copy erase evidence. */
    fun merge(rows: List<ParsedResultRow>, gaps: Set<String> = emptySet(), veto: Set<Key> = emptySet()): Batch {
        val conflicts = veto.toMutableSet()
        val issues = gaps.toMutableSet()
        val merged = rows.groupBy(::key)
            .mapNotNull { (key,group) ->
                val first = group.first()
                val letter = group.map { it.grade.trim().uppercase() }.distinct()
                val points = group.map { it.gradePoint }.filter { it in 0.0..10.0 }.distinct()
                val credits = group.map { it.credits }.filter { it >= 0 }.distinct()
                when {
                    key in conflicts -> null
                    first.semester !in terms -> { issues += TERM_MISSING; null }
                    letter.size != 1 || points.size > 1 || credits.size > 1 -> {
                        issues += CONFLICT; conflicts += key
                        // A later code-less copy cannot revive a disputed code through its name.
                        // Other explicitly coded courses sharing this display name stay independent.
                        conflicts += group.map(::nameKey)
                        null
                    }
                    else -> first.copy(gradePoint = points.singleOrNull() ?: NO_POINTS, credits = credits.singleOrNull() ?: NO_CREDITS)
                }
            }
        return Batch(merged.filterNot { key(it) in conflicts }, issues, conflicts)
    }
    fun gaps(r: ParseResult): List<String> = buildList {
        addAll(r.resultGaps)
        if (r.results.any { it.credits < 0 }) add("credits not reported")
        if (r.results.any { it.credits != 0 && it.gradePoint !in 0.0..10.0 }) add("grade points not reported")
    }
}

/** Reads declared grade columns, not arbitrary numbers from course titles, codes or neighboring rows. */
internal class ReportedGradeReader(private val pageTerm: Int? = null) {
    private data class Columns(val width: Int, val name: Int, val code: Int?, val letter: Int, val credits: Int?, val points: Int?, val semester: Int?)
    private var layout: Columns? = null
    private var flatLayout = false
    private var term = pageTerm
    private var termHeadingSeen = false
    private var rowSinceHeading = false
    var recognizedTable = false
        private set
    val rows = mutableListOf<ParsedResultRow>()
    val gaps = mutableSetOf<String>()

    private val whitespace = Regex("""\s+""")
    private fun columns(c: List<String>): Columns? {
        if (c.none { it.contains("grade", ignoreCase = true) }) return null
        val labels = c.map { it.trim().trimEnd(':','.').replace(whitespace, " ").lowercase() }
        fun index(vararg names: String) = labels.indices.singleOrNull { labels[it] in names }
        val name = index("subject","subject name","course","course name","course title","paper name","paper title") ?: return null
        val grade = index("grade","letter grade","grade obtained") ?: return null
        return Columns(c.size, name, index("code","course code","subject code","paper code"), grade,
            index("credits","credit","credit hours","credit units","cr"),
            index("grade point","grade points","grade point acquired","points","gp"), index("semester","sem","term"))
    }
    private val gradeCell = Regex("""(?i)^(?:grade\s*[:=-]?\s+)?(AB|O|[A-F][+-]?|P|S|U|W|I)$""")
    private val scalarHeaders = listOf("grade point acquired","credit hours","credit units","course title","course name","subject name","paper title","paper name","subject code","course code","paper code","letter grade","grade obtained","grade points","grade point","points","credits","credit","semester","grade","subject","course","term","code","sem","gp","cr")
    private val courseToken = """(?:\d{2}[A-Za-z]{2,6}|[A-Za-z]{2,7})\s*[-–]\s*\d{2,4}[A-Za-z]?"""
    private val declaredCode = Regex("""(?i)(?=.{2,32}$)(?=.*[a-z])(?=.*\d)[a-z0-9 –-]+""")
    private val footer = Regex("""(?i)^(?:(?:grand\s+)?total(?:\s+credits?)?|sgpa|cgpa|average|remarks?|summary|semester\s+average)(?:\s*[:=]\s*|\s+)?(?:\d+(?:\.\d+)?)?\s*:?$""")
    private val letterToken = """(?:AB|O|[A-F][+-]?|P|S|U|W|I)"""
    private fun flatHeader(text: String): List<String>? {
        var left = text.lowercase().trim()
        if ("grade" !in left) return null
        val out = mutableListOf<String>()
        while (left.isNotEmpty()) {
            val label = scalarHeaders.firstOrNull { left == it || left.startsWith(it + " ") } ?: return null
            out += label; left = left.removePrefix(label).trimStart()
        }
        return out.takeIf { it.size >= 2 }
    }
    // In whitespace-only text, a number touching a free-text course name
    // might be part of the name, not a credit (e.g. Mathematics 2).
    // Only restore columns when the name is bordered by a code/letter or a
    // row boundary, with one explicit course code and all other roles known.
    private fun flatRow(text: String, h: Columns): List<String>? {
        val code = h.code ?: return null
        if (Regex(courseToken).findAll(text).count() != 1) return null
        fun anchor(i: Int) = i !in 0 until h.width || i == code || i == h.letter
        if (!anchor(h.name-1) || !anchor(h.name+1)) return null
        val value = """(?:\d+(?:\.\d+)?|—|-|N/A)"""
        val pattern = (0 until h.width).map { i ->
            when (i) {
                h.name -> "(.+?)"
                code -> "($courseToken)"
                h.letter -> "($letterToken)"
                h.credits,h.points,h.semester -> "($value)"
                else -> return null
            }
        }.joinToString("""\s+""")
        return Regex(pattern, RegexOption.IGNORE_CASE).matchEntire(text.trim())?.groupValues?.drop(1)
    }

    fun accept(input: List<String>): Boolean {
        var cells = input
        if (cells.size == 1) {
            val text = cells.single()
            val next = ResultEvidence.labeledTerm(text)
            if (next != null) {
                // Consecutive term choices (e.g. a picker) don't identify which one was selected.
                term = if (termHeadingSeen && !rowSinceHeading && term != next) null else next
                termHeadingSeen = true; rowSinceHeading = false
                return true
            }
            if (Regex("""(?i)^(?:semester|sem|term)\b""").containsMatchIn(text) && text.any(Char::isDigit)) {
                term = null; termHeadingSeen = true; rowSinceHeading = false
                return false
            }
        }
        columns(cells)?.let { layout = it; flatLayout = false; recognizedTable = true; return true }
        val single = cells.singleOrNull()
        if (single != null) {
            val flat = flatHeader(single)?.let(::columns)
            if (flat != null) { layout = flat; flatLayout = true; recognizedTable = true; return true }
        }
        val h = layout ?: return false
        if (single != null && flatLayout) {
            val restored = flatRow(single,h)
            if (restored != null) cells = restored
            else if (Regex(courseToken).containsMatchIn(single) && Regex("""(?i)(?<![a-z])$letterToken(?![a-z])""").containsMatchIn(single)) {
                gaps += ResultEvidence.ROW_UNCLEAR; return true
            }
        }
        val name = cells.getOrNull(h.name)?.trim().orEmpty()
        val plausibleName = CuimsParser.isSubjectLikeName(name) && !footer.matches(name)
        val codePresent = h.code?.let { cells.getOrNull(it) }?.trim()?.let(declaredCode::matches) == true
        val plausibleCodeless = h.code == null && plausibleName && cells.any(gradeCell::matches)
        if (cells.size != h.width && (codePresent || plausibleCodeless)) {
            gaps += ResultEvidence.ROW_UNCLEAR; return true
        }
        val letter = cells.getOrNull(h.letter)?.trim()?.let { gradeCell.matchEntire(it)?.groupValues?.get(1)?.uppercase() }
        if (letter == null) {
            // The subject can be reported before its grade is posted. Do not
            // count the rest of the page as a complete result refresh.
            // A blank code cell in a declared table does not make the subject disappear.
            if (!footer.matches(name) && (codePresent || (plausibleName && cells.size == h.width))) {
                gaps += if (cells.size == h.width && cells.getOrNull(h.letter).isNullOrBlank())
                    ResultEvidence.GRADE_MISSING else ResultEvidence.ROW_UNCLEAR
                return true
            }
            return false
        }
        if (!plausibleName) return false
        // A missing middle cell can shift numeric values into the wrong columns.
        if (cells.size != h.width) { gaps += ResultEvidence.ROW_UNCLEAR; return true }
        rowSinceHeading = true
        val semester = if (h.semester == null) term else ResultEvidence.termCell(cells[h.semester])
        if (semester == null) { gaps += ResultEvidence.TERM_MISSING; return true }
        val credits = h.credits?.let { ResultEvidence.credits(cells[it]) } ?: ResultEvidence.NO_CREDITS
        val points = h.points?.let { ResultEvidence.points(cells[it]) } ?: ResultEvidence.NO_POINTS
        rows += ParsedResultRow(semester, name, h.code?.let { ResultEvidence.courseCode(cells[it]) }.orEmpty(), letter, points, credits)
        return true
    }
    companion object {
        fun textCells(line: String): List<String> = when {
            '\t' in line -> line.split('\t')
            '|' in line -> {
                val text = line.trim()
                // Strip one pair of table borders, not the empty last data cell.
                if (text.startsWith('|') && text.endsWith('|') && text.length >= 2)
                    text.substring(1,text.lastIndex).split('|') else text.split('|')
            }
            else -> line.trim().split(Regex(""" {2,}"""))
        }.map { it.trim() }
    }
}
