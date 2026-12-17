# Commentary Mic --- Product Requirements Document (PRD)

**Version:** 1.1\
**Status:** Draft --- Pending Approval\
**Platform:** Android\
**Minimum OS:** Android 12 (API 31)\
**Product type:** Offline-first live microphone, monitoring, and
recording application

## 1. Product overview

Commentary Mic turns an Android device into a practical live commentary
microphone. A user selects an audio input and an output device, starts a
session using either press-and-hold or toggle interaction, hears the
microphone through the selected output, and independently records the
microphone signal locally.

The experience should feel immediate, predictable, and dependable.
Routing and session behavior must be explicit: the app must not silently
switch to another output or input during an active session.

## 2. Problem statement

For commentary, announcements, small events, rehearsals, and similar
situations, users need a simple way to speak into a phone microphone and
monitor that sound through an external speaker or audio device while
preserving a local recording. Generic recording apps do not provide this
combined live-monitoring workflow with clear device selection and
tactile interaction feedback.

## 3. Product goals

-   Provide live microphone monitoring through a user-selected output.
-   Record microphone audio locally at the best practical quality
    supported by the device.
-   Keep input and output selection independent wherever Android and the
    hardware permit.
-   Offer both press-and-hold and toggle interaction.
-   Minimize latency without promising performance that the device or
    Bluetooth route cannot deliver.
-   Make route loss and recording integrity visible and understandable.
-   Deliver a polished Material Design 3 experience with contextual
    haptics.
-   Work offline without requiring an account or cloud service.

## 4. Non-goals

-   Cloud recording, user accounts, or mandatory network access.
-   Guaranteed low-latency Bluetooth playback across all devices.
-   Guaranteed independent Bluetooth microphone and speaker routing on
    every Android device.
-   Multi-track DAW functionality, advanced editing, or mixing.
-   Automatic switching to an unselected input or output during an
    active session.

## 5. Target users and core use cases

-   Event hosts and commentators using a phone as a microphone.
-   Users connecting a phone to a wired, USB, Bluetooth, or built-in
    speaker.
-   Users who need a local copy of the microphone feed for later review.
-   Users who need tactile confirmation without constantly looking at
    the screen.

## 6. Product decisions

  -----------------------------------------------------------------------
  Area                                Decision
  ----------------------------------- -----------------------------------
  Minimum Android version             Android 12 / API 31

  Microphone input                    Selectable

  Audio output                        All supported/available output
                                      types

  Interaction                         Both press-and-hold and toggle

  Recording quality                   Best practical quality

  Audio processing                    Optional, individually configurable

  Output disconnect                   Continue recording; stop live
                                      playback and do not auto-resume

  Input disconnect                    Stop capture and finalize
                                      recoverable recording

  Screen behavior                     Keep screen awake while an active
                                      session UI is visible

  Haptics                             Contextual haptic feedback,
                                      configurable

  Connectivity                        Offline-first; no account/network
                                      requirement
  -----------------------------------------------------------------------

## 7. User experience and primary flows

### 7.1 First launch and onboarding

1.  Explain that the app captures microphone audio, routes it to a
    selected output, and records locally.
2.  Explain required microphone and notification permissions at the
    point they are needed.
3.  Guide the user to select an input and output.
4.  Let the user choose a recording folder using Android's Storage
    Access Framework.
5.  Explain press-and-hold and toggle modes.
6.  Offer a short route and microphone test before the first live
    session.

### 7.2 Live session

-   Show selected input and output names and their current availability.
-   Show a clear idle/ready state before activation.
-   On activation, start the audio session and provide immediate visual
    and haptic confirmation.
-   Show an active microphone state, elapsed time, recording state, and
    route state.
-   Lock input/output configuration for the duration of the session.
-   On release in hold mode, stop capture/playback and finalize the
    recording.
-   In toggle mode, activation starts the session and the next explicit
    stop action ends it.

### 7.3 Recordings library

-   List recordings with name, date/time, duration, and file size.
-   Support playback, seeking, rename, delete, and share.
-   Show incomplete or failed recordings distinctly.
-   Preserve recording metadata in the local database; audio bytes
    remain in the selected storage location.

### 7.4 Settings

-   Input and output preferences.
-   Interaction mode.
-   Recording folder and quality.
-   Individual processing toggles.
-   Haptic feedback preferences.
-   Theme selection: system, light, dark.
-   Haptics and other accessibility preferences.

## 8. Functional requirements

### FR-01 --- Selectable microphone input

The app shall enumerate available audio inputs and allow the user to
select a supported input, including built-in, wired, USB, and Bluetooth
microphone devices when exposed by Android.

### FR-02 --- Selectable output

The app shall enumerate supported available output types, including
built-in speaker, wired, USB, Bluetooth A2DP, BLE Audio, and Bluetooth
communication output where supported by the OS and hardware.

