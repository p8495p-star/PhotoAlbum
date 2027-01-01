# MailCloud in-app updates

MailCloud checks GitHub Releases for tags named `mailcloud-vX.Y.Z` and downloads the asset `MailCloud-TV.apk`.
The APK is checked against the GitHub release asset size and SHA-256 digest before the Android installer is opened.

## One-time release signing setup

Android only accepts an in-place update when the new APK is signed with the same certificate as the installed APK. Keep the release keystore private and back it up securely. Do not commit it to Git.

Generate the long-lived keystore on a trusted Windows PC (keep the passwords safe):

```powershell
keytool -genkeypair -v -keystore mailcloud-release.jks -alias mailcloud -keyalg RSA -keysize 2048 -validity 10000
```

Encode it for the GitHub Actions secret:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\mailcloud-release.jks")) | Set-Clipboard
```

In GitHub repository Settings → Secrets and variables → Actions, create these repository secrets:
- `MAILCLOUD_KEYSTORE_BASE64`: the Base64 value copied to the clipboard.
- `MAILCLOUD_KEYSTORE_PASSWORD`: the keystore password.
- `MAILCLOUD_KEY_ALIAS`: `mailcloud`.
- `MAILCLOUD_KEY_PASSWORD`: the key password.

## Publish an update

The MailCloud TV player uses AndroidX Media3 ExoPlayer with the OkHttp data source and the same WebDAV authorization header for range requests. Video thumbnails are extracted from a real video frame with `MediaMetadataRetriever`; the video file is not downloaded just to create its thumbnail.


Increase ``versionCode` and `versionName` in `MailCloud/app/build.gradle`, commit the change, then push a tag pointing to that commit, for example:

```bash
git tag mailcloud-v1.5.1
git push origin mailcloud-v1.5.1
```

The `Publish MailCloud release` workflow builds a signed APK and attaches it to the matching GitHub Release as `MailCloud-TV.apk`. The app's update button then detects it.

## Important migration note

The previously distributed GitHub Actions debug APKs were signed with temporary runner-generated debug keys. A stable release-signed APK cannot update those installations in place. The first move from a debug APK to the release channel requires uninstalling the old app and installing the first signed release APK once. This removes the app's local data and saved login; subsequent releases signed with the same keystore install as normal updates.


## Separate phone build

The touchscreen edition is built as the `mobile` product flavor with application ID
`ru.mailcloud.mobile`, so it installs alongside the TV edition without replacing it.
Publish it with a tag such as `mailcloud-mobile-v1.0.0`; the workflow creates the
`MailCloud-Mobile.apk` release asset. Phone builds use their own release channel in
the in-app updater and do not install TV APK updates.

In the media viewer, swipe right-to-left for the next photo/video and left-to-right
for the previous item. Swipe top-to-bottom to reveal the toolbar; swipe bottom-to-top
to open the cloud-delete confirmation.


## No-black-frame media transitions (TV 1.5.14 / Mobile 1.0.1)

When changing media, the app retains the currently displayed frame over the new
viewer while the next image is downloaded or the video decoder produces its first
frame. The retained frame then fades away. Video frames are captured through
Android PixelCopy; photos are captured from the active view. The old randomized
transitions that could start from a fully transparent frame have been removed.


## Faster first media after selecting a day (TV 1.5.15 / Mobile 1.0.2)

The gallery now loads photo thumbnails only for cards around the visible area.
Video preview extraction is delayed until the gallery is idle and processes one
visible video at a time. Full-size photo loading has its own priority executor,
so it no longer waits behind thumbnail downloads. A small in-memory thumbnail
cache keeps recently viewed days responsive. The local media index adds
composite ordering indexes for date-range queries and the initial day page is
smaller to reduce UI work.


## Mobile viewer safe-area and gestures (Mobile 1.0.3)

The viewer applies Android status-bar, navigation-bar and display-cutout insets so
the toolbar no longer sits beneath the status icons or camera cutout. The mobile
toolbar is arranged in two rows: filename/navigation and rotation on the first row,
all media actions on the second row. Actions are sized to fit the phone width
instead of requiring a clipped horizontal toolbar. Swipe directions follow the
on-screen navigation: right-to-left = next, left-to-right = previous,
top-to-bottom = menu, bottom-to-top = delete confirmation.


## Automatic incremental and historical library sync (TV 1.5.16 / Mobile 1.0.4)

On launch, after the existing library is shown, MailCloud checks the cloud from the
saved last-successful-sync date (local day start) through the current time. New and
changed media from this range are merged into the local index without clearing older
entries. The app then performs a low-priority historical scan in a separate worker,
with a short pause between folders, on first upgrade and then at most once every
seven days. The historical pass adds older items without blocking browsing or
playback and never deletes existing index entries if interrupted. A successful
full initial/manual scan also updates both sync markers.

The adaptive launcher cloud is scaled down to fit Android's safe icon mask. The
cloud-delete dialog now gives the default OK action a persistent highlighted border
and requests focus after the dialog is shown.


## Video slideshow restart and automatic version check (TV 1.5.17 / Mobile 1.0.5)

