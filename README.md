# StickShift

Swap the D-pad and left analog stick on the Retroid Pocket Duo through software, so the D-pad becomes the left analog stick, and the left-analog stick becomes the D-pad (functionally).

![StickShift main screen](docs/screenshots/main.png)

## Features

- The D-pad drives the left stick, and the left stick works as the D-pad.
- Choose a button to act as L3 while swapped (L1, L2, R1, R2, R3, Start, A, B, X or Y).
- Adjustable stick strength (20 to 100%), applied instantly.
- Shortcut keys (hard coded) to toggle the swapping on/off and also turning on/off the entire StickShift service (requires you to press and hold, then release)
- On-screen messages when you turn things on or off.
- Copy diagnostics to the clipboard for bug reports.
- Swap notification: tells whether the swap is on, and turns it on or off from the notification shade.
- Quick Settings tile: a **D-pad swap** tile that shows the current state and toggles the swap. It can also turn StickShift on, or opens the app if it isn't running.
- Notification switch: show or hide the swap notification from the Shortcuts panel in the app.

## Shortcuts

| Hold | Action |
|---|---|
| Select + L3 for 1 s, then release | Turn StickShift on or off |
| Select + R3 for 1 s | Turn the swap on or off |

## Notification and Quick Settings

![StickShift notification shade](docs/screenshots/notification-shade.png)

*StickShift Notification Shade*

![StickShift Quick Settings tile](docs/screenshots/quick-settings-tile.png)

*StickShift Quick Settings Tile*

To add the tile, open Quick Settings, tap **Edit** and drag **D-pad swap** into your tiles.

## Games Tested

- Mech Arena (Native Android)
- Unofficial port of Into The Dead 2 using [nx2android](https://github.com/shirai91/nx2android)

## Install

1. Download the APK from [Releases](../../releases) and install it.
2. Close any other remapper.
3. Open StickShift and tap **Start**. Do this again after each reboot.

Note: If the shortcuts of SELECT+R3/L3 do not work, do try to reboot your handheld and try again. 

When updating, it is recommended to restart the device so the old background process is replaced.

## Before you install

- StickShift uses Retroid's built-in root service (`PServerBinder`) to remap the controller. No separate rooting is needed. It's provided as is, without warranty.
- Made for the Retroid Pocket Duo. Other devices are untested.
- Games won't vibrate while StickShift is on.
- If an emulator stops responding after turning StickShift on or off, select the controller again in its settings.

## Build

Run `./build.sh`. The required tools and settings are listed at the top of the script.

## Credits to

- [Retroid Control Swap](https://github.com/roblome/Retroid-Control-Swap) by roblome, the starting point for this app.
- [ClusterTune](https://github.com/AurelioB/ClusterTune) and [better-dual-screen-assistant](https://github.com/stormpanda/better-dual-screen-assistant), for showing how to reach Retroid's root service.

StickShift is not affiliated with Retroid.

## License

[MIT](LICENSE)
