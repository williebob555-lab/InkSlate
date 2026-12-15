# InkSheets Arrangement Studio

Status: design proposal  
Written: 2026-11-04  
Working name: **Arrangement Studio**

## Purpose

Arrangement Studio would make it faster for one musician to build a complete band recording by
playing the parts one at a time. InkSheets would remain the score-aware workspace, while Ableton
Live (or eventually another DAW) would remain responsible for multitrack audio recording, editing,
mixing, plug-ins, and export.

The central idea is that the player should be able to stay with the instrument and the score.
InkSheets should coordinate the repetitive workstation actions: finding the passage, selecting and
arming the right track, setting the recording range, starting with useful context, retaining or
retrying the take, and advancing to the next part.

This is not primarily an audio-effect plug-in. It is a **score-aware recording conductor** built
into InkSheets, with a small Ableton integration acting on its instructions.

## User problem

A typical session currently involves repeatedly doing all of the following:

1. Find the right place in a full score, often in a score video posted to YouTube.
2. Find the corresponding place in Ableton's Arrangement.
3. Select and arm the correct instrument track.
4. Configure a loop, punch range, count-in, and pre-roll.
5. Start recording, often while holding an instrument.
6. Stop, return to the start, decide whether the take is usable, and try again if necessary.
7. Remember which parts and passages have already been completed.
8. Repeat the process for every instrument and section in the arrangement.

The mechanics interrupt the musical task. Arrangement Studio should reduce most passages to a
small cycle that can be driven from a foot controller:

> Audition -> Record -> Keep or Retry -> Next

## Product goals

### 1. Keep the musician in the score

The score, current passage, target instrument, recording state, and next action should remain clear
without requiring the player to navigate Ableton during every take.

### 2. Represent the recording plan explicitly

The app should show instruments as rows and musical sections as columns. Each cell is a recording
job with an honest state such as unrecorded, attempted, usable, or finished.

Example:

| Part | Intro | A | B | Coda |
|---|---|---|---|---|
| Trumpet 1 | Finished | Finished | Usable | Not recorded |
| Trumpet 2 | Finished | Take 2 | Not recorded | Not recorded |
| Trombone | Not recorded | Not recorded | Not recorded | Not recorded |

### 3. Join score positions, reference positions, and DAW positions

A section should be able to know all three of these places:

- Its bar range and location on the InkSheets score.
- Its timestamp range in a reference recording or YouTube score video.
- Its beat range in the Ableton Arrangement.

These mappings must be editable. Pickups, cuts, repeats, inserted bars, tempo automation, and
different editions mean that no single automatic conversion can always be trusted.

### 4. Make hands-free recording practical

Existing MIDI foot-controller learning should support commands such as:

- Audition the selected passage.
- Start a take.
- Stop the take.
- Keep the take.
- Retry the take.
- Move to the next part or section.
- Move back to the previous job.

The app should continue to support configurable controls rather than assuming one particular pedal.

### 5. Preserve takes without making the player organize them manually

Every take should retain the part, section, take number, time, result, and optional note. Ableton
continues to own the recorded audio; InkSheets owns the plan and its references to those takes.

### 6. Remain useful on Windows, Fedora, and companion devices

The planning, score, controller, and reference layers should remain cross-platform. Ableton-specific
code must be optional and isolated behind an interface. Android InkSheets should be able to act as a
score display or remote even when the DAW bridge runs on the workstation.

## Non-goals for the first version

- Replacing Ableton's audio engine, take lanes, comping, mixer, or plug-ins.
- Providing a new general-purpose DAW inside InkSheets.
- Downloading YouTube media or treating YouTube playback as a sample-accurate recording clock.
- Automatically transcribing an entire score video before the basic workflow is useful.
- Automatically judging musical quality or choosing a final take.
- Supporting every DAW in the first implementation.
- Depending on unsupported Ableton internals when the Max for Live API can do the work.

## Existing InkSheets foundation

InkSheets already contains most of the musician-facing foundation:

