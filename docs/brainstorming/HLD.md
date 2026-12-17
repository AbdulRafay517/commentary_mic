# Commentary Mic --- High-Level Design (HLD)

**Version:** 1.1\
**Status:** Draft --- Pending Approval\
**Platform:** Android 12+ (API 31+)\
**Architecture style:** Native Android, modular Clean Architecture,
offline-first

## 1. Purpose

This document describes the proposed system architecture for Commentary
Mic. It translates the PRD into major components, responsibilities, data
flow, lifecycle behavior, and technical constraints. It is a high-level
design, not a validated low-level implementation specification. Audio
routing and latency assumptions must be validated in Phase 0 on real
hardware.

## 2. Architecture overview

![Commentary Mic high-level
architecture](images/high-level-architecture.svg)

### 2.1 Technology choices

  -----------------------------------------------------------------------
  Concern                             Proposed technology
  ----------------------------------- -----------------------------------
  Language                            Kotlin for Android; C++ for
                                      real-time audio engine

  UI                                  Jetpack Compose + Material Design 3

  Audio engine                        Oboe over AAudio where available

  Native boundary                     JNI

  Recording encoder                   Android MediaCodec AAC-LC

  Container                           M4A

  Metadata                            Room

  Preferences                         DataStore

  Dependency injection                Hilt

  Async app work                      Kotlin Coroutines + Flow

  Folder selection                    Storage Access Framework

  Ongoing session                     Foreground service

  Haptics                             VibratorManager / VibrationEffect
                                      and platform haptic feedback APIs

  Build                               Gradle, Android NDK, CMake
  -----------------------------------------------------------------------

## 3. Module boundaries

Suggested project modules/packages:

``` text
app/
  presentation/
    onboarding/
    home/
    live/
    devices/
    recordings/
    playback/
    settings/
    diagnostics/
  domain/
    session/
    devices/
    recording/
    processing/
    haptics/
    settings/
  data/
    database/
    preferences/
    recording/
    devices/
  audio/
    service/
    native/
    routing/
    processing/
    recording/
  platform/
    permissions/
    notifications/
    storage/
    haptics/
```

### 3.1 Presentation layer

Responsible for screens, UI state, accessibility, user actions, and
visual feedback. It must not own audio callbacks or perform real-time
work.

### 3.2 Domain/application layer

Coordinates use cases and session policy: - `SessionCoordinator` -
`AudioDeviceManager` - `RecordingManager` - `AudioProcessingManager` -
`HapticManager` - `SettingsManager` - `PlaybackManager` -
`PermissionManager`

### 3.3 Audio execution layer

-   `AudioForegroundService`: lifecycle owner for ongoing
    capture/playback.
-   `AudioEngine`: native engine facade.
-   `AudioInput`: capture stream.
-   `AudioOutput`: playback stream.
-   `AudioRouter`: preferred-device requests and actual-route
    verification.
-   `AudioProcessor`: optional processing.
-   `PcmDistributor`: fans captured PCM into independent bounded queues.
-   `AudioRecorder`: worker-side encoder and muxer orchestration.
-   `AudioDiagnostics`: underrun, overflow, route, and timing metrics.

### 3.4 Data layer

-   Room stores recording/session metadata.
-   DataStore stores user preferences.
-   SAF URI permissions and document URIs represent user-selected
    storage.
-   Audio bytes are stored as files, not in Room.

### 3.5 Platform integration

Wrap Android APIs for AudioManager, AudioDeviceInfo, audio focus,
Bluetooth/USB device changes, notifications, foreground-service
lifecycle, MediaCodec, SAF, and vibration/haptic feedback.

## 4. Audio pipeline

![Independent playback and recording
pipeline](images/audio-pipeline.svg)

### 4.1 Independent stream model

Capture, playback, and recording are independent consumers of microphone
PCM. Captured PCM is distributed to two bounded queues: 1. Playback
queue consumed by the output callback. 2. Recording queue consumed by an
encoder worker.

The recording path must not depend on playback success. An output
disconnect must therefore not stop the recording consumer.

### 4.2 Real-time callback constraints

The capture callback must: - Copy or publish PCM into preallocated
bounded queues. - Avoid file I/O, MediaCodec calls, network work, UI
updates, blocking locks, and heavy allocations. - Record lightweight
timing/overflow counters. - Return promptly.

