package pl.mojaszkola.app

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.mojaszkola.app.protocol.LibrusAttendanceRecord

class AttendanceFilterTest {
    private fun record(id: String, typeName: String?, isPresenceKind: Boolean?) =
        LibrusAttendanceRecord(
            id = id,
            date = "2026-12-10",
            lessonNo = 1,
            semester = "1",
            typeId = id,
            typeName = typeName,
            isPresenceKind = isPresenceKind,
            subject = "Matematyka"
        )

    @Test
    fun allFilterKeepsEveryAttendanceRecord() {
        val records = listOf(
            record("absence", "Nieobecność", false),
            record("late", "Spóźnienie", true),
            record("present", "Obecność", true),
            record("unknown", null, null)
        )

        assertEquals(records, filterAttendanceRecords(records, AttendanceFilter.ALL))
    }

    @Test
    fun absenceFilterKeepsOnlyAbsences() {
        val records = listOf(
            record("absence", "Nieobecność", false),
            record("late", "Spóźnienie", true),
            record("present", "Obecność", true),
            record("unknown", null, null)
        )

        assertEquals(listOf("absence"), filterAttendanceRecords(records, AttendanceFilter.ABSENCES).map { it.id })
    }

    @Test
    fun lateFilterKeepsOnlyPolishLateLabels() {
        val records = listOf(
            record("absence", "Nieobecność", false),
            record("late", "Spóźnienie", true),
            record("late-unaccented", "Spoznienie", true),
            record("present", "Obecność", true),
            record("unknown", null, null)
        )

        assertEquals(
            listOf("late", "late-unaccented"),
            filterAttendanceRecords(records, AttendanceFilter.LATE).map { it.id }
        )
    }
}
