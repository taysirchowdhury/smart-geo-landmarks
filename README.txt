SMART GEO-TAGGED LANDMARKS — CSE489 LAB ASSIGNMENT v5

PROJECT OVERVIEW
Native Android client for the faculty-provided Smart Geo-Tagged Landmarks REST API.
No backend was created or modified. Kotlin, Android Views/XML, Material Components,
Room, WorkManager, OkHttp, Glide, osmdroid/OpenStreetMap. Four bottom navigation tabs:
Map, Landmarks, Activity, Add/View. All data and operation results come from the API
or the application's genuine local history/cache; no fixed student ID, landmark records,
visit distances or scoring formula is embedded in the app.

FEATURES IMPLEMENTED IN SOURCE
1. Fetch active landmarks and display titles, images, and server-computed scores.
2. Bangladesh-centered map, relative score colors, map details bottom sheet, optional
   GPS-derived last-fix marker and one set of compact location/recenter/zoom controls (no background location tracking).
3. Visit uses current precise GPS, queues locally, sends visit JSON, saves server job ID,
   then polls via WorkManager and records only the returned distance.
4. RecyclerView landmark list, direct Visit and Details actions, score sorting/filtering,
   result counts and empty/loading messages. Preserve filter and map camera on rotation.
5. Local visit history with time, distance and queued/submitting/pending/completed/failed/
   unconfirmed state; summary counts. A local visit timestamp is the request time.
6. Add/View has Add landmark and Manage sections; Manage separates active and recently deleted records. GPS autofill plus editable coordinates;
   camera capture or Android Photo Picker; private draft, validated image preview,
   change/remove, outlined fields, bounded preparation, and multipart upload. Photo input is
   optional under the API specification; omit the image part if no photo was selected.
7. Server soft deletion from Manage or landmark details, hide inactive items, restore locally known deleted items;
   restoration uses automatically saved IDs, without manual entry. Server-side permissions
   are controlled by faculty.
8. Persistent Room landmark cache and bounded local image cache; durable offline visits.
9. Professional success/failure messages, permission and timeout handling, validation,
   loading indicators and foreground mutation state retained over activity rotation.
10. WorkManager network constraints, unique per-visit work, durable job IDs, recovery
    and retry/backoff. Do not automatically repeat a potentially accepted initial POST.

API USAGE
Base: https://labs.anontech.info/cse489/exm3/
Only api.php with the documented action and assigned key query parameter:
GET get_landmarks; POST visit_landmark (JSON); GET get_job_status (job_id);
POST create_landmark (multipart/form-data); POST delete_landmark/restore_landmark (form id).
No separate backend, cloud database, login endpoint or invented API operation.
App opens directly to Map. On a fresh DEBUG assignment installation, use the supplied
Provision-Access.ps1 once on an authorized ADB device. The script prompts in the developer
terminal and transfers the assigned credential via app-private staging; it is consumed,
validated against the actual faculty API and stored using Android Keystore AES-GCM.
No credential-entry interface, APK-embedded credential or repository-stored key. A saved
identity is not silently replaced; clearing app data removes history, cache and pending
visits. Do not clear data merely to recover a temporary connection failure. A rejected saved
key pauses authenticated submissions; WorkManager can revalidate the same identity.
The server requires a key in the URL; server logging and authorization are outside the app's
control. Debug ADB provisioning is not a release/production authentication system.

PHOTOS AND PRIVACY
Use Take photo or Choose photo (Android Photo Picker). No broad photo/storage permission and no background location.
The camera receives temporary URI access only to the dedicated capture directory using a
non-exported FileProvider. Camera and picker inputs must decode as JPEG/PNG/WebP; source
reads are capped at 32 MB, source dimensions capped at 64 million pixels, and decoded photo
is downsampled and encoded as JPEG (maximum submitted payload 2,000,000 bytes). Re-encoding
removes embedded photo metadata such as EXIF GPS; coordinates are submitted explicitly.
The draft lives in private no-backup files; replacing/removing/successfully saving deletes
it. Abandoned drafts and captures older than 48 hours are cleaned on app process startup.
The external camera app may retain its own photo depending on device behavior. Use real
photos you are authorized to upload. The emulator may have no existing gallery images.
Transfer authorized images into Android shared media storage (e.g. Pictures), and ensure
they are indexed in the media library. Choose photo shows indexed images and screenshots.
Screenshots saved on the laptop must be transferred first. Existing landmark images cannot
be edited through the documented API.

