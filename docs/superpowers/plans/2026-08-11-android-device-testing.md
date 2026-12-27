# Android Device Testing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the shelf-to-reader flow testable on a connected Android device and prevent the seeded-content and non-clickable-shelf regressions.

**Architecture:** Compose semantics identify user-visible controls. A device instrumentation test launches the real APK, waits for the bundled seed, and performs the shelf tap. The test uses the actual Room, DataStore, and asset paths, but never relies on the placeholder remote host.

**Tech Stack:** Kotlin 2.0.21, Jetpack Compose, Compose UI Test, AndroidX Test, Gradle KTS, ADB device.

## Global Constraints

- Tests must use the real seeded content and never require remote content.
- All user-visible copy remains Simplified Chinese.
- Test assertions must name user-visible behavior rather than internal implementation.
- Run the instrumentation suite against the attached ADB device.

---

### Task 1: Make shelf controls operable and discoverable

**Files:**
- Modify: `android/app/src/main/java/com/fojing/reader/ui/shelf/ShelfScreen.kt`
- Test: `android/app/src/androidTest/java/com/fojing/reader/ui/shelf/ShelfScreenTest.kt`

**Interfaces:**
- Consumes: `ShelfUiState` and `ShelfRow`.
- Produces: a tappable shelf card that calls `onOpenSutra(slug, seq)` and a settings control that calls `onOpenSettings()`.

- [ ] **Step 1: Write the failing Compose test**

```kotlin
@Test
fun tappingASutraCardOpensThatSutraAtTheBeginning() {
    var opened: Pair<String, Int>? = null
    rule.setContent {
        ShelfScreen(state = ShelfUiState(rows = listOf(ShelfRow("xinjing", "般若波罗蜜多心经", 3, 0, false))),
            onOpenSutra = { slug, seq -> opened = slug to seq }, onOpenSettings = {})
    }
    rule.onNodeWithText("般若波罗蜜多心经").performClick()
    assertEquals("xinjing" to 0, opened)
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.fojing.reader.ui.shelf.ShelfScreenTest`

Expected: FAIL because `ShelfScreen` does not expose a state-driven overload or a clickable card.

- [ ] **Step 3: Implement the state-driven screen and click semantics**

```kotlin
@Composable
fun ShelfScreen(state: ShelfUiState, onOpenSutra: (String, Int) -> Unit, onOpenSettings: () -> Unit) {
    LazyColumn {
        items(state.rows, key = { it.slug }) { row ->
            Card(Modifier.clickable { onOpenSutra(row.slug, if (row.started) row.seq else 0) }) {
                Text(row.title)
            }
        }
    }
}
```

Keep the existing ViewModel overload as a thin adapter that collects state and calls this overload.

- [ ] **Step 4: Run the test to verify it passes**

Run the command from Step 2.

Expected: PASS on the connected device.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader/ui/shelf/ShelfScreen.kt android/app/src/androidTest/java/com/fojing/reader/ui/shelf/ShelfScreenTest.kt
git commit -m "test(android): cover shelf card interaction"
```

### Task 2: Test seed-to-shelf integration on device

**Files:**
- Modify: `android/app/build.gradle.kts`
- Modify: `android/app/src/main/AndroidManifest.xml`
- Create: `android/app/src/androidTest/java/com/fojing/reader/ShelfSeedDeviceTest.kt`

**Interfaces:**
- Consumes: `FojingApp`, `SeedContentSource`, Room, and `MainActivity`.
- Produces: an instrumentation test that proves a clean install shows 心经 without a remote host.

- [ ] **Step 1: Add the failing device test**

```kotlin
@Test
fun freshAppShowsBundledHeartSutra() {
    ActivityScenario.launch(MainActivity::class.java)
    composeRule.waitUntil(timeoutMillis = 5_000) {
        composeRule.onAllNodesWithText("般若波罗蜜多心经").fetchSemanticsNodes().isNotEmpty()
    }
}
```

Use `@Before` to clear `fojing.db`, `fojing.db-wal`, and `fojing.db-shm` through the application context before launching the activity.

- [ ] **Step 2: Run it to verify it fails on the existing non-clickable shelf build**

Run: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.fojing.reader.ShelfSeedDeviceTest`

Expected: PASS only after Task 1 has made the shelf update correctly; otherwise timeout waiting for the title.

- [ ] **Step 3: Add test dependencies and runner**

```kotlin
defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
androidTestImplementation("androidx.compose.ui:ui-test-junit4")
debugImplementation("androidx.compose.ui:ui-test-manifest")
androidTestImplementation("androidx.test:runner:1.6.2")
```

- [ ] **Step 4: Verify the full device test class passes**

Run the Step 2 command after configuration.

Expected: PASS with the bundled 心经 card visible.

- [ ] **Step 5: Commit**

```bash
git add android/app/build.gradle.kts android/app/src/androidTest android/app/src/main/AndroidManifest.xml
git commit -m "test(android): verify bundled seed on device"
```
