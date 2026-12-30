# The NAM firmware

[johnborillo/tonex-one-cfw](https://github.com/johnborillo/tonex-one-cfw) (MIT) at commit c45df86, plus
[our changes](patches/tonex-one-cfw.patch):

- a tuner on the pedal, drop tuning, doubler, boost, phaser, chorus and delay, and a Mid knob;
- the footswitch goes between A and B, or turns one capture on and off;
- LED colours from the app;
- the pedal stores its own captures and settings, so the app needs no computer.

## Build

On Linux (x86-64), with git, curl, make and Python 3:

```bash
firmware/build.sh
```

It fetches the sources and compiler at fixed versions, about 2 GB, into `firmware/build/`, and leaves there:

- `nam.elf`, which runs from the pedal's memory. `build.sh --app` also puts it in the app.
- `nam-a.bin`, for installing for good. See
  [the wiki](https://github.com/pegacha/FreeTheOnePedal/wiki/Installing-NAM-for-good).

The same sources give the same files, byte for byte.

## Test

The tests run on the computer, and need numpy and a C compiler. From `firmware/build/tonex-one-cfw/tools/tests`:

```bash
python3 -m unittest test_stomps test_drop test_doubler test_tuner test_bank_write test_pedal_controls test_pedal_settings
```

## Linux and USB

To reach the pedal without being root, copy `70-tonex-one.rules` to `/etc/udev/rules.d/`, run
`sudo udevadm control --reload` and plug the pedal in again.