OFFLINE STRATEGY
Room uses SQLite automatically in landmarks.db, with landmarks, visits and deleted_landmarks
entities. No external database setup. A usable partial snapshot replaces the active landmark cache with validated active records;
malformed records are omitted and counted in the list summary, without inventing values.
A failed, duplicate-identity or wholly unusable snapshot preserves the previous cache. Server images are restricted to the documented HTTPS
upload origin/path, validated by content/dimensions, downloaded with bounded concurrency,
and stored in private files; the cache budget is 128 MB. Missing/uncached images display
placeholders; fetch again with Refresh if necessary. The OSM basemap may show only previously
cached tiles offline; no bulk prefetch. A new offline installation has no real records yet.
Each visit captures actual coordinates at request time. Room prevents a second queued,
submitting or pending visit for the same landmark. WorkManager resumes saved job IDs and
retries polling with backoff. A known pre-send network failure or documented 403 rejection
returns the initial request to the queue. HTTP 400/404 failures are explicit. If a POST may
have reached the server but no job ID can be confirmed, mark the visit unconfirmed; do not
silently resend. A process kill during submission can produce this state. The API has no
idempotency token or client-request lookup, so exactly-once processing cannot be guaranteed.
An explicit subsequent visit after an unconfirmed record warns about duplicate counting.
Pending jobs retain their IDs and retry; completed visits trigger a real score refresh.
History is local because the API has no documented history endpoint. Deleted records are
locally known only; restoration is by the saved record, not a user-entered ID. Room is app-private, not separately
encrypted. Backups are excluded; rooted/compromised/debuggable environments have residual risks.

ARCHITECTURE USED
Activity renders Material Android Views. ScreenOperations ViewModel preserves foreground
mutation state through configuration changes. Repository mediates serialized server
snapshots/mutations, Room DAOs are the source of truth, observable flows update UI, and
VisitWorker persists/polls asynchronous jobs. PhotoFiles handles private image preparation;
FeatureRules contains isolated byte-bound, score-band and initial-POST failure rules.

CHALLENGES FACED / VERIFICATION
SDK/JDK compatibility, API credential rejection before faculty fixed it, dynamic GPS,
photo permissions, lost initial responses, offline recovery and professional error handling.
Prior automatic-connection version built successfully on the student's Windows laptop and
ran on the emulator; direct faculty API access was reported working. The professional refinement subsequently built successfully on the development laptop,
and all seven JUnit methods passed. The follow-up navigation/map/input update requires
a new Gradle build and runtime tests. Execute SETUP_AND_TEST.md and record observed
outcomes before claiming end-to-end completion.

The final refresh correction addresses null required fields reported in a live API response.
It retains the native photo picker and removes manual restoration ID entry. Build and
runtime testing of the final correction must be recorded by the student.

OPTIONAL PHOTO AND SCORE SYNCHRONIZATION
The assignment retains image input and image display; the API marks image optional.
A missing photograph uses a neutral local icon, not an invented photo or uploaded dummy file.
Scores are displayed without forced two-decimal rounding. WorkManager refreshes the
server snapshot after a completed visit; Activity shows when that refresh is pending or
when the visited landmark is missing from the usable response. A successful refresh
does not imply a higher score. The faculty controls the scoring algorithm.
The new Android build, JUnit results and live behavior must be verified on the development device.

REFRESH STATUS AND DIAGNOSTICS
Metadata is fetched from the faculty API with a no-cache/no-store request and committed
to Room before independent background image caching. Manual and visit-triggered
refreshes publish shared status; successful partial responses no longer leave a warning
on the map. The list shows the time of the latest committed snapshot and unavailable
record count. A failed refresh retains the saved data and shows a failure status.
The LandmarkSync log tag reports only counts or sanitized failure categories, never
credentials, URLs, coordinates or raw response bodies. Open details observe updated
score and visit count. No server scoring formula is invented.

MANAGEMENT AND OFFLINE VERIFICATION
Manage shows the unfiltered Room active list and locally known deleted records, with
per-item delete/restore actions and dynamic counts. The Add form draft is preserved when
switching sections. Create/delete/restore need connectivity; only visits queue offline.
No new API or database schema change. Previously reported refresh reliability build
and installation succeeded; the device log confirmed 62 active records committed and
2 unavailable at that time. Verify the new management UI and offline workflow on-device.

DEMONSTRATION VIDEO

The following video demonstrates the application features, including landmark management, GPS-based visits, asynchronous background processing, offline caching and automatic synchronization.

Video URL: https://youtu.be/JqdLFpzVXP8
