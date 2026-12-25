# InkSheets test-build changes

Newest first. These notes describe changes made, not confirmation that every reported device issue is resolved. Performance and remaining toolbar reports are still open. Historical entries are changelogs; only the latest installers are retained on the test release.

## Next test build

- **The side dock is in named sections.** This music, Mark up, Listen, Time and tuning, Read notes and Connections are boxed under their names and stay in the same places. Settings, Arrange and Hide are along the foot.
- **Pen, Highlight, Erase, Undo and Redo are on the side dock itself.** Turning pages is beside the page count. The click starts from the dock too.
- **Pause has its own place.** Whatever is playing has its Pause at the foot of the side dock, always in sight. Starting something moves none of the other tools.
- **Tools inside each page are grouped the same way.** Reading is split into Read, Check and fix, Clean copy, Practise, Band, and Save and print. Pages, Annotate and Playback are grouped too, on the side dock and in the row along the bottom.
- **Fixed:** in the side dock's Playback, the Read page button was squeezed into a column of single letters.

## 1.2.2-test.386

**December 25 workstation pass.** Checked with synthetic documents on a desktop test harness and in Android unit tests. Not checked on a phone, tablet, watch, pedal or with a real microphone.

- **The music stays put.** Opening any tool replaces the dock in place. The dock keeps its height, so the page and your marks do not move. Page, Part, Annotate and More are always there, and More is one list. Detailed controls are still available, with a button back to the compact ones.
- **Pause is always one tap.** A recording, score playback, metronome, count-in or listening keeps its stop or pause button in the dock, whichever tool is open.
- **Missing files are named.** A song whose file is gone says which file, and offers Find file, another part, or Skip in a set. The set never quietly opens something else. Check set can repair entries.
- **Imports ask.** A file that matches only by title no longer joins a song by itself, so two arrangements stay apart. Importing the original of a marked page asks whether to keep yours, keep both, or replace it.
- **A set is shared whole or not at all.** If a song, part or file is missing, the list says so and nothing is written.
- **Home.** Search, continue reading, ensembles, then setlists. An empty library shows Add music. Song menus run open, edit, share, then delete.
- **Editing beside the library.** Details, Parts, Setlists and Share are tabs in one panel. Unsaved changes are asked about. On a phone the panel covers the list and Back returns to the same place. Settings on a phone are a list of categories.
- **Connections say how they are.** Searching ends with "No leaders found" and Retry. Bluetooth that is not allowed offers Open permissions. A device is called connected only once it answers, and one that is lost says so, with Retry and Disconnect.
- **Connections are grouped.** The dock shows Lead and Follow, then Use as remote and Receive controls, then Pedals and Watch. Each opens one page, and the ••• button lists them all with their state. Nothing is searched for until you press Find. Closing a page keeps the connection.
- **Recording.** The source, time, waveform, loop times and speed are together. The source menu keeps recordings apart from Score playback, which is the notes read, played by the app.
- **Clearer names.** Read notes, Review recognition, Fix notes, Follow my playing (was Listen) and Test Listen. A page that could not be read says so.

Local verification on December 17 covered the Android debug assembly and 42 targeted desktop tests, including simulated touch and phone-sized rehearsal entry. The desktop UI audit reported zero findings in 168 scene and size combinations. Gradle could not read the original binary results at report time. The 42 functional tests passed with a separate results directory. The audit checks layout, not the accuracy of recognition or live following. Physical Android, microphone, pedal and watch behavior remain unverified.

- **InkSheets reader.** Compact controls fit the available space, with More for additional actions. Arrange workspace can restore detailed controls. Page, annotation, tempo and device shortcuts replace the current controls in place.
- **Rehearsal.** Tap the page count to mark a page, jump, or start a custom page order. A named mark can carry a bar number for relative jumps such as G − 4 when the target has been recognized. Names and page orders are local to this device and part. Start each order explicitly. At the boundary use Stop order to return to normal page turns.
- **Setlists.** Choose Part and start page on an entry. Check set verifies local files, page ranges and upcoming instrument changes. Play once follows the selected sort without saving it. Save this order changes the list permanently.
- **Experimental Listen.** With Listen enabled, open Pages and choose Test Listen. It records up to 200 predicted turns for the current trial without moving the score. Reopen Test Listen to review reference times. A real microphone and live rehearsal are still needed to evaluate accuracy.

