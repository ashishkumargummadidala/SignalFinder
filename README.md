# Signal Finder

Helps you find one nearby Bluetooth LE device by watching its signal strength. For the device you pick it shows
the signal in dBm, a stronger/weaker trend, and a rough proximity band. An experimental rotation sweep draws a
12-sector graph. It is not a radar: it cannot see people, walls, or devices that are switched off.

## Status (read this first)

| Item | State |
|---|---|
| Builds with Gradle / Android Studio | **Not verified.** Never built. The Android SDK and Maven hosts were unreachable where this was written. |
| Unit tests | **Not run.** Written, but never executed. |
| Runs on a phone | **Not verified.** Never installed on any device. |
| Direction from the sweep | **Not validated.** No real-device test has been done. The app shows no direction arrow and does not highlight a "best" sector (`DIRECTION_VALIDATED = false` in `core/Sweep.kt`). |
| Distance bands | **Rough estimates**, calibrated only if you run "Set 1 m". Never shown in metres. |

Do not treat the app as working until it has built, passed the unit tests, and run on your phone.

## Install on your phone without Android Studio

GitHub can build the APK for you in the cloud (free GitHub account needed). The workflow in
`.github/workflows/build-apk.yml` has **not been run yet**, so the first run is also the first real build.

1. On github.com create a new repository (private is fine).
2. Upload the **contents** of this folder (not the folder itself) so that `gradlew`, `app/` and `.github/` sit at the
   top level of the repository. On a computer: Add file > Upload files, drag everything in, commit to the `main` branch.
   If the `.github` folder is hidden in your file manager, upload with git instead
   (`git init`, `git add .`, `git commit`, `git push`).
3. Open the **Actions** tab. "Build APK" starts on its own; if it does not, open it and press **Run workflow**.
   It takes a few minutes. A green tick means the APK built. A red cross means a build error: open the failed step
   and send me the red error lines.
4. Open the finished run and download **SignalFinder-debug-apk** from the Artifacts section. It is a zip with
   `app-debug.apk` inside. A yellow warning on the "Unit tests" step means a test failed but the APK was still built.
5. Get the APK onto the phone (download it there, or send it by cable or any file-sharing app) and unzip it with the
   Files app.
6. Tap `app-debug.apk`. Android will say the phone is not allowed to install apps from this source: tap Settings,
   allow it for that app (Files or your browser), go back, and tap Install. If Play Protect warns about an unknown
   developer, choose More details > Install anyway. This is a debug-signed build, not a Play Store app.
7. Open **Signal Finder**, read the permission explanation, and tap Allow permissions.

Shortcut for later builds: create a GitHub Release with a new tag such as `v0.1`. The workflow then attaches
`app-debug.apk` to the release, so you can download the APK directly in the phone's browser with no zip.

Using it: pick the device you want from the list, then walk toward it and watch the trend line. Tap "Set 1 m" once,
holding the device exactly 1 m away, so the proximity band is calibrated. Ignore "Start sweep" unless you are doing the
direction experiments below.

## What it does

- Lists nearby BLE devices with their smoothed signal. Pick one.
- Shows dBm, a trend (getting stronger / weaker / steady), and a proximity band labelled as an estimate.
- **Set 1 m**: hold the selected device exactly 1 m from the phone, tap it, and keep both still for 8 s. The median
  of the readings becomes the 1 m reference. It needs at least 5 readings.
- **Sweep (experimental)**: turn slowly in one direction (either way) through two full turns. Small heading jitter is
  ignored. Turning back triggers a warning and readings taken while backing over covered ground are discarded; the
  progress display stays at the furthest point reached, so continue in the original direction to resume progress.
  The result is "no reliable direction" unless at least 10 of 12 sectors have enough readings, the
  strongest sector clearly stands out, and the two turns agree. No reliable direction is a normal outcome.
