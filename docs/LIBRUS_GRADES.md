# Librus grades

The Android grades repository loads the standard `GET /Grades` collection and the additional grade collections declared by the FSC catalog. Subject labels are resolved from response `Resources.Subjects` and, when needed, the catalog-declared `GET /Subjects` directory; ID-only references are never presented as a fabricated common subject.

## Sources

- **Standard**: `grades-standard` -> `/Grades`. Required core source; follows `Pages.Next` only on the same HTTPS origin and exact collection path, with the catalog page limit and loop detection.
- **Point**: `grades-point` -> `/PointGrades`. Requested only when `Units` contains `PointGradesEnabled: true`.
- **Descriptive**: `grades-descriptive` -> `/DescriptiveGrades`. Requested only when `Units` contains `DescriptiveGradesEnabled: true`. The displayed value uses `Map` or `RealGradeValue`, not the `Grade` scale range.
- **Free text**: `grades-text` -> `/BaseTextGrades`. Records explicitly hidden from the grades view are excluded.
- **Behaviour**: `grades-behaviour` -> `/BehaviourGrades/Points`. Kept under the separate subject label `Zachowanie`; symbolic labels are resolved from `BehaviourGrades/Types`.

Related catalog-declared endpoints are used to resolve point categories and comments, descriptive skills and comments, text categories, and behaviour types and comments. Grade values remain strings, preserving symbols and text rather than coercing them to numbers. Point-grade percentages are calculated only from the documented numeric `GradeValue` (earned points) and the matching category maximum `ValueTo`; ordinary, descriptive, free-text, and behaviour grades do not receive an inferred percentage.

## Failure handling

- HTTP 401 from a requested source expires the authenticated session.
- The standard collection is required. A failed or unknown standard response fails the grades load.
- Point and descriptive sources are skipped when the corresponding `Units` flag is absent or false.
- A failed optional source or lookup does not erase successfully parsed grades from other sources.
- Unknown payload shapes are not treated as successful empty collections.
- Successfully parsed standard and available optional grades are stored in the encrypted Room cache.
- A matching cached grade snapshot is used only for network I/O failures and HTTP 5xx from the required standard collection.
- HTTP 401, HTTP 403, malformed JSON, unknown collection shapes, and other invalid responses are not hidden by cached grades.

## Verification limits

Unit tests use synthetic response fixtures. They verify source gating, category/comment resolution, symbolic values, and behaviour labels. They also verify point-grade percentage calculation from `GradeValue / ValueTo`. This does not yet prove that every optional collection is enabled or accessible for every real Librus account. Homework assignments and real-account end-to-end verification remain separate work.


## Date semantics

Each grade preserves its displayed date separately from its addition date. The “Додані цього тижня” screen filter uses only the addition date fields (`AddDate`, `AddedDate`, `Created`, `CreatedAt`) and the current calendar week from Monday through today, including Saturday and Sunday.

## Display ordering

The dashboard preview and each subject's grade list sort by the grade date in descending order, so the newest dated records appear first. If the grade date is missing or invalid, the addition date is used as a fallback; records without either usable date appear last. The order returned by Librus is not treated as chronological.

## Subject averages by semester

The Periods view displays a weighted average per subject and semester. It uses only ordinary numeric grades from `Grades` that are marked as counting towards the average. Category metadata comes from `Grades/Categories` (`Weight`, `CountToTheAverage`); school-specific handling of `+`, `-`, and zero comes from `GradingSystem` (`plusValue`, `minusValue`, `countZero`). If either lookup is unavailable, the parser uses Librus-compatible defaults: weight 1, all grades count, +0.5, -0.25, and zero excluded. A category's explicit weight of zero remains zero and is not silently replaced by 1.

Point, descriptive, free-text and behaviour grades are not mixed into the ordinary 1–6 average. Point grades retain their separate percentage calculation. Grades without a numeric 1–6 value, symbolic marks, and grades marked not to count are excluded. The displayed count is the number of eligible grades with positive weight.

Semester assignment prefers the `Semester` value attached to the grade by Librus. The class-specific `EndFirstSemester` date is only a fallback when a grade has no recognized semester label. The weekly "added this week" filter does not change semester averages.

**Verification limit:** Librus's `Grades/Averages` endpoint is known to return `Status: Disabled` on at least one tested school, and its enabled response shape has not been confirmed in the public reverse-engineered notes. This implementation therefore calculates per-subject averages locally from Librus-provided weights and grading rules; it does not yet consume a precomputed per-subject average response. This avoids guessing an undocumented response schema.


## Period averages for point grades

The Grades > Periods view keeps ordinary weighted 1–6 averages and point-grade percentages separate for each subject and semester. Ordinary averages use the category weight and school grading rules described above. Point averages are the arithmetic mean of the valid Librus-provided percentage metadata (percentage) for point-grade records; values without that metadata are excluded rather than inferred from the displayed grade text. The UI labels ordinary values with / 6 and point values with %, and shows their eligible counts separately. These are local calculations, not a claim that Librus's disabled/undocumented per-subject averages endpoint was consumed.
