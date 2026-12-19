package com.aryan.custudentportal

import com.aryan.custudentportal.domain.AutoSync
import com.aryan.custudentportal.domain.CuimsParser
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.ParsedAttendance
import com.aryan.custudentportal.domain.ParsedProfile
import org.junit.Assert.*
import org.junit.Test

class SyncParserTest {
    @Test fun combinedAttendedTotalIsAttendanceNotMarks() {
        val r = CuimsParser.parse("PL/SQL Lab 26CAP-602 19/25 76%")
        assertEquals(1, r.attendance.size)
        assertEquals(19, r.attendance[0].attended)
        assertEquals(25, r.attendance[0].total)
        assertEquals("26CAP-602", r.attendance[0].code)
        assertTrue(r.marks.isEmpty())
    }

    @Test fun examFractionStaysMarks() {
        val r = CuimsParser.parse("Advanced DBMS 26CAT-601 MST 18/30")
        assertEquals(1, r.marks.size)
        assertTrue(r.attendance.isEmpty())
    }

    @Test fun divGridExtractorJson() {
        val json = """{"page_title":"Attendance","url":"https://students.cuchd.in/attendance","tables_found":0,"tables":[],"blocks":["Advanced Database Management System 26CAT-601 27/34 79%","Design and Analysis of Algorithms 26CAT-611 82%"],"headings":["My Attendance"],"text":""}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertEquals(2, r.attendance.size)
        assertEquals("Attendance", r.pageTitle)
        assertEquals(0, r.tablesFound)
        assertEquals(2, r.rowsFound)
        assertEquals(listOf("My Attendance"), r.headings)
        val pctOnly = r.attendance.first { it.code == "26CAT-611" }
        assertEquals(82, pctOnly.attended)
        assertEquals(100, pctOnly.total)
        assertFalse(pctOnly.exactCounts)
        assertEquals(1, AutoSync.sectionCount(AutoSync.steps.first { it.label == "Attendance" }, r))
    }

    @Test fun structuredExactAttendanceBeatsBodyPercentage() {
        val json = """{"page_title":"Attendance","url":"https://students.cuchd.in/attendance","tables":[[["Databases 26CAT-601 20/25 80%"]]],"text":"Databases 26CAT-601 99%"}"""
        val row = CuimsParser.parseExtractorJson(json).attendance.single()
        assertEquals(20, row.attended)
        assertEquals(25, row.total)
        assertTrue(row.exactCounts)
    }

    @Test fun tableTimetableExtractorJson() {
        val json = """{"page_title":"Time Table","url":"https://students.cuchd.in/tt","tables_found":1,"tables":[[["Day","Subject","Time","Room"],["Friday","Python Programming","09:55 AM 10:40 AM","Block-E1-109"]]],"blocks":[],"headings":[],"text":""}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertEquals(1, r.tablesFound)
        assertTrue(r.slots.isNotEmpty())
        assertEquals(5, r.slots[0].day)
    }

    @Test fun dashboardGarbageRowsRejected() {
        // Live evidence 2026-12-18: dashboard survey/document rows became subjects.
        val text = """
            times/week 1/2
            Q . How often do you work out? 1/3
            Daily times/week times/week Rarely Never
            .Pending Documents: The status 1/1 of Pending documents is as given below, you are required to submit the same in Block B (Room No. (General category) and Room No. (Scholarship stds.) (Abbreviation: MIG: Migration, CHAR/ CHR: Character, DIP: Diploma, ORG: Original)
        """.trimIndent()
        val r = CuimsParser.parse(text)
        assertTrue("garbage must not parse: ${r.attendance}", r.attendance.isEmpty())
        assertTrue(r.marks.isEmpty())
        assertTrue("filtered counted", r.filteredCount >= 3)
    }

