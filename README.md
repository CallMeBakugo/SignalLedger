<img src="docs/launcher.png" alt="Signal Ledger Android launcher icon" width="104" height="104">

# Signal Ledger

Signal Ledger turns a phone’s Bluetooth, Wi-Fi, cellular and satellite observations into a survey you can revisit. The Bluetooth timeline shows when an address appeared, went quiet or changed its advertisement. Tap an event to see the evidence and its recent signal strength.

Requires Android 12 or newer. Download the signed APK from [GitHub Releases](https://github.com/CallMeBakugo/SignalLedger/releases/latest), or paste `https://github.com/CallMeBakugo/SignalLedger` into **Add App** in Obtainium to receive updates.

## Start a survey

1. Open the dashboard, grant the radio permissions for the measurements you want, and open **Bluetooth timeline**. A survey indoors is enough to start seeing nearby advertisements.
2. Under **Sessions**, name and save a summary. Repeat in another room or on another day to compare the identifiers the phone observed. Bluetooth addresses can rotate between readings.
3. For longer surveys, choose [Background watch](#background-watch) for opt-in Bluetooth alerts or [Wardriving](#wardriving) to record Wi-Fi observations. You can review the trip on an offline map and exclude areas before sharing.

## Reading the timeline

| Event | What the phone observed |
| --- | --- |
| First seen | First report from an address in the current baseline. Bluetooth devices can rotate addresses. |
| Went quiet | At least 30 seconds elapsed without a report from that address while other traffic continued. |
| Heard again | The same address appeared after at least 30 seconds of silence during continued scanning. |
| Advertisement changed | Two consecutive reports agreed on a new advertised name, manufacturer ID list, or service list. The event includes the previous and new values. |
| Signal shifted | Three observations in separate one-second buckets were all at least 12 dB above or below the reference. The event reports the old reference and the new median. |
| Repeated advertisement | At least five addresses reported identical advertisement bytes in ten seconds. The event lists sample addresses and the observed count. Common beacon configurations or address rotation can also explain this. Each payload has a one-minute alert cooldown. |

The graph shows up to 60 sampled readings per address. The journal keeps up to 240 events, 256 recent addresses, and 256 repeat-detection windows in memory. It starts a fresh baseline after a scanning interruption or a 30-second gap in all observations. **Clear** erases the journal and starts over. Stopping the monitoring service ends the session. Under **Sessions**, give the current survey a name and tap **Save session**. A saved summary contains manufacturer IDs, service identifiers, received report counts and repeated-advertisement event counts. The live timeline, device names, addresses and signal traces stay in memory. Choose a saved baseline and a second session to see which fields appeared or disappeared. Clear the live timeline between surveys for independent counts. Up to 20 summaries can be saved, each with up to 512 distinct identifiers per field.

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

## Background watch

Open **Background watch** on the dashboard, select **Smart glasses**, **Device patterns**, or both, and tap **Start watch**. An Android foreground service keeps one Bluetooth scan running after you leave the app. While the app is in the background, watch mode uses balanced Bluetooth scanning and pauses the Wi-Fi, cellular and satellite surveys. Android requires Bluetooth, Location, precise location access, Nearby devices and enabled notifications for this mode. Stop the watch in the app to return to the regular survey, or use **Stop monitoring** in the ongoing notification to close the monitor.

Glasses alerts use the corroborated Ray-Ban and Oakley Meta rules above. Device patterns consider unpaired BLE addresses and distinguish three observations:

| Alert | Evidence needed |
| --- | --- |
| Device stayed nearby | At least 45 minutes, with observations in 24 or more minute-spaced samples and no gap longer than five minutes. A device in the same room can qualify. |
| Device seen travelling with you | At least 20 minutes with 12 or more minute-spaced samples, no gap longer than five minutes, and three fresh phone locations. Every pair must be at least 200 metres apart after accounting for location uncertainty. |
| Device returned repeatedly | Three encounters within 24 hours, each spanning at least a minute, with a gap of at least 30 minutes between encounters. |

Blocking ongoing notifications stops both the watch and trip recording. Blocking just the watch alerts stops the watch and leaves trip recording available.

The ongoing notification opens the watch. Alert entries show the evidence and a local device label. Pattern alerts include the times used for a duration, return or travel finding. An alert can mute its address until a recording trip ends, until the watch stops, or until you unmute it. The muted-address list lets you restore alerts for individual entries even after clearing history. Up to 100 alerts are kept in private storage. Entries older than seven days are pruned on opening the monitor and while it runs. Alert evidence can include the advertised eyewear name. A locally salted identifier lets the app recognise a muted address. Location fixes, routes and raw Bluetooth addresses are never written to watch history. Stop or process loss resets the in-memory pattern baseline. The watch remembers its enabled modes across regular app launches. After a reboot, open the app to resume.

These are observations of advertising addresses. A shared commute can qualify. Address rotation, a silent device, denied permissions, or Android background limits can hide encounters. Android 12 screen-off matching covers service UUIDs and selected manufacturer records. Android 13 and newer also match common advertisement field types. This mode cannot establish someone's intent, detect recording, or guarantee detection of a particular tracker model. Nearby Glasses and AirGuard inspired the workflows. [Nearby Glasses](https://github.com/yjeanrenaud/yj_nearbyglasses) · [AirGuard](https://github.com/seemoo-lab/AirGuard)

## Wardriving

Open **Wardriving** on the dashboard. To exclude home, tap **Set home exclusion**, enter the centre or use a current fix, and save a radius (50–10,000 metres). Changes apply to future trips. Start a trip to record Wi-Fi observations in private storage. You can lock the phone and stop the trip from its notification. Each completed batch survives process loss. Open the app to start a new trip after an interruption.

The recorder pairs each observed BSSID with a location fix no more than five seconds from the scan. Both must come from the current trip. It rejects stale observations, fixes with more than 50 metres of reported uncertainty and duplicate observations from Android's cache. The exclusion check accounts for fix accuracy and a margin for movement. Android's scan throttling and indoor GPS reception can leave gaps.

While recording, **Recording health** shows scan age, location accuracy, time since the last save and counts of discarded observations. The ongoing notification shows elapsed time since the last save. Tap it to reopen Wardriving, or use **Stop trip** to finish recording.

Open **Review & share** on a completed trip. The offline map plots the phone’s observation locations and shows how many observations and unique access points are selected. Keep or exclude a time interval, or tap to exclude observations around a point. Tap **Save reviewed copy** to keep a selection with its own export and upload receipts. The original stays available.

Use **Export CSV** to export its WiGLE 1.6 CSV using the Android file picker, or select WiGLE or Wardrift to upload it. Exports and uploads use random filenames and include the recorded network names, addresses, radio measurements, times, and phone coordinates. Enter the destination's API credentials and confirm the selected trip. Credentials last for that request. The two destinations have independent receipts. If an outcome is unknown, check your account before retrying. Deleting a trip removes the local copy. Bluetooth watch history and LAN scans are separate. [WiGLE format](https://api.wigle.net/csvFormat.html) · [WiGLE API](https://api.wigle.net/swagger) · [Wardrift integration](https://github.com/justcallmekoko/ESP32Marauder/pull/1634)

## Network tools

Open **Network tools** on the dashboard. **Survey** runs the existing local TCP, mDNS and UPnP discovery once. **Changes** compares the latest survey with the preceding scan or a named scan saved using **Pin latest scan**, showing addresses newly seen or missing, hostname changes, and ports that gained or lost reachability. A missed response can also mean a sleeping device or a timeout. The scan covers its fixed common TCP ports on IPv4 prefixes /22 through /30. The live mDNS browser remains available outside those prefixes.

Choose **Mark familiar** to label an observed IP and hostname on this network. DHCP can reassign an address, and an address without a hostname has only its IP for identification. Survey data stays in app-private storage. A Wi-Fi profile is keyed by the access point, IPv4 subnet and gateway. Roaming to another access point can create another profile. Each profile keeps two recent scans. A pinned baseline persists across later scans. The app retains pinned profiles plus up to 16 recent unpinned profiles during routine scans. Ethernet and Wi-Fi with a hidden access-point identifier keep comparisons in memory while the screen is open. Stopping a scan preserves the previous baseline. Clear an individual profile under **Changes** or clear all profiles in **Settings → Network history**.

**Diagnostics** includes three-packet ping, forward and reverse DNS, a single TCP service check, Wake-on-LAN and a quick transfer-speed test. Tap **Diagnostics** on a saved address to use it as the target. Wake-on-LAN sends a magic packet to the local subnet after you enter a device MAC. A successful send means the packet left the app. The speed test explicitly contacts Cloudflare and transfers 4 MiB down and 1 MiB up, including request setup time in each measurement. It runs only when started. [Cloudflare speed test endpoints](https://github.com/cloudflare/speedtest)

## Device tools

The dashboard includes Spectre’s Wi-Fi, cellular, GNSS, and Bluetooth views. The Bluetooth device details include a GATT inspector for connecting to a selected peripheral and reading or writing characteristics it exposes. The Bluetooth list includes the iBeacon transmitter on supported hardware. The connected Wi-Fi access point exposes the local-network survey. Android permissions, radio hardware, network configuration, and the peripheral determine which measurements and operations are available.

To check two phones, open **Bluetooth timeline → Listen for test beacon** on the receiver. On the sender, expand **Bluetooth**, open **Broadcast a BLE beacon**, leave the default UUID selected, and tap **Broadcast**. The receiver shows a confirmation inside the timeline when it hears the marker during its one-minute check. Tap **Stop** on the sender when done. Closing the beacon panel or leaving the app also stops the broadcast.

## GATT access checks and firmware snapshots

Open **Bluetooth**, expand your connectable peripheral, and tap **GATT access checks**. This view discovers the service table without reading characteristic values. Select a readable characteristic, choose **Pairing expected** or **Public read expected**, then tap **Run one read**. Android may start pairing. The result shows the GATT status, observed bond transitions and any system pairing request seen during that read. A successful read with no observed bond merits review if you expected pairing. Bond state alone cannot establish whether the link was encrypted. Timeouts, connection loss and transport failures are inconclusive.

Choose **Save firmware snapshot**, enter a device label and firmware version, then repeat after updating your peripheral. Use the same device label for both captures. Open **Saved firmware snapshots** from the check screen or **Bluetooth timeline → Sessions**. Choose **Use as before** on one snapshot and **Compare** on another to see changes in services, characteristic properties and the latest manual read check for each characteristic. Repeated UUIDs are compared in aggregate where individual instances are ambiguous. Android may cache a peripheral’s service table. The comparison reflects what Android reported during each discovery.

Up to 40 snapshots are stored on the phone until deleted. Each contains user-entered labels, service and characteristic identifiers, properties and read outcomes. Characteristic values, Bluetooth addresses and pairing credentials are omitted.

## Build

Use JDK 21 and an Android SDK with platform 37.0. Set `ANDROID_HOME` to the SDK directory, then run:

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is under `app/build/outputs/apk/debug/`. The release package is `org.callmebakugo.signalledger`. The debug build adds `.debug`. To build a release for signing with your own Android key, run `./gradlew :app:assembleRelease` and sign its unsigned APK with Android SDK `apksigner`.

## Attribution

Signal Ledger is a modified version of Spectre by Thomas Giudici and contributors, based on upstream commit `919e402fa09633d1c27a4f6e6c4c3472d292c49b`. Signal Ledger adds the Bluetooth timeline, session comparisons, background watch, Wi-Fi trip recording and review, and local-network change history. Both projects use GPL-3.0-only. The upstream source namespace is retained. [Upstream revision](https://github.com/thomasbuilds/Spectre/tree/919e402fa09633d1c27a4f6e6c4c3472d292c49b) · [License](LICENSE)