The playback callback must: - Consume available PCM without blocking. -
Fill missing frames safely on underrun. - Avoid allocations and blocking
work. - Track underruns.

The recording worker must: - Drain its queue. - Perform any required
sample-rate/channel conversion outside the capture callback. - Feed
MediaCodec. - Mux encoded output into M4A. - Handle storage errors and
finalization.

### 4.3 Queue strategy

Use separate preallocated single-producer/single-consumer ring buffers
where the ownership model permits: - Capture callback is producer for
both queues. - Playback callback is consumer for playback queue. -
Recording worker is consumer for recording queue.

Capacity must be tuned from measured callback sizes, sample rate,
scheduler jitter, and acceptable buffering. Do not choose an aggressive
fixed size without measurements. Queue overflow on the recording path is
a recording-integrity failure and must be surfaced; playback underrun is
a monitoring quality issue and should be counted separately.

## 5. Device discovery and routing

### 5.1 Discovery

Use Android audio-device enumeration and device callbacks to present
available input/output devices. Device labels should be understandable,
with type details available in diagnostics.

### 5.2 Preferred route versus actual route

A preferred-device request is not proof that Android routed the stream
to that device. The app must inspect the routed device and subscribe to
routing changes. A session may enter ACTIVE only after the required
streams are opened and route state is validated to the extent the
platform exposes it.

### 5.3 Independent routing constraint

Some Android communication-device APIs select an output and its
associated input together. Such APIs must not be treated as universal
independent-routing controls. The implementation should use
stream-specific routing where supported and explicitly handle
combinations that Android's audio policy does not permit.

### 5.4 Device identity

Runtime device IDs can change across reconnects and boots. Store
descriptive snapshots and preferences carefully; do not assume a runtime
ID is a stable hardware identity.

## 6. Session lifecycle and state machine

``` mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> PREPARING: Start requested
    PREPARING --> ACTIVE: Streams opened and route validated
    PREPARING --> FAILED: Setup failed
    ACTIVE --> OUTPUT_LOST: Selected output disconnected
    OUTPUT_LOST --> STOPPING: User stops/releases
    ACTIVE --> STOPPING: User stops/releases
    ACTIVE --> INPUT_LOST: Selected input disconnected
    INPUT_LOST --> FINALIZING: Stop capture and preserve recoverable audio
    STOPPING --> FINALIZING: Stop streams
    FINALIZING --> COMPLETED: Recording finalized
    FINALIZING --> FAILED: Finalization failed
    COMPLETED --> IDLE
    FAILED --> IDLE
```

### 6.1 Output-loss policy

On selected output disconnect: 1. Stop or close live playback safely. 2.
Keep capture running. 3. Keep the recording queue and encoder worker
running. 4. Enter `OUTPUT_LOST`. 5. Show an output-unavailable status
and issue warning haptic/notification. 6. Do not select a fallback
output. 7. Do not resume playback automatically if the selected device
reconnects during the same session. 8. User stop/release ends the
session and finalizes the recording.

### 6.2 Input-loss policy

On selected input disconnect or unrecoverable capture failure: 1. Stop
capture. 2. Stop playback. 3. Drain and finalize recoverable queued
recording data. 4. Mark any data loss or incomplete status accurately.
5. Notify the user. 6. Do not switch to another input automatically.

### 6.3 Other interruptions

Calls, alarms, audio focus loss, assistant activation, and competing
audio clients require explicit policy and device testing. The
implementation must not silently resume in a way that surprises the
user. The LLD should define each interruption transition.

## 7. Recording design

### 7.1 Encoding profile

Default target: - AAC-LC. - M4A container. - 48 kHz mono where
supported. - 192 kbps target bitrate.

The app must query encoder capabilities and handle unsupported
configurations. The microphone recording source is the captured
microphone signal, not the speaker output.

### 7.2 Recording lifecycle

1.  Create a recording/session metadata entry in a preparing state.
2.  Prepare the output destination and encoder.
3.  Start consuming PCM from the recording queue.
4.  Encode and mux on a worker thread.
5.  On stop, stop accepting new PCM and drain queued data.
6.  Signal end-of-stream, drain encoder output, and finalize the
    container.
7.  Commit the resulting file and update metadata.
8.  Publish it to the recordings library only when its finalization
    status is known.

