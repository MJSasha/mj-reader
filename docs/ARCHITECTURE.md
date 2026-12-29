# Architecture

The library, reader and settings use Android Views. On compact windows, the catalog's
root destinations use a Material 3 Compose scaffold with MJ Base gestures around native
search and download views. The catalog Activity owns the selected destination, query, scroll and Back.
Wide and nested catalog routes use native navigation. Updates uses the MJ Base
scaffold with navigation hidden, and the first OPDS results load embeds a Compose
skeleton. Application code lives in the `:app` Gradle module.

## Ownership

| Component | Responsibility | Important boundary |
| --- | --- | --- |
| `MainActivity` | Library, book actions, text reader, RSVP, per-book/global settings | UI thread owns route state; worker handles import/open |
| `Books` | EPUB/FB2/TXT decoding, deduplication, metadata repair and private JSON files | Serialized import; stable ID/full-text offsets |
| `Fb2` | FictionBook metadata, body/notes, chapters and embedded raster assets | Shared protected XML parser; original full-text offsets |
| `BookNotes` | Local EPUB anchor targets and bounded footnote text | No network access; retained original text offsets |
| `EpubCover` | EPUB cover candidates, wrappers and raster decoding | Bounded input; no remote image fetch |
| `ReadingText` | RU/EN word boundaries, offsets, RSVP delay | Pure Java; checked on the host JVM |
| `ReadingPace` | Chapter-time estimate from foreground reading, with a 250 WPM default | Pure Java; bounded word and time totals stay on device |
| `ReaderText` | Chapter/paragraph/image spans and an approximately 18k-character window | Window-relative UI offsets map back to full text |
| `ReaderPages` | One/two native page layouts, arrow/edge-tap controls and accessible page turns | Layout/image decoding on the worker; exact full-text page boundaries |
| `ReadingSelection` / `ReaderTranslation` | In-reader range selection and Russian/English translation sheet | Full-text quote offsets; ML Kit translates on device after model download |
| `ReaderOptions` | JSON settings, semantic colors, interaction states, resize observation | Shared by main reader and catalog |
| `SettingsMenu` | Settings destinations, labels, summaries and the wide window breakpoint | MainActivity and the Updates page share the section list |
| `ReaderNavigation` | Top-level destination dock and tablet rail, reader action styling | IME hides destination navigation; scroll clearance belongs to the dock |
| `ReaderSpotlight` | Blurred viewport and sharp source sentence behind footnotes | In-memory snapshot capped at 4M pixels; API 31 blur, filtered fallback on older Android |
| `ReaderDialogs` / `ReaderIcon` | Branded native menus and vector-drawn symbols | Scrolling actions, keyboard and accessibility |
| `CatalogActivity` | Query, tabs, work, editions and transfer status | Restores route, list key, offset and keyboard focus |
| `CatalogSearch` / `EditionSearch` | Concurrent provider requests, ranking, work, edition and file identity | Main thread owns cursors and publishes snapshots. Grouping runs on a worker |
| `Flibusta` | HTTPS, OPDS, known/custom mirrors, bounded retries | Atom/XML validation; no HTML scraping or browser execution |
| `OpenLibrary` | Recommendations, search and work metadata | Fixed HTTPS endpoints, bounded JSON, cached feeds, no acquisition URLs |
| `BookDownloads` | Atomic transfer records | One lock for record updates, SHA-256 of URL with edition and format on conflict |
| `AppUpdates` / `UpdateActivity` / `ReaderUpdatePage` | GitHub releases, APK validation and the shared MJ Base updates page | Android DownloadManager persists transfers; Package Installer requires user confirmation |
| `BookDownloadService` | Serial background downloads and import | Foreground data-sync service; cancel closes the connection |

## Data flows

```mermaid
flowchart LR
    Discovery[Open Library metadata] --> Search[CatalogSearch]
    OPDS[HTTPS OPDS] --> Search
    Search --> Catalog[CatalogActivity]
    Catalog --> Work[Work details]
    Work --> Editions[Editions]
    File[Android file picker] --> Books[Books: import and validate]
    Editions -->|Chosen format| Service[BookDownloadService]
    Service --> Books
    Books --> Store[(Private book JSON)]
    Store --> Main[MainActivity]
    Main --> Text[ReaderText: bounded layout]
    Main --> RSVP[ReadingText: words and offsets]
    Service --> Jobs[(Atomic download records)]
    Service --> Broadcast[BOOKS_IMPORTED]
    Broadcast --> Main
```

