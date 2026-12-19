# Database — CU Student Portal

Room (SQLite) is the **single source of truth, offline-first**. The UI reads
only local Flows; WebView sync never sits in the UI path, so screens render
instantly from cache and update reactively when a sync lands.

## Engine settings

- WAL journal mode, `foreign_keys=ON`, `synchronous=NORMAL`.
- Schema exported to `app/schemas/` (version 1). No destructive fallback —
  future changes ship as explicit migrations.
- All imports run in a single transaction (all-or-nothing) on the IO dispatcher;
  parsing happens off the main thread.
- ViewModels expose `StateFlow` via `stateIn(WhileSubscribed(5000))` +
  `distinctUntilChanged`; LazyColumns use stable keys.

## Tables

| Table | Purpose | Key constraints / indices |
|---|---|---|
| `subjects` | Subject + portal base totals | PK `id`, **unique `code`**, `source`, `updated_at` |
| `slots` | Timetable classes | FK `subject_id → subjects` (CASCADE), indices `subject_id`, `day_of_week`, **unique `(day_of_week, start_min, subject_id)`** |
| `attendance_records` | Manual P/A/C marks | FK subject CASCADE, index `subject_id`, **unique `(subject_id, date)`** |
| `assessments` | Marks entries | FK subject CASCADE, index `subject_id`, **unique `(subject_id, name, date)`** |
| `semester_results` | Grades per semester | index `semester`, unique `(semester, subject_code)` |
| `module_items` | Messages/date sheet/leaves/notices/fees/hostel | index `(kind, date)` |
| `sync_log` | Every import: source, counts, timestamp | PK `id` |

Profile/settings live in **DataStore** (name, section, course, mentor, UID,
theme, target, photo **path** — the photo itself is a file, never a blob).

## Aggregates in SQL (no in-memory loops)

- Home subject summary: one query joins `subjects` with P/A counts from
  `attendance_records` → attended/total/percent per subject.
- Marks summary: `AVG(marks*100.0/max_marks)` grouped by subject for the radar.
- Safe-to-miss / must-attend are pure functions of those aggregates
  (`domain/Logic.kt`, unit-tested).

## Sync & conflict rule

Incremental merge, upsert by natural key (subject code; slot day+start+subject;
assessment subject+name+date). **Manual data is never wiped.**
Portal wins for totals, with a guard: in *merge* mode totals never shrink
(`max(old, new)`); *replace* mode (explicit checkbox on the review screen)
sets exact portal values. Rows carry a source and timestamp. A committed
table import records its source in `sync_log`; this is an app-wide activity
record, not proof every section refreshed.

## Local backup

Settings → Export/Import backup uses the existing versioned JSON format.
Import is a transactional merge: it adds missing, identifiable records and
keeps existing records, including newer CUIMS marks, slots and grades. It
skips incomplete or ambiguous records instead of guessing a link. Importing
the same file again does not refresh its timestamp or create duplicates.
The receipt distinguishes new, retained and skipped entries.

A local import does not confirm whose CUIMS account is active or whether an
individual section is current. The screen's table activity label is app-wide
and identifies local backup, pasted data or CUIMS imports separately. Android
system backup behavior and the contents of exported files are unchanged.