- **Export** writes `signalfinder-<time>.csv` (Downloads on Android 10+, the app's own folder on 8 and 9).

## Data handling

- Needs "Nearby devices" (Android 12+) and precise Location because Android ties Bluetooth scanning to location.
- The app only listens for Bluetooth advertisements. It never reads your position, has no internet permission, and
  sends nothing anywhere. `allowBackup` is off.
- Readings stay in memory while the app is open. A CSV is written only when you tap Export. It holds timestamps,
  signal readings, phone headings and a short tag derived from the target's Bluetooth address (not a secure hash).
  Anyone who can open the file can see those values.
- Bluetooth addresses often change. If the target goes quiet the app says so and never assumes a new address is the
  same device; a same-named device is only offered as an unverified hint.

## Build on your own computer

Requirements: Android Studio Koala (2024.1) or newer, or a JDK 17+ and the Android SDK with Platform 34.
The Gradle wrapper pins **Gradle 8.7**, the minimum for Android Gradle Plugin 8.5.2 used here. The first run
downloads Gradle and the Android dependencies, so it needs internet access.

### Android Studio

1. File > Open and choose this folder. Trust the project.
2. Let Gradle sync. Accept any prompt to install SDK Platform 34 or Build-Tools.
3. To run the unit tests: right-click `app/src/test` > Run Tests, or use the command below.
4. Connect the phone (see below), choose it in the device dropdown, and press Run.

### Command line

Make sure the SDK is found: set `ANDROID_HOME`, or create `local.properties` containing `sdk.dir=/path/to/Android/sdk`
(Android Studio writes this for you).

    ./gradlew :app:testDebugUnitTest     # Windows: gradlew.bat :app:testDebugUnitTest
    ./gradlew :app:assembleDebug         # APK: app/build/outputs/apk/debug/app-debug.apk
    adb devices                          # the phone must show as "device", not "unauthorized"
    adb install -r app/build/outputs/apk/debug/app-debug.apk

If `./gradlew` is not executable on your system, run `chmod +x gradlew` first.

### Phone setup

1. Settings > About phone > tap "Build number" 7 times.
2. Settings > System > Developer options > turn on USB debugging.
3. Connect by USB, set the mode to File transfer, and accept "Allow USB debugging?" on the phone.

## Checks that need the target phone

None of these have been done.

1. App installs and launches; permission explanation appears before the system dialogs.
2. Devices appear within a few seconds with Bluetooth and Location on. Check each failure state: Bluetooth off,
   permission denied once, permission denied twice (then "Open app settings" works), Location off with an empty list.
3. Trend follows you walking toward and away from a target. Band changes make sense after "Set 1 m".
4. Switch the target off: the screen says no signal after 15 s and does not silently pick another device.
5. Sweep: stand still for a minute and confirm progress stays at 0%. Turn two full turns each way; progress reaches
   100% only then. Turn back mid-way and confirm the warning.
6. Direction validation (below).

## How to validate direction before ever showing an arrow

The sweep has never been checked against a real target. To decide whether a direction hint is worth showing:

1. Use a stable BLE target (a second phone running a BLE advertiser app, or a tracker) at a fixed spot in a room.
2. For each sweep, start with the back of the phone pointing straight at the target. The CSV records the heading at
   `sweep_start`, which is then the true bearing in the sensor's own frame.
3. Vary one thing at a time: distance (1, 3, 6 m), room (open, cluttered, near metal), phone hold (portrait or
   landscape, chest or arm's length), target placement (table or pocket). Do 5 sweeps per condition, alternating
   clockwise and counter-clockwise.
4. Also run controls where there should be no direction: target absent, target off, target behind you. Confidence
   must stay low.
5. Tap Export after each batch and keep the CSVs. Columns: `t_ms, target, rssi_dbm, heading_deg, mode`, where `mode` is
   `watch`, `sweep`, or a marker (`sweep_start`, `sweep_end`, `sweep_cancel`).
6. Compute, per condition, the angular error of the sweep's strongest sector against the start heading, how much the
   two turns disagree, and how often a "repeatable" result was wrong.

Suggested pass criteria (my own proposals, not from a source): median error at most 45 degrees, 90th percentile at
most 90, at most 10% confident-but-wrong, and controls claiming a direction at most 5% of the time. Only if these are
met should `DIRECTION_VALIDATED` be flipped and a direction hint be considered. If they fail, keep the graph and drop
the idea of a direction.

## Layout

- `core/` Android-independent logic: `SignalFilter`, `Bands`, `Calibration`, `Sweep`, `Heading`. Covered by the unit tests in `app/src/test`.
- `BleScanner`, `MainActivity`, `SignalView`, `SessionLog`: Android code.
- Out of scope for now: Wi-Fi scanning and a camera overlay.

