package pl.mojaszkola.app

import kotlinx.serialization.Serializable

/** A user-created weekly activity belonging to one local child account. */
@Serializable
data class AdditionalLesson(
    val id: String,
    /** ISO-8601 weekday number: Monday=1 through Sunday=7. */
    val weekday: Int,
    val title: String,
    val teacher: String,
    val place: String
)

internal fun validateAdditionalLesson(lesson: AdditionalLesson): String? = when {
    lesson.id.isBlank() || lesson.id.length > 80 -> "Invalid ID"
    lesson.weekday !in 1..7 -> "Invalid weekday"
    lesson.title.isBlank() || lesson.title.length > 120 -> "Invalid title"
    lesson.teacher.isBlank() || lesson.teacher.length > 120 -> "Invalid teacher"
    lesson.place.isBlank() || lesson.place.length > 160 -> "Invalid place"
    else -> null
}
