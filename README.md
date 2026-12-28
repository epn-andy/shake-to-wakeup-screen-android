# Shake to Wake (Android)

An ultra-lightweight Android app written in pure Kotlin using only platform Android framework APIs (`android.*`)—with **zero runtime third-party, AndroidX, Compose, or Coroutines dependencies**—that wakes up a turned-off screen when you shake your device.

## Footprint

| Build | Size | Notes |
| --- | --- | --- |
| Debug APK | `843 KB` | Unshrunk, includes full Kotlin stdlib + debug metadata |
| Release APK | `44 KB` | R8 minified & resource-shrunk (`isMinifyEnabled = true`, `isShrinkResources = true`) |

Previously, the Jetpack Compose + AndroidX debug build was `9.2 MB`.

## Features

- **Back tap wake (Pixel Quick Tap style)**: Wake the turned-off screen with a **Double tap** (default) or **Triple tap** on the back of your phone. `BackTapDetector` uses a sampling-rate-independent 1st-order high-pass filter, Z-axis impulse dominance, and optional gyroscope rotation suppression to reject lateral bumps, flips, and shakes.
- **Screen-off shake detection**: `ShakeWakeService` registers the accelerometer **only while the screen is off** (`ACTION_SCREEN_OFF` → `ACTION_SCREEN_ON`) using adaptive polling (`SENSOR_DELAY_GAME` ~50 Hz when Back Tap is enabled, dropping to `SENSOR_DELAY_UI` ~16.6 Hz when Shake-only).
- **Volume button combination wake (screen-off only)**: Wake the turned-off screen with a configurable volume button combination (**Double-click Down** by default, plus **Double-click Up**, **Triple-click Down**, **Down then Up**, or **Up then Down**) and adjustable click gap (`250–900 ms`). Built with pure framework `MediaSession` + `VolumeProvider` + silent `AudioTrack` (zero AccessibilityService needed), and completely released the instant the screen turns on so volume buttons behave 100% normally during active use.
- **Zero-allocation detectors**: `ShakeDetector`, `BackTapDetector`, and `VolumeComboDetector` use primitive state with no heap allocations on sensor/key callbacks.
- **Reliable screen wake**: Uses `PowerManager.WakeLock` with `ACQUIRE_CAUSES_WAKEUP` so it wakes the display directly from the foreground service on Android 8–15+ without requiring overlay permissions.
- **Independent toggles & live testers**: Enable Shake Wake, Back Tap Wake, Volume Button Wake, or any combination simultaneously, with live G-force and Z-axis tap impulse meters in the app.
- **Pocket protection**: Optional proximity sensor check prevents accidental wakes inside a pocket or bag.
- **Haptic feedback**: Optional brief `45 ms` vibration when a gesture wakes the screen.
- **Start on boot**: Optionally resume monitoring automatically after reboot or app update.
- **Light & dark themes**: Pure platform Material day/night themes (`values/` and `values-night/`).

## How It Works

1. When you tap **Start Shake to Wake**, `ShakeWakeService` starts as a foreground service (`specialUse`) with a low-priority persistent notification and a **Stop** action.
2. While the screen is on, sensor listeners are unregistered, `VolumeWakeController` is stopped, and no partial wake lock is held — volume buttons act 100% normally.
3. When the screen turns off, the service acquires a non-reference-counted `PARTIAL_WAKE_LOCK` and starts whichever wake triggers are enabled:
   - **Shake**: triggers after **2 rising-edge peaks** above threshold (`80 ms+` apart within `600 ms`).
   - **Back Tap**: registers the accelerometer at `SENSOR_DELAY_GAME` (~50 Hz) plus the gyroscope (if available) to suppress flips/rotations, and triggers on **2 or 3 Z-axis dominant high-pass impulses** (`110–550 ms` apart).
   - **Volume**: starts a silent zero-PCM `AudioTrack` loop (no audio focus requested) paired with an active remote `MediaSession` + `VolumeProvider` (plus a passive `VOLUME_CHANGED_ACTION` fallback when external audio/calls are active).
