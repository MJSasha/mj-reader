# MJReader — native reading design

Selected with ui-ux-pro-max from the verified Dark Mode (OLED) and E-Ink / Paper style entries. The generic landing-page recommendation was unsuitable for this native reader.

Use Android Views with branded control drawing and dialogs, preserving native accessibility and native file selection. The library carries the visual identity. Reading prioritizes text and hides controls on demand.

- Launcher icons follow the shared [MJ family rules](../mj-family/ICONS.md): graphite background, a gradient open book and a small MJ mark; adaptive masks and monochrome theming are supplied by Android.
- Semantic colors live in ReaderOptions. Dark, Dusk, paper and sepia have independent contrast-safe text and accent pairs.
- The reading shortcut in the footer and menu switches Dark or Dusk to Sepia, and Light or Sepia to Dark. All four themes remain available in Theme & screen.
- Fit illustrations to the text column and preserve their aspect ratio. Keep a compact 8 dp gap below a standalone picture independent of text line spacing. In Dark and Dusk, use theme ink for dark monochrome marks on transparency and a soft light backing for transparent color drawings with dark details. Keep opaque images unchanged.
- Menu actions, settings sections and playback controls share 24-unit outline icons from ReaderIcon. Icons inherit semantic foreground colors; adjacent text supplies the accessible name.
- Android controls have a minimum 48 dp target. Adjacent buttons have 8 dp spacing. Icon-only controls use native vector drawing and accessible descriptions.
- Body and UI text use sp. Large text reduces the number of library columns according to available width. Small-height reading layouts place mode switching first in the reading menu.
- Library and catalog mastheads stay fixed. The catalog search field also stays fixed as results scroll. The bottom navigation connects Library, Search, Downloads and Settings, with outline icons, a tonal active indicator and 48 dp minimum targets. From 0.9.1 the labels are accessible names, and the dock uses the larger of the system bottom inset and 8 dp from 0.9.3. Hide the dock while the IME is open.
- Catalog book cards use a typographic book tile, genre, title/author, description excerpt and supplied download metadata. Details show the full available description and publication metadata; never invent missing fields. Download ordering applies to loaded book entries with supplied counters, preserves navigation feeds and retains the visible book during paging.
- Library rows are virtualized through ListView. Covers use bounded decoding and a 24-entry bitmap cache.
- Reading offers explicit Scroll (default) and Pages modes. Pages uses one page or an adaptive two-page spread with a quiet central rule. Scroll hides footer arrows. Pages turn through horizontal swipes, arrows, keyboard actions or optional taps in the outer quarter of each edge. Arrows reflect the book boundaries. Center taps toggle panels. Touch turns slide existing layouts horizontally for 180 ms. Process each keyboard, volume and accessibility command in order without sliding. System reduced motion disables the turn animation. Page turns use complete line boundaries and the full-text anchor stays fixed during resize. Scrolling keeps a bounded reading width. Controls respect system bars and screen insets.
- Reading mode uses the open book icon and shows the current mode in the menu. Scroll shows the upward gesture. Pages offers a separate three-page sample with 25% edge targets and a 50% center target. Swipes work with edge taps disabled. Preview interaction preserves the book position.
- Settings groups reader preferences into Font & size, Margins & paragraphs, Reading mode, Theme & screen and One word at a time (RSVP). Library layout and Updates are available from the app settings overview. An overview opened from a book shows the shared or book-specific scope before the reading sections. Detail pages show the active scope, and Back returns to the overview or the same position in the book. Choice rows show the current value, and the RSVP page starts with speed.
- Dialog headers keep a 48 dp close icon fixed at the top, outside the scrolling content and actions. Dismiss-only Cancel/Close/Done actions move to that header except for permanent book deletion, where Cancel stays visible and gets initial focus. Save, download, delete and Later remain explicit actions. Headers cap long titles at two lines. From 400 dp at normal font sizes two actions share a row; narrower windows or font scale 1.6+ stack them. Confirmation comes last with 8 dp between actions. Destructive actions use the active theme's error foreground.
- Library cards open on tap, and long press opens book actions, with no duplicate Read action. Use an adaptive grid: normally two columns on phones, four at an 800 dp window, up to six on tablets. Cover ratio is 2:3, FIT_CENTER preserves the entire image. Generated artwork uses four muted palettes. List thumbnails include the title. Grid posters reserve the title for the caption over the geometric artwork. Keep a 48 dp book menu separate from the main card action. Large system fonts use fewer, wider columns, falling back to list layout on narrow windows.
- Reader controls fade over 200 ms. In Scroll, the panels slide outward as they fade, and the viewport expands into their space while keeping the scroll offset where the content allows. In Pages, slide the panels and text together over 200 ms using ease-out (0.23, 1, 0.32, 1). Reveal lines continuously in both columns and preserve the reading anchor. RSVP keeps its viewport fixed. Reversals continue from the current opacity and position. Stable system-bar insets prevent additional jumps when immersive mode changes. Hidden controls are inaccessible. Reduced motion switches immediately.
- Below 400 dp window height, text-reader header and footer each fit one 48 dp row, without vertical panel padding or header gaps. The header shows the chapter, with the book title retained in its accessible contents label. Progress uses a short percentage/time label and keeps its full chapter-time accessibility description. Controls retain 48 dp targets.
- Press feedback uses immediate tonal states with a visible focus outline. Do not fade entire screens. Loading uses a lightweight animated ring, static when system animations are disabled.
- Reading text supports 10–36 sp; controls retain their 48 dp targets. Local footnote links use accent color and underline, open a themed dialog, and take precedence over page-edge taps. Center and edge navigation do not fire when a footnote is opened.
- Native file selection supports multiple files, visible import feedback, a success count for batches and per-file details on partial failure.
- Moving a book to Trash shows one polite live region above navigation. Undo targets the latest book for six seconds, extended for accessibility and while focused. At large font sizes the action moves below the title. Trash uses one heading and single-column cards with progress, tonal Restore and a secondary Delete permanently action. Confirm permanent deletion before removing the book and its reading data. Invalid form fields retain input and show an inline error.
- Verify light and dark independently, portrait and landscape, large font scale, reduced motion, book position preservation, and live Android behavior before delivery.

