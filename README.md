<p align="center">
  <img src="docs/icon.svg" width="112" alt="Wattline icon: a teal charging curve with an amber bolt">
</p>

<h1 align="center">Wattline</h1>

<p align="center">
  <b>Watch your phone charge: live watts, the charger's contract, and a charging curve.</b><br>
  An Android app, built on a Galaxy S23, about what charging data an ordinary app can and cannot read.
</p>

<p align="center">
  <a href="https://github.com/RafRaf11/wattline/actions/workflows/ci.yml"><img src="https://github.com/RafRaf11/wattline/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue" alt="License: GPL-3.0"></a>
  <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin and Jetpack Compose">
</p>

<p align="center">
  <img src="docs/screenshots/charging.png" width="260" alt="Charging over USB-PD PPS on a phone: watts into the battery, the charger contract, current, voltage and temperature">
  <img src="docs/screenshots/history.png" width="260" alt="Past charges, each with its charger type and a power-over-charge curve">
  <img src="docs/screenshots/light.png" width="260" alt="The same charging screen in the light colours">
</p>

<p align="center">
  <img src="docs/screenshots/tablet-history.png" width="540" alt="Past charges on a tablet held sideways, two in a row">
  <img src="docs/screenshots/tall-charging.png" width="250" alt="Charging on a tablet held upright, with the curve and recent charges">
</p>

<p align="center"><sub>Phone and tablet, with made-up charges.</sub></p>

## What it shows

- **Watts into the battery**, live, smoothed so radio bursts don't read as discharging.
- **The charging mode**: USB-PD PPS, plain PD, Samsung AFC, 5 V or wireless, read from Samsung's
  own fields in the battery broadcast. No root, no special permissions.
- **A charging curve** of power against state of charge, the way EV curves are drawn, with past
  charges kept for comparison.
- **Screen-off measuring** through a foreground service, with the live figure as a status bar chip
  on Android 16.
- **English and German, light and dark**: like the phone, or chosen in the settings.
- **Compact** text and spacing, the same as the other apps (`Compact.kt`).

The rest of this page is the research behind it: what the phone exposes, and what it hides.

---

What a Samsung Galaxy S23 (SM-S911B, One UI) will tell an ordinary app about
charging — and what it will not.

## Why

The obvious question, "how many watts is my phone pulling and is it on PD or
PPS?", has an unobvious answer on Android: the public API gives you only the
**battery side**, and the charger side is behind SELinux.

## What was measured

Over `adb` on the device itself, 20 Nov 2026:

| Signal | Normal app | Shell (adb / Shizuku) | Root |
|---|---|---|---|
| Battery V, I, temperature, level | yes | yes | yes |
| `/sys/class/power_supply/*` | no | **no** — SELinux denies shell | yes |
| `dumpsys battery` | no (needs DUMP) | yes | yes |
| Samsung fields in the battery broadcast | **yes** | yes | yes |
| VBUS volts/amps (`max_charging_*`) | always 0 on this device | always 0 | sysfs only |

The surprise is the last-but-one row. Samsung puts its internal charging
state into the extras of the sticky `ACTION_BATTERY_CHANGED` broadcast, which
needs no permission at all:

```
online         38      sec_battery cable type
charge_type    1
charger_type   3
hv_charger     true    high-voltage charging active
misc_event     196608
current_event  1073741824
```

These are not in the public SDK, so they are read by key rather than by
constant — see `MainActivity.kt`.

Equally important, `max_charging_current` and `max_charging_voltage` are `0`
in every state observed so far. There is no route to real VBUS volts or amps
from an app on this phone, so **charger-side wattage cannot be computed** —
only battery-side power (V_batt x I_batt) plus the mode flags above.

## Power supplies present on the S23

```
ac  battery  max77705-charger  max77705-fuelgauge  max77705-otg
mfc-charger  otg  pca9481-charger  pogo  sec-direct-charger  usb  wireless
```

`pca9481-charger` is a 2:1 charge pump and `sec-direct-charger` is Samsung's
direct-charging path. Direct charging implies a PD **PPS** contract, so those
two nodes are the ground truth — and they are exactly the ones SELinux will
not let a shell read.

## The mapping, measured

Five states on one phone (SM-S911B, One UI), screen off, battery 46-59 %,
read over `adb`. The label is what One UI itself showed at the time.

| Charger | `online` | `charge_type` | `charger_type` | `hv_charger` | battery-side |
|---|---|---|---|---|---|
| Samsung 25 W EP-TA800, PPS — "Superschnelles Laden" | **38** | 1 | 3 | true | 13.8 W |
| Anker 65 W GaN, PPS | **38** | 1 | 3 | true | 14.4 W |
| 9 V high-voltage brick (AFC) | **6** | 1 | 1 | true | 11.6 W |
| MacBook Air M2 USB-C port, PD without PPS | **19** | 1 | 1 | true | 5.0 W |
| Apple 5 V 1 A charger (iPhone 5 era) | **3** | 1 | 0 | false | ~0 - 2.8 W |
| Samsung 25 W with fast charging switched off | **19** | 1 | 0 → 1 | false → true | 2.6 W |
| Wireless (Qi) pad, measured 23 Nov 2026 | **100** | 1 | 0 | false | ~8 W, peak 10.8 W |
| nothing plugged in | **1** | 0 | 0 | false | -4.3 W |

