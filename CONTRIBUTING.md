# Contributing

Bug reports and pull requests are welcome. For anything larger than a fix, open an issue first so we
can agree on the approach.

## Setup

- JDK 17
- Android SDK, with `ANDROID_HOME` set or `sdk.dir` in `local.properties`
- `g++` for the native host tests

## Tests

```sh
# Native host tests (plain asserts, no framework)
for t in app/src/main/cpp/test/*_test.cpp; do
  g++ -std=c++17 -O1 -Wall -Wextra -Iapp/src/main/cpp "$t" -o /tmp/host_test -lpthread && /tmp/host_test
done

# JVM unit tests and lint
./gradlew :app:testDebugUnitTest :app:lintRelease

# Device tests: need a connected phone, and they open the microphone
./gradlew :app:connectedDebugAndroidTest
```

CI runs the host tests, the unit tests, lint and a release build on every pull request. Device tests
cannot run in CI, so run them yourself when you touch audio, recording or UI code.

## Pull requests

- Keep a pull request to one change.
- Add a line to the `Unreleased` section of [CHANGELOG.md](CHANGELOG.md) for anything a user would notice.
- New logic comes with a test.

## Signing a release build locally

Release builds are signed when a `keystore.properties` file exists at the repository root. It is
git-ignored; never commit it or the keystore.

```properties
storeFile=/absolute/path/to/keystore.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Without the file, `./gradlew :app:assembleRelease` produces an unsigned APK.

## Cutting a release

The version lives in one place: `appVersion` in `gradle.properties`, as `MAJOR.MINOR.PATCH`.
`versionName` is that string and `versionCode` is `MAJOR * 10000 + MINOR * 100 + PATCH`.

1. Set `appVersion` in `gradle.properties`.
2. In `CHANGELOG.md`, rename `Unreleased` to `[X.Y.Z] - YYYY-MM-DD`, add a fresh empty `Unreleased`
   section above it, and update the links at the bottom.
3. Merge that to `main`.
4. Tag and push: `git tag vX.Y.Z && git push origin vX.Y.Z`.

The [release workflow](.github/workflows/release.yml) then runs the tests, checks that the tag matches
`appVersion` and that the changelog has a section for it, builds and signs the APK, and publishes a
GitHub release with the APK, its SHA-256 and the changelog section as notes.

The workflow reads the signing key from two repository secrets: `RELEASE_KEYSTORE_BASE64` and
`RELEASE_KEYSTORE_PASSWORD`. The key alias is `commentary-mic`.
