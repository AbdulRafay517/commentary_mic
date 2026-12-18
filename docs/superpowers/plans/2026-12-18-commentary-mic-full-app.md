# Commentary Mic: Full App (Phases 1–5) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn the Phase 0 walking skeleton into the MVP the PRD describes. That means:
- processing controls;
- a foreground-service session shown as an Android Live Update;
- recordings saved through the Storage Access Framework (SAF) with crash recovery;
- Room and DataStore persistence;
- interruption handling, onboarding, the recordings library, settings and haptics;
- reliability work and release preparation.

**Architecture:**
- The native engine and session controller from Phase 0 stay at the core.
- A process-wide `AppGraph`, owned by the `Application`, holds the Room database, the DataStore settings, the recording store and the single `SessionController`. Activities, view models and the foreground service all read the same instance.
- Takes are encoded to app-private storage with an ADTS sidecar for crash recovery, then copied into the user's SAF folder once finalized.

**Tech Stack:**
- Kotlin, with built-in Kotlin under AGP 9.5.3. Compose M3 (BOM 2026.12.00).
- Oboe 1.11.2 over JNI. MediaCodec and MediaMuxer.
- Room 3.0.3 (`androidx.room3`) with KSP 2.3.16. DataStore Preferences 1.3.0.
- androidx.core 1.20.0, for `NotificationCompat.setRequestPromotedOngoing`.
- android.media.audiofx for processing effects. VibratorManager for haptics.

**Spec:** `docs/brainstorming/PRD.md` (v1.1) and `docs/brainstorming/HLD.md` (v1.1). Phase 0 results are in `docs/phase0/route-report.md`, and the Phase 0 plan is `docs/superpowers/plans/2026-12-18-phase0-walking-skeleton.md`.

## Global Constraints

**Platform**
- Minimum Android 12 / API 31. Keep targetSdk 36 and compileSdk 37.1. ABI arm64-v8a only.
- Offline-first, no account or network requirement. Never add the `INTERNET` permission (NFR-08).
- Do not request broad storage access when SAF is sufficient (HLD §11). Recordings go to a user-chosen SAF folder.

**Recording format**
- Default AAC-LC in an M4A container, 48 kHz mono where supported, 192 kbps.
- Check the encoder's real capabilities (FR-07).

**Routing and loss**
- Never switch input or output automatically during a session.
- Output loss stops playback only and does not auto-resume. Input loss stops and finalizes (FR-11, FR-12).
- Lock input and output while a session runs (FR-13).
- Runtime device IDs are not stable identities. Persist descriptive snapshots instead (HLD §5.4, NFR-09).

**Real-time safety**
- No blocking, I/O, allocation, JNI upcalls or haptics inside audio callbacks (HLD §4.2, §8.2).

**Integrity**
- Never present a take as COMPLETED when audio was dropped, silenced or unrecoverable (NFR-03).

**Screen and service**
- Keep the screen awake only while an active session UI is visible, and only if the setting is on (FR-15).
- The microphone foreground service must be started from a visible user interaction (HLD §9).

**Haptics**
- Every haptic has a visual equivalent. Haptics never block session start, stop or encoder work (HLD §8.2).

**Repository and tooling rules**
- Every Gradle run uses `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`. The system Java 21 is a JRE with no `javac`.
- WSL has 7.8 GB RAM, and `/tmp` is in RAM. Keep the `gradle.properties` caps. Never run two Gradle builds at once.
- The device is a Pixel 6 on Android 17, serial `100.90.141.73:5555`. Wireless ADB is enabled with `ssh pixel-6 "su -c 'setprop service.adb.tcp.port 5555; start adbd'"`.
  - Use `adb_(){ $HOME/Android/Sdk/platform-tools/adb -s 100.90.141.73:5555 "$@"; }`.
  - All UI driving goes through the T3 device tools (`device_open` → the agent-device CLI, using coordinates).
- Before writing code against any library API, check its docs in Context7.
- Run SonarQube `analyze_code_snippet` on every changed Kotlin file before each commit, with zero new issues allowed. Never suppress an issue.
- Commits end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

**Command shorthands used in this plan**
- `JVM(X)` = `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew -q :app:testDebugUnitTest --tests 'X'`
- `DEVICE(X)` = `JAVA_HOME=… ANDROID_SERIAL=100.90.141.73:5555 ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=X`
- `HOST(t)` = `g++ -std=c++17 -O1 -Wall -Wextra -Iapp/src/main/cpp app/src/main/cpp/test/t.cpp -o /tmp/claude-1000/t -lpthread && /tmp/claude-1000/t`
- `ALL` = all host tests, plus `:app:testDebugUnitTest`, plus the full `connectedDebugAndroidTest`.