- **Tabs on top.** The Brush, Colors, Layers, Input and View tabs stand on the top edge of their panel, over the page, as rounded tabs with their names in full. The open tab and the outline round the panel are one shape. The page island sits level with them where there is room; where there is not, it goes above and the tabs move to the right under it.
- **Clipboard is a tab.** It holds the last twelve things copied or cut, shown as they look. Tap one to paste it, or drag it out to where it should go, on either half of a split view. Drag a selection onto the open Clipboard tab to cut it. More are an arrow away, and one Undo reverses each. It is shared between documents and lasts until the app closes. The Clipboard button beside Paste is gone.
- **Fullscreen stays on between tabs.** Switching tabs, or opening another document, no longer leaves fullscreen. Going Home still shows the bars, and returning to a document goes fullscreen again. In InkSheets a clean page stays clean from song to song.
- **Selection bar is shorter when it can be.** A selection with nothing to adjust no longer leaves an empty row.
- **Toolbar names are never cut short.** Every label measures itself in the device's own font and shrinks to fit, checked in a font wider than any device uses.
- **Pages keep up while scrolling (Windows and Fedora).** Previews load during a continuous scroll instead of after it stops, jumping between pages of one size always draws the new page, turning a page no longer measures the whole book, and keeping pages on disk no longer delays showing them.
- **Pages appear sooner on Android.** Every page in view gets a quick preview before any is sharpened, a page already being drawn is kept instead of started again, and reading or writing the page cache no longer holds up the next page. Annotations stay put while a sharper page replaces its preview.
- **Annotations cost less to scroll past.** Only marks in the window are worked on, and an unedited page is not sorted and filtered again.
- **Staves played together.** InkSheets plays the lines of a system at once: a solo over piano treble and bass is three simultaneous parts, not three passages in a row.
- **A setlist can hold a page.** InkSheets: adding a bookmark to a setlist adds its page, and Pages and the annotation tools have Add to setlist for the page in view. A set's song menu has Open at page. Several places in one book are separate entries, each opening where it should.
- **Open with opens your file.** Android: a document opened from another app is edited where it is when it is in your own storage, and heads Recents. Attachments with nowhere of their own are still copied to Documents/InkSlate, once.
- **Rearranging keeps your view.** The same page stays in view at the same zoom, wherever it moved to.
- **New pages can match the document.** Match document recognizes the paper of the page beside it: color, ruling and spacing. New paper is ruled in dark grey, and its preview shows the page in proportion with a piece at about actual size.
- **Page menus open where you are.** Pages starts at the page in view, and contents and bookmarks start at the entry it falls under. Desktop thumbnails load outward from that page.
- **The color bar never changes.** It is always the same 16 colors. Colors opens on your recent ones beside the palette the current color came from, then your custom colors on as many pages as they need, then the curated palettes. Custom has Add and Delete buttons, and the pin adds or removes the current color there. Colors that had been added to the bar are now in Custom.
- **Tapping text with Select shows how it looks.** Its size, style, alignment, color and the rest appear ready to change while it stays selected. Edit text, or a double tap, still opens it for typing.
- **Brush tab has room to read.** Brushes are two high with bigger samples and names, and Smoothing and Opacity are faders on the right.
- **Fineliner** is a tenth brush: a thin, even line that ignores pressure and speed. Documents using it open normally in older versions.
- **Copy and Cut sit beside Duplicate.** The selection bar no longer hides them in a submenu; Save as PNG is a button too. Paste stays beside Undo.
- **Choose light or dark.** Settings > Appearance has System, Light and Dark, on Android and desktop. Android starts on System; desktop stays Dark until changed. Pages keep their own colors.
- **Swiping stays inside Colors.** Toolbar tabs change only when tapped. A sideways swipe in Colors turns its palette pages, alongside the arrow, and the page is still there after visiting another tab.
- **Saved pens clear the colors above them.** The bordered group had no gap and ran into the color row; it now has space on every layout. The wide brush samples no longer paint over their names.
- **Notebook tabs** replace More on the main toolbar. Use Brush for opacity, Colors for palettes, and Input for pen settings. Android has Layers and desktop has View.
- **Ten palettes** let you try colors without rearranging your everyday row. Tap the pin to save a color in Custom. Tablet layouts can show two palettes side by side.
- **Tools stay in view.** Controls wrap or page with arrows. On narrow screens Shapes keeps the tiles and page arrow beside the fixed buttons. The text bar keeps its own More menu.
- **Leader and Remote** briefly retry when a quick restart finds the previous port still in use.

## Android test build 358

- **Moving something to another page keeps it.** It stays visible while it is dragged across the gap, belongs to the page it is let go over, and undo returns it. Held near an edge, the pages scroll underneath; carried past the edge, it waits just inside the view. This covers Android, Windows, and Fedora.
- **Paste has a button.** It appears beside Undo once something has been copied or cut, and is also in the selection's More menu. Pasted marks land on the page in view.
- **Text is written on the page, in a box.** Choosing Text replaces the bottom toolbar with text options until Done. Tap to start a box or drag one out; handles on the sides and bottom resize it, and the grip above moves it. Tapping existing text edits it; dragging existing text moves it. Nothing covers the spot being written on.
- **Text that does not fit has three choices:** spill down, spill out of the sides, or shrink to fit. Sideways follows the alignment: left-aligned text spills right, right-aligned spills left, and centred spills both ways. The saved PDF matches.
- **Table moved into Shapes** as the last tile in the tray.
- **The + tab opens the current document's folder inside Home,** with the usual path back up. The Home button still opens the top of Home.
- **Scribble erasing requires overlap.** Its reach now matches the drawn scratch width, removing the larger invisible eraser halo that could catch nearby annotations. Scratches on empty paper remain ordinary ink; layer and filter targeting still apply.

- **Filters move freely over infinite whiteboards.** Dragging, resizing, and two-finger transforms no longer stop at the original PDF page boundary. New filters appear in the current view at its zoom; fixed-page documents retain their page limits.
- **Shape comes before size when creating a document.** Size and page-count controls appear only for Fixed pages. Infinite whiteboards no longer offer a misleading starting size or inherit a hidden fixed-page selection.
- **Layer faders use the full mixer height.** Visibility, Write, and Filter buttons sit to the left of each fader, with thin vertical separators between layers. Width and button geometry are configurable and account for enlarged text.
- **The document menu is reorganized.** Share and Export are prominent; View & appearance, History, and File options open within the same bounded menu. Reading-style selection uses proper checkmarks instead of padded text.
- **Save buttons are removed from editor chrome and the menu.** Automatic writing continues; checkpoints, history, sharing, and export remain. The compact tab strip regains the removed button's reserved space.
- **Validation:** 124 related core, native Android drawing/gesture, and desktop Compose tests passed. Menu/form layouts pass all twelve workspace sizes in both themes; fader geometry and interactions pass narrow, wide, and enlarged-text checks. Both apps compile and the InkSlate debug APK packages. Physical-tablet feel still needs field confirmation.

