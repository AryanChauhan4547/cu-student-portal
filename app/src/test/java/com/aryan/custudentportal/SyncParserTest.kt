package com.aryan.custudentportal

import com.aryan.custudentportal.domain.CuimsParser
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
    }

    @Test fun tableTimetableExtractorJson() {
        val json = """{"page_title":"Time Table","url":"https://students.cuchd.in/tt","tables_found":1,"tables":[[["Day","Subject","Time","Room"],["Friday","Python Programming","09:55 AM 10:40 AM","Block-E1-109"]]],"blocks":[],"headings":[],"text":""}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertEquals(1, r.tablesFound)
        assertTrue(r.slots.isNotEmpty())
        assertEquals(5, r.slots[0].day)
    }

    @Test fun emptyPageDiagnostics() {
        val json = """{"page_title":"Login","url":"https://students.cuchd.in/","tables_found":0,"tables":[],"blocks":[],"headings":["Welcome"],"text":"Enter User Id NEXT"}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertTrue(r.isEmpty)
        assertEquals("Login", r.pageTitle)
    }
}