## Storage

- `files/books/<id>.json`: title, author, full normalized text, chapter anchors,
  optional base64 raster cover, deduplicated inline image assets, footnote ranges/text and full-text image positions, fingerprint. No external storage permission is required.
- SharedPreferences `reader`: global JSON `options`, optional `options.<bookId>`,
  book metadata/status, full-text anchors, bookmarks, collections, catalog configuration,
  and sampled word and time totals across books. The chapter estimate counts remaining words
  using the chapter offset. It excludes RSVP, position jumps, backward movements and long pauses.
- `files/downloads/<url-sha256>/job.json`: transfer state/progress, source URL, book ID.
  Temporary payloads stay inside that directory and are removed after successful import.
- Moving a book to Trash keeps its stored content and reading state for restoration.
  Permanent deletion removes its private book file, its per-book preferences and any completed
  download record that points to it. Built-in examples are hidden persistently.
  Uninstalling the app removes its private data. There is no cloud sync or export backup yet.

EPUB/FB2 cover/navigation/illustration/footnote repair may enrich an existing entry. Older imports
did not retain inline images, so restoring them requires reimporting the original book. It must not replace the
original text or reset identity just because better metadata became available.

## UI and window changes

The UI is composed programmatically. Library rows are virtualized with `ListView`.
Local thumbnails decode on the book worker. Concurrent requests by book ID share the result
through weak references and a 24-entry cache. Generated posters draw their title only in
the caption. A saved chapter word count allows the resume card to show a personalized
estimate without tokenizing the book on the UI thread.

`LibraryNotice` overlays the list using its navigation inset. Moving a book only sets
`deleted.<id>`. The latest pending ID and elapsed-realtime deadline survive library
rebuilds and Activity recreation. Undo and Restore clear that flag. Only the separate
permanent deletion confirmation invokes `Books.deletePermanently`.
On a cold launcher start with motion enabled, the system splash hands off to the matching graphite
backdrop. `StartupBanner` runs the orbit for up to 700 ms. As soon as the library is ready,
a 160 ms reveal starts from the current frame. The loading indicator takes over if loading
outlasts the orbit. Warm launches, restoration, external opens and reduced motion skip the banner.
`ThemeTransition` keeps the old root beneath the incoming one during a hardware circular reveal.
It removes the old hierarchy on completion, interruption or timeout. Software rendering and
reduced motion apply the palette directly.
The compact catalog hosts the same `ReaderNavigation.Dock` as the library in an AndroidView.
Horizontal swipes use the MJ Base gesture in the catalog and projected travel in the library.
The indicator carries both edges of its current position between activities.
The navigation dock and text reader footer use the larger of the system bottom inset and 8 dp.
At 600 dp width and 320 dp height, the top-level shell places a rail beside the masthead
and content. Library and OPDS column counts use the space available beside the rail.
The keyboard hides either navigation variant. Library search and sorting stay above the scrolling
continue-reading card, shelf, and Open Library recommendations. Shelves owns the reading states,
collections, and Trash. The search toolbar opens the same grid preference and three
sort choices as Library settings in a single sheet. Downloads is a top-level destination.
Choosing a format shows transfer status beside the edition and a shortcut to Downloads. Returning preserves the
active discovery or OPDS session. On short, wide windows, RSVP places the word and playback controls side by side.
Columns depend on window width and font scale. Paged reading uses one page on phones
and two pages from 640 dp of available reader width (more for large system fonts).
Each page lays out at most 18k characters, and only visible illustrations decode pixels.
Scroll sizes pictures from the measured text column. Both modes use the same picture span.
On dark pages the worker checks the decoded bitmap for transparent areas and dark marks.
The span uses a color filter for dark monochrome strokes or a light backing for mixed artwork.
Neither operation changes the stored image, text offsets or page metrics.
Continuous scrolling is the default and keeps a 700 dp maximum measure. The reading-mode selector enables pages. Scroll has no footer arrows. In Pages, a horizontal swipe turns on release regardless of speed. Swiping left advances and swiping right goes back. Arrows and taps in the outer 25% on either side also turn pages. Center taps fade the header and footer over 200 ms. In Scroll, translations and a clip rectangle reveal extra lines without measuring the viewport every frame. The final layout clamps the offset to the new range. In Pages, the same animator translates both panels and the visible lines over 200 ms with an ease-out curve (0.23, 1, 0.32, 1). Canvas clipping reveals the extra lines from the existing bounded layout for one or two columns. Only the final viewport size requires pagination on the worker, with the same full-text anchor. RSVP keeps its viewport fixed. A single animator reverses from the current opacity and position, and route rebuilds cancel it. Stable system-bar insets prevent additional immersive-mode relayout. Touch turns slide bounded layouts over 180 ms with a stationary spread divider and retain the latest gesture. Page keys, volume keys, accessibility actions and repeated arrow clicks queue discrete commands that use each completed layout’s boundaries without waiting for a slide. System reduced motion makes turns and control changes immediate. Catalog uses two columns from 720 dp unless large fonts require a list.

