# Shake to Wake (Android)

An ultra-lightweight Android app written in pure Kotlin using only platform Android framework APIs (`android.*`)—with **zero runtime third-party, AndroidX, Compose, or Coroutines dependencies**—that wakes up a turned-off screen when you shake your device.

## Footprint

| Build | Size | Notes |
| --- | --- | --- |
| Debug APK | `843 KB` | Unshrunk, includes full Kotlin stdlib + debug metadata |
| Release APK | `44 KB` | R8 minified & resource-shrunk (`isMinifyEnabled = true`, `isShrinkResources = true`) |

Previously, the Jetpack Compose + AndroidX debug build was `9.2 MB`.

## Features

- **Ultra-low overhead screen-off monitoring**: `ShakeWakeService` registers the accelerometer at `SENSOR_DELAY_UI` (~16.6 Hz, ~3× fewer wakeups than `SENSOR_DELAY_GAME`) **only while the screen is off** (`ACTION_SCREEN_OFF` → `ACTION_SCREEN_ON`).
- **Zero-allocation shake detector with hysteresis**: `ShakeDetector` uses primitive timestamps and float math with rising-edge hysteresis (drops below `0.85 × thresholdG` between peaks) so sustained acceleration or bumps do not false-trigger.
- **Reliable screen wake**: Uses `PowerManager.WakeLock` with `ACQUIRE_CAUSES_WAKEUP` so it wakes the display directly from the foreground service on Android 8–15+ without requiring overlay permissions.
- **Adjustable sensitivity & live test**: Tune the threshold between `1.5 G` and `3.8 G` (default `2.3 G`) with a real-time G-force bar and shake detection badge.
- **Pocket protection**: Optional proximity sensor check prevents accidental wakes inside a pocket or bag.
- **Haptic feedback**: Optional brief `45 ms` vibration when a shake wakes the screen.
- **Start on boot**: Optionally resume monitoring automatically after reboot or app update.
- **Light & dark themes**: Pure platform Material day/night themes (`values/` and `values-night/`).

## How It Works

1. When you tap **Start Shake to Wake**, `ShakeWakeService` starts as a foreground service (`specialUse`) with a low-priority persistent notification and a **Stop** action.
2. While the screen is on, sensor listeners are unregistered and no partial wake lock is held.
3. When the screen turns off, the service acquires a non-reference-counted `PARTIAL_WAKE_LOCK` and registers the accelerometer at `SENSOR_DELAY_UI`.
4. `ShakeDetector` computes total acceleration magnitude in G and triggers a wake when **2 rising-edge peaks** above the configured threshold occur at least `80 ms` apart within a `600 ms` window, followed by a `1500 ms` cooldown.
5. On wake, `ScreenWaker` turns on the display (and optionally vibrates for `45 ms`).

## Permissions Used

- `WAKE_LOCK`: Keeps accelerometer readings alive while the screen is off and wakes the display on a shake.
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE`: Keeps background shake monitoring alive reliably on Android 8–15+.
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
# Or install the 44 KB shrunk release APK (currently debug-signed for testing):
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Emulator Shake Test

On hosts without KVM, launch the headless API 26 `x86` emulator with TCG software emulation:

```bash
ANDROID_I_WANT_MY_TCG=yes /opt/android-sdk/emulator/emulator -avd shake_test_avd -accel off -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -memory 1536
```

With an emulator attached via `adb`:

```bash
adb shell am start -n com.example.shaketowake/.MainActivity
# Tap "Start Shake to Wake" in the UI (ShakeWakeService is android:exported="false").
# On the 320x640 AVD screen: adb shell input tap 160 242

# Put the screen to sleep
adb shell input keyevent 223

# Simulate a two-peak shake (~3G, 1G rest, -3G, 1G rest)
adb emu sensor set acceleration 0:9.81:0 && sleep 0.3
adb emu sensor set acceleration 28:9.81:0 && sleep 0.2
adb emu sensor set acceleration 0:9.81:0 && sleep 0.2
adb emu sensor set acceleration -28:9.81:0 && sleep 0.2
adb emu sensor set acceleration 0:9.81:0 && sleep 2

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
