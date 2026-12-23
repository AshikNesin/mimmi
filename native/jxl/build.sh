#!/usr/bin/env bash
# Builds the lossless JPEG codec from pinned sources and puts the results where the apps pick them up:
#   mobile/android/app/src/main/jniLibs/<abi>/libmimmijxl.so   (x86_64, for emulators, only in src/debug)
#   web/src/jxl/mimmi_jxl.{js,wasm}
# The results are committed, so neither the app builds nor CI need these toolchains.
#
#   native/jxl/build.sh [work dir]      ANDROID_NDK=… (r29)   EMSDK=… (7.0.5)   needs cmake, ninja, curl
#   native/jxl/build.sh --host [dir]    only the command-line test program, <dir>/mimmi-jxl
set -euo pipefail

LIBJXL=5a7da83447212fe4900fc29ce97430b881caa67e  # v0.13.0
BROTLI=db24a98aed38a16de78cc05ca15cdd8dc2a0d92d
HIGHWAY=457c891775a7397bdb0376bb1031e6e027af1c48
SKCMS=96d9171c94b937a1b5f0293de7309ac16311b722
EFFORT=3  # as small as the slower settings for JPEGs (within 0.001%)

HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
HOST=0
if [[ "${1:-}" == --host ]]; then HOST=1; shift; fi
WORK=${1:-$HERE/build}
mkdir -p "$WORK"
WORK=$(cd "$WORK" && pwd)
SRC=$WORK/libjxl-$LIBJXL

fetch() { # repo sha dir
  [[ -e "$3/.fetched" ]] && return
  mkdir -p "$3"
  curl -fsSL "https://github.com/$1/archive/$2.tar.gz" | tar xz -C "$3" --strip-components=1
  touch "$3/.fetched"
}
fetch libjxl/libjxl $LIBJXL "$SRC"
fetch google/brotli $BROTLI "$SRC/third_party/brotli"
fetch google/highway $HIGHWAY "$SRC/third_party/highway"
fetch google/skcms $SKCMS "$SRC/third_party/skcms"

# One SIMD variant per platform instead of several picked at run time: about half the size.
SIZE="-DHWY_COMPILE_ONLY_STATIC -ffunction-sections -fdata-sections -ffile-prefix-map=$WORK=."

configure() { # dir, then extra cmake flags; the first command can be wrapped with $CMAKE
  local dir=$1
  shift
  ${CMAKE:-cmake} -S "$SRC" -B "$dir" -G Ninja -DCMAKE_BUILD_TYPE=MinSizeRel -DBUILD_SHARED_LIBS=OFF -DBUILD_TESTING=OFF \
    -DCMAKE_C_FLAGS="$SIZE ${FLAGS:-}" -DCMAKE_CXX_FLAGS="$SIZE ${FLAGS:-}" \
    -DJPEGXL_ENABLE_{TOOLS,DEVTOOLS,DOXYGEN,MANPAGES,BENCHMARK,EXAMPLES,JNI,SJPEG,OPENEXR,JPEGLI,VIEWERS,PLUGINS}=OFF \
    -DJPEGXL_ENABLE_SKCMS=ON -DJPEGXL_BUNDLE_SKCMS=ON -DJPEGXL_ENABLE_TRANSCODE_JPEG=ON -DJPEGXL_ENABLE_BOXES=ON \
    -DJPEGXL_BUNDLE_LIBPNG=OFF -DJPEGXL_FORCE_SYSTEM_BROTLI=OFF -DJPEGXL_FORCE_SYSTEM_HWY=OFF "$@" >"$dir.log" 2>&1 || { tail -30 "$dir.log"; exit 1; }
  ninja -C "$dir" jxl jxl_cms >>"$dir.log" 2>&1 || { tail -30 "$dir.log"; exit 1; }
}

compile_flags() { # dir
  echo "-Os $SIZE -Wall -Wextra -DMIMMI_JXL_EFFORT=$EFFORT -DJXL_STATIC_DEFINE -I$SRC/lib/include -I$1/lib/include"
}
libs() { # dir
  echo "$1/lib/libjxl.a $1/lib/libjxl_cms.a $1/third_party/brotli/libbrotlienc.a $1/third_party/brotli/libbrotlidec.a $1/third_party/brotli/libbrotlicommon.a $1/third_party/highway/libhwy.a"
}

if [[ $HOST == 1 ]]; then
  configure "$WORK/host"
  cc $(compile_flags "$WORK/host") -c "$HERE/mimmi_jxl.c" -o "$WORK/host/mimmi_jxl.o"
  cc $(compile_flags "$WORK/host") -c "$HERE/test/cli.c" -o "$WORK/host/cli.o"
  c++ "$WORK/host/mimmi_jxl.o" "$WORK/host/cli.o" $(libs "$WORK/host") -o "$WORK/mimmi-jxl"
  echo "$WORK/mimmi-jxl"
  exit
fi

: "${ANDROID_NDK:?set ANDROID_NDK to an unpacked NDK r29}" "${EMSDK:?set EMSDK to an activated emsdk}"

# ---------- Android ----------
BIN=$(echo "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin)
for abi in arm64-v8a:aarch64-linux-android29 armeabi-v7a:armv7a-linux-androideabi29 x86_64:x86_64-linux-android29; do
  name=${abi%%:*}
  dir=$WORK/android-$name
  configure "$dir" -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$name" -DANDROID_PLATFORM=android-29
  set=main
  [[ $name == x86_64 ]] && set=debug
  out=$ROOT/mobile/android/app/src/$set/jniLibs/$name
  mkdir -p "$out"
  for c in mimmi_jxl jni; do "$BIN/clang" --target="${abi##*:}" -fPIC $(compile_flags "$dir") -c "$HERE/$c.c" -o "$dir/$c.o"; done
  "$BIN/clang++" --target="${abi##*:}" -shared -static-libstdc++ -Wl,--gc-sections,--icf=all,-z,max-page-size=16384 \
    -Wl,--version-script="$HERE/exports.map" -Wl,-soname,libmimmijxl.so -Wl,--build-id=none -s \
    "$dir/mimmi_jxl.o" "$dir/jni.o" $(libs "$dir") -llog -lm -o "$out/libmimmijxl.so"
done

# ---------- web ----------
EM=$EMSDK/upstream/emscripten
dir=$WORK/web
FLAGS="-msimd128" CMAKE="$EM/emcmake cmake" configure "$dir" -DCMAKE_SYSTEM_PROCESSOR=wasm32
"$EM/emcc" -msimd128 $(compile_flags "$dir") -c "$HERE/mimmi_jxl.c" -o "$dir/mimmi_jxl.o"
out=$ROOT/web/src/jxl
mkdir -p "$out"
"$EM/em++" -Os -msimd128 "$dir/mimmi_jxl.o" $(libs "$dir") -Wl,--gc-sections -o "$out/mimmi_jxl.js" \
  -sMODULARIZE -sEXPORT_ES6 -sENVIRONMENT=worker,node -sFILESYSTEM=0 -sDYNAMIC_EXECUTION=0 \
  -sALLOW_MEMORY_GROWTH -sMAXIMUM_MEMORY=2gb -sSTACK_SIZE=1mb \
  -sEXPORTED_FUNCTIONS=_mimmi_jxl_pack,_mimmi_jxl_unpack,_mimmi_jxl_free,_malloc,_free -sEXPORTED_RUNTIME_METHODS=HEAPU8,HEAPU32

ls -l "$ROOT"/mobile/android/app/src/*/jniLibs/*/libmimmijxl.so "$out"/mimmi_jxl.*