    @Test fun dashboardExtractorJsonIsDashboardWithNoSubjects() {
        val json = """{"page_title":"Dashboard","url":"https://students.cuchd.in/dashboard","tables_found":9,"tables":[[["Q . How often do you work out?","1/3"],["Pending Documents","1/1"]]],"blocks":["times/week 1/2"],"headings":["Welcome"],"text":"Dashboard Logout Pending Documents Q . How often do you work out? 1/3"}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertTrue(r.attendance.isEmpty())
        assertEquals("dashboard", r.pageType)
        assertTrue(r.filteredCount >= 1)
    }

    @Test fun attendanceWithCodesParsesCleanly() {
        val text = """
            Subject Course Code Attended Total Percentage
            PL/SQL Lab 26CAP-602 19 25 76%
            Advanced Database Management System 26CAT-601 27/34 79%
            Design and Analysis of Algorithms 26CAT-611 82%
        """.trimIndent()
        val r = CuimsParser.parse(text)
        assertEquals(3, r.attendance.size)
        assertEquals(19, r.attendance.first { it.code == "26CAP-602" }.attended)
        assertEquals(34, r.attendance.first { it.code == "26CAT-601" }.total)
    }

    @Test fun attendanceHeaderContextWithoutCodes() {
        val text = """
            Subject Attended Total Percentage
            Physics 19 25 76%
            Chemistry 27 34 79%
        """.trimIndent()
        val r = CuimsParser.parse(text)
        assertEquals(2, r.attendance.size)
    }

    @Test fun bareFractionWithoutCodeOrHeaderRejected() {
        val r = CuimsParser.parse("Random Thing 19/25")
        assertTrue(r.attendance.isEmpty())
        assertTrue(r.filteredCount >= 1)
    }

    @Test fun resultTableParsesGrades() {
        val json = """{"page_title":"Result","url":"https://students.cuchd.in/result","tables_found":1,"tables":[[["Semester 1"],["Subject","Course Code","Credits","Grade","Grade Point"],["Advanced Database Management System","26CAT-601","3","A","8"],["PL/SQL Lab","26CAP-602","2","A+","9"],["Semester 2"],["Design and Analysis of Algorithms","26CAT-611","3","B+","7"]]],"blocks":[],"headings":["Result"],"text":""}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertEquals(3, r.results.size)
        assertEquals("marks", r.pageType)
        val dbms = r.results.first { it.code == "26CAT-601" }
        assertEquals(1, dbms.semester); assertEquals("A", dbms.grade)
        assertEquals(8.0, dbms.gradePoint, 0.01); assertEquals(3, dbms.credits)
        assertEquals(2, r.results.first { it.code == "26CAT-611" }.semester)
    }

    @Test fun profileLabelValuesExtracted() {
        val text = """
            Student Name: Test Student
            Program: MCA (CC and DevOps)
            Section: 26MCC-101
            Mentor Name: Dr. Example Mentor
            Pending Documents: submit in Block B
        """.trimIndent()
        val p = CuimsParser.parseProfile(text)
        assertEquals("Test Student", p.name)
        assertTrue(p.course.contains("MCA"))
        assertEquals("26MCC-101", p.section)
        assertTrue(p.mentor.contains("Example Mentor"))
        // Dashboard sync: profile comes through parse(), garbage subjects do not.
        val r = CuimsParser.parse(text + "\nQ . How often do you work out? 1/3")
        assertTrue(r.attendance.isEmpty())
        assertEquals("Test Student", r.profile?.name)
    }

    @Test fun profileUsesAdjacentCellsAndCombinesSeparatePortalPages() {
        val dashboard = CuimsParser.parseExtractorJson(
            """{"url":"https://students.cuchd.in/dashboard","tables":[[["Student Name","Test Student"],["Section","26MCC-101"]]]}"""
        )
        val detail = CuimsParser.parseExtractorJson(
            """{"url":"https://students.cuchd.in/profile","tables":[[["Program Name","Example Degree"],["Mentor Name","Dr. Example"]]]}"""
        )
        assertEquals(ParsedProfile("Test Student", "Example Degree", "26MCC-101", "Dr. Example"),
            AutoSync.merge(listOf(dashboard, detail), emptyList()).profile)
        assertNull(AutoSync.merge(listOf(ParseResult()), emptyList()).profile)
    }

