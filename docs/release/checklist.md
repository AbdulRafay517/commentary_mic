# Release checklist

- [ ] Target SDK meets Google Play's current requirement (look it up at release time; the app targets 36 and compiles against 37.1).
- [ ] No network permission: `aapt dump permissions app-release.apk | grep -c INTERNET` prints `0`.
- [ ] The release APK requests exactly: RECORD_AUDIO, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE, POST_NOTIFICATIONS, POST_PROMOTED_NOTIFICATIONS, VIBRATE.
- [ ] Host, JVM and device test suites are green; `./gradlew :app:lintRelease` reports 0 errors.
- [ ] Release smoke test on a device: hold session, toggle session, background session with the screen off, playback, crash recovery.
- [ ] `docs/compatibility.md` is written from the hardware matrix and linked from the store listing.
- [ ] Upload keystore created and backed up outside the repo; `keystore.properties` filled in (never committed).
- [ ] Privacy policy (`privacy-policy.md`) hosted at a public URL for the store listing.
- [ ] Data safety form filled in from `play-data-safety.md`.
- [ ] Foreground-service declaration filed from `fgs-declaration.md`. **[needs you]** Demo video recorded.
- [ ] **[needs you]** Signed bundle uploaded to Play Console internal testing.
