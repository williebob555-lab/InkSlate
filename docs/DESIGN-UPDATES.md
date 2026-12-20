# InkSlate quick design updates

The Android InkSlate test build reads `config/inkslate-test.json` from `main` on this
repository. It checks on foreground/resume and every five minutes while resumed.
Settings → Updates & diagnostics → Design updates also has a manual check.

A valid active configuration takes precedence over hard-coded defaults. Prefer
editing this configuration for supported adjustments. The app's Design updates
section and root AGENTS.md record this rule for users and future coding sessions.

This channel is enabled for an installed `-test.` build or a device with Test builds
enabled. InkSheets and desktop do not subscribe to it.

## Publish a design change

1. Edit supported values in `config/inkslate-test.json`.
2. Increase `revision` to an integer greater than the last published design revision.
3. Write a short `summary` describing what the user is being offered.
4. Commit and push to `main` **without** a `[build ...]` marker.
5. On the tablet, accept **Apply and reload**, or use the manual check.

GitHub's raw-file CDN may take a few minutes to show a newly committed file.
The app does not request an APK or run the Android installer. Applying saves working
copies and reloads the theme and affected controls in
the existing workspace. Documents, cameras, tabs and undo history stay in memory.
Later dismisses the revision for the rest of this app session; manual checking can
offer it again. Restore this build's design removes the downloaded override.

The exact same JSON is bundled into APK assets. When a design is approved, the next
test build automatically bakes that file into its starting design. A cached revision
older than or equal to the bundled revision never overrides it. To undo an experiment
for all subscribers, publish its previous values under a **new, higher** revision.

## Supported fields

| Section | Editable design values |
| --- | --- |
| `chrome` | Tab minimum/maximum width, content inset, top gap, height, fullscreen shoulder proportion, selected tint |
| `mixer` | Visibility-button height, action-button height, minimum desired fader height, control width, minimum channel width, separator spacing and reserved pen width |
| `carousel` | Toolbar panel width fraction and limits, least tab width, tab height and colors, content height and swatch size |
| `colors` | Named palettes with 2 to 12 distinct colors each |
| `wheel` | Action size, main/activation/palette radii, palette-dot size, size-track start/length, color/submenu angles, palette colors, layer-lane start/length/angle/half-angle |
| `scribble` | Drifting-loop recognizer enable, corridor ratio, traversal count, minimum span, travel ratio, default minimum pen speed |
| `noteGrid` | Section-control size, touch-target size, edge offset |
| `theme` | Light/dark accent and background colors |
| `circuit` | Electronics mode wire/symbol line width, label size, junction-dot size, hop radius where wires cross without joining, and snap-grid pitch (all in page points) |

Dimensions ending in `Dp` use density-independent pixels. Scribble `minSpan` is in
document coordinates. Colors accept `#RRGGBB` or `#AARRGGBB`. The existing personal
scribble sensitivity still applies; design tuning does not overwrite tool preferences
or layer/document contents.

The layer pen occupies the bottom-right wheel lane. Pull outward to choose layer 1,
then 2, then 3. Releasing arms that layer exclusively, reveals it, and restores its
opacity if it was zero, while preserving other layers' visibility and faders.
Scribble speed is measured in screen dp per second, independently of document zoom.
Until calibrated, the minimum follows `scribble.minimumSpeedDpPerSecond`; a personal
calibration or manual speed adjustment takes precedence and survives relaunches.
Calibration measures both the shape sensitivity and the speed of the sample.

Note Grid now previews section resizing during an unfinished stroke. This preview
does not alter the saved document; lifting the pen commits the stroke and section
layout in one undo step, and cancelling discards the preview. Editing or erasing
content fits each section to everything left inside it, with the preset's original
column width and row height as minimums. Neighboring content moves with its section.
Sections are now explicit: use the right-edge **+** to append a column to that row,
or the **+** below a row to insert a new section underneath. Drawing outside the
current layout enlarges the last existing section instead of creating more sections.
The **−** in a section removes its separator by merging its space into a neighbor;
ink stays in place. Adding a row moves later rows and their ink downward. Every section
edit is undoable together with any ink movement. The final section remains open.

Manually created sections are saved with `manualSections=true` and remain when empty
until explicitly removed. Older automatic grids still clear stale separators when all
annotations have been deleted. Controls only appear in the editor and never in exports.
Committed layouts carry a
`modifiedAt` clock so reopening or syncing with an older, larger layout cannot undo
an intentional shrink. Legacy grids without clocks retain their original merge rule.

Revision 3 adds explicit section controls and requires the accompanying code changes.
Revision 4 enlarges the main wheel radius from 54 to 72 dp and the color radius from
108 to 144 dp. Size and layer lanes start at 120 dp so their controls clear the main
ring; longer tracks spread out size stops and layer choices. These spacing values
are configuration-driven. This file also includes revision 3's new section controls,
so it should be published with their matching app build.
Install its matching app build before accepting this revision; earlier apps safely
reject its unsupported keys and retain their current design.

Select once keeps a duplicated selection movable until the pen lands outside its
frame and handles. That contact clears selection and immediately starts the previous
tool. Ordinary persistent Select continues to select normally.

