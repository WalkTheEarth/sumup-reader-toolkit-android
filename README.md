# SumUp Reader Display (Android)

Unofficial Android app that draws text and result icons on a SumUp card reader
you own, over Bluetooth LE.

> **Not affiliated with SumUp. Visual only — this app never takes, authorises or
> records a payment.** See [docs/SAFETY.md](docs/SAFETY.md).

## Features

* Scans for SumUp Air, Solo and Pin+ readers by their advertised service UUIDs.
* Connects, wakes, pairs and sends `get_device_info` like the official app.
* **Show text** — Air-family `display_text` (0x010B).
* **Approved / Declined** — `result_display` (0x010A).
* **Demo payment** — realistic visual simulation: `TAP OR INSERT £5`, a
  three-second pause, then the approved screen. No transaction exists.
* Live log pane.

**Hardware-verified** on a SumUp Air Pin (firmware 7.30): the reader displayed
`HELLO SUMUP` via `display_text` and `Payment approved` via `result_display`.
The approved/declined commands only draw on the screen; no payment exists.

The app is intentionally small: one activity, platform widgets, no AndroidX or
third-party dependencies beyond the platform BLE APIs.

## Build

Requirements: JDK 17+, Android SDK platform 36, Gradle wrapper included.

```bash
ANDROID_HOME=/path/to/Android/Sdk ./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. Install it with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Compiled with AGP 8.13.2, Gradle 8.14.3, `compileSdk 36`, `minSdk 26`,
`targetSdk 36`.

Protocol self-check (plain JDK, no Android needed):

```bash
javac -d /tmp/ptest \
  app/src/main/java/io/github/sumupreader/toolkit/Protocol.java \
  tools/ProtocolSelfTest.java
java -cp /tmp/ptest io.github.sumupreader.toolkit.ProtocolSelfTest
```

## Use

1. Open the app and grant **Nearby devices** permission (Android 12+) or
   location permission (older Android).
2. Tap **Scan for readers** and wait up to eight seconds.
3. Tap a reader in the list. The app connects, wakes it and requests pairing if
   needed.
4. When the status says **Ready**, type text and tap **Show text**, or use
   **Approved screen**, **Declined screen** or **Demo payment**.

Keep the app open while the screen should stay visible; disconnecting can blank
or reset the display.

## Pairing

The reader requires a BLE bond. The passkey is the **last three digits of the
reader's serial number** — the SumUp app asks for this during setup (for
`SumUp 123`, enter `123`). The easiest path is to pair the reader in the SumUp
app first; this app then reuses the phone's existing OS bond. If the reader is
still bonded to another phone, pairing fails; reset its Bluetooth link:

1. Unplug the reader and switch it off.
2. Hold the power button until the screen shows **“Release…”**.
3. Release promptly and wait for the **beep**.
4. Scan and connect again.

You may need to pair the reader with the official SumUp app again afterwards.

## Limitations

* Air `display_text` is a single short message. The Air display accepts about
  19 bytes; longer text returns `0xFFF6` (`NO_SPACE_LCD`). The `£` glyph works.
  `TAP OR INSERT £5` fits; `TAP OR INSERT £EXAMPLE` does not.
* There is no bitmap/image command in the reader's known protocol, and the Air
  rejects the Solo-only positioned layout (`0xFFF6`). Text and built-in result
  icons only; no arbitrary images.
* The Solo multi-line layout (0x0117) is not exposed in the app.
* `display_text` on Pin+ is unverified.
* A reader that is bonded to a phone may prefer that single bond; pair the
  reader on the phone you are using.
* No payments, protected session, refunds or printing.
* Firmware updates may change the protocol.

## Documentation set

* [docs/PROTOCOL.md](docs/PROTOCOL.md) — BLE profiles, frames, commands
* [docs/SAFETY.md](docs/SAFETY.md) — legal and safety notice
* [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) — pairing, blank screens
* [docs/REVERSE-ENGINEERING.md](docs/REVERSE-ENGINEERING.md) — evidence ledger

The Python repository (`sumup-reader-toolkit`) ships the same documentation set.

## License

MIT. See [LICENSE](LICENSE).