4. On trigger, `VolumeWakeController` stops immediately so volume buttons return to normal right away, and `ScreenWaker` turns on the display (with optional `45 ms` vibration).

## Permissions Used

- `WAKE_LOCK`: Keeps wake monitoring alive while the screen is off and wakes the display on a trigger.
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE`: Keeps background monitoring alive reliably on Android 8–15+.
- `POST_NOTIFICATIONS`: Shows the ongoing service notification on Android 13+.
- `VIBRATE`: Optional brief vibration feedback when waking the screen.
- `RECEIVE_BOOT_COMPLETED`: Restarts the service on boot when **Start on device boot** is enabled.
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`: Opens the system prompt to prevent Doze/battery optimization from stopping the service.

## Build & Install

Requires JDK 17+ and the Android SDK (`compileSdk 35`, `minSdk 26`).

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug & R8-shrunk release APKs
./gradlew assembleDebug assembleRelease

# Run Android Lint
./gradlew lintDebug
```

Install on a connected device or emulator:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
# Or install the shrunk release APK:
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Emulator Tests

On hosts without KVM, launch the headless API 26 `x86` emulator with TCG software emulation:

```bash
ANDROID_I_WANT_MY_TCG=yes /opt/android-sdk/emulator/emulator -avd shake_test_avd -accel off -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -memory 1536
```

With an emulator attached via `adb`:

```bash
adb shell am start -n com.example.shaketowake/.MainActivity
# Tap "Start Shake to Wake" in the UI (ShakeWakeService is android:exported="false").

# Put the screen to sleep
adb shell input keyevent 223

# Test 1: Simulate a two-peak shake (~3G, 1G rest, -3G, 1G rest)
adb emu sensor set acceleration 0:9.81:0 && sleep 0.3
adb emu sensor set acceleration 28:9.81:0 && sleep 0.2
adb emu sensor set acceleration 0:9.81:0 && sleep 0.2
adb emu sensor set acceleration -28:9.81:0 && sleep 0.2
adb emu sensor set acceleration 0:9.81:0 && sleep 2

# Test 2: Simulate double back tap (two Z-axis impulses)
adb shell input keyevent 223 && sleep 2
adb emu sensor set acceleration 0:9.81:0 && sleep 0.2
adb emu sensor set acceleration 0:9.81:7.0 && sleep 0.08
adb emu sensor set acceleration 0:9.81:0 && sleep 0.22
adb emu sensor set acceleration 0:9.81:7.0 && sleep 0.08
adb emu sensor set acceleration 0:9.81:0 && sleep 2

# Test 3: Simulate fast double-click Volume Down
adb shell input keyevent 223 && sleep 2
adb emu event send EV_KEY:KEY_VOLUMEDOWN:1 EV_SYN:0:0 EV_KEY:KEY_VOLUMEDOWN:0 EV_SYN:0:0
sleep 0.18
adb emu event send EV_KEY:KEY_VOLUMEDOWN:1 EV_SYN:0:0 EV_KEY:KEY_VOLUMEDOWN:0 EV_SYN:0:0
sleep 1.5

# Verify display woke up and check logs
adb shell dumpsys power | grep -E "mWakefulness=|Display Power"
adb logcat -d -s ShakeToWake:I
```

## Releases & CI/CD

Every push to `main` triggers [`.github/workflows/release.yml`](.github/workflows/release.yml), which:

1. Auto-increments the version as `v1.0.<run_number>` (`versionCode = <run_number>`).
2. Runs `./gradlew testDebugUnitTest assembleDebug assembleRelease lintDebug`.
3. Publishes a GitHub Release with `shake-to-wake-<tag>-release.apk`, `shake-to-wake-<tag>-debug.apk`, `SHA256SUMS.txt`, and auto-generated release notes.

You can also trigger the workflow manually via **workflow_dispatch** with an optional custom `version` (e.g. `1.1.0`). To sign release APKs with your own keystore instead of the default debug-signing fallback, configure these environment/secret values for Gradle: `SIGNING_KEYSTORE_PATH`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, and `SIGNING_KEY_PASSWORD`.
