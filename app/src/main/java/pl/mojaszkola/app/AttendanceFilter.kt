package pl.mojaszkola.app

import pl.mojaszkola.app.protocol.LibrusAttendanceRecord

internal enum class AttendanceFilter {
    ALL,
    ABSENCES,
    LATE
}

internal fun filterAttendanceRecords(
    records: List<LibrusAttendanceRecord>,
    filter: AttendanceFilter
): List<LibrusAttendanceRecord> = when (filter) {
    AttendanceFilter.ALL -> records
    AttendanceFilter.ABSENCES -> records.filter { it.isPresenceKind == false }
    AttendanceFilter.LATE -> records.filter {
        val name = it.typeName?.trim()?.lowercase().orEmpty()
        name.startsWith("spóźn") || name.startsWith("spozn")
    }
}
