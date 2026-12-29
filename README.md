<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset=".github/logo-dark.png">
    <img src=".github/logo-light.png" alt="dumbcam" width="360">
  </picture>
</p>

A dumb little camera for Android. Open it, take the picture, send it
somewhere. It asks for the camera and nothing else, and it can't go online.

[Download the latest release](https://github.com/omsingh02/dumb-cam/releases/latest)

## Install

Android 11 or newer. Get `dumbcam.apk` from the release, then:

```sh
sha256sum -c dumbcam.apk.sha256
adb install -r dumbcam.apk
```

## Use

| to | do this |
|---|---|
| shoot | the egg, or a volume key |
| focus and meter | tap the viewfinder |
| change the width | `1280`, `1600` or `2560` |
| switch to greyscale | `Colour` / `B&W` |
| turn on the torch | `Light` |
| send the last shot | `Share` |
| open the last shot | tap the line above the buttons |

Photos land in `Pictures/DumbCam` as `DUMB_<date>_<time>.jpg`.

## Small and quick

TECNO LH8n (Android 14), 1600×1200 colour, indoor light. Two sessions of
[`bench.sh`](bench.sh); times and photo size are medians of 10, memory is one
reading after the last shot.

| | |
|---|---|
| signed APK | 29 kB |
| launch to first window | 216 ms |
| launch to live viewfinder | 600–680 ms |
| shutter to file saved | 375–455 ms |
| photo | 260–300 kB |
| memory (PSS) | 60 MB |

That phone's camera stuffs 255 kB of vendor debug data into every JPEG.
dumbcam drops it on the way to disk, without re-encoding the picture.

## Build

One Java file and `make`. No Gradle, no dependencies. You need a JDK (17+),
`zip`, and the Android SDK with `build-tools;36.0.0` and
`platforms;android-36`. Set `ANDROID_HOME` if the SDK is not in
`~/Android/Sdk`.

```sh
make            # dumbcam.apk, signed with a key generated on first run
make check      # fail if the APK exceeds 32 KiB
make install    # adb install
make bench      # the table above, on your phone
```

A build of your own can't update the released one, because the signing keys
differ. Uninstall first, or sign with your key:
`make clean all KS=my.keystore KSPASS=file:my.pass`.

The icon is a Blender scene, [`art/egg.py`](art/egg.py).

## Configure

There is no settings screen. Edit `config.java` (created from
[`config.def.java`](config.def.java) on first build) and run `make`:

```java
static final int[] SIZES = {1280, 1600, 2560};
static final int QUALITY = 60;
static final int FOCUS_MS = 3000;
static final String DIR = "Pictures/DumbCam";
```

## What it leaves out

Zoom, video, the front camera, a gallery, filters, ML, analytics, updates and
an `IMAGE_CAPTURE` handler for other apps. If you need one of these, fork it
or use a bigger camera.

It uses the first back camera with 4:3 output. Tested on one phone so far.

## License

[MIT](LICENSE)