## 1.2.2-test.355 - contextual selection and stamp controls

- **Selection actions have a new contextual bar.** Object names, labeled Duplicate/Delete/Done actions, and a responsive property lane replace the old fixed row. Android selections span the complete toolbar width above the mixer. Narrow layouts offer an explicit control for more properties.
- **Edit the selection without changing the drawing pen.** Color and weight come from the selected objects; mixed values are explicit. Stamp edits retain their settings and differentiated line weights. Text and pictures expose the actions relevant to them.
- **Stamp placement uses the same controls.** Choosing a stamp replaces the chooser with its properties and a repeated-placement indicator, rather than stacking contextual surfaces.
- **Android layer actions distinguish Move from Copy.** Results remain selected; untouched memberships survive. The global recording layer stays unchanged, and rebuilt stamps retain their layer.
- **Select once keeps duplicates and property edits movable.** An outside pen contact resumes the previous tool immediately.
- **The accompanying pending InkSlate fixes are included:** explicit Note Grid add/merge controls, roomier wheel spacing, exclusive layer recording, and isolated deletion/erasing of older shared ink. Filters retain their local viewing and writing overrides.
- **Validation:** 110 related tests passed. The visual pass rendered 104 states across 13 sizes and both app themes, with representative layouts inspected and fixed-label geometry checked. Both apps compile; the InkSlate debug APK packages. Physical-tablet interaction still needs field confirmation.

## 1.2.2-test.350 and subsequent InkSlate refinements - edge-free canvases and compact workspace

- **Existing InkSlate whiteboards become genuinely unbounded.** Older app-created canvases are
  migrated only after their saved camera position and missing-ink recovery checks finish, so the
  visible page edge disappears without changing imported PDFs or making a large notebook prepare
  its whole coordinate space during opening.
- **A failed annotation tile cannot stay blank.** If background rasterisation permanently rejects
  a tile, it now draws that tile from the saved strokes instead of remembering a blank result. This
  protects annotations that are present in the file but were invisible in the cache path.
- **Ordinary drawings stay vector ink.** Raster chunks are now used only when the strokes visible
  at the current zoom exceed the 2,400-path geometry cache. Zoomed-in and modest documents remain
  immediate, sharp vectors; zooming far enough out on a dense notebook still activates the bounded
  tile path that prevents multi-second interface stalls.
- **Page controls are a real floating island.** They are overlaid at the lower-right of the
  document instead of occupying a full-width toolbar row, removing the empty bar extending left.
- **The compact tool strip stays one row tall.** Common and insert tools scroll in a single row;
  Undo, Redo and More stay fixed and reachable at its end. Narrow screens no longer make a second
  row of tools and the associated dead space.
- **The top tab island uses the intended folder-tab geometry.** The top-connected strip is widest
  where it meets the screen and curves inward below; tabs project downward from it instead of
  flaring toward the page like pills. They retain a clear brighter-to-darker gradient from left to
  right, including the selected tab.
- **Tab colours no longer overlap.** Adjacent document tabs meet without negative spacing, the
  add control has a protected gap before the first tab, and the island's left shoulder sits beside
  Home so the two curves visually follow one another.
- **Validation:** the complete InkSlate and InkSheets Android unit suites pass. A new rendering
  regression confirms that a rejected cache tile displays its source strokes rather than blank
  paper. Physical-device feel and the historical-whiteboard migration still require this test
  build's field confirmation.

## 1.2.2-test.349 — input shield and dense zoom fix

- **An invisible tab-strip input shield is removed.** The floating tab strip used a transparent
  Material surface across its overlay bounds. That surface still participated in touch handling,
  so an open tab could prevent the document, toolbar and even Home from receiving input while the
  close button inside the strip remained usable. The overlay is now layout-only; only its visible
  Home, tab and fullscreen islands own touch targets.
- **Dense pages stay tiled while stationary at higher zoom.** The field capture showed Exam 2
  spending 939 ms rebuilding 6,733 vector outlines in one interface frame. A saved view above
  1.25× had disabled the dense tile path unless the camera was moving. Higher-resolution tiles are
  now admitted within the existing byte budget, including after the gesture stops.
- **The performance capture now traces the input funnel.** Its report separately counts touch
  events entering the app window, events reaching the drawing surface and toolbar edits. A future
  capture can therefore distinguish interception from a stroke/render failure instead of reporting
  a misleading zero input delay when the drawing view received no event.
- **Validation:** both Android variants compile. The focused dense-render and workspace-layout
  suites pass, including a stationary 2.4× dense-page regression.

## 1.2.2-test.348 — field performance capture

- **A user-controlled performance capture replaced another guessed fix.** Settings → Updates &
  diagnostics can start a bounded capture, leave Settings while the actual problem is reproduced,
  then stop and share one text report. It records document open and annotation-install times,
  interface-thread stacks during stalls, total and CPU frame time, index/query/tile/vector stages,
  delayed touch delivery, heap and ART garbage-collection counters.

## 1.2.2-test.347 — restored page and native-file workflows

- **Layer opacity is easier to operate by touch.** Mixer fader heads are now 20 dp across with a
  13 dp coloured centre, and their tracks reserve the head radius instead of clipping it at 0%
  or 100%.
- **Page editing is reachable from every PDF.** The floating page island is present even for a
  one-page document and has a clearly labelled page-grid action. It opens the existing Pages
  workspace, where pages can be inserted from blank paper or files, duplicated, reordered,
  rotated and removed.