- `sheets-core/.../Library.kt` models songs, instrument parts, recordings, tempos, loops, excerpts,
  bookmarks, and synced metadata.
- `sheets-core/.../omr/Score.kt` models numbered measures, source-page geometry, time signatures,
  durations, repeats, endings, and musical events.
- `sheets-core/.../omr/ScoreAudio.kt` creates score timelines and aligns recognized music with
  recorded audio using chroma frames and dynamic time warping.
- `sheets-ui/.../PlayAlong.kt` learns page turns from a recording, follows seeks, and turns pages
  automatically.
- `sheets-ui/.../AudioPanel.kt` and `SheetsPlatform.AudioPlayer` already provide local recording
  playback, position, seeking, looping, speed, pitch, and volume.
- `sheets-ui/.../ControllerHub.kt` already learns MIDI controls, maps them to actions, and supports
  controller macros.
- `sheets-core/.../Remote.kt` and the companion system already provide command/status protocols,
  reconnection patterns, and remote operation.
- `sheets-desktop/.../DesktopMidiInput.kt` already discovers MIDI input devices on desktop.
- `SheetsPlatform` already isolates desktop- and Android-specific capabilities.
- The Windows and Fedora desktop packages already share the same Compose UI and core model.

Arrangement Studio should therefore be a new workspace and domain feature inside InkSheets, not a
separate application and not merely a collection of code copied out of InkSheets.

## Proposed user workflow

### Create or open a project

1. Open an InkSheets song.
2. Choose **Arrangement Studio**.
3. Select the score source:
   - An existing PDF or image part/full score.
   - A YouTube score video.
   - A local reference recording.
   - A combination, such as a PDF score plus a reference video.
4. Create sections manually or derive initial sections from bookmarks and recognized measures.
5. Choose which instrument parts will be recorded.

### Connect the DAW

1. Place the InkSheets bridge device in the Ableton Set.
2. InkSheets discovers the bridge on localhost and shows the Set name and connection state.
3. The bridge reports the available audio and MIDI tracks.
4. Assign each InkSheets part to an Ableton track.
5. Assign each section's score range to an Ableton beat range. The bridge may suggest mappings from
   locators, but the user can correct them.

Track bindings should not depend only on transient Live object IDs. Store a bridge-generated stable
tag where possible and retain the track name/index as reconciliation hints. If a Set changes, show
an explicit repair screen instead of silently recording to the wrong track.

### Record a job

1. Select a part/section cell, or let the queue select the next incomplete cell.
2. InkSheets opens the relevant score page and highlights the bar range.
3. The reference seeks to the section if one is attached.
4. The Ableton bridge selects and arms the target track, unarms the previous target, locates the
   Arrangement, and configures loop and punch boundaries.
5. **Audition** plays configurable lead-in and tail context without recording.
6. **Record** provides a count-in/pre-roll and starts Arrangement recording.
7. At the end, InkSheets offers **Keep**, **Retry**, and **Next**. These actions must also be
   available to learned MIDI controls.
8. A kept take advances the job state. A retry preserves or discards the previous attempt according
   to an explicit preference; it must never erase a take silently.

### Review progress

The matrix shows incomplete and completed work. Selecting a completed cell shows its takes and
notes and can ask Ableton to locate to the relevant material. The project should also be able to
show only incomplete jobs, follow a chosen instrument order, or work across all instruments one
section at a time.

## Proposed data model

These names are provisional. The important part is keeping score positions, external timelines,
DAW bindings, and recording progress distinct.

