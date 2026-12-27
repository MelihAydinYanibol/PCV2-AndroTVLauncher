# PCV2 TV

A small, fast home screen for Android TV / Google TV with user accounts, PINs and
kid time limits from [PCV2](https://github.com/MelihAydinYanibol/PCV2).

![Screens](docs/screens.png)

- **Who's watching?** appears when the TV turns on, and again after every power-off.
- Everyone signs in with a 4-digit PIN. Five wrong tries lock that account for 30 seconds, then longer each time.
- **Adults** see all apps and have no limits.
- **Kids** see only the apps you allow. PCV2 decides how long they can watch, and the time left is always on screen.
- **Pinned apps:** hold OK on an app to pin it. Pinned apps get their own row on top; each user has their own.
- **Number keys** work everywhere: the small number next to an item is its key, and 0 goes back, switches user or opens Admin.
- **Profile pictures:** an emoji, or a photo sent from a phone on the same Wi-Fi (Admin → user → Picture).
- **Two looks:** Modern, or the flatter Classic (Admin → Look).
- **Admin** (6-digit PIN): users, allowed apps, PCV2 address and token, TV settings.
- English and Turkish, following the TV's language.
- Plain Android views, no libraries: the app is about 95 KB.

## Install on a TV

1. On the TV: Settings → System → About → press *Android TV OS build* seven times, then turn on
   **USB / network debugging** in Developer options.
2. On the PC, with the TV's IP address:

   ```powershell
   .\tools\setup-tv.ps1 -Tv 192.168.1.50
   ```

   Accept the prompt on the TV (run the command again if it timed out).
3. Choose the admin PIN on the TV, then fill in the PCV2 address and token and add users.
4. **Turn network debugging off again.** Anyone who can use adb can remove the app.

To remove it: `.\tools\setup-tv.ps1 -Tv 192.168.1.50 -Uninstall`

Typing the token is easier with the keyboard in the Google TV / Google Home phone app.

## PCV2 connection

Needs a PCV2 server with the TV endpoints ([PCV2 pull request 33](https://github.com/MelihAydinYanibol/PCV2/pull/33)).

1. Set `TV_TOKEN` in PCV2's `serverside/.env` and enter the same token on the TV (Admin → API token).
2. Create each kid in PCV2 under the name shown as *Name in PCV2* on the TV; see "Android TV" in
   PCV2's README.

Until PCV2 has given an answer for the day, or if it doesn't know the kid, the kid's "Daily limit
when PCV2 can't be reached" applies. The two calls the launcher makes are in
[docs/TV_API.md](docs/TV_API.md).

Without a connection the launcher keeps counting down PCV2's last answer for the day, and
delivers the usage later. Use HTTPS if the server is not on your home network: over plain
HTTP the token can be read by others on the network.

## How blocking works, and its limits

Android gives normal apps no way to close other apps, so the **app guard** is an accessibility
service: it sees which app is in front and brings the launcher back if that app isn't allowed.
Kids cannot sign in while the guard is off. The setup script also lets the app turn its guard
back on by itself.

- On most Google TVs the stock home screen stays the official default, so it can flash briefly
  after pressing Home before this launcher replaces it.
- Android safe mode or a factory reset gets around any app like this one.
- If a streaming box stays on while only the TV panel is off, it never notices. Turn on HDMI-CEC
  so the box sleeps together with the TV.
- HDMI inputs belong to the TV maker's own app. Kids can use them only if that app shows up under
  Allowed apps and you allow it.
- When time is up, a picture-in-picture video is asked to pause but its window is not closed (untested).

## Development

Needs JDK 17–21 and the Android SDK (path in `local.properties`).

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot"
.\gradlew testDebugUnitTest assembleRelease
```

The APK is `app/build/outputs/apk/release/app-release.apk`. It is signed with this PC's debug key
unless you add a `keystore.properties` (see `app/build.gradle.kts`). Updates must be signed with
the same key, so keep it.

| | |
|---|---|
| `Session.kt` | who is signed in, time counting, sync with PCV2, screen on/off |
| `GuardService.kt` | brings the launcher back when an app isn't allowed |
| `core/Rules.kt`, `core/Budget.kt` | the decisions, without Android code (unit tested) |
| `core/Store.kt` | everything saved on the TV |
| `MainActivity.kt`, `ui/` | the screens |
| `tools/mock_server.py` | stand-in for PCV2's TV endpoints |

### Virtual TV

```powershell
python tools/mock_server.py --token test-token --limit 600
& "$env:USERPROFILE\AndroidSdk\emulator\emulator.exe" -avd pcv2tv -memory 4096
```

The test data on it: admin PIN `123456`, kid Deniz `1111`, adult Parent `2222`. The PC is
`10.0.2.2` from there.
