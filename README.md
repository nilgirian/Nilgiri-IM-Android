# Nilgiri IM (Android)

An Android client for [Nilgiri the Forgotten World](https://nilgiri.net), a MUD that has been running since the 1990s.

This repository is the Android port of the iOS app in [`nilgirian/Nilgiri-IM-Client`](https://github.com/nilgirian/Nilgiri-IM-Client). Like the iOS client, Nilgiri IM lets you play from a tablet or phone like a chat app: log in or create a character, follow a scrolling transcript with ANSI colors, and park the character when you leave. While the character is parked, the IM server can send push notifications for tells, whispers, prayers, combat, death, and link loss.

The app does not talk to the game over telnet. It connects over HTTPS to the Nilgiri IM server at `https://nilgiri.net/im`, which keeps the game session alive. The IM server is part of the game's server code, which is not public.

The app is Kotlin + Jetpack Compose + Material 3. **Milestone 1 (playable core) is in place:** login and parked-session resume, character creation, the ANSI transcript with the command bar and welcome menu, the live SSE stream with the since-poll fallback, and park/unpark on background/foreground. **Milestone 2 (multi-character and vitals) is in place:** up to six characters with a picker, per-character sessions and vitals, the HMV header, death and XP/level flashes, compass exit chips, and each character's grey last command. **Milestone 3 (play-screen chrome) is in place:** action slots and hot buttons (swipe left on the log), the keyboard settings card (swipe right on the log) with Matrix Mode, the credits launch splash, and Tab M8 layout polish. **Client-side porting is complete**, including FCM push notifications and per-character `/prefs` sync (imserver PR #204, iOS PR #189). Behavior and copy follow the iOS client closely so the two apps feel the same.

## Target hardware

Primary device: **Lenovo Tab M8** (8" 1280×800, Android 11 / API 30, 3 GB RAM).

Also developed and run on the **Android Studio emulator** (phone and tablet AVDs).

SDK levels for this project:

| Level | Value | Why |
| --- | --- | --- |
| `minSdk` | 26 (Android 8.0) | Covers the Tab M8 (API 30) and reasonably old phones |
| `targetSdk` | 36 | Play Console closed testing requires a target of at least 36 |
| `compileSdk` | 36 | Matches the target; AGP 8.13.2 supports API 36 (and 36.1) |

Compose BOM is pinned to `2026.06.01`. Compose 1.12 / BOM `2026.08.00` and later require `compileSdk` 37 and AGP 9.1+. Raising compileSdk to 37 later is a coordinated version bump (AGP 9.1+ and a newer Compose BOM), not a runtime change for the Tab M8.

## Building

- Android Studio (recommended) or the Gradle wrapper, with JDK 17
- Android SDK 36 installed in the IDE (SDK Platform 36). The first Android Studio sync after this bump may offer to install it. Source files can also be compile-checked with Kotlin 2.2.21 against the Compose 1.11.4 / Material 3 1.4.0 artifacts from BOM `2026.06.01` plus Android API stand-ins
- Open this folder, let Gradle sync, and run the `app` configuration on an emulator or a device

### Push notifications (FCM)

Push is optional at build time. Without a Firebase config the app builds and runs normally with push off (Firebase is never initialised; every Firebase call is guarded).

1. In the [Firebase Console](https://console.firebase.google.com/), open (or create) the project, add an **Android app** with package name `net.nilgiri.imclient`, and download its `google-services.json`.
2. Drop it in as **`app/google-services.json`**. It is gitignored; never commit it.
3. In the Firebase Console, make sure **Cloud Messaging** (Firebase Cloud Messaging API v1) is enabled for the project, and give the imserver the matching service-account credentials so it can send to `platform: "fcm"` tokens.
4. Sync Gradle and rebuild. `app/build.gradle.kts` applies the `com.google.gms.google-services` plugin only when that file exists.

On Android 13+ the app asks once for the notification permission after the first sign-in; if it is denied it does not ask again (turn it on in system Settings → Apps → Nilgiri IM → Notifications). Notifications use the high-importance "Game messages" channel. Tapping one opens the app on that character. A push for the character already on screen with the app in front is not shown.

### Gradle wrapper

`gradlew`, `gradlew.bat`, and `gradle/wrapper/gradle-wrapper.jar` are included (official Gradle 8.13 wrapper files). `gradle-wrapper.properties` requests **Gradle 8.13**, which matches Android Gradle Plugin 8.13.2. The machine that cut this scaffold did not have a system `gradle` or the Android SDK, so the wrapper was not regenerated with `gradle wrapper` and the project has not been compiled here. Android Studio will download the Gradle 8.13 distribution on first sync.

### Build warnings (Android #2)

With AGP 9.5.3 and Gradle 9.6.0, `assembleDebug` and `bundleRelease` build with no project-side warnings (checked with `--warning-mode all`). The project uses AGP 9's built-in Kotlin (no separate `org.jetbrains.kotlin.android` plugin) and new `ApplicationExtension` DSL, with the deprecated AGP 8 compatibility opt-out flags removed from `gradle.properties` and Gradle's configuration cache enabled. The Kotlin JVM target is set with `kotlin { compilerOptions { jvmTarget } }` instead of the deprecated `kotlinOptions`. FCM's token API (`onNewToken`, `FirebaseMessaging.token`) is deprecated in firebase-messaging 25.1 in favour of Installation-ID registration; it stays, annotated, because the IM server sends to FCM registration tokens.

### Signed release APK (no Android Studio)

Release signing reads a gitignored `keystore.properties` at the repo root. Without it `assembleRelease` and `bundleRelease` still build, but unsigned, and debug builds never need it. Play Console uploads must be signed, so fill this in before `./gradlew bundleRelease`.

1. Create a keystore once (keep it and its passwords somewhere safe; losing it means a new install can't update the old one):

```bash
keytool -genkeypair -v -keystore nilgiri-release.jks -alias nilgiri \
  -keyalg RSA -keysize 4096 -validity 10000
```

2. Copy the template and fill in the passwords and alias you just used:

```bash
cp keystore.properties.example keystore.properties
```

3. Build and install on the Tab M8:

```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

For a Play Console upload (closed testing), build the signed App Bundle instead:

```bash
./gradlew bundleRelease
# app/build/outputs/bundle/release/app-release.aab
```

Release builds run R8 with resource shrinking (Android #20). The R8 mapping file is packed into the AAB as `BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map`, so Play uploads it automatically and deobfuscates crashes and ANRs; a copy is also written to `app/build/outputs/mapping/release/mapping.txt`. Keep rules live in `app/proguard-rules.pro`. Native debug symbols are requested with `ndk { debugSymbolLevel = "FULL" }` and NDK r29, which would pack them into the AAB the same way, but the only native libraries in the bundle (`libandroidx.graphics.path.so` and `libdatastore_shared_counter.so`, both from AndroidX) are published already stripped, so AGP has no symbols to extract and Play's native-symbols warning may remain. It is informational and does not block publishing.

`keystore.properties`, `*.jks`, and `*.keystore` are in `.gitignore`, so the key and passwords never enter git. A debug build installed from Android Studio is signed with a different key: uninstall it before installing the release APK (and vice versa).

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

How the play screen fits the Tab M8 (portrait 800×1280 and landscape 1280×800):

- One activity with `windowSoftInputMode="adjustResize"`, edge-to-edge, and `configChanges` for rotation, so turning the tablet never rebuilds the session or the screen. The play column uses `safeDrawingPadding()` (system bars, cutout, and the keyboard), so the name bar, log, compass and command bar stack above the keyboard and never sit under it.
- The side cards are siblings of that column and pad for the same insets themselves. The right card's list is shortened by the keyboard plus 12 dp while one of its fields is editing (PR #184), so the editor rests on the keys.
- Cards are `min(300 dp, 84 % of the width)`. They open with a horizontal swipe anywhere on the log (right for Keyboard Settings, left for Action Slots) rather than from the screen edges, which Android keeps for its Back / home gestures. The swipe only locks once the finger has moved a touch slop sideways and 1.2× more than vertically, so scrolling the log and tapping links or hot buttons are unaffected; a tap on the dim, Back, or a swipe toward the edge closes the card.
- Hot buttons stack bottom-right of the log, 16 dp in from the edge. Six 44 dp plates shrink their gap first and then the plates (down to 24 dp), so they fit a short landscape log with the keyboard up.
- **Quick reference (iOS PR #217):** a QUICK REFERENCE chip sits just under the name bar, 32 dp in from the right of the log (left-card switch *Show quick reference button*, on by default). It opens the iOS quick-reference picture (`drawable-nodpi/quick_reference.webp`, 3200 × 1920 lossless WebP) full screen on black: pinch zooms up to 5×, a drag pans while zoomed, a tap on either purple guide line opens that guide, and any other tap or Back closes it while it is at the fit scale. The command keyboard stays down while it is open.
- **Hot button echo (iOS PR #212):** a hot button clears any draft and shows the line it sent as the grey hint in the command field (per character, screen memory only), so the next keystroke replaces it and Send on an empty field repeats it. It is not stored as the last command, and a typed Send drops it. Focus is left as it was.
- **Mouse wheel (Android #6):** a wheel or touchpad scroll on the log counts as the reader's own scroll, like a finger drag, so scrolling up from the bottom releases the bottom pin instead of snapping back to the newest line.
- **Hardware keyboard (iOS PR #212, Android #5):** with a physical keyboard attached, or when Return comes from a physical key, Return, Send and Say leave the command field focused even with the hide-keyboard switch on. With no hardware keyboard the switch still drops the keyboard on send.
- The compass row is folded away until an upward swipe on the input bar (or *Show compass* in the ⋮ menu), as on iOS. A downward swipe folds it and drops the keyboard, which gives the log back its height in landscape.
- The *Hide keyboard in portrait / landscape mode* switches decide whether Send and rotation drop or bring back the keyboard. Tablets default both to off, like iPad.

Memory on 3 GB RAM: each held character keeps at most 4,000 transcript lines (past that the oldest server lines drop in one chunk down to 3,500, iOS PR #216, so a busy log is not reshuffled on every line; an append renders only the new rows) and 100 history entries; the ANSI row cache only holds rows currently in the buffer and is dropped when the character or Matrix Mode changes; the splash art is an 800 px WebP in `drawable-nodpi` (about 50 KB on disk, under 3 MB decoded, never density-scaled) and leaves memory once the cover has faded.

## Package name

The iOS bundle identifier is `net.nilgiri.imclient`. This app uses the same string for `applicationId` and the Kotlin `namespace`, and as the planned secret-store service name (the iOS Keychain service is also `net.nilgiri.imclient`).

## Architecture (mirrors Nilgiri-IM-Client)

The iOS app is a single `IMSession` (`ObservableObject`) plus SwiftUI screens. There are no chat channels, DMs, typing indicators, or read receipts. It is a MUD session client.

| iOS | Android (this tree) | Role |
| --- | --- | --- |
| `NilgiriIMApp` / `RootView` | `NilgiriImApplication`, `MainActivity`, `NilgiriImApp` | App entry, dark Material 3 shell, state-driven root screen, outage alert, process lifecycle |
| `LoginView` | `ui/screens/LoginScreen` | Name, password, Enter Nilgiri / Resume parked session, Create new character |
| `CharacterCreateView` | `ui/screens/CharacterCreateScreen` | Name + email, then the create-step wizard (choices, text, confirm, emailed password) |
| `TranscriptView` | `ui/screens/TranscriptScreen` | ANSI transcript, disconnect separators, follow-at-bottom + New lines button, HMV name bar, command bar with history, the grey last command, and Say / Send |
| `CharacterPickerSheet` | `ui/screens/CharacterPicker` | Switch characters, add one (up to six), locked choose-a-character sheet after an unlink |
| `ActionPanel` compass, death / award flashes | `ui/screens/PlayOverlays` | N S W E U D chips from the room's exit listing; red death and yellow +XP / LEVEL! flashes |
| `HMVPrompt`, `RoomExitScan`, `CommunicationCommand`, canonical-name reader | `data/game/*` | Prompt parse and strip, death / award / alarm lines, exit listings, speech detection, the game's spelling of the login name |
| `KeyboardHidePreferences`, `MatrixMode` switches | `data/local/CharacterPreferences` (`PlaySettings`) | Per-character switches under the iOS keys (`im.hideKeyboardPortrait.<name>` and so on) |
| `KeyboardSettingsDrawer` | `ui/screens/SideDrawers` | Left card (swipe right on the log): keyboard switches, Matrix Mode, hot-button labels, keep last command, Say only / Autocorrect / Large status line, quick reference and HMV switches, info links, Unlink |
| `ActionMenuStore`, `ActionSlotsDrawer`, `HotButtonStack` | `ui/actions/ActionMenu`, `ui/screens/ActionSlots` | Right Actions / Hot Buttons card (swipe left on the log) and the play-screen hot buttons |
| `MatrixShade` | `ui/theme/Matrix` | Matrix Mode green, applied to the Material palette, the ANSI paint, and the play chrome |
| `LaunchSplash` | `ui/screens/LaunchSplash` | White credits cover with the knight-and-dice art (PR #183) |
| `GameMenuPanel` | `GameMenuPanel` in `TranscriptScreen` | Enter the game (`1`), Change password (`POST /password`), Quit (`0`), Delete character (`3`, only when the menu lists it), one after the other as full-width buttons; Delete is red (Android #15) |
| `Ansi.swift` | `ui/terminal/Ansi`, `AnsiText`, `TranscriptRenderer` | SGR parser, 80-column wrap and the communication wrap, links, colour carried across rows, including through prompt-only lines that are hidden (Android #12, iOS PR #224) |
| `IMSession` | `session/ImSessionManager` + `SessionUiState` | Login, resume, re-login, park, stream, poll, transcript buffer, menu, creation |
| `Models.swift` | `data/model/ImModels.kt`, `JsonFields.kt` | Login, since, lines, create steps, outage and device-limit decoding |
| `IMSession` HTTP/SSE | `data/network/ImServer`, `ImApiClient` | Endpoints, OkHttp calls, SSE read straight off `ResponseBody.source()` |
| `SessionSecrets` (Keychain) | `data/local/SessionSecrets` | Per-character token, session id, password; AES-256-GCM key in the Android Keystore |
| UserDefaults | `data/local/SessionStore` | Name, active character, roster, display names, per-character last seq / vitals / disconnect marker, open creation id |
| `PushRegistration` / APNs | `push/PushRegistration`, `NilgiriFirebaseMessagingService`, `PushNotifications` | FCM token, `/device` bind for every held character, channel, tap → switch character |
| `ActionMenuStore` server sync (PR #189) | `data/sync/PrefsSync` | Per-character `/prefs` pull on attach, debounced PUT, last write wins on `updatedAt` |

Root screen follows the iOS `RootView` rule: adding a character → login or creation over the play screen; signed in or choosing a character → transcript; creating → character creation; otherwise login.

Multi-character and vitals (Milestone 2, iOS `main` plus PR #181 and PR #182):

- **Characters:** up to six. Each held character keeps its own session, transcript, history, seq, vitals and header sequence, so switching is instant. Unlinking one, or losing its session, opens the locked picker with nobody selected while anyone else is still logged in (even when only one is left), or login when none are left; nothing switches by itself (Android #14, iOS PR #224). A switch, unlink, or quit that lands while an older switch or park is still waiting makes the older result a no-op, so it cannot repaint or unpark the character that was left. Counts come from login (`deviceCount` / `deviceLimit`) and `GET /characters`.
- **Vitals (PR #182):** the `<Nh Nm Nv>` prompt is stripped from the transcript and drives the yellow HMV name bar. A header only replaces one from an equal or newer line seq (strictly newer when clearing), each character keeps its own vitals and sequence, a saved DEAD header is never shown as current, and the entry backlog after a reentry cannot adopt a stale death.
- **Flashes and exits:** the death banner (debounced 2.5 s) holds 3 s (one second longer than iOS, Android #3) and queued +N XP! / LEVEL! pulses hold 2 s, then fade; the large flash text uses a line height of 1.05 × its size so wrapped lines no longer overlap. The room's exit listing lights the compass chips (iOS PR #211): an open exit is a plate, a dark exit is an outline that still sends, a closed door is the same outline with a black interior and a grey letter and does not send, and a direction the listing does not name is hidden (no plate, no letter) while keeping its slot so the others do not shift. Exit lines under `Obvious exits:` in the scrollback are also tappable (Android #16, iOS PR #227): open and dark exits (including `(too dark to tell)`) send `<direction>`, closed doors (both mortal `(door)` and immortal `(door) [3131]` / `(hidden)`) extract the door keyword from inside the parentheses and send `open <keyword> <direction>` (e.g. `open door west`, or `open iron north` for `(iron gate)`), the tapped row briefly brightens for 250 ms, and the MUD text is not rewritten.
- **Last command (PR #181):** each character remembers its last typed non-communication line (memory only). While that character's *Keep last command* switch is on (left card, default off), it shows grey in the empty field and Send repeats it. Compass taps do not change it, and it never leaks to another character.
- **Say (speech bubble left of Send):** posts `say` plus the typed text (sent as typed when it already starts with `say`), whole, with no `;` splitting, and leaves the grey last command alone. It is dimmed while the field is blank, follows the same keyboard hide switch as Send, and puts the draft back if the post fails.

Lifecycle (`ProcessLifecycleOwner`, port of `sceneWentBackground` / `sceneBecameActive`):

- **Background:** mark the disconnect point, stop the stream and poll, and `POST /park {"parked":true}` so the IM server keeps the MUD session and can push. Parking on the welcome menu unlinks (the server answers `{closed:true}`). Character creation is kept alive when backgrounded (Android #17, iOS PR #227): the wizard snapshot (without any typed password) is saved so returning or relaunching resumes the same step, and only explicit Cancel or leaving creation in the foreground aborts the draft.
- **Foreground:** `POST /park {"parked":false}`, catch up with `GET /since/{seq}`, reopen the SSE stream (1 s → 30 s backoff on drops), and `POST /badge/reset`.
- **Launch:** resume the stored bearer with `GET /since`, fall back to one password re-login, then claim active and unpark.
- **Logout:** Park and sign out (⋮ menu) keeps the stored pair (Resume parked session); Unlink, at the bottom of the left card while in the game, sends `POST /close`.

Play-screen chrome (Milestone 3, iOS `main` plus PR #183 and PR #184):

- **Keyboard settings (swipe right anywhere on the log, or ⋮ → Keyboard settings):** Hide keyboard in portrait mode, Hide keyboard in landscape mode, Show quick reference button, Matrix Mode, Show HMV in scrollback, Hide hot button labels, Keep last command, Say only (hide Send), Autocorrect, Large status line; then Report issues, Ultimate Beginner's Guide, Newbie guide, About Nilgiri IM, Gossip, Rank; Unlink at the bottom. Every switch is per character and a switch nobody has moved keeps its default. Show action help and the "Double tap to edit" line are gone (iOS PR #218); the quick reference explains the controls, and a saved `im.showActionHelp` is left alone and no longer read. **Show HMV in scrollback** (iOS PR #215, off by default) keeps the HMV prompt in lines that arrive after it is turned on, with a line break after a prompt that shares its line with more text; prompt-only lines show only while it is on, lines already in the log are not rewritten, and the status bar and compass read the counts and exits either way. Say only, Autocorrect and Large status line (iOS PR #213) are off by default. **Say only** hides Send; Return and Say both send as `say`, and a blank Return does nothing. **Autocorrect** off (the default, Android #4) also asks the keyboard for `TYPE_TEXT_FLAG_NO_SUGGESTIONS`, since Gboard ignores Compose's plain autocorrect-off hint; that also removes the composing region that could put a sent command back into the field (IM-Client #200). A change applies the next time the field takes focus. **Large status line** (Android #10) grows the name to 22 sp and the HMV counts and alarm to 20 sp. Beside the counts, when there is no red alarm, the bar shows resting, sitting, or sleeping from the latest prompt in muted grey (Android #13, iOS PR #224), with a short `on …` furniture phrase when the prompt has one. Autocapitalization is always off.
- **Matrix Mode:** display only. Every painted colour becomes a green of similar brightness (iOS `MatrixShade`: Rec. 709 luma as green, 18 % red, 8 % blue). Text is never changed.
- **Transcript text:** rows use the terminal font's own line height with no extra spacing, so ASCII art and boxes sit tight as on iOS. Speech and channel lines (iOS `CommunicationLine`: a channel `kind`, or `Name says, "…"`-style sentences) wrap with whole short words and a two-space continuation indent; on a portrait phone (smallest width under 600 dp) they are also 4 points larger and wrap at the columns that size fits. Tablets and landscape keep one size.
- **Word hilite (iOS `TranscriptWord`):** a quick tap on a word in the log paints a yellow wash behind it (green in Matrix Mode); the same word again clears it, another word moves it, and a tap on a gap leaves it alone. A word is the whitespace-delimited token with punctuation and symbols peeled off the ends, so `guard,` and `2.guard` hilite `guard` and `2.guard`. Hot buttons and actions send `<action> <word>` while it is lit, and sending keeps it. It follows its line as new lines arrive, and clears when its glyphs leave the visible log (scrolled away or covered by the keyboard), when its line leaves the buffer, or on a character switch. The tap never takes the touch: scrolling, the sideways card swipe, long-press selection, and links all work as before.
- **Action slots (swipe left anywhere on the log, or ⋮ → Action buttons):** up to 30 Actions and 6 Hot Buttons per character, seeded with `get all from corpse`, `inventory`, `drink water`, `eat bread`, `yibble` and smile / hit / look / flee (S H L F). Tap sends the text whole (no `;` splitting, as on iOS), followed by one space and the hilited log word when there is one, and closes the card; a blank row opens its editor instead; double tap edits the words and one of six colours; hold and drag reorders, a rightward swipe deletes an action, dragging an action below the list makes it a hot button, and dragging a hot button out of its well returns it to Actions. A text lives in one list only. Saved under the iOS keys `im.actionShortcuts.<name>` and `im.hotButtons.<name>`, and synced per character through the server's `/prefs` (iOS PR #189) once the player has edited them.
- **PR #184:** while a field in the right card has the keyboard, the list is shortened by the keyboard plus a 12 dp gap and the editing row (field, trash, and swatches) is scrolled to rest just above the keys.
- **Splash (PR #183, guidebook iOS PRs #196 / #197):** a white cover for three seconds, then a 0.35 s fade: the app name, "by Frederick Manligas Nacino", "Nilgiri the Forgotten World / by / Robert Jeremy Bogue and Frederick Nacino", the version line, and a last line "Nilgiri IM Client Guidebook" (underlined visited-link purple #551A8B, opens https://nilgiri.net/nilgiri/im_client; a tap does not dismiss the cover) an eighth of the screen down, with the knight and dice fitted underneath. Session restore runs behind it; the command keyboard waits for it.

Secrets are never in plain preferences: the token, session id, and password are encrypted per character (`token.<slug>` and so on, as on iOS) with an AES key that lives in the Android Keystore. `allowBackup` is off so ciphertext is never restored onto a device without its key.

## imserver HTTP and SSE contract

Base URL: `https://nilgiri.net/im`

JSON `Content-Type` is `application/json`. Authenticated session calls send `Authorization: Bearer <token>` and live under `/v1/sessions/{sessionId}…`. `{sessionId}` is percent-encoded, keeping unreserved characters (alphanumerics plus `-._~`).

### Unauthenticated

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| `POST` | `/v1/login` | `{name, password, color: true, multi: true, active: true, appVersion, platform: "fcm", deviceToken?, since?}` | `LoginResponse` |
| `POST` | `/v1/create` | `{name, email, appVersion, platform: "fcm"}` | create draft (`cid`, `greeting`, a `CreateStep`) or a finished `LoginResponse` |
| `POST` | `/v1/create/{cid}/answer` | `{value}` | next `CreateStep` or a finished `LoginResponse` |
| `DELETE` | `/v1/create/{cid}` | (none) | fire-and-forget abort; 404/410 are quiet |

`since` on login is the last line seq already on screen, so the login body can include catch-up lines. Android always sends `platform: "fcm"` on `/v1/login` and `/v1/create`, even before an FCM token exists, so the server opens the MUD connection as Android and checks the Android version line (Neo-Nilgiri PR #330); `deviceToken` (the FCM registration token) is added when one is already known. `"fcm"` rather than `"android"` because login with `multi` only accepts `apns` or `fcm`, and the server maps `fcm` to Android. iOS sends its APNs hex token with `environment`.

### Authenticated session routes

| Method | Path | Body | Notes |
| --- | --- | --- | --- |
| `GET` | `/v1/sessions/{id}/since/{seq}` | — | Catch-up. `seq` is `0` when the buffer is empty, otherwise the last line seq. Also polled while live (iOS PR #216): every 2 seconds while the stream is down, about every 30 seconds while the stream body is open (it still clears the push badge and notices a closed session), and once more the moment the stream attaches. |
| `GET` | `/v1/sessions/{id}/stream` | — | SSE live transcript (see below). |
| `POST` | `/v1/sessions/{id}/input` | `{text}` | Game command, or welcome-menu choice `1` / `0`. Response may include `menu` / `state` or `{closed:true}`. |
| `POST` | `/v1/sessions/{id}/password` | `{current, new}` | Welcome-menu password change. Success is `{ok:true}`; failure may include `{error}`. |
| `POST` | `/v1/sessions/{id}/park` | `{parked: true\|false}` | Park or go live. Parking on the welcome menu can return `{closed:true}` and unlink. |
| `POST` | `/v1/sessions/{id}/device` | `{token, platform: "fcm", multi: true, active}` | Bind the FCM token (iOS: APNs hex + `environment`). Sent for every held character, `active: true` only for the one on screen, after login, creation, a switch, and a new token. `multi` is always true so a bind does not unlink other characters on the device. An empty `token` clears the binding. Answers `{ok, active, count, limit, bound, platform}`; 409 `"device limit"` means six characters are already bound. |
| `GET` | `/v1/sessions/{id}/prefs` | — | This character's prefs: `{character, updatedAt (ms), actionShortcuts [{text,color}], hotButtons [{text,icon,color}], settings {…}}`, or `{character, updatedAt: 0}` when nothing was saved. `settings` holds only explicitly set switches (`hideKeyboardPortrait`, `hideKeyboardLandscape`, `hideHotButtonLabels`, `keepLastCommand`, `showActionHelp`, `matrixMode`). |
| `PUT` | `/v1/sessions/{id}/prefs` | same document | Last write wins on `updatedAt`. Answers `saved: true\|false` plus the authoritative document; `saved: false` means the server copy is newer and is adopted locally. The untouched fresh-install seed is never uploaded. 404/405 (older server) and offline are silent. |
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

**SinceResponse:** `closed`, `lines`, `disconnectedAt?`, `resumed?`, `menu?`, `state?`, `connected?`

**Creation and login errors (iOS PR #214, Android #7 / #8):** a non-empty server `message` is shown as sent; otherwise the creation `error` codes read as sentences (`short`, `long`, `nonalpha`, `registered`, `banned` / `locked`, `name`, `email`, `exists`, `aborted`, `closed`), and any other text is shown unchanged. Cancelling says no character was created, and leaving the app before the password step says creation was cancelled because you left the app. A login "No such character" adds "Check the spelling, or tap Create new character to make one."

**Version notice (imserver PR #298, iOS PR #220):** `POST /v1/login` and the opening `POST /v1/create` send `appVersion` (`BuildConfig.VERSION_NAME`). A non-empty `updateMessage` in the login or creation answer is shown once in an OK alert after the session opens; it never delays or refuses the session, older servers that omit it are fine, and resume and since polling do not show it again.

**Detached restore (imserver PR #203, iOS PR #188):** after a combined MUD and imserver restart a restored session keeps its old scrollback with no MUD attached. Android treats it as *detached* when since says `connected:false`, `closed` with `resumed`, or `410`; when the stream sends `event: disconnected` (or a `data:` object with `connected:false` and no `seq`); or when `POST /input` answers `409 not_connected` (legacy `500 not connected`, `410`, or `200 {closed:true}`). The transcript stays, the command bar, compass, and hot buttons give way to a Reconnect banner (the reason, or "Disconnected from the game." / "Reconnecting…"), and the stream and poll stop. **Nothing logs in again by itself (IM-Client #222, iOS PR #224):** launch, foreground, a switch, the poll, the stream and `POST /input` only show the latest scrollback with the banner; returning to the app runs one `/since` and goes live only if the MUD is attached again. Reconnect keeps the stored bearer and the scrollback, opens the login screen with the name and saved password filled in, and shows "Log in to reconnect."; any character can be entered from there. An explicit Log in for the detached character posts `/v1/login`; if that fails it stays detached with no background retry. `resumed:true` on login only means the buffer was reused: explicit `menu` / `state` win; without them the login's own lines decide (`Make your choice:` is the menu), and a detached reconnect otherwise lands on the welcome menu. `403 {"error":"wizlocked","message":…}` is shown on the banner (or the login form) instead of the outage alert and the character stays linked. A live since, a game line on the stream, or a successful login clears the state. Stream `401` / `403` / `404` stop the retry loop and leave the rejection to the since poll; `410` goes detached. Each held character keeps its own detached flag and reason across switches.

**LineDto:** `seq`, `at`, `kind`, `text`. Local disconnect separators are client-only (`kind` `"separator"`) and must not move the since cursor.

**ErrorResponse:** `{error: string}`

**DeviceCharacterList:** `limit` (default 6), `count`, `deviceBound`, `characters[]` with `sessionId`, `character`, `active`

**CreateStep:** `kind`, `label`, `info` (string or array of lines), `infoAnsi?`, `options` (strings or `{value, label}` / `text`), `error?`, `email?`. Kinds used by the iOS client: `text`, `password`, `confirm` (yes/no when no options are sent). Yes/No steps use direct **Yes** / **No** buttons and other discrete choices submit immediately on tap without a Next button (Android #18, iOS PR #227); free-text and password steps keep their input field and Next. A body that includes `token` is a finished login and starts the normal session.

**Menu flag:** boolean `menu` wins when both are present; `state` is `menu` or `playing`. Fresh login and finished creation land on the welcome menu. A linkdead reattach already in the game is playing.

### Status handling worth preserving

- 401 on login: wrong password; do not close a parked session. Some error strings mean the name is not a character yet (the login screen also offers create).
- 409 with `{error:"device limit"}`: no seventh character; message "This device already has 6 characters."
- Outage alert (OK / Retry): proxy (unreachable, or Apache 502/503) vs server (`503` + `{error:"mud_unavailable"}`). Some creation timeouts stay on the form instead of this alert.
- Welcome menu choices sent as `POST /input`: `1` enters the game, `0` quits and unlinks. Quit always returns to the name and password screen, even when the reply is not `{closed:true}` or the post fails; other logged-in characters stay linked (Android #15, iOS PR #224). Change password is a dialog that calls `POST /password`, not menu choice `2`.
- Delete character (Neo-Nilgiri PR #201): the red button under Quit shows only when the newest welcome menu text (ANSI stripped) contains `3) Delete this character.`, so it follows character switches, reconnects and `/since` catch-up. The dialog shows the game's warning and asks for the current password twice. Confirm sends `3`, then answers `Enter your current password to confirm deletion:` and `Re-enter your current password to permanently delete this character:` with the password; neither password goes into command history. `Your character has been permanently deleted. Good-bye!` (or the session closing after the second password) unlinks the character and forgets its token, session id, password and roster slot, then opens the locked picker when other characters are still logged in, or login, with a "Character deleted" notice. `Immortals cannot self-delete.` and `That password is incorrect.` / `Character deletion cancelled.` are shown in the dialog and the character stays linked. A deleted name answers login, resume and creation with `That character can no longer be used.`, which is shown as is; the stored password and roster entry for that name are dropped so it is not retried.

## Standing workflow

- Commit directly to `main` (no pull requests for this repository, per the 2026-11-26 rule). Keep commits small and focused.
- Do not rewrite published `main` history.
- Git commits must use the GitHub noreply author (`nilgirian <13307433+nilgirian@users.noreply.github.com>`). Never put a personal email in commits, code, or documentation.

## Roadmap

Done (Milestone 1, playable core):

1. HTTP client, server DTOs, outage / 401 / device-limit handling.
2. Keystore secrets, login, `/since` resume, re-login fallback, park/close, password change.
3. Character creation wizard, kept alive across backgrounding (snapshot saved without the password) with `DELETE` on explicit cancel.
4. ANSI transcript, command bar with history, welcome menu.
5. Live SSE stream, since-poll fallback, lifecycle park/unpark, badge reset.

Done (Milestone 2, multi-character and vitals):

6. **Multi-character** — up to six characters, picker, add / switch / unlink with fallback, `POST /active`, `GET /characters`.
7. **Vitals and chrome** — HMV header with the PR #182 sequence gate, death banner, XP/level pulses, compass exit chips, per-character grey last command (PR #181).

Done (Milestone 3, play-screen chrome — client-side porting complete):

8. **Action slots and hot buttons** — `ActionSlots` / `HotButton` with PR #184.
9. **Keyboard settings and Matrix Mode** — per-character switches; *Keep last command* lives there.
10. **Splash** — PR #183 credits cover with the knight-and-dice art.
11. **Tab M8 polish** — adjustResize / edge-to-edge insets, portrait and landscape layout, folding compass, shrinking hot buttons, bounded memory.

Done since: **resume reveal** (iOS `beginReveal`: on a login or since batch that brings a disconnect separator, the separator is parked on the bottom edge, held 0.4 s, then eased to the newest line over 1.0 s ease-in-out; a drag stops it, the launch cover and a character switch skip it) and a **signed release APK** via `keystore.properties`.

12. **Push notifications** — FCM + `POST_NOTIFICATIONS` + `POST /device` with `platform: "fcm"` (imserver PR #204). Needs `app/google-services.json`; see *Push notifications (FCM)* above.
13. **Per-character prefs sync** — Actions, Hot Buttons and the left-card switches follow the character across devices through `/prefs` (iOS PR #189). iCloud itself has no Android counterpart; the server copy replaces it.

## Reporting problems

Open an issue here for anything about the Android app. If it is unclear whether a problem is in the app or the game, open it here anyway and it will get routed.

You can also connect with any MUD client. See [connect and start](https://nilgiri.net/doku.php?id=nilgiri:connect) on the wiki.
