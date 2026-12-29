# Control TV

An Android app that shows your Google TV's screen on your phone and controls it from anywhere,
over a private encrypted link.

<img src="screenshot.png" width="300" alt="The remote: the TV's picture above a glass direction pad and buttons, with what is playing below">

**[Download the latest version](https://github.com/Arnav-Dugad/control-tv/releases/latest)**

Needs Android 14 or newer on the phone. Built for a Sony BRAVIA running Google TV on Android 14.
The same app goes on both the phone and the TV. No account and no VPN are needed.

## What it does

- **Live picture:** see the TV's screen and tap it, or pinch to look closer. The last picture shows at once, and the
  live one fades in over it.
  Quality is automatic: sharp on Wi-Fi, lighter on mobile data, and it adjusts when the network gets weak.
- **Remote:** a direction pad with a volume ring, a swipe pad, or a touchpad that moves a real mouse pointer on the TV.
  Vibrations tell the buttons apart without looking.
- **Your own layout:** drag buttons to where you want them, or move everything within reach of one thumb.
- **Now playing:** title, artwork, play, pause and skip, and a bar to drag to another moment, for TV apps that share
  them. Tap it for a full page. Where a protected film is black on the phone, the artwork and controls take its place.
- **Inputs:** switch to HDMI or live TV by name.
- **TV care:** see how full the TV is, clear temporary files, close an app that hangs, remove apps, restart the TV.
- **Speak to type:** say what you are looking for, and the words appear in the TV's search box.
- **Floating screen:** leave the app and the TV's picture stays on top of your other apps.
- **Several phones:** pair as many as you like. One at a time has the remote. The others see who has it, can take over,
  and get it by themselves when it is free.
- **Connection check:** says in plain words where the connection breaks and what to do.
- Your TV's apps with their own artwork, a sleep timer, photos of the screen, and sound on the phone.

Now playing, app artwork, the volume ring and taking turns need version 1.3 or newer on the TV too. Dragging the
playback bar and input names need 2.0.

## Set up (once, next to the TV)

1. **Phone:** download `ControlTV.apk` from the [latest release](https://github.com/Arnav-Dugad/control-tv/releases/latest) and install it.
2. **TV:** install **Downloader** from the Play Store. In it, go to `github.com/Arnav-Dugad/control-tv/releases/latest`,
   choose `ControlTV.apk`, and allow the installation. Then open **Control TV** on the TV.
3. **Phone:** open Control TV, tap **Set up**, and scan the code on the TV. Without a camera, tap your TV when it
   appears (both must be on the same Wi-Fi), or type the ID shown on the TV.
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

### Staying connected for years

Android normally withdraws a phone's permission to debug after 7 days without use, and pauses apps nobody opens. Once
your phone has connected, both are switched off on the TV for this app, so it still works after a long holiday. At home
the phone can also find the TV over your Wi-Fi alone, when the internet is down. You need to be near the TV again only if
the TV is reset, its Wi-Fi or router changes (Android then asks once whether to allow debugging on the new network), or
you get a new phone or reinstall the app.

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

After the first connection, the phone gives the TV app two permissions: changing secure settings, used only to keep
Wireless debugging available, and installing its own updates. It also turns off the 7-day expiry of debugging
permissions, for every device the TV has approved, and exempts the TV app from battery limits and from being paused.
Approved phones therefore stay approved until you remove them. The TV app also keeps the TV's processor from sleeping fully
while the screen is off, so that your phone can wake it.

While your phone is connected, it runs a small helper from the TV app as the TV's debugging user. The helper tells your
phone what is playing, how loud the TV is, whether its screen is on, which app is open, what its inputs are called and
what its apps look like. It can also jump to another moment in what is playing. It ends with the connection.

The pointer is a virtual mouse that exists on the TV only while the touchpad is in use. **TV care** runs Android's own
commands on the TV, and asks once more before it removes an app or restarts the TV.

On the phone, the camera is used only to scan the TV's code, and the microphone only while **Speak to type** is open.
Your phone's own speech service, usually Google's, turns the speech into text, and may send it to its servers.
The TV announces itself on your home network, so that paired phones can find it there.
The phone keeps the last picture of each TV and its recent network addresses in the app's private storage, to reconnect
faster. It starts looking for your TV when you open the app.

To cut off a lost phone, open Control TV on the TV and press **Remove** next to it. For good measure, choose
Developer options › **Revoke USB debugging authorisations**.

## What it cannot do

- Netflix, Prime Video and similar apps block copying, so their video is black on the phone. The TV plays
  normally and the remote still works. HDMI inputs and live TV channels may also be black.
- Some TV apps, and Android TV's own Settings, ignore a mouse. Use the direction pad there.
- Taking turns works through the TV app only. Phones that use Tailscale or a home address are not part of it.
- It cannot turn on a TV that has gone fully offline. After a restart, the TV comes back by itself only if it is on Wi-Fi.
- Now playing shows only what a TV app shares with Android. Some share nothing.
- The public relays are free and come without any guarantee. If they are down, only direct connections work.

## Build

    ./gradlew :app:testDebugUnitTest :app:assembleRelease

Add `-Pemulator` to include the emulator's processor types.

Without a release key, the build is signed with your debug key. To use your own, create
`~/.android/control-tv-signing.properties` with `storeFile`, `storePassword` and `keyAlias`.

To publish an update, raise `versionCode` and `versionName` in `app/build.gradle.kts`, build, then:

    cp app/build/outputs/apk/release/app-release.apk ControlTV.apk
    gh release create v2.1 ControlTV.apk --title "Control TV 2.1" --notes "What changed"

The tag must be `v` followed by the `versionName`.

## Credits

[scrcpy](https://github.com/Genymobile/scrcpy) server 5.2 (Apache 2.0, unmodified),
[Kadb](https://github.com/flyfishxu/Kadb) 2.2.0 (Apache 2.0),
[iroh](https://github.com/n0-computer/iroh) 2.0.0 (Apache 2.0 or MIT),
[ZXing](https://github.com/zxing/zxing) core 3.6.0 (Apache 2.0), AndroidX including CameraX (Apache 2.0), [Mona Sans](https://github.com/github/mona-sans) (OFL 1.1).

Made by Arnav.
