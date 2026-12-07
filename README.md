<div align="center">

# xcertplay-c3

**Wired CarPlay on a generic Android 8.1 head unit, built for a 2009/2010 Citroën C3.**

A personal fork of [**shilapi/xcertplay**](https://github.com/shilapi/xcertplay), the open-source CarPlay receiver for Android head units.

![Android 8.1](https://img.shields.io/badge/Android-8.1%20(API%2027)-3ddc84?logo=android&logoColor=white)
![Wired CarPlay](https://img.shields.io/badge/CarPlay-wired%20USB-111?logo=apple&logoColor=white)
![License GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)

</div>

## Why

The car has an aftermarket Android head unit whose bundled app (zlink) only does **wireless** CarPlay, and the wireless link kept dropping. This fork runs CarPlay **over the USB cable** instead. It is noticeably smoother than the wireless connection.

The CarPlay stack itself (AirPlay, iAP2, USB networking, MFi authentication) is the work of [xcertplay](https://github.com/shilapi/xcertplay). This fork adapts it to an older, cheaper head unit and adds an in-car experience on top.

## Screenshots

The app follows the system language. The head unit runs in Portuguese; English strings are included.

| Waiting for the iPhone | Connecting |
|:---:|:---:|
| ![Waiting screen with greeting, clock and a hint to plug in the iPhone](docs/screenshots/waiting.png) | ![Connecting screen showing step 4 of 5 and the list of stages](docs/screenshots/connecting.png) |
| **Retrying after an error** | **Connected** |
| ![Error screen with a retry countdown and Try now, Details and Export log buttons](docs/screenshots/retrying.png) | ![Connected screen saying all set, opening CarPlay](docs/screenshots/connected.png) |

The connection screen stays out of the way: a clock while you wait, five plain-language steps while the iPhone connects, and a friendly retry screen with a one-tap log export when something fails. **Details** still opens xcertplay's full technical handshake view.

## The hardware

| | |
|---|---|
| Car | Citroën C3 2009/2010, 1.4 GLX |
| Head unit | Generic YT9216CJ (firmware D02022HA16), 1024×600 screen |
| SoC | AutoChips AC8227L, ARMv7, 2 GB RAM |
| Android | 8.1 (API 27, although the settings say "10"), kernel 3.18, no root needed |
| Apple MFi coprocessor | Built into the head unit, on `/dev/i2c-3` (address 0x10/0x11) |

> **About MFi:** CarPlay requires Apple's MFi authentication coprocessor. This project talks to the chip that is already on the head unit. It contains no Apple keys or certificates.

## What this fork changes

**Android 8.1 support.** Upstream targets Android 9+. Getting wired CarPlay running on 8.1 needed:

- **USB configuration switch with kernel drivers bound.** The head unit's kernel binds `snd-usb-audio` and `usbhid` to the iPhone's audio configuration, so the switch to the CarPlay configuration failed with `EBUSY`. Android's `releaseInterface()` re-attaches those drivers right away. The fork detaches them with a raw `USBDEVFS_DISCONNECT` through JNI, then selects the configuration and confirms it in sysfs (`UsbKernelDriver`, `UsbConfigurationSwitch`).
- **16 KiB USB transfer limit.** On Android 8.1, `UsbRequest.queue()` rejects buffers over 16 KiB and `bulkTransfer()` silently cuts them to 16 KiB. USBMUX reads and writes are now split to fit.
- **API 28+ calls guarded**, so the app does not crash on launch, and **HEVC offered only when the unit has a hardware decoder**.

**Car-friendly behaviour.**

- **Ambient connection screen** (the screenshots above), designed for glancing at night on a weak GPU.
- **Hands-off reconnects.** Opens CarPlay on boot and reconnects as soon as the iPhone is plugged back in.
- **Head-unit defaults.** Wired mode, and the native I2C MFi chip at `/dev/i2c-3`.
- **No PC in the car.** *Export log* writes the session log, crash traces and logcat to a USB stick.
- **GPS self-test** in the log: satellites, accuracy, time to first fix, and an "antenna probably unplugged" hint.
- **OBD-II (ELM327) support** in *Settings → Car (OBD)*: find and pair the adapter, *Test OBD*, and live engine data. Debug builds include a simulator, so the screens work without a car.

**Tested without a car.** Device tests run on an Android 8.1 emulator against QEMU's `usb-net` device, which reproduces both head-unit failures above. With the old code, the tests fail with the same errors the car logged. See [Testing](#testing).

## Install

1. Build the APK (see below), or download it from Releases once one is published.
2. Copy it to a USB stick and install it on the head unit.
3. Plug in the iPhone. When Android asks which app to open, tick **Use by default** for xcertplay. From then on, CarPlay opens by itself.

## Build

Requirements:

- A JDK to launch Gradle. The build runs on JDK 25 and downloads it if it is missing.
- Android SDK platform 37
- NDK `28.2.13676358`

```sh
./gradlew :mobile:assembleDebug
# → mobile/build/outputs/apk/debug/mobile-debug.apk
```

## Testing

Unit tests run with `./gradlew testDebugUnitTest`.

The device tests run on an API 27 x86 emulator with a virtual USB device attached:

1. Start the emulator with a USB controller, the virtual USB network device and a network behind it:

   ```sh
   emulator -avd <api27-avd> -writable-system \
     -qemu -device piix3-usb-uhci,id=uhci -netdev user,id=un0 -device usb-net,bus=uhci.0,netdev=un0
   ```

2. The stock image lacks the USB host feature. With `adb root && adb remount`, add `/system/etc/permissions/android.hardware.usb.host.xml` declaring `android.hardware.usb.host`, then reboot.
3. Install both APKs from `./gradlew :mobile:assembleDebug :mobile:assembleDebugAndroidTest` and run the tests:

   ```sh
   adb shell am instrument -w -e usbNetwork true \
     com.shilapi.xcertplay.test/com.shilapi.xcertplay.CarPlayMediaServiceLifecycleTest
   ```

   Accept the USB permission dialog the first time.

Debug builds can also force each connection-screen state for screenshots:

```sh
adb shell am start -n com.shilapi.xcertplay/.CarPlayHostActivity --es ambient_preview waiting   # connecting | failed | paused | connected | off
```

## Roadmap

- [x] Wired CarPlay on an Android 8.1 head unit
- [x] Ambient connection screen
- [x] Auto-start on boot, reconnect on replug, USB-stick log export
- [x] GPS self-test
- [x] **OBD-II groundwork**
  - In-app pairing of a Bluetooth ELM327 adapter.
  - A first-contact survey of what the car supports, written to the log.
  - Live engine data, recorded to CSV and included in the log export.
  - Tested against a built-in ELM327 simulator of the C3's K-line ECU.
- [ ] **OBD-II trip logger** with the ELM327 Bluetooth adapter
  - Every trip records distance, duration, average speed, engine temperature and the destination, which comes from CarPlay's route guidance.
  - Feeds the last-trip summary on the waiting screen.
- [ ] **Alerts**
  - Engine temperature rising, before the gauge shows it.
  - Low battery voltage.
  - Check-engine codes, explained in plain Portuguese.
- [ ] **Car data strip beside CarPlay**: a narrow band that CarPlay leaves free, showing live engine data and alerts.
- [ ] **Voice assistant for music.** Ask in natural language ("play that Coldplay song about yellow"). A language model understands the request, and the Spotify Web API plays it on the iPhone through Spotify Connect. Siri can't do this today.
- [ ] **Ethanol or gasoline?** Uses the car's measured consumption on each fuel to say which is cheaper. The car is flex-fuel.
- [ ] **Self-update from GitHub Releases**, so the USB stick is no longer needed.
- [ ] **Car GPS to the iPhone** for better navigation in tunnels and garages, plus **automatic night mode**.

## Credits and license

- **CarPlay stack:** [xcertplay](https://github.com/shilapi/xcertplay) by shilapi, licensed **GPL-3.0**. Its original README is kept in [`docs/upstream/`](docs/upstream/README.md).
- **This fork:** also **GPL-3.0** (see [LICENSE](LICENSE)).
- **Fonts:** [Fraunces](https://github.com/undercasetype/Fraunces) and [Inter](https://github.com/rsms/inter), under the SIL Open Font License 1.1. The license texts are in `common/src/main/assets/licenses/`.

This is a personal hobby project. It is not affiliated with Apple Inc., Stellantis or Citroën. CarPlay and iPhone are trademarks of Apple Inc. Use it at your own risk, and don't fiddle with the screen while driving.
