<div align="center">

<img src="assets/logo.png" width="128" alt="Sonarix logo">

# Sonarix

**Your PC sound on your phone, your phone mic on your PC.**<br>
Wireless audio bridge for Windows and Android, over Wi-Fi or USB.

[![Latest release](https://img.shields.io/github/v/release/zetheres/Sonarix?style=flat-square&color=22d3ee)](https://github.com/zetheres/Sonarix/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/zetheres/Sonarix/total?style=flat-square&color=2fa36b)](https://github.com/zetheres/Sonarix/releases)
![Platform](https://img.shields.io/badge/platform-Windows%2010%20%7C%2011%20%2B%20Android%208-0e1014?style=flat-square)
[![License](https://img.shields.io/badge/license-MIT-8b93a7?style=flat-square)](LICENSE)

<br>

<a href="https://github.com/zetheres/Sonarix/releases/latest/download/Sonarix-Setup.exe"><img src="assets/download-windows.svg" height="72" alt="Download for Windows"></a>
&nbsp;&nbsp;
<a href="https://github.com/zetheres/Sonarix/releases/latest/download/Sonarix.apk"><img src="assets/download-android.svg" height="72" alt="Download for Android"></a>

<sub>Windows 10 / 11 (64-bit) &middot; Android 8.0+ &middot; <a href="https://github.com/zetheres/Sonarix/releases/latest">All files</a> (portable zip too)</sub>

[Features](#features) &nbsp;&bull;&nbsp; [Quick start](#quick-start) &nbsp;&bull;&nbsp; [Settings](#phone-settings) &nbsp;&bull;&nbsp; [Build](#build-from-source) &nbsp;&bull;&nbsp; [License](#credits--license)

</div>

---

## Features

> [!NOTE]
> **Audio**
> - **PC to phone:** whatever plays on the PC is heard on the phone, with low delay
> - **Phone mic to PC:** use the phone as a PC microphone (with the free [VB-Cable](https://vb-audio.com/Cable/) as a virtual mic)
> - **Wi-Fi or USB:** USB uses `adb reverse`, nothing to configure
> - **Mute PC sound:** the PC stays silent while the phone is connected

> [!NOTE]
> **Safe and simple**
> - **Password:** every PC gets its own random password on first start. Type it once in the phone app, it is remembered
> - **Find PC:** the phone finds your PC on the network by itself
> - **Live stats:** latency, ping, buffers, bitrate, dropped packets and level meters
> - **In-app updates:** both apps check GitHub releases and update with one tap

## Quick start

> [!IMPORTANT]
> 1. **Install** Sonarix on the PC with the Windows button above and open it. A window shows your PC password (also in *Setup*).
> 2. **Install** the Android app with the Android button above (allow "install unknown apps" once).
> 3. **Same Wi-Fi:** open the phone app, tap **Find PC**, pick your PC, tap **Connect** and type the password once.
> 4. **USB instead:** turn on USB debugging on the phone, plug it in, switch on **USB mode** in the PC app and choose **USB** in the phone app.

> [!TIP]
> The password stays the same until Sonarix is uninstalled from the PC. A reinstall creates a new one.

> [!WARNING]
> The apps are not code-signed, so Windows SmartScreen may show a warning. Click **More info → Run anyway**.

**You need:** Windows 10 or 11 (64-bit) and an Android 8.0+ phone on the same Wi-Fi (or a USB data cable).

## Phone settings

> [!TIP]
> - **Quality:** Studio, Balanced or Saver
> - **Jitter buffer** and **output buffer:** more buffer means fewer clicks, less buffer means lower delay
> - **Volume** of the stream

## Build from source

> [!TIP]
> **Everything automatically:** publish a release on GitHub (tag like `v1.0.0`). The workflow in `.github/workflows/release.yml` builds `Sonarix-Setup.exe`, `Sonarix-Portable.zip` and `Sonarix.apk` and attaches them to the release.
>
> **PC from source:** double-click `PC/start.bat` (installs the Python packages on first run).
>
> **APK on your PC:** double-click `Android/build.bat` (downloads JDK, Android SDK and Gradle on the first run).

## How it works

> [!IMPORTANT]
> 1. **One connection:** a single TCP connection carries everything, `[type][length][payload]`, the same for Wi-Fi and USB.
> 2. **Audio:** raw 16-bit PCM in 10 ms frames, so there is no codec delay and nothing extra to install.
> 3. **Login:** the password is stretched with PBKDF2 and both sides prove they know it with HMAC. The password itself never travels. After 5 wrong tries an address is blocked for a minute.
> 4. **PC side:** WASAPI loopback capture (Python). **Phone side:** Kotlin, native Android audio.

## Credits & license

> [!NOTE]
> - **Sonarix** is released under the [MIT License](LICENSE).
> - The installer opens TCP 48000 and UDP 48001 in the Windows Firewall.
> - The update checker reads the releases of `zetheres/Sonarix`.

---

<div align="center">

### Developed by Zetheres Maverick

[![Telegram](https://img.shields.io/badge/Telegram-26A5E4?style=for-the-badge&logo=telegram&logoColor=white)](https://t.me/Zetheres)
[![GitHub](https://img.shields.io/badge/GitHub-181717?style=for-the-badge&logo=github&logoColor=white)](https://github.com/zetheres)

<sub>If you like Sonarix, give it a ⭐ on GitHub.</sub>

</div>
