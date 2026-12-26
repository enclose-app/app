---
name: verify
description: Run and interpret this repo's local checks — build, unit tests, and Android lint — and what to do about a lint error. Use after any code change and before reporting work as complete.
---

# Verifying a change

## Run

```bash
./gradlew testDebugUnitTest :watchlink:test assembleDebug   # the everyday check (all three modules)
./gradlew lintDebug                            # only when you touched Android APIs
```

Tests and build should both end in `BUILD SUCCESSFUL`. Per-suite results:

```bash
grep -h "<testsuite " app/build/test-results/testDebugUnitTest/*.xml |
  sed -E 's/.*name="([^"]+)".*tests="([0-9]+)".*failures="([0-9]+)".*/\1: \2 tests, \3 failures/'
```

## Lint

`./gradlew lintDebug` ends in `BUILD SUCCESSFUL` with **0 errors**, in `:app` and
`:wear` both. An error is yours, so read it rather than looking for a baseline:

```bash
grep -h "Error:" */build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt
```

The usual one is `MissingPermission`: a permission-gated API called where lint
can't see the check. If the check is genuinely there (and wrapped in
`runCatching` for the revoke-mid-flight race), `@Suppress("MissingPermission")`
on the smallest function that holds the call, with a comment saying *why*, is the
honest fix. That is what `LocationService.requestUpdates()` and `ActivityMonitor`
do. Never put it on a whole screen, where it would hide the next real one.

The 40 or so warnings, mostly newer library versions, are not errors and don't
fail the build. The project has no ktlint or detekt, and no lint baseline file.

## Notes

- Gradle's **configuration cache is on**. Editing `build.gradle.kts` or
  `libs.versions.toml` invalidates it and the next run is slower; that is normal,
  not a failure. Don't add configuration-phase side effects to build scripts.
- `./gradlew test` runs debug *and* release variants. `testDebugUnitTest` is what
  you want.
- Single test or single method:
  ```bash
  ./gradlew :app:testDebugUnitTest --tests "io.app.enclose.data.FootprintTest"
  ./gradlew :app:testDebugUnitTest --tests "*.FootprintTest.the same loop claimed twice counts once"
  ```
  Test names are backtick-quoted Kotlin sentences; quote them as-is.
- Unit tests are JUnit4 on the JVM. What needs `Context`, `SharedPreferences`, Room
  or Compose runs under Robolectric (extend `AppTest` for the real app object). The
  convention for logic is still to extract the decision into pure Kotlin and test that: `Footprint`, `Coverage`,
  `StretchJudge`, `LoopVerdict`, `Place`, and `WalkProgressRecorder` (via the
  `WalkProgressStore` interface) all exist in that shape. JTS is pure Java and works fine in tests.
- `TrackingManager` is a singleton `object`; tests that touch it must reset state
  in `@After` (see `TrackingManagerRestoreTest`).
- Unit tests cannot reach real GPS and sensors, the geocoder, the map, the watch
  link, or speed on a phone. When a change lands in those, say so plainly and use
  `device-check` rather than implying the tests covered it.
