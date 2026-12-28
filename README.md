# LED Control (standalone Android app)

Native Kotlin + Jetpack Compose replacement for the WeChat mini program
"炫彩灯光控制" (appid `wxcf07c156f6a680df`). No WeChat needed.

APK: `app/build/outputs/apk/debug/app-debug.apk` (installable debug build, min Android 8.0 / API 26).

## What it does

- **Devices**: BLE scan (all nearby devices, sorted by signal), connect / disconnect,
  auto-reconnect (3 tries), up to several connected lights at once. Permissions are requested
  on first use (`BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT` on Android 12+, location below that).
- **Control** (works on every connected light that has the Power switch on):
  - Power on/off (`55AA0601 01|00 00`)
  - **Single**: color wheel + 11 presets, 15 modes, brightness, speed, direction
  - **Two color**: Color 1 / Color 2 pickers + wheel + presets, 7 modes, brightness, speed, direction
  - **Colorful**: 14 modes, brightness, speed, direction
  - **Custom**: list of saved per-LED patterns (play / edit / delete) and "+ New custom pattern"
- **Custom LED editor**: 17 LEDs laid out like the mini program, per-LED color (wheel or palette,
  black = off, sent immediately as `55AA0705 <id> <on> <GRB> 0000`), 9 animation modes
  (`55AA0A01 <mode> 0000`), brightness/speed/direction, save pattern locally.
- Reads the device state frame (`55FF ...`, 18 bytes) after connecting to sync battery, mode,
  colors, brightness, speed and direction.

## BLE protocol (recovered from the mini program bundle)

Service `0000a950-0000-1000-8000-00805f9b34fb`, write `...a951`, notify `...a953`
(falls back to `FFE0/FFE1` UART or Nordic UART `6E400001/2/3` if present). MTU requested 185,
notifications enabled on CCCD `2902`. Frames longer than 100 bytes are split.

| Action | Frame |
|---|---|
| Main control | `55AA020B` + class(01 single, 02 two, 03 colorful) + model + GRB1 + GRB2 + brightness + speed + direction + `0000` (single uses `000000` for GRB2) |
| Brightness / Speed | `55AA0301 <hex 01-64> 0000` / `55AA0401 <hex 01-64> 0000` |
| Direction | `55AA0501 00|01 0000` (00 forward, 01 reverse) |
| Power | `55AA0601 01|00 00` |
| Get state | `55AA0101000000` |
| Per-LED color | `55AA0705 <id 01-11> <01|00> <GRB> 0000` |
| Custom animation | `55AA0A01 <model> 0000` |
| Custom clear | `55AA0901000000` |
| Custom pattern | `55AA0837` + 17×GRB (LED id 01..11) + model + brightness + speed + direction + `0000` (direction here: 01 forward, 00 reverse) |

Colors are sent as **GRB** (RGB hex `#RRGGBB` → `GGRRBB`). Brightness/speed hex = `ceil(v*100)` in hex.

## Build

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17 and the Android SDK (`local.properties` points to `/home/home/Android/Sdk`).

## Notes / not included

- BLE cannot be tested on the Android emulator; test on a real phone with the lamp powered on.
- Not ported: the mini program's "save current single/two/colorful preset to list" dialog,
  the info/about/settings pages, and cloud-bound device list. All lighting control and custom
  per-LED patterns are there.
