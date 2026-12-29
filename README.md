# StillWaterSync

Read-only Samsung Health water sync to **Still - Minimal Wallpaper for Your Focus** (Wallpaper Engine, Workshop ID `3829782620`) over local Wi-Fi, with a glass UI and Steam Workshop update alerts.

---

## How It Works

1. You log water in **Samsung Health** on your phone or watch.
2. The wallpaper's `pills.js` polls your phone over LAN every **30 seconds** (`http://<PHONE>:8787/sync?token=<CODE>`).
3. **StillWaterSync** reads today's total from Samsung Health only when requested and holds the CPU awake for **5 seconds** per request so the phone can return to sleep between polls.
4. If the wallpaper does not receive a valid reply within **75 seconds**, it displays `—` and `"Phone not connected."` instead of stale data, and pauses water reminders until the link is back.

Because sync is strictly one-way from Samsung Health to the wallpaper, Samsung Health is always the single source of truth. The wallpaper's `+ cup` and `Undo` buttons are removed in the synced version of `pills.js`.

---

## Features

- **No screen takeovers:** Reads water directly via the Samsung Health Data SDK—no Accessibility Service, no tap replay, no app launching.
- **Battery-friendly polling:** Zero Samsung Health reads when your PC is off, asleep, away from Wi-Fi, or when Wallpaper Engine pauses the wallpaper. Uses a short 5-second partial wake lock per request.
- **Glass UI & One-Tap Copy:** Translucent cards over an animated aurora backdrop with Inter typography. Tap your phone IP, pairing code, or the copy button to grab both `pills.js` lines at once.
- **Steam Workshop Update Alerts:** Periodically checks Workshop item `3829782620` (every 6 hours in the background, plus on app resume) and notifies you when the wallpaper updates on Steam so you can re-apply your `pills.js` edit.
- **Basic LAN Protection:** Requests require a randomly generated 6-digit pairing code (`100000`–`999999`), with a simple rate limit after 10 failed attempts per minute.

---

## Setup & Installation

### 1. Android App (`StillWaterSync`)

1. Install `StillWaterSync.apk` and open it.
2. Grant **notification permission** (Android 13+).
3. Enable **Samsung Health Developer Mode (Data Read)** in Samsung Health settings.
4. Tap **Allow reading water** and approve read access.
5. Make sure your phone is connected to the same Wi-Fi network as your PC, then tap **Copy both lines for pills.js**.

*(The app starts a lightweight foreground service and restarts automatically on boot.)*

### 2. Wallpaper Engine (`pills.js`)

1. Back up the original `pills.js` inside Steam Workshop wallpaper `3829782620` (**Workshop updates can overwrite local edits**).
2. Apply your one-way sync patch/snippet to `pills.js` (or update your local copy).
3. Replace the `PHONE` and `CODE` constants with the lines copied from **StillWaterSync**:
   ```js
   const PHONE = '192.168.x.x';
   const CODE = '123456';
   ```
4. Reload the wallpaper in Wallpaper Engine.

---

## Battery & Idle Behavior

- While active, polls run every **30 seconds** (120 reads/hour) with a **5-second** wake hold per request.
- **Idle test:** Unplug your phone, leave the screen off for 15 minutes, then log a glass on your watch (or wake the phone, log it, and lock it again). It should appear on the wallpaper within a minute.
- If you frequently see `—` after long idle periods, set **StillWaterSync**'s battery usage to **Unrestricted** in Android settings.

---

## Known Notes & Limitations

- **Local network only:** Traffic is plain HTTP over your LAN. Use only on a trusted home network.
- **Wallpaper updates:** When Steam updates **Still - Minimal Wallpaper for Your Focus**, you will receive a notification in the app. Update the wallpaper, re-apply your `pills.js` edit, and tap **I've updated it**.
- **Single source of truth:** Resetting water from Wallpaper Engine settings will be overwritten on the next sync from Samsung Health.

---

## Project Structure

- `gr.still.water` (`Sync`, `Boot`, `Workshop`, `Aurora`, `Main`) — Android companion app
- `assets/inter.ttf` — Inter font asset
- `res/drawable/drop` & `res/mipmap/icon` — App and notification droplet icons
- `pills.js` patch/instructions — Integration hook for *Still - Minimal Wallpaper for Your Focus*

---

## Credits & Licensing

- **StillWaterSync** (Android companion app): Licensed under **GPLv3 / AGPLv3 / MIT** *(choose your preferred license file in the repository root)*.
- **Still - Minimal Wallpaper for Your Focus**: Created by its original author on the [Steam Workshop](https://steamcommunity.com/sharedfiles/filedetails/?id=3829782620). The original `pills.js` belongs to its creator and is **not** relicensed under this project's license.
- **Samsung Health Data SDK**: Proprietary SDK subject to Samsung's terms and conditions.
- **Inter Font**: Distributed under the SIL Open Font License (OFL).
