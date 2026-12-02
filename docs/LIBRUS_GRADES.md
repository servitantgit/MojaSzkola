# Librus grades

The Android grades repository loads the standard `GET /Grades` collection and the additional grade collections declared by the FSC catalog. Subject labels are resolved from response `Resources.Subjects` and, when needed, the catalog-declared `GET /Subjects` directory; ID-only references are never presented as a fabricated common subject.

## Sources

- **Standard**: `grades-standard` -> `/Grades`. Required core source; follows `Pages.Next` only on the same HTTPS origin and exact collection path, with the catalog page limit and loop detection.
- **Point**: `grades-point` -> `/PointGrades`. Requested only when `Units` contains `PointGradesEnabled: true`.
- **Descriptive**: `grades-descriptive` -> `/DescriptiveGrades`. Requested only when `Units` contains `DescriptiveGradesEnabled: true`. The displayed value uses `Map` or `RealGradeValue`, not the `Grade` scale range.
- **Free text**: `grades-text` -> `/BaseTextGrades`. Records explicitly hidden from the grades view are excluded.
- **Behaviour**: `grades-behaviour` -> `/BehaviourGrades/Points`. Kept under the separate subject label `Zachowanie`; symbolic labels are resolved from `BehaviourGrades/Types`.

Related catalog-declared endpoints are used to resolve point categories and comments, descriptive skills and comments, text categories, and behaviour types and comments. Grade values remain strings, preserving symbols and text rather than coercing them to numbers.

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

Unit tests use synthetic response fixtures. They verify source gating, category/comment resolution, symbolic values, and behaviour labels. This does not yet prove that every optional collection is enabled or accessible for every real Librus account. Homework assignments and real-account end-to-end verification remain separate work.


## Date semantics

Each grade preserves its displayed date separately from its addition date. The “Додані цього тижня” screen filter uses only the addition date fields (`AddDate`, `AddedDate`, `Created`, `CreatedAt`) and the current calendar week from Monday through today, including Saturday and Sunday.

## Display ordering

The dashboard preview and each subject's grade list sort by the grade date in descending order, so the newest dated records appear first. If the grade date is missing or invalid, the addition date is used as a fallback; records without either usable date appear last. The order returned by Librus is not treated as chronological.
