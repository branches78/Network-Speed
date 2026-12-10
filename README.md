<p align="center">
  <img src="Source-Code/app/src/main/res/drawable-xhdpi/tv_banner.png" alt="Network Speed" width="320">
</p>

# Network Speed

Speed test app for **Android phones** and **Android TV / Google TV**. A single APK for both, fully usable with the remote control on TV.

It measures the speed of your internet connection and also of your local network, between two devices at home or at the office, so you can tell whether the bottleneck is the internet or the Wi-Fi.

## What it does

The app has four tabs: at the bottom on phones and in a bar at the top on TV.

| Tab | What it's for |
| --- | --- |
| **Internet** | Measures download, upload, ping and jitter against Cloudflare's servers. |
| **Server** | Turns the phone or TV into a test server for your local network. Other devices test against it from the app or from any browser (`http://IP:8080`). It keeps running in the background and shuts itself down after 15 minutes without activity. |
| **Devices** | Measures the speed between this device and another one on the network. It finds Network Speed servers on the network on its own and remembers the last ones used. It also accepts the address of an OpenSpeedTest server on Docker or NGINX (for example, `192.168.1.10:3000`). |
| **About** | App version, OpenSpeedTest credits and license, and privacy. |

Other features:

- Interface in English and Spanish, following the system language.
- Light or dark theme on phones (automatic, light or dark); the TV always uses the dark theme.
- On TV: tab bar with arrow navigation, a single button to start, stop or repeat the test, and **Back** stops a running test.
- No ads, no accounts and no data collection: results never leave the device.
- Requires Android 10 or later.

## Download

Download the APK from the [Releases](https://github.com/branches78/Network-Speed/releases) page:

- `NetworkSpeed-<version>-release.apk`: signed build to install.
- `NetworkSpeed-<version>-debug.apk`: debug build.

To install it on a TV, copy the APK with a USB drive or with an app like *Downloader*, and allow installing from unknown sources.

## Source code

The Android project is in [`Source-Code/`](Source-Code/). Its [README](Source-Code/README.md) explains how to build it, the code structure and all the remote-control shortcuts.

```
Source-Code/    Android project (Kotlin) and the test page (web/)
```

## Credits and license

The speed test uses the engine and web interface of **[SpeedTest by OpenSpeedTest™](https://github.com/openspeedtest/Speed-Test)**, by Vishnu and contributors, released under the MIT license. This repository started as a fork of that project. Its original documentation, which explains how to host the web page on NGINX or Docker, is in [`Source-Code/web/README.md`](Source-Code/web/README.md).

"OpenSpeedTest" is a trademark of its authors. Network Speed is not an official OpenSpeedTest product and is not endorsed by them.

The Internet tab uses Cloudflare's public speed test servers (`speed.cloudflare.com`).

License: MIT. See [`License.md`](License.md).
