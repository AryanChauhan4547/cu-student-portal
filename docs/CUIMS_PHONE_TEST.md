# CUIMS session check on Android

The test build keeps the Home screen available offline, reuses a valid official
CUIMS WebView session, and does not save or fill passwords or CAPTCHAs itself.
A CAPTCHA-only return is **not** guaranteed; the university controls expiry and
which challenge it displays.

1. Open **Home → Your Subjects → Auto Sync**. If the official CUIMS page requests
   sign-in, enter the credentials and CAPTCHA yourself there. Confirm a fresh
   official attendance import; a generic “synced” timestamp isn’t enough.
2. Exit without logging out or clearing storage. Reopen normally, then
   force-stop the app and reopen again. Home should show the saved data before
   you request a refresh.
3. Tap **Auto Sync**. Note whether the official flow imports without a prompt,
   requests CAPTCHA only, or asks you to sign in again.
4. Repeat step 3 the next morning without changing the phone clock or clearing
   data. An offline, blank, or timed-out page is an unavailable check, not
   proof of session expiry.

Use the same student account for this test. Multiple-account cache isolation
has not been verified.

Report the outcome, app version, Android version, and optionally a screenshot
with your identity and challenge content hidden. Never send a UID, password,
CAPTCHA answer, cookies, or session files.

This is a debug build. If Android refuses to update an existing installation
because the signatures do not match, do not uninstall the existing app just to
install the test build; that could lose saved data.

## Verify each Results and Home field

Once signed in, tap **Result → Sync from CUIMS**. With a valid session, only
the app's sync progress should appear, never a browser. If CUIMS requires
sign-in, complete its official prompt inside the app. The app should return
to Result and preserve cached records. Compare result rows and the explicitly
reported CGPA separately; one can be available without the other.

Run **Home → Your Subjects → Auto Sync**, then check each section's screen:
name, course, section, mentor, attendance totals and dated history, timetable,
marks, syllabus, result rows, CGPA, date sheet and notices. A partial sync does
not count as success for any missing field. Compare with the data actually
shown by CUIMS for the same student; record 'not checked' or 'not available'
instead of treating a blank as a pass. Reopen the app and confirm imported data
is still displayed. Record only outcomes and redacted examples.
