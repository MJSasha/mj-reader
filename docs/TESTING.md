# Testing

## Prerequisites

JDK 17, Python 3.10+, Android SDK Platform 36, Build Tools 35.0.0, platform-tools.
Use the committed Gradle Wrapper. Set `ANDROID_HOME` (or an untracked `local.properties`).

```sh
git submodule update --init
bash scripts/checks.sh
```

This checks the shared version, the CI result parser, pure-Java RU/EN reading logic,
compiles app/test APKs and runs Android lint. Lint errors fail the build. The current
baseline has warnings (localization formatting, tool versions and storage APIs);
they are not represented as a clean zero-warning result.

Default CI runs five required suites across two independent hosted emulators:
`smoke,catalog,search` and `motion,updates`. They boot alongside the build and download
the same app and test APKs from the current CI run when ready. Artifacts are
`android-reports-reading-catalog` and `android-reports-reader-motion-updates`.
Publishing requires all of those jobs and the verified release APK from the same run.

The exhaustive `visual` and `adaptive` suites remain available explicitly through
`--suites visual,adaptive` or Checks → Run workflow → `full_ui=true`. They are no
longer a gate for every release. During 0.8.17 development those broad suites
exposed timing-sensitive setup/empty-list/scroll checks; do not claim they passed
unless that optional run actually succeeded.

## Android suites

The project uses a custom `Instrumentation`, not JUnit's Android runner.
Install both APKs on a **dedicated Android 16 emulator**:

```sh
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
python3 scripts/android-checks.py --device emulator-5554
```

The script rejects physical devices, selects English for label-based checks and sets
430×932 dp / density 160 / font scale 1, with the software keyboard enabled even when
the emulator exposes a hardware keyboard. It also preconfirms Android's first-use
fullscreen tutorial so that the system overlay does not cover test controls.
Tests modify demo-book settings and create
fixtures. `--reset-app` additionally erases MJReader app data before each suite; CI
uses it only on the new hosted emulator. Do not use it on an emulator containing books
you want to keep. There is no implicit device selection.

| Suite | Coverage | External requirements |
| --- | --- | --- |
| `settings` | Quick size and theme, live typography, touch target dimensions, manual brightness, scroll cue, sample pages with edge taps on and off, horizontal swipes, large text and short windows, word preview and nested pauses, library layout and sort, wide section selection and navigation from Updates | Emulator resize permission |
| `motion` | Interruptible cold startup orbit, emblem approach and reveal over the ready, stationary library, warm startup skip, slow loading feedback, legacy accent indices, overlay removal and restored accessibility. Book entrance and exit over the stationary library, reduced motion, the RSVP footer icon and the standard return arrow. Focused generated-EPUB reader regression: bounded illustrations, phone/spread reflow, panel translation and opacity, intermediate phone and spread frames, fullscreen page expansion with stable anchor, page seams, rotation lock persistence, smooth scroll viewport expansion with stable offset, continuous reversals, scroll/page anchors, page slides, swipes, edge taps and their off setting, light/dark, large fonts, short windows and reduced motion | None |
| `updates` | Release/prerelease ordering, manifest validation and HTTPS redirect allowlist, invalid URL/hash/size/draft rejection, APK identity/signature/version guards, daily checks, light/dark update UI, persisted DownloadManager completion/cancellation | Local fixtures only |
| `smoke` | External VIEW/SEND open/duplicate handling, 10 sp pages and off-marker note taps, nearest-note hit targets, EPUB/FB2 footnotes, standalone/nested/named/XML anchors, adjacent-note boundaries, paragraph preservation and repair, Batch/invalid imports, targeted reimport menu/cancel/wrong-file rejection, TXT/FB2 encodings, FB2.ZIP/embedded assets/chapter offsets/repair/invalid XML, EPUB cover/navigation, duplicates/repair, metadata, content-sized and scrollable Shelves, collections, non-modal Undo, retained query, Trash restore, safe Cancel/Close/Back and confirmed permanent deletion, search, bookmark feedback, RU/EN RSVP playback, pace steps, chapter seek and settings return, persistence, tab navigation with catalog draft/results retention, recommendation swipes on the heading and covers, Open Library metadata fixtures, scoped settings, Roboto selection and one Updates entry | None |
| `search` | Debounce, Enter, late and partial responses, stale metadata refresh and retry, mirror change, author/title/ISBN, Russian localization beyond the first edition, repeated pages, ambiguous names, 102 files, language filters, recreation, exact EPUB and zipped FB2 imports, double tap, retry of a broken EPUB without fallback, an older automatic job, Trash restoration, invalid/oversized files | Local HTTPS OPDS, generated books and controlled metadata |
| `catalog` | Local HTTPS OPDS, inline query and queue errors, verified mirror feedback, slow-mirror hedge/cancellation, redirected feed links, truncated download retry, ETag-validated resume, full restart or range rejection, interrupted job recovery, next-page Retry, native Android 16 progress notification, cover/chapter import, cancellation/retry, in-place queueing with a Downloads shortcut, background download and reopening a downloaded book, legacy automatic invalid EPUB fallback to zipped FB2, keyboard, themes, retained pages | Local test server only |
| `visual` | Footnote spotlight on narrow/spread/short windows and font scale 2, long-note scrolling, dismissal and anchor preservation; pinned dialog close at both scroll extremes, dismiss callbacks without save/delete, keyboard, narrow/short windows and large fonts; live text-size preview during dragging, reader anchor preservation, simultaneous preview/slider visibility in short windows, resume/search/shelf/Trash behavior, quick sorting, consecutive moves by ID, long-title Undo, keyboard timeout and recreation, library/settings/dialogs, custom selectors, visible Choose edition before scrolling, a single accessible EPUB action and Back through both screens, light/dark, font scale 2, short landscape, settings restoration | None |
| `adaptive` | Searchable overflowing Trash and empty results, Undo after a filtered grid resize, 320/360 dp narrow windows, 1080×2520 px at 420 dpi (Flip 7 inner-display proportions), RU/EN button labels, font scale 2, Browse surface, settings tabs, 360/540/740/800/900/1040 dp windows, minor and major resizes, reader position/fullscreen, exact page seams, arrow-driven forward/back slides in both themes, left/right edge taps and animated center controls on phones/spreads including fullscreen, rapid control reversals and scroll anchors, no scroll arrows, interrupted turns/reduced motion, one/two-page reflow, illustrated EPUB repair, large-text pages, catalog draft/pages/scroll, zero/gesture/button bottom insets, keyboard dock visibility, control states/targets | Emulator resize permission |

