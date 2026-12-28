# Control TV

An Android app that shows your Google TV's screen on your phone and controls it from anywhere,
over a private encrypted link.

<img src="screenshot.png" width="300" alt="The remote, showing the TV's Settings screen above a D-pad">

**[Download the latest version](https://github.com/Arnav-Dugad/control-tv/releases/latest)**

Needs Android 14 or newer on the phone. Built for a Sony BRAVIA running Google TV on Android 14.

## Set up (once, next to the TV)

1. **Phone:** download `ControlTV.apk` from the [latest release](https://github.com/Arnav-Dugad/control-tv/releases/latest) and install it. Install Tailscale from the Play Store.
2. **TV:** install Tailscale from the Play Store. Sign in to the **same account** on both and turn it on.
3. **TV:** Settings › System › About › press OK on **Android TV OS build** 7 times.
4. **TV:** Settings › System › Developer options › turn on **USB debugging** and **Wireless debugging**.
5. **Phone:** open Control TV, follow the steps, and enter the TV's Tailscale address (it starts with `100.`).
6. What happens next depends on the TV:
   - **It asks to allow debugging:** tick **Always allow from this computer**, then press Left to reach **Allow**
     (Down lands on Cancel).
   - **The app says debugging is not open on port 5555:** the TV uses Wireless debugging. Follow the next section.

To check the "anywhere" part, turn off Wi-Fi on the phone and connect over mobile data.

### Pair with a code

1. **TV:** Developer options › **Wireless debugging** › turn it on, and allow it on your network.
2. **TV:** choose **Pair device with pairing code** and leave the code on the screen.
3. **Phone:** tap **Pair with a code**. Enter the code and the port shown with it (the number after the colon).
4. **Phone:** enter the port from the main Wireless debugging screen, under **IP address & Port**. Tap **Connect**.
5. **Phone:** once the picture appears, open the sliders button › **Switch to port 5555**.

Keep the TV's `100.` address in the app. The `192.168.` address the TV shows only works at home.
Port 5555 closes when the TV restarts. Then you need to be near the TV to read the new port: tap
**Pair with a code** › **Already paired, only the port changed**.

### So the TV stays reachable while you are away

- In the Tailscale admin console, open the TV's menu and choose **Disable key expiry**. Otherwise the TV
  signs itself out after a few months.
- Turn on two-step verification for the account you use with Tailscale. That account is the key to your TV.
- A TV in deep standby may drop off the network. Test this at home before you rely on it.

## Updates

The app checks this repository's releases at most every six hours when you open it. It downloads a new version by
itself on Wi-Fi, and asks first on mobile data. The first time, Android asks you to allow Control TV to install
apps. After that, updates install when you leave the app. The check sends nothing about you or your TV, but like
any web request it shows GitHub your internet address.

## Security

| Risk | Protection |
| --- | --- |
| Someone on the internet reaching the TV | No ports are opened. The app refuses public addresses. |
| Someone reading the traffic | Tailscale encrypts it end to end between your own devices. |
| Another device on your Tailscale account or home network | The TV only accepts phones you approved on its screen. |
| Someone holding your unlocked phone | Optional app lock with fingerprint or PIN, which also hides the app in recents. |
| The phone's key being copied | It is encrypted with a key held in the phone's secure hardware, and never backed up. |
| A fake update | Its checksum must match the one GitHub lists, and Android only accepts updates signed with the same private key. |
| A tampered helper on the TV | Its SHA-256 is checked before every start. |

Connecting by a home address (`192.168.…`) works too, but that traffic is not encrypted on your Wi-Fi.
Use the Tailscale address everywhere; at home it still connects directly.

To cut off a lost phone: remove it in the Tailscale admin console, then on the TV choose
Developer options › **Revoke USB debugging authorisations**.

## What it cannot do

- Netflix, Prime Video and similar apps block copying, so their video is black on the phone. The TV plays
  normally and the remote still works. HDMI inputs and live TV channels may also be black.
- It cannot turn on a TV that has gone fully offline.

## Build

    ./gradlew :app:testDebugUnitTest :app:assembleRelease

Without a release key, the build is signed with your debug key. To use your own, create
`~/.android/control-tv-signing.properties` with `storeFile`, `storePassword` and `keyAlias`.

To publish an update, raise `versionCode` and `versionName` in `app/build.gradle.kts`, build, then:

    cp app/build/outputs/apk/release/app-release.apk ControlTV.apk
    gh release create v1.2 ControlTV.apk --title "Control TV 1.2" --notes "What changed"

The tag must be `v` followed by the `versionName`.

## Credits

[scrcpy](https://github.com/Genymobile/scrcpy) server 5.2 (Apache 2.0, unmodified),
[Kadb](https://github.com/flyfishxu/Kadb) 2.2.0 (Apache 2.0), Hanken Grotesk (OFL 1.1).
