<img src="docs/images/app-icon.svg" alt="Commentary Mic app icon" width="96" align="right">

# Commentary Mic

[![CI](https://github.com/AbdulRafay517/commentary_mic/actions/workflows/ci.yml/badge.svg)](https://github.com/AbdulRafay517/commentary_mic/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/AbdulRafay517/commentary_mic)](https://github.com/AbdulRafay517/commentary_mic/releases/latest)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

Commentary Mic turns an Android phone into a live microphone. You speak into the phone, hear yourself
through the speaker or headphones you pick, and get a local recording of the take. It works fully
offline: no account, no analytics, and no network permission.

It is built for commentary, announcements, small events and rehearsals, where a recording app alone
is not enough because you also need to be heard live.

## Features

- **Live monitoring.** The microphone plays through the output you choose, on a native low-latency engine.
- **Local recording.** Every session is saved as AAC-LC in an M4A file (48 kHz mono, 192 kbps by default), independent of the monitoring path.
- **Explicit routing.** Input and output are chosen separately. The app shows the device Android actually routed to and never switches devices on its own mid-session.
- **Hold or toggle.** Press and hold to talk, or tap to start and tap to stop. Toggle sessions keep running with the screen off, behind a notification with a Stop button.
- **Recordings library.** Play, seek, rename, delete and share takes. Optionally copy each take to a folder of your choice.
- **Safe takes.** If the output disconnects, recording continues. If the input disconnects, the take is saved. A take cut short by a crash is rebuilt on the next launch.
- **Processing switches.** Noise suppression, echo cancellation, auto gain and a microphone gain slider, each on its own control.
- **Haptics** for session start, stop and route loss, which you can turn off.

## Install

Download the latest `commentary-mic-<version>.apk` from the
[Releases page](https://github.com/AbdulRafay517/commentary_mic/releases/latest) and open it on your phone.
Android will ask you to allow installs from your browser or file manager.

Requirements: Android 12 or newer, on a 64-bit ARM (`arm64-v8a`) device.

Each release also carries a `.sha256` file. [SECURITY.md](SECURITY.md) shows how to check the APK's signing certificate.

### A note on latency

Wired, USB and built-in outputs give the lowest delay. Bluetooth speakers add their own buffering,
which the app can neither remove nor measure. Android's noise suppression and echo cancellation
also add roughly 40 ms on the devices tested; turn them off when delay matters more than cleanup.

## Privacy

The app does not request the `INTERNET` permission, so nothing can leave the phone unless you share it
yourself. The full policy is in [docs/release/privacy-policy.md](docs/release/privacy-policy.md).

| Permission | Why |
|---|---|
| Microphone | To hear you, for monitoring and recording. |
| Foreground service (microphone) | To keep a toggle session alive when you leave the app. |
| Notifications | To show the live session notification with its Stop button. |
| Vibration | For haptic feedback. |

## Build from source

You need JDK 17 and the Android SDK. Gradle downloads the rest (Android platform 37.1, NDK 30.0.16248370, CMake 3.30.4)
the first time, provided the SDK licenses are accepted.

```sh
git clone https://github.com/AbdulRafay517/commentary_mic.git
cd commentary_mic
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug         # install on a connected device
```

Tests, signing and the release process are covered in [CONTRIBUTING.md](CONTRIBUTING.md).

## How it works

```
Compose UI ── SessionController ── NativeEngine (JNI) ── C++ AudioEngine (Oboe / AAudio)
                    │
              Room + DataStore
           (sessions, settings)

microphone ── input stream ──┬── playback ring ── output stream ── speaker / headphones
                             └── record ring ──── AacRecorder (MediaCodec) ── M4A file
```

- `app/src/main/cpp` holds the real-time audio engine: two independent Oboe streams, with one lock-free ring buffer feeding playback and another feeding the recorder.
- `app/src/main/java/com/commentarymic/app` holds the Kotlin side: `session` (state machine), `audio` (devices and effects), `recording` (encoder, store, crash recovery), `service` (foreground service), `data` (Room and DataStore) and `ui` (Compose screens).

Design documents:

- [Product requirements](docs/brainstorming/PRD.md)
- [High-level design](docs/brainstorming/HLD.md)
- [Route and latency report, Pixel 6](docs/phase0/route-report.md)
- [Release checklist and Play Store paperwork](docs/release/)

## Versioning and changelog

Releases follow [Semantic Versioning](https://semver.org). Every change that users can notice is listed in
[CHANGELOG.md](CHANGELOG.md), and each GitHub release carries the matching section as its notes.

## License

Commentary Mic is released under the [MIT License](LICENSE).

It builds on [Oboe](https://github.com/google/oboe) and the [AndroidX](https://developer.android.com/jetpack/androidx)
libraries, both under the Apache License 2.0.
