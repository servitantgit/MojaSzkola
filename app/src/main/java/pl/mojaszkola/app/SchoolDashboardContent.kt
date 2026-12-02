package pl.mojaszkola.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import pl.mojaszkola.app.protocol.LibrusGrade
import pl.mojaszkola.app.protocol.LibrusHomework
import pl.mojaszkola.app.protocol.LibrusTimetableWeek

@Composable
internal fun SchoolDashboardContent(
    restoredStatus: String?, restoredLocally: Boolean,
    timetable: LibrusTimetableWeek?, timetableLoading: Boolean, timetableStatus: String?,
    weekStart: String, currentWeekStart: String,
    grades: List<LibrusGrade>, gradesLoading: Boolean, gradesStatus: String?,
    homework: List<LibrusHomework>, homeworkLoading: Boolean, homeworkStatus: String?,
    profileStatus: String?, classStatus: String?,
    dashboardFreshness: Map<String, Long?>,
    refreshingAll: Boolean,
    autoRefreshHours: Int,
    onAutoRefreshHoursChange: (Int) -> Unit,
    onRefreshAll: () -> Unit,
    onWeekChange: (String) -> Unit,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    childName: String,
    selectedHomeworkKind: String
 ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (selectedTab) {
            0 -> OverviewContent(timetable, grades, homework, onTabSelected)
            1 -> TimetableContent(timetable, timetableLoading, timetableStatus, weekStart, currentWeekStart, onWeekChange)
            2 -> GradesContent(grades, gradesLoading, gradesStatus)
            3 -> HomeworkContent(homework, homeworkLoading, homeworkStatus, selectedHomeworkKind)
            4 -> AccountSettingsContent(
                childName, restoredStatus, restoredLocally, profileStatus, classStatus,
                dashboardFreshness, refreshingAll, autoRefreshHours,
                onAutoRefreshHoursChange, onRefreshAll
            )
        }
    }
}

@Composable
private fun AccountSettingsContent(
    childName: String,
    restoredStatus: String?,
    restoredLocally: Boolean,
    profileStatus: String?,
    classStatus: String?,
    dashboardFreshness: Map<String, Long?>,
    refreshingAll: Boolean,
    autoRefreshHours: Int,
    onAutoRefreshHoursChange: (Int) -> Unit,
    onRefreshAll: () -> Unit
) {
    var autoRefreshMenuExpanded by remember { mutableStateOf(false) }
    val autoRefreshLabel = when (autoRefreshHours) {
        6 -> "кожні 6 год"
        12 -> "кожні 12 год"
        24 -> "раз на добу"
        else -> "вимкнено"
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Мій навчальний день", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(childName.ifBlank { "Ім’я дитини не отримано" }, style = MaterialTheme.typography.titleMedium)
            Text(restoredStatus ?: if (restoredLocally) "Сесію відновлено локально. Дані можуть бути з кешу."
                else "Відображаються збережені на пристрої дані.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            profileStatus?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            classStatus?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
            Text("Останнє оновлення", fontWeight = FontWeight.SemiBold)
            listOf("Профіль" to "profile", "Клас" to "class", "Розклад" to "timetable",
                "Оцінки" to "grades", "Завдання" to "homework").forEach { (label, key) ->
                val updatedAt = dashboardFreshness[key]
                val freshnessText = if (updatedAt == null) "ще не оновлювалися" else formatFreshness(updatedAt)
                Text("$label: $freshnessText", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = onRefreshAll, enabled = !refreshingAll) {
                Text(if (refreshingAll) "Оновлення…" else "Підтягнути з Librus")
            }
            TextButton(onClick = { autoRefreshMenuExpanded = true }) {
                Text("Автооновлення: $autoRefreshLabel")
            }
            DropdownMenu(expanded = autoRefreshMenuExpanded, onDismissRequest = { autoRefreshMenuExpanded = false }) {
                listOf(0 to "Вимкнено", 6 to "Кожні 6 годин", 12 to "Кожні 12 годин", 24 to "Раз на добу")
                    .forEach { (hours, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            autoRefreshMenuExpanded = false
                            onAutoRefreshHoursChange(hours)
                        })
                    }
            }
        }
    }
}

