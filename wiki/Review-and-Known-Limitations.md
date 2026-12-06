# Review & Known Limitations

This page documents technical bottlenecks, known architectural constraints, UX friction spots, and open bug investigations identified from community testing and GitHub issues. 

Contributors and developers should use this document as a backlog of areas requiring code review, refactoring, or upstream feature attention.

---

## 1. UX & Configuration Friction Points

### 1.1 Inverted Intuition on the Visual Blocker Sensitivity Slider (Issues #82, #83)
- **Problem**: In **Config > Visual Blocking**, the slider controls the confidence threshold percentage (0% to 100%).
- **Current Behavior**: A *higher* percentage (e.g., 75%) means the machine learning model requires a higher confidence score before triggering, which **decreases** false positives. Conversely, a *lower* percentage (e.g., 20%) triggers aggressively on almost anything (default: 45%).
- **User Confusion**: Users frequently interpret "Sensitivity" as "detection power" (thinking 90% is hyper-sensitive and 10% is relaxed). As a result, users experiencing false alarms dial the slider down to 10% or 1%, which makes the false triggers worse.
- **Recommendation for Review**: Clarify the label in `VisualBlockingScreen.kt` from *"Sensitivity"* to *"Strictness / Confidence Threshold"*, and add explicit helper text: *"Higher values reduce false alarms; lower values trigger more aggressively."*

### 1.2 Browser Search Suggestions Triggering Passive Keyword Blocks (Issue #81)
- **Problem**: When a user adds a word like `proxy` to Passive Blocking on a browser and types `pro` in the URL bar, the search engine's dropdown suggests `proxy list`.
- **Current Behavior**: The Accessibility Service detects the text `proxy` on screen and immediately terminates the browser.
- **Recommendation for Review**: Consider ignoring text nodes located inside `AutoCompleteTextView` or search engine suggestion list containers, or display an in-app tip advising users to use **Active Blocking** on browsers instead of Passive Scanning.

---

## 2. Bug Investigations & Edge Cases

### 2.1 Manually Unsuspended Apps Being Re-Suspended (Issue #84 - RESOLVED)
- **Symptom**: A user manually unsuspends an essential work app (such as Telegram or Discord) in the Apps tab, but the app gets automatically re-suspended later, forcing the user to retrieve the recovery key again.
- **Resolution**: Implemented persistent manual suspension tracking in `AppRepository` (`manual_suspensions_prefs`). Any app whose suspension is manually toggled (suspended or unsuspended) is governed exclusively by user action: automated evaluators (Play Store rating checks, browser restrictions, torrent checks, and accessibility status reconciliations) respect manual exemptions and will never automatically suspend a manually unsuspended app.

### 2.2 Edge Panel / Floating Window Bypasses (Issue #64)
- **Symptom**: On custom skins with floating windows (such as Samsung Edge Panel, Oppo Smart Sidebar, or Xiaomi Floating Windows), an app blocked by a time window or daily limit can still be launched inside a mini-floating window over the block card.
- **Cause**: Déchaîner displays an overlay activity (`OutsideTimeWindowActivity` / `TimeUpActivity`) when an app comes to the foreground. In multi-window or floating mode, the target app remains resumed underneath or alongside the blocker activity without losing focus.
- **Recommendation for Review**: When an app's time window or daily limit is active, consider calling `DevicePolicyManager.setPackagesSuspended` directly instead of merely relying on foreground activity interception.

### 2.3 OEM Zombie Accessibility Service (Issue #55)
- **Symptom**: On Infinix/Tecno (XOS/HiOS) and some Xiaomi builds, clearing recent apps invokes proprietary task killers (`tranpm manual_oneKeyClean`), which kills the `DechainerAccessibilityService`. The Android settings toggle remains ON, but the system displays *"Not working. Tap for info"*.
- **Recommendation for Review**: 
  - Investigate adding a lightweight sticky foreground service (`START_STICKY`) with a low-priority notification when aggressive OEM power management is detected.
  - Implement a periodic worker or broadcast receiver that tests accessibility responsiveness and auto-rebinds via Shizuku where possible.

