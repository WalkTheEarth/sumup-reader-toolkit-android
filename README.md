# SumUp Reader Display (Android)

Unofficial Android app that draws text and result screens on a SumUp card
reader you own, over Bluetooth LE, and reports the reader's own status.

> **Not affiliated with SumUp. Visual only — this app never takes, authorises or
> records a payment.** See [docs/SAFETY.md](docs/SAFETY.md).

## Features

* Scans for SumUp Air, Solo and Pin+ readers by their advertised service UUIDs.
* Connects, wakes, pairs and sends `get_device_info` like the official app.
* **Reader panel** — battery, application firmware, Bluetooth firmware, serial
  number, part number, with a refresh button.
* **Show text** — Air-family `display_text` (0x010B), with a live byte counter.
* **Keep on screen** — sends timeout `0` instead of 8 seconds; the message stays
  until it is replaced or the reader sleeps.
* **Approved / Declined** — `result_display` (0x010A).
* **Simulated payment** — shows `TAP OR INSERT <amount>`, waits three seconds,
  then draws the approved screen. No transaction exists.
* **Card status** — read-only `card_status` (0x0104): no card / card present /
  chip / magstripe / muted. It never reads card data.
* Live activity log with raw frames.

**Hardware-verified** on a SumUp Air Pin (Bluetooth firmware 7.30,
application firmware 2.0.0.7):

* `HELLO SUMUP` rendered via `display_text`, and stayed on screen with timeout 0.
* `Payment approved` and `Payment declined` rendered via `result_display`.
* `get_device_info` returned battery, software, Bluetooth firmware, serial and
  part number.
* `card_status` returned a clean "no card" reply while idle.
* `echo` (0x01FE) was rejected with `0xFFAB`, `enter_tip` (0x011D) with
  `0xFFFA`, and `terminate_transaction` (0x9001) with `0xFFFA` while idle, so
  those commands are not exposed in the UI.

The app is intentionally small: one activity, platform widgets, no AndroidX or
third-party dependencies.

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
  app/src/main/java/io/github/sumupreader/toolkit/ReaderInfo.java \
  app/src/main/java/io/github/sumupreader/toolkit/CardStatus.java \
  tools/ProtocolSelfTest.java
java -cp /tmp/ptest io.github.sumupreader.toolkit.ProtocolSelfTest
```

## Use

1. Open the app and grant **Nearby devices** permission (Android 12+) or
   location permission (older Android).
2. Tap **Scan for readers** and wait up to eight seconds.
3. Tap a reader in the list. The app connects, wakes it, requests pairing if
   needed, then loads the reader panel and card status.
4. Type text or choose a preset, then tap **Show text**. The counter warns above
   the Air's practical 19-byte display limit. Turn on **Keep on screen** for a
   persistent message.
5. **Approved**, **Declined**, or **Simulate** draw a result screen. The
   reader's display returns to idle after the result timeout.
6. **Check card** refreshes the read-only card-status line.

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
  screens only; no arbitrary images.
* The contactless “TAP OR INSERT” artwork is drawn inside an encrypted
  protected transaction session. Plaintext `card_wait`, `prompt_text`,
  `unprotected_prompt` and `launch_transaction` are rejected by the Air.
* `echo`, `enter_tip` and an idle `terminate_transaction` are rejected on the
  tested Air Pin, so they are not wired to buttons. They may behave differently
  during a protected transaction.
* The Solo multi-line layout (0x0117) is not exposed in the app.
* `display_text` on Pin+ is unverified.
* No payments, protected-session entry, refunds, firmware updates or printing.
* Firmware updates may change the protocol.

## Documentation set

* [docs/PROTOCOL.md](docs/PROTOCOL.md) — BLE profiles, frames, commands
* [docs/SAFETY.md](docs/SAFETY.md) — legal and safety notice
* [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) — pairing, blank screens
* [docs/REVERSE-ENGINEERING.md](docs/REVERSE-ENGINEERING.md) — evidence ledger

The Python repository (`sumup-reader-toolkit`) ships the same documentation set.

## License

MIT. See [LICENSE](LICENSE).
