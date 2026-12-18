# CU Student Portal

Offline-first Android companion for Chandigarh University students — attendance with
safe-to-miss prediction, timetable, marks performance radar, results/CGPA, and
local modules for messages, date sheet, leaves, notices, fees, hostel & mess and
a digital ID reference card.

> **Unofficial student companion. Not affiliated with Chandigarh University / CUIMS.**

## Screenshots

| Login | Home | TimeTable | Marks | Result |
|---|---|---|---|---|
| ![Login](docs/screenshots/login.png) | ![Home](docs/screenshots/home.png) | ![TimeTable](docs/screenshots/timetable.png) | ![Marks](docs/screenshots/marks.png) | ![Result](docs/screenshots/result.png) |

## Install (sideload)

1. Download `CU-Student-Portal-v1.apk` from the GitHub Release.
2. On the phone, open the APK and allow **Install unknown apps** for your browser/file manager when Android asks.
3. Install. Requires **Android 14 (API 34) or newer**.
4. The APK is debug-signed (sideload build), so Play Protect may ask for confirmation — this is expected for non-Play-Store builds.

## Login & sync (how it works, honestly)

- Tap **Login with CUIMS**. The app opens the **official CUIMS portal**
  (`uims.cuchd.in` / `students.cuchd.in`) inside an in-app WebView.
- **You type your UID, password and captcha on the official page.** This app
  never reads, stores or transmits password fields, never solves captcha and
  never auto-submits credentials. The session cookie stays in the WebView.
- After login, open your Attendance / Timetable / Marks page in the portal and
  tap **Sync my data from this page**. The app reads the visible tables
  (read-only), shows a **review screen**, and only imports after you confirm.
- Fallbacks: paste portal page text, manual entry, or demo data.
- Limits: extraction depends on the CUIMS page layout; if the portal changes,
  use paste/manual. Sessions expire — just log in again in the WebView.
  There is no background auto-sync and no server: **all data lives in a local
  Room (SQLite) database on your phone** (see [DATABASE.md](DATABASE.md)).

## Features

- **Home** — profile, course/mentor card, CGPA hide toggle, 8 quick actions,
  subject cards with attendance ring (target tick), safe-to-miss / must-attend
  pill, attended/total, last-5 class dots, filter & sort.
- **Prediction** — can-miss / must-attend math, forecast slider (75% basic,
  90% DCPD targets, configurable).
- **TimeTable** — Mon–Sat day pills with class counts, teacher + E-code,
  group, Lecture/Tutorial/Practical pills, time, block/room, full CRUD.
- **Marks** — performance radar (tap a point), subjects/exams chips,
  expandable per-subject exam lists, assessments CRUD.
- **Result** — semester selector, grades, SGPA/CGPA progression.
- **Modules** — Messages, Date Sheet (countdown), Leaves, Notices, Fees
  (total/paid/due), Hostel & Mess, ID Card reference — all local CRUD.
- Dark ink theme + warm paper light theme, Inter typography, spring motion,
  haptics, edge-to-edge, accessibility labels.
- Backup export/import (versioned JSON) via the system file picker.

## Build from source

```bash
./gradlew assembleDebug          # debug APK
./gradlew testDebugUnitTest      # unit tests
```

- Kotlin + Jetpack Compose (Material 3), Room, DataStore.
- `minSdk 34` (Android 14), `targetSdk/compileSdk 36`.
- CI: `.github/workflows/android.yml` builds + tests on every push and uploads
  the APK artifact. Pushing a `v*` tag runs `release.yml`, which builds the APK
  and attaches it to a GitHub Release.

## Privacy

No analytics, no ads, no account, no server. Your academic data never leaves
the phone except when you export a backup yourself.