```kotlin
data class ArrangementProject(
    val id: String,
    val songId: String,
    val title: String,
    val referenceIds: List<String>,
    val sections: List<ArrangementSection>,
    val parts: List<ArrangementPart>,
    val queue: QueuePolicy,
    val dawSet: DawSetBinding?
)

data class ArrangementSection(
    val id: String,
    val label: String,
    val scoreRange: ScoreRange?,
    val referenceRanges: Map<String, TimeRange>,
    val dawRange: BeatRange?,
    val leadInBeats: Double,
    val tailBeats: Double
)

data class ScoreRange(
    val partId: String?,
    val startBar: Int,
    val endBar: Int
)

data class ArrangementPart(
    val id: String,
    val label: String,
    val sourcePartId: String?,
    val instrument: String?,
    val dawTrack: DawTrackBinding?
)

data class RecordingJob(
    val id: String,
    val projectId: String,
    val sectionId: String,
    val partId: String,
    val status: JobStatus,
    val bestTakeId: String?,
    val notes: String?
)

data class TakeRecord(
    val id: String,
    val jobId: String,
    val number: Int,
    val recordedAt: Long,
    val dawReference: DawTakeReference?,
    val disposition: TakeDisposition,
    val rating: Int?,
    val notes: String?
)
```

Projects, jobs, and takes should preferably be separate library-log record kinds. A single large
list on `Song` would make independent edits and cross-device merges harder. The current log's
per-field and merged-collection behavior should be extended deliberately, with compatibility tests
for older libraries and simultaneous workstation/tablet changes.

## Core abstractions

### DAW bridge

Add a DAW-neutral interface in `sheets-core` or at the shared platform boundary:

```kotlin
interface DawBridge {
    val state: DawConnectionState
    fun connect()
    fun disconnect()
    fun requestSnapshot()
    fun selectTrack(track: DawTrackBinding)
    fun armOnly(track: DawTrackBinding)
    fun locate(beat: Double)
    fun setLoop(startBeat: Double, lengthBeats: Double, enabled: Boolean)
    fun setPunch(startBeat: Double, endBeat: Double, enabled: Boolean)
    fun startPlayback()
    fun startRecording()
    fun stop()
}
```

The actual API should be asynchronous and return acknowledgements or failures. A UI command must
not be considered successful merely because bytes were sent. The bridge must report live state so
that InkSheets can distinguish disconnected, ready, playing, counting in, recording, stopped, and
failed states.

Expose it through the platform as an optional capability, for example:

```kotlin
val dawBridge: DawBridge? get() = null
```

Desktop can provide an implementation. Android can remain `null` while controlling a connected
desktop through InkSheets' existing remote system.

### Reference timeline

Do not stretch the existing local-file `AudioPlayer` contract to represent YouTube. Introduce a
separate reference abstraction:

```kotlin
interface ReferenceTimeline {
    val positionMs: Long?
    val durationMs: Long?
    val playing: Boolean
    fun play()
    fun pause()
    fun seek(ms: Long)
    fun setSpeed(speed: Double)
}
```

Implementations may represent a local recording, a browser-hosted YouTube player, or eventually
another video source. Precision and capabilities should be reported honestly; a buffered web video
must not claim sample-accurate seeking.

### Score/DAW position mapping

Keep explicit anchors rather than assuming one constant tempo:

```text
Score bar 1   <-> Live beat 0
Score bar 17  <-> Live beat 64
Score bar 42  <-> Live beat 168
```

Intermediate mappings can be calculated when the music is regular, but anchors split the timeline
where there are repeats, cuts, inserted bars, fermatas, or tempo changes. InkSheets' recognized
measure durations and score-audio alignment can suggest anchors; the user remains able to correct
them.

## Ableton integration strategy

### Preferred approach: Max for Live bridge

A Max for Live device is better suited than a conventional VST because it can use Live's API to
inspect and control tracks, cue points, transport, loop state, punch state, song position, and
recording. A VST should not be expected to control the containing Live Set globally.

The Max device should be thin. It should not own the arrangement plan or reproduce InkSheets UI.
Its responsibilities are:

- Connect to InkSheets over localhost.
- Advertise Live/bridge version and supported capabilities.
- Report Set identity, tracks, cue points, transport, loop, punch, arm, selection, and recording
  state.