Run a targeted subset with `--suites search,catalog,navigation,adaptive,motion`. Reports are written under
`dist/reports/android`: plain logs, JUnit XML and screenshots by suite. A missing `PASS:`
marker is a failure even if `adb` exits zero. A failed suite also saves the last 4000
Android log lines as `<suite>-logcat.txt` for assertion/crash diagnostics on the dedicated emulator. CI uploads those reports on failures too.

The search regression uses a Russian title in the second nested edition and the
second language field. It checks that “Щегол”, “Щёгол”, “Тартт Щегол” and “Щегол Тартт”
rank the same work first, retain four files in two editions and leave an anonymous
record separate. “Остров” tests two authors and a longer title. “Война и мир” tests
volumes, retellings and abridgements. The repeated-page case checks that the 51st
edition still offers both formats.

The local HTTPS fixture also serves a successful empty Atom response that advertises
`q` for book searches. “пять языков любви” must expose two editions with both formats
and keep the unattributed entry separate. “вокруг одни идиоты” must find the matching
title through “одни идиоты”, omit unrelated hits and retain the full input on Back.
Checks cover unlabelled languages and equivalent built-in acquisition paths with
and without the `/opds` suffix. Live provider responses are optional.

For “Сумерки”, the first two pages contain partial matches. A delayed response,
a repeated continuation and a distributor suffix exercise the selection while
pagination is still in flight. The three Meyer editions must remain distinct
from a retelling and another author's work. “Yesteryear 2026” checks year ranking
and two catalogs. One returns only a namesake and must show publication details
without downloads. The other returns two unlabelled files per format through
`q` after a nonempty `searchTerm` response. A separate ISBN-only match rejects
a conflicting identifier. None of these checks need access to a live catalog.

For interactive inspection of the search fixture on a disposable emulator, use
`adb -s emulator-5554 shell am instrument -w -e search manual com.mjreader.test/com.mjreader.ReaderSmokeTest`.
It opens a search for “Щегол” and waits up to five minutes. End it with
`adb -s emulator-5554 shell run-as com.mjreader touch files/qa-finish`.
The controlled responses describe synthetic editions. This mode is separate from the automated assertions.

Run `--suites navigation` for the compact catalog's drag, cancellation, handoff,
system Back, carousel gestures, IME and reduced-motion checks.

Run `--suites sheets` for the focused reader sheet checks. They cover translation selection,
retry and attribution in light and dark themes, and the undimmed text-size sheet during live preview.
Translation uses a local fixture and also runs in smoke. Live size preview also runs in visual.