Starting the slideshow while the currently viewed video is already in ExoPlayer's
STATE_ENDED state now advances immediately to the next media item. This covers the
case where the player's one-time completion callback fired before slideshow mode
was enabled.

On each app launch, a background GitHub Releases check runs once for the matching
TV or Mobile channel. It stays silent when the app is up to date or the network is
unavailable and shows an install prompt only when a newer signed APK is published.
The existing manual update check remains available.


## Chronological media order (TV 1.5.18 / Mobile 1.0.6)

Files inside a selected calendar day are now ordered by modified timestamp
ascending (oldest first), with filename and URL as deterministic tie-breakers.
Moving forward past the last file of a day opens the nearest newer day and starts
at its first file. Moving backward from the first file opens the previous older
day at its last file. The slideshow follows the same chronological order and
wraps from the newest indexed day back to the earliest indexed day. SQLite
version 6 adds ascending composite indexes so date pages retain indexed ordering.


## Chronological media order (TV 1.5.19 / Mobile 1.0.7)

Files inside a selected calendar day are now ordered by modified timestamp
ascending (oldest first), with filename and URL as deterministic tie-breakers.
Moving forward past the last file of a day opens the nearest newer day and starts
at its first file. Moving backward from the first file opens the previous older
day at its last file. The slideshow follows the same chronological order and
wraps from the newest indexed day back to the earliest indexed day. SQLite
version 6 adds ascending composite indexes so date pages retain indexed ordering.


## Mobile interface layout refinement (Mobile 1.0.8)

The phone toolbar now uses a compact two-row layout with an ellipsized title and
equal-width action controls, so the app title and buttons remain within the screen.
Calendar month/day grids use two columns to prevent Russian labels from breaking
inside words; year cards keep three columns. The media gallery uses three wider
columns, taller thumbnails, and single-line ellipsized filenames. Filter controls,
grid spacing, and card padding are reduced for a calmer touch-first layout.
The TV release remains unchanged.


## Duplicate search and EXIF capture-date tools (TV 1.5.20 / Mobile 1.0.9)

The toolbar adds a duplicate-search action, a settings action, and a compact circular
app-update check icon. Duplicate detection first narrows candidates by equal file
size, then downloads and compares the full content using SHA-256. Matching groups
are displayed for review; the app marks all but the oldest cloud copy as duplicates
only after the user chooses the copies and confirms deletion. No file is deleted
automatically.

Settings can copy the WebDAV file creation date into EXIF DateTimeOriginal,
DateTimeDigitized, DateTime, and corresponding offset tags, or manually set the year,
month and day while preserving each photo's time-of-day. The modified file is checked
locally before upload, and WebDAV ETag/If-Unmodified-Since guards prevent replacing
a file that changed concurrently. Only JPEG, PNG and WebP photos are edited; videos
and other formats are reported as skipped. Calendar ordering uses the stored
capture-date override and otherwise keeps the existing last-modified date.


## Duplicate-search cancellation fix (TV 1.5.21 / Mobile 1.0.10)

Closing the duplicate-search estimate dialog with Back or outside-tap now releases
the maintenance lock, so the next search or date operation is not blocked.


## WebDAV index recovery (TV 1.5.22 / Mobile 1.0.11)

Media indexing now falls back to DAV:creationdate when DAV:getlastmodified is missing
or cannot be parsed. Incremental scans do not discard files when the server omits a
Last-Modified value. A scan that encounters media without any usable date is reported
as incomplete, and an empty scan no longer deletes an already populated local index.
If the local index is empty, the app performs a full scan again at startup.


## Undated media is still browsable (TV 1.5.23 / Mobile 1.0.12)

WebDAV media without a parseable creation or modification date is now retained in
the index rather than aborting the entire scan. These files are available from the
"Без даты" entry in the calendar and are never assigned a fabricated capture date.
Existing known timestamps are preserved when a later WebDAV response omits dates.


## Open available undated media instead of an empty latest day (TV 1.5.24 / Mobile 1.0.13)

When the latest dated day contains no entries but undated media exist, startup and
refresh now open the undated gallery directly. An explicitly selected empty day
explains how many files are available in the undated gallery.


## Unified local-date selection (TV 1.5.25 / Mobile 1.0.14)

Calendar grouping and day media queries now share the same SQLite local-date key.
This removes dependence on a separately calculated Java midnight range when opening
a day, restoring the last viewed day, and choosing the latest day.


## One-time historical index rebuild and date-query consistency (TV 1.5.26 / Mobile 1.0.15)

Database version 8 forces one additive historical WebDAV rescan after upgrade. The
existing index is preserved while missing historical media is added. If a background
scan returns zero media while the local index already contains items, its completion
marker is not advanced and the scan is retried on a later launch.

Calendar day counts, restore-position checks, latest-day selection, and day gallery
queries now use the same SQLite local-date key, avoiding mismatches between calendar
buckets and the contents of a selected day.


## Automatic media-date recovery (TV 1.5.27 / Mobile 1.0.16)

