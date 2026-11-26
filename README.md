# Nilgiri IM (Android)

An Android client for [Nilgiri the Forgotten World](https://nilgiri.net), a MUD that has been running since the 1990s.

This repository is the Android port of the iOS app in [`nilgirian/Nilgiri-IM-Client`](https://github.com/nilgirian/Nilgiri-IM-Client). Like the iOS client, Nilgiri IM lets you play from a tablet or phone like a chat app: log in or create a character, follow a scrolling transcript with ANSI colors, and park the character when you leave. While the character is parked, the IM server can send push notifications for tells, whispers, prayers, combat, death, and link loss.

The app does not talk to the game over telnet. It connects over HTTPS to the Nilgiri IM server at `https://nilgiri.net/im`, which keeps the game session alive. The IM server is part of the game's server code, which is not public.

This first commit is a Kotlin + Jetpack Compose + Material 3 scaffold. Screens are placeholders. The HTTP/SSE contract, package name, and navigation shell are taken from the iOS client so later PRs can port behavior without rediscovering the protocol.

## Target hardware

Primary device: **Lenovo Tab M8** (8" 1280×800, Android 11 / API 30, 3 GB RAM).

Also developed and run on the **Android Studio emulator** (phone and tablet AVDs).

SDK levels for this project:

| Level | Value | Why |
| --- | --- | --- |
| `minSdk` | 26 (Android 8.0) | Covers the Tab M8 (API 30) and reasonably old phones |
| `targetSdk` | 35 | Requested project target |
| `compileSdk` | 35 | Same, so the first sync stays on API 35 |

Compose BOM is pinned to `2026.06.01`. Compose 1.12 / BOM `2026.08.00` and later require `compileSdk` 37 and AGP 9.1+. Raising compileSdk later is a coordinated version bump, not a runtime change for the Tab M8.

## Building

- Android Studio (recommended) or the Gradle wrapper, with JDK 17
- Android SDK 35 installed in the IDE (this bootstrap was written on a machine without the Android SDK, so it has not been compiled here)
- Open this folder, let Gradle sync, and run the `app` configuration on an emulator or a device

### Gradle wrapper

`gradlew`, `gradlew.bat`, and `gradle/wrapper/gradle-wrapper.jar` are included (official Gradle 8.13 wrapper files). `gradle-wrapper.properties` requests **Gradle 8.13**, which matches Android Gradle Plugin 8.13.2. The machine that cut this scaffold did not have a system `gradle` or the Android SDK, so the wrapper was not regenerated with `gradle wrapper` and the project has not been compiled here. Android Studio will download the Gradle 8.13 distribution on first sync.

### Lenovo Tab M8 over ADB

1. On the tablet: **Settings → About tablet** and tap **Build number** seven times to enable developer options.
2. Enable **USB debugging** (and, if you use it, wireless debugging) under Developer options.
3. Connect the tablet to the Mac with a USB cable and authorize the debugging prompt.
4. Confirm the device is visible:

```bash
adb devices
```

5. In Android Studio, choose the Tab M8 in the device menu and Run. For a wireless session after the first USB pairing:

```bash
adb tcpip 5555
adb connect <tablet-ip>:5555
```

The tablet is a 1280×800, 3 GB device. Prefer a single activity, avoid heavy debug tooling on-device, and treat landscape as a first-class layout (the iOS client unlocks rotation on the transcript and on iPad).

## Package name

The iOS bundle identifier is `net.nilgiri.imclient`. This app uses the same string for `applicationId` and the Kotlin `namespace`, and as the planned secret-store service name (the iOS Keychain service is also `net.nilgiri.imclient`).

## Architecture (mirrors Nilgiri-IM-Client)

The iOS app is a single `IMSession` (`ObservableObject`) plus SwiftUI screens. There are no chat channels, DMs, typing indicators, or read receipts. It is a MUD session client.

| iOS | Android (this tree) | Role |
| --- | --- | --- |
| `NilgiriIMApp` / `RootView` | `NilgiriImApp` / `MainActivity` | App entry, dark Material 3 shell, navigation |
| `LoginView` | `ui/screens/LoginScreen` | Name, password, enter / resume, create |
| `CharacterCreateView` | `ui/screens/CharacterCreateScreen` | Name + email, then create-step wizard |
| `TranscriptView` | `ui/screens/TranscriptScreen` | Game transcript, command bar, welcome menu, drawers |
| `GameMenuPanel` | placeholder on the transcript | Enter the game (`1`), change password, quit (`0`) |
| `KeyboardSettingsDrawer` | placeholder | Per-character keyboard / matrix / hot-button switches |
| `ActionSlotsDrawer` | placeholder | Custom action shortcuts and hot buttons |
| `CharacterPickerSheet` | placeholder | Switch among up to 6 characters on this device |
| `IMSession` | `ui/session/ImSessionViewModel` (shell only) | Session, transcript buffer, park, stream, poll |
| `Models.swift` | `data/model/ImModels.kt` | Login, since, lines, create steps, device roster |
| `IMSession` HTTP/SSE | `data/network/ImServer` + `ImClient` | Endpoints, OkHttp, OkHttp SSE |
| `SessionSecrets` (Keychain) | `data/local/SessionSecrets` (skeleton) | Per-character token, session id, password |
| `PushRegistration` / APNs | not scaffolded | iOS binds an APNs token via `POST /device` |
| `Ansi.swift` | not scaffolded | ANSI color rendering for transcript lines |
| `Theme.swift` / Matrix Mode | `ui/theme` | Dark chrome; green accent reserved for Matrix Mode |
| UserDefaults / iCloud KVS | DataStore Preferences (dependency only) | Non-secret prefs (roster, last seq, switches) |

Navigation follows the iOS `RootView` rule:

- no session token → login
- `creating` → character creation
- token present, or choosing a character → transcript

Lifecycle to port later, from the iOS app:

- On background, park the character (`POST /park` with `{"parked":true}`) so the IM server keeps the MUD session and can push.
- On foreground, resume with `GET /since/{seq}` and unpark, then open the SSE stream.
- A bearer token does not expire. Prefer catch-up (`GET /since`) and unpark before logging in again.
- Logout can park and keep the Keychain pair (resume later) or `POST /close` to unlink and end the MUD session.

Secrets must not go in plain DataStore. The iOS client keeps `token`, `sessionId`, and `password` in the Keychain, one slot per character (`token.<slug>`, and so on). Android should use the Keystore (for example EncryptedSharedPreferences) in a later PR.

## imserver HTTP and SSE contract

Base URL: `https://nilgiri.net/im`

JSON `Content-Type` is `application/json`. Authenticated session calls send `Authorization: Bearer <token>` and live under `/v1/sessions/{sessionId}…`. `{sessionId}` is percent-encoded, keeping unreserved characters (alphanumerics plus `-._~`).

### Unauthenticated

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| `POST` | `/v1/login` | `{name, password, color: true, multi: true, active: true, deviceToken?, environment?, since?}` | `LoginResponse` |
| `POST` | `/v1/create` | `{name, email}` | create draft (`cid`, `greeting`, a `CreateStep`) or a finished `LoginResponse` |
| `POST` | `/v1/create/{cid}/answer` | `{value}` | next `CreateStep` or a finished `LoginResponse` |
| `DELETE` | `/v1/create/{cid}` | (none) | fire-and-forget abort; 404/410 are quiet |

`since` on login is the last line seq already on screen, so the login body can include catch-up lines. `deviceToken` / `environment` are the iOS APNs hex token and `sandbox` or `production`. Android FCM will need a later server-aware bind; do not send an FCM token as if it were APNs.

### Authenticated session routes

| Method | Path | Body | Notes |
| --- | --- | --- | --- |
| `GET` | `/v1/sessions/{id}/since/{seq}` | — | Catch-up. `seq` is `0` when the buffer is empty, otherwise the last line seq. Also polled every 2 seconds as a fallback while live. |
| `GET` | `/v1/sessions/{id}/stream` | — | SSE live transcript (see below). |
| `POST` | `/v1/sessions/{id}/input` | `{text}` | Game command, or welcome-menu choice `1` / `0`. Response may include `menu` / `state` or `{closed:true}`. |
| `POST` | `/v1/sessions/{id}/password` | `{current, new}` | Welcome-menu password change. Success is `{ok:true}`; failure may include `{error}`. |
| `POST` | `/v1/sessions/{id}/park` | `{parked: true\|false}` | Park or go live. Parking on the welcome menu can return `{closed:true}` and unlink. |
| `POST` | `/v1/sessions/{id}/device` | `{token, environment, multi: true, active}` | Bind a push token. iOS uses APNs hex + `sandbox`/`production`. `multi` is always true so a bind does not unlink other characters on the device. 409 `"device limit"` means six characters are already bound. |
| `POST` | `/v1/sessions/{id}/close` | `{}` | Unlink and close the MUD session. |
| `POST` | `/v1/sessions/{id}/badge/reset` | `{}` | Clear the server-side badge. |
| `POST` | `/v1/sessions/{id}/active` | `{}` | Claim the on-screen character for pushes. 409/400 are ignored until a device token exists. |
| `GET` | `/v1/sessions/{id}/characters` | — | `DeviceCharacterList` of characters already logged in on this device. |

### SSE (`GET /v1/sessions/{id}/stream`)

- `Authorization: Bearer <token>`
- `data: ` lines carry one `LineDto` JSON object (`seq`, `at` epoch ms, `kind`, `text`) and are appended to the transcript.
- Comment lines starting with `:` carry only the menu flag, for example `: {"menu":true}` or `{"state":"menu"|"playing"}`. They are not game text and must not be written into the transcript.
- The server answers `PRESS RETURN` itself; the client does not send a blank line for that.
- If the stream drops, the iOS client shows "Live stream dropped; polling catch-up." and keeps the 2-second `GET /since/{seq}` poll.

### JSON shapes

**LoginResponse:** `token`, `sessionId`, `character`, `lines?`, `resumed?`, `parked?`, `disconnectedAt?`, `menu?`, `state?`, `active?`, `deviceBound?`, `deviceCount?`, `deviceLimit?`

**SinceResponse:** `closed`, `lines`, `disconnectedAt?`, `resumed?`, `menu?`, `state?`

**LineDto:** `seq`, `at`, `kind`, `text`. Local disconnect separators are client-only (`kind` `"separator"`) and must not move the since cursor.

**ErrorResponse:** `{error: string}`

**DeviceCharacterList:** `limit` (default 6), `count`, `deviceBound`, `characters[]` with `sessionId`, `character`, `active`

**CreateStep:** `kind`, `label`, `info` (string or array of lines), `infoAnsi?`, `options` (strings or `{value, label}` / `text`), `error?`, `email?`. Kinds used by the iOS client: `text`, `password`, `confirm` (yes/no when no options are sent). A body that includes `token` is a finished login and starts the normal session.

**Menu flag:** boolean `menu` wins when both are present; `state` is `menu` or `playing`. Fresh login and finished creation land on the welcome menu. A linkdead reattach already in the game is playing.

### Status handling worth preserving

- 401 on login: wrong password; do not close a parked session. Some error strings mean the name is not a character yet (the login screen also offers create).
- 409 with `{error:"device limit"}`: no seventh character; message "This device already has 6 characters."
- Outage alert (OK / Retry): proxy (unreachable, or Apache 502/503) vs server (`503` + `{error:"mud_unavailable"}`). Some creation timeouts stay on the form instead of this alert.
- Welcome menu choices sent as `POST /input`: `1` enters the game, `0` quits and unlinks. Change password is a dialog that calls `POST /password`, not menu choice `2`.

## Standing workflow

This bootstrap was pushed directly to `main` so the repository could exist. After this commit:

- All feature and fix work goes through pull requests.
- Do not auto-merge. PRs wait for review and an explicit merge.
- Do not rewrite published `main` history.
- Git commits must use the GitHub noreply author already used on `Nilgiri-IM-Client` (`nilgirian` and the `users.noreply.github.com` address). Never put a personal email in commits, code, or documentation.

## Porting roadmap (recommended PR order)

1. **HTTP client and errors** — Perform the requests in `ImClient`, decode the models (including create-step `info`/`options` flexibility), and map outages, 401, and the device limit.
2. **Login and session restore** — Password login, Keystore-backed secrets, roster in DataStore, resume via `GET /since` then unpark.
3. **Character creation** — Name/email form, step wizard, `DELETE` on cancel (except during the emailed-password step).
4. **Transcript + ANSI** — Port line buffering, disconnect separators, and `Ansi.swift` color rendering.
5. **Live stream + park** — SSE `EventSource`, 2-second since poll, process lifecycle park/unpark, badge reset.
6. **Welcome menu** — Enter the game, change password, quit/unlink.
7. **Multi-character** — Up to six characters, picker, `POST /device` / `POST /active` / `GET /characters`.
8. **Vitals and chrome** — HMV header, death banner, XP/level pulses, room-exit listing, word highlight.
9. **Action slots and hot buttons** — Port `ActionSlots` / `HotButton` and the command bar.
10. **Keyboard and Matrix Mode** — Per-character switches from `KeyboardPreferences`.
11. **Push notifications** — FCM + `POST_NOTIFICATIONS`. The current `/device` body is APNs-oriented (`environment`: sandbox/production); confirm server support for Android tokens before wiring this.
12. **Tab M8 layout** — 1280×800 landscape/portrait polish, density, and memory use on 3 GB RAM.

## Reporting problems

Open an issue here for anything about the Android app. If it is unclear whether a problem is in the app or the game, open it here anyway and it will get routed.

You can also connect with any MUD client. See [connect and start](https://nilgiri.net/doku.php?id=nilgiri:connect) on the wiki.
