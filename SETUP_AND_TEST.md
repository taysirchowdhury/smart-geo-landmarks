# Smart Landmarks — setup and acceptance tests

## 1. Build and install (existing Windows project)

The existing project uses Gradle 8.9, Android Gradle Plugin 8.7.3, Kotlin 1.9.24, JDK 17,
compile SDK 35, min SDK 26 and target SDK 34. Keep the verified wrapper, local SDK settings
and earlier API-specific themes. Do not upgrade the toolchain just to remove warnings.
RecyclerView 1.3.2 and lifecycle-viewmodel-ktx 2.8.7 are explicitly declared for the refinement.

```powershell
Set-Location "D:\CSE489\SmartLandmarks\SmartLandmarks"
$env:JAVA_HOME = "D:\AndroidDev\JDK\jdk-17.0.21.1+2"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat clean :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain 2>&1 |
    Tee-Object -FilePath ".\refinement-build.log"
$buildExitCode = $LASTEXITCODE
Write-Host "Gradle exit code: $buildExitCode"
if ($buildExitCode -ne 0) { throw "Build failed. Inspect the log; do not install a stale APK." }
$adb = "D:\AndroidDev\Sdk\platform-tools\adb.exe"
& $adb devices
& $adb install -r ".\app\build\outputs\apk\debug\app-debug.apk"
if ($LASTEXITCODE -ne 0) { throw "Installation failed." }
& $adb shell am force-stop com.cse489.smartlandmarks
& $adb shell am start -n "com.cse489.smartlandmarks/.MainActivity"
```

