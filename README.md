<p align="center">
  <img src="docs/banner.png" alt="Network Speed" width="640">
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

- Light or dark theme on phones (automatic, light or dark); the TV always uses the dark theme.
- On TV: tab bar with arrow navigation, a single button to start, stop or repeat the test, and **Back** stops a running test.
- No ads, no accounts and no data collection: results never leave the device. See the [privacy policy](PRIVACY.md).
- Requires Android 10 or later.

## Download

Download the APK from the [Releases](https://github.com/branches78/Network-Speed/releases) page:

- `NetworkSpeed-<version>-release.apk`: signed build to install.
- `NetworkSpeed-<version>-debug.apk`: debug build.

To install it on a TV, copy the APK with a USB drive or with an app like *Downloader*, and allow installing from unknown sources.

## Technical details

A single app (a single APK) for phones and Android TV / Google TV, fully usable with the remote control. Application ID: `com.networkspeed.net`. Requires Android 10 (API 29) or later.

The test uses the engine and gauge of [SpeedTest by OpenSpeedTest™](https://github.com/openspeedtest/Speed-Test) (MIT license). Inside the app, the original page is hidden and the app's own interface is drawn on top, the same on TV and phone (only the layout changes with the orientation): download, the original gauge and upload; below, ping, jitter and the video qualities (SD, HD, FHD, 2K, 4K and 8K, which light up according to the download speed). The OpenSpeedTest logo and name are not shown, and its credits (the original page footer) are shown in the About tab. "OpenSpeedTest" is a trademark of its authors.

### How it works

Four tabs: on the phone, in a bar at the bottom (in About the logo at the top is removed, since the page already shows it, and the tab uses that space); on TV, in a bar at the top with the logo on the right. On TV, switching tabs slides the content left or right, as the Android TV tabs guidelines suggest.

| Tab | What it's for |
| --- | --- |
| **Internet** | Measures the internet speed with the same OpenSpeedTest interface and engine. The repository only ships the local-network version, so the app serves that same web page from the APK and points it to the public `speed.cloudflare.com` servers. |
| **Server** | The phone or TV serves the test at `http://IP:8080` (up to 48 connections at once). It runs as a service with a notification: it keeps running when you switch tabs or leave the app, and shuts itself down after 15 minutes without activity. |
| **Devices** | Tests against another device on the network, with the same interface as the Internet tab (the page always comes from the APK; only the measurements go to the server). It shows a single list of available servers: the ones this app announces (mDNS) and previously used ones that still respond (the last 5 are saved), each once and with its name. The device itself never appears. You can also type the address of a Docker/NGINX server (`192.168.1.10:3000`). |
| **About** | App version, OpenSpeedTest credits, OpenSpeedTest's MIT license (it can be read in full), a note about the Cloudflare servers, and privacy. |

The app uses the system font (Google Sans Flex, Google Sans Text or Google Sans if the device has it; otherwise Roboto or the one the user picked) and, from Android 12 on, the system colors (Material You). On Android 10 and 11 it uses its own blue palette.

On the phone, the button in the top-left corner (below the logo) switches the theme in this order: automatic (the system's), light and dark. The choice is saved. The TV always uses the dark theme. The light theme colors are in `values-notnight/` and `values-notnight-v31/`.

In both tests, the center of the gauge has a round button that says "Start test", "Stop test" while running and "Run test again" when finished (the live speed is shown on the sides). The server is shown below the qualities (or a warning if the connection failed). Leaving the app or switching tabs stops a running test.

The web page (`web/index.html` + `web/assets/`) is copied into the APK at build time, so there are no duplicate files. The same `web/` folder can be used to host OpenSpeedTest on NGINX or Docker without the app (see its [original README](web/README.md)).

#### Remote control

- On TV, the tab that has focus is the open one: Left/Right on the bar switch tabs (without wrapping around at the ends). Down (or OK) enters the content, and Up, from the top edge of the content, goes back to the bar.
- Both tests (Internet and Devices) work the same way: **OK** does what the button says (start, stop or repeat), **Play/Pause** repeats, **Up** goes to the bar and **Down** to "Change server" (local test).
- Speed test: the gauge and the data are centered in all the available height (on the phone, between the logo and the tab bar; on TV, between the tab bar and the bottom edge), with the same size in Internet and Devices. In the local test, "Change server" sits over the page at the bottom edge: centered with the phone in portrait and in the bottom-right corner in landscape (rotated phone or TV).
- Local test on TV: Down from the tab reaches the "Start test" button; **Down** or **Right** move to "Change server". From there, Up or Left go back to "Start test" and Back goes up to the tab.
- Local test: every 3 seconds the app checks whether the server responds. If it fails to respond twice in a row, the test closes and the app goes back to the server list.
- **Back**: with a test running, it stops it first. On TV, from the content (also from "Change server") it goes back to the tab on the bar; from the bar, to the Internet tab; and from Internet it exits the app. On the phone it closes the local test, then goes to the Internet tab, then exits.
- Down, Left and Right don't move focus out of the content at an edge.
- Address box (TV): it is selected without typing; **OK** opens the keyboard, **Back** closes it and **Right** goes to "Test".
- In the server list, a long press of **OK** removes a saved server.

### Structure

```
  app/src/main/java/com/networkspeed/net/
    MainActivity.kt      tabs, camera/bar insets, remote-control keys
    NavBar.kt            tab bar (bottom on the phone, top with a sliding pill on TV)
    Tabs.kt              Internet, Server and Devices tabs
    AboutTab.kt          About tab (version, licenses, credits)
    AppTheme.kt          phone theme: automatic, light or dark
    AppFont.kt           system font (Google Sans if the device has it)
    PageColors.kt        app colors applied to the OpenSpeedTest page
    InternetTest.kt      APK web page, Cloudflare servers, page and gauge tweaks
    ServerService.kt     foreground server mode (notification, WifiLock)
    SpeedTestView.kt     the speed test (same view for the internet and the local network)
    SpeedTestServer.kt   custom HTTP/1.1 server: /, /downloading, /upload, CORS
    Discovery.kt         mDNS announcing and discovery (NsdManager)
    Util.kt              utilities and recent servers
  app/src/main/res/layout/             phone UI
  app/src/main/res/layout-television/  TV UI
  app/src/test/...                     JUnit tests (run on the PC)
  web/                                 the original OpenSpeedTest web page (index.html, assets/, downloading, upload)
```

### Building

Requirements: Android SDK 36 and JDK 17 or 21. (Android Studio's JBR 25 doesn't work with Gradle 8.14.)

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\jbr-21.0.11"
.\gradlew assembleDebug          # copies the APK to ..\Releases\Debug Releases\
.\gradlew testDebugUnitTest      # tests
```

The debug build is called "Network Speed Debug" and uses the `com.networkspeed.net.debug` package, so it can be installed next to the release build.

`.\gradlew assembleRelease` copies the signed APK to `..\Releases\APK Releases\` (next to the project folder, outside the repository). Signing needs a `keystore.properties` file in the project root (not committed to git) with your keystore details:

```properties
storeFile=C:/path/to/network-speed-release.jks
storePassword=...
keyAlias=network-speed
keyPassword=...
```

Without that file, `assembleRelease` stops with a message. Keep the keystore and its passwords somewhere safe: Google Play requires the same key for every update. The APKs are named `NetworkSpeed-<version>-debug.apk` / `-release.apk`.

You can also open the project folder directly in Android Studio.

### Known limitations

- The Internet tab depends on Cloudflare's public endpoints (`/__down` and `/__up`). If they change, `InternetTest.kt` needs to be updated.
- Results in a browser or WebView are approximate. OpenSpeedTest applies a 4 % compensation.

## Credits and license

The speed test uses the engine and web interface of **[SpeedTest by OpenSpeedTest™](https://github.com/openspeedtest/Speed-Test)**, by Vishnu and contributors, released under the MIT license. This repository started as a fork of that project. Its original documentation, which explains how to host the web page on NGINX or Docker, is in [`web/README.md`](web/README.md).

"OpenSpeedTest" is a trademark of its authors. Network Speed is not an official OpenSpeedTest product and is not endorsed by them.

The Internet tab uses Cloudflare's public speed test servers (`speed.cloudflare.com`).

License: MIT. See [`License.md`](License.md).