The rotation lock in Theme & screen uses the active shared or per-book settings. The reader asks Android to hold the current orientation while the book is open and restores the default orientation policy when leaving the book.

Large changes use saved instance state / Activity recreation. Catalog results and
loaded-page identities also survive configuration changes through non-configuration state.
The bottom menu keeps one in-memory catalog session while switching among top-level destinations. It retains the draft, results and current list position without keeping a hidden Activity alive. After process death the feed is requested again; this is not a persistent network cache.

Small size changes may not recreate the Activity. `ReaderOptions.observeWindow`
rebuilds the relevant route from its retained state and ignores IME-only size changes.
Do not derive adapter column counts dynamically while an existing ListView is measuring.

The overview and section keep independent scroll offsets across resize and recreation.
At 760 × 500 dp and above, with at least 700 dp of width after accounting for font
scale, the list stays beside the current section. Updates keeps its own activity
and returns the chosen section or destination to MainActivity. On compact screens,
Back returns from pause settings to the same place in the word mode settings.

The overview opened from a book keeps that book active. Enabling the book switch
copies the shared JSON into the book override. Disabling it removes the override
only after confirmation. The library and updates links belong to global settings.
Quick size and theme changes use the active scope. A brightness value of zero
follows the system and `lastBrightness` remembers the previous manual setting.
The pace trial uses an independent word index and the reader's delay calculation.
It stops on pause or when the user leaves the section.
The paragraph preview uses a short localized example and the same paragraph spans as
the reader. Dragging updates a draft, and release saves to the active scope. The example
and controls have separate scroll areas. Typography, layout, reading mode and RSVP
changes update the affected views in place. A palette change rebuilds the themed views
and restores scroll during layout, before drawing the first frame.

## Network and cancellation

Catalog reads use HTTPS with certificate verification. OPDS input is bounded and parsed
using the shared XML protections. Only explicit EPUB/FB2/TXT acquisition links can be downloaded.
The parser never executes a catalog page or book script.
A submitted title, author or ISBN starts the configured OPDS and Open Library lookups
independently. A Cyrillic query prioritizes Russian. Enter submits immediately. Typing
waits 400 ms from the second character and respects IME composition. The shared
Open Library request gate spaces network starts by at least 1.1 s.
Each result page and selected work has a 20 s scheduling budget. The retained session
owns request handles, separate continuations, failed operations and a generation for
background grouping. First pages refresh on return after five minutes. Failed refreshes
keep the previous page and report its age. Changing the catalog invalidates OPDS links.

An empty OPDS book search can advertise a different query parameter. When an Atom
search link declares `q={searchTerms}`, the mirror retries once with the same encoded
term on its configured search endpoint. The template never supplies a destination.
Only after a successful empty title search without a continuation may discovery
try up to two shorter Russian phrases, dropping one outer word at a time. Each
must retain two words of at least three letters. Only contiguous title matches
qualify. These searches share the original budget and leave the input unchanged.
An optional trailing publication year also starts a title-only lookup. The
literal title still ranks first. A crowded first page without a title match
can trigger up to three automatic continuations within the same deadline.
Selection follows the in-flight chain, stopping on a repeated page.

