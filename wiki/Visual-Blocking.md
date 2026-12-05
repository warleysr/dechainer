# On-Device Visual Blocking (Machine Learning)

Text and DNS filtering can't see the images and videos inside mixed-content apps, where explicit media appears alongside normal posts and messages. Visual blocking covers that gap with an **on-device object detector** that looks for exposed (or covered) body parts in the media on your screen, and closes the app when it finds them.

Navigate to **Config > Visual Blocking** to configure it. Requires **Advanced blocking** (the Accessibility Service).

---

## The Model

| | |
|---|---|
| **Model** | [NudeNet v3](https://github.com/notAI-tech/NudeNet), `320n` variant, by notAI-tech: a nudity detector built on Ultralytics YOLOv8n |
| **Trained by** | notAI-tech (not by Déchaîner). Déchaîner bundles their published weights, converted from ONNX to TensorFlow Lite with `onnx2tf` |
| **File** | `app/src/main/assets/models/nsfw_model.tflite` (~12 MB), run with TensorFlow Lite on 2 CPU threads |
| **License** | NudeNet and YOLOv8 are published under AGPL-3.0 |
| **Privacy** | Runs entirely on the device. Screenshots are kept in memory only for the scan; nothing is saved or sent anywhere |

### Input
One **320×320 RGB image**, float32 values in `[0, 1]`. Each crop is scaled to fit while keeping its aspect ratio (letterboxed), and the empty space is padded with neutral gray (114, 114, 114).

### Output
A single tensor of shape **`[1, 22, 2100]`**:

- **2100 candidate boxes** (anchors): YOLOv8 predicts on three grids at strides 8, 16 and 32, which for a 320 input gives 40×40 + 20×20 + 10×10 = 1600 + 400 + 100 = 2100.
- **22 values per box**: 4 box coordinates (centre x, centre y, width, height, in input pixels), then a **0–1 confidence for each of the 18 classes**:

| # | Class | # | Class |
|---|---|---|---|
| 0 | `FEMALE_GENITALIA_COVERED` | 9 | `FEET_COVERED` |
| 1 | `FACE_FEMALE` | 10 | `ARMPITS_COVERED` |
| 2 | `BUTTOCKS_EXPOSED` | 11 | `ARMPITS_EXPOSED` |
| 3 | `FEMALE_BREAST_EXPOSED` | 12 | `FACE_MALE` |
| 4 | `FEMALE_GENITALIA_EXPOSED` | 13 | `BELLY_EXPOSED` |
| 5 | `MALE_BREAST_EXPOSED` | 14 | `MALE_GENITALIA_EXPOSED` |
| 6 | `ANUS_EXPOSED` | 15 | `ANUS_COVERED` |
| 7 | `FEET_EXPOSED` | 16 | `FEMALE_BREAST_COVERED` |
| 8 | `BELLY_COVERED` | 17 | `BUTTOCKS_COVERED` |

### How Déchaîner Reads It
Box coordinates are **ignored**. For each class, Déchaîner keeps the **highest confidence across all 2100 boxes**. It blocks when any **enabled** category's score is above **that category's threshold**: its own, if you set one, or the global threshold otherwise. In other words: *"is the model sure enough that one of the selected body parts is somewhere in this crop?"*

All 18 classes are selectable, grouped as **Explicit**, **Suggestive (covered)** and **Other body parts**.

---

## When a Scan Happens

Scanning is **event-driven, not periodic**:

1. **Only in target apps**, the apps you select in Visual Blocking.
2. **Triggered by "content changed" accessibility events** while that app is in front (scrolling, items loading, player controls updating), **at most once every 2 seconds**, and never while a scan is already running.
3. **Find media regions** in the active window's accessibility tree, in order of reliability:
   - views whose class name suggests media (`Image`, `Photo`, `Video`, `Media`, `Player`, `Gif`, `TextureView`, `SurfaceView`, `WebView`);
   - views whose accessibility label names media (`image`, `photo`, `video`, `gif`, `media`, in English and Portuguese), or one app-specific feed-card pattern;
   - only if nothing matched: a **geometric fallback** of up to 5 large, text-free leaf views with a photo-like aspect ratio.

   Regions must be at least 96 dp on each side. If no region is found, **no screenshot is taken**.
4. **Take one screenshot**, crop each region, and run the model on each crop (~100–200 ms per crop on a mid-range phone), stopping at the first crop where a selected category is over its threshold.
5. **Confirm**: a single hit only marks a *suspected* violation; Déchaîner rescans about 0.5 s later and **blocks only if a second hit lands within 4 s**. This filters out one-frame glitches.
6. **Block**: the app is closed and the block screen is shown (see escalation below).

---

## Configuration Guide

### 1. Select Target Apps
- Tap **Select Apps** and pick apps with feeds or chats where explicit media can appear. Preinstalled apps only appear after enabling **Show system apps** in the picker's menu.
- **Browsers are not recommended**: DNS filtering and browser policies already cover the web, a page usually becomes one full-screen region (see limitations), and constant page events mean a scan every 2 seconds.

### 2. Choose Detection Categories
- **Default**: the 5 *exposed* classes: genitalia (female and male), anus, female breast, buttocks.
- **Stricter**: add the 4 *covered* classes (swimwear, lingerie). Expect more false positives on beach, fitness and fashion content.
- **Other body parts** (belly, armpits, male chest, feet, faces) are collapsed by default, with a false-positive warning. Enabling a **face** category asks for confirmation, since it matches almost any photo of a person.

### 3. Thresholds
Each threshold is a **confidence threshold**: Déchaîner blocks when a category's score is **above** it.

- **Global threshold** (default 45%): used by every category without its own value.
- **Per-category threshold**: tap the value next to a category (`global 45%`, or its own value in bold) to set its own, or reset it with **Use global**. The model's confidence isn't on the same scale across classes, so a strict value for the explicit classes (e.g. 25–30%) and a looser one for covered classes (e.g. 60%) avoids choosing between missing explicit content and over-blocking.
- **Lower = stricter**: catches more, with more false positives.
- **Higher = looser**: catches less.

**Recovery code:** enabling a category or lowering any threshold is free. Disabling a category, raising a threshold, or resetting a category to a higher global value needs the code, and is refused while Visual Blocking is a permanent restriction.

---

## Escalation: Temporary App Suspension

Closing an app may not be enough if it gets reopened compulsively. With **suspension** enabled, once an app is blocked a set number of times within a time window (defaults: **5 blocks within 15 minutes**), it is suspended through Device Owner for a set duration (default **30 minutes**) instead of just being closed. Its icon greys out until the timer ends.

---

## Diagnosing Detection

The app has no on-screen view of scan results. **Debug builds** log every scan to the system log, so you can watch it live over adb while using a target app:

```bash
adb logcat -T 1 -v time | grep --line-buffered "NSFW scan"
```

Each scan logs the regions found, the crop, **all 18 class scores**, and each selected category's `score/threshold`; suspected and confirmed hits name the category that triggered. That tells you which of these is happening:

| What you see | Meaning |
|---|---|
| No lines while using the app | The app isn't a target, no events are firing, or it's within the 2 s throttle |
| `no media regions found` | No region detected; the log lists the large views on screen to show why |
| Crop close to the full screen | Body parts get shrunk ~7× into 320 px and score near zero (see limitations) |
| Every class at exactly `0.000`, faces included | The model received a blank image: the window is marked secure |
| A selected category's score just below its threshold | That category's threshold is too high |

Release builds don't write these logs.

---

## Known Limitations

- **Small details in large crops.** A crop is shrunk to 320×320, so when a region covers most of the screen (web views, full-screen players, the geometric fallback picking a large container), a body part taking 10% of the screen ends up a few dozen pixels wide and is often missed, even when faces in the same image score high.
- **Videos with nothing else changing.** Video frames don't produce accessibility events. Once the player's controls fade out and nothing else on screen updates, scanning stops until you touch the screen or the UI changes.
- **Secure windows can't be scanned.** Windows marked `FLAG_SECURE` (private/incognito browser tabs, DRM-protected video, some apps) are blank in screenshots, so every score is 0. Disabling incognito through browser policies closes the most common case.
- **Unlabeled custom views** only get the geometric fallback, which can crop the wrong area or miss the image.

---

## Possible Improvements (Not Implemented)

Both target the *small details in large crops* limitation; both should be measured with the debug log above (score and milliseconds per scan) on the same screens before choosing.

### 1. Tiled Scanning (smaller change)
Keep the 320 model, but split any crop much larger than 320 px into **overlapping ~320 px tiles** (e.g. 2×3 for a full screen) and score each tile, stopping at the first one over the threshold.

- **Effect**: body parts reach the model ~3× larger.
- **Cost**: one inference per tile, only for large crops (6 tiles ≈ 0.6 s on a mid-range phone). Model and APK size unchanged.
- **Change**: in `maybeScanForNsfwContent`, before `detector.predict(crop)`; the detector itself is untouched.

### 2. A Larger Input / Model
NudeNet v3.4 also publishes a **`640m`** model (YOLOv8m, trained at 640). Alternatively, the `320n` weights can be re-exported for a 640 input (YOLOv8 is fully convolutional), with a smaller gain since they were trained at 320.

- **Effect**: best accuracy on small details, and on detection in general for `640m`.
- **Cost**: roughly 4× the pixels, and for `640m` a much larger network. Expect around 1–2 s per crop on 2 CPU threads and a ~100 MB larger APK (estimates, not measured). With scans every 2 s that approaches continuous inference, so battery and heat need checking.
- **Change**: convert `640m.onnx` with `onnx2tf` and replace the asset. The output becomes `[1, 22, 8400]` (80² + 40² + 20²). `NsfwContentDetector` hardcodes `INPUT_SIZE = 320` and `NUM_ANCHORS = 2100`; reading both from the interpreter's input and output tensor shapes would let models be swapped without code changes.

### Related: Periodic Rescan
Independent of the two above: while a target app is in the foreground, also rescan on a timer (e.g. every 3 s) when no events arrive, keeping the existing throttle, confirmation and in-flight guard. This closes the *videos with nothing else changing* gap, at the cost of a screenshot and one inference every few seconds in target apps only. (Android allows an accessibility screenshot every 333 ms.)