- **New documents are created where the user is working.** The folder browser's primary New action
  now opens the document creator in that active folder. Pinning or unpinning the folder remains a
  separate action instead of replacing document creation.
- **Files and folders can be added with Android's system picker.** Home and every browsed folder
  offer Add from device. The user can pick multiple files, a ZIP, or a folder, then explicitly
  Copy or Move it into the active folder. ZIP imports reject unsafe paths and excessive expansion;
  all imports preserve existing names by choosing a non-conflicting destination. Failed files,
  folders and archives clean up partial output, and Move removes the source only after the copy
  has succeeded.
- **Validation:** both Android variants compile; their complete unit suites pass; the focused
  import tests cover nested ZIP files, collision naming and traversal rejection; and the full
  core, score/audio core, Android, desktop and InkSheets desktop gate passes locally. No Android
  device or emulator was attached for a physical touch test, so that remains test-build feedback.

## 1.2.2-test.346 — dense-document recovery

- **Dense documents retain their useful page index while ink changes.** A pen-up, move or delete
  now records a small overlay on the existing spatial index rather than throwing the index away
  and rebuilding bounds for every annotation. The overlay compacts in the background after a
  bounded number of changes.
- **A cold tile cache no longer redraws all dense vector ink on the interface thread.** Dense pages
  use indexed visible regions while tiles warm, layer masks remain cacheable, and recent viewport
  work is retained. This directly addresses the 344/345 failure mode where Exam2 could starve
  toolbar touch and scrolling even before the page appeared.
- **Validation:** build 346 passed the clean GitHub Android gate and published signed Android,
  Windows and Fedora packages. The focused regression uses a 5,001-stroke page and covers adding,
  moving and deleting ink without discarding the base index.

- **Scribble calibration now measures the entire gesture.** The practice canvas previously kept
  replacing its captured input from a stale one-point snapshot, so even maximum sensitivity could
  report that a clear scratch was not recognized. Its live sample collection is now stable and the
  line shown on screen is the same complete stroke passed to calibration.
- **Scribble recognition now looks for complete crossings instead of noisy direction changes.**
  Input is resampled by travelled distance and measured on its own principal axis, so a diagonal
  or unevenly sampled scratch still counts. Dense fill and cursive hooks remain drawing even at
  maximum sensitivity; the maximum now relaxes the number and length of genuine traversals rather
  than admitting arbitrary jitter.
- **The layer mixer is a full-height right-hand control surface.** It is structurally separated
  from pen-oriented controls, with large visibility, write-arm and filter targets and a long
  vertical opacity fader for every layer. Narrow layouts stack the two actions instead of
  overlapping them. Two fingers begun inside a filter move and resize that filter rather than
  zooming the document; gestures begun outside still control the page.
- **Whiteboards are coordinate planes instead of expanding documents.** Panning and zooming no
  longer mutate or cap a saved page rectangle; the renderer paints whatever world coordinates are
  in view. Export derives one temporary page with a one-inch padding from the actual annotation
  bounds, so distant work is included without permanently growing the editable file.
- **Note Grid is a new-document preset.** Each topic row owns its own number and widths of columns.
  Writing beyond the current structure creates a row or column; overflowing a cell enlarges it and
  moves later cells/rows, while its borders remain derived structure rather than thousands of ink
  strokes. The grid dimensions merge by maximum size across devices.
- **The compact toolbar keeps state instead of fighting the hand.** Finger panning leaves the pen
  editor visible, each input profile recovers its selected pen preset, and long-press menus can
  update/delete presets or delete custom colours. Pen-size marks now progress perceptually evenly;
  the reclaimed space exposes ink opacity instead of stretching the size control. Page transport
  floats above the toolbar on the right rather than occupying the colour row.
- **The top chrome is now made of actual islands.** The canvas reaches the top behind separate Home,
  connected-tab and fullscreen surfaces. The tab island wraps its tabs instead of spanning empty
  width, uses curved lower joins, and steps from lighter to darker across the visible tabs.
- **Annotations now use a three-channel layer mixer in both apps.** The highlighted mixer keeps
  visibility, record-arm and opacity separate for Layers 1–3. Every channel can be muted to show
  only the original PDF; beginning a stroke with nothing armed automatically arms Layer 1. Ink
  objects store one compact three-bit membership rather than three copies, overlapping reveal
  filters combine memberships, and old annotations decode as Layer 1. Flattened export opens an
  independent copy of the mixer and includes only its selected channels at their chosen opacity;
  editable export retains every layer and its membership.
- **The stylus wheel no longer traps the pointer in Colour or Size.** Circling around the wheel
  continuously changes the highlighted tool. Colour occupies only its detached outer radial band,
  its palette order is fixed for muscle memory, and Size has a longer absolute track with a precise
  marked position. The active tool still joins the centre, but the connection is now constructed
  from one aligned rounded radial form instead of an offset wedge.
- **Scribble erase is usable and calibratable.** The new default accepts a sparse four-pass real
  scratch, Settings provides a deliberately wide slider (from a long seven-turn scratch to a short
  two-turn scratch), and Calibrate measures a natural practice scratch and adds a safety margin.
  Dense fill remains protected even at maximum sensitivity, and erasing still requires crossing
  existing ink.
- **Static chrome uses less workspace.** The full-width page row is gone; previous/page/bookmark/
  next live in a compact island on the side opposite the configured dominant hand. Home and
  fullscreen are separate islands, while document tabs form a connected top island with rounded
  lower corners. Pen presets are grouped in a brighter slot, and More is a two-column active-tool
  inspector rather than a dump for table, crop and scrolling defaults.