### 7.3 Storage strategy

SAF providers vary. Direct muxing to a document-provider file descriptor
may be viable for some providers but must be tested. An app-private
temporary file followed by copy/export may improve encoder compatibility
but introduces copy time and storage requirements. Phase 0/LLD must
choose a strategy based on provider tests, available disk space, crash
recovery, and file finalization guarantees.

### 7.4 Recovery

On next launch, inspect recordings left in preparing/in-progress states.
Mark them incomplete or recoverable; do not display them as successful
completed recordings unless the container is valid and playable.

## 8. Haptics design

### 8.1 Component

A platform-independent domain-facing `HapticManager` maps semantic
events to platform haptic effects. Platform implementation uses Android
haptic feedback APIs and vibrator capabilities, including amplitude
control where available.

``` kotlin
enum class HapticEvent {
    MICROPHONE_ACTIVATED,
    MICROPHONE_DEACTIVATED,
    TOGGLE_ACTIVATED,
    TOGGLE_DEACTIVATED,
    OUTPUT_DISCONNECTED,
    INPUT_DISCONNECTED,
    RECORDING_SAVED,
    INVALID_OPERATION
}
```

### 8.2 Dispatch rules

-   Haptics are triggered from the UI/application/session event layer.
-   Never invoke vibration APIs from native audio callbacks.
-   Haptic execution must not block session start/stop or encoder work.
-   Respect global system haptic settings where possible.
-   Check hardware capabilities and degrade gracefully.
-   Provide visual state changes so haptics are never the only signal.

### 8.3 Settings

Persist independent preferences: - Master haptics enabled. - Activation
feedback enabled. - Deactivation feedback enabled. - Warning feedback
enabled. - Recording completion feedback enabled.

### 8.4 Initial pattern intent

  Semantic event            Pattern intent
  ------------------------- -----------------------------
  Microphone activation     Short, crisp
  Microphone deactivation   Distinct short confirmation
  Toggle activation         Firm
  Toggle deactivation       Light
  Output disconnected       Double-pulse warning
  Input disconnected        Strong warning
  Recording saved           Subtle success
  Invalid operation         Short rejection

Exact timings/amplitudes should be tuned on physical devices rather than
hardcoded as universal perceptual equivalents.

## 9. Android service and lifecycle

The foreground service owns the active audio session so capture can
continue when the UI is not foregrounded, subject to Android platform
rules and permissions. The app must start the microphone foreground
service from an eligible user-visible interaction and declare the
appropriate service type and permissions for its target SDK.

The persistent notification should show: - Active/inactive session
state. - Elapsed duration. - Selected input/output summary. -
Output-lost or warning state. - Stop action.

Screen-on behavior is scoped to the visible active-session UI. Do not
hold a permanent screen wake lock to keep the display awake in the
background.

## 10. Data model

### Recording

  Field           Purpose
  --------------- -----------------------------------------------------
  id              Stable app-generated identifier
  displayName     User-visible recording name
  fileUri         SAF/document URI
  durationMs      Duration
  fileSizeBytes   File size
  createdAt       Creation timestamp
  sampleRate      Actual encoded sample rate
  channels        Actual channel count
  codec           Actual codec
  bitrate         Target/actual bitrate where known
  status          Preparing, recording, completed, incomplete, failed

### AudioSession

  Field                  Purpose
  ---------------------- -------------------------------------
  id                     Session identifier
  startedAt / endedAt    Session timestamps
  inputDeviceSnapshot    Device description at session start
  outputDeviceSnapshot   Device description at session start
  interactionMode        Hold or toggle
  sessionStatus          Final state
  outputLostAt           Optional timestamp
  recordingId            Related recording

### DevicePreference

  Field                   Purpose
  ----------------------- ---------------------
  id                      Preference key
  deviceType              Android device type
  deviceName              Descriptive name
  preferredRole           Input or output
  lastKnownAvailability   Last observed state

### AppSettings

Includes interaction mode, recording directory URI, recording bitrate,
individual processing toggles, screen-awake preference, haptics master
and per-event preferences, haptics enabled, and theme mode.

## 11. Permissions and privacy

