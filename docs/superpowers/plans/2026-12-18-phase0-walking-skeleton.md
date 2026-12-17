# Commentary Mic — Phase 0 Walking Skeleton Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship a minimal, real Android app that answers every HLD §16 Phase 0 exit criterion on the Pixel 6. It lists devices, picks an input and an output independently, monitors the mic live through Oboe, writes an independent AAC/M4A recording, enforces the output-loss and input-loss policies, and logs a per-session route report.

**Architecture:** There is one Gradle `app` module with Kotlin and Compose on top and a C++ Oboe engine underneath, joined by JNI. The engine opens **two independent callback streams**. The input callback fans PCM out into two preallocated SPSC rings: one for playback, one for recording. The output callback drains the playback ring. A Kotlin worker thread drains the recording ring over JNI into MediaCodec and MediaMuxer. A pure Kotlin reducer owns session state. A controller wires the engine, the worker, the device callbacks and the reducer together.

**Tech Stack:** Kotlin, Jetpack Compose + Material 3, C++17, Oboe 1.11.2 (prefab), Android NDK 30.0.16248370, CMake 3.30.4, AGP 9.5.x, compileSdk/targetSdk 36, minSdk 31, MediaCodec/MediaMuxer/MediaExtractor, JUnit4, AndroidX test + Compose UI test.

**Spec:** `docs/brainstorming/PRD.md` (v1.1) and `docs/brainstorming/HLD.md` (v1.1). This plan covers PRD §14 Phase 0 and the HLD §14 hardware matrix and §16 exit criteria. The other phases each get their own plan once this one's report exists.

## Global Constraints

- Application ID / namespace: `com.commentarymic.app`. Min SDK 31, target/compile SDK 36.
- Oboe `com.google.oboe:oboe:1.11.2` via prefab (`buildFeatures { prefab = true }`).
- Do **not** use `oboe::FullDuplexStream`. It drives input from the output callback, so losing the output would stop capture, which violates FR-11.
- Capture format: float, mono, 48 000 Hz requested on both streams, `SampleRateConversionQuality::Medium` so both streams run at 48 kHz. `PerformanceMode::LowLatency`, `SharingMode::Exclusive` (Oboe falls back to Shared on its own).
- Real-time callbacks: no allocation, no locks, no logging, no JNI, no file I/O (NFR-02, HLD §4.2). Counters are `std::atomic` with relaxed ordering.
- Recording target: AAC-LC, M4A, 48 kHz mono, 192 kbps. Clamp the bitrate to the encoder's reported `bitrateRange` and record the actual value (FR-07).
- No automatic fallback: never reopen an output after output loss, and never switch inputs (FR-11, FR-12, HLD §6.1–6.2).
- A recording with overflow frames > 0 or that ended by input loss is **never** reported as COMPLETED (NFR-03).
- No network permission. Only `RECORD_AUDIO` is requested at runtime.
- Phase 0 storage: `context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)/recordings/cm-yyyyMMdd-HHmmss.m4a`. The route report goes to `getExternalFilesDir(null)/route-report.jsonl`. Both can be pulled with `adb pull` without `run-as`.
- The device runs over Tailscale ADB at `100.90.141.73:5555`. If ADB is off, enable it with `ssh pixel-6 "su -c 'setprop service.adb.tcp.port 5555; start adbd'"`. The host currently shows **unauthorized**, so accept the RSA prompt on the phone once. Drive the device through the T3 device tools (`device_list` → `device_open`), per the harness rules.
- Per user CLAUDE.md: SonarQube `analyze_code_snippet` baseline before and re-analysis after on every changed file, with zero new issues; surgical edits only; Context7 lookups before using any library API not already in this plan.
- **Deferred to later plans (YAGNI for Phase 0):** Hilt, Room, DataStore, SAF folder picker, foreground service and notification, onboarding, haptics, theme picker, rename/delete/share. Phase 0 keeps the screen on with `FLAG_KEEP_SCREEN_ON` and only records while the app is visible.

## Review Focus

1. **Clock drift between input and output devices** (worst on Bluetooth): over a 30-minute session the playback ring slowly fills, so latency creeps up, or it drains and underruns constantly. Expected: latency stays bounded and trimmed frames are counted, not silent. → Task 2 trim-policy test.
2. **Requested device ≠ actually routed device** (Android audio policy reroutes): expected session FAILED with a "route mismatch" reason, never ACTIVE showing the requested name. → Task 7 `verifyRoute` tests.
3. **Very fast hold/release** (release before PREPARING finishes, or a zero-length recording): expected no crash, no orphan or corrupt file, and a FAILED "too short" result. → Task 3 reducer test (Stop during PREPARING) and Task 6 zero-frame recorder test.
4. **Selected output reconnects in the same session:** expected the session stays OUTPUT_LOST and playback does not resume. → Task 3 reducer test and Task 7 `lossEvents` test.
5. **Recording ring overflow or input loss:** expected INCOMPLETE, never COMPLETED. → Task 6 `recordingStatus` tests.

---

## File Structure