Do not uninstall or clear app data. Existing credentials and Room records should be retained.
For a fresh debug install only, provision the assigned key from the project root:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\Provision-Access.ps1 -Adb "D:\AndroidDev\Sdk\platform-tools\adb.exe"
```

Never paste credentials or key-bearing request URLs into logs, screenshots or GitHub.
For another development environment use its actual JDK/SDK/ADB paths. See README.txt for
limitations of debug provisioning. No login or credential configuration UI is provided.

## 2. Feature acceptance (actual outcomes, not assumed passes)

| Requirement | Test procedure | Pass evidence |
|---|---|---|
| 1. Landmark display | Open with provisioned key; Refresh; compare records to real GET response without disclosing key | Titles, images and scores match, no fabricated records |
| 2. Map | Pan/zoom; verify only one +/− pair; use recenter controls; select markers; press location icon with precise permission; simulate two distinct emulator coordinates | Dynamic markers and colors from actual score range; details show correct record; recenter and user marker follow device |
| 3. Visit | Visit a landmark you are permitted to use; allow precise GPS; tap once; attempt repeated tap | One local active visit; actual job ID; eventual server distance, score update; no fabricated distance |
| 4. List | Sort both directions; enter min score at a boundary; invalid input; reset; rotate | Correct ordered/filtered real records and counts; state retained |
| 5. Activity | Observe visit queued, pending and done; close/reopen | Local timestamp, title, actual distance and genuine state retained |
| 6. Add | Use GPS or manually enter correct coordinates; take a real photo or use Choose photo for a gallery image, Android screenshot or indexed transferred image; preview/change/remove; save | Actual multipart creation, new record appears on list/map after refresh; successful response before success message |
| 6. Negative cases | Empty title, out-of-range coordinates, invalid/corrupt/unsupported input, denied location, cancel camera/picker | Clear error, no fake record or accidental submission; valid draft retained where applicable |
| 7. Soft delete | Create a permitted test landmark, record ID, open Add/View > Manage > Active and confirm Delete | It disappears from map/list after server operation; other students' data untouched |
| 7. Restore | Restore the same test record from Add/View > Manage > Recently deleted | Active record appears after refresh |
| 8. Offline | Fetch records/images online first; disconnect Wi-Fi/mobile data; reopen app | Previously fetched metadata and cached images remain; basemap may be partial |
| 8. Queue | With a real GPS fix, visit offline; restart app; reconnect | Durable queued record; WorkManager submits and completes real job after connectivity returns |
| 9. Error handling | Disconnect during refresh/save; test location denied/disabled; dismiss picker | Understandable messages; existing cache/form retained; no raw key or fake success |
| 10. Background queue | Disconnect during polling; reconnect; verify saved job ID reused, no second initial POST | Same persisted job completes; retries are bounded per worker run with backoff |
| 10. Ambiguous submission | In a controlled test, interrupt initial POST after possible transmission; do not deliberately create duplicates | If outcome cannot be confirmed, Unconfirmed shown; no automatic replay; never count an invented success |
| UI | Switch all four bottom tabs; scroll Add/View and open landmark details; rotate while draft and while a save is running; verify navigation and control states | No crash; selected tab/filter/draft/map state retained when applicable; one foreground mutation |

For device GPS simulation, the emulator console accepts longitude then latitude. Example
commands (test inputs only, not application data):

```powershell
& $adb -s emulator-5554 emu geo fix 91.7832 22.3569
& $adb -s emulator-5554 emu geo fix 90.4125 23.8103
```

Use one location at a time, then request current GPS and check returned values. On a physical
phone Android retrieves the device's location. An emulator camera can display a simulated
scene; do not upload an unrelated image as a real landmark. For a meaningful live test, choose
an authorized real photo that corresponds to the title/coordinates. Drag the image onto the
emulator (the file is placed in Downloads) or use a physical phone. In Add/View,
use Choose photo for indexed media. If an imported image is not visible, transfer it
to Pictures and allow Android to index it. An emulator
toolbar screenshot saved on the laptop must be transferred before choosing it. Use a real
landmark photograph where possible; a map screenshot is not proof of being at the place.
No preloaded dummy images. No API endpoint edits an existing landmark photograph.

## 3. Unit tests and diagnostics

Existing RulesTest and ImageUrlSecurityTest plus FeatureRulesTest (three new methods: score
bands, byte bounds, initial-POST failure decisions). Expect eleven JUnit methods if all compile (including four snapshot selection tests);
verify actual XML counts rather than assuming passes. The isolated pure Kotlin authoring
checks do not replace Android/Room/WorkManager integration tests.

```powershell
Get-ChildItem ".\app\build\test-results\testDebugUnitTest" -Filter "TEST-*.xml" |
ForEach-Object {
  [xml]$report = Get-Content $_.FullName -Raw
  [PSCustomObject]@{TestClass=$report.testsuite.name;Tests=$report.testsuite.tests;Failures=$report.testsuite.failures;Errors=$report.testsuite.errors;Skipped=$report.testsuite.skipped}
} | Format-Table -AutoSize
Get-Content ".\app\build\intermediates\lint_intermediate_text_report\debug\lintReportDebug\lint-results-debug.txt"
```

Review runtime dependencies with `gradlew.bat :app:dependencies --configuration debugRuntimeClasspath`.
Check against current security advisories before any dependency upgrades; the current package has
not been subjected to a full dependency vulnerability scan or Android penetration test.

## 4. Submission

Private GitHub repository; invite instructor `rahman9909`; submit link once via faculty form.
Include app/ source, Gradle scripts and wrapper, README.txt, Ai_usage.txt, this setup guide,
Provision-Access.ps1 and .gitignore. Exclude build/, .gradle/, .idea/, local.properties,
logs, backups, staged credentials and personal data. Do not submit a key or include it in an APK.
Confirm the stated deadline (4 December 2026 midnight) with the faculty announcement.
Update README and AI declaration with the tests you actually perform. Do not claim results
not observed. Source code was independently refined, not copied from the reference project.

## 5. Map and input controls

The location icon requests a new precise Android fix; the framing icon returns to
the Bangladesh-centered view. Plus/minus zoom without multitouch. The blue marker
represents the last acquired fix, not continuous tracking; it is cleared on a new
map-location request or when leaving the app. Earlier emulator test locations are
retained by the virtual device until changed via Extended Controls > Location.
Select the intended test position and request location again; do not assume the
emulator knows the laptop location. Pointer-scroll events zoom the map and scroll
list/form/history when Android delivers them. If Windows gestures are not forwarded,
use click-and-drag swipes and zoom buttons, and compare with Android Settings.

## 6. Partial refresh
Refresh with the reported faculty dataset. Valid active records should display; incomplete
active records are skipped and counted in the list summary. Confirm the same records
in Map and Landmarks. A completely unusable response must leave the previous snapshot
unchanged. Do not modify the backend or create invalid server records to test this.
Restore via the per-item button only. Verify the native Photo Picker and filter labels.

## Optional photo and score verification
Create an authorized test landmark with a valid title and coordinates and no image.
Expect actual server-confirmed creation and a neutral local icon, not a dummy upload.
Repeat with a real photo to confirm the multipart image path is preserved.
Before a visit, note the selected landmark's actual score and visit count from GET
get_landmarks. Visit once using current GPS, observe the completed job in Activity,
then compare the new server-returned score, visit count and average distance against
the app. A pending score refresh is shown in Activity; an absent landmark is reported.
Do not assume the score always rises, and do not recalculate it in the client.
The two additional FeatureRulesTest methods check optional image parameters and
score display precision. Expected overall JUnit count: 13 (verify actual results).

## Refresh status verification
Press Refresh while online. A successful response updates the list timestamp and count,
with an informational snackbar for a partial response. Inspect `adb logcat -d -s LandmarkSync:I`
for a metadata-commit count; verify actual scores/counts against a separate GET request.
Image caching may continue independently. Check that a completed visit updates the list
and an open details sheet, and that a failed refresh retains cached landmarks with a
saved-data message. Reconnect and refresh; the stale status should disappear.

## Manage and offline acceptance (latest update)

1. While online, refresh, select Add/View > Manage > Active. Check that the count equals
   the unfiltered Landmarks list. Create a permitted test landmark if necessary. Delete
   only that record; confirm disappearance from Map/Landmarks and appearance under
   Recently deleted. Restore using its own button and check the active list after refresh.
2. Switch Add/Manage with an unfinished form and rotate. The draft and selected section
   should remain. No manual landmark ID is required. Deletion on another installation
   cannot automatically be discovered without a server endpoint.
3. While online, wait for actual photos to appear, note the landmark count and score,
   and select a test landmark without an unfinished visit. Keep location enabled and
   precise permission granted. Use the emulator Extended Controls to set a test GPS fix.
4. Turn off Wi-Fi and mobile data (airplane mode plus Wi-Fi off if necessary); verify
   Chrome cannot load a fresh website. Do not disable location. Press Refresh: the
   previous records should remain and the saved-data warning should appear.
5. Exit via Recents and relaunch while offline. Map markers and Landmarks should still
   show saved metadata, and previously cached photos should appear. Uncached basemap
   tiles/images can be missing. Manage shows saved active/deleted records; attempting a
   create/delete/restore offline must not show success or modify the records.
6. Visit the permitted test landmark once with GPS available. Activity should show
   Queued / waiting to sync, with no invented distance. Close/reopen while offline to
   confirm persistence. Do not clear data or leave the app force-stopped.
7. Re-enable Wi-Fi/mobile data and turn off airplane mode. Verify internet connectivity.
   Keep the app open; do not press Visit again. WorkManager should submit the queued
   request, poll the returned job and eventually show Completed and real distance.
   A short scheduling/backoff delay is normal. Inspect the visit row and job ID with
   Database Inspector, and verify visit count/score against the actual server response.
8. Check `adb logcat -d -s LandmarkSync:I` for a new metadata commit and ensure the
   saved-data status clears after successful sync. If no visit was queued, refresh
   manually to verify connectivity recovery. Never claim pass from compilation alone.
