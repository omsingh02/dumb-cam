<p align="center"><img src=".github/banner.svg" alt="dumbcam: point, shoot, share" width="720"></p>

<p align="center">
<a href="https://github.com/omsingh02/dumb-cam/actions/workflows/build.yml"><img src="https://github.com/omsingh02/dumb-cam/actions/workflows/build.yml/badge.svg" alt="build"></a>
<a href="https://github.com/omsingh02/dumb-cam/releases/latest"><img src="https://img.shields.io/github/v/release/omsingh02/dumb-cam?color=ffb000&labelColor=000" alt="release"></a>
</p>

A camera for photographing notes and sending them somewhere. One Java file,
no dependencies, no Gradle, one permission, no network.

## Numbers

TECNO LH8n (Android 14), 1600×1200 colour, indoor light, median of 10 runs
of [`bench.sh`](bench.sh):

| | |
|---|---|
| signed APK | 20.8 kB |
| launch to first window | 215 ms |
| launch to live viewfinder | 677 ms |
| shutter to file saved | 468 ms |
| photo | 291 kB |
| memory (PSS) | 48 MB |

That phone's camera stuffs 255 kB of vendor debug data into every JPEG.
dumbcam drops it on the way to disk, without re-encoding the picture.

## Install

Android 11 or newer. Get `dumbcam.apk` from the
[latest release](https://github.com/omsingh02/dumb-cam/releases/latest):

```sh
sha256sum -c dumbcam.apk.sha256
adb install dumbcam.apk
```

## Use

| | |
|---|---|
| shoot | shutter or volume keys |
| focus and meter | tap the viewfinder |
| `1280` | cycle the width: 1280, 1600, 2560 |
| `RGB` / `B&W` | colour or greyscale |
| `LIGHT` | torch |
| `SHARE` | send the last shot |
| status line | open the last shot |

Photos land in `Pictures/DumbCam` as `NOTE_<date>_<time>.jpg`.

## Build

Needs a JDK (17+), `make`, `zip`, and the Android SDK with
`build-tools;36.0.0` and `platforms;android-36`. Set `ANDROID_HOME` if the
SDK is not in `~/Android/Sdk`.

```sh
make            # dumbcam.apk, signed with a key generated on first run
make check      # fail if the APK exceeds 24 KiB
make install    # adb install
make bench      # the table above, on your phone
```

To sign with your own key: `make clean all KS=my.keystore KSPASS=file:my.pass`.

## Configure

There is no settings screen. Edit `config.java` (created from
[`config.def.java`](config.def.java) on first build) and run `make`:

```java
static final int[] SIZES = {1280, 1600, 2560};
static final int QUALITY = 60;
static final int FOCUS_MS = 3000;
static final String DIR = "Pictures/DumbCam";
```

## Not included

Zoom, video, front camera, gallery, edge detection, cropping, ML, filters,
analytics, updates, or an `IMAGE_CAPTURE` handler for other apps. If you need
one of these, fork it or use a bigger camera.

Uses the first back camera with 4:3 output. Tested on one phone so far.

## License

[MIT](LICENSE)