    @Test fun mentorNameCannotBecomeStudentName() {
        val onlyMentor = CuimsParser.parseProfile("Mentor Name: Dr. Example")
        assertEquals("", CuimsParser.parseProfile("Mentor Full Name: Dr. Example").name)
        assertEquals("", onlyMentor.name)
        assertEquals("Dr. Example", onlyMentor.mentor)
        val both = CuimsParser.parseProfile("Mentor Name: Dr. Example\nName: Test Student")
        assertEquals("Test Student", both.name)
        assertEquals("Dr. Example", both.mentor)
    }

    @Test fun exactSameMarksForDifferentOfficialCoursesDoNotCollapse() {
        val raw = """{
          "url":"https://students.cuchd.in/marks","page_title":"Marks",
          "tables":[[["Subject","Course Code","Exam","Marks"],
            ["Databases","CS-101","MST","18/30"],
            ["Databases","CS-102","MST","18/30"]]],
          "text":"Databases CS-101 MST 18/30"
        }"""
        val parsed = CuimsParser.parseExtractorJson(raw)
        assertEquals(setOf("CS-101", "CS-102"), parsed.marks.map { it.code }.toSet())
        assertEquals(2, parsed.marks.size)
        assertEquals(2, AutoSync.merge(listOf(parsed, parsed), emptyList()).marks.size)
    }

    @Test fun sectionIdentityUsesVisiblePageContextNotUnrelatedHeadings() {
        val result = AutoSync.steps.first { it.label == "Result" }
        val unrelated = ParseResult(pageTitle = "Dashboard", headings = listOf("Student Profile"))
        assertFalse(AutoSync.identifiesSection(result, unrelated))
        assertTrue(AutoSync.identifiesSection(result, unrelated.copy(headings = listOf("Semester Results"))))
        assertTrue(AutoSync.identifiesSection(result, unrelated.copy(pageTitle = "Consolidated Mark Sheet")))
    }

    @Test fun portalCgpaCanArriveWithoutResultRows() {
        val parsed = CuimsParser.parseExtractorJson(
            """{"url":"https://students.cuchd.in/result","page_title":"Result","tables":[[["CGPA","8.45"]]]}"""
        )
        assertEquals(8.45, parsed.reportedCgpa ?: -1.0, 0.0)
        assertTrue(parsed.results.isEmpty())
        val step = AutoSync.steps.first { it.label == "Result" }
        assertEquals(listOf("result rows"), AutoSync.missingFields(step, parsed))
        val profile = AutoSync.steps.first { it.label == "Profile" }
        assertEquals(listOf("name", "course", "section"), AutoSync.missingFields(profile,
            ParseResult(profile = ParsedProfile(mentor = "Dr. Example"))))
    }

    @Test fun autoSyncSequenceAndMerge() {
        assertEquals(listOf("Profile", "Attendance", "Attendance History", "Timetable", "Marks", "Syllabus", "Result",
                "Date Sheet", "Notices", "Messages", "Fees", "Leaves", "Hostel & Mess"),
            AutoSync.steps.map { it.label })
        val merged = AutoSync.merge(
            listOf(
                ParseResult(profile = ParsedProfile(name = "Test Student")),
                ParseResult(attendance = listOf(ParsedAttendance("Physics", "PHY-101", 19, 25, 76.0))),
                ParseResult()
            ),
            listOf("Marks: portal menu me link nahi mila, skip kiya")
        )
        assertEquals(1, merged.attendance.size)
        assertEquals("Test Student", merged.profile?.name)
        assertTrue(merged.warnings.any { it.contains("skip") })
        assertEquals(1, AutoSync.sectionCount(AutoSync.steps.first { it.label == "Attendance" }, merged))
        assertEquals(0, AutoSync.sectionCount(AutoSync.steps.first { it.label == "Marks" }, merged))
    }

    @Test fun dateSheetRowsParseWithCountdownDate() {
        val r = CuimsParser.parse("""
            Advanced Database Management System 26CAT-601 20 Dec 2026 10:00 AM Block-E1-213
            PL/SQL Lab 26CAP-602 22-12-2026 02:00 PM Block-E1-415 Seat A12
        """.trimIndent())
        val ds = r.moduleItems.filter { it.kind == "datesheet" }
        assertEquals(2, ds.size)
        assertEquals("2026-12-20", ds[0].date)
        assertTrue(ds[0].title.contains("26CAT-601"))
        assertEquals("2026-12-22", ds[1].date)
    }