- Accept validated commands from InkSheets.
- Acknowledge commands with resulting state or an actionable error.
- Reconnect after either application restarts.
- Refuse destructive or ambiguous operations rather than guessing.

### Transport

Use a small versioned localhost protocol, likely JSON lines over TCP or a WebSocket. Existing remote
code supplies useful patterns for heartbeats, snapshots, reconnection, and status, but DAW messages
should have their own types. Restrict the server to loopback and use a per-project or per-install
token so another local process cannot casually operate recording controls.

Suggested messages include:

```text
hello / capabilities
snapshot-request / snapshot
select-track / arm-track
locate
set-loop / set-punch
play / record / stop
state-changed
command-result / command-error
```

Every state-changing command should carry an ID. InkSheets should wait for the matching result and
show failures, timeouts, or disagreement between requested and actual state.

### Recording behavior

Use Ableton's native Arrangement recording and take lanes. InkSheets should request the setup and
then observe what Live actually did. It should not fabricate a successful `TakeRecord` until the
bridge confirms that recording ran on the intended track and range.

The first bridge version does not need to perform comping. It only needs to make repeated takes
safe, named where possible, and easy to locate later.

## YouTube score-video strategy

### Initial approach: browser companion page

Avoid bundling an entire browser engine into InkSheets at first. The desktop app can run a small
loopback-only page and open it in the user's normal browser. That page embeds the YouTube IFrame
player and communicates with InkSheets over a loopback WebSocket.

This provides:

- Play and pause.
- Seek to a timestamp.
- Supported playback speeds.
- Section start/end handling.
- Current-time and buffering status.
- A usable second-monitor or tiled-window score display on Windows and Fedora.

The page should use the official embedded player. InkSheets should store the video ID/URL and the
user's timestamps, not download the media.

### Manual anchors first

The dependable first workflow is for the player to mark anchors while watching:

```text
Bar 1 = 0:18.2
Letter A / bar 17 = 0:51.0
Letter B / bar 41 = 1:43.6
Coda / bar 89 = 3:36.4
```

The app can interpolate for display and section seeking. YouTube seeks may land near a keyframe and
buffering can vary, so this reference is appropriate for showing the score and rehearsal playback,
not for clocking a tight overdub. Ableton remains the recording clock.

### Later automation

If the user supplies a lawful local reference recording, InkSheets' existing chroma alignment can
propose score timestamps automatically. Automatic extraction of YouTube audio is not required and
should not become a hidden dependency.

## Arrangement Studio UI

Arrangement Studio should be a distinct workspace rather than another crowded widget in the music
shelf. It can reuse the established adaptive workstation layout and leave annotation tools
available.

Suggested regions:

- **Score:** the existing viewer, with the active section visibly but unobtrusively highlighted.
- **Plan:** the part-by-section matrix and queue ordering.
- **Now:** target part, section, score bars, Ableton track, connection, and next action.
- **Transport:** audition, record, stop, keep, retry, previous, and next.
- **Takes:** attempts for the selected cell, best-take selection, rating, and short notes.
- **Mapping:** repair score/reference/DAW anchors and track assignments.

During recording, reduce the interface to the information that matters: target, count-in, recording
state, elapsed passage, and a large stop action. Never let a drawer cover the score merely because a
take began.

## Queue policies

Support a small set of understandable orders:

- **By part:** finish all sections for Trumpet 1, then Trumpet 2, and so on.
- **By section:** record every instrument in the Intro, then every instrument in A.
- **Manual:** the user selects the next cell.
- **Incomplete only:** skip finished cells while retaining attempted/usable ones according to a
  filter.

The queue should never advance silently after a bridge error. When it advances successfully, bring
the new score location into view and show the next target before arming or recording it.

## Controller actions

Extend `RemoteButton`/controller offers with Arrangement Studio actions rather than hard-coding MIDI
notes. Likely actions:

