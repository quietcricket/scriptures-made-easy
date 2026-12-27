# Android Device Testing Design

## Goal

Add repeatable on-device regression checks for the core reader flow while the
Android UI is completed. The tests must run against the connected ADB device
and verify user-visible behavior, not implementation details.

## Scope

Use Android instrumentation tests with Compose UI testing. The tests will
launch the app from a clean database, wait for bundled seed content, and
assert that the shelf displays 心经. As reader and settings destinations are
implemented, the suite will add checks for opening a sutra, selecting a
translation style, restoring progress, changing a setting, and remaining
usable when remote sync fails.

## Design

The production app exposes stable Compose semantics: meaningful text and
content descriptions for controls, plus test tags only where text cannot
identify an element. Instrumentation tests use the real APK, Room database,
DataStore, bundled assets, and navigation. Network access is replaced only at
the repository boundary so tests deterministically exercise seed-first and
offline behavior.

A local command runs the test APK on any attached ADB device. Before a
device-flow run, the package is cleared or its test setup resets app data so
each test starts from a known state. JVM unit tests remain responsible for
parsing, Room transactions, preferences, and sync policy; device tests cover
the Compose and Android integration seam.

## Acceptance criteria

- A connected device can run the instrumentation suite through Gradle.
- The suite fails if the bundled shelf content does not render.
- The shelf card is operable and the reader destination opens once navigation
  exists.
- Tests do not require the placeholder remote host or external credentials.
