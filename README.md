# Sonarix

Stream your Windows PC sound to your Android phone, and your phone microphone to the PC.
Over **Wi-Fi or USB**, with a dark modern app on both sides.

- **PC to phone:** whatever plays on the PC is heard on the phone, with low delay.
- **Phone mic to PC:** use the phone as a PC microphone (with the free [VB-Cable](https://vb-audio.com/Cable/) as a virtual mic).
- **Wi-Fi or USB:** USB uses `adb reverse`, nothing to configure.
- **Password:** every PC gets its own random password on first start. Type it once in the phone app; it is remembered.
- **Mute PC sound:** the PC speakers stay silent while the phone is connected (one switch, on the PC and on the phone). If the phone disconnects, the PC pauses the music first and only then gets its sound back.
- **Live stats:** latency, ping, buffers, bitrate, dropped packets, level meters.
- **Settings in the phone app:** quality (Studio / Balanced / Saver), jitter buffer, output buffer, volume.
- **Updates:** both apps check GitHub releases when they start and can update themselves with one tap.

## Download

Go to the [latest release](../../releases/latest):

| File | For |
|---|---|
| `Sonarix-Setup.exe` | Windows installer (recommended) |
| `Sonarix-Portable.zip` | Windows, no installation |
| `Sonarix.apk` | Android 8.0+ |

## Quick start

1. Install **Sonarix** on the PC and open it. A window shows the PC password (also in *Setup*).
2. Install **Sonarix.apk** on the phone (allow "install unknown apps" once).
3. Same Wi-Fi: open the phone app, tap **Find PC**, pick your PC, tap **Connect**, type the password once.
   USB: turn on USB debugging on the phone, plug it in, switch on **USB mode** in the PC app, choose **USB** in the phone app.

The password stays the same until Sonarix is uninstalled from the PC. A reinstall creates a new one.

## Build it yourself

**Everything automatically:** create a release on GitHub (tag like `v1.0.0`). The workflow in `.github/workflows/release.yml`
builds the installer, the portable zip and the APK and attaches them to the release.

**PC from source (Windows):** double-click `PC/start.bat` (installs Python packages on first run).

**APK locally (no Android Studio):** double-click `Android/build.bat`. It downloads JDK 17, the Android SDK and Gradle on the
first run and writes `Android/Sonarix.apk`.

## How it works

One TCP connection carries everything (same for Wi-Fi and USB):
`[type:1][length:4][payload]`. Audio is raw 16-bit PCM (10 ms frames), so there is nothing to install and no codec delay.
Login: the password is stretched with PBKDF2 (100k rounds); both sides prove they know it with HMAC, the password itself never
travels. After 5 wrong tries an address is blocked for a minute.

## Notes

- The Android release is signed with the key in `Android/app/sonarix.keystore` so updates install over older versions.
  If you fork the project, create your own key (see `Android/app/build.gradle.kts`).
- The update checker reads releases of `zetheres/Sonarix`. Forks: change `GITHUB_REPO` in `PC/sonarix_server.py` and `REPO` in
  `Android/app/src/main/java/com/sonarix/app/Updater.kt`.
- The installer opens TCP 48000 and UDP 48001 in the Windows Firewall.

Made by **Zetheres Maverick**: [GitHub](https://github.com/zetheres) · [Telegram](https://t.me/Zetheres). MIT License.
