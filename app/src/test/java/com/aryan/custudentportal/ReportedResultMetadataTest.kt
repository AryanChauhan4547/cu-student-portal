package com.aryan.custudentportal

import com.aryan.custudentportal.data.PortalSyncReceipt
import com.aryan.custudentportal.data.SavedImportRows
import com.aryan.custudentportal.domain.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReportedResultMetadataTest {
    private fun page(vararg tables: List<List<String>>, title: String = "Result",
                     headings: List<String> = listOf("Result"), text: String = ""): ParseResult {
        val json = JSONObject().put("page_title", title).put("url", "https://students.cuchd.in/synthetic-result")
            .put("tables", JSONArray(tables.toList())).put("headings", JSONArray(headings)).put("text", text)
        return CuimsParser.parseExtractorJson(json.toString())
    }
    private val step = AutoSync.steps.single { it.label == "Result" }
    private val labels = listOf("Subject Code", "Subject Name", "Grade")
    private val row = listOf("CS-901", "Synthetic Systems", "A")

    @Test fun gradeWithNoTermNeverBecomesSemesterOneAndIndependentCgpaIsKept() {
        val thin = page(listOf(labels, row), headings = listOf("Result","Semester 9"),
            text = "Semester 7 appears only in menu\nOverall CGPA: 8.35")
        assertTrue(thin.results.isEmpty())
        assertEquals(8.35, thin.reportedCgpa!!, 0.0)
        assertEquals(setOf(ResultEvidence.TERM_MISSING), thin.resultGaps)
        val bare = page(listOf(labels, row))
        assertTrue(bare.isEmpty)
        assertEquals(setOf(ResultEvidence.TERM_MISSING), AutoSync.merge(listOf(bare), emptyList()).resultGaps)
        assertTrue(AutoSync.missingFields(step, bare).contains(ResultEvidence.TERM_MISSING))
    }

    @Test fun knownTermRetainsRawGradeWithoutInventingWeightsFromUnrelatedNumbers() {
        val r = page(listOf(listOf("Semester 3"), labels + "Serial number", listOf("CS-901", "Systems 2","B", "5")))
        val g = r.results.single()
        assertEquals(3, g.semester); assertEquals("Systems 2", g.subject); assertEquals("B", g.grade)
        assertEquals(-1, g.credits); assertEquals(-1.0, g.gradePoint, 0.0)
        val receipt = PortalSyncReceipt(SavedImportRows(results = 1))
        assertEquals(listOf("CGPA","credits not reported","grade points not reported"), receipt.incompleteParts(step, r))
    }

    @Test fun getsReorderedIndependentPointAndCreditFieldsEvenWhenEqualOrZero() {
        val r = page(listOf(
            listOf("Grade point","Term","Course Title","Grade","Credits","Paper Code"),
            listOf("4", "3", "Applied Logic", "C", "4", "MA-301"),
            listOf("0.0", "Semester 3", "Synthetic Audit", "F", "0", "AU-301"),
            listOf("6", "3", "No Credit Figure", "B", "", "NC-301"),
            listOf("", "3", "No Point Figure", "P", "4", "NP-301")
        )).results.associateBy { it.code }
        assertEquals(4, r.size)
        assertEquals(4 to 4.0, r.getValue("MA-301").let { it.credits to it.gradePoint })
        assertEquals(0 to 0.0, r.getValue("AU-301").let { it.credits to it.gradePoint })
        assertEquals(-1 to 6.0, r.getValue("NC-301").let { it.credits to it.gradePoint })
        assertEquals(4 to -1.0, r.getValue("NP-301").let { it.credits to it.gradePoint })
    }

    @Test fun explicitTermIsScopedToItsTableAndMultiplePickerChoicesCannotStandInForASelection() {
        val unrelated = page(listOf(listOf("Semester 7")), listOf(labels, row))
        assertTrue(unrelated.results.isEmpty())
        val picker = page(listOf(listOf("Semester 4"), listOf("Semester 2"), labels, row))
        assertTrue(picker.results.isEmpty())
        val selected = page(listOf(labels, row), title = "Semester 4 Results")
        assertEquals(4, selected.results.single().semester)
        val contradictory = page(listOf(labels, row), title = "Semester 4 Results", headings = listOf("Semester 3 Results"))
        assertTrue(contradictory.results.isEmpty())
    }

    @Test fun noGuessedColumnShiftOrInventedWeightsWhenTabularEvidenceIsMissing() {
        val malformed = page(listOf(listOf("Semester 4"), labels + listOf("Credits","Grade Points"),
            row + "8"))
        assertTrue(malformed.results.isEmpty())
        assertTrue(malformed.resultGaps.contains(ResultEvidence.ROW_UNCLEAR))
        val text = CuimsParser.parse("Semester 2\nCourse Code\tSubject Name\tGrade\tGrade Points\nCS-202\tAlgorithms 3\tB\t6")
        assertEquals(2, text.results.single().semester)
        assertEquals(-1, text.results.single().credits)
        assertEquals(6.0, text.results.single().gradePoint, 0.0)
    }

    @Test fun matchingCurrentEvidenceCanFillMissingFieldsButConflictingLettersAreNotChosen() {
        val grade = ParsedResultRow(3, "Systems","CS-901","A",8.0,4)
        val thin = grade.copy(gradePoint = -1.0, credits = -1)
        val a = AutoSync.merge(listOf(ParseResult(results=listOf(grade)),ParseResult(results=listOf(thin))), emptyList())
        assertEquals(listOf(grade),a.results)
        val b = AutoSync.merge(listOf(ParseResult(results=listOf(grade)),ParseResult(results=listOf(thin.copy(grade="B")))), emptyList())
        assertTrue(b.results.isEmpty()); assertTrue(ResultEvidence.CONFLICT in b.resultGaps)
        val conflict = AutoSync.merge(listOf(ParseResult(results=listOf(grade,grade.copy(credits=5)))), emptyList())
        assertTrue(conflict.results.isEmpty())
    }

    @Test fun singleSpaceTextRetainsExplicitAnchoredColumnOrderWithoutMiningAmbiguousDigits() {
        val known = CuimsParser.parse("Semester 3\nSubject Course Code Credits Grade Grade Point\nNetworks NET-101 3 A 8")
        assertEquals(ParsedResultRow(3,"Networks","NET-101","A",8.0,3), known.results.single())
        val unclear = CuimsParser.parse("Semester 3\nCourse Code Subject Name Credits Grade Grade Point\nNET-101 Mathematics 2 A 8")
        assertTrue(unclear.results.isEmpty())
        assertTrue(ResultEvidence.ROW_UNCLEAR in unclear.resultGaps)
        val explicitMissing = CuimsParser.parse("Semester 3\nSubject Course Code Credits Grade Grade Point\nData Networks NET-101 - A 8")
        assertEquals(-1, explicitMissing.results.single().credits)
        assertEquals(8.0, explicitMissing.results.single().gradePoint, 0.0)
    }

    @Test fun finalEmptyFieldsInPipeTablesStayMissingAndMalformedCodedRowsAreDisclosed() {
        for (text in listOf(
            "Semester 3\nCode|Subject|Grade|Points\nCS-901|Systems|B|",
            "Semester 3\n|Code|Subject|Grade|Points|\n|CS-901|Systems|B||"
        )) {
            val r = CuimsParser.parse(text).results.single()
            assertEquals("B",r.grade); assertEquals(-1.0,r.gradePoint,0.0)
        }
        val mixed = page(listOf(listOf("Semester 3"),listOf("Code","Subject","Credits","Grade","Points"),
            listOf("CS-901","Networks","A","8"), listOf("MA-301","Algebra","4","C","4"),
            listOf("PH-201","Physics","2","Withheld","—")))
        assertEquals(listOf("MA-301"), mixed.results.map { it.code })
        assertTrue(ResultEvidence.ROW_UNCLEAR in mixed.resultGaps)
    }

    @Test fun nestedResultsCannotResurrectOneConflictingCourseButKeepUnrelatedEvidence() {
        val first=ParsedResultRow(2,"Networks","CS-201","B",6.0,3)
        val second=first.copy(subject="Algebra",code="MA-202",grade="A",gradePoint=8.0)
        val clash=AutoSync.merge(listOf(ParseResult(results=listOf(first, first.copy(code="CS – 201", grade="C")))), emptyList())
        val later=AutoSync.merge(listOf(clash,ParseResult(results=listOf(first,second))),emptyList())
        assertEquals(listOf(second),later.results)
        assertTrue(ResultEvidence.CONFLICT in later.resultGaps)
    }

    @Test fun shiftedCodelessOrCompactCodedRowsRemainPartialWithoutPromotingGradeTableFooters() {
        val codeless = page(listOf(listOf("Semester 3"),listOf("Subject","Credits","Grade","Points"),
            listOf("Synthetic Systems","B","6"),listOf("Algebra","4","C","4"),listOf("Total","","","")))
        assertEquals(listOf("Algebra"),codeless.results.map { it.subject })
        assertEquals(setOf(ResultEvidence.ROW_UNCLEAR),codeless.resultGaps)
        val compact = page(listOf(listOf("Semester 3"), listOf("Code","Subject","Credits","Grade","Points"),
            listOf("CS101","Networks","B","6")))
        assertTrue(compact.results.isEmpty()); assertTrue(ResultEvidence.ROW_UNCLEAR in compact.resultGaps)
    }
    @Test fun codelessAliasCannotReviveConflictingCodeInEitherOrderButAnotherCodeIsIndependent() {
        val row=ParsedResultRow(3,"Synthetic Systems","CS-901","A",8.0,4)
        val alias=row.copy(code="",subject="  Synthetic   Systems ")
        val other=row.copy(code="CS-902")
        for (all in listOf(listOf(alias,row,row.copy(grade="B"),other),listOf(row,row.copy(grade="B"),alias,other))) {
            val initial=AutoSync.merge(listOf(ParseResult(results=all)),emptyList())
            val nested=AutoSync.merge(listOf(initial,ParseResult(results=listOf(alias,row,other))),emptyList())
            assertEquals(listOf(other),initial.results); assertEquals(listOf(other),nested.results)
            assertTrue(ResultEvidence.CONFLICT in nested.resultGaps)
        }
    }

    @Test fun blankGradeIsDisclosedEvenWhenItsCourseCodeIsMissingAndOtherResultsAreComplete() {
        val noCode = listOf(listOf("Semester 3"), listOf("Subject","Credits","Grade","Grade Point"),
            listOf("Network Design","3","B","6"), listOf("Synthetic Systems","3","",""), listOf("Total","6","",""))
        val emptyCode = listOf(listOf("Semester 3"), listOf("Code","Subject","Credits","Grade","Grade Point"),
            listOf("NET-301","Network Design","3","B","6"), listOf("","Synthetic Systems","3","",""))
        for (table in listOf(noCode,emptyCode)) {
            val data = page(table,text = "Overall CGPA: 8.35")
            val receipt = PortalSyncReceipt(SavedImportRows(results=1),reportedCgpaSaved=true)
            assertEquals(listOf("Network Design"),data.results.map { it.subject })
            assertEquals(setOf(ResultEvidence.GRADE_MISSING),data.resultGaps)
            assertEquals(listOf(ResultEvidence.GRADE_MISSING),receipt.incompleteParts(step,data))
        }
        val footerOnly = page(listOf(listOf("Semester 3"),listOf("Subject","Credits","Grade","Grade Point"),
            listOf("Network Design","3","B","6"),listOf("Total Quality Management","3","A","8"),listOf("Grand Total","6","","")))
        assertTrue(footerOnly.resultGaps.isEmpty())
        assertEquals(listOf("Network Design","Total Quality Management"),footerOnly.results.map { it.subject })
    }

    @Test fun onlyComputesWeightedSemesterAverageWhenEveryContributingWeightIsReported() {
        assertNull(ResultEvidence.weightedAverage(emptyList()))
        assertNull(ResultEvidence.weightedAverage(listOf(0 to 0.0)))
        assertNull(ResultEvidence.weightedAverage(listOf(3 to 9.0,-1 to 8.0)))
        assertNull(ResultEvidence.weightedAverage(listOf(3 to 9.0,4 to -1.0)))
        assertNull(ResultEvidence.weightedAverage(listOf(3 to Double.NaN)))
        assertEquals(0.0, ResultEvidence.weightedAverage(listOf(3 to 0.0))!!, 0.0)
        assertEquals(8.0, ResultEvidence.weightedAverage(listOf(4 to 8.0, 0 to -1.0))!!, 0.0)
        assertEquals(7.5, ResultEvidence.weightedAverage(listOf(3 to 7.0,3 to 8.0))!!, 0.0)
    }
}
