package com.aryan.custudentportal.data

import com.aryan.custudentportal.domain.AutoSync
import com.aryan.custudentportal.domain.ResultEvidence
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.ParsedProfile

internal const val BACKUP_IMPORT_SOURCE = "import"

/** Ordinary backup imports merge into the device, never replacing saved records. */
data class BackupMergeReceipt(val added: Int, val keptExisting: Int, val skipped: Int)

/** Rows accepted by a committed Room import, not the parser's candidate counts. */
data class SavedImportRows(
    val attendance: Int = 0,
    val history: Int = 0,
    val timetable: Int = 0,
    val marks: Int = 0,
    val results: Int = 0,
    val modulesByKind: Map<String, Int> = emptyMap()
) {
    val total: Int get() = attendance + history + timetable + marks + results + modulesByKind.values.sum()
}

data class PortalSyncReceipt(
    val rows: SavedImportRows,
    val profileFields: Set<String> = emptySet(),
    val reportedCgpaSaved: Boolean = false,
    val profileStoreUnavailable: Boolean = false
) {
    val savedAnything: Boolean get() = rows.total > 0 || profileFields.isNotEmpty() || reportedCgpaSaved

    fun incompleteParts(step: AutoSync.Step, observed: ParseResult): List<String> {
        fun missingRows(label: String, saved: Int, found: Int) = when {
            saved == 0 -> listOf(label)
            saved < found -> listOf("$label ($saved of $found saved)")
            else -> emptyList()
        }
        return when (step.label) {
            "Profile" -> listOf("name", "course", "section", "mentor").filterNot(profileFields::contains)
            "Attendance" -> missingRows(step.label, rows.attendance, observed.attendance.size)
            "Attendance History" -> missingRows(step.label, rows.history, observed.attendanceHistory.size)
            "Timetable" -> missingRows(step.label, rows.timetable, observed.slots.size)
            "Marks" -> missingRows(step.label, rows.marks, observed.marks.size)
            "Result" -> missingRows("result rows", rows.results, observed.results.size) +
                (if (reportedCgpaSaved) emptyList() else listOf("CGPA")) + ResultEvidence.gaps(observed)
            else -> {
                val kind = AutoSync.moduleKinds[step.label] ?: return listOf(step.label)
                missingRows(step.label, rows.modulesByKind[kind] ?: 0, observed.moduleItems.count { it.kind == kind })
            }
        }
    }
}

/** A manual value which was kept instead of the portal value isn't a refreshed field. */
internal fun confirmedProfileFields(observed: ParsedProfile?, saved: Profile): Set<String> = buildSet {
    if (observed == null) return@buildSet
    fun confirm(field: String, value: String, stored: String) {
        if (value.isNotBlank() && value.trim().equals(stored.trim(), ignoreCase = true)) add(field)
    }
    confirm("name", observed.name, saved.name)
    confirm("course", observed.course, saved.course)
    confirm("section", observed.section, saved.section)
    confirm("mentor", observed.mentor, saved.mentor)
}