- **Dense annotations:** Android and desktop now use location chunks and recent-view lookups before requesting stroke geometry. Off-screen visibility checks no longer evict expensive shapes. Cache capacity is unchanged. This targets the threshold found in PHYS161 Exam Review; fully zoomed-out canvas performance still needs device measurement.

- **The reader workspace is now organized by task instead of by whichever controls existed first.**
  The peer tabs are Pages, Part, Playback, Reading, Annotate, Tempo & tuner, Recording and
  Connections. Pages owns page navigation and the page list; Part clearly separates the displayed
  PDF part from the all-song instrument; Playback owns transport, live tempo, loop, band-part
  selection and the mixer; Reading groups Recognition separately from Cleaned score & mask.
  The old floating page/part island and ambiguous corner buttons are gone.
- **Quick tabs and full tools are distinct layouts.** Compact tabs use full-size scrollable touch
  targets and retain the selected rightmost tab in portrait. A full-tools workspace has a 48 dp
  back target, a labeled Switch tab menu and its own close button instead of squeezing every tab
  into a tiny horizontal strip. Reader options and Tab layout now live in a neutral Settings tab,
  which is always last and cannot be hidden; there is no permanent settings stamp outside the tabs.
- **The dock is resizable without spending a toolbar row on resizing.** The labeled Resize bar is
  gone. A 12 dp inner-edge grip drags vertically in portrait and horizontally in Studio/landscape;
  its 48 dp interaction target remains easy to catch. Landscape tabs grow to use spare height.
  Pulling decisively toward closed dismisses the dock and explicitly resets the viewport; ordinary
  Fold preserves pan and zoom. The stored height and width are bounded so the PDF retains space.
- **Tempo is directly adjustable.** Dragging BPM left/right makes coarse five-BPM changes; dragging
  up/down makes fine one-BPM changes. Playback also has explicit −5, −1, +1 and +5 controls, while
  the Timing tab identifies both the metronome and tuner instead of hiding an unexplained tuner
  icon inside the metronome.
- **Band playback now asks before reading missing parts.** Play first checks every selected part's
  saved reading off the interface thread. If any part is incomplete, InkSheets offers exactly two
  choices: Cancel or Read the missing parts. Checking and reading each have a determinate
  part-by-part progress dialog and can be stopped; completed parts are retained. Recognition runs
  one file at a time so a concert-band folder cannot multiply page buffers into a 512 MB heap
  crash.
- **Dock opening respects both default fit and a deliberate camera.** If the PDF is still at its
  default pan/zoom, opening the dock refits the printed page into the remaining viewport and closing
  restores the default fit. Once the user pans or zooms, opening, resizing and folding the dock
  preserve that camera exactly. Closing the tab still discards its camera.
- **Arrange tabs no longer wastes scroll space on static chrome.** Its title, Reset and Done move
  with the workspace content instead of permanently covering part of the list.
- **Compact stylus quick actions are available in both InkSlate and InkSheets.** Settings → Stylus
  can assign the first barrel button to a compact wheel at the pen tip. Its default ring provides
  Pen, Highlighter, Eraser, one-shot Select, Undo, Colour and Size; Settings can swap actions,
  including Redo, without allowing the ring to grow past seven. Hold the button and touch once,
  move in any direction, then lift to commit the highlighted action and close the wheel. The pen
  may travel beyond the drawn ring without losing that direction. Colour opens a separate curved
  palette island, while Size opens a detached marked pill and changes by pulling outward/inward.
  One-shot Select
  returns to the previous tool after moving, editing, deleting or cancelling the selection. The
  wheel has no solid plate: coloured action islands leave the page visible between them, and the
  current persistent tool forms a filled rounded wedge into the centre. The candidate island grows
  and gains a bright outline before lift. It opens only when the pen touches down while its barrel
  button is held, never merely from pressing the button in hover.
  Pen and highlighter now retain independent colours, widths and opacity.
- **Optional scribble-to-erase is guarded against accidental deletion.** The calibrated threshold
  still requires an actual crossing of existing ink. An uncertain scratch in empty space remains
  ordinary ink, and broad back-and-forth fill strokes are explicitly kept as drawing rather than
  mistaken for erase.
- **InkSlate library navigation is more direct.** Folders can be pinned from their menu and appear
  in the Pinned row on Home. Pressing + while a document is open starts the file browser in that
  active document's folder instead of returning to the generic Home menu.
- **Large-song opening avoids a wrong first render and UI-thread PDF destruction.** The remembered
  or requested page is selected before the first preview is rasterised, eliminating the throwaway
  page-1 render seen in Cowboys. The preview uses a lightweight native image layer, and
  `PdfRenderer` destruction runs on an idempotent low-priority close queue instead of blocking
  Compose disposal for 150+ ms.
- **Band balance is perceptual, adjustable and still held to fixed headroom.** Piccolo and upper
  winds are reduced relative to low voices; trombone, euphonium, baritone and tuba receive enough
  energy to survive masking in a full band; percussion is reduced again. The trombone fallback's
  narrow nasal resonance is broadened and weakened. Score tools and Playback → More now include a
  saved per-part 0–200% mixer whose changes apply during playback.
- **Validation:** the complete core, score/audio core, InkSlate Android, InkSheets Android,
  desktop and InkSheets desktop gate passes. The desktop run completed 284 tests with 69
  machine-library fixtures skipped; focused layout coverage includes both phone orientations,
  tablets, laptops, shelf/Studio modes, resize persistence, immediate rightmost-tab selection,
  exact view preservation and the pull-to-close reset gesture. The redesign adds no page or image
  cache and keeps the existing bounded reading and rendering memory limits.