```text
ARRANGEMENT_AUDITION
ARRANGEMENT_RECORD
ARRANGEMENT_STOP
ARRANGEMENT_KEEP
ARRANGEMENT_RETRY
ARRANGEMENT_PREVIOUS
ARRANGEMENT_NEXT
ARRANGEMENT_NEXT_PART
ARRANGEMENT_NEXT_SECTION
```

Macros may combine safe, acknowledged actions, but the current time-delay macro approach is not
sufficient for DAW recording. A recording macro must wait for explicit bridge results instead of
sleeping for an assumed interval.

## Reliability and safety requirements

- Never arm or record on an ambiguously matched track.
- Never mark a job recorded until Ableton confirms the intended recording state.
- Never delete or overwrite a take merely because the user chose Retry.
- Surface disconnection immediately and stop automatic queue advancement.
- Restore or clearly report prior arm, loop, and punch state when leaving Arrangement Studio.
- Keep the project plan crash-safe through the existing log/scratch mechanisms.
- Reconcile Set and track changes explicitly when a project is reopened.
- Store protocol versions and capabilities so older bridge devices fail clearly rather than
  interpreting newer commands incorrectly.
- Keep network control loopback-only unless a later feature deliberately exposes it through the
  authenticated InkSheets companion system.

## Fedora and portability

Ableton does not provide an officially supported Linux build. The architecture should therefore
avoid assuming that the DAW always runs natively on the same platform as InkSheets.

- Native Windows InkSheets can connect directly to Ableton through localhost.
- A Fedora InkSheets build can retain the planning, score, YouTube, MIDI, and generic bridge layers.
- Ableton under Wine may be able to reach a native loopback service, but this must be tested and
  treated as an optional compatibility path.
- A future Linux-native DAW adapter should implement the same `DawBridge` contract without changing
  Arrangement Studio's core model.
- Android can remain a remote score/controller surface for a desktop bridge.

## Implementation phases

### Phase 0: interaction prototype without a DAW

Build the project, section, part, job, and take models plus the matrix UI. Use a fake `DawBridge` to
exercise every state transition and controller action.

Acceptance criteria:

- A song can have an arrangement project.
- Sections can be created from bar ranges.
- Parts can be included and ordered.
- Jobs can be selected, kept, retried, and advanced.
- Progress survives restart and merges safely.
- MIDI controls can operate the workflow against the fake bridge.

### Phase 1: Ableton proof of concept

Build the smallest Max for Live bridge and desktop connection.

Acceptance criteria:

- InkSheets shows connection state and a Live track snapshot.
- A part can be assigned to a track.
- Selecting a section locates Live and sets loop/punch safely.
- Record and stop work from InkSheets and a learned pedal.
- Disconnects and track mismatches block recording with a clear explanation.

Use existing PDF scores and manual bar-to-beat anchors in this phase. Do not make YouTube a
prerequisite for validating the central recording loop.

### Phase 2: complete recording loop

Add count-in/pre-roll handling, audition context, take acknowledgement, job status, notes, ratings,
and queue policies. Test repeated takes and Ableton take lanes thoroughly.

Acceptance criteria:

- The complete Audition -> Record -> Keep/Retry -> Next cycle works without touching the mouse.
- No take is silently destroyed.
- The UI and bridge agree about the armed track and recording state.
- Reopening the project restores mappings or asks for repairs.

### Phase 3: YouTube score reference

Add reference records, the browser companion page, YouTube control, and manual score/video anchors.

Acceptance criteria:

- Pasting a supported URL creates a reference.
- A section can store and edit its timestamps.
- Selecting a job seeks the reference and score together.
- Looping and speed changes work where the player supports them.
- Buffering, unavailable video, and failed seeks are visible rather than mistaken for success.

### Phase 4: assisted mapping

Use OMR timelines, recognized bar numbers, locators, and lawful local recordings to suggest score,
reference, and DAW anchors. All suggestions remain reviewable.

### Phase 5: additional DAWs or richer review

Only after the Ableton workflow is established, consider another DAW adapter, automatic take
labelling/locating, comp-review helpers, or richer score following.

## Testing strategy

