package com.aryan.custudentportal

import com.aryan.custudentportal.domain.CuimsParser
import com.aryan.custudentportal.domain.Logic
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    @Test fun canMissExact() {
        assertEquals(0, Logic.canMiss(19, 25, 75))   // 76% -> miss 1 = 73.07 no
        assertEquals(2, Logic.canMiss(27, 34, 75))   // miss2=75.0 ok, miss3=72.9 no
        assertEquals(17, Logic.canMiss(160, 196, 75))
    }
    @Test fun mustAttendExact() {
        assertEquals(5, Logic.mustAttend(25, 35, 75))
    }
    @Test fun dcpdTarget() {
        assertTrue(Logic.isDcpd("Soft Skills", "STIDP-151"))
        assertEquals(90, Logic.targetFor("DCPD Aptitude", ""))
        assertEquals(75, Logic.targetFor("Python Programming", "26CAT-631"))
    }
    @Test fun radarAverage() {
        assertEquals(76.3, Logic.radarAverage(listOf(70.0, 76.0, 80.0, 74.0, 76.0, 81.0, 74.0, 75.0)), 0.6)
    }
    @Test fun parseAttendanceOrders() {
        val r = CuimsParser.parse("""
            PL/SQL Lab 26CAP-602 25 19 6 76%
            Advanced Database Management System 26CAT-601 27 34 79.4%
        """.trimIndent())
        assertEquals(2, r.attendance.size)
        assertEquals(19, r.attendance[0].attended); assertEquals(25, r.attendance[0].total)
        assertEquals(27, r.attendance[1].attended); assertEquals(34, r.attendance[1].total)
    }
    @Test fun parseTimetableLine() {
        val r = CuimsParser.parse("Friday 09:55 - 10:40 AM Python Programming Tutorial GP-A Block-E1-109")
        assertEquals(1, r.slots.size)
        assertEquals(5, r.slots[0].day); assertEquals(595, r.slots[0].startMin)
        assertTrue(r.slots[0].subject.contains("Python"))
    }
    @Test fun parseMarks() {
        val r = CuimsParser.parse("Advanced DBMS 26CAT-601 MST-1 14/20")
        assertEquals(1, r.marks.size); assertEquals(14.0, r.marks[0].marks, 0.01)
    }
    @Test fun extractorJson() {
        val json = """{"tables":[[["Subject","Total","Present","%"],["Python Programming","40","32","80%"]]],"text":""}"""
        val r = CuimsParser.parseExtractorJson(json)
        assertEquals(1, r.attendance.size); assertEquals(32, r.attendance[0].attended)
    }
    @Test fun exactPredictionAtNinetyPercentDoesNotAddAnExtraClass() {
        assertEquals(10, Logic.mustAttend(8, 10, 90))
        assertEquals(90.0, Logic.percentAfter(8, 10, 0, 10), 0.0001)
        assertEquals(2, Logic.canMiss(27, 34, 75))
    }
}