## 1.2.2-test.326 — printed-page priority and UBand stall removal

- **The printed PDF is now the first opening result.** InkSheets opens and rasterises a bounded
  1,024-pixel whole-page preview before it parses embedded handwriting or walks the PDF's
  annotations. That bitmap is shown during the remaining load and handed directly to the live
  page cache instead of being rendered twice. On every later turn, a new page gets one frame of
  original sheet music before handwriting and music-reading overlays are added, so an overlay can
  no longer hold the printed page blank.
- **Large UBand parts no longer search correction storage from the UI thread.** The build 325
  trace caught `ScoreTools.carryIn/fixesOf` spending 24.7 seconds enumerating edit folders and a
  second path spending 19.5 seconds rereading a whole PDF to find its correction identity.
  Corrections are now loaded once on a low-priority worker into a bounded RAM snapshot; page
  drawing, Fix, Clean and cross-part checks consult RAM only. Writes take effect in RAM
  immediately and are serialized to synced storage off the button thread.
- **PDF identity uses constant memory.** Finding the first PDF revision now streams through a
  small buffer instead of `readBytes()`-allocating the entire concert-band part. Correction
  snapshots retain at most four documents and evict older large paint-mask payloads above a 6 MB
  shared budget, preserving the current part without recreating the build 318 memory pressure.
- **The remaining PDF renderer locks are off the UI thread.** Page-count checks use the immutable
  count captured at open, imported-ink page dimensions run on I/O, and the page manager reuses
  already measured dimensions. Diagnostic timestamps and file appends also moved off the UI;
  the former five-second cold `TimeZone/SimpleDateFormat` initialization cannot block a turn.
- **Full-band playback has static headroom and stronger low brass.** A fixed pitched-section energy
  budget replaces continuous reliance on the final limiter. Tuba/euphonium/baritone receive 1.5×
  relative weight, trombones 1.35× and other bass voices 1.18× without increasing total band
  energy; percussion's separate transient budget is reduced again. Diagnostics now report section
  gains and warn when the limiter still runs on 60% or more of blocks.
- **Validation:** Android compilation and memory-budget tests, 20-part headroom/percussion tests,
  correction-cache/constant-identity tests and the isolated CPU-saturation render-ahead test pass.
  The broad run covered 459 tests with one skipped and one render-ahead timing failure while
  Gradle was concurrently compiling; that same stress test passed when run alone.

## 1.2.2-test.325 — score-cache stalls and percussion balance

- **Page turns no longer wait on score-cache storage.** The build 324 stall stacks found a
  2.9-second directory enumeration and 172 ms score-JSON decode running from `ScoreTools` on the
  main thread. Screen code now performs a memory-only lookup while two low-priority workers load
  and refresh the displayed score. Large-band preparation likewise opens and decodes parts on its
  worker pool, then hands one prepared map to playback instead of reopening each part from a click.
- **PDF page count no longer contends with rasterization.** An open document captures its immutable
  count once on the opening I/O thread. The 151 ms `PdfPageSource.getPageCount` lock in the Tyrell
  trace is therefore removed from `syncPage` and every other turn-time caller.
- **Band percussion has separate gain staging.** Drum parts no longer reduce the pitched band's
  normalization level merely by existing. Their high-crest transients receive a much smaller
  independent budget, a continuous 1.5 ms strike edge and per-hit soft saturation, preventing
  snare/cymbal output from presenting as full-scale pops. A dense-band regression requires the
  pitched section to remain above two simultaneous drum parts without clipping.
- **Diagnostics distinguish asynchronous cache cost from a UI freeze.** Score-cache loads and
  whole-band preparation record their file/part counts, elapsed time and that the work was off the
  UI thread.

## 1.2.2-test.324 — field playback and long-page stalls

- **Dense full-band playback now starts inside a guaranteed realtime budget.** Ensembles of 7-12
  parts synthesize internally at 24 kHz and larger groups at 16 kHz, then stream through a
  no-allocation linear adapter to the 48 kHz Android output. Large groups begin dry with four
  harmonics instead of spending their opening seconds repeatedly degrading while the queue
  starves. The producer yields to the interface once it has 300 ms in reserve, not while dry.
- **Printed multi-measure rests get one continuous playback pass.** Ensemble alignment still
  expands the hidden bars for timing, but the visible progress rail crosses the one printed rest
  once instead of resetting for every hidden bar and appearing to loop.
- **Long music pages are cheaper to turn.** Landscape music rasters now match the actual fitted
  page width (about 1,250 px on the affected tablet) rather than 1,600 px. Zoom still asks the PDF
  for a sharp region. The blank-page check now examines every raster row, preventing thin staves
  from being missed and the entire page being rendered a second time in print mode.
- **Large arrangements no longer make every part urgent work.** Only the PDF in front receives
  current-piece background-reading priority; other UBand parts remain ordinary idle library work
  until Band playback explicitly requests them. Recognition waits eight seconds after display or
  input activity before resuming.
- **Repeated part/song opens skip reparsing unchanged plain PDFs.** A no-ink result is cached by
  path and file fingerprint, while a Syncthing or external change invalidates it immediately. The
  Cowboys field trace showed 7.8 seconds in document open and only 15 ms in rendering.
- **A main-thread stall sampler now records the blocking stack.** Turn diagnostics can identify
  the code holding the interface during a 150 ms+ freeze rather than only reporting the late
  frame after it has recovered.