A work can come from either provider. A known author feed or a confirmed author plus
the remaining title can refine the query. Up to five distinct terms from the selected
work and its linked translations supply further OPDS matches. If a nonempty feed
has no files for that work, check the alternate `q` index on built-in mirrors
or catalogs advertising that parameter. The remaining term budget can be used
for edition ISBNs. Open Library publication details are shown separately when
no file is found. They never supply a file URL, language or release year for an
unlabelled acquisition. Unattributed copies stay
separate. Compatible source records, ISBNs and shared acquisition links group formats
under an edition. Conflicting language, translator, publisher or year keep editions apart.
On built-in mirrors, matching book IDs and formats with and without the trailing
`/opds` share a file identity. Downloads keep the actual selected URL. If every
edition lacks a language, the list defaults to All languages with explicit unknown
labels until the user chooses a filter.
OPDS thumbnail and cover links are fetched on a separate background worker. Image bytes,
decoded dimensions and the thumbnail memory cache are bounded.

Known/user-validated mirrors participate in automatic fallback. Catalog requests give the preferred
mirror a 600 ms head start, then race at most two requests; the first valid feed wins.
A 20-second scheduling budget bounds three retry rounds. Cancellation disconnects active
connections, freeing the catalog worker for a new search. Eight feeds are cached for 20 seconds
by exact URL. Permanent HTTP/XML errors do not retry the same mirror.
The separate Browse route keeps the feed's original ordering and paging.

Downloads are serialized, capped at 32 MB and persisted. Even a single file requires
a format choice. Search starts a foreground service for that exact URL, edition and format.
The same job supplies inline status and Downloads. Notification permission is optional.
Only older automatic jobs can fall back to another advertised format.
Up to three attempts per format recover transient network errors and truncated streams. In automatic
mode only the built-in Flibusta hosts share Flibusta book paths. A partial file can resume from the
same final URL with a strong ETag and an exact Content-Range. An ordinary full response replaces it,
and an invalid range restarts the transfer. The downloads screen can recover persisted interrupted jobs
while visible. The virtualized list groups transfers in progress, jobs available to retry, and imported
books. Window reflow restores the visible row by download ID when possible. A completed import notifies
the library by local broadcast and supplies its book ID to the Read action.

## Dependencies and changes

Prefer the platform/standard library or existing helpers. Add a dependency only for a
concrete requirement. Keep parser, presentation and transfer responsibilities in their
current owners; a UI cleanup should not rewrite storage or change the signing identity.

Android VIEW/SEND content URIs use the existing background import queue; duplicates open the stored book ID. Pending URIs survive Activity recreation. Footnote targets expand to at least 48 dp and choose the nearest marker when targets overlap. They take precedence over edge navigation and never change the reader anchor. `ReadingText.sentence` searches at most 2000 characters on either side of a reference. `ReaderSpotlight` blurs the viewport while keeping the visible sentence sharp; `ReaderDialogs` positions the scrollable note beside it, with a pinned close button. The popup is dismissed on backgrounding or rebuilding the reader to discard stale geometry. Screen readers expose footnotes as custom actions.

## App updates

`AppUpdates` reads the 64 KiB-bounded `update.json` asset from the latest GitHub release on its worker. It follows HTTPS redirects only to GitHub release asset hosts. If an older release lacks the asset, a 2 MB-bounded releases API response provides compatibility, including published 0.x prereleases. Only exact repository APK URLs with a SHA-256 digest and a declared size of at most 32 MB qualify. The library waits for three idle seconds before offering an update and offers it at most once every 24 hours. `UpdateBackground` schedules periodic checks and prepares an APK on an unmetered network. It posts the ready notification only after verification. The automatic switch controls background scheduling and library offers.

`UpdateActivity` shows check settings, manual download progress and a ready-to-install prompt. Accepting an offer from the library or the notification opens a matching verified download or starts its transfer. Android DownloadManager owns retries and transfer persistence. SharedPreferences `updates` stores cached release metadata and the active transfer ID. The APK stays in app-specific external downloads. On completion and again before installation, the worker checks length, SHA-256, package `com.mjreader`, version name, increasing version code, manifest build number when present, non-debuggable status and the exact installed signing certificate set. The installer receives a content URI with a temporary read grant. The settings screen gives the user a separate Install button after granting unknown-source permission. An accepted ready offer can continue to the Android installer when the user returns after granting permission. Android still presents the final install confirmation.
