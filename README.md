# Signal Ledger

Signal Ledger is an Android 12+ wireless survey app. Open **Bluetooth timeline** at the top of the dashboard to see what changed during the current monitoring session. Tap an event for its evidence and the recent signal-strength graph for that address.

## Reading the timeline

| Event | What the phone observed |
| --- | --- |
| First seen | First report from an address in the current baseline. Bluetooth devices can rotate addresses. |
| Went quiet | At least 30 seconds elapsed without a report from that address while other traffic continued. |
| Heard again | The same address appeared after at least 30 seconds of silence during continued scanning. |
| Advertisement changed | Two consecutive reports agreed on a new advertised name, manufacturer ID list, or service list. The event includes the previous and new values. |
| Signal shifted | Three observations in separate one-second buckets were all at least 12 dB above or below the reference. The event reports the old reference and the new median. |
| Repeated advertisement | At least five addresses reported identical advertisement bytes in ten seconds. The event lists sample addresses and the observed count. Common beacon configurations or address rotation can also explain this. Each payload has a one-minute alert cooldown. |

The graph shows up to 60 sampled readings per address. The journal keeps up to 240 events, 256 recent addresses, and 256 repeat-detection windows in memory. It starts a fresh baseline after a scanning interruption or a 30-second gap in all observations. **Clear** erases the journal and starts over. Stopping the monitoring service ends the session. The journal has no disk storage or upload feature.

## Smart glasses

Open **Bluetooth timeline → Glasses** during a survey. Each possible sighting shows the matching fields, first and latest report times, number of matching reports, and recent signal strength. Repeated reports from one address update its row. A rotating address or a gap in scan coverage can start another sighting. Everything stays in the current in-memory journal.

The initial rules cover Ray-Ban and Oakley Meta. Signal Ledger compares the name, manufacturer IDs, and service UUIDs in each individual Android scan record. A manufacturer ID alone stays in the ordinary Bluetooth details. A Quest or Oculus name excludes the record.

| Observed fields | Result |
| --- | --- |
| Ray-Ban or Oakley Meta name prefix alone | Timeline entry with the advertised name as evidence |
| Meta company ID 0x01AB and service 0xFD5F | Timeline entry for an ambiguous combination reported on physical Ray-Ban Meta glasses |
| Luxottica company ID 0x0D53 and service 0xFD5F | Timeline entry eligible for an optional notification |
| Eyewear name prefix plus a recognized Meta or Luxottica company ID or service 0xFD5F | Timeline entry eligible for an optional notification |

**Notify on new matches this session** starts off. It applies to newly corroborated sightings and limits alerts to one per sighting and one per minute across the session. Stopping the monitor ends the opt-in. The matcher uses the running survey and needs no additional Bluetooth permissions.

These rules are heuristics. Other devices can advertise the same fields, and glasses can go quiet while worn. A match gives no information about recording. Release testing used synthetic advertisements. The published real-device observation and the Luxottica rule come from independent sources. [Ray-Ban hardware observation](https://github.com/colonelpanichacks/oui-spy-unified-blue/issues/38) · [OUI Spy detector rules](https://github.com/colonelpanichacks/ouispy-detector)

## Device tools

The dashboard includes Spectre’s Wi-Fi, cellular, GNSS, and Bluetooth views. The Bluetooth device details include a GATT inspector for connecting to a selected peripheral and reading or writing characteristics it exposes. The Bluetooth list includes the iBeacon transmitter on supported hardware. The connected Wi-Fi access point exposes the local-network survey. Android permissions, radio hardware, network configuration, and the peripheral determine which measurements and operations are available.

To check two phones, open **Bluetooth timeline → Listen for test beacon** on the receiver. On the sender, expand **Bluetooth**, open **Broadcast a BLE beacon**, leave the default UUID selected, and tap **Broadcast**. The receiver shows a confirmation inside the timeline when it hears the marker during its one-minute check. Tap **Stop** on the sender when done.

## Build

Use JDK 21 and an Android SDK with platform 37.0. Set `ANDROID_HOME` to the SDK directory, then run:

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is under `app/build/outputs/apk/debug/`. The release package is `org.callmebakugo.signalledger`. The debug build adds `.debug`. To build a release for signing with your own Android key, run `./gradlew :app:assembleRelease` and sign its unsigned APK with Android SDK `apksigner`.

## Attribution

Signal Ledger is a modified version of Spectre by Thomas Giudici and contributors, based on upstream commit `919e402fa09633d1c27a4f6e6c4c3472d292c49b`. Signal Ledger adds the traffic journal, signal history, evidence filters and two-device beacon check. Both projects use GPL-3.0-only. The upstream source namespace is retained. [Upstream revision](https://github.com/thomasbuilds/Spectre/tree/919e402fa09633d1c27a4f6e6c4c3472d292c49b) · [License](LICENSE)