**Branch:** work on `app-mvp`, branched from `phase0` (PR #1). If PR #1 merges first, rebase onto `main`.

## Decisions for review

The spec leaves these choices open, or this plan departs from it. Each line says what the plan does.

1. **Live Updates** (your note). The session notification requests promotion with `setRequestPromotedOngoing(true)`, a chronometer, and `setShortCriticalText`. It shows as a status-bar chip on Android 16+ and falls back to a normal ongoing notification on API 31–35. A foreground service is still required, because Android only lets a backgrounded app keep the microphone through a `microphone`-type foreground service.
2. **The service runs for toggle sessions only.** A hold session needs a finger on the screen, so the app is always in the foreground for it. Hold sessions still end when the activity stops.
3. **No Hilt.** The HLD proposes Hilt. This plan uses one `AppGraph` object instead, because the app has one activity and one service. Add Hilt if a second process or a large test-double graph appears.
4. **No navigation library.** Three bottom tabs (Live, Recordings, Settings), plus onboarding and diagnostics, held in `rememberSaveable` state with a `BackHandler`.
5. **Storage strategy (HLD §7.3).** Encode to an app-private file, then copy into the SAF folder after finalization. MediaMuxer needs a seekable file, and SAF providers vary. If the copy fails, the take stays in app storage, flagged "not exported", and is retried.
6. **Crash recovery uses an ADTS sidecar.** An unfinalized MP4 can't be played. So while recording, every encoded AAC frame is also appended to `<take>.aac` with an ADTS header. On the next launch, a take left in RECORDING is remuxed from the sidecar into a playable INCOMPLETE M4A. This costs about 24 KB/s of extra writes. Drop it only if losing a crashed take is acceptable.
7. **Processing (FR-10).**
   - The Phase 0 preset picker is replaced by individual noise suppression, echo cancellation and auto gain switches (android.media.audiofx effects on the input session), plus a Raw switch (input source UNPROCESSED where supported, otherwise VOICE_RECOGNITION) and software gain from −12 to +24 dB.
   - An input session id is allocated only while at least one effect is on, so the low-latency path is kept by default.
8. **Session history replaces `route-report.jsonl`.** A Room `sessions` table now holds what the JSONL file held. Diagnostics exports it as JSONL when the user shares it.
9. **Interruption policy (PRD §11, HLD §6.3).**
   - Permanent focus loss or a phone call: stop and finalize, with a message.
   - Transient focus loss: keep going and show a warning.
   - Capture silenced by the system: keep going and mark the take INCOMPLETE.
   - Free space under 10 MiB: stop and finalize. A session won't start with under 50 MiB free.
   - Nothing ever auto-resumes.
10. **Haptic patterns.** They use `VibrationEffect` compositions where the primitives are supported, then predefined effects, then one-shots. User actions use `USAGE_TOUCH`, which respects the system touch-feedback setting. Warnings use `USAGE_NOTIFICATION`. The values in Task 15 are starting points to tune on the device.

## Review Focus

These are the inputs most likely to hurt a real user that no feature test would naturally hit. Each is pinned by a test in the task that owns the code.

1. **SAF folder revoked, deleted or unreachable when a take finishes** → the take stays playable in app storage, the library says "Saved in app storage — choose a folder to move it", and it's retried on the next launch. Test `exportFailureKeepsTakeInAppStorage` in Task 6.
2. **Process killed mid-take** (swipe away, low memory, mic permission revoked) → the next launch shows the take as INCOMPLETE if the sidecar remuxes, otherwise FAILED, and never as COMPLETED. Tests `interruptedTakeIsRecoveredAsIncomplete` and `unrecoverableTakeIsMarkedFailed` in Task 7.
3. **Storage fills during a long take** → the session stops and finalizes before the muxer can fail, with the message "Storage almost full — recording stopped and saved". A session won't start under 50 MiB. Tests `lowStorageStopsAndFinalizes` and `startRefusedUnder50MiB` in Task 9.
4. **The selected device reconnects with a new runtime id** (Bluetooth or USB replug, reboot) → the saved preference still selects it. Test `reconnectedDeviceWithNewIdIsMatched` in Task 4.
5. **A phone call arrives during a backgrounded toggle session** → the session stops and finalizes, the take is saved, and the notification ends. Test `callStartedStopsAndFinalizes` in Task 9.

---

## File structure

New packages follow the HLD layers but stay flat. Each file has one job.

```
app/src/main/java/com/commentarymic/app/
  CommentaryMicApp.kt            Application; builds AppGraph
  AppGraph.kt                    db, settings, recordingStore, controller, haptics (lazy singletons)
  MainActivity.kt                permission launchers + AppShell
  audio/  AudioDevices.kt (+productName,address)  NativeEngine.kt (+gain, session id, stats 16)
          Processing.kt          ProcessingConfig, inputPresetFor, InputEffects
  session/ Session.kt  SessionController.kt (SessionRequest, toggle, store/db wiring)
          InteractionMode.kt (moved from ui)  Interruptions.kt (policy + InterruptionMonitor)
  recording/ AacRecorder.kt (+ADTS sidecar)  Adts.kt  Recovery.kt  RecordingStore.kt  Pcm.kt  RecordingLoop.kt
  data/   db/ Entities.kt  Daos.kt  AppDatabase.kt
          settings/ AppSettings.kt  SettingsRepository.kt  DeviceKey.kt
  platform/ SafStorage.kt (exporter, rename, delete, share)  Storage.kt (free space)
  service/ SessionService.kt  SessionNotification.kt
  haptics/ Haptics.kt (events, mapping, prefs gate)  HapticManager.kt (platform)
  ui/     AppShell.kt  theme/Theme.kt  live/LiveScreen.kt (from Phase0Screen)  live/LiveViewModel.kt
          onboarding/OnboardingScreen.kt  recordings/RecordingsScreen.kt  recordings/RecordingsViewModel.kt
          settings/SettingsScreen.kt  diagnostics/DiagnosticsScreen.kt
app/src/main/cpp/  AudioEngine.* (+gain, session id, peaks)  Gain.h  test/gain_test.cpp
```

`diagnostics/RouteReport.kt` and `ui/Phase0Screen.kt` are deleted, superseded by Tasks 3 and 12.

---

# Phase 1: Native audio engine (completion)

### Task 1: Processing controls, gain, and level/peak metrics

**Files:**
- Create: `app/src/main/cpp/Gain.h`, `app/src/main/cpp/test/gain_test.cpp`, `app/src/main/java/com/commentarymic/app/audio/Processing.kt`
- Modify: `app/src/main/cpp/AudioEngine.h/.cpp`, `app/src/main/cpp/jni_bridge.cpp`, `audio/NativeEngine.kt`, `session/SessionController.kt` (start passes processing)
- Test: `app/src/test/.../audio/ProcessingTest.kt`, `app/src/androidTest/.../audio/EngineSmokeTest.kt`

**Interfaces:**
- Produces:
  - C++ `inline float dbToGain(float db)`, which clamps db to [−12, 24].
  - C++ `inline void applyGain(const float* in, float* out, int32_t n, float gain)`, which clamps to [−1, 1].
  - `NativeEngine.nativeStart(inputDeviceId: Int, outputDeviceId: Int, inputPreset: Int, allocateSession: Boolean): Int`
  - `NativeEngine.nativeSetGainDb(db: Float)`
  - `NativeEngine.nativeInputSessionId(): Int` (0 = none)
  - `EngineStats.SIZE = 16`, adding `recordRingPeakFrames: Long` at index 14 (the session maximum of the record ring's fill) and `inputPeak: Float` at index 15 (stored as milli-units 0..1000, the peak |sample| since the last stats read, reset on read).
  - `data class ProcessingConfig(val noiseSuppression: Boolean = false, val echoCancellation: Boolean = false, val autoGain: Boolean = false, val raw: Boolean = false, val gainDb: Float = 0f)`
  - `fun inputPresetFor(config: ProcessingConfig, unprocessedSupported: Boolean): InputPreset`
  - `fun needsSession(config: ProcessingConfig): Boolean`
  - `class InputEffects private constructor(...)`, with `companion fun attach(sessionId: Int, config: ProcessingConfig): InputEffects`, `val applied: Set<Effect>`, `fun release()`
  - `enum class Effect { NOISE_SUPPRESSION, ECHO_CANCELLATION, AUTO_GAIN }`

- [ ] **Step 1: Write the failing host test `gain_test.cpp`**

```cpp
assert(std::fabs(dbToGain(0.f) - 1.f) < 1e-6f);
assert(std::fabs(dbToGain(6.f) - 1.9953f) < 1e-3f);
assert(std::fabs(dbToGain(-40.f) - dbToGain(-12.f)) < 1e-6f);   // clamped
assert(std::fabs(dbToGain(99.f) - dbToGain(24.f)) < 1e-6f);
float in[3] = {0.25f, 0.9f, -0.9f}, out[3];
applyGain(in, out, 3, 2.f);
assert(out[0] == 0.5f && out[1] == 1.f && out[2] == -1.f);      // clipped
```

- [ ] **Step 2: Run `HOST(gain_test)`.** Expected: compile FAIL, because `Gain.h` is missing.
- [ ] **Step 3: Implement `Gain.h`.** `dbToGain` = `powf(10, clamp(db,-12,24)/20)`.
- [ ] **Step 4: Run `HOST(gain_test)`.** Expected: `gain: all tests passed`.

- [ ] **Step 5: Write the failing JVM `ProcessingTest`**

```kotlin
@Test fun rawUsesUnprocessedWhenSupported() = assertEquals(InputPreset.UNPROCESSED, inputPresetFor(ProcessingConfig(raw = true), true))
@Test fun rawFallsBackWhenUnsupported() = assertEquals(InputPreset.VOICE_RECOGNITION, inputPresetFor(ProcessingConfig(raw = true), false))
@Test fun defaultIsVoiceRecognition() = assertEquals(InputPreset.VOICE_RECOGNITION, inputPresetFor(ProcessingConfig(), true))
@Test fun noEffectsNeedsNoSession() = assertFalse(needsSession(ProcessingConfig(gainDb = 6f)))
@Test fun anyEffectNeedsSession() = assertTrue(needsSession(ProcessingConfig(echoCancellation = true)))
@Test fun statsDecodeNewFields() {
    val s = EngineStats.from(LongArray(EngineStats.SIZE).also { it[14] = 4800; it[15] = 500 })
    assertEquals(4800L, s.recordRingPeakFrames); assertEquals(0.5f, s.inputPeak, 1e-6f)
}
```

- [ ] **Step 6: Run `JVM(*ProcessingTest)`.** Expected: compile FAIL.
- [ ] **Step 7: Implement the engine and Kotlin changes:**
  - Gain is a `std::atomic<float>` applied in `onInput` into a scratch buffer, preallocated in `start` at `input_->getBufferCapacityInFrames()`, before the fan-out.
  - Record-ring peak is a max of `available()` after each write.
  - Input peak is an atomic max of |sample|, cleared with `exchange(0)` in `stats`.
  - `setSessionId(oboe::SessionId::Allocate)` on the input builder only when `allocateSession` is true.
  - `InputEffects.attach` creates each requested effect only when its `isAvailable()` returns true, calls `setEnabled(true)`, and records it in `applied`.
  - The controller attaches effects after `nativeStart` succeeds and releases them in `finishSession`.
  - The route report line gets `appliedEffects`, and Task 5 carries it into the session row.
- [ ] **Step 8: Run `JVM(*ProcessingTest)`, `HOST(gain_test)`, `HOST(ring_buffer_test)` and `HOST(playback_policy_test)`.** Expected: all PASS.

- [ ] **Step 9: Add device tests to `EngineSmokeTest`**

```kotlin
@Test fun gainChangesCapturedLevel()    // nativeSetGainDb(-12f) then (+12f), with the same mic input: 300 ms each; inputPeak at +12 ≥ inputPeak at -12 (a silent room gives 0 = 0, so assert ≥ and inputFrames > 0)
@Test fun sessionAllocatedOnlyWhenAsked() {
    assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, false)); assertEquals(0, NativeEngine.nativeInputSessionId()); NativeEngine.nativeStop()
    assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, true)); assertTrue(NativeEngine.nativeInputSessionId() > 0)
}
@Test fun effectsAttachToAllocatedSession()   // attach(all three) gives applied ⊆ available; release() does not throw
```

- [ ] **Step 10: Run `DEVICE(com.commentarymic.app.audio.EngineSmokeTest)`.** Expected: all PASS. Record which effects are available on the Pixel 6 in `docs/phase0/route-report.md`.
- [ ] **Step 11: Sonar on the changed `.kt` files, then commit** with `feat(audio): individual processing effects, software gain, peak metrics`.

---

# Phase 2: Android integration

### Task 2: Build dependencies and AppGraph

**Files:**
- Modify: `gradle/libs.versions.toml`, `build.gradle.kts`, `app/build.gradle.kts`, `AndroidManifest.xml` (`android:name=".CommentaryMicApp"`)
- Create: `CommentaryMicApp.kt`, `AppGraph.kt`
- Modify: `MainActivity.kt` (the view model reads the controller from `AppGraph`)

**Interfaces:**
- Produces:
  - `class CommentaryMicApp : Application() { val graph by lazy { AppGraph(this) } }`
  - `val Context.graph: AppGraph`
  - `class AppGraph(app: Application)`, with lazy `db: AppDatabase`, `settings: SettingsRepository`, `store: RecordingStore`, `controller: SessionController`, `haptics: HapticManager`, and `appScope: CoroutineScope`. Its scope is `SupervisorJob() + Dispatchers.Default`, and it replaces the view model's `sessionScope`.
  - Later tasks add their members to `AppGraph`. This task adds `appScope` and `controller` only.
- Version catalog additions:
  - versions: `core = "1.20.0"`, `room3 = "3.0.3"`, `sqlite = "2.7.1"`, `ksp = "2.3.16"`, `datastore = "1.3.0"`
  - libraries: `core-ktx`, `room3-runtime`, `room3-compiler`, `sqlite-framework`, `datastore-preferences`, `room3-testing`, `kotlinx-coroutines-test`
  - plugins: `ksp`, `androidx-room3`

- [ ] **Step 1: Add the catalog entries, the `ksp` and `androidx.room3` plugins, and `room3 { schemaDirectory("$projectDir/schemas") }`.**
- [ ] **Step 2: Run `JAVA_HOME=… ./gradlew :app:assembleDebug`.** Expected: BUILD SUCCESSFUL. If KSP 2.3.16 rejects Kotlin 2.5.0 or AGP 9 built-in Kotlin, pick the newest KSP release whose notes list Kotlin 2.5 support, and record the change in the ledger.
- [ ] **Step 3: Create `CommentaryMicApp` and `AppGraph`, and move controller ownership from `Phase0ViewModel` into `AppGraph`.** `onCleared` no longer stops the controller, because the session outlives the view model. `MainActivity.onStop` still stops hold sessions, which Task 8 narrows.
- [ ] **Step 4: Run `ALL`.** Expected: every existing test passes, so the move changes no behavior.
- [ ] **Step 5: Commit** with `build: room3, datastore, core 1.20; app graph owns the session`.

### Task 3: Room database (recordings and session history)

**Files:**
- Create: `data/db/Entities.kt`, `data/db/Daos.kt`, `data/db/AppDatabase.kt`, `app/schemas/` (generated)
- Modify: `recording/AacRecorder.kt` (`RecordingStatus` gains `PREPARING` and `RECORDING`), `AppGraph.kt` (`db`)
- Test: `app/src/androidTest/.../data/DatabaseTest.kt`

**Interfaces:**
- Produces:
  - `enum class RecordingStatus { PREPARING, RECORDING, COMPLETED, INCOMPLETE, FAILED }`. `recordingStatus()` still returns only the last three.
  - `@Entity("recordings") data class RecordingEntity(@PrimaryKey val id: String, val displayName: String, val fileUri: String, val durationMs: Long, val fileSizeBytes: Long, val createdAt: Long, val sampleRate: Int, val channels: Int, val codec: String, val bitrate: Int, val status: RecordingStatus, val exported: Boolean)`
  - `@Entity("sessions") data class SessionEntity(@PrimaryKey val id: String, val startedAt: Long, val endedAt: Long?, val inputType: Int, val inputName: String, val outputType: Int, val outputName: String, val interactionMode: String, val finalState: String?, val route: String?, val outputLostAt: Long?, val inputLostAt: Long?, val recordingId: String?, val estimatedLatencyMs: Double?, val underrunFrames: Long, val trimmedFrames: Long, val recordOverflowFrames: Long, val recordRingPeakFrames: Long, val inputXRuns: Long, val appliedEffects: String, val startupMs: Long?, val finalizeMs: Long?)`
  - `RecordingDao`: `@Upsert suspend fun upsert(r)`, `fun observeAll(): Flow<List<RecordingEntity>>` (newest first), `suspend fun get(id): RecordingEntity?`, `suspend fun inStatus(statuses: List<RecordingStatus>): List<RecordingEntity>`, `suspend fun notExported(): List<RecordingEntity>` (exported = 0 and status in COMPLETED, INCOMPLETE), `suspend fun delete(id)`
  - `SessionDao`: `@Upsert suspend fun upsert(s)`, `fun observeRecent(limit: Int): Flow<List<SessionEntity>>`, `suspend fun all(): List<SessionEntity>`, `suspend fun outcomes(inputType: Int, inputName: String, outputType: Int, outputName: String): List<String?>` (finalState values, newest first)
  - `@Database(entities=[RecordingEntity::class, SessionEntity::class], version = 1, exportSchema = true) abstract class AppDatabase : RoomDatabase()`, plus `fun buildDatabase(context): AppDatabase`, using `.setDriver(AndroidSQLiteDriver())`.

- [ ] **Step 1: Write the failing `DatabaseTest`.** It runs against `Room.inMemoryDatabaseBuilder<AppDatabase>(ctx).setDriver(AndroidSQLiteDriver()).build()`.

```kotlin
@Test fun upsertAndObserveNewestFirst()      // insert createdAt 1 and 2 → observeAll().first() ids == [b, a]
@Test fun inStatusFindsInterruptedTakes()     // RECORDING + COMPLETED rows → inStatus(listOf(PREPARING, RECORDING)) == [recordingRow]
@Test fun notExportedSkipsFailed()            // COMPLETED exported=false, FAILED exported=false → notExported() == [completed]
@Test fun outcomesFilterByDevicePair()        // two sessions on pair A (COMPLETED, FAILED), one on pair B → outcomes(A) == ["FAILED","COMPLETED"]
```

- [ ] **Step 2: Run `DEVICE(com.commentarymic.app.data.DatabaseTest)`.** Expected: compile FAIL.
- [ ] **Step 3: Implement the entities, DAOs and `AppDatabase`.** Store enums by name. Room 3 supports enum columns directly. If it doesn't, add a `@TypeConverter` pair.
- [ ] **Step 4: Run `DEVICE(…DatabaseTest)`.** Expected: 4/4 PASS. `app/schemas/…/1.json` exists and is committed.
- [ ] **Step 5: Commit** with `feat(data): room database for recordings and session history`.

### Task 4: Settings (DataStore) and device preferences by snapshot

**Files:**
- Create: `data/settings/AppSettings.kt`, `data/settings/SettingsRepository.kt`, `data/settings/DeviceKey.kt`, `session/InteractionMode.kt` (moved from `ui/Phase0Screen.kt`)
- Modify: `audio/AudioDevices.kt` (`AudioDeviceOption` gains `productName: String`, `address: String`), `AppGraph.kt` (`settings`), `MainActivity.kt` (selections are read from and written to settings)
- Test: `app/src/test/.../data/SettingsTest.kt`, `app/src/test/.../audio/DeviceLabelTest.kt` (constructor update)

**Interfaces:**
- Produces:
  - `enum class InteractionMode { HOLD, TOGGLE }` (package `session`)
  - `enum class ThemeMode { SYSTEM, LIGHT, DARK }`
  - `data class HapticPrefs(val master: Boolean = true, val activation: Boolean = true, val deactivation: Boolean = true, val warnings: Boolean = true, val completion: Boolean = true)`
  - `data class AppSettings(val onboardingDone: Boolean = false, val interactionMode: InteractionMode = InteractionMode.HOLD, val folderUri: String? = null, val bitrate: Int = 192_000, val processing: ProcessingConfig = ProcessingConfig(), val keepScreenOn: Boolean = true, val haptics: HapticPrefs = HapticPrefs(), val theme: ThemeMode = ThemeMode.SYSTEM, val preferredInput: DeviceKey? = null, val preferredOutput: DeviceKey? = null)`
  - `val BITRATE_CHOICES = listOf(128_000, 192_000, 256_000)`
  - `data class DeviceKey(val type: Int, val name: String, val address: String)`
  - `fun AudioDeviceOption.key(): DeviceKey`
  - `fun matchDevice(key: DeviceKey?, options: List<AudioDeviceOption>): AudioDeviceOption?`. It matches type+name+address first, then type+name, else returns null.
  - `class SettingsRepository(private val store: DataStore<Preferences>) { val settings: Flow<AppSettings>; suspend fun update(transform: (AppSettings) -> AppSettings) }`. Each field gets its own preferences key. `DeviceKey` is stored as three keys.
  - `fun settingsRepository(context): SettingsRepository`, via `PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }`.

- [ ] **Step 1: Write the failing JVM `SettingsTest`.** The repository is built on `PreferenceDataStoreFactory.create(scope = TestScope(...)) { tempFolder.newFile("s.preferences_pb") }`.

```kotlin
@Test fun defaultsWhenEmpty() = runTest { assertEquals(AppSettings(), repo.settings.first()) }
@Test fun roundTripsEveryField() = runTest {   // update to a fully non-default AppSettings → first() equals it
@Test fun reconnectedDeviceWithNewIdIsMatched() {
    val saved = DeviceKey(AudioDeviceInfo.TYPE_USB_DEVICE, "Rode NT-USB", "card=1")
    val now = listOf(opt(id = 41, type = AudioDeviceInfo.TYPE_USB_DEVICE, name = "Rode NT-USB", address = "card=1"))
    assertEquals(41, matchDevice(saved, now)?.id)
}
@Test fun addressChangeFallsBackToTypeAndName()   // same type+name, new address → still matched
@Test fun missingDeviceIsNull()                    // no option with that type+name → null
```

- [ ] **Step 2: Run `JVM(*SettingsTest)`.** Expected: compile FAIL.
- [ ] **Step 3: Implement it.** The view model picks devices in this order: `matchDevice(saved)`, else the first available. A user pick writes back `option.key()`. Mode and processing persist the same way.
- [ ] **Step 4: Run `JVM(*SettingsTest)` and `JVM(*DeviceLabelTest)`.** Expected: PASS.
- [ ] **Step 5: Run `ALL`, then commit** with `feat(data): datastore settings, device preferences by snapshot`.

### Task 5: Session request and controller persistence

**Files:**
- Modify: `session/SessionController.kt`, `AppGraph.kt`, `MainActivity.kt`, `ui/Phase0Screen.kt` (call sites; the preset picker is removed, and processing comes from settings)
- Delete: `diagnostics/RouteReport.kt`, superseded by the `sessions` table
- Test: `app/src/androidTest/.../session/SessionEndToEndTest.kt` (reads Room instead of JSONL)

**Interfaces:**
- Consumes: `SessionDao` (Task 3), `ProcessingConfig` and `InputEffects` (Task 1), `InteractionMode` (Task 4).
- Produces:
  - `data class SessionRequest(val input: AudioDeviceOption, val output: AudioDeviceOption, val processing: ProcessingConfig, val mode: InteractionMode, val bitrate: Int)`
  - `SessionController(context: Context, scope: CoroutineScope, sessions: SessionDao, store: RecordingStore)`. Task 6 supplies `store`. Until then, this task passes a `RecordingStore` built on the current file logic.
  - `fun start(request: SessionRequest)`, `fun toggle(request: SessionRequest)`, `fun stop()`
  - `SessionUi` gains `activeSinceWall: Long?`, `sessionId: String?` and `mode: InteractionMode` (copied from the request; Task 15 uses it).
  - `appendReport` is replaced by `sessions.upsert(sessionEntity(...))`, written once at the end with the same fields as the old JSONL line plus `recordRingPeakFrames` and `appliedEffects`.

- [ ] **Step 1: Change `SessionEndToEndTest.defaultRouteSessionCompletes`** so that instead of reading `route-report.jsonl` it asserts `graph.db.sessionDao().all().first().finalState == "COMPLETED"` and `recordingId != null`.
- [ ] **Step 2: Run `DEVICE(…SessionEndToEndTest)`.** Expected: compile FAIL.
- [ ] **Step 3: Implement `SessionRequest` and the session upsert.** Make `doStart` and `finishSession` `suspend`. They already run on `confined`.
- [ ] **Step 4: Run `DEVICE(…SessionEndToEndTest)` and `JVM(*)`.** Expected: PASS.
- [ ] **Step 5: Commit** with `refactor(session): session request, history in room`.

### Task 6: Recording store, ADTS sidecar, and SAF export

**Files:**
- Create: `recording/Adts.kt`, `recording/RecordingStore.kt`, `platform/SafStorage.kt`
- Modify: `recording/AacRecorder.kt` (optional `sidecar: File?`), `session/SessionController.kt` (uses the store), `AppGraph.kt` (`store`)
- Test: `app/src/test/.../recording/AdtsTest.kt`, `app/src/androidTest/.../recording/RecordingStoreTest.kt`

**Interfaces:**
- Produces:
  - `fun adtsHeader(frameBytes: Int, sampleRate: Int, channels: Int): ByteArray`. It returns 7 bytes for AAC-LC (profile 1), no CRC, and the sample-rate index from the standard table.
  - `AacRecorder(file, sampleRate, channelCount = 1, requestedBitRate = 192_000, sidecar: File? = null)`. Every non-config output buffer is also appended to `sidecar` as header plus payload, then flushed. `finish()` deletes the sidecar after `muxer.stop()` succeeds.
  - `typealias Exporter = suspend (file: File, displayName: String) -> Uri`. It throws `IOException` or `SecurityException` on failure.
  - `fun safExporter(context: Context, treeUri: Uri): Exporter`. It uses `DocumentsContract.createDocument(resolver, docUri, "audio/mp4", displayName)` and then a stream copy. After copying it compares the destination size with `file.length()` and throws `IOException` on a mismatch.
  - `data class PendingTake(val id: String, val file: File, val sidecar: File, val displayName: String)`
  - `class RecordingStore(private val dir: File, private val dao: RecordingDao, private val exporter: suspend () -> Exporter?)`, with these methods:
    - `suspend fun begin(now: Long, bitrate: Int): PendingTake`. It creates `dir/<id>.m4a` and `.aac`, inserts a RECORDING row named `cm-yyyyMMdd-HHmmss`, and returns the take.
    - `suspend fun complete(take: PendingTake, status: RecordingStatus, probe: ProbeResult?): RecordingEntity`. It updates the row. When the status is COMPLETED or INCOMPLETE it then tries to export: on success it sets `fileUri` = the SAF URI, `exported` = true, and deletes the local file; on failure it keeps the `file://` URI with `exported` = false.
    - `suspend fun discard(take: PendingTake)`. For too-short takes: deletes the files and the row.
    - `suspend fun fail(take: PendingTake, message: String)`. Deletes the files and keeps a FAILED row with no file, so the library can show it.
    - `suspend fun retryExports(): Int`. Returns how many takes were exported.
  - New `SessionUi.message` copy: `"Saved in app storage — choose a folder to move it"`.

- [ ] **Step 1: Write the failing JVM `AdtsTest`**

```kotlin
@Test fun headerFor48kMono() = assertArrayEquals(
    byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x4C, 0x40, 0x20, 0x1F, 0xFC.toByte()), adtsHeader(256, 48_000, 1))   // 256 + 7 = 263 frame length
@Test fun unsupportedRateThrows() { assertThrows(IllegalArgumentException::class.java) { adtsHeader(10, 12_345, 1) } }
```

- [ ] **Step 2: Run `JVM(*AdtsTest)`.** Expected: compile FAIL. Then implement `Adts.kt`, re-run, and expect PASS.

- [ ] **Step 3: Write the failing device `RecordingStoreTest`.** It uses an in-memory DB, a temp `dir`, and these exporters: `copyInto(tmpTree)`, `{ throw IOException("gone") }`, and `null`.

```kotlin
@Test fun completedTakeIsExportedAndLocalFileRemoved()   // exported=true, fileUri starts with "file://${tmpTree}", local file gone
@Test fun exportFailureKeepsTakeInAppStorage()           // exporter throws → exported=false, fileUri == take.file.toUri(), file exists, status COMPLETED
@Test fun noFolderKeepsTakeInAppStorage()                // exporter null → same as above
@Test fun retryExportsMovesPendingTakes()                // fail first, then swap exporter → retryExports() == 1 and row exported
@Test fun discardRemovesRowAndFiles()
@Test fun sidecarIsDeletedAfterSuccessfulFinish()        // AacRecorder with sidecar, 1 s of tone → finish → sidecar !exists, m4a probes ~1 s
```

- [ ] **Step 4: Run `DEVICE(…RecordingStoreTest)`.** Expected: compile FAIL.
- [ ] **Step 5: Implement the store and `safExporter`, and wire the controller.**
  - `begin` runs in `doStart` before streams start.
  - `finishSession` calls `discard`, `fail` or `complete` from the status.
  - `SessionUi.lastRecording` becomes `lastRecordingId: String?`.
  - The `exporter` lambda reads `settings.folderUri` and returns `safExporter`, or null.
- [ ] **Step 6: Run `DEVICE(…RecordingStoreTest)`, `DEVICE(…SessionEndToEndTest)` and `JVM(*)`.** Expected: PASS.
- [ ] **Step 7: Commit** with `feat(recording): app-private takes with ADTS sidecar, SAF export with fallback`.

### Task 7: Crash recovery on launch

**Files:**
- Create: `recording/Recovery.kt`
- Modify: `CommentaryMicApp.kt` (run recovery on `appScope` at start, before any session can begin), `session/SessionController.kt` (refuse start until `recoveryDone`)
- Test: `app/src/androidTest/.../recording/RecoveryTest.kt`

**Interfaces:**
- Consumes: `RecordingDao.inStatus`, `RecordingStore.retryExports`, `probeM4a`
- Produces:
  - `fun remuxAdts(sidecar: File, out: File): ProbeResult?`. It uses `MediaExtractor(sidecar)` (ADTS is supported) and `MediaMuxer(MPEG_4)` to copy every sample. It returns the probe of `out`, or null on failure.
  - `suspend fun recoverInterrupted(dao: RecordingDao, store: RecordingStore): RecoveryReport`. Each PREPARING or RECORDING row becomes INCOMPLETE with the probe's duration if `remuxAdts` succeeds and the probe is at least 100 ms. Otherwise it becomes FAILED, and its files are deleted. After that, `retryExports()` runs.
  - `data class RecoveryReport(val recovered: Int, val failed: Int, val exported: Int)`
  - When the report is non-empty, the Live screen shows a one-time message: `"Recovered N unfinished recording(s)"`.

- [ ] **Step 1: Write the failing `RecoveryTest`**

```kotlin
@Test fun interruptedTakeIsRecoveredAsIncomplete()   // write 2 s of ADTS frames via AacRecorder(sidecar) without finish(); row RECORDING → recover → INCOMPLETE, durationMs in 1800..2200, file probes
@Test fun unrecoverableTakeIsMarkedFailed()          // row RECORDING, sidecar missing → FAILED, files gone
@Test fun completedTakesAreUntouched()
@Test fun recoveryNeverYieldsCompleted()             // any input → no row ends COMPLETED that started RECORDING
```

- [ ] **Step 2: Run `DEVICE(…RecoveryTest)`.** Expected: compile FAIL.
- [ ] **Step 3: Implement it.** The test simulates a kill by abandoning the recorder: no `finish()` call, and `release()` through reflection is not needed. The codec is simply dropped.
- [ ] **Step 4: Run `DEVICE(…RecoveryTest)`.** Expected: 4/4 PASS.
- [ ] **Step 5: Manual kill check.** Start a toggle session on the device, run `adb_ shell am kill com.commentarymic.app` after 5 s (use `am force-stop` if `kill` is refused while foreground), then relaunch. Expected: the library shows the take as INCOMPLETE, it plays about 5 s, and the message appears.
- [ ] **Step 6: Commit** with `feat(recording): recover interrupted takes from the ADTS sidecar`.

### Task 8: Foreground service with a Live Update notification

**Files:**
- Create: `service/SessionService.kt`, `service/SessionNotification.kt`
- Modify:
  - `AndroidManifest.xml`: permissions `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `POST_PROMOTED_NOTIFICATIONS`, plus `<service android:name=".service.SessionService" android:foregroundServiceType="microphone" android:exported="false"/>`
  - `MainActivity.kt`: `onStop` stops only HOLD sessions.
  - `LiveViewModel`/`MainActivity`: toggle start calls `SessionService.start(context)`.
- Test: `app/src/test/.../service/SessionNotificationTest.kt`; `app/src/androidTest/.../BackgroundStopTest.kt` becomes `BackgroundSessionTest.kt`

**Interfaces:**
- Consumes: `SessionUi` (`state`, `input`, `output`, `activeSinceWall`), `AppGraph.controller`
- Produces:
  - `data class NotificationContent(val title: String, val text: String, val shortCriticalText: String?, val chronometerBase: Long?, val warning: Boolean, val showStop: Boolean)`
  - `fun notificationContent(ui: SessionUi): NotificationContent?`. It returns null when the state is terminal or IDLE. Exact copy:
    - ACTIVE: title `"On air"`, text `"<input> → <output>"`, chip null (the chronometer shows), base `activeSinceWall`, stop shown.
    - OUTPUT_LOST: title `"Recording — speaker disconnected"`, text `"Monitoring stopped. Recording continues."`, chip `"REC"`, warning, stop shown.
    - STOPPING/FINALIZING: title `"Saving recording…"`, text = the output label, chip `""`, no stop.
  - `fun buildSessionNotification(context, content: NotificationContent): Notification`. It uses NotificationCompat with channel `session` (IMPORTANCE_DEFAULT, silent), `setOngoing(true)`, `setRequestPromotedOngoing(true)`, `setUsesChronometer(base != null)`, `setWhen(base)`, `setShortCriticalText(chip)`, a content intent that opens MainActivity, and a "Stop" action that sends `ACTION_STOP` to the service. It is never colorized and never uses a custom view, which are Live Update requirements.
  - `class SessionService : LifecycleService`, with `companion fun start(context)` and `const val ACTION_STOP`. In `onStartCommand` it calls `startForeground(ID, notification, FOREGROUND_SERVICE_TYPE_MICROPHONE)`. It collects `controller.ui`, updates the notification on each change, and calls `stopForeground(STOP_FOREGROUND_REMOVE)` and `stopSelf()` once `notificationContent` returns null. `ACTION_STOP` calls `controller.stop()`.

- [ ] **Step 1: Write the failing JVM `SessionNotificationTest`**

```kotlin
@Test fun activeShowsOnAirWithChronometer()     // title "On air", text "Built-in mic → Speaker", chronometerBase == activeSinceWall, showStop
@Test fun outputLostWarnsAndKeepsStop()          // title "Recording — speaker disconnected", shortCriticalText "REC", warning, showStop
@Test fun finalizingHasNoStop()                  // title "Saving recording…", showStop false
@Test fun terminalStatesHaveNoNotification()     // COMPLETED, FAILED, IDLE → null
```

- [ ] **Step 2: Run `JVM(*SessionNotificationTest)`.** Expected: compile FAIL. Then implement `notificationContent`, re-run, and expect PASS.

- [ ] **Step 3: Write the failing device `BackgroundSessionTest`**

```kotlin
@Test fun toggleSessionSurvivesBackground()  // launch activity, start TOGGLE via controller + SessionService.start, press HOME (UiDevice.pressHome), wait 3 s → state ACTIVE, inputFrames still rising
@Test fun notificationRequestsPromotion()    // NotificationManager.activeNotifications has id ID; extras EXTRA_REQUEST_PROMOTED_ONGOING == true; on API ≥ 36: notification.hasPromotableCharacteristics()
@Test fun stopActionEndsSession()            // send ACTION_STOP intent → state COMPLETED within 3 s, notification gone
@Test fun holdSessionStillEndsInBackground() // HOLD start, pressHome → COMPLETED/FAILED (the old I4 guarantee)
```

- [ ] **Step 4: Run `DEVICE(com.commentarymic.app.BackgroundSessionTest)`.** Expected: FAIL. Add `androidx.test.uiautomator` to androidTest dependencies; check its version on Google Maven first.
- [ ] **Step 5: Implement the service, manifest, notification builder and view-model wiring.** The POST_NOTIFICATIONS request moves to onboarding (Task 11). Until then the test grants it with `GrantPermissionRule`.
- [ ] **Step 6: Run `DEVICE(…BackgroundSessionTest)`.** Expected: 4/4 PASS. On the device, take a screenshot with the device tools while a toggle session runs and the app is in the background. Expected: the status-bar chip shows the chronometer and the notification shows Stop.
- [ ] **Step 7: Commit** with `feat(service): microphone foreground service with live update notification`.

### Task 9: Interruptions and storage guard

**Files:**
- Create: `session/Interruptions.kt`, `platform/Storage.kt`
- Modify: `session/SessionController.kt`, `recording/AacRecorder.kt` (`recordingStatus` takes `TakeIntegrity`)
- Test: `app/src/test/.../session/InterruptionsTest.kt`, `app/src/test/.../recording/PcmAndStatusTest.kt`, `app/src/androidTest/.../session/InterruptionEndToEndTest.kt`

**Interfaces:**
- Produces:
  - `data class TakeIntegrity(val overflowFrames: Long = 0, val inputXRuns: Long = 0, val inputLost: Boolean = false, val silenced: Boolean = false)`
  - `fun recordingStatus(framesEncoded: Long, integrity: TakeIntegrity, error: Throwable?): RecordingStatus`. Any integrity flag gives INCOMPLETE. Fewer than `MIN_RECORDING_FRAMES` frames, or an error, gives FAILED.
  - `sealed interface Interruption`, with cases `FocusLost`, `FocusLostTransient`, `CallStarted`, `CaptureSilenced`, `LowStorage(freeBytes: Long)`.
  - `enum class InterruptionAction { STOP_AND_FINALIZE, WARN_AND_CONTINUE, MARK_INCOMPLETE }`
  - `fun actionFor(i: Interruption): InterruptionAction`. FocusLost, CallStarted and LowStorage map to STOP_AND_FINALIZE. FocusLostTransient maps to WARN_AND_CONTINUE. CaptureSilenced maps to MARK_INCOMPLETE.
  - `fun messageFor(i: Interruption): String`, with exact copy:
    - FocusLost → `"Another app took over audio — recording stopped and saved"`
    - CallStarted → `"Phone call — recording stopped and saved"`
    - LowStorage → `"Storage almost full — recording stopped and saved"`
    - FocusLostTransient → `"Another app is playing sound — monitoring may be interrupted"`
    - CaptureSilenced → `"Android muted the microphone — this part of the recording is silent"`
  - `const val START_MIN_FREE_BYTES = 50L * 1024 * 1024` and `const val STOP_FREE_BYTES = 10L * 1024 * 1024`
  - `fun freeBytes(dir: File): Long` (StatFs)
  - `class InterruptionMonitor(context: Context)`, with `fun events(): Flow<Interruption>` (a callbackFlow that cleans up on cancel):
    - It requests `AudioFocusRequest(AUDIOFOCUS_GAIN)` with `USAGE_MEDIA` and `CONTENT_TYPE_SPEECH`. LOSS maps to FocusLost. LOSS_TRANSIENT and LOSS_TRANSIENT_CAN_DUCK map to FocusLostTransient.
    - `addOnModeChangedListener`: MODE_IN_CALL or MODE_IN_COMMUNICATION maps to CallStarted.
    - `registerAudioRecordingCallback`: any active config with `isClientSilenced` maps to CaptureSilenced. Check on the device that the app sees its own configuration.
    - The controller collects it while live and polls `freeBytes` every 10th tick.
  - Oboe output stream: set `Usage::Media` and `ContentType::Speech` explicitly (PRD §15 open decision).
  - `doStart` refuses with SetupFailed and the message `"Not enough free storage to record (need 50 MB)"` when `freeBytes < START_MIN_FREE_BYTES`.

- [ ] **Step 1: Write the failing JVM `InterruptionsTest` and update `PcmAndStatusTest` to `TakeIntegrity`**

```kotlin
@Test fun callStopsAndFinalizes() = assertEquals(STOP_AND_FINALIZE, actionFor(Interruption.CallStarted))
@Test fun transientLossOnlyWarns() = assertEquals(WARN_AND_CONTINUE, actionFor(Interruption.FocusLostTransient))
@Test fun silencedCaptureMarksIncomplete() = assertEquals(MARK_INCOMPLETE, actionFor(Interruption.CaptureSilenced))
@Test fun startRefusedUnder50MiB() { assertFalse(canStartRecording(START_MIN_FREE_BYTES - 1)); assertTrue(canStartRecording(START_MIN_FREE_BYTES)) }
@Test fun lowStorageStopsAndFinalizes() = assertEquals(STOP_AND_FINALIZE, actionFor(Interruption.LowStorage(STOP_FREE_BYTES - 1)))
@Test fun silencedTakeIsIncomplete() = assertEquals(INCOMPLETE, recordingStatus(48_000, TakeIntegrity(silenced = true), null))
```

- [ ] **Step 2: Run `JVM(*InterruptionsTest)` and `JVM(*PcmAndStatusTest)`.** Expected: compile FAIL. Implement the pure parts, then expect PASS.
- [ ] **Step 3: Write the failing device `InterruptionEndToEndTest`.** The controller takes `interruptions: Flow<Interruption>` as a constructor parameter, defaulting to `InterruptionMonitor(context).events()`, so the test can feed a `MutableSharedFlow`.

```kotlin
@Test fun callStartedStopsAndFinalizes()     // TOGGLE session ACTIVE 1 s → emit CallStarted → COMPLETED, message "Phone call — recording stopped and saved", take exported/kept
@Test fun silencedThenStopIsIncomplete()     // emit CaptureSilenced → stop → lastStatus INCOMPLETE
@Test fun transientLossKeepsSessionLive()    // emit FocusLostTransient → state stays ACTIVE, warning message shown
```

- [ ] **Step 4: Implement the monitor and controller wiring, run `DEVICE(…InterruptionEndToEndTest)`, and expect 3/3 PASS.**
- [ ] **Step 5: Manual check.** During a background toggle session, play music in another app. Expected: the transient warning, or a stop on permanent loss, as observed. Record the observed transition in `docs/phase0/route-report.md`.
- [ ] **Step 6: Commit** with `feat(session): audio focus, call, silencing and storage interruptions`.

---

# Phase 3: UX

Before writing any UI code in Tasks 10–16, invoke `frontend-design:frontend-design`. Its brief is "broadcast talk-switch control surface for event commentators, Material 3 with dynamic color". The Phase 0 "on air" talk key stays the one loud element.

### Task 10: App shell, theme, and onboarding gate

**Files:**
- Create: `ui/AppShell.kt`, `ui/theme/Theme.kt`
- Modify: `MainActivity.kt` (`setContent { AppShell(graph) }`), `app/src/main/res/values/themes.xml` (a Material3 DayNight NoActionBar parent, so there's no white flash)
- Test: `app/src/androidTest/.../ui/AppShellTest.kt`

**Interfaces:**
- Produces:
  - `enum class Tab { LIVE, RECORDINGS, SETTINGS }`
  - `@Composable fun AppShell(settings: AppSettings, onboarding: @Composable () -> Unit, live: @Composable () -> Unit, recordings: @Composable () -> Unit, settingsScreen: @Composable (openDiagnostics: () -> Unit) -> Unit, diagnostics: @Composable (back: () -> Unit) -> Unit)`. It shows `onboarding` until `settings.onboardingDone`, then a `NavigationBar` with three tabs. The tab is held in `rememberSaveable`. Diagnostics is a full-screen overlay with `BackHandler`.
  - `@Composable fun CommentaryMicTheme(mode: ThemeMode, content)`. It uses dynamic color (API 31+), and the mode chooses light or dark.

- [ ] **Step 1: Write the failing `AppShellTest`**

```kotlin
@Test fun onboardingShownUntilDone()        // onboardingDone=false → node "onboarding" exists, nav bar absent
@Test fun tabsSwitchContent()               // done=true → click "Recordings" → node "recordings" displayed
@Test fun diagnosticsBackReturnsToSettings()
@Test fun darkModeAppliesDarkScheme()       // ThemeMode.DARK → MaterialTheme.colorScheme.background luminance < 0.2
```

- [ ] **Step 2: Run `DEVICE(…AppShellTest)`.** Expected: FAIL. Implement, re-run, and expect PASS.
- [ ] **Step 3: Commit** with `feat(ui): app shell, themes, onboarding gate`.

### Task 11: Onboarding (PRD §7.1)

**Files:**
- Create: `ui/onboarding/OnboardingScreen.kt`
- Modify: `MainActivity.kt` (permission and `OpenDocumentTree` launchers passed in as lambdas), `platform/SafStorage.kt` (`fun persistFolder(context, uri)` calls `takePersistableUriPermission` with READ|WRITE)
- Test: `app/src/androidTest/.../ui/OnboardingScreenTest.kt`

**Interfaces:**
- Produces:
  - `enum class OnboardingStep { WELCOME, MICROPHONE, NOTIFICATIONS, DEVICES, FOLDER, MODE, TEST }`
  - `fun nextStep(step: OnboardingStep, sdk: Int): OnboardingStep?`. It skips NOTIFICATIONS when `sdk < 33` and returns null after TEST.
  - `@Composable fun OnboardingScreen(state: OnboardingState, actions: OnboardingActions)`. `OnboardingActions` holds `requestMic`, `requestNotifications`, `pickFolder`, `selectInput`, `selectOutput`, `selectMode`, `startTest`, `stopTest`, `finish`.
  - The TEST step runs a 3 s monitoring session through the controller with `SessionRequest`. It shows the live `inputPeak` level meter, then discards the take. `RecordingStore.discard` is called because the request carries `test = true` (add `val test: Boolean = false` to `SessionRequest`).
  - The microphone step blocks progress until granted. A denial shows `"Microphone permission is required to start a session."`, which reuses the Phase 0 copy, plus an "Open settings" action.
  - Notifications and folder can be skipped. Skipping the folder keeps takes in app storage (Task 6 fallback).

- [ ] **Step 1: Write the failing `OnboardingScreenTest` and a JVM test for `nextStep`**

```kotlin
@Test fun notificationsSkippedBelow33() = assertEquals(OnboardingStep.DEVICES, nextStep(OnboardingStep.MICROPHONE, 32))
@Test fun lastStepEnds() = assertNull(nextStep(OnboardingStep.TEST, 36))
@Test fun micStepBlocksUntilGranted()   // compose: micGranted=false → "Continue" disabled
@Test fun folderStepCanBeSkipped()      // "Skip" → actions.finish not called, step advances to MODE
@Test fun finishMarksOnboardingDone()   // last step "Start using Commentary Mic" → finish invoked
```

- [ ] **Step 2: Run the tests.** Expected: FAIL. Implement, re-run, and expect PASS.
- [ ] **Step 3: Walk through it manually on the device** (agent-device, coordinates): fresh install, then grant mic, then notifications, pick a folder in the system picker, then run the test. Expected: the level meter moves while speaking, and the Live tab appears.
- [ ] **Step 4: Commit** with `feat(ui): onboarding with permissions, folder, mode and route test`.

### Task 12: Live screen

**Files:**
- Create: `ui/live/LiveScreen.kt` (evolved from `ui/Phase0Screen.kt`, which is deleted), `ui/live/LiveViewModel.kt` (replaces `Phase0ViewModel`)
- Modify: `MainActivity.kt` (keep-screen-on honors `settings.keepScreenOn`)
- Test: `app/src/androidTest/.../ui/LiveScreenTest.kt` (from `Phase0ScreenTest`)

**Interfaces:**
- Consumes: `SessionUi`, `AppSettings`, `SessionDao.outcomes`
- Produces:
  - `data class LiveState(val ui: SessionUi, val inputs: List<AudioDeviceOption>, val outputs: List<AudioDeviceOption>, val input: AudioDeviceOption?, val output: AudioDeviceOption?, val mode: InteractionMode, val pairHistory: PairHistory, val banner: String?)`
  - `data class PairHistory(val sessions: Int, val failures: Int)`
  - `fun pairHint(h: PairHistory): String?`. It returns null when `sessions == 0`. When `failures == 0` it returns `"Worked in ${sessions} earlier session(s)"`. Otherwise it returns `"Failed ${failures} of ${sessions} earlier sessions with this pair"`.
  - `LiveActions` = Phase0Actions minus `onSelectPreset`, plus `onInvalid: () -> Unit`, which Task 15 uses for haptics.
  - The screen shows:
    - input and output cards with availability. A card for a selected-but-missing device reads "Not connected", and starting is disabled.
    - the pair hint
    - the talk switch (as in Phase 0, with `mic-button`)
    - a level meter from `inputPeak`, the elapsed time, and route state
    - the status card, keeping the Phase 0 copy
    - a banner (recovery or interruption messages)
  - Configuration controls are disabled while live (FR-13).

- [ ] **Step 1: Port `Phase0ScreenTest` to `LiveScreenTest` and add tests**

```kotlin
@Test fun missingSelectedDeviceBlocksStart()   // output = null with saved key → "Not connected" shown, tapping mic → onInvalid called, onToggle not called
@Test fun pairHintShowsFailures() = assertEquals("Failed 1 of 3 earlier sessions with this pair", pairHint(PairHistory(3, 1)))
@Test fun levelMeterReflectsPeak()             // inputPeak 0.5 → progress semantics value 0.5
@Test fun bannerShown()                        // banner "Recovered 1 unfinished recording(s)" displayed
```

- [ ] **Step 2: Run `DEVICE(…LiveScreenTest)`.** Expected: FAIL. Implement, re-run, and expect PASS. Keep the Phase 0 tests green: hold drift, toggle and pickers.
- [ ] **Step 3: Commit** with `feat(ui): live screen with device availability, pair history, level meter`.

### Task 13: Recordings library (FR-09, PRD §7.3)

**Files:**
- Create: `ui/recordings/RecordingsScreen.kt`, `ui/recordings/RecordingsViewModel.kt`
- Modify: `platform/SafStorage.kt` (rename, delete, share)
- Test: `app/src/androidTest/.../ui/RecordingsScreenTest.kt`, `app/src/test/.../ui/RecordingFormatTest.kt`

**Interfaces:**
- Consumes: `RecordingDao.observeAll`, `RecordingStore.retryExports`
- Produces:
  - `fun formatSize(bytes: Long): String`. Gives `"0 B"`, `"1.5 MB"` (base 1024, one decimal), `"2.0 GB"`.
  - `fun statusLabel(r: RecordingEntity): String?`:
    - INCOMPLETE → `"Incomplete — audio was dropped or interrupted"`
    - FAILED → `"Recording failed"`
    - not exported → `"Saved in app storage — choose a folder to move it"`
    - COMPLETED and exported → null
  - `suspend fun renameRecording(context, r: RecordingEntity, newName: String): RecordingEntity`. It trims the name, rejects blank or `/` with `IllegalArgumentException`, and calls `DocumentsContract.renameDocument` (for a `file://` URI, `File.renameTo`). It stores the name the provider actually assigned.
  - `suspend fun deleteRecording(context, r)`. Deletes the document or file, then the row.
  - `fun shareIntent(r): Intent`. An `ACTION_SEND` with type `audio/mp4`, `EXTRA_STREAM` = the URI, and `FLAG_GRANT_READ_URI_PERMISSION`. A `file://` take is first exposed through `androidx.core.content.FileProvider`, with authority `${applicationId}.files` and a `res/xml/file_paths.xml` entry for `files/takes/`.
  - The player is a bottom sheet with play/pause and a seek `Slider`, using `MediaPlayer.setDataSource(context, uri)`. Playback position is polled every 200 ms while playing. Only one take plays at a time.
  - Each row shows the name, date and time, duration, size and status label. FAILED rows have no play button.
  - A pending-export row has a "Move to folder" action that runs `retryExports`, or opens the folder picker if no folder is set.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun sizes() { assertEquals("0 B", formatSize(0)); assertEquals("1.5 MB", formatSize(1_572_864)); assertEquals("2.0 GB", formatSize(2_147_483_648)) }
@Test fun incompleteIsDistinct() = assertEquals("Incomplete — audio was dropped or interrupted", statusLabel(row(INCOMPLETE, exported = true)))
@Test fun failedRowHasNoPlay()             // compose: FAILED row → no "Play" node
@Test fun renameRejectsSlash()             // renameRecording(r, "a/b") throws IllegalArgumentException
@Test fun deleteAsksForConfirmation()      // click Delete → dialog "Delete recording?" → Confirm → onDelete called once
@Test fun emptyStateShown()                // [] → "No recordings yet. Hold the mic on the Live tab to make one."
```

- [ ] **Step 2: Run the tests.** Expected: FAIL. Implement, re-run, and expect PASS.
- [ ] **Step 3: Manual check on the device:** record, play, seek, rename, share to Files, delete. Expected: each action works, and a rename shows in the system Files app.
- [ ] **Step 4: Commit** with `feat(ui): recordings library with playback, seek, rename, delete, share`.

### Task 14: Settings screen (PRD §7.4)

**Files:**
- Create: `ui/settings/SettingsScreen.kt`
- Test: `app/src/androidTest/.../ui/SettingsScreenTest.kt`

**Interfaces:**
- Consumes: `SettingsRepository`, `InputEffects` availability (a static `isAvailable()` check per effect)
- Produces: `@Composable fun SettingsScreen(settings: AppSettings, effectAvailability: Set<Effect>, rawSupported: Boolean, actions: SettingsActions, openDiagnostics: () -> Unit)`, organized in these sections:
  - **Session:** interaction mode, keep screen on.
  - **Recording:** folder (shows the folder name and a "Change" button), quality (128, 192 or 256 kbps).
  - **Processing:** noise suppression, echo cancellation, auto gain (an unavailable switch is disabled and reads "Not available on this device"), Raw (disabled with that text when `!rawSupported`), gain slider from −12 to +24 dB in 1 dB steps.
  - **Haptics:** master, plus four category switches that are disabled while master is off.
  - **Appearance:** theme System/Light/Dark.
  - **About:** a diagnostics entry and the version.
  - All controls are disabled while a session is live. Changes apply to the next session (FR-13).

- [ ] **Step 1: Write the failing `SettingsScreenTest`**

```kotlin
@Test fun unavailableEffectIsDisabledWithReason()  // effectAvailability = {NS} → "Echo cancellation" switch disabled, text "Not available on this device"
@Test fun hapticCategoriesFollowMaster()           // master off → four category switches disabled
@Test fun gainSliderSnapsToWholeDb()               // swipe → actions.setGain receives whole numbers in -12..24
@Test fun controlsLockedWhileLive()                // live=true → all toggles disabled
```

- [ ] **Step 2: Run the tests.** Expected: FAIL. Implement, re-run, and expect PASS.
- [ ] **Step 3: Commit** with `feat(ui): settings screen`.

### Task 15: Haptics (FR-018, HLD §8)

**Files:**
- Create: `haptics/Haptics.kt`, `haptics/HapticManager.kt`
- Modify: `AppGraph.kt` (`haptics`, plus a collector on `appScope` that maps controller transitions to haptics), `ui/live/LiveViewModel.kt` (`onInvalid` → INVALID_OPERATION)
- Test: `app/src/test/.../haptics/HapticsTest.kt`, `app/src/androidTest/.../haptics/HapticManagerTest.kt`

**Interfaces:**
- Produces:
  - `enum class HapticEvent { MICROPHONE_ACTIVATED, MICROPHONE_DEACTIVATED, TOGGLE_ACTIVATED, TOGGLE_DEACTIVATED, OUTPUT_DISCONNECTED, INPUT_DISCONNECTED, RECORDING_SAVED, INVALID_OPERATION }`, verbatim from HLD §8.1.
  - `enum class HapticCategory { ACTIVATION, DEACTIVATION, WARNING, COMPLETION }` and `val HapticEvent.category: HapticCategory`. INVALID_OPERATION belongs to WARNING.
  - `fun shouldPlay(e: HapticEvent, prefs: HapticPrefs): Boolean`
  - `fun hapticFor(before: SessionState, after: SessionState, mode: InteractionMode): HapticEvent?`:
    - startable → PREPARING: MICROPHONE_ACTIVATED (HOLD) or TOGGLE_ACTIVATED (TOGGLE)
    - ACTIVE or OUTPUT_LOST → STOPPING: MICROPHONE_DEACTIVATED or TOGGLE_DEACTIVATED
    - ACTIVE → OUTPUT_LOST: OUTPUT_DISCONNECTED
    - → INPUT_LOST: INPUT_DISCONNECTED
    - FINALIZING → COMPLETED: RECORDING_SAVED
    - anything else: null
  - `class HapticManager(context: Context)`, with `fun play(e: HapticEvent)`. It is non-blocking, using `vibrator.vibrate(effect, attrs)`, and returns immediately if `!vibrator.hasVibrator()`. The pattern table is a starting point to tune on the device:

| Event | Composition (primitive, scale, delayMs) | Fallback |
|---|---|---|
| MICROPHONE_ACTIVATED | CLICK 1.0 | EFFECT_CLICK |
| MICROPHONE_DEACTIVATED | QUICK_FALL 0.7 | EFFECT_TICK |
| TOGGLE_ACTIVATED | THUD 1.0 | EFFECT_HEAVY_CLICK |
| TOGGLE_DEACTIVATED | TICK 0.5 | EFFECT_TICK |
| OUTPUT_DISCONNECTED | CLICK 1.0, CLICK 1.0 @120 | EFFECT_DOUBLE_CLICK |
| INPUT_DISCONNECTED | THUD 1.0, CLICK 1.0 @80, CLICK 1.0 @80 | one-shot 200 ms max amplitude |
| RECORDING_SAVED | QUICK_RISE 0.4 | EFFECT_TICK |
| INVALID_OPERATION | TICK 1.0, TICK 1.0 @50 | EFFECT_DOUBLE_CLICK |

  - User actions (the first four events and INVALID) use `VibrationAttributes.USAGE_TOUCH`. Warnings and saves use `USAGE_NOTIFICATION`.
  - Use a composition only if `vibrator.areAllPrimitivesSupported(*primitives)`. Otherwise fall back to a predefined effect, then to a one-shot.

- [ ] **Step 1: Write the failing JVM `HapticsTest`**

```kotlin
@Test fun holdStartIsMicActivated() = assertEquals(MICROPHONE_ACTIVATED, hapticFor(IDLE, PREPARING, HOLD))
@Test fun toggleStopIsToggleDeactivated() = assertEquals(TOGGLE_DEACTIVATED, hapticFor(ACTIVE, STOPPING, TOGGLE))
@Test fun outputLossWarns() = assertEquals(OUTPUT_DISCONNECTED, hapticFor(ACTIVE, OUTPUT_LOST, TOGGLE))
@Test fun saveIsSubtleSuccess() = assertEquals(RECORDING_SAVED, hapticFor(FINALIZING, COMPLETED, HOLD))
@Test fun failedSaveIsSilent() = assertNull(hapticFor(FINALIZING, FAILED, HOLD))
@Test fun masterOffSilencesAll() = assertTrue(HapticEvent.entries.none { shouldPlay(it, HapticPrefs(master = false)) })
@Test fun warningsCategoryGatesInvalid() = assertFalse(shouldPlay(INVALID_OPERATION, HapticPrefs(warnings = false)))
```

- [ ] **Step 2: Run `JVM(*HapticsTest)`.** Expected: FAIL. Implement, re-run, and expect PASS.
- [ ] **Step 3: Write `HapticManagerTest`.** `play()` for every event returns in under 5 ms and never throws, including with a `Vibrator` whose `hasVibrator()` is false (use `context.getSystemService(VibratorManager)`; check that the real device path runs).
- [ ] **Step 4: Run `DEVICE(…HapticManagerTest)`.** Expected: PASS. Then feel each pattern on the Pixel 6 and adjust the table values only. Record the final values in the route report.
- [ ] **Step 5: Commit** with `feat(haptics): semantic haptic events with capability fallbacks`.

### Task 16: Diagnostics screen (FR-17)

**Files:**
- Create: `ui/diagnostics/DiagnosticsScreen.kt`
- Modify: `platform/SafStorage.kt` (`fun shareSessionReport(context, sessions: List<SessionEntity>): Intent`, which writes `cache/session-report.jsonl` and shares it through the FileProvider)
- Test: `app/src/test/.../ui/DiagnosticsFormatTest.kt`

**Interfaces:**
- Produces:
  - `fun sessionToJson(s: SessionEntity): JSONObject`, with exactly the entity's field names as keys.
  - `@Composable fun DiagnosticsScreen(ui: SessionUi, recent: List<SessionEntity>, onShare: () -> Unit, back: () -> Unit)`. It shows the live counters (every `EngineStats` field, with sample rate, bursts and latency split in/out) and the last 50 sessions (pair, final state, route, latency, underruns, overflow, startup/finalize ms).
  - The share action carries the JSONL file and nothing else. It is local until the user shares it (NFR-08).

- [ ] **Step 1: Write the failing test.** `sessionToJson(sample).keys().asSequence().toSet() == SessionEntity field names` (list them literally), and `JSONObject.NULL` is used for null timestamps.
- [ ] **Step 2: Run `JVM(*DiagnosticsFormatTest)`.** Expected: FAIL. Implement, re-run, and expect PASS.
- [ ] **Step 3: Commit** with `feat(ui): diagnostics screen and session report export`.

---

# Phase 4: Reliability

### Task 17: Startup and finalization timing (NFR-05, NFR-06)

**Files:**
- Modify: `session/SessionController.kt`, which measures `startupMs` (StartRequested → ACTIVE, monotonic clock) and `finalizeMs` (StopRequested → terminal), stores both in `SessionEntity`, and shows them in diagnostics.
- Test: `app/src/androidTest/.../session/TimingTest.kt`

- [ ] **Step 1: Write the failing `TimingTest`.** Run 10 default-route sessions of 2 s each. Assert that every `startupMs` and `finalizeMs` is non-null, that the median `startupMs` is under 250 and the median `finalizeMs` is under 2000. Print the distribution for the report.
- [ ] **Step 2: Run `DEVICE(…TimingTest)`.** Expected: compile FAIL. Implement it, then expect PASS. If a median target is missed, profile and fix before continuing (likely suspects: `nativeStart`, the SAF copy, `probeM4a`). Do not loosen the threshold.
- [ ] **Step 3: Commit** with `feat(session): startup and finalization timing`.

### Task 18: Accessibility pass (NFR-07, FR-16)

**Files:**
- Modify: the UI files found by the tests below.
- Test: `app/src/androidTest/.../ui/AccessibilityTest.kt`

- [ ] **Step 1: Write the failing `AccessibilityTest`**

```kotlin
@Test fun everyClickableHasLabel()           // each screen: all nodes with OnClick have ContentDescription or Text
@Test fun touchTargetsAtLeast48dp()          // all clickable nodes: width and height ≥ 48.dp (assertTouchWidthIsAtLeast / Height)
@Test fun fontScale2DoesNotClipTalkSwitch()  // DeviceConfigurationOverride.FontScale(2f) → "mic-button" text fully displayed, status texts not truncated (no TextLayoutResult overflow)
@Test fun stateIsNotColorOnly()              // live state → text "Live" present besides colour
```

- [ ] **Step 2: Run, fix each failure at its source, and re-run.** Expected: PASS.
- [ ] **Step 3: Run a TalkBack walkthrough on the device.** Enable TalkBack with `adb_ shell settings put secure enabled_accessibility_services …`. Expected: each screen is navigable, and the mic toggles through its accessibility action.
- [ ] **Step 4: Commit** with `fix(a11y): labels, touch targets, font scaling`.

### Task 19: Hardware matrix and stress runs [needs you]

These steps need physical devices and your hands. They run together at the end, so nothing earlier waits on them. Results go into `docs/phase0/route-report.md`, which is renamed `docs/route-report.md`.

**Files:**
- Modify: `docs/route-report.md`
- Create: `docs/compatibility.md`, the user-facing list of supported and unreliable combinations.

- [ ] **Step 1: The HLD §14 route matrix.** For each combination below, run a 60 s toggle session and record route verification, actual device, latency (the app's estimate plus an OboeTester round-trip measurement), underruns, overflow and file validity:
  - built-in mic → speaker, A2DP, wired, USB
  - USB mic → Bluetooth, USB
  - Bluetooth mic → speaker
- [ ] **Step 2: Disconnect tests on each external route.**
  - Unplug the output mid-session. Expected: OUTPUT_LOST, the recording continues, there is no resume on replug, and the double-pulse haptic plays.
  - Unplug the input. Expected: INPUT_LOST, the take is INCOMPLETE and playable, and the strong-warning haptic plays.
- [ ] **Step 3: Reliability.**
  - A 30 min background toggle session with the screen off. Expected: COMPLETED, 0 overflow, about 1800 s of audio.
  - Process kill and recovery (Task 7, Step 5) on the release build.
  - Revoke the folder: remove the SAF grant in system settings or delete the folder, then record. Expected: "Saved in app storage".
  - A phone call during a session, from a second phone. Expected: stopped and saved.
- [ ] **Step 4: SAF provider tests.** Local Downloads, an SD card or USB storage if present, and Google Drive if installed. Record which ones export successfully.
- [ ] **Step 5: Write `docs/compatibility.md`** from the results, closing HLD §16's "documented list of unsupported or unreliable route combinations". Commit with `docs: hardware matrix, compatibility list`.

---

# Phase 5: Release preparation

### Task 20: Release build

**Files:**
- Modify: `app/build.gradle.kts` (the `release` build type gets `isMinifyEnabled = true` and `isShrinkResources = true`; add `signingConfigs.release`, read from a gitignored `keystore.properties`; add `versionCode = 1` and `versionName = "1.0.0"`), `.gitignore` (`keystore.properties`, `*.jks`)
- Create: `app/proguard-rules.pro` with `-keep class com.commentarymic.app.audio.NativeEngine { native <methods>; }`

- [ ] **Step 1: [needs you]** Create an upload keystore (`keytool -genkeypair -v -keystore ~/keys/commentary-mic.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000`) and write `keystore.properties` (storeFile, storePassword, keyAlias, keyPassword). Passwords are entered through the secret prompt, never typed in chat.
- [ ] **Step 2: Run `JAVA_HOME=… ./gradlew :app:assembleRelease :app:lintRelease`.** Expected: BUILD SUCCESSFUL with 0 lint errors.
- [ ] **Step 3: Release smoke test.** Install the release APK, then run a hold, a toggle, a background session, playback and recovery. Expected: all work. An R8 crash in JNI means the keep rule is missing.
- [ ] **Step 4: Commit** with `build: release build with R8 and signing config`.

### Task 21: Policy and release documentation

**Files:**
- Create: `docs/release/privacy-policy.md`, `docs/release/play-data-safety.md`, `docs/release/fgs-declaration.md`, `docs/release/checklist.md`

- [ ] **Step 1: Write `privacy-policy.md`.** Audio and recordings stay on the device unless the user shares them. There is no network permission, no analytics and no account. It lists the permissions the app requests and why.
- [ ] **Step 2: Write `play-data-safety.md`.** No data is collected or shared. Audio is processed on the device only.
- [ ] **Step 3: Write `fgs-declaration.md`.** The microphone foreground-service justification for Play Console: user-initiated live monitoring and recording that continues while the screen is off, plus a script for the required demo video.
- [ ] **Step 4: Write `checklist.md`.**
  - Target SDK equals Play's current requirement (check with Context7 at release time).
  - The manifest has no `INTERNET` permission (`aapt dump permissions app-release.apk | grep -c INTERNET` gives `0`).
  - All `ALL` tests are green and lint is clean.
  - The compatibility doc is linked from the store listing.
  - The demo video is recorded **[needs you]**.
  - A Play Console internal-testing upload **[needs you]**.
- [ ] **Step 5: Verify:** `aapt dump permissions` on the release APK shows RECORD_AUDIO, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE, POST_NOTIFICATIONS and POST_PROMOTED_NOTIFICATIONS, and no INTERNET. Commit with `docs: release policy and checklist`.

---

## Final verification

- [ ] **Run `ALL`.** Expected: green. Sonar: 0 new issues across every changed Kotlin file.
- [ ] **Walk through the MVP acceptance criteria (PRD §12) on the device,** ticking each with the test or manual step that proves it:
  - enumeration and selection (Tasks 4, 12)
  - independence (Task 19)
  - hold and toggle (Task 12)
  - monitoring (Task 19)
  - independent recording (Tasks 6, 19)
  - output loss and input loss (Task 19)
  - lock (Task 14)
  - library playback (Task 13)
  - haptics configurable (Tasks 14, 15)
  - M3 states (Tasks 10–14)
- [ ] **Run the whole-branch review** (one fresh reviewer on the most capable model), then use finishing-a-development-branch.
