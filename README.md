# StillWaterSync

Shows your Samsung Health water total in **[Still - Minimal Wallpaper for Your Focus](https://steamcommunity.com/sharedfiles/filedetails/?id=3829782620)** by [MrShadow](https://steamcommunity.com/id/gj_emon), over your local Wi-Fi.
This is an unofficial add-on with two parts: an Android app that reads your water total, and a patch for the wallpaper's `pills.js`. The wallpaper itself isn't included.

## How it works

1. You log water in Samsung Health on your phone or watch.
2. The wallpaper asks your phone for today's total every 30 seconds (`http://<PHONE>:8787/sync?token=<CODE>`).
3. The app reads Samsung Health and replies.

Sync is one way, from phone to wallpaper, so Samsung Health is always the source of truth.

## What the patch changes

- Removes the add-water and undo buttons. Log water in Samsung Health.
- Uses Samsung Health's water goal (the wallpaper's goal is the fallback) and the real time of your last drink.
- Shows when the phone last answered, why a sync failed, and keeps today’s last total on the pill.
- Adds an **Update** button that syncs right away. "Updating…" shows only if it takes more than 3 seconds.
- Pauses wallpaper reminders after 75 seconds without a reply.
- Moves the bottom pills and music card to just above the taskbar.

## Requirements

- Wallpaper Engine with "Still - Minimal Wallpaper for Your Focus" subscribed on Steam Workshop
- Windows PowerShell 5.1 or later (included with Windows)
- A phone running Android 10+ with Samsung Health
- Phone and PC on the same Wi-Fi network

## Setup

### 1. Phone

1. Download `StillWaterSync.apk` from the [latest release](https://github.com/giwpan1/StillWaterSync/releases/latest), then install and open it.
2. Allow notifications (Android 13+).
3. Turn on Samsung Health's Developer Mode:
   1. In Samsung Health, open **Settings > About Samsung Health**.
   2. Tap the version line 10 times or more.
   3. Open **Developer mode (Samsung Health Data SDK)** and turn on **Developer Mode for Data Read**.
4. Tap **Allow reading water** and approve both water and water goal.
5. Tap **Allow unrestricted battery use**, if shown.
6. Note the **Code** and **Phone Address** (tap to reveal).

The app runs as a foreground service and starts again after a reboot.

### 2. Wallpaper

1. Download `setup.ps1`.
2. Run `powershell -ExecutionPolicy Bypass -File setup.ps1` and enter the address and code.
3. Select the copy in Wallpaper Engine.

The script only patches the exact version of `pills.js` it was made for.

## Phone reminders

Choose a mode in the app: on both devices, phone only when the PC is inactive (no request for 5 minutes), or off on both. The phone uses the wallpaper's interval, active hours, goal and snooze, so the wallpaper has to connect once first. A change made on the phone reaches the wallpaper on its next sync.

## Wallpaper updates

The app checks Still's Workshop page every 6 hours at most while syncing, and when you open the app. It notifies you of a new version. Run `setup.ps1` again, then tap **I've updated it**. If the script refuses the new version, it needs updating first.

## Adjusting the position

The defaults assume a 1080p screen with a 48px taskbar. Change these in the patched `pills.js`:

```js
const TASKBAR = 48; // your Windows taskbar's height
const GAP = 6;      // space to leave above it
```

## Battery

The app reads Samsung Health only when the wallpaper asks, and keeps the phone awake for up to 35 seconds after each request. While the wallpaper runs, that means it stays awake and uses more battery than before. If you often see `—` after long idle periods, set the app's battery usage to **Unrestricted**.

## Security

Traffic is plain HTTP, so use this only on a network you trust. Don't share your patched `pills.js`: it contains your code and the original wallpaper's code. See [SECURITY.md](SECURITY.md).

## Build from source

1. Download the [Samsung Health Data SDK](https://developer.samsung.com/health/data), create an `app/libs` folder and put the `.aar` file in it.
2. Open the repo folder in Android Studio and let it sync.
3. Choose **Build > Build APK(s)**.

The SDK isn't included here, because it's Samsung's.

## Credits and licensing

- StillWaterSync is [MIT licensed](LICENSE).
- [Still - Minimal Wallpaper for Your Focus](https://steamcommunity.com/sharedfiles/filedetails/?id=3829782620) and its original `pills.js` belong to [MrShadow](https://steamcommunity.com/id/gj_emon) and are not covered by this project's license.
- The Inter font is under the [SIL Open Font License](licenses/Inter-OFL.txt).
