<div align="center">

<img src="assets/logo.png" width="128" alt="Sonarix logo">

# Sonarix

**Your PC sound on your phone. Your phone mic on your PC.**<br>
Wireless audio bridge for Windows and Android, over Wi-Fi or USB.

[![Latest release](https://img.shields.io/github/v/release/zetheres/Sonarix?style=flat-square&color=22d3ee)](https://github.com/zetheres/Sonarix/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/zetheres/Sonarix/total?style=flat-square&color=2fa36b)](https://github.com/zetheres/Sonarix/releases)
![Platform](https://img.shields.io/badge/platform-Windows%20%7C%20Android-0e1014?style=flat-square)
[![License](https://img.shields.io/badge/license-MIT-8b93a7?style=flat-square)](LICENSE)

<br>

<a href="https://github.com/zetheres/Sonarix/releases/latest/download/Sonarix-Windows.exe"><img src="assets/download-windows.svg" height="72" alt="Download for Windows"></a>
&nbsp;&nbsp;
<a href="https://github.com/zetheres/Sonarix/releases/latest/download/Sonarix-Android.apk"><img src="assets/download-android.svg" height="72" alt="Download for Android"></a>

<sub>Windows 10 / 11 (64-bit) &middot; Android 8.0+ &middot; <a href="https://github.com/zetheres/Sonarix/releases/latest">All files</a></sub>

</div>

---

## ✨ What it does

> [!NOTE]
> Play music, a video or a game on your PC and hear it on your phone. Or use your phone as the PC microphone. Works over Wi-Fi, or over a USB cable with no Wi-Fi at all.

| | |
|:--|:--|
| **PC to phone** | Everything you hear on the PC plays on the phone, with low delay |
| **Phone mic to PC** | Use the phone as a PC microphone (with free [VB-Cable](https://vb-audio.com/Cable/)) |
| **Wi-Fi or USB** | USB uses `adb reverse`, nothing to set up |
| **Mute PC sound** | The PC stays silent while the phone is connected |
| **Password login** | Random password per PC. Type it once, the phone remembers it |
| **Find PC** | The phone finds your PC on the network by itself |
| **Live stats** | Latency, ping, buffers, bitrate, dropped packets, level meters |
| **Quality presets** | Studio, Balanced or Saver, with matching buffers |
| **In-app updates** | Both apps update from GitHub releases with one tap |

---

## 🚀 Get started

> [!TIP]
> The whole setup takes about two minutes. Install both apps, connect once, and you are done.

> [!IMPORTANT]
> 1. **Install** Sonarix on the PC with the Windows button above and open it. It shows your PC password (also in *Setup*).
> 2. **Install** the Android app with the Android button above. Allow "install unknown apps" once.
> 3. **Connect** the phone (see *How to use* below).
> 4. **Play** anything on the PC. The sound comes out of your phone.

> [!WARNING]
> The apps are not code-signed, so Windows SmartScreen may show a warning. Click **More info → Run anyway**.

---

## 📖 How to use

> [!TIP]
> Pick how you want to connect. Tap a title to open the steps.

<details open>
<summary><b>Over Wi-Fi</b></summary>
<br>

PC and phone must be on the same network.

1. Open **Sonarix** on the PC and wait for *Waiting for phone...*
2. Open the phone app and tap **Find PC**.
3. Tap your PC in the list, then tap **Connect**.
4. First time only: type the PC password (PC app, *Setup*).
5. The status turns green and the sound plays on the phone.

</details>

<details>
<summary><b>Over USB</b></summary>
<br>

No Wi-Fi needed.

1. On the phone: **Settings → About phone**, tap **Build number** 7 times, then turn on **USB debugging** in *Developer options*.
2. Plug the phone into the PC and tap **Allow** on the phone.
3. In the PC app, switch **USB mode** on.
4. In the phone app, choose **USB**, tap **Find PC**, then **Connect**.

</details>

<details>
<summary><b>Phone as a PC microphone</b></summary>
<br>

1. Install the free [VB-Cable](https://vb-audio.com/Cable/) on the PC.
2. In the PC app (*Setup*), set **Phone mic plays on** to **CABLE Input**.
3. In the phone app, choose the **Mic** or **Both** mode, then connect.
4. In your call or recording app, pick **CABLE Output** as the microphone.

</details>

<details>
<summary><b>Sound only on the phone</b></summary>
<br>

Turn on **Mute PC sound** in the PC app (*Setup*). The PC speakers go silent while the phone is connected and come back when it disconnects.

</details>

<details>
<summary><b>Cannot connect?</b></summary>
<br>

- Both devices must be on the **same Wi-Fi**. Guest or "isolated" Wi-Fi blocks it. USB always works.
- The installer opens the Windows Firewall for you. With the portable zip, allow **TCP 48000** and **UDP 48001**.
- Five wrong passwords block that address for one minute.

</details>

---

## 🎛️ Phone settings

> [!NOTE]
> Defaults work for most people. Change them only if you hear clicks or want lower delay.

- **Quality:** Studio, Balanced or Saver
- **Jitter buffer:** more means fewer clicks on weak Wi-Fi, less means lower delay
- **Output buffer:** the same idea for the phone speaker
- **Volume:** volume of the stream

---

## 🧩 Under the hood

> [!NOTE]
> No codec, no extra drivers on the phone. Plain PCM over one TCP connection.

- One TCP connection (port 48000) carries everything, over Wi-Fi or USB: `[type:1][length:4][payload]`.
- Raw 16-bit PCM in 10 ms frames: no codec delay, nothing extra to install.
- Login uses PBKDF2 and HMAC. The password itself never travels.
- PC side: Python with WASAPI loopback. Phone side: Kotlin.

## 🔨 Build from source

> [!TIP]
> **Run the PC app with Python**
> ```powershell
> git clone https://github.com/zetheres/Sonarix.git
> cd Sonarix\PC
> python -m pip install -r requirements.txt
> python sonarix_server.py
> ```
> Or just double-click `PC\start.bat`. It creates a virtual environment, installs the packages and starts Sonarix.

> [!NOTE]
> **Build the Android APK**
> - **On your PC:** double-click `Android\build.bat`. The first run downloads JDK 17, the Android SDK and Gradle, then writes `Android/Sonarix.apk`.
> - **With Android Studio:** open the `Android` folder and run the `app` module.

**You need:** Python 3.10 - 3.13 for the PC app. JDK 17, Android SDK 34 and Gradle 8.7 for the APK (the build script installs them).

---

## 📄 License

MIT, see [LICENSE](LICENSE). The installer opens TCP 48000 and UDP 48001 in the Windows Firewall. The update checker reads the releases of `zetheres/Sonarix`.

---

<div align="center">

### Developed by Zetheres Maverick

[![Telegram](https://img.shields.io/badge/Telegram-26A5E4?style=for-the-badge&logo=telegram&logoColor=white)](https://t.me/Zetheres)
[![Website](https://img.shields.io/badge/Website-22d3ee?style=for-the-badge&logo=googlechrome&logoColor=white)](https://zetheres.pages.dev/)

<sub>If you like Sonarix, give it a ⭐ on GitHub.</sub>

</div>