## Research for 0.4.1

[Android grids and units](https://developer.android.com/design/ui/mobile/guides/layout-and-content/grids-and-units) supports modular galleries, adaptive columns, consistent image ratios and 4/8 dp spacing. [Android theme guidance](https://developer.android.com/design/ui/mobile/guides/styles/themes) and [dark theme guidance](https://developer.android.com/develop/ui/views/theming/darktheme) inform paired semantic colors. The skill's grid searches returned web-only matches, so native grid decisions follow the Android guidance instead.

## Reading screen, 0.5.0

Compact chapter header; quick appearance behind the type icon. Footer has contextual progress and four evenly spaced, centered icon actions on a separate rounded surface. Press, hover and focus stay inside each button; accessible labels and tooltips name all actions. The overflow menu is limited to five destinations. Native keyboard focus is set for editable dialogs. Dusk replaces the visually redundant AMOLED palette with plum backgrounds. Typography spans preserve every source offset while adding heading hierarchy and deliberate paragraph gaps.

[Moon+ Reader](https://www.moondownload.com/) informed hyphenation, paragraph spacing and optional volume-key paging. [ReadEra](https://readera.org/index.html) informed quick bookmarks and saved quotes. MJReader's quote action currently targets a paragraph through its own dialog. The estimate starts at 250 words/min and uses the measured reading pace once enough foreground text reading has been observed.

- The Updates page follows MJ Bank through MJ Base with the MJReader palette. The version card shows the action for the current stage, followed by automatic checks and the releases link. A download started from Settings shows progress and cancellation in the version card, then an install action for the verified APK. Library and notification offers retain their own dialogs. Android owns permission and installation confirmation.
- List named collections directly inside Shelves. Show shelf and collection icons at the start of rows and selection marks at the end. Let readers choose a collection icon when creating it or from the Shelves actions for the active collection. The book menu opens a checkbox list with immediate saves. Keep infrequent book maintenance under Manage book. The permanent deletion sheet names the book, progress, bookmarks and quotes. Cancel, Close and system Back all preserve the book.

- Keep Home focused on the resume card and a short book preview. My library contains shelf search, status categories and named collections. Downloads is a top-level destination.
- Keep a single title, author or ISBN field with Books and Authors tabs. Result rows open work details. Offer Choose edition even for one file. Pin that action below the scrolling description on windows at least 260 dp tall. On short windows the availability count scrolls with the description. Keep formats in the same edition row, stacking them on narrow screens. Replace the buttons with transfer status and then Read or Restore. Keep the language choice explicit.
- Short landscape windows use the side rail when the width is at least 600 dp and the height is at least 320 dp. Below 480 dp the rail uses compact spacing and omits the wordmark.
- The chapter header opens contents and keeps the chevron next to its text. Distinct chapters appear under the book title. When the book and chapter titles match, large fonts can wrap the single title to two lines. The scroll reader aligns progress to the start. In both reading layouts, bookmark and RSVP use adjacent 48 dp icon targets in the same row as progress. Quick day/night switching lives in the reading menu. The Settings destination and every gear use the same Material Settings vector as MJWatch.

- Masthead settings icons have no contrasting resting frame: use the screen background, retaining tonal press feedback, keyboard focus and a 48 dp target.

- Text size has a bounded excerpt next to its slider. Quick typography uses a bottom-aligned undimmed sheet and shows whether the size applies to all books or just the current book. During a touch drag, its background and other controls fade while the slider stays in place and previews the actual scroll reader, page spread, or RSVP word. Fade details out over 160 ms and restore them over 100 ms. Save the size on release and preserve the reading anchor. Reduced motion hides and restores the sheet details immediately. Short wide windows put the resting preview and slider side by side.
- Show reading progress and the time estimate as status text. Keep contents in the chapter header. Give the bookmarks list a direct Add bookmark action, including when it is empty. Use a focus-frame icon with a localized accessible name and tooltip for the reader's One word mode switch. Keep the reading-menu fallback in short windows. In RSVP, the standard header back arrow and Android Back both return to the current place in the book.
- Library uses one fixed title without a repeated heading or slogan. Continue-reading cards use a 40×60 dp cover, title and combined action/progress caption; at 740 dp and wider with normal font scale they share a row with search. Large fonts keep the vertical layout.
- RSVP shows the mode and book title in the masthead, with Back and RSVP settings. The word card shows the active chapter, centered anchor letter, guides, chapter word count and progress. The pace card uses 48 dp step buttons. Start/Pause sits above a visible chapter-position card with a slider, ten-word jumps and sentence navigation. Short, wide windows put the word and controls side by side. The content scrolls when the window is too short or text grows.
- Quick type preview uses one line in 64 dp at normal phone sizes, 96 dp for large fonts/short windows; full settings use a 96 dp excerpt. Preview uses one line at large text sizes to avoid a clipped second line.
- Matching book/chapter titles appear once in the reader; distinct chapters retain book context. Footnote spotlight uses a light 4 dp blur and 22% tint while keeping the source sentence sharp. Reading panel/page animations retain their existing timing and reduced-motion behavior.

- Shelves contains reading statuses, collections and Trash. The sort action beside search opens the grid switch and all three sort choices together. Preserve 48 dp targets and 8 dp gaps.
- On phones, Continue reading precedes the shelf search when it is available. At 740 dp and wider with standard text scaling, they share a row.

## MJWatch alignment, 0.8.20

- The startup banner uses the MJ monogram and open book, the dark family canvas and paired orbit lines.
- Library filters and selected settings/catalog tabs use a softly tinted surface, with a contrast-safe foreground for each theme. Filled accents identify primary actions. Search uses the higher surface role.
- The continue-reading card shows the saved percentage and a narrow progress line. Settings sections use small accent headings above their rounded groups. The catalog title stays in its fixed masthead on short windows.

## MJWatch alignment, 0.8.22

- Dark and Light filters use the MJWatch lime selection colors. Shared UI actions use 24 dp outline icons with accessible names. The launcher uses the shared MJ monogram, with an open book for Reader and a filmstrip for Watch.
- Settings cards use a title and icon inside the surface, concise guidance and inline selectors. The update screen groups installed version, transfer status and update checks. Continue reading and the installed version card use the family surface gradient.
- Downloads open from navigation and from queued catalog rows. Cards show the title, format, confirmed bytes and percentage when the response supplies a length. A completed download offers Read. Page-loading errors keep existing results and offer Retry.
- The Android 16 download notification uses the native progress style with the book marker, measured speed and estimated remaining time when available. Tap it to open Downloads.
- The fresh-launch wordmark and loading label enter in stages. A 420 ms dissolve reveals the stationary library when rendering and the orbit entrance are ready. Reduced motion exposes the library immediately on readiness. Restoration and direct file opens skip the banner.

## Navigation and reading, 0.9.0

- The OPDS search field uses a rounded outline, a leading search icon, clear and submit actions. Books and Authors switch the result list. Preserve the draft and result position when switching destinations. Show Retry with any existing results when a request fails.
- At regular heights the reader's footer labels Chapters, Bookmark, Theme and RSVP using the same icon-over-label arrangement as the bottom navigation. The short-window footer keeps its compact arrows and progress.
- The bundled Roboto face is shared by scroll layouts, page/spread layouts, quick previews and RSVP when selected. Its OFL notice is included with the app.

## Graphite family, 0.9.1

- The library masthead uses **MJReader** with a lavender MJ and keeps the add action at the trailing edge.
- The default dark theme uses graphite with violet surfaces. Lavender is the initial accent when the user has no saved accent. Preserve the four explicit accents and all reading theme and layout settings. Paper, Dusk and Sepia retain their own reading palettes.
- In the reader and in Theme & screen, reveal the new palette in a 250 ms expanding circle centered on the activated button or choice. Apply the palette immediately when Android animations are disabled.
- Lavender-to-pink gradients mark the add button, selected library shortcut, selected destination and library progress when the graphite lavender palette is active. The reading canvas uses a solid background. Reading and navigation toolbars use centered outline icons, accessible names, tooltips and 48 dp targets.
- Launch starts with graphite, gradient corner shapes, a small MJ mark and the **MJ Reader** wordmark. The gradient book assembles above the static mark. Readiness interrupts the entrance and starts the 160 ms reveal. Reduced motion skips both animations.

## Accent and launch corrections, 0.9.2

- Accent index zero now renders Pink across all themes. The saved index stays in place. Ice, Lavender
  and Amber keep their indices. Lavender remains the default when no option was saved.
- Android download notification progress uses the family lavender color for the system's light or dark appearance.
- On a cold launcher start, assemble the book for 280 ms after the system splash and reveal the ready library
  over 100 ms. Warm launches, Android reduced motion and external opens skip the custom banner.
- The two colored pages slide and turn inward from opposite sides to meet at the spine. The small MJ mark
  and wordmark stay fixed while the gradient corner shapes shift. The startup identity fades out before the
  stationary library and its masthead become visible.

## Light-orbit launch and bottom panels, 0.9.3

- The system splash fades into two thin lavender and pink arcs on matching graphite. The arcs and small
  particles converge once as the two pages meet at the spine. The assembled mark settles by 700 ms.
- A 160 ms light pass and 8% emblem approach reveal the library as soon as it is ready,
  interrupting the orbit if necessary. Use the existing loading indicator if the library is still busy.
- Authoring comparisons use continuous Android recordings of signed 0.9.0 and the light-orbit build.
- The navigation dock and text-reader footer use the larger of the system bottom inset and 8 dp.
  This leaves space when the gesture indicator is hidden and uses the system spacing when it is shown.
- The navigation dock uses the shared rounded panel surface with a 1 dp tonal outline. Scrollable content extends behind the dock, with bottom padding so the last item can scroll clear of it.
- Reading actions use local tonal hover and press fills and a distinct keyboard focus outline.

## Navigation and page motion, 0.9.6

- Follow MJWatch's short content entrance on explicit tab and settings-section changes, with an 8 dp offset and 220 ms settle in the library and settings. Keep the masthead, bottom dock and window stationary. Keyboard navigation, data refresh, resize and reduced motion skip the entrance.
- Use the same content entrance for shelves, book settings, word mode and catalog detail pages. Bottom sheets rise 32 dp over 200 ms using the shared ease-out curve. Their window exit leaves action callbacks immediate.
- Keep the two-paragraph preview above the controls, or beside them in short landscape windows. Preserve the slider position when the sample reflows or a number gains a digit. Text and control changes follow the user's input directly.
- Top-level destinations share the same masthead minimum height and dock width. The dock hides while the keyboard is visible, and the scrolling viewport ends at the keyboard.
- On two-page spreads, the central rule stays fixed as the text slides. When a slide is in progress, retain the latest page-turn request and apply it at the next page boundary. Keep visible reader panels outside the text viewport and keep header and progress height stable across page turns.

## Dialogs, settings and updates, 0.9.7

- Choice dialogs keep labels intact and expose selection to accessibility services. Open the table of contents with the current chapter in view. The close action stays above the scrolling list.
- Put settings section headings above their surfaces. A down chevron opens a choice dialog, and a right chevron opens a settings page.
- Keep the installed version, update status and actions together. Release notes start collapsed. Keep automatic checks and the link to GitHub Releases accessible below.

## Library, catalog and reading refinements

- The dock and reading footer use a solid surface. The selected destination uses a tonal fill. The reading progress action has a trailing chevron and retains its full accessible description in short windows.
- Catalog results lead with the title, with the author and any supplied genre underneath. Show edition availability below the author. Keep weaker matches separate. The result tabs sit immediately below the field and Browse catalog is spaced separately.
- The one-word mode uses its plain-language name and a tonal selection. The playback control carries the stronger accent.
- Show the book title, the “This book only” switch and a sentence describing who receives changes. Keep the switch on until the reader confirms removal of the override.

## MJWatch component alignment

- The Android MJWatch app defines the shared component proportions. MJReader uses its own existing semantic colors in every theme.
- Use a 52 dp dock with 22 dp corners and an 8 dp horizontal inset. The active icon sits in a 60 × 32 dp tonal capsule. At 600 dp width and 320 dp height, use a leading rail with 48 dp actions, a faint divider and Settings near the bottom. Show the MJ mark from 480 dp high. Hide destination navigation while the keyboard is visible.
- Use 20 dp shell gutters for content, 28 dp outlined search fields, 12 dp filter corners and 16 dp book and result cards. Library covers keep their 2:3 frame as the cell width changes. Give the current book its own section with title, author, saved percentage and progress.
- Group settings under Reading and App. Show each section's current values below its name. Keep the back action visible in a long list and restore keyboard focus to the section row on Back.
- Put quick size and theme controls above the compact list. Show the selected section beside the list on wide screens. Use a check and an outline to distinguish the active font, color or reading mode. Keep the text example visible as the controls scroll.
- Keep reading controls visually quiet with the shared icon treatment. The RSVP word sits on its own surface and the primary playback action uses the accent. Short, wide windows put word and controls side by side.

## TV poster cards and motion

- Library grid tiles share an exact 2:3 frame and use full-bleed cover art. On the lower gradient, keep the title, author, reading status and progress. The book menu occupies a 48 dp target in the top corner.
- Leave 8 dp between the step buttons and slider. Keep the book visible behind Appearance. Show the scope, theme swatches and an action that opens all reading settings.
- On compact windows, continue the horizontal movement of a destination swipe without adding a vertical entrance. Retarget the dock indicator from its current position with 160 ms for the leading edge and 200 ms for the trailing edge. Continue that motion across the library and catalog. Keep system back edges, keyboard editing and reader page gestures available.
- The laid-out reader slides in from the trailing edge over 220 ms and slides back to it over 180 ms when leaving. The library stays stationary. No cover zoom, text scaling, or screen fade. Reduced motion switches immediately, and slow loading falls back to the standard indicator.

## Навигация и поиск, 0.11.0

- В нижней навигации четыре иконки: библиотека, поиск, загрузки и настройки. На широком экране боковая панель с тонким разделителем не повторяет логотип.
- Поиск и сортировка закреплены над библиотекой. Продолжение и личные книги предшествуют подборке. Корзина открывается через «Полки».
- В поиске независимо появляются книги из OPDS и Open Library. Только OPDS предоставляет прямые ссылки на файлы. Язык и формат пользователь выбирает перед скачиванием.
- На экране «Найти книги» обложки подборки листаются горизонтально и открывают сведения о книге. Горизонтальный жест внутри карусели прокручивает книги, а кнопка каталога OPDS находится под подборкой и жанрами.
- В загрузках очередь, восстановление, скачивание, импорт, завершение и сбой видны текстом. Прогресс показывает байты, процент и оценку времени при известном размере.


## 0.11.1

- Use a slow tonal sweep over content placeholders in library, discovery, OPDS, Downloads and Updates. Replace the track with actual transfer progress when the size becomes known. Disable the sweep with Android animations and keep placeholders out of the accessibility order.
- Downloads keep the navigation and incoming transition in place when the list refreshes. Active transfers appear first. Each card distinguishes its stage, book details, byte count and available action.
- Contents opens a bottom sheet with the book title, scrollable chapter rows and a check next to the current chapter. Chapter rows use a page icon and number and can grow with the system font.
- A long press selects the touched word in either reading layout. The handles adjust the range, and the contextual bar offers Copy, Save quote and Translate. Translation and quick typography use the shared sliding bottom sheet without dimming the reading viewport. Keep the close control above scrolling content. Place one official monochrome Google Translate badge under the result, using the variant for the active theme. Keep the selection in place while loading or retrying.

## Library spacing and bottom sheets

- Leave 8 dp between the library heading and visible filters, and 16 dp before the first book row. Show a cover-sized skeleton while a remote cover is queued or loading. Show the cover immediately when cached and use the standard artwork when a cover is unavailable.
- Loading skeletons pulse uniformly through the shared MJ Base timing, as in MJ Watch. Disabled Android animations show the resting tone.
- In the library, reader and catalog, place app dialogs in bottom sheets with rounded top corners and a fixed close button. Omit drag handles on static sheets. Give selected choices a tonal fill and a trailing check. The footnote card uses the same surface styling beside the highlighted sentence. Use the same ease-out curve (0.23, 1, 0.32, 1) for footnotes at 160 ms and undimmed sheets at 200 ms. Skip both when animations are disabled. The quick typography sheet leaves the reader undimmed. Update dialogs retain the update screen styling.
- In Shelves, show the four reading filters first, then the Collections heading with its creation action and saved collections. Finish with a divided Trash row with a subtitle and chevron. Size the sheet to its contents and scroll the list when it exceeds the available height.
- Open Shelves from the trailing action beside My library. Use an accent label and a down chevron with a transparent resting background, tonal press and hover feedback, and a visible focus outline. The touch target is at least 98 × 48 dp and grows with the label.

## Загрузки книг

- Закрепите заголовок и нижнюю навигацию. В списке сначала идут активное скачивание или импорт и очередь, затем загрузки для повтора и готовые книги. Активная карточка показывает крупный процент, объём и оценку времени при известном размере; при неизвестном размере показывайте этап и скачанные байты. Быстрые действия находятся у своей книги. Долгое нажатие на строку истории или её кнопку открывает подтверждение удаления записи. Пустой экран ведёт к поиску книг.