### FR-03 --- Independent input/output configuration

Input and output shall be configured independently. The app shall not
assume that selecting an output selects a matching microphone. The app
shall verify the actual routed device rather than treating a
preferred-device request as proof of routing.

### FR-04 --- Press-and-hold interaction

The user shall be able to press and hold a prominent microphone control
to activate the session and release it to stop the session. The UI shall
guard against accidental repeated starts and stops.

### FR-05 --- Toggle interaction

The user shall be able to start a session with one tap and stop it with
a subsequent tap. The active state shall remain visually unambiguous.

### FR-06 --- Live microphone monitoring

The app shall capture microphone PCM and play it through the selected
output while the session is active, subject to Android routing and
device capabilities.

### FR-07 --- Local recording

The app shall record the microphone signal independently of the live
playback path. The default target is AAC-LC in an M4A container, 48 kHz
mono where supported, at 192 kbps. Device capability and actual encoder
support must be checked.

### FR-08 --- Recording destination

The user shall select a destination folder through the Storage Access
Framework. The app shall persist URI permissions where supported and
handle revoked or unavailable access gracefully.

### FR-09 --- Recording library

The app shall provide a local recordings library with playback, seeking,
rename, delete, share, and basic metadata.

### FR-10 --- Audio processing controls

The app shall expose individual optional controls for noise suppression,
acoustic echo cancellation, and automatic gain control. Manual gain may
be exposed where supported. A raw/bypass mode shall be available where
technically feasible.

### FR-11 --- Output disconnect behavior

If the selected output disconnects during an active session, the app
shall stop live playback, continue microphone capture and local
recording, show an output-unavailable state, and notify the user. It
shall not automatically switch outputs or resume playback if the
selected output reconnects during that same session.

### FR-12 --- Input disconnect behavior

If the selected input disconnects or becomes unusable, the app shall
stop capture and playback, finalize all recoverable recorded audio,
notify the user, and not silently switch to another microphone.

### FR-13 --- Active-session configuration lock

Input and output changes shall be unavailable during an active session.
Changes shall take effect on the next session.

### FR-14 --- Foreground session service

The app shall use an appropriately declared foreground service for
ongoing microphone capture, with a persistent notification that
communicates session state and provides a stop action. Service startup
must comply with Android's current foreground-service and microphone
permission rules.

### FR-15 --- Screen behavior

The screen shall remain awake while an active session is displayed in
the foreground. The app shall not hold a permanent screen wake lock
merely to keep the screen awake after it moves to the background.

### FR-16 --- Material Design 3 interface

The app shall follow Material Design 3, support dynamic color where
available, respect system/light/dark theme selection, and provide
accessible touch targets, typography, contrast, loading states, empty
states, error states, and clear audio status indicators.

### FR-17 --- Audio status and diagnostics

The app shall communicate input/output availability, actual route,
session state, recording state, interruptions, underruns, queue
overflow, and recoverable failures in a user-understandable way.
Advanced diagnostics may expose more technical detail.

### FR-018 --- Contextual haptic feedback

The app shall provide tactile feedback for meaningful microphone and
recording interactions. Haptic patterns shall be semantic, brief,
configurable, and respectful of device capabilities and system settings.

Required semantic events: - Microphone activated. - Microphone
deactivated. - Toggle activated. - Toggle deactivated. - Output
disconnected. - Input disconnected. - Recording saved. - Invalid
operation.

Haptics shall not run inside real-time audio callbacks. They shall be
dispatched by the application/session event layer.

## 9. Haptic UX specification

  Event                  Intended feedback
  ---------------------- -----------------------------
  Microphone activated   Short, crisp confirmation
  Microphone released    Distinct short confirmation
  Toggle activated       Firm confirmation
  Toggle deactivated     Light confirmation
  Output disconnected    Double-pulse warning
  Input disconnected     Strong warning
  Recording saved        Subtle success pattern
  Invalid operation      Short rejection feedback

Design principles: - No continuous vibration while the user is
speaking. - Activation should feel immediate and confident, like a
physical microphone talk switch. - Warning patterns must be
distinguishable from normal activation feedback. - Avoid excessive
vibration during repeated interactions. - Respect system haptic settings
and device capabilities. - Provide independent settings for master
haptics, activation, deactivation, warnings, and recording completion.

## 10. Non-functional requirements

### NFR-01 --- Latency

Minimize capture-to-output latency. Wired/USB local routes should target
under 30 ms where hardware and Android audio policy permit. This is a
target, not a guarantee. Bluetooth latency must be measured and reported
rather than promised.

### NFR-02 --- Responsiveness

The audio callback must not perform blocking I/O, encoding, network
operations, UI work, or unpredictable allocation.

### NFR-03 --- Recording integrity

Recording queue overflow or encoder failure must be detected and
surfaced. The app must not silently claim a successful complete
recording when audio was dropped.