```
settings.gradle.kts, build.gradle.kts, gradle/libs.versions.toml, gradlew(+wrapper), .gitignore
app/build.gradle.kts
app/src/main/AndroidManifest.xml
app/src/main/cpp/
  CMakeLists.txt
  SpscRingBuffer.h          # lock-free float ring, trim policy (Task 2)
  AudioEngine.h/.cpp        # two Oboe streams, fan-out, counters, error callbacks (Task 5)
  jni_bridge.cpp            # JNI surface (Tasks 1, 5)
  test/ring_buffer_test.cpp # host-compiled assert test (Task 2)
app/src/main/java/com/commentarymic/app/
  MainActivity.kt                    # permission, keep-screen-on, hosts screen (Tasks 1, 8)
  audio/NativeEngine.kt              # JNI externals + EngineStats (Tasks 1, 5)
  audio/AudioDevices.kt              # enumeration, labels, device-change Flow (Task 4)
  session/Session.kt                 # SessionState, SessionEvent, reduce() (Task 3)
  session/SessionController.kt       # orchestration, verifyRoute, lossEvents (Task 7)
  recording/Pcm.kt                   # floatToPcm16 (Task 6)
  recording/AacRecorder.kt           # MediaCodec+MediaMuxer, probeM4a, recordingStatus (Task 6)
  recording/RecordingLoop.kt         # drain loop (Task 7)
  diagnostics/RouteReport.kt         # JSONL append (Task 7)
  ui/Phase0Screen.kt                 # stateless Compose screen (Task 8)
app/src/test/java/com/commentarymic/app/...        # JVM tests
app/src/androidTest/java/com/commentarymic/app/... # device tests
docs/phase0/route-report.md                         # hardware matrix results (Task 9)
```

---

### Task 1: Project scaffold that builds, installs and calls native code

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `gradle/wrapper/*`, `gradlew`, `.gitignore`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/cpp/CMakeLists.txt`, `app/src/main/cpp/jni_bridge.cpp`, `app/src/main/java/com/commentarymic/app/MainActivity.kt`, `app/src/main/java/com/commentarymic/app/audio/NativeEngine.kt`
- Test: `app/src/androidTest/java/com/commentarymic/app/NativeLoadTest.kt`

**Interfaces:**
- Produces: `object NativeEngine { init { System.loadLibrary("commentarymic") }; external fun nativeOboeVersion(): String }` and the native library target name `commentarymic`, which links `oboe::oboe`, `log` and `android`.

- [ ] **Step 1: Install the toolchain.** `~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager "ndk;30.0.16248370" "cmake;3.30.4"`. Gradle isn't installed, so download the latest stable Gradle distribution compatible with AGP 9.5.x into the scratchpad and run `gradle wrapper` once at the repo root. Write `local.properties` with `sdk.dir=/home/rafay/Android/Sdk` (gitignored). Before choosing versions, check with Context7 whether AGP 9.x's built-in Kotlin support needs the separate `org.jetbrains.kotlin.android` plugin, and which Compose compiler plugin it needs.
- [ ] **Step 2: Write the Gradle files.** Use a version catalog with Oboe 1.11.2, the latest stable Compose BOM, material3, activity-compose, lifecycle-runtime-compose, junit 4, androidx.test runner/rules/ext-junit and compose ui-test-junit4. In `app/build.gradle.kts`: namespace and applicationId `com.commentarymic.app`, `ndkVersion = "30.0.16248370"`, `externalNativeBuild.cmake { path = "src/main/cpp/CMakeLists.txt"; version = "3.30.4" }`, `buildFeatures { compose = true; prefab = true }`, `abiFilters += "arm64-v8a"` (Pixel 6 only, which keeps builds fast). CMake: `find_package(oboe REQUIRED CONFIG)`, C++17, `add_library(commentarymic SHARED jni_bridge.cpp)`.
- [ ] **Step 3: `.gitignore`.** Ignore `.gradle/`, `build/`, `local.properties`, `.cxx/`, `*.iml`, `.idea/` and `*:Zone.Identifier`.
- [ ] **Step 4: Write the failing device test.** `NativeLoadTest.oboeVersionIsReported`: `assertTrue(NativeEngine.nativeOboeVersion().startsWith("1.11"))`.
- [ ] **Step 5: Implement.** In `jni_bridge.cpp`, `Java_com_commentarymic_app_audio_NativeEngine_nativeOboeVersion` returns `oboe::getVersionText()`. `MainActivity` shows an M3 `Text("Commentary Mic — Oboe ${NativeEngine.nativeOboeVersion()}")`. The manifest declares `RECORD_AUDIO` and nothing else.
- [ ] **Step 6: Verify.** `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL. Connect the device (T3 `device_list`/`device_open`, after the one-time RSA accept). `./gradlew :app:connectedDebugAndroidTest --tests '*NativeLoadTest*'` → PASS. The screen shows the Oboe version.
- [ ] **Step 7: Commit.** `git add` the scaffold plus `docs/` (the brainstorm docs and this plan, without the `Zone.Identifier` files). Message: `chore: scaffold Android app with Compose and Oboe JNI`.

---

### Task 2: Lock-free SPSC float ring with playback trim policy

**Files:**
- Create: `app/src/main/cpp/SpscRingBuffer.h`
- Test: `app/src/main/cpp/test/ring_buffer_test.cpp` (host g++, plain `assert`, no framework)

