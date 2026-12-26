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

### Car screens (OBD)

| Início | Live engine data |
|:---:|:---:|
| ![Início with the clock, the estimated range, a pending reminder and the last trip with its trace, distance, consumption and cost](docs/screenshots/dash-home.png) | ![Diagnóstico, Motor ao vivo: nine cards with engine temperature, rpm, voltage, load, manifold pressure, intake air, fuel trims, ignition advance and throttle, each with a 5-minute sparkline](docs/screenshots/dash-live.png) |
| **One reading over time** | **Trouble codes** |
| ![Live chart of the short and long fuel trims over the last 5 minutes, with 1, 5 and 20 minute buttons and the minimum, maximum and average](docs/screenshots/dash-live-chart.png) | ![Codes screen with P0302 confirmed and P0171 pending, likely causes for the C3 1.4, the freeze frame, the ECU self-tests and a Para o mecânico button](docs/screenshots/dash-codes.png) |
| **Strip beside CarPlay** | **Overheating alert** |
| ![The Essencial strip on the driver's side: engine normal at 90 °C, battery 14.1 V charging, range about 230 km, Siri and Marcar buttons, next to the CarPlay area](docs/screenshots/dash-strip.png) | ![Atenção card over CarPlay: the engine is heating up, 111 °C with its trend, advice to turn the A/C off and to stop above 115 °C](docs/screenshots/dash-alert.png) |
| **Consumption history** | **Ethanol or gasoline?** |
| ![Histórico, Consumo: km/L per full tank, gasoline against ethanol, month by month, with ethanol worth it up to R$ 4.44](docs/screenshots/dash-history.png) | ![At a fuel station: ethanol pays off up to R$ 4.44 with gasoline at R$ 6.29, from this car's own measured consumption](docs/screenshots/dash-refuel.png) |

Sample data from a debug build on the Android 8.1 emulator. The gray **CARPLAY** box stands for the iPhone's video.

### Connection screen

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
- **Car panel** from the car icon in the CarPlay dock: engine temperature, battery and charging, live consumption, the estimated tank, the trip, and *ethanol or gasoline?*.
- **Spoken alerts** for an overheating engine, a radiator fan that doesn't switch on, battery and alternator trouble, and the check-engine lamp.
- **Wheel speed to the iPhone** from OBD, so Maps and Waze keep moving in tunnels and garages.
- **USB stick sync.** Plugging the stick in saves the log and the car data, and offers to install a new build found on it.
- **Automatic night mode** at sunset, from the head unit's GPS.
- **Car screens** (design "C · Ambiente"):
  - **Início:** the clock, the range estimate, the last trip with its GPS trace and the pending item.
  - **Trip summary.**
  - **Histórico:** trips, consumption with ethanol × gasoline from the car's own tanks, and spending by month.
  - **Diagnóstico:** codes with likely causes for the C3 1.4, the ECU self-tests, the freeze frame, clearing codes behind a checklist, the live engine view and the engine computer's identification. *Motor ao vivo* charts each reading over the last 1, 5 or 20 minutes.
  - **Ajustes:** pairing the adapter, the GPS test, alert limits, the car and maintenance, updates from the stick, data and backup, and the time zone.
  - **Abastecer:** the break-even calculator at the pump, "Abasteceu?" when the car stopped at a fuel station (an offline OpenStreetMap list), the keypad form and the verdict.
  - **Alerts:** banners while moving, cards when parked, and a full screen for a critical alert while parked. Critical alerts are spoken again every 2 minutes.
- **Strip beside CarPlay:** 200 px on the driver's side; CarPlay keeps 824 px through its safe area.
  - Modes: Essencial, Economia (with the estimated gear), Viagem and Diagnóstico.
  - A warning takes the strip over.
  - Siri and *Marcar*, which saves the last readings to the stick.
  - Swipe it toward the screen edge to hide it (CarPlay goes full screen at once), and in from that edge to bring it back. Swipe it toward CarPlay to open Início over the phone's screen.
  - It can be turned off in *Tela e vídeo*; then the strip's area isn't declared to the iPhone at all.
- **Trip tracks and place names**, daily backups of the car data, and the app's own time zone from GPS (the head unit is set to China time).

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

and each car screen with sample data, or the app against a simulated C3 engine computer:

```sh
adb shell am start -n com.shilapi.xcertplay/.CarPlayHostActivity --es dash_preview diag.live    # `list` logs every name
adb shell am start -n com.shilapi.xcertplay/.CarPlayHostActivity --es obd_adapter sim:C3_KWP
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
- [x] **Trips, fuel and maintenance**
  - Trip logger: distance, time, idle time, consumption and cost.
  - Refuel log with a virtual tank, because the C3 doesn't report its fuel level. Full tank to full tank refuels calibrate the consumption estimate.
  - Ethanol or gasoline? from the car's own measured consumption on each fuel.
  - Odometer and service reminders.
- [x] **Alerts**: engine temperature, radiator fan, battery at cranking, alternator, check-engine codes, low fuel.
- [x] **Wheel speed to the iPhone** and **automatic night mode**
- [x] **USB stick sync and update offer.** The head unit has no root, so the system installer still asks to confirm.
- [ ] **Refine against real drives**: thresholds, the fuel model and the fan temperature, from the recordings.
- [x] **Car screens and the strip beside CarPlay** (to confirm in the car: the iPhone honouring the strip's safe area, Siri from the strip, the gear estimate).
- [ ] **Self-update from GitHub Releases**, so the USB stick is no longer needed.
- [ ] **Suspect fuel alert ("gasolina batizada")**
  - After each refuel, compare the engine with its own history on the same fuel. The signals:
    - fuel trims;
    - ignition advance at the same rpm and load (knock retard);
    - misfire codes and a rough idle;
    - the tank's measured km/L.
  - When they drift, raise an Atenção alert naming the station, suggesting to keep the receipt.
  - Evidence, not proof. It needs 5 to 10 refuels to learn what is normal.
  - Extra ethanol in gasoline barely shows on a flex engine, which adapts to it; it only costs consumption.
- [ ] **On-device anomaly detection**: learn what is normal for this car, and say when it stops being normal.
  - **The model:** a small model that runs on the head unit, offline, at the OBD rate (about 1 reading per second per sensor). It learns online from the car's own data. Each signal is predicted from the operating point:
    - coolant from load, speed and intake air;
    - manifold pressure from rpm and throttle;
    - fuel trims, ignition advance, battery voltage under load and lambda switching from their operating bins.
  - **Detection:** it scores deviations with robust statistics, and only a sustained deviation counts, not a spike.
  - **Alerts:** an Info or Atenção alert that names the signal and compares it to normal ("o motor esquenta mais rápido que o normal nesta carga"). Critical alerts stay rule-based.
  - **History:** a "Comportamento" view in Diagnóstico.
  - **Later:** a tiny autoencoder or isolation forest trained on the PC from the stick's recordings, shipped in the APK (TFLite) and compared with the online model.
  - **Limits:** it needs a few weeks of driving to learn, before which it stays quiet. It is also the base for the suspect fuel alert.
- [ ] **Read the body computer (BSI).**
  - The C3's standard OBD has no fuel level, so the app keeps a virtual tank and asks for the odometer. The BSI knows the real fuel level, the odometer, the outside temperature and maybe the oil warning.
  - It speaks a PSA protocol, possibly on the same OBD socket. Start with a read-only identification, like the engine computer's, to see who answers.
- [ ] **iPhone companion page over the hotspot.**
  - With the head unit on the iPhone's hotspot, a small web server on it lets Safari browse the history, edit refuels, name places and export to a spreadsheet. Typing belongs on the iPhone.
  - An iOS Shortcut can log a refuel by voice ("E aí Siri, abasteci 40 litros a 5,89").
- [ ] **Car health trends (predictive maintenance)**, from data the app already collects:
  - battery: the cranking voltage dip, month by month, warns weeks before the battery dies;
  - thermostat: a slower warm-up at the same outside temperature suggests it is stuck open;
  - catalyst and lambda: compare the probes before and after the catalyst;
  - oil: the change interval also counts cold starts and short trips (severe use), not only km.
- [ ] **Tyre pressure in the strip**, from cheap Bluetooth LE valve-cap sensors, if the head unit's Bluetooth supports LE. It shows the 4 tyres and warns of a slow puncture.
- [ ] **Live economy coach**
  - A shift indicator in the strip, from the estimated gear and the rpm.
  - A comparison of routes between the same places (Casa → Trabalho), by cost and by time of day.
- [ ] **Next maneuver in the strip**: declare a route-guidance display to the iPhone, so Apple Maps sends the next turn and the arrival time. It changes what the iPhone checks at connection, so it would be an experimental option, off by default.
- [ ] **"Seu ano no C3"**: a yearly recap with the km driven, fuel spending, the best km/L, the longest trip and the savings from ethanol.
- [ ] **Experimental: listen to the engine.** Use the head unit's microphone to compare the idle sound with its normal: a squealing belt, a misfiring cylinder. Research.
- [ ] **Radiator fan test (stage 1 and 2)**: not possible over OBD. The engine computer (K-line address 0x10) refuses every identification request in its OBD session (KWP `1A`/`21` → `7F 11`, read on 2026-12-09), so its actuator commands can't be looked up. A workshop scanner with PSA actuator tests can do it. The app keeps checking stage 1 indirectly, from the temperature at which the fan cuts in.

## Credits and license

- **CarPlay stack:** [xcertplay](https://github.com/shilapi/xcertplay) by shilapi, licensed **GPL-3.0**. Its original README is kept in [`docs/upstream/`](docs/upstream/README.md).
- **This fork:** also **GPL-3.0** (see [LICENSE](LICENSE)).
- **Fuel stations:** positions from © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, under the [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/). The extract in `common/src/main/assets/fuel_stations_br.tsv.gz` is offered under the same terms; see `common/src/main/assets/licenses/OpenStreetMap-ODbL.txt`.
- **Fonts:** [Fraunces](https://github.com/undercasetype/Fraunces) and [Inter](https://github.com/rsms/inter), under the SIL Open Font License 1.1. The license texts are in `common/src/main/assets/licenses/`.

This is a personal hobby project. It is not affiliated with Apple Inc., Stellantis or Citroën. CarPlay and iPhone are trademarks of Apple Inc. Use it at your own risk, and don't fiddle with the screen while driving.