---

## 3. Platform & Architectural Limitations

### 3.1 Single-Activity Architecture vs. Screen Blocking (Issue #44)
- **Constraint**: The Activity Blocker can only intercept Android Activities registered in `AndroidManifest.xml`.
- **Limitation**: Modern applications (YouTube, Instagram, WhatsApp) render tabs (Shorts, Reels, Status) as Jetpack Compose views or Android Fragments inside one unified `MainActivity`. They cannot be individually targeted by class name without parsing internal view hierarchies.
- **Alternative**: Advise users to combine Active/Passive keyword blocking with external open-source patches (like Morphe).

### 3.2 Lack of `AllowDeletingBrowserHistory` on Android Chrome (Issue #75)
- **Constraint**: The Chromium team only implements the `AllowDeletingBrowserHistory` enterprise policy on ChromeOS and Desktop Chrome. It is not currently parsed by Chrome on Android.
- **Mitigation**: Users who need history retention must rely on browser time limits, strict DNS logging (e.g. NextDNS query logs), or enterprise browsers like Samsung Internet.

### 3.3 Hardware & OEM Blocks (`onCommand block shell` on Vivo / OriginOS)
- **Constraint**: Devices running recent Vivo/OriginOS/Funtouch firmware intercept the `dpm set-device-owner` command at the proprietary framework level.
- **Mitigation**: Documented clearly in the Installation Guide so users understand this is an OEM firmware barrier, not a Déchaîner software defect.

### 3.4 Visual Blocking Detection Gaps
- **Constraint**: The NudeNet `320n` detector sees each crop at 320×320, and scans are triggered only by accessibility content-change events.
- **Limitations**: Small body parts in large (often full-screen) crops are missed; videos stop being scanned once nothing else on screen changes; windows marked `FLAG_SECURE` are blank in screenshots and always score 0.
- **Possible improvements (not implemented)**: Both options below target the *small details in large crops* limitation and should be measured with the debug log described in [On-Device Visual Blocking](Visual-Blocking#diagnosing-detection) (score and milliseconds per scan) on the same screens before choosing.

#### 1. Tiled Scanning (smaller change)
Keep the 320 model, but split any crop much larger than 320 px into **overlapping ~320 px tiles** (e.g. 2×3 for a full screen) and score each tile, stopping at the first one over the threshold.

- **Effect**: body parts reach the model ~3× larger.
- **Cost**: one inference per tile, only for large crops (6 tiles ≈ 0.6 s on a mid-range phone). Model and APK size unchanged.
- **Change**: in `maybeScanForNsfwContent`, before `detector.predict(crop)`; the detector itself is untouched.

#### 2. A Larger Input / Model
NudeNet v3.4 also publishes a **`640m`** model (YOLOv8m, trained at 640). Alternatively, the `320n` weights can be re-exported for a 640 input (YOLOv8 is fully convolutional), with a smaller gain since they were trained at 320.

- **Effect**: best accuracy on small details, and on detection in general for `640m`.
- **Cost**: roughly 4× the pixels, and for `640m` a much larger network. Expect around 1–2 s per crop on 2 CPU threads and a ~100 MB larger APK (estimates, not measured). With scans every 2 s that approaches continuous inference, so battery and heat need checking.
- **Change**: convert `640m.onnx` with `onnx2tf` and replace the asset. The output becomes `[1, 22, 8400]` (80² + 40² + 20²). `NsfwContentDetector` hardcodes `INPUT_SIZE = 320` and `NUM_ANCHORS = 2100`; reading both from the interpreter's input and output tensor shapes would let models be swapped without code changes.

#### Related: Periodic Rescan
Independent of the two above: while a target app is in the foreground, also rescan on a timer (e.g. every 3 s) when no events arrive, keeping the existing throttle, confirmation and in-flight guard. This closes the *videos with nothing else changing* gap, at the cost of a screenshot and one inference every few seconds in target apps only. (Android allows an accessibility screenshot every 333 ms.)
