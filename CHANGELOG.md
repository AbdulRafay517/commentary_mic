# Changelog

All notable changes to Commentary Mic are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.1.0] - 2026-12-18

### Changed

- The bottom navigation is now a floating glass pill that pages scroll beneath, and its selected capsule follows your finger.
- Swipe left or right to move between Live, Recordings and Settings, with an animated transition whether you swipe or tap. Swiping is paused while you hold to talk.

## [1.0.0] - 2026-12-18

First release.

### Added

- Live microphone monitoring through an output you choose, on a low-latency native audio engine (Oboe/AAudio).
- Local recording of the microphone signal to AAC-LC in an M4A file (48 kHz mono, 192 kbps), independent of the monitoring path.
- Independent input and output selection, with the actual routed device verified and shown.
- Two ways to run a session: press and hold, or tap to toggle. Toggle sessions keep running in the background with a notification and a Stop button.
- Recordings library with playback, seeking, rename, delete and share, plus an optional copy of each take to a folder you pick.
- Crash recovery: a take interrupted by a crash or a kill is rebuilt on the next launch.
- Route-loss handling: losing the output stops monitoring but keeps recording; losing the input ends the session and saves the take.
- Optional noise suppression, echo cancellation and automatic gain, each with its own switch, and a software microphone gain.
- Contextual haptic feedback, which can be turned off.
- Onboarding, settings (devices, mode, quality, theme) and a diagnostics screen with a shareable session report.
- Fully offline: the app does not request the `INTERNET` permission.

[Unreleased]: https://github.com/AbdulRafay517/commentary_mic/compare/v1.1.0...HEAD
[1.1.0]: https://github.com/AbdulRafay517/commentary_mic/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/AbdulRafay517/commentary_mic/releases/tag/v1.0.0
