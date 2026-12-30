#!/usr/bin/env bash
# Builds the pedal's NAM firmware: tonex-one-cfw at a fixed commit, plus patches/tonex-one-cfw.patch.
# Needs git, curl, make and Python 3. Everything it fetches stays in firmware/build/ (about 2 GB).
#
#   firmware/build.sh            build/nam.elf (runs from memory) and build/nam-a.bin (for the flash)
#   firmware/build.sh --app      the same, and puts nam.elf in the app
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=$here/build
cfw=$out/tonex-one-cfw
CFW_REV=c45df86
TINYUSB_REV=40b179720fc349e534452040b242c9c575a9a038
GCC=arm-gnu-toolchain-14.2.rel1-x86_64-arm-none-eabi
GCC_SHA=62a63b981fe391a9cbad7ef51b17e49aeaa3e7b0d029b36ca1e9c3b2a9b78823
mkdir -p "$out"

if ! arm-none-eabi-gcc -dumpversion 2>/dev/null | grep -q '^14\.2\.'; then
    if [ ! -d "$out/$GCC" ]; then
        curl -fL -o "$out/gcc.tar.xz" "https://developer.arm.com/-/media/Files/downloads/gnu/14.2.rel1/binrel/$GCC.tar.xz"
        echo "$GCC_SHA  $out/gcc.tar.xz" | sha256sum -c
        tar -xf "$out/gcc.tar.xz" -C "$out"
        rm "$out/gcc.tar.xz"
    fi
    PATH=$out/$GCC/bin:$PATH
fi

if [ ! -d "$cfw" ]; then
    git clone --filter=blob:none https://github.com/johnborillo/tonex-one-cfw "$cfw.part"
    git -C "$cfw.part" checkout -q "$CFW_REV"
    git -C "$cfw.part" apply --whitespace=nowarn "$here/patches/tonex-one-cfw.patch"
    mv "$cfw.part" "$cfw"
fi
if [ ! -d "$cfw/fw/tinyusb" ]; then
    rm -rf "$cfw/fw/tinyusb.part"
    git clone --filter=blob:none https://github.com/hathach/tinyusb.git "$cfw/fw/tinyusb.part"
    git -C "$cfw/fw/tinyusb.part" checkout -q "$TINYUSB_REV"
    git -C "$cfw/fw/tinyusb.part" apply --whitespace=nowarn "$cfw/fw/patches/tinyusb-local.patch"
    (cd "$cfw/fw/tinyusb.part" && python3 tools/get_deps.py imxrt)
    mv "$cfw/fw/tinyusb.part" "$cfw/fw/tinyusb"
fi

cd "$cfw"
python3 tools/build_audio.py --dsp-a2 --output "$out/nam-debug.elf"
# The debug information has this computer's folders in it.
arm-none-eabi-objcopy --strip-debug "$out/nam-debug.elf" "$out/nam.elf"
python3 tools/make_nam_image.py "$out/nam.elf" "$out/nam-a.bin"
(cd "$out" && sha256sum nam.elf nam-a.bin)
if [ "${1:-}" = --app ]; then cp "$out/nam.elf" "$here/../app/src/main/assets/nam.elf"; fi
