# StillWaterSync

Shows your Samsung Health water total in **[Still - Minimal Wallpaper for Your Focus](https://steamcommunity.com/sharedfiles/filedetails/?id=3829782620)** by [MrShadow](https://steamcommunity.com/id/gj_emon), over your local Wi-Fi, and can remind you to drink on your PC and phone.

This is an unofficial add-on with two parts: an Android app and a patch for the wallpaper's `pills.js`. The wallpaper itself isn't included.

## How it works

1. You log water in Samsung Health on your phone or watch.
2. The wallpaper asks your phone for an update every 30 seconds.
3. The app reads Samsung Health and replies with today's total, your water goal and the time of your last drink.

Water data only goes from phone to wallpaper, so Samsung Health is always the source of truth. The wallpaper sends the phone its reminder settings and snoozes.

## Features

**On the wallpaper**

- Today's total against your Samsung Health goal, or the wallpaper's goal if you haven't set one.
- The time of the last sync, or why a sync failed, in your 12-hour or 24-hour format.
- An **Update** button that syncs right away. Log water in Samsung Health; the add and undo buttons are removed.
- The bottom pills and music card sit just above the taskbar.

**In the app**

- Today's total and target.
- Phone reminders with a **Snooze 15 min** button.
- A notification when the wallpaper is updated on Steam.
- A new 6-digit code whenever you want one: tap the arrow, then **Regenerate**.
- Debug information and test notifications: tap the logo 5 times.

## Requirements

- Wallpaper Engine with Still subscribed on Steam Workshop
- Windows PowerShell 5.1 or later (included with Windows)
- A phone running Android 10 or later with Samsung Health
- Phone and PC on the same Wi-Fi network

## Setup

### 1. Phone

1. Download `StillWaterSync.apk` from the [latest release](https://github.com/giwpan1/StillWaterSync/releases/latest), then install and open it.
2. Allow notifications (Android 13 and later).
3. Turn on Samsung Health's Developer Mode:
   1. In Samsung Health, open **Settings > About Samsung Health**.
   2. Tap the version line 10 times or more.
   3. Open **Developer mode (Samsung Health Data SDK)** and turn on **Developer Mode for Data Read**.
4. Tap **Allow reading water** and approve both water and water goal.
5. Tap **Allow unrestricted battery use**, if shown.
6. Tap the **Code** and **Phone Address** to reveal them.

The app runs in the background and starts again after a reboot.

### 2. Wallpaper

1. Download `setup.ps1` from the same release.
2. In PowerShell, run this and enter the address and code:

   ```
   powershell -ExecutionPolicy Bypass -File "$HOME\Downloads\setup.ps1"
   ```

3. In Wallpaper Engine, select the copy of Still under your own projects.

The script copies Still to `myprojects` and patches the copy's `pills.js`. Running it again replaces any edits you made to that file. It only works with the exact version of `pills.js` it was made for, and changes nothing otherwise.

A new code or a new phone address means running it again.

## Reminders

Choose a mode in the app:

| Mode | Wallpaper | Phone |
| --- | --- | --- |
| On both devices | Reminds | Reminds |
| On, phone only when the PC is inactive | Reminds | Reminds after 5 minutes without hearing from the wallpaper |
| Off on both | Off | Off |

The phone follows the wallpaper's interval, active hours, goal and snooze, so the wallpaper has to connect once first. The wallpaper pauses its own reminders if the phone hasn't answered for 75 seconds.

## Playback buttons (optional)

Still's previous, play/pause and next buttons need a small helper on your PC, and the Steam Workshop no longer ships script files. `helper/still-media.ps1` is an unofficial replacement, not the wallpaper author's script.

Download it, then run:

```
powershell -ExecutionPolicy Bypass -File "$HOME\Downloads\still-media.ps1" -Install
```

It starts at every sign-in and listens only on your own PC. Run the same line with `-Uninstall` to remove it. Antivirus software may flag a hidden script that starts at sign-in.

## Wallpaper updates

The app checks Still's Workshop page when you open it, and at most every 6 hours while syncing. When there's a new version, run `setup.ps1` again, then tap **I've updated it**. If the script refuses the new version, the patch needs updating first.

## Adjusting the position

The defaults assume a 1080p screen with a 48px taskbar. To change them, edit these lines in the patched `pills.js`:

```js
const TASKBAR = 48; // your Windows taskbar's height
const GAP = 6;      // space to leave above it
```

## Troubleshooting

| Wallpaper says | What to do |
| --- | --- |
| Wrong code | Run `setup.ps1` again with the code shown in the app. |
| Phone timed out, or Can't reach phone | Check that both are on the same Wi-Fi, the address is still right and battery use is unrestricted. Reserving the phone's address in your router stops it from changing. |
| Health unreadable | Check Developer Mode and the app's Samsung Health permission. |

## Battery

The app keeps the phone awake for up to 35 seconds after each request from the wallpaper. While the wallpaper runs, the phone therefore stays awake and uses more battery.

## Security

Traffic is plain HTTP, so use this only on a network you trust. Don't share your patched `pills.js`: it contains your code and the original wallpaper's code. See [SECURITY.md](SECURITY.md).

## Build from source

1. Download the [Samsung Health Data SDK](https://developer.samsung.com/health/data), create an `app/libs` folder and put the `.aar` file in it.
2. Open the repo folder in Android Studio and let it sync.
3. Choose **Build > Build APK(s)**.

The SDK isn't included here, because it's Samsung's.

## Credits and licensing

- StillWaterSync is [MIT licensed](LICENSE).
- [Still](https://steamcommunity.com/sharedfiles/filedetails/?id=3829782620) and its original `pills.js` belong to [MrShadow](https://steamcommunity.com/id/gj_emon) and are not covered by this project's license.
- The Inter font is under the [SIL Open Font License](licenses/Inter-OFL.txt).