### Pure core tests

- Project, section, part, job, and take serialization.
- Queue ordering and advancement.
- Retry/keep state transitions.
- Score-bar to DAW-beat interpolation across multiple anchors.
- Pickups, repeats, cuts, missing ranges, and changing meters.
- Library-log merge behavior for jobs and takes from multiple devices.
- Protocol encoding, version negotiation, acknowledgements, timeouts, and duplicate messages.

### UI tests

- Matrix layout at existing InkSheets audit sizes.
- Keyboard-only, touch, stylus, and foot-controller flows.
- Recording-state UI and large stop target.
- Track-mapping repair and disconnected states.
- Score highlighting without covering notation.

### Bridge tests

- Fake bridge state-machine tests in the ordinary suite.
- A Max test harness that simulates track snapshots and command results.
- Manual tests with a disposable Ableton Set for arming, loops, punch, repeated takes, undo, take
  lanes, Set reload, track rename, track reorder, and bridge restart.
- Windows native first; Fedora/Wine only as an explicitly reported compatibility test.

### Failure cases that must be exercised

- Live closes during count-in or recording.
- InkSheets closes or crashes during a take.
- The assigned track is renamed, removed, reordered, grouped, or duplicated.
- Exclusive Arm preferences differ from expectations.
- A command is received twice after reconnecting.
- YouTube buffers or rejects a seek.
- A section has score bars but no DAW mapping, or the reverse.
- Two devices update different jobs while offline and later sync.

## Likely first implementation files

The exact names can change, but a clean first layout would be:

```text
sheets-core/src/main/kotlin/com/inksheets/core/arrangement/
    ArrangementProject.kt
    ArrangementQueue.kt
    ArrangementMapping.kt
    DawProtocol.kt
    DawBridge.kt

sheets-ui/src/main/kotlin/com/inksheets/ui/
    ArrangementStudio.kt
    ArrangementMatrix.kt
    ArrangementTransport.kt
    ArrangementMappingPanel.kt

sheets-desktop/src/main/kotlin/com/inksheets/desktop/
    DesktopDawBridge.kt
    ReferenceWebServer.kt

integrations/ableton/
    InkSheetsBridge.amxd
    protocol.md
```

Platform-neutral models, mapping, queues, and protocol types belong in `sheets-core`. Shared
responsive screens belong in `sheets-ui`. Socket/process/browser behavior belongs in
`sheets-desktop`. Max-specific assets and their protocol documentation should remain under an
explicit integration directory.

## Decisions to make before production implementation

These choices do not block a fake-bridge prototype, but should be resolved before committing the
persistent format or external protocol:

1. Whether an arrangement project belongs to exactly one song or may span several songs.
2. Whether a section is always a contiguous bar range.
3. How Ableton track identity is persisted and repaired.
4. Whether an attempted take should default to retained or discarded when Retry is pressed.
5. Whether job progress syncs to every device or remains workstation-local. The recommended
   default is synced plan/status with DAW-specific references tolerated as unavailable elsewhere.
6. Whether the first Ableton bridge requires Live Suite/Max for Live or also supports a reduced
   MIDI-only fallback.
7. Whether YouTube controls appear inside Arrangement Studio or in a separate reference window.
8. Whether the first version records whole sections only or allows a smaller punch range inside a
   displayed section.

## Recommended starting point

Start with Phase 0 and a fake bridge. It validates whether the matrix, queue, score highlighting,
and pedal vocabulary actually improve the musician's session before external integration adds
debugging noise. Then build the smallest Max for Live round trip capable of selecting one mapped
track, locating one mapped section, recording one safe take, and returning an acknowledged result.

The first meaningful milestone is:

> With a PDF score open and an Ableton Set connected, select a part/section cell, press one learned
> footswitch to record it with pre-roll, press another to keep or retry it, and advance to the next
> incomplete job without touching the mouse.

If that interaction feels substantially better, the existing InkSheets foundation is strong enough
to carry the rest of the feature.
