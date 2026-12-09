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

13 classes are selectable, grouped as **Explicit** (the 5 *exposed* sexual ones), **Suggestive (covered)** (4) and **Other body parts (exposed)**: belly, armpits, male chest and feet. Faces and covered belly, armpits and feet are left out: they match ordinary photos of people.

---

## When a Scan Happens

1. **Only in target apps**, the apps you select in Visual Blocking, in **every window they show** on the main screen: the app in front, a split-screen half, a picture-in-picture window, or a floating player drawn over other apps.
2. **Triggered by accessibility events** from a target app's window (scrolling, items loading, player controls updating, a window appearing), or while a target app is in front, **at most once every 2 seconds**, and never while a scan is already running.
3. **Rescanned on a timer** while a target app shows a floating window or a video-like region (a view whose class names a video, player, `SurfaceView` or `TextureView`, or any media region covering at least a third of its window, since many apps draw video in views with generic names), every 3 seconds by default (see [Rescan](#4-rescan-videos-and-floating-players)). Video frames send no events, so without this a video is only checked when something else on screen changes. The timer stops when nothing like that is visible or the screen turns off. A scan also runs when the screen is unlocked and when the service starts, so a video that's already playing is checked.
4. **Find media regions**:
   - a floating or picture-in-picture window is taken **whole**, since players expose few views;
   - in any other window, regions are found in its accessibility tree and clipped to the window. A region covered by another app's window is still scanned, since that window may be see-through. In order of reliability:
     - views whose class name suggests media (`Image`, `Photo`, `Video`, `Media`, `Player`, `Gif`, `TextureView`, `SurfaceView`, `WebView`);
     - views whose accessibility label names media (`image`, `photo`, `video`, `gif`, `media`, in English and Portuguese), or one app-specific feed-card pattern;
     - only if nothing matched: a **geometric fallback** of up to 5 large, text-free leaf views with a photo-like aspect ratio.

   Regions and windows must be at least 96 dp on each side. If no region is found, **no screenshot is taken**. The target window in front (the focused one, or the app in front's largest window when another app has focus) gets every region; other target windows add **at most 3 crops** per scan, floating ones first.
5. **Take one screenshot**, crop each region, and run the model on each crop (~100–200 ms per crop on a mid-range phone), stopping at the first crop where a selected category is over its threshold.
6. **Confirm**: a single hit only marks a *suspected* violation; Déchaîner rescans about 0.5 s later and **blocks only if a second hit on the same app lands within 4 s**. This filters out one-frame glitches.
7. **Block**: if the app that was hit is still a target and still on screen, it's closed and the block screen is shown (see escalation below). For a floating player, closing pauses it (it disappears for a moment and comes back paused); a picture-in-picture window is removed, and reopening the app finds the video paused. With escalation, the suspension keeps a floating player hidden until it ends.

---

## Configuration Guide

### 1. Select Target Apps
- Tap **Select Apps** and pick apps with feeds or chats where explicit media can appear. Preinstalled apps only appear after enabling **Show system apps** in the picker's menu.
- **Browsers are not recommended**: DNS filtering and browser policies already cover the web, a page usually becomes one full-screen region (see limitations), and constant page events mean a scan every 2 seconds.

### 2. Choose Detection Categories
- **Default**: the 5 *exposed* classes: genitalia (female and male), anus, female breast, buttocks.
- **Stricter**: add the 4 *covered* classes (swimwear, lingerie). Expect more false positives on beach, fitness and fashion content.
- **Personal standards**: add exposed belly, armpits, male chest or feet. They aren't sexual on their own, so expect blocks of ordinary photos (beach, sports). Enabling one is a tightening, so while Visual Blocking is a permanent restriction it can't be turned off again.

### 3. Thresholds
Each threshold is a **confidence threshold**: Déchaîner blocks when a category's score is **above** it.

- **Global threshold** (default 45%): used by every category without its own value.
- **Per-category threshold**: tap the tune icon next to an enabled category to set its own, shown under its name as *Custom threshold*. **Use global** in the same dialog resets it. The model's confidence isn't on the same scale across classes, so a strict value for the explicit classes (e.g. 25–30%) and a looser one for covered classes (e.g. 60%) avoids choosing between missing explicit content and over-blocking.
- **Lower = stricter**: catches more, with more false positives.
- **Higher = looser**: catches less.

**Recovery code:** enabling a category or lowering any threshold is free. Disabling a category, raising a threshold, or resetting a category to a higher global value needs the code, and is refused while Visual Blocking is a permanent restriction.

### 4. Rescan Videos and Floating Players
**Off**, or every **3** (default), **5** or **10** seconds. While a target app shows a video or a floating player, it's scanned again at this interval: one screenshot and a few crops each time, so expect more battery use while such videos play. With **Off**, videos are only checked when something else on screen changes.

Turning it off or making it less frequent needs the recovery code, and is refused while Visual Blocking is a permanent restriction.

---

## Escalation: Temporary App Suspension

Closing an app may not be enough if it gets reopened compulsively. With **suspension** enabled, once an app is blocked a set number of times within a time window (defaults: **5 blocks within 15 minutes**), it is suspended through Device Owner for a set duration (default **30 minutes**) instead of just being closed. Its icon greys out until the timer ends.

---

## Seeing What Triggered a Block

**Show what triggered blocks** (off by default) shows, on the block screen, the category that fired with its score and the threshold it crossed, shown as the category with **Detected** (its score) and **Blocks above** (the threshold) under it. It stays hidden behind a **Tap to show what triggered it** box until you tap it, and **Hide details** hides it again. A score just over its threshold is a sign that category's threshold could go up a little.

With it on, **Block history** (Visual blocking › Block history) lists the last 100 blocks (app, time and the same detail, hidden until **Show details**: blurred on Android 12 and newer, grey bars on Android 11), kept only on the device. No screenshots or screen text are stored, and **Clear** empties it.

**Wrongly blocked:** if a block shouldn't have happened, tap **Wrongly blocked?** on the block screen or on its row in Block history and pick what it was (a clothed person, face or hands; no people, such as objects, food, animals or text; some bare skin, nothing private; swimwear or underwear; a cartoon, anime or game; art, a statue or medical; or something else). Picking an answer is what marks it; **Change** and **Undo** (or **Remove** in Block history) take it back. Wrongly blocked ones are kept until cleared, with no limit, and **Share wrong blocks** attaches only those as a JSON file (`dechainer-feedback-<date>.json`: app, time, category, raw score and threshold, the answer as a fixed code and the model that scored it, plus the app and Android versions), through Android's share sheet to wherever you choose. Marking a block never unblocks or loosens anything.

Turning it on needs the recovery code, since it shows detail you may not want to see in a weak moment, and is refused while Visual Blocking is a permanent restriction. Turning it off is free and clears the history, except the wrongly blocked ones, which stay hidden until it's turned on again. The history is excluded from Android backups.

---

## Diagnosing Detection

For every scan rather than only blocks, **debug builds** log each scan to the system log, so you can watch it live over adb while using a target app:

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
- **Videos with nothing else changing** are only covered by the rescan timer, so with **Off** they're checked only when something else on screen changes. The timer runs only while a video-like region or a floating window is visible; a small video in a view with a generic class name isn't recognised as one. Large still images also keep the timer running, which costs some battery.
- **Another app's window over a target's media** is scanned along with it: what it shows there counts as the target's, so explicit content in a non-target floating player over a target app closes the target app. This errs on the side of blocking; skipping covered media would let any see-through overlay hide it.
- **Overlays that ignore touch** (`FLAG_NOT_TOUCHABLE`) aren't reported to accessibility services at all, so they're never scanned.
- **Other displays** (desktop mode, external screens) aren't scanned; only the main screen is.
- **Secure windows can't be scanned.** Windows marked `FLAG_SECURE` (private/incognito browser tabs, DRM-protected video, some apps) are blank in screenshots, so every score is 0. Disabling incognito through browser policies closes the most common case.
- **Unlabeled custom views** only get the geometric fallback, which can crop the wrong area or miss the image.

For possible improvements under consideration (not yet implemented), see [Review & Known Limitations](Review-and-Known-Limitations#34-visual-blocking-detection-gaps).