    @Test fun marksTableAndSyllabusParse() {
        val r = CuimsParser.parse("""
            Subject Marks Obtained Max Marks
            Advanced DBMS 26CAT-601 MST-1 14 20
            Design and Analysis of Algorithms 26CAT-611 Quiz 8 10
        """.trimIndent())
        assertEquals(2, r.marks.size)
        assertEquals(14.0, r.marks[0].marks, 0.01)
        val syl = CuimsParser.parseModulePage("syllabus", """
            Syllabus
            Unit 1: Introduction to DBMS and ER Model
            Unit 2: Normalization and Transactions
            Logout
        """.trimIndent())
        assertEquals(2, syl.size)
        assertTrue(syl[0].title.contains("Unit 1"))
    }

    @Test fun garbageSubjectCleanupPredicate() {
        assertTrue(CuimsParser.isGarbageSubject(
            ".Pending Documents: The status of Pending documents is as given below", "", "cuims-webview"))
        assertTrue(CuimsParser.isGarbageSubject("Q . How often do you work out?", "", "cuims-autosync"))
        assertFalse(CuimsParser.isGarbageSubject("Advanced Database Management System", "26CAT-601", "cuims-webview"))
        assertFalse(CuimsParser.isGarbageSubject(".Pending Documents: manual note", "", "manual"))
    }

    @Test fun emptyPageDiagnostics() {
        val json = """{"page_title":"Login","url":"https://students.cuchd.in/","tables_found":0,"tables":[],"blocks":[],"headings":["Welcome"],"text":"Enter User Id NEXT"}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertTrue(r.isEmpty)
        assertEquals("Login", r.pageTitle)
    }
    @Test fun takesReportedCgpaNotSgpaOrEstimatedGrades() {
        val r = CuimsParser.parseExtractorJson("""{"page_title":"Semester Result","url":"https://students.cuchd.in/results","text":"SGPA: 9.20\nOverall CGPA: 8.41\nSemester CGPA: 8.12"}""")
        assertEquals(8.41, r.reportedCgpa!!, 0.0001)
        assertFalse(r.isEmpty)
        assertEquals(1, AutoSync.sectionCount(AutoSync.steps.first { it.label == "Result" }, r))
        assertEquals(r.reportedCgpa, AutoSync.merge(listOf(r, ParseResult()), emptyList()).reportedCgpa)
    }

    @Test fun acceptsSingleCgpaOnOfficialResultsPage() {
        val r = CuimsParser.parseExtractorJson("""{"page_title":"Result","url":"https://uims.cuchd.in/result","tables":[[["CGPA","8.72"]]],"text":"SGPA: 9.0"}""")
        assertEquals(8.72, r.reportedCgpa!!, 0.0001)
    }

    @Test fun doesNotGuessCgpaFromAmbiguousOrUntrustedData() {
        val r = CuimsParser.parseExtractorJson("""{"page_title":"Result","url":"https://students.cuchd.in/results","text":"CGPA: 7.8\nCGPA: 8.4\nSGPA: 9.0"}""")
        assertNull(r.reportedCgpa)
        assertNull(CuimsParser.parse("Overall CGPA: 9.8").reportedCgpa)
        assertNull(CuimsParser.parseExtractorJson("""{"page_title":"Result","url":"https://students.cuchd.in.invalid/result","text":"Overall CGPA: 9.9"}""").reportedCgpa)
        assertNull(CuimsParser.parseExtractorJson("""{"page_title":"Result","url":"https://students.cuchd.in/result","text":"CGPA: 10.75"}""").reportedCgpa)
    }
    @Test fun associatesCoursePlanRowsWithExplicitCourseCode() {
        val json = """{"page_title":"Course Plan 26CAP-602","url":"https://students.cuchd.in/course-plan","text":"Unit 1: Data modeling"}"""
        val row = CuimsParser.parseExtractorJson(json).moduleItems.single { it.kind == "syllabus" }
        assertTrue(row.title.startsWith("26CAP-602 · "))
    }
}
