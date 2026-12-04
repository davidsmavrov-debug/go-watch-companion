# GO Watch Companion

An independent Android companion for the Alcatel ONETOUCH GO WATCH (SM-03). Pair locally, sync your activity, and customize the watch over Bluetooth. The app requires no account and works with the original watch firmware.

## Install

1. Download `GO-Watch-Companion-1.0.0.apk` and `SHA256SUMS.txt` from [the v1.0.0 release](https://github.com/davidsmavrov-debug/go-watch-companion/releases/tag/v1.0.0).
2. Verify the APK against the SHA-256 in the release. On Windows, run `Get-FileHash .\GO-Watch-Companion-1.0.0.apk -Algorithm SHA256`. On Linux, run `sha256sum -c SHA256SUMS.txt`.
3. Open the APK on your phone. If Android prompts for permission to install from the app that opened it, grant that permission for the installation.
4. Wake the watch, open the companion, and allow Nearby devices access. The companion can scan for a watch that has never been paired. On the watch, swipe the green check left when the pairing request appears. If it times out, wake the watch and tap **Connect** in **Watch**. Disconnect any other app currently controlling the same watch.

Android 12 or later and Bluetooth Low Energy are required. Development testing used an SM-03 and a Samsung Galaxy A35 5G. Other watch models and phones may behave differently. The public release uses application ID `org.gowatch.recovery`. Preview installs use a separate ID and keep separate app data.

To pair a watch that was used with another phone, disconnect it from that phone first. In the companion, open **Watch → Add another watch**, select the watch, and approve the request on its screen. The companion reconnects to the most recently approved watch.

### If Android stops the installation

- **Install unknown apps.** In Android Settings, search for **Install unknown apps**, select the app opening the APK (such as your browser, file manager, or Obtainium), and enable **Allow from this source**. You can turn it off again after installing.
- **Google Play Protect.** If prompted to scan the APK, allow the scan. If Play Protect blocks the verified release APK and you choose to proceed, temporarily turn off **Scan apps with Play Protect** under **Google Play Store → profile icon → Play Protect → Settings**. Turn it back on immediately after installing. [Google Play Protect help](https://support.google.com/googleplay/answer/2812853/)
- **Samsung Galaxy Auto Blocker.** If the prompt names **Auto Blocker**, it can block APKs from GitHub or Obtainium even when the installer has permission. On compatible Galaxy phones, open **Settings → Security and privacy → Auto Blocker**. After verifying the release checksum, you can temporarily turn Auto Blocker off to install the APK, then turn it back on. If both protections block installation, you may need to turn both off temporarily. Turn both back on as soon as the installation finishes. [Samsung installation help](https://www.samsung.com/us/support/troubleshoot/TSG10001914/)

## Features

| Area | Features |
| --- | --- |
| Watch setup | Automatic reconnect, clock sync, battery bars, screen timeout, language selection, alarms, and a confirmed factory reset |
| Activity | Steps, calories, distance, active time, sleep, and saved heart-rate readings. Goal editing for supported activity metrics |
| Timeline | Activity and heart-rate history for today and the previous 30 calendar days |
| Notifications | Select apps to forward, including ChatGPT. SMS, call alerts, caller ID when available, and missed calls. The incoming-call icon is drawn by the watch firmware |
| Controls | Camera remote with a three-second countdown and selfie switch, media playback and volume, and Find My Phone / Find My Watch |
| Weather | Automatic local forecast when location and internet access are available |
| Dials | Built-in overlays, bundled custom artwork, and a square photo crop editor. Drag and pinch a photo, then send the 240 × 240 crop to the active supported dial |

The phone remembers the custom background last sent for each dial. The watch reports its active dial and style, while the actual custom bitmap stays on the watch. Send any previously loaded custom background once through this companion to register its preview. Mood uses its firmware-controlled backgrounds. Original wallpaper choices can be read locally when a compatible legacy Move installation is present.

If a factory reset leaves notification text visible with blank icons, open **Watch → Notifications → Restore notification icons**. Keep the watch connected until the restore finishes.

## Permissions and data

- **Nearby devices** connects the phone and watch. The connected-device service supports Bluetooth operations while Android allows it to run.
- **Notification access** lets the companion forward notifications from selected apps over Bluetooth. Enable it from **Watch → Notifications**, then choose the apps you want. Android has to post a notification before it can be forwarded. If Android blocks notification access as a restricted setting, review the restriction on the companion's Android App info screen.
- **Phone permissions** enable call alerts and supported actions. Android and the watch firmware determine which caller information and controls are available.
- **Contacts** lets the app resolve a caller number to a saved name when Android supplies the number. The lookup stays on the phone.
- **Camera access** lets the watch trigger the phone camera. Photos are saved locally under `Pictures/GO Watch`. Complete watch camera setup in the app to enable the supported background launch.
- **Location** is used to resolve your weather location. Android's location and geocoding providers may use the network, and forecast requests send location coordinates to [Open-Meteo](https://open-meteo.com/).
- Activity history and the current personal dial crop are stored on the phone. The app prunes expired history on launch and sync, and replaces the personal crop when a new one is successfully transferred. Uninstalling or clearing app data removes these local records.

## Build from source

The release build uses PowerShell 7 on Windows, JDK 21, the Android SDK 35 platform, and Android SDK Build Tools 35. The project builds directly with the SDK tools and has no Gradle or Maven dependencies.

Create a signing key outside the repository if you do not have one. Keep it and its password for future updates.

```powershell
& "$env:JAVA_HOME/bin/keytool.exe" -genkeypair -keystore "$HOME/gowatch-release.p12" -storetype PKCS12 -alias gowatch -keyalg RSA -keysize 3072 -validity 10000
$env:GOWATCH_STORE_PASS = Read-Host "Keystore password" -MaskInput
./android/build.ps1 -AndroidJar "$env:ANDROID_SDK_ROOT/platforms/android-35/android.jar" `
  -BuildTools "$env:ANDROID_SDK_ROOT/build-tools/35.0.0" -JavaHome $env:JAVA_HOME `
  -OutputDirectory ./dist -Keystore "$HOME/gowatch-release.p12"
Remove-Item Env:GOWATCH_STORE_PASS
```

The script signs, verifies, and hashes the APK. A build signed with your own key can be installed independently. Android requires the same signing key to update an existing installation of the same application ID.

## Support and contributions

Open an issue with your Android version, watch model, companion version, reproduction steps, and the behavior you observed. Remove Bluetooth addresses, notification text, phone numbers, location, and health information from logs you share.

Created by **David Mavrov** with **OpenAI Codex**. The project is independent of Alcatel and TCL. [Report an issue](https://github.com/davidsmavrov-debug/go-watch-companion/issues) · [Support David on Ko-fi](https://ko-fi.com/davidmavrov)

The companion source is licensed under [GNU GPL v3](LICENSE). See [artwork and compatibility credits](NOTICE.md).