**Interfaces:**
- Produces (header-only, no Oboe or Android includes so it compiles on the host):
  ```cpp
  class SpscRingBuffer {
   public:
    explicit SpscRingBuffer(int32_t capacityFrames);   // allocates once, here only
    int32_t write(const float* src, int32_t frames);    // producer; returns frames written (rest = overflow)
    int32_t read(float* dst, int32_t frames);           // consumer; returns frames read
    int32_t available() const;                          // frames readable
    int32_t discard(int32_t frames);                    // consumer-side drop; returns frames dropped
    int32_t capacity() const;
  };
  ```
  Mono only (1 float per frame). Use `std::atomic<int64_t>` write/read indices: acquire/release on the index the other side reads, relaxed on your own.

- [ ] **Step 1: Write the failing tests** in `ring_buffer_test.cpp`, `main()` calling each:
  - `writeThenReadRoundTrips`: cap 8, write `{1,2,3}`, read 3 → `{1,2,3}`, `available()==0`.
  - `overflowReturnsShortCount`: cap 4, write 6 frames → returns 4, `available()==4`.
  - `wrapsAround`: cap 4, write 3, read 3, write 3, read 3 → values preserved in order.
  - `readWhenEmptyReturnsZero`: read 5 on empty → 0.
  - `discardDropsOldest`: cap 8, write `{1..6}`, `discard(4)` → 4, read 2 → `{5,6}`.
  - `concurrentProducerConsumer`: one thread writes 1 000 000 incrementing floats in 64-frame chunks (retrying the remainder), another reads. The consumer sees a strictly increasing sequence with no gaps.
- [ ] **Step 2: Run and see it fail.** `g++ -std=c++17 -O2 -pthread -I app/src/main/cpp app/src/main/cpp/test/ring_buffer_test.cpp -o /tmp/claude-1000/rb && /tmp/claude-1000/rb` → compile error (header missing).
- [ ] **Step 3: Implement `SpscRingBuffer.h`.**
- [ ] **Step 4: Run.** Same command → exits 0 and prints `ring buffer: all tests passed`.
- [ ] **Step 5: Commit.** `feat(audio): add lock-free SPSC ring buffer`.

> Trim policy (Review Focus 1) lives in the engine's output callback (Task 5): `if (ring.available() > maxPlaybackFrames) trimmed += ring.discard(ring.available() - targetPlaybackFrames)`. `discardDropsOldest` above proves the primitive.

---

### Task 3: Session state machine (pure Kotlin)

