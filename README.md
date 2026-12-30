# FreeTheOnePedal

An Android app and firmware for the **IK Multimedia TONEX ONE** guitar pedal. Plug the pedal into your phone and control it,
manage its presets, or turn it into a [Neural Amp Modeler](https://www.neuralampmodeler.com) (NAM) pedal.

The pedal depends on IK's desktop software. If that ever goes away, the pedal shouldn't become e-waste.

## Motivation
1. The Tonex One pedal is a fine piece of hardware but everything about it is locked down to the point that if you ever try to sell it to someone else you have to email the manufacturer to ask for a license transfer. That is not ok at all, music gear is not supposed to be treated in such a disposable manner, digital gear you buy today should be as usable in 40 years as it is today. If IK Multimedia ever goes tits up every single thing that relies on their auth service goes along with it and mostly becomes a paper weight. Unacceptable.

2. IK Multimedia never released a mobile app that allows connectivity with their Tonex One pedal, any quick edit you might need to make requires an entire computer, and not just any computer, a computer linked to your account. Unacceptable, really, we've all been carrying computers in our pockets for over a decade at this point. 

3. NAM is clearly becoming the default for tone captures and is completely open. A Tonex capture is only compatible with Tonex material and Tonex products don't support the wealth of models built using NAM. This kind of lock down is not only limiting but extremely silly, a good or unique capture of hardware you may not even have access to anymore should be able to work with your material long after the original hardware is gone.


| Play | Presets | NAM amp and effects | TONE3000 | Tuner |
|:-:|:-:|:-:|:-:|:-:|
| ![Playing a TONEX preset](docs/screenshots/play.png) | ![The pedal's 20 presets](docs/screenshots/presets.png) | ![The NAM firmware's amp and effects](docs/screenshots/effects.png) | ![Browsing captures on TONE3000](docs/screenshots/tone3000.png) | ![The strobe tuner](docs/screenshots/tuner.png) |

## What it does

**With IK's own firmware**
- Switch and edit presets: amp, EQ, gate, compressor, modulation, delay, reverb.
- Import `.txp` presets, rename and copy them, keep a library on the phone.
- Back up and restore all 20 presets and the settings.
- Turn the cabinets off, for the effects loop of an amp.

**With the custom NAM-enabled firmware**
- Load NAM captures (A2-Lite, the kind the pedal can run) and cabinet IRs, from files or straight from [TONE3000](https://www.tone3000.com).
- Two captures on the pedal: switch between them, play both in stereo, or have the footswitch turn one on and off.
- Gate, compressor, boost, phaser, 10-band EQ, doubler, chorus, delay and reverb for each capture, and a drop tuning of up to 12 semitones.
- Scenes, level matching, automatic input gain and LED colours.

**With either, or no pedal at all**
- A chromatic tuner that can also use the phone's microphone.
- Set up your NAM sounds without the pedal, useful on the tour van!
- A demo of everything, without a pedal.

## Before you use it

- **It comes with no warranty.** Writing presets or firmware to a pedal is at your own risk, and IK Multimedia
  doesn't support it. **Make a backup first**: Pedal → Back up.
- Trying the NAM firmware writes nothing: it runs from the pedal's memory, and unplugging the pedal brings IK's
  back. Installing it for good writes to the pedal's flash; read
  [the wiki](https://github.com/pegacha/FreeTheOnePedal/wiki/Installing-NAM-for-good) first.
- It has been tried on one pedal and one phone so far. The Mid knob, boost, phaser, chorus and delay pass their
  tests on a computer but **haven't been heard on a pedal yet**.
- IK's firmware, app and presets aren't included, and neither is anyone's capture.

## Getting started

You need a TONEX ONE, an Android 8 or newer phone with USB OTG, and a USB data cable between them.

Download the APK from the [latest release](https://github.com/pegacha/FreeTheOnePedal/releases/latest) and open it on
the phone, which asks you to allow installing apps from there. Then plug the pedal into the phone, open the app and tap
**Connect the pedal**.

The **[wiki](https://github.com/pegacha/FreeTheOnePedal/wiki)** has the instructions, what the footswitch and knobs do,
and what is known about the pedal itself.

TONE3000 needs an API key of your own. The app takes you to where you create one, or see
[the wiki](https://github.com/pegacha/FreeTheOnePedal/wiki/Captures-and-TONE3000).

## Building

With JDK 17 or newer and the Android SDK:

```bash
./gradlew :app:assembleRelease
```

The APK ends up in `app/build/outputs/apk/release/`. It is signed with your computer's debug key, unless
`local.properties` names a keystore of yours:

```properties
release.keystore=my.jks
release.alias=my-key
release.password=…
```

The tests also draw every screen into `app/build/screens/`:

```bash
./gradlew :protocol:test :app:testDebugUnitTest
```

One test compares `.txp` import with the editor's own upload of the same preset. That preset isn't ours to share, so
the test is skipped unless `protocol/private/` has `uk100.txp` and `uk100_upload.bin`: `original.txp` and
`out_3_30367B.bin` in bcho-tonex-loader's test data.

The app comes with the firmware already built. To build it yourself, see [firmware](firmware/README.md).

| Folder | |
|---|---|
| `protocol/` | Talking to the pedal, with either firmware; file formats. Plain Kotlin |
| `app/` | The Android app |
| `firmware/` | Our changes to tonex-one-cfw, and how to build it |

## Credits

This project exists because of the people who took the pedal apart, literally and otherwise, and shared what they
found. **Please visit their projects.**

| Project | What we owe it | Licence |
|---|---|---|
| [johnborillo/tonex-one-cfw](https://github.com/johnborillo/tonex-one-cfw) | **The NAM firmware.** Ours is theirs with some additions | MIT |
| [sdatkinson/NeuralAmpModelerCore](https://github.com/sdatkinson/NeuralAmpModelerCore) | NAM itself, by Steven Atkinson | MIT |
| [Builty/TonexOneController](https://github.com/Builty/TonexOneController) | The pedal's messages, parameters and LED colours | Apache 2.0 |
| [vit3k/tonex_controller](https://github.com/vit3k/tonex_controller) | Framing and state | MIT |
| [acf1210/TUSB](https://github.com/acf1210/TUSB) | Reading and writing whole presets | MIT |
| [vurguuz/bcho-tonex-loader](https://github.com/vurguuz/bcho-tonex-loader) | The `.txp` format | MIT |
| [zeroSal/tonex-tweaker](https://github.com/zeroSal/tonex-tweaker) | Parameter groups, and messages for the tests | MIT |
| [yvr-vibe/txone-studio](https://github.com/yvr-vibe/txone-studio) | Firmware version, and how bypass works | MIT |
| [wiz0floyd/Tonex-OTG](https://github.com/wiz0floyd/Tonex-OTG) | Logs of a real pedal | Apache 2.0 |
| [TinyUSB](https://github.com/hathach/tinyusb), [NXP's SDK](https://github.com/nxp-mcuxpresso), [CMSIS](https://github.com/ARM-software/CMSIS_6) | What the firmware is built on | MIT, BSD 3-Clause, Apache 2.0 |
| [TONE3000](https://www.tone3000.com) and everyone who shares there | The captures | Each its own |

[NOTICE.md](NOTICE.md) has the copyright lines and the details.

## Made with AI

This app and firmware were built with the help of AI but benefits massively from human research, project and ingenuity. 

## Licence

[MIT](LICENSE). Parts by others keep [their own](NOTICE.md).

Not affiliated with or endorsed by IK Multimedia. TONEX is a trademark of IK Multimedia Production Srl.