What each field is actually worth:

- **`online` is the one to read.** It separates all five states, including the
  two that matter here: 38 = PPS contract driving the direct-charging path,
  19 = plain PD. It is the `sec_battery` cable-type enum.
- **`hv_charger`** separates "negotiated something above 5 V" (6, 19, 38) from
  a dumb 5 V supply (3). It does **not** distinguish PPS from PD — it is true
  on the MacBook port as well.
- **`charger_type`** tracks `online` loosely (3 for PPS, 1 for PD and AFC,
  0 for 5 V) and is worth reading only as a cross-check.
- **`max_charging_current` / `max_charging_voltage`** are `0` in every single
  state. VBUS volts and amps are unavailable at any privilege short of root,
  so charger-side wattage cannot be computed on this phone.

Switching fast charging off in One UI makes a 25 W PPS charger present as
`online:19` — i.e. the same value as a charger that has no APDO at all. The
field describes the contract in force, not what the charger is capable of.

### A transient at plug-in

For roughly a second after the cable goes in, the phone reports an
intermediate state (`online:3`, then settling to its final value). Debounce
the first second or two rather than reporting the first sample seen.

### Reading the current without lying to the user

While the MacBook was supplying only ~5 W, individual `current_now` samples
swung to **-2356 mA**: the fuel gauge reports net current, so a radio burst
that exceeds the input briefly turns "charging" into a negative number. Smooth
the samples, or prefer `BATTERY_PROPERTY_CURRENT_AVERAGE`, before showing a
figure to anyone.

Sampling rates differ, too: `BATTERY_PROPERTY_CURRENT_NOW` reads the gauge live,
while the broadcast extras refresh roughly every 10 seconds. Poll the property
for the headline number and treat the extras as state.

## Calibration, not guesswork

`online` has been seen as **19** and as **38** on this phone in different
states. The `sec_battery` cable-type enum is undocumented and shifts between
kernel versions, so this project does not hardcode a meaning for it. The app
has a *Record sample* button: it stores every field together with the label
One UI itself shows ("Superschnelles Laden", "Schnelles Laden", "Lädt"), to
`samples.jsonl` in app storage. Collect those across chargers, starting below
50% battery, and the mapping falls out of the data.

Note that readings taken above ~90% battery are useless: the charger is in
constant-voltage taper and everything looks slow.

## The charging curve

The app draws power against **state of charge**, the way an EV charging curve
is drawn, with a toggle back to time.

Time is the wrong axis for comparing chargers: a slower one just draws a longer
picture of the same shape. Against state of charge the taper steps line up, the
point where the phone backs off is read straight off the x axis, and two
chargers can be laid over each other honestly.

Several readings land on each percent, so each percent is reduced to its
median - that drops the dip caused by the screen waking without flattening a
real step. The y axis starts at zero and rounds up to a 5 W ceiling rather than
auto-scaling to the data, because auto-scaling makes a gentle taper look like a
cliff.

Each stored charge keeps its own curve, so past charges can be compared in the
history list.

## Measuring with the screen off

Without a foreground service the app is a cached process, and Android's freezer
stops it within seconds of the home screen appearing - measured on this phone:
CPU time stuck at exactly the same jiffy count for 75 seconds at `oom_score_adj
910`. Setting the app to "unrestricted" in One UI's battery settings keeps it
running for a while longer, but a cached process is still killable at any time
and nothing restarts it, so an overnight curve cannot be trusted to it.

The switch on the main screen starts `ChargeService`, which holds the process at
`oom_score_adj 200` with an ongoing notification showing the live figure
(`+14.4 W - USB-PD PPS`, `62 % - 4.17 V - 37.7 C`). The service owns the clock
while it runs, so the screen does not sample in parallel and record the same
charge twice, and it is `START_STICKY`, so a kill for memory is followed by a
restart rather than silence.

Its type is `specialUse`: measuring the battery is none of the defined
foreground-service types, and the manifest says so in the subtype property.
`POST_NOTIFICATIONS` is requested when the switch is first turned on, because
without a notification the service cannot stay up.

## The status bar

On Android 16 and later the notification is a **promoted ongoing** one, which
the system renders as a status bar chip: a bolt and the live figure, `-1.3 W`,
drawn at the bar's own text size next to the clock.

Below that, the fallback draws the number into the small icon itself. It is
legible but half the height, because the system scales every status bar icon
into a fixed box: a square canvas has to shrink "-1.6" to fit its width, so the
bitmap is made only as wide as the text and exactly as tall as the glyphs. Even
then it cannot match the clock - which is what the chip is for.

Voltage, current, level and temperature go in the notification text, which has
room for all four.

Counting the other apps' notifications to decide how much to show would need a
`NotificationListenerService` - an invasive permission for a cosmetic gain, and
unnecessary, since Android already drops overflow icons when the bar fills up.

## Build

```bash
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Needs JDK 17+ and an Android SDK with platform 37 (set `ANDROID_HOME` or `sdk.dir` in
`local.properties`). The only libraries are Jetpack Compose and `activity-compose`.

The charging-mode mapping was measured on one Galaxy S23 (SM-S911B). Other Samsung models
probably use the same `sec_battery` values, other brands will not have these fields at all.

## License

[GPL-3.0](LICENSE). You may use, change and share the code; versions you distribute must be
GPL-3.0 as well.
