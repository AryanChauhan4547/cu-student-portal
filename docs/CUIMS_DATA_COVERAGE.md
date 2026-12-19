# CUIMS data coverage

The app displays cached data and refreshes through the official CUIMS WebView.
No section listed here has been certified against a live student account. Test
fixtures use invented student records and are not included in the APK.

| App section | What the current code can show | Known gap |
| --- | --- | --- |
| Home profile | Name, course, section and mentor can come from CUIMS profile text. The profile photo is a student-selected local image. | UID and portrait are not automatically verified or imported from CUIMS. |
| CGPA and results | Home and Results show explicitly reported CUIMS CGPA when detected. Result rows can sync. | Live layouts are unverified. Semester averages calculated locally are not university-reported CGPA. |
| Attendance | Official totals and labeled dated sessions are separate. Present, absent, authorized leave, cancelled and pending are shown only when present in the dated rows. | CUIMS must expose dated detail; totals, a timetable, and a leave application cannot fill the history bars. |
| Subject timetable and Course Plan | Subject detail shows the synced subject slots first and matching course-plan entries separately. Prediction changes only the on-screen scenario. | Teacher codes and some course-plan formats or attachments need real, redacted samples. |
| Marks | Obtained and maximum marks can sync to the existing radar and list. | Assessment identity and dates are not reliably preserved in all supported layouts. |
| Date Sheet | Dated subject rows can be imported. | Real CUIMS exam-table formats are not tested. |
| Notices and Messages | Local features and a portal-text import path exist. | Structured notices, attachments and message details are not verified. |
| Fees, Leaves, Hostel & Mess | Local records and a portal-text import path exist. | Paid/due breakdowns, leave approvals and separate hostel or mess records are not reliably extracted. |
| ID Card | A local reference card shows the saved profile and masked UID. | It is not an official card; no official portrait or scannable barcode is imported. |

For the next sync audit, collect user-approved redacted screenshots or minimal
field-only examples from the official pages. Preserve headers, date formats and
status labels. Omit names, UID, photos, payment references, passwords, CAPTCHAs,
cookies and other session information. Validate each section against fixtures and
then a user-observed live refresh before marking it verified.
