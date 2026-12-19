# CU Student Portal

An offline-first Android companion for Chandigarh University students — attendance
with safe-to-miss prediction, timetable, marks performance radar, results/CGPA,
and local modules for messages, date sheet, leaves, notices, fees, hostel & mess,
and a digital ID reference card. Everything in one app, always available offline.


## Screenshots

| Login | Home | TimeTable | Marks | Result | App Lock |
|---|---|---|---|---|---|
| ![Login](docs/screenshots/login.png) | ![Home](docs/screenshots/home.png) | ![TimeTable](docs/screenshots/timetable.png) | ![Marks](docs/screenshots/marks.png) | ![Result](docs/screenshots/result.png) | ![App Lock](docs/screenshots/lock.png) |

*Screenshots use generic sample data.*

## Features

- **Official CUIMS sign-in, inside the app** — The approved HTTPS sign-in
  pages (`students.cuchd.in` and `uims.cuchd.in`) open in CU Student Portal,
  not in a separate browser. The app reuses an existing session for as long as
  CUIMS accepts it. If you need to sign in again, enter your password and
  complete any CAPTCHA that CUIMS presents on the official page.
- **Sync with review** — after login, open your Attendance / Timetable / Marks
  page in the portal and tap "Sync my data from this page". The app reads the
  visible tables (read-only), shows a review screen, and imports only after you
  confirm. Paste-text import is a built-in fallback; subjects, timetable and attendance can also be edited in-app after login.
- **Home** — greeting and profile, course/mentor card, CGPA hide toggle, and
  8 quick-action modules: Messages, Prediction, Date Sheet, Leaves, Notices,
  Fees, Hostel & Mess, ID Card — all working local modules, no dead buttons.
- **Subject cards** — animated attendance ring with target tick, "Safe to miss
  N classes" / must-attend pill, attended/total, last-5 class dots, filter & sort.
- **Prediction** — can-miss / must-attend calculation per subject and overall,
  with a forecast slider. Targets default to 75% for basic subjects and 90%
  for DCPD subjects, and are configurable in Settings.
- **TimeTable** — Mon–Sat day pills with per-day class counts, class cards with
  teacher name + E-code, group (GP-A/GP-All), Lecture/Tutorial/Practical/Lab
  type pill, time range and block/room. Full add/edit/delete.
- **Marks** — performance radar with average pill (tap a point for detail),
  subjects/exams summary chips, expandable per-subject exam lists.
- **Result** — semester selector, grades, SGPA/CGPA progression across semesters.
- **Offline-first database** — Room (SQLite) is the single source of truth.
  Screens render instantly from local data with no loading spinners; sync
  updates the UI reactively in the background. See [DATABASE.md](DATABASE.md).
- **Design** — muted academic palette (deep petrol teal + warm amber on ink),
  Inter typography, spring-based motion, haptics, edge-to-edge layout,
  dark ink theme and warm paper light theme.
- **Backup** — export/import your full data as versioned JSON through the
  system file picker.

## Download & install

1. Download `CU-Student-Portal-v1.apk` from the
   [GitHub Release](https://github.com/AryanChauhan4547/cu-student-portal/releases).
2. Open the APK on your phone and allow **Install unknown apps** for your
   browser/file manager when Android asks.
3. Install and open the app. **Android 10 (API 29) or newer is required.**
4. The APK is debug-signed (a sideload build, not a Play Store build), so
   Play Protect may ask for confirmation — that is expected.

## How login & sync work

1. To connect for the first time, open CUIMS from the app's sign-in screen.
   The **official CUIMS portal** opens inside the app, without launching a
   separate browser.
2. If your current CUIMS session is still valid, you do not need to sign in
   again. Otherwise, follow the university's sign-in steps and complete a
   CAPTCHA only if the university page asks for one.
3. **Auto Sync (v1.5, login detection fixed v1.6):** as soon as login succeeds, the app automatically
   syncs Profile → Attendance → Timetable → Marks → Syllabus → Result →
   Date Sheet → Notices → Messages → Fees → Leaves → Hostel & Mess behind a
   progress screen, imports everything, and takes you straight Home — no
   page-by-page tapping, no review dialog. Sections whose portal link is not
   found are skipped with a note. Dashboard survey/document rows are strictly
   filtered and never imported as subjects. Re-run anytime with the
   **Auto Sync** button on Home.
4. Previously imported records stay available offline from the local database,
   even if the CUIMS session expires in the meantime. Reconnect inside the app
   when you next want to sync fresh records.

## Privacy & security

- **CU Student Portal does not store your CUIMS password.** The official
  university page handles password entry and submission. The app does not read
  or autofill the password or solve the university CAPTCHA.
- **No app backend, analytics, or ads.** Academic records are stored in a
  local database. Android system backup is currently enabled and may restore
  app data after reinstall; manually exported backup files are separate.
- Sync is read-only and user-initiated: it reads the tables visible on the
  portal page you opened, and nothing is imported without your review.
- The only network destination the app opens is the official portal domain
  (`cuchd.in`). Backups leave the phone only when you export them yourself.
- **App PIN lock (v1.3):** optional 4-6 digit PIN protects local data if the
  phone is stolen. The PIN is stored only as a salted PBKDF2 hash, never plain.
  Optional biometric unlock, re-lock after a background timeout, and
  **5 wrong PIN attempts wipe all local data** (database, profile/UID, CUIMS
  session, files). The failed-attempt counter survives app restarts.
- **Root check (v1.3):** on a rooted device the app refuses to show data
  (best-effort detection; data is not deleted, unroot and reopen).
- Screenshots are blocked on the lock and login screens; a Settings toggle
  can block them across the whole app.

## Tech stack

- **Kotlin** + **Jetpack Compose** (Material 3), single-activity architecture
- **Room** (SQLite) offline-first database with Flow-based reactive UI
- **DataStore** for profile/settings, ViewModel + StateFlow
- `minSdk 29` (Android 10), `targetSdk 35`, `compileSdk 36`
- Unit tests for prediction math and portal parsing; Compose screenshot renders

## Database

Room is the single source of truth: normalized schema with foreign keys,
indices on hot queries, unique keys for de-duplication, WAL mode, and SQL
aggregates for attendance percentages, safe-to-miss inputs, radar averages
and CGPA. Sync merges incrementally — portal totals win, manual records are
never wiped, and every import records its provenance. Full schema and design
notes: [DATABASE.md](DATABASE.md).

## Build from source

Requirements: JDK 17 or 21 and the Android SDK (platform 36).

```bash
./gradlew assembleDebug        # build the debug APK
./gradlew testDebugUnitTest    # run unit tests
```

The APK is produced at `app/build/outputs/apk/debug/app-debug.apk`.
GitHub Actions workflows for CI build/test and tag-based releases are in
`.github/workflows/`.

## Roadmap & honest limits

- Sync extraction depends on the CUIMS page layout. If the portal changes its
  pages, extraction may need an update; paste-text import
  keep working regardless.
- There is no background auto-sync — syncing is a deliberate tap, so the app
  never touches the portal without you.
- The release APK is debug-signed and larger than a Play Store build would be.
  A signed release build and store publishing are future work.
- Planned: security pack (domain lock, biometric app lock, encrypted
  database), richer result analytics, and reminder notifications.