@Composable
internal fun DashboardNavigationBar(selectedTab: Int, onTabSelected: (Int) -> Unit) {
    val tabs = listOf(
        Triple("Огляд", "🏠", 0),
        Triple("Розклад", "🗓️", 1),
        Triple("Оцінки", "⭐", 2),
        Triple("Завдання", "📚", 3),
        Triple("Налаштування", "⚙️", 4)
    )
    NavigationBar {
        tabs.forEach { (label, icon, index) ->
            NavigationBarItem(
                selected = selectedTab == index,
                onClick = { onTabSelected(index) },
                icon = { Text(icon, style = MaterialTheme.typography.titleMedium) },
                label = null,
                alwaysShowLabel = false,
                modifier = Modifier.semantics { contentDescription = label }
            )
        }
    }
}

@Composable
private fun OverviewContent(
    timetable: LibrusTimetableWeek?, grades: List<LibrusGrade>, homework: List<LibrusHomework>,
    onOpenTab: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SummaryCard("Розклад", timetable?.days?.values?.sumOf { it.size }?.toString() ?: "—",
            "уроків у вибраному тижні") { onOpenTab(1) }
        SummaryCard("Оцінки", grades.size.toString(), "отриманих записів") { onOpenTab(2) }
        val homeworkOnly = homework.filter { it.kind == "homework" }
        SummaryCard("Домашні завдання", homeworkOnly.size.toString(), "записів у списку") { onOpenTab(3) }
        SectionHeading("Останні оцінки")
        if (grades.isEmpty()) EmptyState("Оцінок поки немає або вони ще не завантажені.")
        else grades.take(4).forEach { grade ->
            Card(Modifier.fillMaxWidth().clickable { onOpenTab(2) }) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(grade.subject.ifBlank { "Без назви предмета" }, fontWeight = FontWeight.Medium)
                        Text(listOf(grade.category, grade.date).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(grade.value.ifBlank { "—" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
        SectionHeading("Найближчі завдання")
        val upcomingHomework = splitHomeworkItems(homeworkOnly).currentAndFuture.sortedBy { it.date.ifBlank { "9999" } }
        if (upcomingHomework.isEmpty()) EmptyState("Домашніх завдань не знайдено.")
        else upcomingHomework.take(3).forEach { item ->
            Card(Modifier.fillMaxWidth().clickable { onOpenTab(3) }) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.subject.ifBlank { "Інший предмет" }, fontWeight = FontWeight.Medium)
                    Text(item.text, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                    if (item.date.isNotBlank()) Text(item.date, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(title: String, value: String, subtitle: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun TimetableContent(
    timetable: LibrusTimetableWeek?, loading: Boolean, status: String?,
    weekStart: String, currentWeekStart: String, onWeekChange: (String) -> Unit
) {
    var selectedSubstitution by remember { mutableStateOf<pl.mojaszkola.app.protocol.LibrusTimetableLesson?>(null) }
    val monday = remember(weekStart) {
        runCatching { LocalDate.parse(weekStart) }.getOrElse { LocalDate.now().with(DayOfWeek.MONDAY) }
    }
    val today = LocalDate.now()
    val defaultExpandedDay = today.takeIf {
        !it.isBefore(monday) && !it.isAfter(monday.plusDays(6))
    } ?: monday
    var expandedDay by remember(weekStart) { mutableStateOf<LocalDate?>(defaultExpandedDay) }
    val dayLabels = listOf("ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "НД")
    val weekDates = (0L..6L).map(monday::plusDays)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeading("Розклад")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = !loading, onClick = {
                runCatching { monday.minusWeeks(1).toString() }.getOrNull()?.let(onWeekChange)
            }) { Text("‹") }
            OutlinedButton(enabled = !loading && weekStart != currentWeekStart, onClick = { onWeekChange(currentWeekStart) }) {
                Text("Поточний")
            }
            OutlinedButton(enabled = !loading, onClick = {
                runCatching { monday.plusWeeks(1).toString() }.getOrNull()?.let(onWeekChange)
            }) { Text("›") }
        }
        Text(
            "Тиждень: ${monday.format(DateTimeFormatter.ofPattern("dd.MM"))} – ${monday.plusDays(6).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (loading) Text("Завантаження розкладу…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { EmptyState(it) }

        val days = timetable?.days.orEmpty()
        if (!loading && days.isEmpty() && status.isNullOrBlank()) {
            EmptyState("На цей тиждень занять не знайдено.")
        } else {
            weekDates.forEachIndexed { index, date ->
                val dateKey = date.toString()
                val lessons = days[dateKey].orEmpty()
                    .sortedWith(compareBy({ it.number ?: Int.MAX_VALUE }, { it.start }))
                val expanded = expandedDay == date
                Card(Modifier.fillMaxWidth().clickable(enabled = !loading) {
                    expandedDay = if (expanded) null else date
                }) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "${dayLabels[index]} · ${date.format(DateTimeFormatter.ofPattern("dd.MM"))}",
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    if (lessons.isEmpty()) "Занять поки немає" else "Занять: ${lessons.size}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(if (expanded) "⌃" else "⌄", style = MaterialTheme.typography.titleLarge)
                        }
                        if (expanded) {
                            HorizontalDivider()
                            if (lessons.isEmpty()) {
                                Text(
                                    "Немає уроків або запланованих занять",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            lessons.forEachIndexed { lessonIndex, lesson ->
                                if (lessonIndex > 0) HorizontalDivider()
                                Row(
                                    Modifier.fillMaxWidth().clickable(enabled = lesson.substitution) {
                                        selectedSubstitution = lesson
                                    }.padding(vertical = if (lesson.substitution) 4.dp else 0.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(Modifier.weight(0.27f)) {
                                        Text(lesson.number?.toString() ?: "—", fontWeight = FontWeight.Bold)
                                        val time = listOf(lesson.start, lesson.end).filter { it.isNotBlank() }.joinToString("–")
                                        if (time.isNotBlank()) Text(
                                            time,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Column(Modifier.weight(0.73f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(lesson.subject, fontWeight = FontWeight.Medium)
                                        val details = listOf(
                                            lesson.room.takeIf { it.isNotBlank() }?.let { "Каб. $it" },
                                            lesson.teacher
                                        ).filterNotNull().joinToString(" · ")
                                        if (details.isNotBlank()) Text(
                                            details,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (lesson.cancelled) Text(
                                            "Скасовано",
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                        if (lesson.substitution) Text(
                                            "Заміна · натисніть для деталей",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.tertiary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        lesson.substitutionNote?.takeIf { it.isNotBlank() }?.let {
                                            Text(it, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    selectedSubstitution?.let { lesson ->
        AlertDialog(
            onDismissRequest = { selectedSubstitution = null },
            title = { Text("Заміна уроку") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val time = listOf(lesson.start, lesson.end).filter { it.isNotBlank() }.joinToString("–")
                    Text(
                        listOf(lesson.number?.let { "Урок №$it" }, formatDay(lesson.date), time.takeIf { it.isNotBlank() })
                            .filterNotNull().joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("БУЛО", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Предмет: ${lesson.originalSubject ?: "Не вказано"}")
                    Text("Учитель: ${lesson.originalTeacher ?: "Не вказано"}")
                    Text("Кабінет: ${lesson.originalRoom ?: "Не вказано"}")
                    HorizontalDivider()
                    Text("СТАЛО", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                    Text("Предмет: ${lesson.subject}")
                    Text("Учитель: ${lesson.teacher.ifBlank { "Не вказано" }}")
                    Text("Кабінет: ${lesson.room.ifBlank { "Не вказано" }}")
                    lesson.substitutionNote?.takeIf { it.isNotBlank() }?.let {
                        HorizontalDivider()
                        Text("Примітка: $it", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedSubstitution = null }) { Text("Закрити") } }
        )
    }
}
@Composable
private fun GradesContent(grades: List<LibrusGrade>, loading: Boolean, status: String?) {
    var onlyCurrentWorkWeek by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val workWeek = currentWorkWeekRange(today)
    val visibleGrades = if (onlyCurrentWorkWeek) filterGradesAddedInCurrentWorkWeek(grades, today) else grades
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeading("Оцінки за предметами")
        FilterChip(
            selected = onlyCurrentWorkWeek,
            onClick = { onlyCurrentWorkWeek = !onlyCurrentWorkWeek },
            label = { Text("Додані цього тижня") }
        )
        if (onlyCurrentWorkWeek) {
            Text(
                "Період: ${workWeek.start.format(DateTimeFormatter.ofPattern("dd.MM"))} – ${workWeek.end.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (loading) Text("Завантаження оцінок…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { EmptyState(it) }
        if (!loading && visibleGrades.isEmpty() && status.isNullOrBlank()) {
            EmptyState(if (onlyCurrentWorkWeek) "Цього навчального тижня оцінок не додано." else "Оцінок не знайдено.")
        }
        visibleGrades.groupBy { it.subject.ifBlank { "Інший предмет" } }.toSortedMap().forEach { (subject, items) ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(subject, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Оцінка", Modifier.weight(0.22f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Тип / семестр", Modifier.weight(0.48f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Дата", Modifier.weight(0.30f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                    items.sortedWith(compareBy({ it.date }, { it.category })).forEachIndexed { index, grade ->
                        if (index > 0) HorizontalDivider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(grade.value.ifBlank { "—" }, Modifier.weight(0.22f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                            Column(Modifier.weight(0.48f)) {
                                Text(grade.category.ifBlank { grade.sourceType }, style = MaterialTheme.typography.bodySmall)
                                if (grade.semester.isNotBlank()) Text(grade.semester, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(grade.date.ifBlank { "—" }, Modifier.weight(0.30f), style = MaterialTheme.typography.bodySmall)
                        }
                        if (grade.comment.isNotBlank()) Text("Коментар: ${grade.comment}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (grade.teacher.isNotBlank()) Text("Учитель: ${grade.teacher}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeworkTypeSwitcher(
    items: List<LibrusHomework>,
    selectedKind: String,
    onSelected: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            modifier = Modifier.weight(1f),
            selected = selectedKind == "homework",
            onClick = { onSelected("homework") },
            label = { Text("Домашні (${items.count { it.kind == "homework" }})", maxLines = 1) }
        )
        FilterChip(
            modifier = Modifier.weight(1f),
            selected = selectedKind == "exam",
            onClick = { onSelected("exam") },
            label = { Text("Контрольні (${items.count { it.kind == "exam" }})", maxLines = 1) }
        )
    }
}

@Composable
private fun HomeworkContent(
    items: List<LibrusHomework>,
    loading: Boolean,
    status: String?,
    selectedKind: String
) {
    var showPast by remember(selectedKind) { mutableStateOf(false) }
    var examsNearestFirst by remember(selectedKind) { mutableStateOf(true) }
    val selectedItems = items.filter { it.kind == selectedKind }
    val sections = splitHomeworkItems(
        selectedItems,
        nearestFirst = selectedKind == "exam" && examsNearestFirst
    )
    val title = if (selectedKind == "homework") "Домашні завдання" else "Контрольні"
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeading("Домашні та контрольні")
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (selectedKind == "exam") {
            OutlinedButton(
                onClick = { examsNearestFirst = !examsNearestFirst },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (examsNearestFirst) "Сортування: найближчі першими" else "Сортування: найдальші першими")
            }
        }
        if (loading) Text("Завантаження…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        status?.takeIf { it.isNotBlank() }?.let { EmptyState(it) }
        if (!loading && selectedItems.isEmpty() && status.isNullOrBlank()) {
            EmptyState(if (selectedKind == "homework") "Домашніх завдань не знайдено." else "Контрольних не знайдено.")
        }
        sections.currentAndFuture.forEach { item -> HomeworkItemCard(item) }
        if (sections.past.isNotEmpty()) {
            TextButton(onClick = { showPast = !showPast }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showPast) "Згорнути минулі (${sections.past.size})"
                    else "Показати минулі (${sections.past.size})")
            }
            if (showPast) sections.past.forEach { item -> HomeworkItemCard(item, past = true) }
        }
    }
}

@Composable
private fun HomeworkItemCard(item: LibrusHomework, past: Boolean = false) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(item.subject.ifBlank { "Інший предмет" }, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                if (item.date.isNotBlank()) Text(item.date, style = MaterialTheme.typography.labelMedium,
                    color = if (past) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
            }
            Text(item.text, style = MaterialTheme.typography.bodyMedium)
            if (item.kind == "exam" && (item.category.isNotBlank() || item.time.isNotBlank())) {
                Text(listOf(item.category, item.time).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.teacher.isNotBlank()) Text("Учитель: ${item.teacher}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun EmptyState(text: String) {
    Card(Modifier.fillMaxWidth()) {
        Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatDay(raw: String): String {
    val date = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return raw
    val day = date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.forLanguageTag("uk"))
    return "$day, ${date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}"
}


private fun formatFreshness(epochMillis: Long): String {
    val dateTime = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val dateLabel = when (dateTime.toLocalDate()) {
        today -> "сьогодні"
        today.minusDays(1) -> "вчора"
        else -> dateTime.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    }
    return "$dateLabel, ${dateTime.format(DateTimeFormatter.ofPattern("HH:mm"))}"
}