**Files:**
- Create: `app/src/main/java/com/commentarymic/app/session/Session.kt`
- Test: `app/src/test/java/com/commentarymic/app/session/SessionReducerTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  enum class SessionState { IDLE, PREPARING, ACTIVE, OUTPUT_LOST, INPUT_LOST, STOPPING, FINALIZING, COMPLETED, FAILED }
  sealed interface SessionEvent {
    data object StartRequested : SessionEvent; data object StreamsReady : SessionEvent
    data object SetupFailed : SessionEvent;    data object OutputLost : SessionEvent
    data object InputLost : SessionEvent;      data object StopRequested : SessionEvent
    data object StreamsStopped : SessionEvent; data object Finalized : SessionEvent
    data object FinalizeFailed : SessionEvent
  }
  fun reduce(state: SessionState, event: SessionEvent): SessionState // undefined transition → returns state unchanged
  ```
  Transitions follow the HLD §6 diagram exactly, plus three decisions: `PREPARING + StopRequested → STOPPING`; `OUTPUT_LOST + InputLost → INPUT_LOST`; `COMPLETED|FAILED + StartRequested → PREPARING` (the HLD's implicit return through IDLE collapses into the next start).

- [ ] **Step 1: Write the failing tests.** One `@Test` per row:
  - `IDLE+StartRequested→PREPARING`, `PREPARING+StreamsReady→ACTIVE`, `PREPARING+SetupFailed→FAILED`
  - `ACTIVE+OutputLost→OUTPUT_LOST`, `ACTIVE+InputLost→INPUT_LOST`, `ACTIVE+StopRequested→STOPPING`
  - `OUTPUT_LOST+StopRequested→STOPPING`, `OUTPUT_LOST+InputLost→INPUT_LOST`
  - `INPUT_LOST+StreamsStopped→FINALIZING`, `STOPPING+StreamsStopped→FINALIZING`
  - `FINALIZING+Finalized→COMPLETED`, `FINALIZING+FinalizeFailed→FAILED`
  - `COMPLETED+StartRequested→PREPARING`, `FAILED+StartRequested→PREPARING`
  - `PREPARING+StopRequested→STOPPING` (Review Focus 3)
  - `ACTIVE+StartRequested→ACTIVE` (repeated start is ignored, FR-04)
  - `OUTPUT_LOST+StreamsReady→OUTPUT_LOST` (no same-session resume, Review Focus 4)
  - `IDLE+StopRequested→IDLE`
- [ ] **Step 2: Run.** `./gradlew :app:testDebugUnitTest --tests '*SessionReducerTest*'` → FAIL (unresolved `reduce`).
- [ ] **Step 3: Implement `reduce`** as one `when (state to event)` with an `else -> state` fallback.
- [ ] **Step 4: Run.** Same command → PASS.
- [ ] **Step 5: Commit.** `feat(session): add session state reducer`.

---

### Task 4: Audio device enumeration

**Files:**
- Create: `app/src/main/java/com/commentarymic/app/audio/AudioDevices.kt`
- Test: `app/src/test/java/com/commentarymic/app/audio/DeviceLabelTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  data class AudioDeviceOption(val id: Int, val type: Int, val label: String, val isInput: Boolean)
  fun deviceTypeName(type: Int): String          // pure; AudioDeviceInfo.TYPE_* → human name
  fun isSupportedInputType(type: Int): Boolean   // pure
  fun isSupportedOutputType(type: Int): Boolean  // pure
  fun listDevices(audioManager: AudioManager, inputs: Boolean): List<AudioDeviceOption>
  fun deviceChanges(audioManager: AudioManager): Flow<Unit>               // callbackFlow over AudioDeviceCallback, emits on add/remove
  fun removedDeviceIds(audioManager: AudioManager): Flow<Set<Int>>        // ids removed per callback
  ```
- Supported inputs: BUILTIN_MIC, WIRED_HEADSET, USB_DEVICE, USB_HEADSET, BLUETOOTH_SCO, BLE_HEADSET.
- Supported outputs: BUILTIN_SPEAKER, BUILTIN_EARPIECE, WIRED_HEADSET, WIRED_HEADPHONES, LINE_ANALOG, LINE_DIGITAL, USB_DEVICE, USB_HEADSET, BLUETOOTH_A2DP, BLUETOOTH_SCO, BLE_HEADSET, BLE_SPEAKER, HDMI.
- Label: `"${productName} · ${deviceTypeName(type)}"`. When `productName` is blank or equals `Build.MODEL`, use just `deviceTypeName(type)`. If the same label repeats, append ` #id` (a phone usually has several BUILTIN_MIC entries).
- Names (exact): Built-in mic, Built-in speaker, Earpiece, Wired headset, Wired headphones, Line out (analog), Line out (digital), USB audio, USB headset, Bluetooth (call/SCO), Bluetooth (media/A2DP), BLE audio headset, BLE audio speaker, HDMI, and `Other (type $type)` for anything else.

- [ ] **Step 1: Write the failing tests.** `deviceTypeName(TYPE_BLUETOOTH_A2DP) == "Bluetooth (media/A2DP)"`; `deviceTypeName(9999) == "Other (type 9999)"`; `isSupportedOutputType(TYPE_BLUETOOTH_A2DP)`; `!isSupportedInputType(TYPE_BLUETOOTH_A2DP)`; `isSupportedInputType(TYPE_USB_DEVICE)`; `!isSupportedOutputType(TYPE_TELEPHONY)`. (The `TYPE_*` constants are compile-time ints, so JVM tests can use them. Set `unitTests.isReturnDefaultValues = true`.)
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*DeviceLabelTest*'` → FAIL.
- [ ] **Step 3: Implement.** `listDevices` uses `audioManager.getDevices(GET_DEVICES_INPUTS / GET_DEVICES_OUTPUTS)`, filters by the supported-type sets and applies the label rules. The flows use `callbackFlow` + `registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper()))` with `awaitClose { unregister }`.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit.** `feat(audio): enumerate input and output devices`.

---

### Task 5: Native audio engine — independent capture and playback streams

**Files:**
- Create: `app/src/main/cpp/AudioEngine.h`, `app/src/main/cpp/AudioEngine.cpp`
- Modify: `app/src/main/cpp/jni_bridge.cpp`, `app/src/main/cpp/CMakeLists.txt`, `app/src/main/java/com/commentarymic/app/audio/NativeEngine.kt`
- Test: `app/src/androidTest/java/com/commentarymic/app/audio/EngineSmokeTest.kt`

**Interfaces:**
- Consumes: `SpscRingBuffer` (Task 2).
- Produces, in Kotlin `NativeEngine`:
  ```kotlin
  external fun nativeStart(inputDeviceId: Int, outputDeviceId: Int, inputPreset: Int): Int // 0 = OK, else negative oboe::Result
  external fun nativeStop()                                                                 // stops/closes both, idempotent
  external fun nativeCloseOutput()                                                          // closes output only, capture continues
  external fun nativeReadRecording(dst: FloatArray, maxFrames: Int): Int                    // drains record ring; non-blocking
  external fun nativeStats(out: LongArray)                                                  // out.size == EngineStats.SIZE
  enum class InputPreset(val oboe: Int) { VOICE_RECOGNITION(6), UNPROCESSED(9), VOICE_COMMUNICATION(7), CAMCORDER(5), GENERIC(1) }
  data class EngineStats(
    val inputFrames: Long, val outputFrames: Long, val underrunFrames: Long, val trimmedFrames: Long,
    val recordOverflowFrames: Long, val inputXRuns: Long, val outputXRuns: Long,
    val actualInputId: Int, val actualOutputId: Int, val sampleRate: Int,
    val inputLatencyMs: Double?, val outputLatencyMs: Double?, val playbackQueueFrames: Int,
    val inputLost: Boolean, val outputLost: Boolean, val outputOpen: Boolean,
  ) { val estimatedLatencyMs: Double? /* in + queue + out, null if either side unknown */
      companion object { const val SIZE = 14; fun from(a: LongArray): EngineStats } }
  ```
  `LongArray` index order (fixed contract): 0 inputFrames, 1 outputFrames, 2 underrunFrames, 3 trimmedFrames, 4 recordOverflowFrames, 5 inputXRuns, 6 outputXRuns, 7 actualInputId, 8 actualOutputId, 9 sampleRate, 10 inputLatencyMicros (−1 = unknown), 11 outputLatencyMicros (−1 = unknown), 12 playbackQueueFrames, 13 flags (bit0 inputLost, bit1 outputLost, bit2 outputOpen).

**Engine rules:**
- Input stream: `Direction::Input`, `setDeviceId(inputDeviceId)` (0 = default), `setInputPreset(preset)`, plus the Global Constraints format. A data callback on the input stream is the only producer. It writes the same buffer into `playbackRing` and `recordRing` and adds any shortfall on `recordRing` to `recordOverflowFrames`. Shortfall on `playbackRing` counts as trimmed.
- Output stream: `setDeviceId(outputDeviceId)`, with a data callback that reads `playbackRing`. Before reading, apply the trim policy from Task 2 with `targetPlaybackFrames = 2 × framesPerBurst` and `maxPlaybackFrames = 4 × framesPerBurst`. Zero-fill and count underrun frames.
- Ring capacities: playback = 8 × max(input, output) frames-per-burst; record = 2 s (96 000 frames). Allocate both in `start`, before either stream starts.
- Start order: open input, open output, allocate rings, start output, start input. Any failure closes what was opened and returns the negative result.
- Error callbacks via `onErrorAfterClose`: output → set `outputLost`, clear `outputOpen`, **do not reopen**. Input → set `inputLost`. Only atomics are touched.
- A `std::mutex lifecycleMutex` guards stream pointers across `start` / `stop` / `closeOutput` / `stats` (stats calls `calculateLatencyMillis()` and `getXRunCount()` only while that stream is open). It is never taken inside data callbacks.

- [ ] **Step 1: Write the failing device tests** (`@get:Rule GrantPermissionRule.grant(RECORD_AUDIO)`):
  - `defaultDevicesCaptureAndPlay`: `nativeStart(0, 0, VOICE_RECOGNITION.oboe) == 0`; sleep 500 ms; stats show `inputFrames > 0`, `outputFrames > 0`, `sampleRate == 48000`, `actualInputId > 0`, `actualOutputId > 0`; `nativeStop()`.
  - `recordingRingReceivesCapturedAudio`: start, sleep 300 ms, `nativeReadRecording(FloatArray(48000), 48000) > 0`, stop.
  - `closeOutputKeepsCaptureRunning`: start, sleep 200 ms, `nativeCloseOutput()`, record `inputFrames`, sleep 300 ms. Then `inputFrames` has increased, `outputOpen == false` and `inputLost == false`. Stop.
  - `stopIsIdempotent`: `nativeStop(); nativeStop()` with no crash.
- [ ] **Step 2: Run** `./gradlew :app:connectedDebugAndroidTest --tests '*EngineSmokeTest*'` → FAIL (unresolved externals).
- [ ] **Step 3: Implement `AudioEngine`** and the JNI functions (one static engine instance in `jni_bridge.cpp`). `nativeReadRecording` reads into a member scratch buffer that's sized once, then `SetFloatArrayRegion`. Add `AudioEngine.cpp` to CMake.
- [ ] **Step 4: Run** → PASS. Also rerun the Task 2 host test.
- [ ] **Step 5: Commit.** `feat(audio): independent Oboe capture/playback with PCM fan-out`.

---

### Task 6: AAC/M4A recorder, PCM conversion and integrity status

**Files:**
- Create: `app/src/main/java/com/commentarymic/app/recording/Pcm.kt`, `app/src/main/java/com/commentarymic/app/recording/AacRecorder.kt`
- Test: `app/src/test/java/com/commentarymic/app/recording/PcmAndStatusTest.kt`, `app/src/androidTest/java/com/commentarymic/app/recording/AacRecorderTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  fun floatToPcm16(src: FloatArray, frames: Int, dst: ByteArray) // little-endian; sample = (x.coerceIn(-1f,1f)*32767).roundToInt()
  class AacRecorder(file: File, sampleRate: Int, channelCount: Int = 1, requestedBitRate: Int = 192_000) {
    val actualBitRate: Int                    // clamped to encoder bitrateRange
    fun start()
    fun encode(pcm16: ByteArray, byteCount: Int)   // blocking; worker thread only
    fun finish(): EncodeResult                // drains EOS, stops muxer; with 0 frames: releases, deletes file
  }
  data class EncodeResult(val framesEncoded: Long, val durationUs: Long, val bitRate: Int)
  data class ProbeResult(val durationUs: Long, val sampleRate: Int, val channels: Int, val mime: String)
  fun probeM4a(file: File): ProbeResult?      // MediaExtractor; null if missing/unreadable/no audio track
  enum class RecordingStatus { COMPLETED, INCOMPLETE, FAILED }
  fun recordingStatus(framesEncoded: Long, overflowFrames: Long, inputLost: Boolean, error: Throwable?): RecordingStatus
  ```
- `recordingStatus`: error ≠ null or framesEncoded == 0 → FAILED; otherwise overflow > 0 or inputLost → INCOMPLETE; otherwise COMPLETED.
- The encoder comes from `MediaCodecList(REGULAR_CODECS).findEncoderForFormat(...)` for `audio/mp4a-latm`, `AACObjectLC`, 48 kHz, mono. If none is found, `start()` throws `IllegalStateException("No AAC-LC encoder for $sampleRate Hz/$channelCount ch")`. Presentation time = framesQueued × 1 000 000 / sampleRate. Start the muxer on `INFO_OUTPUT_FORMAT_CHANGED`.

- [ ] **Step 1: Write the failing JVM tests.**
  - `floatToPcm16`: `1f→32767`, `-1f→-32767`, `0f→0`, `1.5f→32767`, `-2f→-32767`, and byte order `0.5f → bytes [0x00, 0x40]` (16384 = 0x4000, LE).
  - `recordingStatus`: (48000,0,false,null)→COMPLETED; (48000,1,false,null)→INCOMPLETE; (48000,0,true,null)→INCOMPLETE; (0,0,false,null)→FAILED; (48000,0,false,IOException())→FAILED.
- [ ] **Step 2: Write the failing device tests.**
  - `encodesTwoSecondSineToValidM4a`: 2 s of a 440 Hz sine at 48 kHz in 960-frame chunks → `finish().framesEncoded == 96000`; `probeM4a(file)` reports mime `audio/mp4a-latm`, `sampleRate == 48000`, `channels == 1`, `durationUs` within 1.9–2.1 s.
  - `zeroFramesFinishesWithoutCrashAndDeletesFile` (Review Focus 3): `start()` then `finish()` → `framesEncoded == 0` and `!file.exists()`.
  - `bitrateIsClampedToEncoderRange`: `actualBitRate in 1..320_000` and `> 0`.
- [ ] **Step 3: Run both** → FAIL.
- [ ] **Step 4: Implement.**
- [ ] **Step 5: Run** `./gradlew :app:testDebugUnitTest --tests '*PcmAndStatusTest*'` and `./gradlew :app:connectedDebugAndroidTest --tests '*AacRecorderTest*'` → PASS.
- [ ] **Step 6: Commit.** `feat(recording): AAC-LC M4A recorder with integrity status`.

---

### Task 7: Session controller — routing verification, loss policy, recording loop, route report

**Files:**
- Create: `app/src/main/java/com/commentarymic/app/session/SessionController.kt`, `app/src/main/java/com/commentarymic/app/recording/RecordingLoop.kt`, `app/src/main/java/com/commentarymic/app/diagnostics/RouteReport.kt`
- Test: `app/src/test/java/com/commentarymic/app/session/ControllerLogicTest.kt`, `app/src/test/java/com/commentarymic/app/recording/RecordingLoopTest.kt`, `app/src/androidTest/java/com/commentarymic/app/session/SessionEndToEndTest.kt`

**Interfaces:**
- Consumes: `reduce` (Task 3), `AudioDeviceOption` / `removedDeviceIds` (Task 4), `NativeEngine` / `EngineStats` / `InputPreset` (Task 5), `AacRecorder` / `floatToPcm16` / `probeM4a` / `recordingStatus` (Task 6).
- Produces:
  ```kotlin
  sealed interface RouteCheck { data object Verified : RouteCheck; data object Unconfirmed : RouteCheck
                                data class Mismatch(val inputOk: Boolean, val outputOk: Boolean) : RouteCheck }
  fun verifyRoute(requestedIn: Int, requestedOut: Int, actualIn: Int, actualOut: Int): RouteCheck
  fun lossEvents(selectedIn: Int, selectedOut: Int, removedIds: Set<Int>, stats: EngineStats?): List<SessionEvent>
  fun runRecordingLoop(read: (FloatArray) -> Int, write: (FloatArray, Int) -> Unit, isStopping: () -> Boolean, idleSleep: () -> Unit)
  data class SessionUi(
    val state: SessionState, val input: AudioDeviceOption?, val output: AudioDeviceOption?,
    val route: RouteCheck?, val stats: EngineStats?, val elapsedMs: Long,
    val message: String?, val lastRecording: File?, val lastStatus: RecordingStatus?,
  )
  class SessionController(context: Context, scope: CoroutineScope) {
    val ui: StateFlow<SessionUi>
    fun start(input: AudioDeviceOption, output: AudioDeviceOption, preset: InputPreset)
    fun stop()
  }
  object RouteReport { fun append(dir: File, line: JSONObject) }   // one JSON object per line, org.json (no new dependency)
  ```
- `verifyRoute`: an actual id ≤ 0 on either side → Unconfirmed. Requested 0 means "default", so any positive actual counts as matching. Otherwise both match → Verified, else Mismatch. **Mismatch → SetupFailed** with message `"Android routed to a different device than selected"`. Unconfirmed → StreamsReady, with the UI showing "route unconfirmed" (never the requested name presented as confirmed).
- `lossEvents`: selectedIn ∈ removedIds or `stats.inputLost` → `[InputLost]`. Otherwise selectedOut ∈ removedIds or `stats.outputLost` → `[OutputLost]`. Otherwise empty. Input loss wins.
- `runRecordingLoop`: loop until `isStopping()`, then **keep draining until `read` returns 0**, then return. Call `idleSleep()` when `read` returns 0 while not stopping.
- Controller flow:
  1. `start`: reduce(StartRequested). On `Dispatchers.Default`, call `nativeStart`, then `verifyRoute` from stats. Start the recording thread (`Thread`, `THREAD_PRIORITY_AUDIO`) running `runRecordingLoop` with 960-frame chunks and a 5 ms idle sleep into a new `AacRecorder`. Begin a 100 ms stats poll that applies `lossEvents`.
  2. On OutputLost: call `nativeCloseOutput()` (covers OS routes that reroute instead of disconnecting) and keep recording. On InputLost: reduce, stop the engine, emit StreamsStopped.
  3. `stop` / StopRequested: `nativeStop()` → StreamsStopped → FINALIZING. Signal the loop to stop, join it, `finish()`, then `recordingStatus(...)` (inputLost = the session passed through INPUT_LOST) → Finalized, or FinalizeFailed when status is FAILED.
  4. After every session, append a RouteReport line with keys `startedAt, endedAt, inputType, inputLabel, outputType, outputLabel, requestedInputId, requestedOutputId, actualInputId, actualOutputId, route, preset, sampleRate, inputLatencyMs, outputLatencyMs, estimatedLatencyMs, underrunFrames, trimmedFrames, recordOverflowFrames, inputXRuns, outputXRuns, outputLostAt, inputLostAt, finalState, recordingStatus, file, probeDurationMs, bitRate`.
  5. A `stop()` that arrives while PREPARING is applied once `nativeStart` returns (Review Focus 3). If the recording then has 0 frames, `ui.message = "Recording too short — nothing was saved"`.

- [ ] **Step 1: Write the failing JVM tests.**
  - `verifyRoute`: (5,7,5,7)→Verified; (0,0,3,4)→Verified; (5,7,5,9)→`Mismatch(true,false)`; (5,7,0,7)→Unconfirmed.
  - `lossEvents`: removed {7} with out=7 → `[OutputLost]`; removed {5,7} with in=5 → `[InputLost]`; stats.outputLost → `[OutputLost]`; removed {99} → `[]`; reconnect is not modelled as an event, so nothing resumes (Review Focus 4, together with the Task 3 test).
  - `RecordingLoopTest.drainsRemainingAfterStop`: a fake `read` yields 3 chunks of 10 frames and then 0. `isStopping` is true from the start, so `write` still receives all 30 frames.
  - `RecordingLoopTest.sleepsWhenIdle`: `read` returns 0 twice, then `isStopping` flips to true → `idleSleep` is called ≥ 2 times.
- [ ] **Step 2: Write the failing device test.** `SessionEndToEndTest.defaultRouteSessionCompletes`: build a controller, `start` with the first input and first output from `listDevices` and VOICE_RECOGNITION. Wait for ACTIVE (≤ 1 s, which also checks NFR-05 loosely), wait 2 s, `stop()`, wait for COMPLETED (≤ 3 s), `probeM4a(lastRecording)` duration ≥ 1.5 s, and `route-report.jsonl`'s last line has `"finalState":"COMPLETED"`.
- [ ] **Step 3: Run** → FAIL.
- [ ] **Step 4: Implement.**
- [ ] **Step 5: Run** the JVM tests and `connectedDebugAndroidTest --tests '*SessionEndToEndTest*'` → PASS.
- [ ] **Step 6: Commit.** `feat(session): controller with route verification, loss policy and route report`.

---

### Task 8: Phase 0 screen

**Files:**
- Create: `app/src/main/java/com/commentarymic/app/ui/Phase0Screen.kt`
- Modify: `app/src/main/java/com/commentarymic/app/MainActivity.kt`
- Test: `app/src/androidTest/java/com/commentarymic/app/ui/Phase0ScreenTest.kt`

**Interfaces:**
- Consumes: `SessionUi`, `SessionController` (Task 7); `listDevices`, `deviceChanges` (Task 4); `InputPreset` (Task 5); `probeM4a` (Task 6).
- Produces:
  ```kotlin
  enum class InteractionMode { HOLD, TOGGLE }
  data class RecordingItem(val file: File, val durationMs: Long?)   // null = invalid/unreadable
  data class Phase0Actions(
    val onSelectInput: (AudioDeviceOption) -> Unit, val onSelectOutput: (AudioDeviceOption) -> Unit,
    val onSelectPreset: (InputPreset) -> Unit, val onModeChange: (InteractionMode) -> Unit,
    val onStart: () -> Unit, val onStop: () -> Unit, val onPlay: (File) -> Unit,
  )
  @Composable fun Phase0Screen(ui: SessionUi, inputs: List<AudioDeviceOption>, outputs: List<AudioDeviceOption>,
                               preset: InputPreset, mode: InteractionMode, recordings: List<RecordingItem>, actions: Phase0Actions)
  ```
- Layout (M3, dynamic color): input picker, output picker, preset picker and a Hold/Toggle segmented button. All four are **disabled** unless the state is IDLE, COMPLETED or FAILED (FR-13). Below them sits a large round mic button (≥ 96 dp, `contentDescription` "Microphone, hold to talk" / "Microphone, tap to start" / "Microphone, tap to stop"). HOLD uses `pointerInput { detectTapGestures(onPress = { onStart(); tryAwaitRelease(); onStop() }) }`; TOGGLE uses an `onClick` that alternates. Next comes a status card: state, elapsed `mm:ss`, route line ("Verified", "Unconfirmed — Android did not report the device" or "Mismatch"), actual in/out labels, estimated latency ms, underrun/trimmed/overflow counts, and `ui.message` in error color. OUTPUT_LOST shows "Output disconnected — recording continues, monitoring stopped" (FR-11 copy). Last is a recordings list (name, duration or "invalid") that plays on tap with `MediaPlayer`, and an empty state reading "No recordings yet".
- `MainActivity`: request `RECORD_AUDIO` before the first start. On denial, show "Microphone permission is required to start a session." Set `FLAG_KEEP_SCREEN_ON` only while the state is PREPARING..FINALIZING (FR-15). Refresh the device lists on `deviceChanges`, and the recordings list after COMPLETED/FAILED. Keep the controller in a plain `ViewModel` (`viewModelScope`). Selections live in memory: no persistence in Phase 0.

- [ ] **Step 1: Write the failing Compose tests** (`createComposeRule`, fake `SessionUi`):
  - `pickersDisabledWhileActive`: with state ACTIVE, the nodes tagged `input-picker` and `output-picker` are `assertIsNotEnabled()`.
  - `pickersEnabledWhenIdle`.
  - `outputLostShowsMessage`: with state OUTPUT_LOST, the text "Output disconnected — recording continues, monitoring stopped" exists.
  - `toggleModeTapCallsStartThenStop`: with mode TOGGLE and state IDLE, clicking `mic-button` calls `onStart`. Re-render with ACTIVE; clicking calls `onStop`.
  - `emptyRecordingsShowsEmptyState`.
- [ ] **Step 2: Run** `./gradlew :app:connectedDebugAndroidTest --tests '*Phase0ScreenTest*'` → FAIL.
- [ ] **Step 3: Implement** `Phase0Screen` and wire up `MainActivity`.
- [ ] **Step 4: Run** → PASS. Install, then hold the mic on built-in mic → built-in speaker: you hear yourself, and a recording appears and plays back.
- [ ] **Step 5: Commit.** `feat(ui): Phase 0 live session screen`.

---

### Task 9: Hardware matrix run and Phase 0 report

**Files:**
- Create: `docs/phase0/route-report.md`

**Interfaces:**
- Consumes: the app from Tasks 1–8, and `route-report.jsonl` pulled with `adb pull /sdcard/Android/data/com.commentarymic.app/files/route-report.jsonl`.

This task needs the user's hands (plugging devices in and out) and their hardware. The implementer drives the app through T3 device tools and asks the user for the physical steps.

- [ ] **Step 1: Run each HLD §14 combination** that the hardware on hand allows: built-in mic → built-in speaker; built-in → Bluetooth A2DP; built-in → wired; USB mic → Bluetooth; USB mic → USB out; Bluetooth mic → phone speaker. For each: a 60 s session, then an output unplug mid-session (expect OUTPUT_LOST, recording continues, no resume after re-plugging), then an input unplug mid-session where the device can be removed (expect INPUT_LOST, then an INCOMPLETE but playable file). Run each of the four input presets once on the built-in route.
- [ ] **Step 2: Measure real round-trip latency.** The in-app number is only an estimate, so measure the actual latency per route with Google's **OboeTester** "Round Trip Latency" test (install it from Play or GitHub releases; don't build a loopback tester). Record both numbers.
- [ ] **Step 3: Stress test.** One 30-minute session on built-in → wired or Bluetooth. Record overflow (must be 0), trimmed/underrun counts and the estimated latency at the start and at the end (Review Focus 1).
- [ ] **Step 4: Rapid cycles.** 20 hold/release cycles under 300 ms each, then 20 toggle cycles. Expect no crash; every short press ends COMPLETED or FAILED("too short") with no orphan files.
- [ ] **Step 5: Write `docs/phase0/route-report.md`** as a table per combination: enumerated?, independent routing achieved?, actual routed device, estimated vs OboeTester latency, underruns, overflows, output-loss behavior, input-loss behavior, file valid/duration, preset behavior. Follow it with **"Unsupported or unreliable combinations"** and a checklist of each HLD §16 exit criterion marked pass, fail or untested. Finish with **"Decisions for the LLD"**: queue sizing from the measured bursts, and an answer to every PRD §15 open decision the data supports.
- [ ] **Step 6: Commit.** `docs: Phase 0 hardware route report`.

---

## Exit

When all nine tasks are done, the HLD §16 checklist in `docs/phase0/route-report.md` decides go or no-go. Next comes the LLD, then a plan per remaining phase (Phase 1 engine hardening + SAF strategy, Phase 2 service/Room/DataStore, Phase 3 UX + haptics, …).
