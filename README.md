# dumb-cam

Minimal Android Camera2 app for photographing notes to upload to Claude.

- **25 KB signed APK**, zero dependencies, no Gradle, no internet permission.
- **Only permission**: `android.permission.CAMERA`.
- **Target**: Android 11+ (`minSdk 30`, `targetSdk 35`).
- **No depth, no edge detection, no ML, no cropper.**
- Picks the smallest 4:3 hardware JPEG size >= target (`1024`, `1280`, or `1568` px long edge; default `1280`) and compresses in hardware (`JPEG_QUALITY` `60` color / `55` B&W). Writes raw JPEG bytes straight to `Pictures/DumbCam` with zero decode/re-encode when the camera matches the target size in color mode.
- Center-fit preview (no stretching), tap-to-focus with inverted letterbox matrix, flash toggle (`OFF` / `ON` / `AUTO`), `COL` / `B&W` toggle, volume-key shutter, last-shot thumbnail, `SHARE` button, and a `W×H · KB · ms` status pill.
- Handles `android.media.action.IMAGE_CAPTURE`.

## Build

Requires Android SDK `build-tools/36.0.0`, `platforms/android-35`, `javac`, `zip`, and a debug keystore at `$ANDROID_USER_HOME/debug.keystore` (default `~/.local/share/android/debug.keystore`).

```sh
./build.sh
adb install -r build/dumb-cam.apk
```