### NFR-04 --- Reliability

Support a 30-minute continuous-session test without unexplained audio
loss, deadlocks, or UI freezes.

### NFR-05 --- Startup

Target session initialization under 250 ms on validated hardware,
excluding unavoidable device/route setup delays.

### NFR-06 --- Finalization

Target typical recording finalization under 2 seconds, subject to
encoder and storage provider behavior.

### NFR-07 --- Accessibility

Support system font scaling, accessible labels, sufficient contrast,
touch targets, and non-haptic visual/audio status communication.

### NFR-08 --- Privacy

Audio shall remain local unless the user explicitly shares or exports
it. No network permission should be required for core functionality.

### NFR-09 --- Compatibility

Validate on real devices and multiple Android audio implementations.
Runtime device IDs shall not be treated as permanent hardware
identifiers.

### NFR-10 --- Haptic responsiveness

Haptic feedback for direct user actions should be dispatched promptly
and must not block or destabilize the audio session.

## 11. Session behavior and edge cases

-   Output loss: stop playback only; keep capture and recording alive;
    no automatic fallback or same-session playback resume.
-   Input loss: stop capture and playback; finalize recoverable audio;
    no automatic fallback.
-   Audio focus/interruption: define and test behavior for calls,
    assistant activation, alarms, and other audio clients in the
    detailed design.
-   Permission revoked: stop safely and explain the required permission.
-   Storage unavailable: preserve recoverable data where possible and
    clearly report recording failure.
-   App process/service failure: detect incomplete recordings on next
    launch and present recovery status.
-   Device route changes: verify actual routing and never imply a route
    is active unless confirmed.

## 12. MVP acceptance criteria

-   User can enumerate and select an available input and output.
-   Input and output selections remain independent where the platform
    permits.
-   User can run both hold-to-talk and toggle sessions.
-   Microphone audio is monitored through the selected output.
-   Recording is created independently from the playback stream.
-   Output disconnect stops playback but recording continues.
-   Input disconnect safely stops capture and finalizes recoverable
    audio.
-   Active-session routing controls are locked.
-   Recording can be played back from the library.
-   Haptic patterns are triggered for the specified semantic events and
    can be disabled/configured.
-   The UI follows Material Design 3 and includes empty, loading,
    active, unavailable, error, and completion states.

## 13. Risks and constraints

  -----------------------------------------------------------------------
  Risk                    Severity                Mitigation
  ----------------------- ----------------------- -----------------------
  Independent Bluetooth   Critical                Phase 0 hardware
  input/output routing is                         feasibility testing;
  not universally                                 clearly report
  supported                                       unsupported
                                                  combinations

  Bluetooth buffering     High                    Measure per route;
  adds latency                                    communicate limitations

  Android audio policy    Critical                Verify actual route and
  may reroute streams                             listen for route
                                                  changes

  AEC/NS/AGC behavior     High                    Capability checks and
  varies by device                                device testing

  Recording queue         Critical                Bounded queues,
  overflow                                        metrics, explicit
                                                  integrity failure

  Foreground-service      High                    Follow target-SDK and
  restrictions                                    OS rules; start from
                                                  eligible visible
                                                  interaction

  SAF provider may fail   High                    Test providers; design
  during finalization                             recovery and
                                                  temporary-file strategy

  OEM audio HAL           High                    Maintain a real-device
  differences                                     test matrix

  Haptic hardware varies  Medium                  Capability-aware
                                                  patterns and visual
                                                  equivalents
  -----------------------------------------------------------------------

## 14. Delivery roadmap

1.  **Phase 0 --- Audio feasibility:** enumerate devices, select routes,
    capture/play simultaneously, measure latency, test disconnects,
    USB/Bluetooth combinations, and processing effects.
2.  **Phase 1 --- Native audio engine:** implement Oboe/AAudio
    capture/playback, routing verification, PCM fan-out, queue metrics,
    and encoder pipeline.
3.  **Phase 2 --- Android integration:** foreground service,
    permissions, SAF, Room, DataStore, notifications, and lifecycle.
4.  **Phase 3 --- UX:** onboarding, live screen, device selection,
    recordings, settings, Material 3 polish, and haptics.
5.  **Phase 4 --- Reliability:** stress tests, device matrix, recovery,
    diagnostics, accessibility, and performance tuning.
6.  **Phase 5 --- Release preparation:** privacy review, Play policy
    review, target SDK compliance, QA, and release documentation.

## 15. Open decisions for detailed design

-   Exact audio usage/content type and audio-focus policy.
-   Whether the selected storage provider supports the chosen
    encoder/muxer write strategy reliably.
-   Precise interruption behavior for calls, alarms, and competing audio
    clients.
-   Device-specific route support and measured latency thresholds.
-   Exact haptic waveform/duration mapping after testing on physical
    devices.