Expected permissions depend on target SDK and feature implementation: -
Microphone permission. - Foreground-service permissions and microphone
service type declarations as required by target SDK. - Notification
permission where required by OS version and app behavior. - SAF
user-granted URI access for the chosen recording directory.

Do not request broad storage access when SAF is sufficient. Core capture
and recording should not require network access. Explain microphone use
clearly.

## 12. Error handling and observability

Expose structured internal events for: - Device added/removed. -
Preferred route request. - Actual routed device changed. - Stream
open/start/stop failure. - Playback underrun. - Recording queue
overflow. - Encoder/muxer failure. - Storage permission loss. - Audio
focus/interruption. - Haptic capability/dispatch fallback.

User-facing messages should describe what happened and what continues.
Diagnostics may include device type, sample rate, buffer size, route
state, latency estimates, and counters.

## 13. Performance strategy

-   Use Oboe low-latency mode where appropriate and supported.
-   Prefer callback-driven streams.
-   Avoid blocking and allocation in callbacks.
-   Tune buffer size from measurements.
-   Use 48 kHz where practical, with conversion outside callbacks if
    required.
-   Measure Bluetooth latency per route; do not promise a universal
    threshold.
-   Keep UI state updates off audio callback threads.
-   Profile on physical hardware and across OEM audio implementations.

## 14. Test strategy

### Phase 0 hardware matrix

Initial validation device: Google Pixel 6 running the user's Android 17
stock-based environment. Treat it as a test device, not proof of general
Android compatibility.

Test combinations: - Built-in mic → built-in speaker. - Built-in mic →
Bluetooth A2DP speaker. - Built-in mic → wired output. - USB mic →
Bluetooth speaker. - USB mic → USB output. - Bluetooth mic → phone
speaker.

For each combination, record: - Whether input/output enumeration
works. - Whether independent routing is actually achieved. - Actual
routed device. - Capture-to-output latency distribution. - Playback
underruns. - Recording queue overflows. - Output disconnect/reconnect
behavior. - Input disconnect behavior. - Recording file validity and
duration. - Processing effect availability and behavior. - Haptic
pattern delivery and system-setting behavior.

### Reliability tests

-   30-minute continuous session.
-   Rapid hold/release cycles.
-   Toggle start/stop cycles.
-   Output disconnect during recording.
-   Input disconnect during recording.
-   Storage provider unavailable or permission revoked.
-   Process/service interruption and incomplete-file recovery.
-   Audio focus loss and restoration.
-   Theme/font scaling/accessibility.
-   Haptics disabled, unavailable, or amplitude control unsupported.

## 15. Risks and mitigations

  -----------------------------------------------------------------------
  Risk                                Mitigation
  ----------------------------------- -----------------------------------
  Independent routing unavailable for Validate early; present
  some combinations                   compatibility state; never
                                      misrepresent route

  Bluetooth latency                   Measure and communicate
                                      route-specific results

  OS route changes                    Listen to route callbacks and
                                      verify actual route

  Recording queue overflow            Separate queue, metrics, explicit
                                      integrity failure

  Encoder/storage incompatibility     Prototype SAF strategies; recovery
                                      path

  FGS policy changes                  Verify current target-SDK
                                      requirements before release

  OEM audio behavior                  Expand device test matrix

  Haptic variation                    Capability-aware mapping and visual
                                      equivalents
  -----------------------------------------------------------------------

## 16. Phase 0 exit criteria

Do not treat the architecture as validated until the prototype
demonstrates: - Successful input/output enumeration on the test
device. - Measured route behavior for the priority combinations. -
Simultaneous capture and playback. - Independent recording that survives
output loss. - Explicit detection of input/output disconnects. - Valid
M4A finalization. - No recording queue overflow under the agreed stress
test. - A measured latency report for each tested route. - A documented
list of unsupported or unreliable route combinations.

## 17. Detailed design handoff

The LLD should specify: - Exact native stream configuration and callback
ownership. - PCM format, channel layout, conversion, and queue sizing. -
Ring-buffer memory model and overflow/underrun policy. - JNI API and
thread lifecycle. - Session state transitions for audio focus and OS
interruptions. - Route-selection algorithm and validation behavior. -
Encoder/muxer and SAF write strategy. - Crash recovery and metadata
transaction rules. - Haptic pattern mapping and preference semantics. -
Testable acceptance thresholds based on Phase 0 measurements.
