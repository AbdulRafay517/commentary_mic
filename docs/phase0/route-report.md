# Commentary Mic — Phase 0 Route Report

**Device:** Google Pixel 6, Android 17 (stock-based)
**Build:** branch `phase0`, Oboe 1.11.2, AAudio low-latency, 48 kHz mono float, AAC-LC 192 kbps
**Source data:** `route-report.jsonl` lines pulled with `adb pull /sdcard/Android/data/com.commentarymic.app/files/route-report.jsonl`
**Status:** partial. Only the built-in route has been run so far; the routes that need external hardware are marked *untested*.

## Route matrix (HLD §14)

| Combination | Enumerated | Independent routing | Actual routed device | Latency estimate (in + queue + out) | OboeTester round trip | Underruns | Record overflow | Output-loss behaviour | Input-loss behaviour | File valid / duration |
|---|---|---|---|---|---|---|---|---|---|---|
| Built-in mic → earpiece | Yes (mic #21, earpiece #2) | Yes, verified | Requested ids reported back | 15.8 ms (5.4 + queue + 8.4) on a 30 min run; output latency was unreported on the first short runs | *untested* | 192 frames in 30 min | 0 | *untested* (earpiece can't be unplugged) | *untested* (built-in mic can't be removed) | Yes, 1810.2 s of 1810.7 s session |
| Built-in mic → built-in speaker | Yes | *untested*: risks acoustic feedback, needs a quiet test at low volume | — | — | — | — | — | — | — | — |
| Built-in mic → Bluetooth A2DP | *untested* | *untested* | — | — | — | — | — | — | — | — |
| Built-in mic → wired | *untested* | *untested* | — | — | — | — | — | — | — | — |
| USB mic → Bluetooth | *untested* | *untested* | — | — | — | — | — | — | — | — |
| USB mic → USB out | *untested* | *untested* | — | — | — | — | — | — | — | — |
| Bluetooth mic → phone speaker | *untested* | *untested*: expected to need SCO / `setCommunicationDevice` | — | — | — | — | — | — | — | — |

## Input presets (built-in mic → earpiece, 5 s toggle sessions, after the playback-cushion fix)

| Preset | Result | Input latency | Underrun frames | Trimmed | Record overflow |
|---|---|---|---|---|---|
| Light (VOICE_RECOGNITION) | COMPLETED, 5.9 s | 3.4 ms | 11 040 before stop-order fix, ~0 after | 0 | 0 |
| Raw (UNPROCESSED) | COMPLETED, 6.2 s | 3.2 ms | 11 040 before stop-order fix | 0 | 0 |
| Call-style (VOICE_COMMUNICATION) | COMPLETED, 5.9 s | 23.0 ms | 221 312 → 3 360 after cushion fix | 217 184 → 0 | 0 |
| Camcorder | COMPLETED, 5.8 s | 1.7 ms | 11 040 before stop-order fix | 0 | 0 |
| Generic | COMPLETED, 6.1 s | 3.1 ms | 10 944 before stop-order fix | 0 | 0 |

Call-style input delivers much larger callbacks than the output (about 23 ms against a few ms). The original playback cushion was sized from the output burst alone, so it trimmed and starved every cycle. The fixed policy sizes the cushion from both bursts and primes it before playing.

## Stress and interaction tests

| Test | Result |
|---|---|
| 30 min continuous session (NFR-04) | COMPLETED; 1810.2 s valid M4A; 192 underrun frames (~4 ms total), 0 trimmed, 0 overflow, 0 xruns; latency did not creep (trimmed stayed 0) |
| 20 hold/release cycles at 200 ms (fixed build) | 20/20 COMPLETED, 0 underruns, unique files, no crashes |
| 20 toggle start/stop cycles (~0.7 s each) | 20/20 COMPLETED, no crashes |
| Background during session | Session ends and finalizes (device test `BackgroundStopTest`) |
| Output loss mid-session | *untested* on hardware; covered by device test `closeOutputKeepsCaptureRunning` and the controller's loss policy tests |
| Input loss mid-session | *untested* on hardware |

## Unsupported or unreliable combinations

- None confirmed yet: only the built-in route has been run.
- Expected: Bluetooth SCO microphone input will route to the built-in mic unless SCO is set up with `setCommunicationDevice`, which selects input and output together. The app will report this as a route mismatch, as designed.

## HLD §16 exit criteria

| Criterion | Status |
|---|---|
| Input/output enumeration on the test device | Pass (built-in devices) |
| Measured route behaviour for the priority combinations | Partial: built-in only |
| Simultaneous capture and playback | Pass |
| Independent recording that survives output loss | Pass in device tests; hardware unplug untested |
| Explicit detection of input/output disconnects | Untested on hardware |
| Valid M4A finalization | Pass (30 min, rapid cycles, all presets) |
| No recording queue overflow under the agreed stress test | Pass (0 over 30 min) |
| Measured latency report for each tested route | Partial: estimate only; OboeTester round trip untested |
| Documented list of unsupported or unreliable combinations | Partial: pending hardware runs |

## Decisions for the LLD (from the data so far)

- **Playback cushion:** target = input burst + output burst; max = target + 2 × the larger burst; prime before playing and re-prime after an underrun. The output buffer stays at 2 × output burst.
- **Shutdown order:** stop the output before the input.
- **Preset default:** Light (VOICE_RECOGNITION). It has the lowest latency with no starvation. Call-style adds about 20 ms of input latency.
- **Output latency:** an open output with no timestamps reports its device buffer as a lower bound; the playback queue is added separately in the estimate. A later 300 ms earpiece test did report timestamps, so the null seen once is intermittent. Use OboeTester round-trip numbers per route as the reference.
- **Minimum take:** takes shorter than 100 ms are FAILED and deleted ("Recording too short"). A toggle double-tap still records about 200 ms, because stopping the input takes that long, so it is kept.
- **Recording status:** input xruns make a take INCOMPLETE, the same as ring overflow.
- **Mid-session reroute:** if Android moves a stream to a device other than the selected one, that side is treated as lost (no fallback route).
- **Record ring:** the 2 s ring had zero overflow over 30 min. Its peak fill level was not logged; add that metric in Phase 1 before resizing.
