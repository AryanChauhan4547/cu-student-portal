package com.aryan.custudentportal

import com.aryan.custudentportal.domain.AttendanceHistoryParser
import com.aryan.custudentportal.domain.CuimsParser
import com.aryan.custudentportal.domain.ParsedAttendanceEvent
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class AttendanceHistoryParserTest {
    private fun parse(json: String) = AttendanceHistoryParser.parse(JSONArray(json))

    @Test fun readsOnlyExplicitDatedStatuses() {
        val events = parse("""[[
            ["Course Code","Subject Name","Lecture Date","Attendance Status","Session ID","Class Time"],
            ["26cat-601","Database Systems","24/07/2026","Present"," LECTURE-7 ","9:05 AM"],
            ["26CAT-601","Database Systems","2026-07-25","A","","09:05 AM - 10:00 AM"],
            ["26CAT-601","Database Systems","26-Jul-2026","Authorized leave","",""],
            ["26CAT-601","Database Systems","27 July 2026","Cancelled","",""],
            ["26CAT-601","Database Systems","28.07.2026","Pending","",""]
        ]]""")
        assertEquals(listOf("P", "A", "L", "C", "Q"), events.map { it.status })
        assertEquals((24..28).map { "2026-07-$it" }, events.map { it.date })
        assertEquals(listOf("id:lecture-7", "time:09:05", "", "", ""), events.map { it.sessionKey })
    }

    @Test fun doesNotGuessFromTotalsRequestsOrBadDates() {
        assertTrue(parse("""[
            [["Course Code","Subject","Attended","Total","Percentage"],["D102","Databases","19","25","76%"]],
            [["Date","Subject","Status","Leave Type"],["2026-07-23","Databases","Approved","Medical"]],
            [["Date","Subject","Attendance Status"],["31/04/2026","Databases","Present"],["2026-07-23","","Present"]],
            [["Date","Course Code","Attendance Status"],["2026-07-24","D102","Approved"]]
        ]""").isEmpty())
    }

    @Test fun keepsSeparateSessionsAndRejectsUnresolvedConflicts() {
        val events = parse("""[[
            ["Date","Subject","Attendance Status","Class Time"],
            ["2026-07-22","Databases","Present","09:05"],
            ["2026-07-22","Databases","Absent","09:05"],
            ["2026-07-23","Databases","Present","09:05"],
            ["2026-07-23","Databases","Absent","10:30 AM"],
            ["2026-07-23","Databases","Present","9:05 AM"],
            ["2026-07-23","Databases","Absent",""]
        ]]""")
        assertEquals(listOf("time:09:05", "time:10:30"), events.map { it.sessionKey })
        assertEquals(listOf("P", "A"), events.map { it.status })
    }

    @Test fun historyPageDoesNotCreateFakeTotalsOrDateSheetRows() {
        val json = """{"page_title":"Attendance History","url":"https://students.cuchd.in/attendance/history",
          "tables":[[["Date","Subject","Attendance Status"],["7/8/2026","Databases","Present"]]],
          "text":"Databases 7/8/2026 Present"}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertEquals(listOf(ParsedAttendanceEvent("", "Databases", "2026-08-07", "", "P")), r.attendanceHistory)
        assertTrue(r.attendance.isEmpty())
        assertTrue(r.moduleItems.isEmpty())
        assertTrue(CuimsParser.parseExtractorJson(json.replace("students.cuchd.in", "students.cuchd.in.invalid"))
            .attendanceHistory.isEmpty())
    }
}
