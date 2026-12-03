# Librus timetable

## Current implementation

`LibrusTimetableRepository` loads a requested week through the FSC catalog endpoint `timetables`:

- `GET /Timetables?weekStart=YYYY-MM-DD`
- The request uses the existing authenticated Librus transport and app-scoped cookie jar.
- Invalid dates are rejected before network access.
- HTTP 401 is reported as unauthorized; 403 and unsupported responses remain unknown; server/network failures are unavailable.
- The raw `Timetable` object and `Resources` directory are retained in `LibrusTimetableWeek`.

## Normalized lesson data

The repository also creates `days: Map<String, List<LibrusTimetableLesson>>` keyed by ISO date. It supports the observed FSC input forms: nested period arrays, sparse period arrays, flat lesson arrays, and numeric-keyed period objects.

Resource IDs are resolved against `Resources.Subjects`, `Resources.Users`/`Teachers`, and `Resources.Classrooms`. Lesson values include number, subject, teacher, room, start/end time, cancellation, substitution, and available original subject/teacher/room values.

The normalization follows the existing FSC implementation in `functions/lib/librus.js` (`parseTimetable`, `buildResourceMaps`, `flattenDayEntries`, and `entryToLesson`). It does not infer a class name or any undocumented timetable fields.

## Substitution enrichment

After a valid timetable response, the repository follows the FSC lookup order: `/Substitutions` without a query, then `/Substitutions?weekStart=YYYY-MM-DD`, then the declared `/Calendars/Substitutions` fallback. Substitution dates support ISO dates, date-time prefixes, day-month-year strings, Unix timestamps, and bounded nested date fields. Supported collection forms include named arrays and date-keyed maps. Records are matched to lessons by ISO date and lesson number (including the FSC-supported `Period` alias), then used to apply replacement subject/teacher/classroom values while preserving original values and any substitution note. Original and replacement classroom fields support `OrgClassroom`/`OrgRoom`/`ClassroomFrom` and `Classroom`/`Room`/`ClassroomTo`/`RoomTo`. A substitution is retained only when subject, teacher, classroom, or note actually differs, matching FSC's `pruneEmptySubstitution` behavior.

A 401 from either substitution endpoint is treated as an expired session. Other substitution endpoint failures do not discard an otherwise valid timetable. The implementation is a bounded subset of FSC parsing: it does not guess undocumented fields or claim complete parity with FSC.

## Compose UI and week navigation

After a validated login or restored session, the app loads the current Monday-to-Sunday week and groups lessons by date. Available lesson number, subject, time, teacher, room, cancellation, and substitution notes are displayed. Substitutions use separate `Було` and `Стало` sections showing subject, teacher, and classroom on both sides.

The week controls request the previous or next Monday-based week, or return to the current week. Controls are disabled while a request is running, and the previous week's lessons are cleared when switching so they cannot be mistaken for the newly selected week. Requests continue to use the authenticated Librus transport. The timetable screen keeps the week range and day/date selector, without repeating the page title or displaying lesson-count badges.

## Homework and exam indicators

The timetable compares each lesson with the locally loaded homework/exam list using the exact lesson date and subject name (case-insensitive, trimmed). Matching homework is marked with a pencil icon and matching tests with a notebook icon; both can appear on one lesson. Tapping any lesson opens its details and the matching assignment/test descriptions. Records without a valid matching date or subject are not attached, so the UI does not guess associations.

## Not implemented yet

- Bell schedule enrichment.
- Persistent timetable caching and offline refresh.

These are separate steps and should be implemented only against confirmed API response data.