## 1.2.2-test.323 — long-book and ensemble CPU bounds

- **Long method books no longer make every animation frame visit every page.** In one-page music
  mode, a turn now repositions and draws only the page being left and the page being entered;
  hundreds of off-screen page rectangles are no longer allocated and checked each frame.
- **A cached score overlay is now consulted before reconstructing the corrected score.** This
  removes the 5-12 ms overlay lookup visible on Tyrell pages with zero marks, while retaining the
  separate playback cursor layer introduced in build 322.
- **Whole-band playback no longer outranks the interface.** Render-ahead synthesis yields between
  blocks at normal priority, while the urgent Android output thread and deep audio queue remain in
  place. Tempo presses publish immediately and multiple presses coalesce into one retime on the
  synthesis thread instead of rebuilding thousands of scheduled tones on the UI thread.
- **Dense ensembles have an adaptive realtime budget.** They start with the twelve most audible
  partials per voice; if a 10 ms synthesis block still takes 7 ms or more, detail steps down before
  the producer can monopolize a core or drain into catch-up pops. Notes, parts, rhythm, dynamics
  and instrument selection are unchanged, and every downgrade is written to diagnostics.
- **Band prefill no longer sleeps the interface.** Android output starts quietly while the 500 ms
  render-ahead queue fills on its producer thread; it does not consume the playback cursor or
  report a false underrun, and Play returns to the UI immediately.
- **Playback now belongs to the song that started it.** Going Home, changing songs or switching
  parts immediately cancels active playback and any band still being prepared; finishing a
  background part read can no longer resurrect the previous song. Document-open time is recorded
  separately from page rendering in diagnostics.

## 1.2.2-test.322 — playback, page-turn and memory performance

- **Playback no longer rebuilds the whole score overlay for every cursor or buffer update.** The
  stable notation is cached as a display list and the moving playback indicator is drawn as a
  separate tiny layer. A regression test runs 100 cursor frames without allowing another static
  overlay build.
- **Band playback has substantially more underrun protection.** Ensemble synthesis now holds up to
  1.2 seconds ahead and prefills 500 ms before starting; solo playback also gets a deeper default
  queue, and Android's output buffer is doubled. Both producer and Android-output underruns are
  recorded with buffered time and the slowest synth block so popping can be diagnosed directly.
- **512 MB tablets retain less speculative work.** Music page rasters are capped at 32 MB, hidden
  setlist editors are not preloaded on constrained heaps, and opening a music part no longer scans
  every PDF page for geometry. Page-render, overlay-build, heap and resident-page timings are added
  to turn diagnostics.
- **Validation:** focused overlay, render-ahead, playback-speed and Android memory suites pass
  locally. Diva-with-band and page-turn behavior still require confirmation on the affected tablet.

## 1.2.2-test.321 — multi-pass reading and interaction priority

- **Background reading can be turned off independently.** Settings → Read Music now has a
  Background reading switch. Manual Read and Fix actions remain available when it is off.
- **Automatic reading is lower-impact and more memory-bounded.** It waits after app input, yields
  during display work and playback, uses one recognition worker in the background, adapts raster
  size to current heap headroom, and clears/cancels rebuildable work after allocation failure rather
  than immediately retrying it. Page and decoded-score caches are smaller on constrained devices.
- **Multi-pass reading now records evidence instead of trusting green once.** Idle audits revisit
  every generated measure, including green ones, at several scales and crops. Dot, rest and
  multi-measure-rest specialists contribute separate evidence, and songs receive a confidence
  priority for later passes. These passes do not yet silently replace notation or recolour bars.
- **Fix distinguishes triplet failures.** “Triplet missing” offers readings that add a triplet;
  “Triplet invented” offers readings that remove one. The direction is retained in accepted-fix
  and skipped-bar training records.
- **Playback following is steadier.** An asynchronous automatic page turn is requested once rather
  than re-queued every 100 ms, and an isolated under-filled green measure in the middle of a passage
  no longer collapses the playback timeline and races the marker across the page.
- **Interaction work takes priority.** Page gestures, keys and buttons extend a quiet window before
  automatic recognition resumes; library planning no longer opens every measure audit while a song
  is being switched.

## 1.2.2-test.320 — playback diagnostics

- Added visible render-ahead buffer/underrun status to playback so an audio recovery can be told
  apart from a score-position error.
- Added a visible action to resume automatic score following after a deliberate manual page turn.
- This build includes all alignment changes from 319; it did not add another alignment algorithm.

## 1.2.2-test.319 — playback alignment and percussion

- Scoped solo playback and bar navigation to the current instrument inside a combined-parts PDF,
  keeping internal cache offsets out of the displayed bar number.
- Replaced cross-part first-match-by-number alignment with monotonic written-order alignment that
  follows shared repeats and leaves explicit silence for multi-measure-rest gaps.
- Manual page browsing suspends automatic playback following. Playback rendering now prefills a
  bounded queue and avoids quadratic note scheduling on long/dense scores.
- Added routing and synthesis for named orchestral and pitched percussion, including corrected MIDI
  channel/program behavior.

## 1.2.2-test.318 — multipart, stage and export foundations

- Added selected-instrument Band playback controls and multi-track MIDI export from already cached
  readings.
- Added the semantic multipart score/alignment model used by later work, plus bounded core pieces
  for full-score/video import. The normal reader did not yet construct that model automatically.
- Added an opt-in stage/microphone editor with versioned per-song scenes and stereo-output
  capability. Existing live score playback remained mono; the stage was not yet audible.