The `motion` suite interrupts the Settings entrance with a cancelled gesture and checks
keyboard navigation. It compares bursts of page and volume keys with individual page turns
sent through Android after entering touch mode. Intermediate frames must keep the Scroll
viewport’s measured height. The suite also checks theme changes from the reader footer,
reader menu and Theme & screen, including immediate changes with Android animations
disabled and preservation of the page offset.
The illustrated EPUB uses transparent black line art. Check its spacing in Pages and
compare the Dusk (Scroll) and Dark (Pages) captures with Sepia. The motion suite switches to
Sepia from the menu and footer, to Dusk from the footer, and to Light and Dark in settings.
`IllustrationCheck` checks the drawn pixels of monochrome strokes, anti-aliased edges,
mixed-color diagrams, opaque images and light artwork across all four themes.

In the motion suite, the reading menu opens Settings in Sepia. The paragraph example
must react before the finger leaves the slider. Stepping the indent and spacing and
choosing centered alignment must preserve the control view, its position and scroll.
At font scale 2, the example and margin slider stay visible in portrait and short
landscape. The suite also checks the entrance and settled state of an ordinary dimmed
sheet and the immediate state with animations disabled.

## Manual and optional checks

- Light and dark independently; also Dusk and Sepia when changing color tokens.
- Narrow phone portrait (320×747 and 360×840 dp), Flip 7 inner-display proportions (1080×2520 px at a test density of 420 dpi, about 411 dp wide), wide Fold/tablet, short landscape, font scale 2 and animations disabled. The test density is not a claim about Samsung’s default display scaling.
- The `adaptive` suite captures library, catalog, downloads, settings, scrolling and paged reading at narrow widths; checks prevent split button words, clipped settings actions, missing button surfaces and targets smaller than 48 dp.
- Actual tap/long press, menu actions, hover/focus, keyboard opening and dismissal.
- Resize while reading, searching and downloading; preserve user context.
- A physical Fold is still required to assess the actual hinge/Flex posture and device-specific behavior.

Raw runner examples (for diagnostics; inspect the printed result):

```sh
adb -s emulator-5554 shell am instrument -w -e catalog true -e live true com.mjreader.test/com.mjreader.ReaderSmokeTest
adb -s emulator-5554 shell am instrument -w -e visual true com.mjreader.test/com.mjreader.ReaderSmokeTest
```

`live` checks catalog/navigation availability without downloading an external book.
It is deliberately not a CI gate. `sample`, `reader` and `benchmark` are local regression
modes tied to the maintainer's private sample EPUB; that file is not included in this
repository and those modes are not portable CI suites.

## Documentation screenshots

`-e showcase true` renders copies of the two original stories included in the app,
with synthetic book metadata. It does not use the maintainer's EPUB. Use a dedicated
emulator at 430×932 / 160 dpi / font scale 1, with app locale `ru`.

```sh
adb -s emulator-5554 shell am instrument -w -e showcase true com.mjreader.test/com.mjreader.ReaderSmokeTest
adb -s emulator-5554 exec-out run-as com.mjreader cat files/qa-showcase-library-dark.png > docs/images/library-dark.png
```

The other phone screenshots include `library-light`, `reading` (Sepia), `reading-dark`,
`rsvp`, [book settings](images/settings.png), [app settings](images/settings-home.png)
and the individual sections (`settings-text`, `settings-layout`, `settings-display`,
[page controls](images/settings-paging.png), [after a page turn](images/settings-page-turn.png), `settings-rsvp`, `settings-library`). Use 800×900 for `fold` and
880×764 for [two-pane settings](images/settings-wide.png). Set the size with
`adb -s emulator-5554 shell wm size 880x764` before the same showcase run and
restore the emulator size afterwards.
Review images before committing. The full `dist/` history and personal-book captures
are intentionally excluded from Git.

Add `-e readerPanel true` to the showcase command on the phone emulator to capture idle, mouse hover, keyboard focus and touch press for the reader actions. The run cancels pointer presses after capture.

## Test certificate

`app/src/androidTest/assets/catalog-test.p12` is a public, localhost-only fixture with
the test password `test-only`. It is not a signing credential. The test temporarily
trusts that server in its own process, restores the previous factory and cleans up.
Release packaging explicitly rejects `.p12`, signing files and EPUB files in the APK.

## Optional installer check

The `updates` instrumentation accepts `-e updateApk /data/local/tmp/mjreader-update-test.apk` for a locally generated APK with versionName `99.0.0`, a higher versionCode, package `com.mjreader`, `debuggable=false` and the same debug certificate as the installed debug app. Run this optional check with the dedicated emulator offline. It confirms that accepting an offer shows progress for one DownloadManager transfer and that a matching, completed APK opens Android installation settings or the installer. The test stops before confirming installation. Require the runner's `PASS:` marker. The portable `updates` suite does not need this file or GitHub access.
