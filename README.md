# ChargeProbe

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

## Observations so far

Both readings are the same phone and the same Samsung 25 W charger (EP-TA800),
taken over `adb`:

| When | One UI says | `online` | `charge_type` | `charger_type` | `hv_charger` | battery | battery-side |
|---|---|---|---|---|---|---|---|
| 20 Nov, fast charging **off** in settings | "Lädt" | **19** | 1 | 0 → 1 | false → true | 48 % | 2.6 W |
| 21 Nov, fast charging **on** | "Superschnelles Ladegerät angeschlossen" | **38** | 1 | 3 | true | 46 % | **12.3 W** |

So `online = 38` travels with One UI's own "super fast" label, which on an S23
means a PD **PPS** contract driving the direct-charging path, and `19` is what
the same charger falls back to when super-fast charging is refused. That is one
anchor per state, not a proof: `charger_type` moved too (0/1 vs 3), and neither
value has been seen against a PD-only or a plain 5 V charger yet. Those two
samples are what the calibration mode is for.

Note the 12.3 W: that is power into the battery at 46 %, not what the brick
delivers. A 25 W PPS charger at this state of charge and 39 °C is expected to
look like this.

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

## Build

```bash
JAVA_HOME=~/tools/jdk17 ANDROID_HOME=~/tools/android-sdk ./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

No dependencies beyond the Android framework — no Compose, no AndroidX.
