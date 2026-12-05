# Trusted Apps

Some apps, such as banking, payment, authenticator or work apps, refuse to run while **any** third-party accessibility service is enabled. Their anti-fraud checks can't tell a trusted blocker from malware that abuses accessibility services, so they deliberately crash on launch, whatever the service declares: even an empty service that does nothing, or one declaring `isAccessibilityTool`, gets rejected.

**Trusted Apps** lets these apps work without giving up Déchaîner: it pauses the Accessibility Service only while you're using one of them, then brings it back automatically.

Navigate to **Config > Trusted apps** to manage it. Requires Device Owner.

---

## How It Works

```
 Tap the "Trusted apps" icon ──> pick an app
 (shown once the list has an app)
        │
        ▼
 Pause recorded, watcher and deadline alarm started, then the
 Accessibility Service is turned off (legitimate disable path:
 nothing is suspended, installs stay allowed)
        │
        ▼
 The app opens normally ──> notification "Screen monitoring paused"
                            with a countdown and trips left
        │
        ▼
 Protection returns on whichever comes first:
   • away from your trusted apps (another app, including one
     beside it in split screen, another profile OR a locked
     screen) for the return window
   • leaving more times than the trips-per-pause limit allows
   • maximum pause reached
   • "Resume now" tapped in the notification
   • device reboot, or usage access revoked
        │
        ▼
 Cooldown: a new pause can't start until it has passed
```

- **Device Owner restrictions stay on throughout**: private DNS, VPN lock, browser policies, suspended apps and install rules are never paused. Only the screen-content features (word, visual and activity blocking, time limits, color modes) pause.
- **Switching between trusted apps** keeps the pause's start time and trip count, so chaining them can't stretch a pause.
- **Every app on screen counts**: a non-trusted app on screen next to the trusted one, in split screen, a pop-up window or picture-in-picture, counts as being away.
- **Fails closed**: a pause only starts if it can be watched (secure-settings access to toggle the service and usage access to notice you leaving). The watcher and alarm start before the service is turned off. If the watcher can't run, usage access is revoked, or the pause outlives the app process or a reboot, protection resumes. If the service can't be turned back on, its usual penalty applies, as if it had been turned off without the code: controlled apps are suspended, installs are blocked, and you're asked to turn it back on.
- **Only what the pause turned off comes back**: if Advanced blocking was already off when the pause started, resuming leaves it off.

---

## Step-by-Step Configuration

1. Open **Config > Trusted apps**. Opening the screen grants *usage access* through Shizuku, which Déchaîner needs to notice when you leave a trusted app. Pausing is refused without it; if a red card says it's missing, start Shizuku and reopen the screen.
2. Tap **Select apps** and choose the apps that need it. **Adding an app requires the recovery code**, because an app on this list runs without screen-content blocking. Removing an app is free.
3. Adjust the limits if needed (see below).
4. Use the **Trusted apps** icon on your home screen (or app drawer) to open these apps. Its shield icon and name don't identify Déchaîner, so it stays visible while the calendar disguise is on.

> [!IMPORTANT]
> Always open these apps through the **Trusted apps** icon. Opening one from its own icon starts it while the Accessibility Service is still on, and an app that rejects accessibility services will crash.

---

## Limits

| Setting | Choices | Default | What it controls |
|---|---|---|---|
| **Maximum pause** | 5, 10, 15, 20, 30, 45, 60 min | 10 min | The longest a single pause can last, no matter what. |
| **Return window** | None, 30 s, 60 s, 120 s | 30 s | How long you can be away from your trusted apps before protection returns. |
| **Trips away per pause** | 1, 2, 3, 5 | 3 | How many times you can leave your trusted apps during one pause. The next time ends the pause immediately. Greyed out when the return window is *None*. |
| **Cooldown between pauses** | None, 1, 2, 5 min | 2 min | How long after a pause ends before another can start, so pauses can't be chained back to back. |

**Relaxing any of these requires the recovery code** (a longer pause, window or more trips, or a shorter cooldown); tightening is free. There is deliberately no *unlimited* trips option.

### Why the Return Window Exists
Flows in these apps often need a quick trip elsewhere: copying a code from a text message, checking an account number, or locking the phone for a moment. Without a window, protection would return the instant you left, and when you came back the app would detect the service, crash and lose its session.

- **Another app**, an **app in another profile** or a **locked screen** all count as "away" and start the same window. A long lock ends the pause as soon as the screen turns back on.
- Returning to a trusted app within the window keeps the pause going.
- Each time you leave counts as one **trip**; moving between two trusted apps doesn't. The notification shows how many trips are left.
- Screens from system apps you can't open yourself (permission prompts, biometric and credential dialogs, account sign-in, System UI) don't count as leaving. Any app with an icon in the app drawer does, and so does the home screen.
- With **None**, protection returns as soon as you leave.

---

## Making It Permanent

Under **Config > Permanent restrictions**, **Trusted apps list and limits** locks the feature: while it's permanent, adding apps and relaxing any limit are refused **even with the recovery code**, until the 48-hour edit mode completes. Removing apps and tightening limits stay allowed. Set it up once your list and limits are right.

---

## Known Limitations

- **Floating players drawn over other apps** (not picture-in-picture) have no activity, so they're invisible to the usage events the pause relies on, and one can keep playing during a pause.
- **Card payments that open a browser** (3-D Secure pages shown in a browser tab) count as leaving the app. If the payment takes longer than the return window, protection returns and the app may crash on return.
- **During the return window**, the app you switched to also runs without screen-content blocking (Device Owner restrictions still apply). The window, the trip limit and the cooldown bound this to a few short trips per pause; keep them as tight as your use allows.
- Only apps that refuse accessibility services need to be on the list. Most apps run fine alongside Déchaîner; test an app with Advanced blocking on before adding it.