The index resolves dates from EXIF DateTimeOriginal, XMP creation dates,
IPTC DateCreated/TimeCreated, video-container metadata, recognized camera and
messaging filename patterns, WebDAV creation date, and finally WebDAV last-modified.
Google Pixel PXL filenames are interpreted as UTC. Date-only names use local noon
only for calendar placement; implausible dates are rejected.

Image metadata is read from a bounded one-megabyte range. Video metadata is
requested through Android MediaMetadataRetriever with the WebDAV authorization
header. The original cloud media is never rewritten by indexing.

A date_source field is stored beside date_taken. Cached metadata is reused while
the WebDAV modification timestamp and size remain unchanged. Failed metadata
requests are marked for retry; manually assigned dates and legacy user dates are
preserved.


## Date parser tests and range validation (TV 1.5.28 / Mobile 1.0.17)

Filename date parsing is covered by unit tests for IMG/VID camera names, Pixel UTC
names, Android screenshots, WhatsApp media, and implausible future years. The
earliest accepted date is 1900-01-01; future dates beyond one year are rejected.


## Filename parser group-count fix (TV 1.5.29 / Mobile 1.0.18)

The date parser now handles patterns with six groups as well as camera patterns
with an optional seventh millisecond group. Unit coverage verifies screenshot and
generic DSC names without milliseconds.


## Java Matcher API correction (TV 1.5.30 / Mobile 1.0.19)

Filename parsing now checks the optional millisecond capture group using Java
Matcher.groupCount(). The screenshot and generic camera filename unit tests run
before the signed release builds.


## Calendar navigation and stale WebDAV index recovery (TV 1.5.31 / Mobile 1.0.20)

Moving forward from the last media item of a day now selects the nearest newer
local calendar day using the same SQLite YYYY-MM-DD key as the calendar and
day gallery. Moving backward selects the nearest older day. Boundary messages
now describe the actual direction.

When a photo request returns 404, MailCloud verifies the resource with HEAD or
PROPFIND. Only a confirmed missing resource is removed from the local media
index; the cloud is not changed. The current day is reloaded and playback
continues from the next available item or adjacent day.


## Non-blocking cloud indexing and metadata enrichment (TV 1.5.32 / Mobile 1.0.21)

The WebDAV directory scan now stores each batch immediately using the best
available provisional date from the filename and DAV creation/modification data.
EXIF, XMP, IPTC and video-container metadata are enriched afterwards by a
separate low-priority worker pool. A slow metadata request can no longer hold
the visible scan counter or prevent the media index from completing.

Image metadata range requests have a 20-second total deadline. Failed metadata
reads remain marked for retry; successful reads replace only the matching
unchanged index row and never overwrite a manual capture-date edit. The visible
scan counter is updated before batch persistence begins.


## Fast first-pass indexing (TV 1.5.33 / Mobile 1.0.22)

Cloud refresh no longer waits for EXIF, XMP, IPTC or video-container metadata
requests. The media list is indexed from cached dates, filenames and DAV dates;
embedded metadata is enriched separately in a low-priority worker pool after
each batch is saved. The visible counter advances before the batch write.

Image metadata prefix requests have a 20-second total timeout. Failed reads
remain retryable. Enrichment updates only unchanged pending rows and cannot
overwrite manually assigned capture dates. The scan worker and metadata workers
are independent, so a slow remote metadata response cannot freeze the refresh UI.


## Capture-date calendar grouping and iPhone metadata (TV 1.5.74 / Mobile 1.0.76)

Calendar dates now prefer embedded capture metadata over server timestamps. Photo indexing checks EXIF DateTimeOriginal (including OffsetTimeOriginal), XMP and IPTC. iPhone MOV/MP4 indexing additionally checks Apple's QuickTime creation-date metadata before the generic Android video date field.

When a reliable capture date is unavailable, MailCloud uses WebDAV creation date, then WebDAV Last-Modified. The SQLite calendar and its sort index use the same fallback order. Uploads are passed through the metadata retry queue so freshly uploaded originals are not left permanently grouped by upload time.

The database migrates to version 15, rebuilds the date-sort index, and schedules unresolved legacy/DAV-only dates for another metadata pass. User-assigned dates and already resolved EXIF/XMP dates are preserved. Timezone offsets from capture metadata are interpreted as offsets when creating the absolute timestamp, matching Android's date-taken convention.


## Диагностика Android 16, отменённых запросов и QuickTime (TV 1.5.75 / Mobile 1.0.77)

- Отмена загрузки миниатюр при прокрутке/смене экрана больше не записывается как ошибка. Настоящие тайм-ауты и сетевые обрывы по-прежнему попадают в журнал.
- Screenshot Auto Cleanup отличает остановку фоновой задачи от сетевой ошибки; курсор сохраняется, работа может быть повторена.
- Поиск дублей больше не пытается запускать foreground service из фона. При запрете Android 12+ задача помечается как отложенная и автоматически ставится повторно, когда приложение возвращается на передний план.
- Диагностика чтения хвоста QuickTime теперь сохраняет конкретную причину IOException (например HTTP-код или неверный Content-Range), а не только класс исключения.
