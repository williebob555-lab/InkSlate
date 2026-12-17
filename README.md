# InkSlate

<img src="brand/inkslate-512.png" alt="" width="96" align="right">

An annotation app for homework. Open a PDF or a picture, write on it with a stylus, and save
either a copy or over the original. There is an Android build, a Windows build and a Fedora
build, and they are the same application: a worksheet annotated on the tablet opens on the laptop with the handwriting
already on it.

---

## Getting it

Everything is on the [Releases page](https://github.com/williebob555-lab/InkSlate/releases).

**Android** — download the `.apk` and open it. Android will ask once for permission to install
apps from your browser or files app; allow it and the install carries on. On first launch InkSlate
asks for **All files access** — that one is a Settings screen rather than a normal permission
prompt, and it is what lets the app open documents wherever you keep them instead of copying them
into its own folder.

**Windows** — download the `.msi` and run it. Windows scans an unsigned installer of this size
before showing anything, which can take a few minutes the first time and looks like nothing is
happening; right-click the file, choose Properties, and tick **Unblock** first to skip that. The
in-app updater downloads without that mark, so later updates do not have the wait.

**Fedora (KDE)** — download the `.rpm` and open it; Discover offers to install it. Or, in a
terminal:

```bash
sudo dnf install ./InkSlate-*.rpm
```

It appears in the application menu under Graphics. The pen's pressure, its barrel button and
two-finger pan and zoom work under the normal (Wayland) session.

### Updating

**Settings → Updates & diagnostics → Check for updates**, on either build. It downloads the new version and
hands it to the installer; nothing has to be uninstalled first.

**Settings → Updates & diagnostics → Test builds** switches to a faster channel that also sees the builds
published between releases. Those carry fixes earlier and are less proven; turning the switch back
off and taking the next stable release puts you back on the ordinary channel.

---

## What it does

**Drawing**
- Eight brushes with their own pressure curves and character — ballpoint, gel, fountain, pencil,
  marker, brush, highlighter, and calligraphy with a chisel nib whose width follows direction
- Stylus pressure with a curve you can tune, and velocity tapering as the fallback for a finger
  or a mouse
- The toolbar tabs include Brush, Colors, Input and Clipboard. Desktop also has View.
  On Android, enable **Settings → Reading & annotation → Advanced → Show Layers tab** to access the mixer.
  Hiding it preserves the current writing layer, visibility and opacity.
- Try a palette in Colors, or swipe there for your own Custom colors. The pin saves the
  current color to Custom; the main color bar always stays the same.
- Palm rejection on the tablet: once a stylus is on the glass, skin contacts are ignored
- Separate pen and finger settings, and two more for a stylus barrel button held down
- Two-finger pan and zoom that never leaves a mark, with momentum scrolling
- A ruler with a protractor readout that ink snaps to

**Objects**
- Drag a line between its endpoints or draw a box or oval from corner to corner.
  Snap constrains lines to 15° steps and makes squares and circles. On desktop you can
  also hold Shift while dragging. Tap to repeat the size, or switch back to the pen to write.
  The tray also holds pinned and recent stamps and symbols.
- Insert a table from Shapes. Select it and choose **Edit table** to change cells, add rows
  or columns, or remove empty trailing rows and columns. Apply groups the edits into one undo.
- Text boxes written straight onto the page: tap or drag one out, size it by its handles, and have
  words that do not fit spill down, spill sideways or shrink. Font, size, colour, alignment,
  background and border take the toolbar's place while you write
- About 120 maths symbols, placed as real text; tap several to build one string
- Stamps: graphs, number line, grid, unit circle, triangle, brace, music staff and more - each
  with its own colour and line weight, and graphs with their own ranges, steps, tick marks,
  numbers and axis names
- Select a stamp on the page to change its settings in place; resizing one rebuilds it cleanly
- Graphs that work something out before they draw it: type an equation (`x^2-4`, `2sin(3x)`), a
  sinusoid in signals terms (amplitude, ω or f or T, phase, DC offset, e^(-αt) envelope), or a
  projectile from a position, a velocity - as a speed and angle or as components - and an
  acceleration. Maximums, minimums, zeros, the apex and the landing are marked and labelled, and
  the settings panel lists what it works out: period, frequency, range, time of flight, impact
  speed. Axes carry units and write their numbers in the size that suits them - 0.004 s reads as
  4 ms. Change any number and it redraws in place
- Region capture: box a figure in the textbook and drop it in as a movable object. It lives in
  the document, like the ink - no file or folder appears beside it. Select it and press **Save as
  PNG** to get a file of it, wherever you choose
- Marquee, lasso and tap selection; move, resize, rotate; cut, copy and paste between documents

**Reading**
- Vertical, horizontal, grid, two-page spread or single-page layouts
- The page indicator opens Pages, Contents, Bookmarks and Find in one panel. Use Contents or
  Bookmarks to jump to a page by number. The document can reopen where you left it.
- Full-text search, with results arriving as the pages are scanned
- Marker uses a translucent round tip. With text snapping on, a straight swipe highlights
  words while back-and-forth scribbles stay freehand. Flat marker is a separate brush.
- Night, sepia, greyscale and high-contrast reading
- Automatic trimming of a scanned page's margins

**Files**
- Every open document is a tab across the top. Switching tabs does not open the file again, so
  the undo history and the place you were reading are where you left them
- One workspace, not one window per document: a single app bar, page bar and set of tools, which
  act on whichever document you touched last. Pens, colours, presets, the shapes tray and the
  ruler are the same whichever document you are in
- Two documents side by side - right-click a tab (long-press on Android) and choose "Open to the
  side", then drag the divider to resize. Write in either half without switching first
- The same document twice, side by side: "Open a second view to the side" on the tab in front.
  Each half has its own place and zoom; they are one document, so ink written in either appears
  in both, and one undo takes back the last change made in either
- On Android the split needs a tablet-sized screen; tabs work everywhere
- Browse storage directly, with a file and folder name filter for the current directory.

**Home**
- Built from the folders you add. Add just one - Classwork, say - and Home *is* that folder: its
  class folders and documents are right there, without opening it first
- Every document in the library in one list, sorted by recent, A-Z, folder, class or size and
  broken up under headings, with filters for written on / not started, PDFs / pictures, this week,
  and not in a folder - each shown with how many it would leave, and only when it would change
  something. The sort and filters are remembered
- Search across everything from the top of Home, or within the folder you are in
- **Drag a document onto a folder to move it** (long-press and drag on the tablet; press and drag
  with a mouse). Drop it on a step of the path at the top to move it up. While carrying it, a strip
  of folders comes up along the bottom - rest on one to open it and go deeper. Every move can be
  undone from the message that follows
- Select several documents (or folders) to move, star or delete together, or drag them all at once
- **Move to...** walks into any folder, as deep as it goes, can make a new folder there and then,
  and suggests where the course number in the name says it belongs, and where things went lately
- **Sort into class folders**: documents with a course number in their name - `HW4_222.pdf`,
  `PHYS161 Sheet 3.pdf` - are offered a move into the folder named for that course (`MATH 222`,
  `PHYS 161`), to look over and accept in one go. Where two courses share a number the letters
  decide; courses that have documents but no folder yet can have one made. Switch on **Do this by
  itself** and new documents with one clear course are filed as they arrive, each with an Undo
- A document's menu offers its class folder as a one-tap move, and **Show in folder** for one
  found in Recent or a search
- **New** inside a folder makes the document there; folders can be made, and taken off Home, from
  Home itself
- Blank documents: ruled, grid, dot, graph, Cornell, music, isometric, up to whiteboard size
- Canvas documents that grow as you write past an edge, and stay ordinary PDFs while doing it
- Export the whole document, a page range or the pages picked in the pages view - to wherever
  you choose - and pictures as PNG or PDF; version history, with restore
- Pick several pages at once to copy, remove, turn, move or export them
- Opens documents sent from Gmail, Canvas or Drive

---

## Where your handwriting is kept

**Inside the document.** Saving writes the marks into the PDF itself, as an attachment the app
reads back. That is what makes a file carry its annotations between devices with nothing else to
copy across, and what lets the same marks still be edited months later.

This happens as you work, not only when you press Save: a second or so after the pen stops, the
document on disk is brought up to date. That is what lets a mark made on the laptop reach the
tablet without anyone pressing anything. A scratch copy is kept in the app's own storage as well,
which is what stands between a crash mid-write and a lost afternoon.

So pressing **Save** is not "write it down at last" - it is the deliberate act: overwrite the file
you opened, keeping a backup first, or lay down the separate copy you hand in. That choice is the
"When I save" setting, and any single file can override it.

What the marks become in the file is a separate choice:

- **Editable annotations** — each object becomes a real PDF annotation. Still selectable in
  Acrobat, and drawn correctly in Chrome, Canvas and anything else.
- **Flattened** — drawn into the page itself. Permanent, and the safer option for a submission
  portal that strips annotations out.

Pictures on the page - captures, photos, pasted images - travel inside the document the same way.
Older versions kept them in a `<name>.inkassets` folder beside each document; those folders are
still read, and each one is removed once a save has put its pictures inside the document.

### Not losing work

Overwriting the original is the one thing here that can destroy something the app did not create,
so:

- Backups are on by default. The original is copied into `.inkslate-backups/` beside it first,
  keeping the last twenty, which doubles as the version history you can restore from.
- **If the backup fails, the overwrite is refused** rather than going ahead quietly.
- Every write goes to a temporary file that is then renamed, so a crash mid-save cannot leave a
  half-written file where the assignment used to be.
- A copy is never given a name that is already taken.

---

## Using it on two devices

Put your documents in a folder that syncs — Syncthing, or anything else that copies files about —
and edit on either device.

Marks made on different devices are **merged**, not fought over. Each installation labels its own
marks, so two devices working offline cannot produce marks that collide. Rubbing something out is
remembered as a deletion rather than as an absence, so a sync from a device that had not seen it
cannot bring the mark back. If an object was changed on both sides, the newer edit wins. The
result does not depend on which device syncs first.

When a sync tool cannot reconcile a file it usually renames one copy to something like
`homework.sync-conflict-20260911.pdf`. Those are found and merged in when the document is opened,
because left alone they are lost work that nothing tells you about.

### Straight between your devices

File sync is what makes a document arrive on a device that was switched off. When two of your
devices are both awake, they can also talk to each other directly, and then a mark made on one
appears on the other as it is drawn.

**Settings → Devices → Your devices** on each. On one, press **Pair a device to this one** and it shows a
six-digit code; on the other, press **Add by address**, enter the first device's address and the
code. An address that works from anywhere - a tailnet name, say - is the reliable one; devices on
the same wifi also announce themselves, and appear in the list to be tapped instead.

What crosses is handwriting, and the news that a file was written or that something in a folder
changed - never the files themselves, which carry on arriving the way they always have. The link
is off until you pair something, it only ever accepts a device that proves it knows the code, and
on the tablet it runs only while the app is open.

---

## Windows and Android

The same four screens and the same tools, with the differences a mouse and a keyboard make:

| | |
|---|---|
| The pointer | Drawing with pen, stylus, touch or mouse. Middle-mouse drag pans. The wheel zooms; hold Shift or Ctrl while scrolling to pan sideways or up and down. |
| Pens and fingers | Windows hands a desktop program every pointer the same way, so it cannot tell a finger from a pen. A held barrel button still picks its own pen, but the finger profile has to be chosen from the toolbar rather than appearing by itself, and palm rejection is tablet-only. |
| Item actions | Reached by right-click rather than a long press. Same actions. |
| Pressure | A mouse has none, and desktop pens report it inconsistently, so width falls back to speed there — the same fallback the tablet uses for a finger. |
| Sharing | "Share" shows the saved file in Explorer, since Windows has no share sheet for a program like this to raise. |
| Photographs | The tablet can take one with its camera and drop it straight in. On Windows, add the picture from a file instead. |
| Cropping a picture | Done in a dialog rather than by dragging handles on the page. Same crop, same "whole picture" reset. |
| Text in exports | Written with the standard PDF fonts, so a character outside their range — a maths symbol pasted in, say — exports as a placeholder rather than failing the whole export. |

**Keyboard, on Windows:** Ctrl+S saves, Ctrl+Z and Ctrl+Y (or Ctrl+Shift+Z) undo and redo,
Ctrl+C/X/V and Delete act on the selection, Ctrl+A selects the page, Ctrl+= / Ctrl+- / Ctrl+0
zoom, Escape steps back, and Ctrl+W closes whichever open tab you clicked or typed into last -
the other one, if you have two open side by side, is untouched.

---

## If something goes wrong

**Settings → Updates & diagnostics → Diagnostics** holds an activity log of opens, saves, exports and merges, the frame
times and memory the drawing surface is using, and any crash reports. On Windows those are also
written to `%LOCALAPPDATA%\InkSlate`; on Android, to the app's folder under
`Android/data/com.inkslate/files`.

If a document opens without the handwriting you remember, do not save over it yet. Windows folds
the scratch copy back in by itself when it finds one; on Android, **Missing handwriting?** in the
editor's menu offers it back.

---

## Not there yet

- **Word documents.** Only PDFs and images open.
- **Scanned pages have no text layer**, so search and the snap-to-text highlighter do nothing on
  them until text recognition is added.
- Audio notes.
