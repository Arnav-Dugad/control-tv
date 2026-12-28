# Control TV

An Android app that shows your Google TV's screen on your phone and controls it from anywhere,
over a private encrypted link.

<img src="screenshot.png" width="300" alt="The remote, showing the TV's Settings screen above a D-pad">

**[Download the latest version](https://github.com/Arnav-Dugad/control-tv/releases/latest)**

Needs Android 14 or newer on the phone. Built for a Sony BRAVIA running Google TV on Android 14.
The same app goes on both the phone and the TV. No account and no VPN are needed.

## Set up (once, next to the TV)

1. **Phone:** download `ControlTV.apk` from the [latest release](https://github.com/Arnav-Dugad/control-tv/releases/latest) and install it.
2. **TV:** install **Downloader** from the Play Store. In it, go to `github.com/Arnav-Dugad/control-tv/releases/latest`,
   choose `ControlTV.apk`, and allow the installation. Then open **Control TV** on the TV.
3. **Phone:** open Control TV and tap your TV when it appears. Both must be on the same Wi-Fi for this.
   If it does not appear, tap **Type the TV's ID instead** and enter the ID shown on the TV.
4. **TV:** check that both screens show the same number, then choose **Allow**.
5. The TV itself also has to permit control, once. Its Control TV screen shows these steps and ticks them off:
   - Settings › System › About › press OK on **Android TV OS build** 7 times.
   - Settings › System › Developer options › open **Wireless debugging** and choose **Enabled**.
     If it asks about the network, choose **Always allow on this network**.
   - In **Wireless debugging**, choose **Pair device with pairing code** and leave the code on the screen.
   - On the phone, tap **Pair with a code** and type it.

   Some TVs show an "Allow debugging?" question instead. Tick **Always allow from this computer**, then press Left to
   reach **Allow** (Down lands on Cancel).

From then on the TV looks after itself: after a restart it turns Wireless debugging back on and waits for your phone.
That needs the TV to be on Wi-Fi, because Android does not offer Wireless debugging over a network cable.

To check the "anywhere" part, turn off Wi-Fi on the phone and connect over mobile data.
A TV in deep standby may drop off the network. Test this at home before you rely on it.

### Without the TV app

On the phone, choose **Use Tailscale or a home address**. Install [Tailscale](https://tailscale.com) on both devices with the
same account, and enter the TV's `100.` address. In this mode the TV's port changes at every restart, so you need to be
near the TV to read the new one. **Disable key expiry** for the TV in the Tailscale admin console, or it signs itself out
after a few months. A home address (`192.168.…`) works only at home and is not encrypted.

## Updates

The app checks this repository's releases at most every six hours when you open it. It downloads a new version by
itself on Wi-Fi, and asks first on mobile data. The first time, Android asks you to allow Control TV to install
apps. After that, updates install when you leave the app. The check sends nothing about you or your TV, but like
any web request it shows GitHub your internet address.

The TV checks when you open the app on it, and twice a day by itself. After your phone has connected once, it updates
while nobody is using it. Before that, choose **Install** on the TV's Control TV screen.

## Security

The phone and the TV find each other by public key and talk over an end-to-end encrypted link
([iroh](https://github.com/n0-computer/iroh)). They connect directly where the networks allow it. Otherwise the traffic
passes through a public relay run by iroh's makers, n0. The relay carries only encrypted data, but can see both internet
addresses and how much is sent. The phone shows "relayed" when this happens.

| Risk | Protection |
| --- | --- |
| Someone on the internet reaching the TV | No ports are opened. The TV answers only phones you allowed on its screen. |
| Someone pretending to be your TV or phone while pairing | Both screens show a number made from both devices' keys. It matches only if nobody is in between. |
| A stranger asking to pair | Only possible while Control TV is open on the TV, and someone must choose Allow there. |
| Someone reading the traffic | End-to-end encryption, relayed or not. |
| Another device getting past the link | The TV's debugging service has its own list of approved keys. |
| Someone holding your unlocked phone | Optional app lock with fingerprint or PIN, which also hides the app in recents. |
| A device's key being copied | It is encrypted with a key held in the device's keystore, and never backed up. |
| A fake update | Its checksum must match the one GitHub lists, and Android only accepts updates signed with the same private key. |
| A tampered helper on the TV | Its SHA-256 is checked before every start. |

After the first connection, the phone gives the TV app two permissions: changing secure settings, used only to turn
Wireless debugging back on, and installing its own updates. The TV app also keeps the TV's processor from sleeping fully
while the screen is off, so that your phone can wake it.

To cut off a lost phone, open Control TV on the TV and press **Remove** next to it. For good measure, choose
Developer options › **Revoke USB debugging authorisations**.

## What it cannot do

- Netflix, Prime Video and similar apps block copying, so their video is black on the phone. The TV plays
  normally and the remote still works. HDMI inputs and live TV channels may also be black.
- It cannot turn on a TV that has gone fully offline.
- The public relays are free and come without any guarantee. If they are down, only direct connections work.

## Build

    ./gradlew :app:testDebugUnitTest :app:assembleRelease

Add `-Pemulator` to include the emulator's processor types.

Without a release key, the build is signed with your debug key. To use your own, create
`~/.android/control-tv-signing.properties` with `storeFile`, `storePassword` and `keyAlias`.

To publish an update, raise `versionCode` and `versionName` in `app/build.gradle.kts`, build, then:

    cp app/build/outputs/apk/release/app-release.apk ControlTV.apk
    gh release create v1.3 ControlTV.apk --title "Control TV 1.3" --notes "What changed"

The tag must be `v` followed by the `versionName`.

## Credits

[scrcpy](https://github.com/Genymobile/scrcpy) server 5.2 (Apache 2.0, unmodified),
[Kadb](https://github.com/flyfishxu/Kadb) 2.2.0 (Apache 2.0),
[iroh](https://github.com/n0-computer/iroh) 2.0.0 (Apache 2.0 or MIT), Hanken Grotesk (OFL 1.1).

Made by Arnav.
