# AR Puzzle Hunt

Local co-op / race AR scavenger hunt for 2-4 Android phones. Kotlin, Jetpack Compose, SceneView + ARCore, Nearby Connections.

## Status

| Part | State |
|---|---|
| `core/` (placement, geo and AR math, messages, game rules) | Compiled with Kotlin 2.0.21; 15 unit tests passed |
| `app/` (UI, Nearby, GPS, compass, AR) | **Never compiled or run.** The authoring workspace had no Android SDK or Maven access |
| Gradle setup and CI workflow | **Never run** |

Expect to fix some build errors on the first compile. The pinned versions (AGP 9.4.1, Gradle 9.6.0, Kotlin 2.4.20, SceneView 4.82.1, compileSdk 37.1) were taken from web pages, not resolved by a build.

## Difficulty

| | Easy | Medium | Hard |
|---|---|---|---|
| Arrow | always | 5 s of every 15 s | 3 radar uses of 5 s |
| Distance | shown | shown | hot/cold and closer/farther only |
| Order | any | any | by piece number |
| Collect | tap | hold aim 3 s | colour lock of 5 |

## Build

Needs JDK 21 and an Android Studio recent enough for AGP 9.4.

- Android Studio: open this folder, let it sync, run on each phone.
- Command line: `./gradlew :core:test :app:assembleDebug`, then `adb install app/build/outputs/apk/debug/app-debug.apk`
- Without a local setup: push to GitHub; the `Android build` workflow publishes the APK under Releases and saves its log on the `build-logs` branch.

Install the same build on both phones. Phones need Google Play services; Phones without ARCore get a plain camera view: the piece is drawn over the video using the compass (left/right only, it does not track how you tilt or move).

## Architecture

The host phone is the only authority. Guests send claims; the host decides who was first, then broadcasts the result and a full state snapshot, so a missed message is repaired by the next one.

```
Compose screens -> GameViewModel -> HostSession / ClientSession  (core, pure Kotlin)
                        |-- NearbyTransport   (P2P_STAR)
                        |-- LocationSource    (FusedLocationProvider)
                        |-- CompassSource     (rotation vector sensor)
ArScreen -> SceneView/ARCore, positioned with ArMath
```

Pieces are never sent: the host sends seed, origin, radius and count, and each phone generates the same list.

```
core/src/main/kotlin/com/arpuzzlehunt/core/
  Geo.kt  Model.kt  PieceGenerator.kt  Navigation.kt
  Protocol.kt  HostSession.kt  ClientSession.kt
core/src/test/kotlin/com/arpuzzlehunt/core/CoreTest.kt
app/src/main/
  AndroidManifest.xml
  kotlin/com/arpuzzlehunt/
    MainActivity.kt  GameViewModel.kt
    net/NearbyTransport.kt
    sensors/LocationSource.kt  CompassSource.kt
    ui/App.kt  LobbyScreens.kt  HudScreen.kt  ArScreen.kt  CameraScreen.kt  Puzzle.kt
.github/workflows/android.yml
```

## Messages

| Type | Direction | Purpose |
|---|---|---|
| JOIN | guest to host | player id, name, room code, protocol version |
| READY | guest to host | ready toggle |
| HUNT_CONFIG | host to guests | seed, origin, radius, count, mode, time left |
| PLAYER_POSE | relayed by host | position every 2 s |
| PIECE_COLLECTED | claim up, confirmation down | carries the hunt seed, so old claims are rejected |
| SCORE_UPDATE | host to guests | roster, phase, collected pieces |
| HUNT_END | host to guests | winners |

## Permissions

Only the ones you listed: camera, location, nearby Bluetooth/Wi-Fi. `ACCESS_WIFI_STATE` and `CHANGE_WIFI_STATE` (Android 12 and lower) are install-time Wi-Fi permissions that Nearby requires. Haptics and sound use APIs that need no permission. Libraries can merge in more; check Android Studio's "Merged Manifest" tab after the first build.

## Milestones and how to test each

| # | Files | Test |
|---|---|---|
| 1 Project, permissions, UI | Gradle files, manifest, `MainActivity`, `ui/App` | Build, install, grant permissions, see the home screen |
| 2 Lobby and protocol | `Protocol`, `HostSession`, `ClientSession`, `NearbyTransport`, `LobbyScreens` | `:core:test`; then host and join with two phones |
| 3 Placement | `Geo`, `PieceGenerator` | `:core:test` |
| 4 Compass HUD | `LocationSource`, `CompassSource`, `HudScreen`, `Navigation` | Walk outside; arrow turns as you turn |
| 5 AR view | `ArScreen` | Within 15 m, open the camera |
| 6 Collect, feedback, board | `Puzzle`, `ArScreen` | Collect one piece |
| 7 Sync and end game | `GameViewModel`, `Puzzle` | Full plan below |

## Manual test plan (outdoors, two phones, open area, away from traffic)

Setup: Bluetooth, Wi-Fi and Location on. Wait until GPS accuracy reads 10 m or better.

| # | Do | Expect |
|---|---|---|
| 1 | Host a hunt; join with the code | Both lists show both names |
| 2 | Join with a wrong code | Keeps searching; never joins |
| 3 | Check "Set up hunt" before and after guest is ready | Disabled, then enabled |
| 4 | Start: 50 m, 5 pieces, co-op, standing side by side | Both show "5 left" and similar distances |
| 5 | Face several directions holding the phone flat, then upright | Arrow keeps pointing at the same real-world spot |
| 6 | Walk toward the arrow | Distance falls; FREEZING to BURNING labels change |
| 7 | Within 15 m, open AR and sweep slowly | Turn hints lead to a floating puzzle piece |
| 8 | Get closer, aim, tap Collect | Sound, buzz, animation; both boards fill that slot |
| 9 | Both tap the same piece together | Exactly one player scores |
| 10 | Guest turns Bluetooth and Wi-Fi off, collects, turns them on | Banner shows; reconnects; piece and score appear on host |
| 11 | Collect all | Both see "Hunt Complete" |
| 12 | Host taps Rematch | Both return to the lobby; new hunt has new positions |
| 13 | Race mode, 5 minutes, let it expire | Higher score wins, or a tie |
| 14 | Lock and unlock a phone mid-hunt | Hunt resumes |

## Known limits

- **GPS drift:** typically several metres in open sky, far worse near buildings and trees. Indoors it is unreliable. Two phones side by side will disagree on distance.
- **Compass:** can be off by tens of degrees near metal, cars or magnetic cases. Figure-8 the phone to recalibrate.
- **AR position is approximate:** the piece is drawn 2-6 m ahead in the right direction, not pinned to an exact spot, and stops moving when you are very close. No GPS-grade anchoring (ARCore Geospatial needs a cloud API key and network).
- **Collect range** is 10 m, widening to 15 m when GPS is poor.
- **Host must stay:** if the host app is closed, the hunt is lost. No save and restore. Sensors and hosting are not designed to run in the background.
- **Room code is not security:** it only picks which room to join. Connections are auto-accepted, so play among people you trust.
