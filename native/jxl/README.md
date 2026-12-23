# Lossless JPEG codec

Turns a JPEG into a smaller JPEG XL file and back into exactly the same JPEG (`spec/README.md`, "Packed photos").
`mimmi_jxl.h` has the two functions. `jni.c` is the Android side, `web/src/jxl/` the browser side.

The compiled files are committed. Rebuild them only when the C code or the pinned libjxl version changes:

```bash
ANDROID_NDK=/path/to/android-ndk-r29 EMSDK=/path/to/emsdk native/jxl/build.sh
```

`build.sh --host <dir>` builds a command-line version for this computer:
`mimmi-jxl pack photo.jpg photo.jxl [memory limit in MB]`.

After a rebuild, run `pnpm test` in `web/` and `./gradlew :app:connectedDebugAndroidTest` in `mobile/android/`.
Existing packed photos must still unpack: never regenerate `spec/vectors/packed/` to make a test pass.

Packing needs about 33 bytes of memory per pixel for a moment (530 MB for 16 megapixels), unpacking about 8.

libjxl, Brotli, Highway and skcms are included under the licences in `licenses/`.
