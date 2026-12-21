<div align="center">

<img src="assets/banner.svg" width="900" alt="Sonarix - your PC sound on your phone">

<br>

[![Latest release](https://img.shields.io/github/v/release/zetheres/Sonarix?style=for-the-badge&color=22d3ee&labelColor=0b1220)](https://github.com/zetheres/Sonarix/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/zetheres/Sonarix/total?style=for-the-badge&color=34d399&labelColor=0b1220)](https://github.com/zetheres/Sonarix/releases)
![Windows](https://img.shields.io/badge/Windows-10%20%7C%2011-3b82f6?style=for-the-badge&logo=windows&logoColor=white&labelColor=0b1220)
![Android](https://img.shields.io/badge/Android-8.0%2B-34d399?style=for-the-badge&logo=android&logoColor=white&labelColor=0b1220)
[![License](https://img.shields.io/badge/License-MIT-a78bfa?style=for-the-badge&labelColor=0b1220)](LICENSE)

<br>

<a href="https://github.com/zetheres/Sonarix/releases/latest/download/Sonarix-Setup.exe"><img src="assets/download-windows.svg" height="72" alt="Download for Windows"></a>
&nbsp;&nbsp;
<a href="https://github.com/zetheres/Sonarix/releases/latest/download/Sonarix.apk"><img src="assets/download-android.svg" height="72" alt="Download for Android"></a>

<sub>Windows 10 / 11 (64-bit) &middot; Android 8.0+ &middot; <a href="https://github.com/zetheres/Sonarix/releases/latest">All files</a> (portable zip too)</sub>

</div>

<br>

<img src="assets/h-features.svg" width="900" alt="Features">

<img src="assets/features.svg" width="900" alt="PC to phone, phone mic to PC, Wi-Fi or USB, mute PC sound, password login, find PC, live stats, quality presets, in-app updates">

<br>

<img src="assets/h-quickstart.svg" width="900" alt="Quick start">

<img src="assets/steps.svg" width="900" alt="1 Install, 2 Connect, 3 Listen">

> 🟡 **SmartScreen warning?** The apps are not code-signed. Click **More info**, then **Run anyway**.

<br>

<img src="assets/h-howto.svg" width="900" alt="How to use">

<details open>
<summary>&nbsp;<img src="https://img.shields.io/badge/-Wi--Fi-3b82f6?style=flat-square&logo=wifi&logoColor=white" align="absmiddle">&nbsp; <b>PC and phone on the same network</b></summary>
<br>

1. Open **Sonarix** on the PC and wait for *Waiting for phone...*
2. Open the phone app and tap **Find PC**.
3. Tap your PC in the list, then tap **Connect**.
4. First time only: type the PC password (PC app, *Setup*).
5. The status turns green and the sound plays on the phone.

🔎 Not found? Type the PC's IP address in the box under the list, and check that both are on the same Wi-Fi.

</details>

<details>
<summary>&nbsp;<img src="https://img.shields.io/badge/-USB-f97316?style=flat-square&logo=usb&logoColor=white" align="absmiddle">&nbsp; <b>No Wi-Fi needed</b></summary>
<br>

1. On the phone: **Settings → About phone**, tap **Build number** 7 times, then turn on **USB debugging** in *Developer options*.
2. Plug the phone into the PC and tap **Allow** on the phone.
3. In the PC app, switch **USB mode** on.
4. In the phone app, choose **USB**, tap **Find PC**, then **Connect**.

</details>

<details>
<summary>&nbsp;<img src="https://img.shields.io/badge/-Mic-8b5cf6?style=flat-square&logo=audacity&logoColor=white" align="absmiddle">&nbsp; <b>Phone as a PC microphone</b></summary>
<br>

1. Install the free [VB-Cable](https://vb-audio.com/Cable/) on the PC.
2. In the PC app (*Setup*), set **Phone mic plays on** to **CABLE Input**.
3. In the phone app, choose the **Mic** or **Both** mode, then connect.
4. In your call or recording app, pick **CABLE Output** as the microphone.

</details>

<details>
<summary>&nbsp;<img src="https://img.shields.io/badge/-Mute-ef4444?style=flat-square&logo=soundcharts&logoColor=white" align="absmiddle">&nbsp; <b>Sound only on the phone</b></summary>
<br>

Turn on **Mute PC sound** in the PC app (*Setup*). The PC speakers go silent while the phone is connected and come back when it disconnects. If the phone is silent too on your PC, turn it off.

</details>

<details>
<summary>&nbsp;<img src="https://img.shields.io/badge/-Help-eab308?style=flat-square&logo=helpdesk&logoColor=white" align="absmiddle">&nbsp; <b>Cannot connect?</b></summary>
<br>

- 📶 Both devices must be on the **same Wi-Fi**. Guest or "isolated" Wi-Fi blocks it. USB always works.
- 🛡️ The installer opens the Windows Firewall for you. With the portable zip, allow **TCP 48000** and **UDP 48001**.
- 🔐 Five wrong passwords block that address for one minute.
- 📜 The **Logs** tab in the PC app tells what went wrong.

</details>

<br>

<img src="assets/h-settings.svg" width="900" alt="Phone settings">

| Setting | What it does |
|:--|:--|
| ![Quality](https://img.shields.io/badge/Quality-ec4899?style=flat-square) | Studio, Balanced or Saver. Saver uses less data and bigger buffers |
| ![Jitter](https://img.shields.io/badge/Jitter%20buffer-3b82f6?style=flat-square) | More means fewer clicks on weak Wi-Fi, less means lower delay |
| ![Output](https://img.shields.io/badge/Output%20buffer-8b5cf6?style=flat-square) | The same idea for the phone speaker |
| ![Volume](https://img.shields.io/badge/Volume-22c55e?style=flat-square) | Volume of the stream |

<br>

<img src="assets/h-how.svg" width="900" alt="How it works">

```mermaid
flowchart LR
    A["🖥️ PC (Windows)<br/>WASAPI loopback"] -- "16-bit PCM audio" --> B["📱 Phone (Android)<br/>jitter buffer, audio out"]
    B -- "microphone PCM" --> A
    style A fill:#0e2a47,stroke:#22d3ee,stroke-width:2px,color:#e6f6ff
    style B fill:#2a1650,stroke:#a78bfa,stroke-width:2px,color:#f1e9ff
    linkStyle 0 stroke:#22d3ee,stroke-width:2px
    linkStyle 1 stroke:#f472b6,stroke-width:2px
```

- 🔌 One TCP connection (port 48000) carries everything, over Wi-Fi or USB: `[type:1][length:4][payload]`.
- 🎧 Raw 16-bit PCM in 10 ms frames: no codec delay, nothing extra to install.
- 🔐 Login uses PBKDF2 and HMAC. The password itself never travels.

<br>

<img src="assets/h-build.svg" width="900" alt="Build from source">

**Releases (automatic):** publish a GitHub release with a tag like `v1.0.0`. The workflow in `.github/workflows/release.yml` builds `Sonarix-Setup.exe`, `Sonarix-Portable.zip` and `Sonarix.apk` and attaches them.

```bat
:: PC from source (Windows)
PC\start.bat

:: APK on your PC (downloads JDK, Android SDK and Gradle on the first run)
Android\build.bat
```

<br>

<img src="assets/h-license.svg" width="900" alt="License">

MIT, see [LICENSE](LICENSE). The installer opens TCP 48000 and UDP 48001 in the Windows Firewall. The update checker reads the releases of `zetheres/Sonarix`.

<br>

---

<div align="center">

### Developed by Zetheres Maverick

[![Telegram](https://img.shields.io/badge/Telegram-26A5E4?style=for-the-badge&logo=telegram&logoColor=white)](https://t.me/Zetheres)
[![Website](https://img.shields.io/badge/Website-22d3ee?style=for-the-badge&logo=googlechrome&logoColor=white)](https://zetheres.pages.dev/)

<sub>If you like Sonarix, give it a ⭐ on GitHub.</sub>

</div>