## 1.2.2-test.317 — reader heap bound

- Delivered the reader-heap changes whose 316 workflow failed: rolling threshold totals, reuse of
  greyscale pixels, a live heap-relative recognition raster ceiling, bounded decoded/Fix caches,
  and cancellation/cleanup on Android memory pressure.
- Moved the Android reader memory test to the InkSheets-specific test source set so the build could
  complete. Device confirmation was still required.

## 1.2.2-test.316 — not published successfully

- The workflow for this build failed. Its Android reader-heap changes were included in successful
  build 317 instead; there was no complete 316 installer to evaluate.

## 1.2.2-test.315 — Android page-raster OOM follow-up

- Evicted read-ahead pages after each page and protected only pages actually visible, instead of
  protecting every prefetched page until a whole batch ended.
- Removed full-page warm rasters from background setlist tabs, recycled released page/turn images,
  bounded whole-page music rendering and disk-cache copies, and scaled image caches with heap size.

## 1.2.2-test.314 — Android memory, combined PDFs and dock corrections

- Bounded resident pages and Mask notation rasters, recycled evicted Android bitmaps, and allowed
  optional masked rendering to fall back to vectors after allocation failure.
- Detected titled instrument ranges in a combined parts PDF and remapped bookmarks, recording
  excerpts and page turns to those shared-file ranges.
- Restored direct bookmarking, fixed bookmark-removal navigation, kept the page stable while tools
  open, made Clean opt-in on old data, and introduced the in-place denser music dock/category flow.

## 1.2.2-test.313 — desktop load and update history

- **Background reading respects desktop load.** On Windows and Linux, automatic reading and deeper rechecks pause when CPU use, available system memory, or the app's own memory headroom is tight. Already-started reading yields at its safe checkpoints and keeps completed pages. It resumes after sustained spare capacity, rather than repeatedly stopping and starting. Explicit Read commands still work.
- **Recent build history stays accessible.** Settings → Updates gains a Recent test-build changes link, including when no update is available. Test release notes now include this history instead of only the last commit's title.
- **Still under investigation in this build:** Clean/Mask performance on devices, waveform dragging performance, and reports of old toolbar appearances. The approved dock and Play Together redesign was not yet included.

## 1.2.2-test.312 — corrective follow-up

- **Restore the original Fix editor.** Removing the old music sidebar had also removed the only place the editor was mounted. Fix now opens independently of that sidebar; entering and closing it is tested through the viewer.
- **Keep slurred notes connected with tenuto/marcato.** Those markings could still override the slur and cause separate attacks. Inferred breathing points in long phrases could also interrupt written slurs. Recorded clarinet, tenor sax and trumpet playback now have regression coverage for these cases. Explicit breath and staccato markings retain their separation.
- **Read the other Band parts before playing them.** A partly read shared PDF previously counted as a complete cache for every part. Other parts could therefore be empty while the current part alone sounded. Readiness now checks each part's assigned pages and excludes empty readings from playable voices. This addresses that specific failure; broader Band development is deferred.
- **Make Clean respond after selecting an empty Mask.** Mask selection itself leaves the original page visible. An explicit press of Clean before any brush paint now enables whole-page Clean instead of doing nothing.
- **Restore instrument preloading** in the viewer after removal of the old sidebar, so assigned sample instruments can load before the first Play.
- **Validation:** viewer-entry Fix/Clean/Mask/Tuner/sound checks, partial Band-cache fixtures, recorded-instrument slur renders and Android compilation passed locally. Device performance is not considered verified by those tests.

## 1.2.2-test.311 — first corrective pass

- Added Tone, Woodblock, Rim click and Soft tick metronome sounds, an explicit Preview action, and saved selection across reopening. The selected voice is shared with score clicks and count-ins. **The sound options were confirmed working by the user.**
- Separated saved Clean visibility from mask-only display and scoped live brush previews to their document. Later testing found the empty-Mask-to-Clean transition still needed the fix in 312.
- Changed repeated pitches under a slur to sustain without a new attack. Later testing found tenuto/marcato and inferred phrase boundaries still needed the fixes in 312.
- Cached waveform geometry, enlarged immediate handle grabs, kept the zoom window stable after trimming, and throttled live loop previews. **The reported device lag remains open.**
- Made shelf Play respect Band selection. This did not address the incomplete-cache failure fixed in 312.
- Regenerated recognized articulations, dynamics, ties and slurs for Clean, and updated reading-cache versioning. Existing readings may need refreshing before newly recognized geometry appears.
- Removed old music sidebar mounts and restored the labelled Tuner footer shortcut. Sidebar removal inadvertently detached Fix, corrected in 312; remaining toolbar reports stay open.

## 1.2.2-test.309 — audible playback position

- Page following and the playback marker track audio actually consumed by the output device instead of music rendered ahead into its buffer.
- Natural playback completion waits for the final queued audio to finish, keeping the final notes and marker from stopping early.

## 1.2.2-test.308 — recording excerpts

- Scoped recording playback and automatic page turns to the recording's paired excerpt/page range, including studies inside methodbooks.
- Corrected the primary-instrument switch prompt for setlists.

## 1.2.2-test.307 — pause/resume and mixing

- Preserved queued audio when pausing and resuming so playback continues at the same position instead of reconstructing from a whole bar.
- Smoothed peak control when multiple voices play together to reduce abrupt clipping in mixed playback.

## 1.2.2-test.306 — category and recording state

- Folding the music shelf also closes its expanded category, rather than leaving the large category panel mounted.
- Scoped recording editor selection/drafts to the song so switching pieces does not reuse another song's editing state.
