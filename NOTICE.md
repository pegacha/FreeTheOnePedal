# Credits and licences

FreeTheOnePedal stands on other people's work. Nearly everything it knows about the pedal was worked out,
written down and shared by someone else first.

It is an independent project, not affiliated with or endorsed by IK Multimedia or TONE3000. TONEX is a
trademark of IK Multimedia Production Srl.

## The NAM firmware

- **[johnborillo/tonex-one-cfw](https://github.com/johnborillo/tonex-one-cfw)**, MIT, Copyright 2026 johnborillo
  and the tonex-one-cfw contributors. The whole NAM firmware: finding out how the hardware works, running NAM on
  it, the gate, compressor, EQ, cabinets and reverb, the boot selector and the install tools. Ours is that
  firmware at commit c45df86 plus `firmware/patches/tonex-one-cfw.patch`. The app starts it the way its tools do.
- **[sdatkinson/NeuralAmpModelerCore](https://github.com/sdatkinson/NeuralAmpModelerCore)**, MIT, Copyright 2023
  Steven Atkinson. NAM itself. The firmware's amp model follows it, and the sample capture in the tests is from it.
- **[hathach/tinyusb](https://github.com/hathach/tinyusb)**, MIT, Copyright 2012-2026 Ha Thach. The firmware's USB.
- **[NXP MCUXpresso SDK](https://github.com/nxp-mcuxpresso)**, BSD 3-Clause, Copyright 2015-2016 Freescale
  Semiconductor and 2018-2025 NXP. The firmware's chip drivers and start-up code.
- **[ARM CMSIS](https://github.com/ARM-software/CMSIS_6)**, Apache 2.0. The firmware's processor headers.
- The C library is newlib-nano, from Arm's GNU toolchain
  ([its licences](https://sourceware.org/newlib/COPYING.NEWLIB)).
- The tuner finds the pitch with the method of Philip McLeod and Geoff Wyvill, *A Smarter Way to Find Pitch* (2005).

`app/src/main/assets/nam.elf` is that firmware, built by `firmware/build.sh`.

## IK's firmware and presets

IK Multimedia doesn't publish the pedal's protocol. These projects worked it out:

- **[Builty/TonexOneController](https://github.com/Builty/TonexOneController)**, Apache 2.0, Copyright 2024-2026
  Greg Smith: messages, the parameter table and its ranges, LED colours.
- **[vit3k/tonex_controller](https://github.com/vit3k/tonex_controller)**, MIT, Copyright 2024 vit3k: framing and state.
- **[acf1210/TUSB](https://github.com/acf1210/TUSB)**, MIT, Copyright 2026 acf1210: reading and writing whole
  presets, and the master volume.
- **[zeroSal/tonex-tweaker](https://github.com/zeroSal/tonex-tweaker)**, MIT, Copyright 2026 Luca Saladino: how the
  parameters are grouped, and the captured messages in the tests.
- **[vurguuz/bcho-tonex-loader](https://github.com/vurguuz/bcho-tonex-loader)**, MIT, Copyright 2026 BCho: the
  `.txp` file format.
- **[yvr-vibe/txone-studio](https://github.com/yvr-vibe/txone-studio)**, MIT, Copyright 2026 Sonny Min: the firmware
  version, and bypass needing Stomp mode.
- **[wiz0floyd/Tonex-OTG](https://github.com/wiz0floyd/Tonex-OTG)**, Apache 2.0: logs of a real pedal's timing and
  messages.

## The app

- **[TONE3000](https://www.tone3000.com)**: captures and cabinets, through its public API. Each belongs to whoever
  made it, under the licence they chose.
- AndroidX, Jetpack Compose, Kotlin and its coroutines and serialization libraries, all Apache 2.0.
- For the tests: Robolectric (MIT) and JUnit 4 (EPL 1.0).

The licences' texts are in [LICENSES](LICENSES). FreeTheOnePedal's own is [MIT](LICENSE).

If your work is here and you'd like it credited differently, please open an issue.
