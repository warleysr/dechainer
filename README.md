<div align="center">
<img src="docs/logo.png" width="128" alt="Déchaîner logo">

# Déchaîner

**An impossible-to-bypass Android barrier against pornography and digital addiction.**

Device Owner restrictions, an Accessibility Service and an on-device ML model working together,<br>
built so that your future self can't simply turn it off.

[![Release](https://img.shields.io/github/v/release/warleysr/dechainer?style=flat-square&color=2e6b3f)](https://github.com/warleysr/dechainer/releases/latest)
[![Android](https://img.shields.io/badge/Android-11%2B-3ddc84?style=flat-square&logo=android&logoColor=white)](#installation)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7f52ff?style=flat-square&logo=kotlin&logoColor=white)
[![License](https://img.shields.io/github/license/warleysr/dechainer?style=flat-square&color=b8860b)](LICENSE)

[**Download the latest APK**](https://github.com/warleysr/dechainer/releases/latest) · [**Wiki**](https://github.com/warleysr/dechainer/wiki) · [How it works](#how-it-works) · [Features](#features) · [Installation](#installation) · [Recovery](#recovery-and-safety)

</div>

>[!TIP]  
>"In your struggle against sin, you have not yet resisted to the point of shedding your blood." - Hebrews 12:4

<br>

<table>
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_lock_screen.png" width="230"><br><sub><b>Panic button &amp; Focus mode</b>, reachable before unlocking</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_restrictions.png" width="230"><br><sub><b>System restrictions</b> via Device Owner</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_apps.png" width="230"><br><sub><b>Per-app</b> limits, groups and time windows</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_config.png" width="230"><br><sub><b>Organized settings</b> with grouped sections &amp; search</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5_appearance.png" width="230"><br><sub><b>Themes</b>: Material You, Liquid Glass &amp; palettes</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6_visual_blocking.png" width="230"><br><sub><b>Visual blocking</b> with on-device ML</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7_stats_dashboard.png" width="230"><br><sub><b>Statistics &amp; Streak</b> tracking</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8_focus_mode.png" width="230"><br><sub><b>Focus mode</b> (Pomodoro) sessions</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/9_impulse_lock.png" width="230"><br><sub><b>Impulse lock</b> and access challenges</sub></td>
  </tr>
</table>

> [!CAUTION]
> This software implements deep system-level modifications and is designed to be difficult to bypass. Proceed only if you fully understand the implications of Device Owner privileges. Read [Recovery and Safety](#recovery-and-safety) before installing.

## Why Déchaîner?

**Déchaîner** (pronounced [/de.ʃɛ.ne/](https://en.wiktionary.org/wiki/d%C3%A9cha%C3%AEner)) is a French verb meaning *to unleash, unchain, let loose*. Most blockers are one settings screen away from being disabled in a weak moment. Déchaîner is built the other way around:

| | Typical blocker | Déchaîner |
|---|---|---|
| Can be uninstalled on impulse | Yes | No, Device Owner prevents it |
| VPN / private DNS can be changed to get around it | Usually | Blocked at the OS level |
| Detects explicit images and video | Rarely, often in the cloud | Yes, 100% on-device |
| Blocks words typed or shown inside apps | Rarely | Yes, in the apps you choose |
| Turning it off | A toggle | A 16-character recovery code stored on paper |
| Your data | Often sent to a server | Never leaves the device |

## How it works

A regular Android app lives in a sandbox. It can't see what other apps show, can't stop you from changing system settings, and can be uninstalled with two taps. That's why most blockers are so easy to get around.

Déchaîner is granted two special powers that ordinary apps never get:

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>1. Device Owner</h3>
      <p>The same level of control companies use to manage work phones. It lets Déchaîner:</p>
      <ul>
        <li>lock system settings such as VPN, private DNS, factory reset and app installs</li>
        <li>force SafeSearch and site blocklists on browsers</li>
        <li>suspend apps, and stop any app from being uninstalled, including itself</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>2. Accessibility Service</h3>
      <p>The same access screen readers use to help blind users. It lets Déchaîner:</p>
      <ul>
        <li>read text on screen and as it's being typed</li>
        <li>look at images and video on screen, using an on-device ML model</li>
        <li>know which app and screen is open, to enforce time limits and block specific screens</li>
      </ul>
    </td>
  </tr>
</table>

Both are granted once, during setup, through [Shizuku](https://shizuku.rikka.app/). Only your **recovery code** can remove Device Owner privileges. If the Accessibility Service is turned off, Déchaîner immediately suspends all controlled apps (apps with time limits, time windows, reopening cooldowns, word blocking, visual blocking or screen/activity blocking) and blocks installing new apps until the service is re-enabled. That recovery code lives on a piece of paper, not in your head.

## Highlights

| | |
|---|---|
| 🛡️ **Device Owner restrictions** | Block VPNs, private DNS changes, factory reset, app installs, USB debugging and dozens more `UserManager` policies. |
| 🧠 **On-device visual blocking** | A local TensorFlow Lite model detects explicit images and video on screen and closes the app. Nothing is uploaded. |
| ⌨️ **Word blocking** | Blocks forbidden words when you submit a query or close the keyboard, or closes the app when they appear anywhere on screen. |
| 🚨 **Impulse lock** | A panic button on the lock screen that locks Déchaîner (and chosen apps) for 15 minutes to 6 hours, resistant to clock changes. |
| 🍅 **Focus mode** | Pomodoro sessions that suspend distracting apps during each focus period and give them back on breaks. |
| ⏱️ **Time limits and windows** | Daily limits per app or group, per weekday, allowed time windows, reopening cooldowns and usage warnings. |
| 🌙 **Color modes** | Grayscale, night light, extra dim or inversion during scheduled windows, which can't be switched off while active. |

## Features

<details>
<summary><b>System restrictions (Device Owner)</b></summary>

- Every Android system restriction (`UserManager` policy) can be toggled on. Three are pre-selected as recommended: block VPN configuration, block private DNS configuration, and block factory reset. Dozens of others are available in a searchable list (blocking app installs/uninstalls, safe boot, USB/ADB debugging, adding accounts, and more, depending on Android version).
- Per-app restriction editor: any restriction an individual app declares (via `RestrictionsManager`) can be inspected and applied to that app specifically.

</details>

<details>
<summary><b>Browser and network</b></summary>

- Forces a family-safe private DNS provider (Cloudflare Family, AdGuard DNS Family, CleanBrowsing, or a custom host).
- Applies `URLBlocklist` and `ForceGoogleSafeSearch` policies to browsers that support them.
- Any newly installed browser that doesn't support these policies is suspended outright instead of being left unrestricted.

</details>

<details>
<summary><b>App management and time limits</b></summary>

- Hide/block or instantly suspend individual apps.
- Block uninstallation on a per-app basis.
- Daily usage time limits per app or per group of apps, configurable per weekday, with a lock screen once the limit is reached.
- Allowed time windows, outside of which an app can't be opened.
- Optional usage warnings as notifications, in as many stages as you want, before a limit runs out.
- A minimum cooldown before an app can be reopened.
- Automatically suspends apps on the curated blocklist (including any app that handles `tg://` Telegram or Reddit links).
- Configurable (can be disabled in settings): automatically suspends apps rated 18+ or flagged with explicit content, checked against `play.google.com` when an app is installed or first opened.
- Automatically blocks torrent apps (detected by their ability to handle magnet links or `.torrent` files).

</details>

<details>
<summary><b>Word blocking</b></summary>

- **Active blocking:** monitors typed input in selected apps and shows a block screen when a forbidden word is submitted or the keyboard/input focus closes (avoiding unintended blocks mid-typing).
- **Passive blocking:** scans on-screen text (not just typed input) per app, useful for search results and feeds, and closes the app when a configured word appears anywhere on screen.

</details>

<details>
<summary><b>Visual blocking (on-device machine learning)</b></summary>

- A local TensorFlow Lite object detector ([NudeNet v3](https://github.com/notAI-tech/NudeNet) `320n`, YOLOv8-based, by notAI-tech) scores 18 body-part classes, exposed and covered, in on-screen images and video. No data leaves the device.
- In every window of the selected apps (including split screen, picture-in-picture and floating players), the Accessibility Service looks for media regions whenever the screen content changes (at most every 2 seconds) and, while a video or floating player is visible, on a timer (every 3 seconds by default); it crops them from a screenshot and runs the detector. The app is closed when a selected category scores above its threshold in two scans within 4 seconds.
- 13 categories can be selected: 5 exposed and 4 covered sexual ones, and exposed belly, armpits, male chest and feet. Each can be enabled on its own and given its own threshold, falling back to a global threshold; lower values block more. See the [wiki page](https://github.com/warleysr/dechainer/wiki/Visual-Blocking) for the model's exact output, scan triggers, diagnosing missed detections, and known limitations.
- Optional escalation: after a set number of blocks within a time window, the app is suspended for a configurable duration instead of just being closed.
- Optional, off by default: show which category triggered a block, with its score and threshold, hidden until tapped, plus a history of the last 100 blocks to help tune thresholds. Turning it on needs the recovery code.

</details>

<details>
<summary><b>Activity blocker</b></summary>

- Blocks specific Android screens (activities) by class name, with a log of recently accessed activities to help identify which ones to block.

</details>

<details>
<summary><b>Trusted apps</b></summary>

- Some apps (banking, payment, authenticator or work apps) refuse to run while any accessibility service is on. Trusted apps automatically pauses the Accessibility Service when you open a listed app, through the legitimate disable path, so nothing is suspended and installs stay allowed.
- Protection returns once you've been away from your trusted apps (another app, including one beside it in split screen, another profile or the screen locked) for the **return window** (default 30 s, configurable 0–600 s), after the allowed number of **trips away per pause** (default 3, configurable 1–50), or when the **maximum pause** runs out (default 10 min, configurable 1–180 min). A **cooldown** (default 2 min, configurable 0–120 min) stops pauses being chained and blocks reopening trusted apps until it expires. A notification shows the countdown, trips left and a "Resume now" action; a reboot also ends the pause.
- Device Owner restrictions stay on throughout. Adding an app or relaxing any limit requires the recovery code, and can be locked entirely as a permanent restriction. See the [wiki page](https://github.com/warleysr/dechainer/wiki/Trusted-Apps).

</details>

<details>
<summary><b>Impulse lock and access challenges</b></summary>

- A panic button on the lock screen, reachable even before authenticating: starts a 15-minute to 6-hour lock on Déchaîner itself, optionally also suspending a user-chosen list of apps for the same duration.
- The timer resists system clock changes and survives the app or its service being restarted.
- Opening Déchaîner requires biometric or device authentication, plus optional extra challenges. Any combination can be selected, and they run one after the other:
  - **Math:** a 5-problem arithmetic quiz.
  - **Words:** typing 32 words correctly in a row.
  - **Tetris:** playing for a configurable number of minutes (time only counts while actually playing). Gravity speeds up as levels rise, with a lock delay, line clear animations and sound effects that can be muted. When the time is up the game keeps going until you tap "Continue", so the current piece or line can be finished.
  - **Reflective reading:** reading a configurable number of texts (5 by default) about lust and self-control, picked at random from one of four sources: Bible verses (King James Version / João Ferreira de Almeida), Quran verses (Marmaduke Pickthall 1930 / original Arabic and project translations), quotes from philosophers and great writers, or your own phrases. Each text is timed for a slow reading pace based on its length, with words highlighted one by one, and the next one only unlocks when the time runs out.
- Every challenge screen has a "give up" button that goes back to the lock screen.

</details>

<details>
<summary><b>Focus mode (Pomodoro)</b></summary>

- Alternates focus periods with short breaks, and gives a long break after a configurable number of focus periods.
- A user-chosen list of apps is suspended during each focus period and restored as soon as the break starts.
- Sessions can be started from the lock screen without authenticating. Starting, resuming and skipping a break are always free; pausing or ending a session requires the recovery code.
- An ongoing notification shows the current phase, a live countdown and a progress bar, with quick actions for what doesn't need the recovery code. 
- All times are configurable.

</details>

<details>
<summary><b>Color modes</b></summary>

- Applies screen color filters during user-defined time windows (including windows that span midnight): grayscale, night light, extra dim (Android 12+) and color inversion, alone or combined, with adjustable intensity for night light and extra dim.
- While a window is active the filters can't be turned off: switching them off (e.g. from Quick Settings) is reverted right away, and the active window, the selected modes and their intensity can't be changed until it ends, unless a recovery session is active. Adding windows or modes never asks for the recovery code; removing them, changing intensity or disabling the feature does.
- On devices without a platform night light (e.g. some Samsung models), night light is drawn as an amber overlay by the Accessibility Service instead, since forcing the system setting there can black out the screen.
- Your own display settings are restored once the window ends, and also if the Accessibility Service is turned off. Requires the Accessibility Service and the `WRITE_SECURE_SETTINGS` permission, granted automatically through Shizuku when Device Owner is set up, or when enabling the feature if it's still missing.

</details>

<details>
<summary><b>Other safeguards</b></summary>

- Optional shuffled keypad, so the recovery code can't be memorized by watching finger position.
- Any configuration change requires the recovery code, which unlocks a 10-minute session (renewable) so it isn't asked for on every single action.

</details>

## Installation

**Requirements:** Android 11 or newer.

Becoming Device Owner requires a bridge between user space and system space. Follow these steps precisely:

1. **Install [Shizuku](https://shizuku.rikka.app/).** It's used to run the required ADB commands on the device itself.
2. **Enable Wireless Debugging** in Developer Options and pair it with Shizuku.
3. **Download and open Déchaîner** from the [latest release](https://github.com/warleysr/dechainer/releases/latest), and grant it access to Shizuku.
4. **Become Device Owner.** In the Config tab, follow the prompts to register the app as Device Owner. Déchaîner automatically bypasses the setup completion check so there is **no need to remove user accounts** from the device.
5. **Enable the Accessibility Service.** Still in the Config tab, turn on *Advanced blocking* (also applied through Shizuku). It's required for word blocking, visual blocking, activity blocking, torrent blocking, time limits and color modes. If this service is turned off, all controlled apps are suspended and installing new apps is blocked until it is re-enabled (so an unrestricted browser or app can't be installed in the meantime).

## Recovery and Safety

During setup, Déchaîner generates a unique **16-character recovery code**. It's the only ordinary way to disable restrictions or uninstall the app without a full device wipe (if a wipe is even permitted by your active settings).

A step-by-step wizard sets it up, both on first setup and whenever you generate a new code: write it down on paper, type it back from the paper to confirm every letter, then choose a safe place to store it.

> [!IMPORTANT]
> - **Write it on paper.** The key must be recorded by hand, on a physical piece of paper.
> - **Store it somewhere hard to reach**, such as a high shelf or a different building.
> - **Never store it digitally.** Not in notes, emails or cloud storage: you may end up blocking the very tools needed to retrieve it.

### If the code is lost

The Config tab offers a **forced removal** option as a deliberate last resort. It starts a 48-hour timer, and once it expires, Device Owner privileges can be removed without the recovery code. The delay exists so it can't be used as a quick bypass, and it can be cancelled at any time before it completes.

> [!WARNING]
> **Déchaîner is designed to be uncompromising.** Activating full system restrictions and then losing your recovery code may leave you permanently unable to change system settings or restore the device until the 48-hour forced removal completes. This self-lockout is intentional: it's what stops your future self from relapsing. Besides the recovery code and forced removal, there is no other backdoor.

## License

Déchaîner's source code is released under the [Apache License 2.0](LICENSE).

The bundled on-device NSFW detection model ([NudeNet v3](https://github.com/notAI-tech/NudeNet) `320n`, `app/src/main/assets/models/nsfw_model.tflite`) is licensed under the [GNU Affero General Public License v3.0 (AGPL-3.0)](LICENSE-AGPL-3.0).

**Disclaimer:** this software is provided "as is", without warranty of any kind. The developers are not liable for any data loss, system instability, or permanent device lockouts resulting from the use of Device Owner privileges.