Recording is exclusive to one layer. Mixer Write buttons switch the recording layer;
they never arm several layers or leave recording unarmed. Legacy multi-layer recording
preferences select their lowest valid layer on upgrade; visibility and faders stay independent.
Shared legacy annotations retain their other memberships when deleted, cut or erased from
one layer. Partial erasing keeps a full original on untouched layers and fragments only on
the edited layer. An erase gesture retains its normal target from pen-down; filters continue
to override that target locally along its path. Filter views still override the ordinary
visible-layer selection inside their bounds, without changing global mixer settings;
per-layer opacity keeps its existing fader behavior.
Duplicating and pasting create ink only on the current target layer. Clear active layer on
this page leaves other layers and other pages intact. These behavior fixes need an app build.

Scribbling on an empty page stays ink. Erasing requires crossing editable ink on a
visible, nonzero-opacity annotation layer. Marks baked into the original PDF are not
editable ink. Long narrow loops and narrow hatch shading can be geometrically identical;
Undo restores an unintended erase.

## Not published yet - tabs on top, and Clipboard

`carousel.tabHeightDp` (24-48, default 32) and a sixth `tabColors` entry, Clipboard's, are understood
by builds after 1.2.2-test.366. Older builds refuse a design with a setting they do not know, so
neither is in the published file: the app uses its own defaults. Add them, with a new revision, once
no device is on 366 or earlier.

`noteGrid.newTopicEdgeDp` (8-96, default 28) is understood by builds that can move Note Grid
sections with the select tool: let go of dragged sections within this distance of a row's top
or bottom edge and they become a topic row of their own. Publish it with a new revision once
no device runs an older build.

## Revision 8 - electronics mode drawing

Adds the `circuit` section: line width (1.6 pt), label size (10 pt), junction dots (5 pt),
hops over crossed wires (3 pt) and the snap grid (8 pt; a divisor of 24 keeps most symbols' pins on it). Install the
matching build first: earlier builds reject the new key and keep their current design.
Changing these re-exports pages that carry circuits, since the style is part of their signature.
Wires and parts drawn with the pen's colour and width keep those; the line width here is what a
pen at the middle of the width ladder draws, and other widths scale from it.

## Revision 7 - colors fill their page

`carousel.swatchSizeDp` goes from 26 to 40 dp. It is the largest a swatch may be: builds that
lay palettes out to fill the Colors page grow them up to it, choosing one to three lines and
centering them. Earlier builds accept the value and simply draw larger swatches from the top-left.

## Revision 6 - notebook tabs

Install the matching build for the new panel controls. Earlier versions reject the
new keys and keep their current design. The mixer now lives in Layers. Its minimum
pen width helps decide when the panel moves below the tools. Colors can fold a
palette into two lines to fit neighboring palettes without reducing swatch size.
Trying a color adds it to Recent. Pinning it changes the main row.

## Validation and failure behavior

Only schema version 1 and known keys are accepted. Values must be finite and within
the bounds in `core/.../DesignConfig.kt`; dependent geometry must also fit. Files are
limited to 64 KiB. The URL is fixed to this repository's HTTPS raw-file endpoint;
redirects, downloaded code, scripts, arbitrary paths and arbitrary URLs are unsupported.
An offline or invalid response leaves the active design alone. Cached updates use
Android AtomicFile to recover interrupted writes, with the bundled design as fallback.

The workspace must be loaded safely and save working copies successfully before an
update applies. An update cannot restructure annotation storage, add actions, replace
recognition/rendering code or introduce a new UI component. Those changes need a build.

## Verification

Run `:core:test`, `:app:testInkslateDebugUnitTest`, and `:app:assembleInkslateDebug`.
The core suite validates the repository JSON; Android tests cover revision selection,
deferred updates, persistence/reset behavior, mixer height budgets and top-bar budgets.
Note Grid integration tests also cover preview isolation, cancellation, committing neighbour
movement, shrinking after deletion, and restoring content and layout together with undo/redo.
Check the tablet in portrait/landscape and both fullscreen states before approving a
design, particularly after changing chrome geometry or recognition thresholds.

## Revision 5 - whiteboard and editor controls

Layer controls now sit to the left of each full-height opacity fader, with a vertical separator
between channels. `mixer.controlWidthDp`, `minimumChannelWidthDp`, and `channelGapDp` tune the
horizontal geometry; `minimumPenWidthDp` controls when the mixer moves below the pen controls.
The minimum channel width must leave at least 28 dp beyond the control
column. Button dimensions scale with text size. Existing visibility/action heights now apply to
the side buttons, rather than consuming slider travel. The fader takes the complete channel height.

Infinite whiteboards no longer clamp filter dragging, corner resizing or two-finger movement and
scaling to the seed PDF page. New filters are centred in the current viewport and sized for its
zoom. Fixed PDF pages retain their page constraints. Filters still override local viewing/writing.

New-document Shape comes before size and page count; only Fixed pages exposes those controls.
Infinite whiteboards use a neutral preview and an internal default PDF seed, independently of the
last selected fixed-page size. Neither is a limit on the whiteboard.

The document menu now groups View & appearance, History and File options in one bounded menu,
with Share/Export prominent and selected reading styles marked consistently. Save buttons are
removed from editor chrome and the menu; automatic writing, checkpoints, export and sharing remain.

Revision 5 needs its matching app build; older apps reject its new keys and keep their last design.