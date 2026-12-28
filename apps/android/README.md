# Wi-Fi Analyzer for Android

The app starts on the Wi-Fi map in **Continuous** mode. Map nearby signal levels and estimate this
phone’s position without camera access. **Speed tests**, **Devices** and
optional camera tools are available from the same screen.
Java, Android 8+, SDK 35, JDK 17, Gradle 8.11.1 and Android Gradle Plugin 8.9.2.

## Install

Open the Android workflow for the desired commit on GitHub, download
`wifi-survey-debug-apk`, unzip it and open `app-debug.apk` on your Android phone.
Only install a build you trust. Builds signed with different debug keys cannot
update one another. Export your results before uninstalling. Removing the app also deletes
private settings, maps and saved clients.

To build from source run the following from the repository root.

```bash
cd apps/android
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open this directory in Android Studio or use the pinned Gradle version above.
No wrapper is included. This is a development APK.

## Walk the property

1. Enable Wi-Fi and system Location. Grant precise location for Wi-Fi
   when prompted. Pick a floor and mark your start in metres. The main
   modem can be (0, 0). Tap **Start walk**.
2. Walk straight at a steady pace with the map open. At each turn or
   equipment stop, tap your position on the grid or enter X and Y. This
   pauses capture. Tap **Save leg** to continue from there.
3. At the final stop, mark your position and tap **Finish walk**.
   Repeat along a different path for two-dimensional coverage. Choose
   a radio layer to see how reception changes from the modem to the
   Wavlink and into each apartment. Use **Speed tests** separately.
4. Leaving the map pauses the unfinished leg. When back, mark where you
   stopped or tap **Discard leg**. Only confirmed legs survive process
   termination. Each floor has space for 1,500 radio readings.

The graph checks the latest connected signal once a second. Android
may return the same value repeatedly. Recording keeps the first reading
and changes. It requests nearby scans every 35 s and listens for other
fresh results. Positions between your marks are estimated from steps
or elapsed time. Turns, pauses and delayed radio updates introduce error.

## Locate this phone with fixed Wi-Fi references

1. Enable Wi-Fi and system Location. Grant precise location for Wi-Fi
   scanning when prompted. Choose **Snapshot** on your floor. Tap a
   position on the grid or enter X and Y in metres, then **Scan here**.
2. Walk to another known location, set its position, and scan again. For
   phone location use at least three spots 1 m or more apart with at least
   three common radios. For a useful heatmap cover the area in both axes.
3. Move with the same phone and tap **Locate phone**. A gold marker shows
   the nearest matching saved spot. An ambiguous scan leaves the marker off.
   Neither queries nor walking estimates become reference spots. **Repeat
   every 35 s** is selected by default. Android may throttle scans.
4. Choose **Resume mapping** or tap a new survey point after a single fix.
   Use **Stop locating** to end repeated scans. Change floors via the map
   name. On the next launch the app prefers the last Wi-Fi floor.

This estimates the scanning phone's position. It cannot locate someone
without the phone or reveal walls from signal strength. The camera tools
remain separate. See the [method and synthetic example](../../docs/methods.rst).

## Try a speed comparison

1. Enable Wi-Fi and Location, turn off VPN and allow precise location while
   using the app. No GPS coordinates are collected.
2. Open **Speed tests**, connect to the primary router and tap **Test Main modem**.
   Three HTTPS downloads give a median. Uncheck **3 runs** for one test.
3. Connect to the repeater. Make sure the live AP label changed. Tap
   **Wavlink** in the list, then **Test Wavlink**.
4. Repeat for **Apartment 1**. Use **+ Apartment** for each additional extender.
   Compare on the same band and within an hour.
5. Export the speed CSV before resetting tests. Use the separate **Signal
   survey** export for the Python map command.

## See your network

Connect to your main modem’s Wi-Fi and open **Devices**. Use **Find
devices on this Wi-Fi** on a network you manage. Keep the screen open for
up to 27 seconds. The phone checks UPnP devices via SSDP, nearby advertised
services via mDNS (Android 13+) and, by default on a private home subnet,
a local ping check (Android 10+). Uncheck **Include a local ping check**
before starting to use only discovery protocols. No internet speed tests
or router sign-ins run during discovery.

**Connection details** shows the phone's Wi-Fi name, access point address,
signal, band, frequency, channel, Wi-Fi standard, security, radio rates,
IP configuration, DNS and other available Android data. Grant precise
location and turn on system Location for access point identifiers. The app
never stores raw SSIDs or BSSIDs as part of this view. **Gateway details**
separates the router's address and any replies from other clients.

Tap a result to inspect it. The app checks for local hostnames only after
an address responds. The details can include a ping time, service names,
advertised ports, model and manufacturer. A label such as **Device 27**
comes from the last part of the IPv4 address. It means no better name was
available. Use **Name & save** to add your own label or **Import CSV** to
match a router snapshot by address. Addresses change hands. Verify any
match before treating it as the same client.

After the scan, the count shows how many clients have labels. The app
checks private on-link DNS, the local gateway and multicast announcements
automatically. Two options can help with remaining numbered devices.

* **Identify by reconnecting** works without a router login. Leave this
  phone and the Wi-Fi equipment connected. Turn off Wi-Fi on one other
  device you control. Choose **Scan while off**. Reconnect that device,
  keep it awake and choose **Scan again**. If exactly one address stopped
  replying and came back, check it on the device before saving a label.
* **Match router names** accepts a pasted list or an image of the modem's
  or extender's clients. Copy the text or take the screenshot before
  starting discovery. Include names and IPs only. Check the extracted
  text, tap **Preview** and confirm the suggested pairs. ML Kit reads the
  selected image locally and sends usage and performance metrics to Google.
  Use **Name & save** to keep an individual label.

If nothing appears, try **Missing devices?**. Repeat on the Wavlink and
each apartment Wi-Fi with a second device awake on the same connection.
If the extender isolates clients, check its own client list. Unsaved results
clear when you change networks or leave the screen, except for a short
round trip through the screenshot picker. For silent clients, use
**+ Device** or **Import CSV** with a router snapshot in the
[synthetic example format](examples/router-clients.csv). **View network map**
shows saved assignments with recent speed results. **Uplinks** controls
whether each apartment connects to the modem, Wavlink or an unknown parent.
Verify these connections in the equipment settings.

## See one person in the room

Scroll to **Optional camera tools → Person view**. The moving **SIMULATED** example
needs no camera, Wi-Fi or AR support. The gold marker on the torso matches
the marker on the plan. **Pause demo** freezes the readings.

With the person's permission select **Start camera → Start live**. Hold
the rear camera level, 2–3 m from one person. Move the phone slowly sideways
and keep their shoulders and hips in view. **Depth dots** switches between
video and a depth rendering while the camera remains on. **Stop camera**
returns to the example. Leaving live mode clears the observations.

Google ML Kit estimates a pose on device. Supported phones use ARCore
Depth for distance. Depth can lag or pick up the wall behind someone.
The top view is relative to the phone, separate from saved maps. This
camera mode uses neither identity matching nor Wi-Fi for positioning.
See the [protocol and data handling](../../docs/mobile.rst).

## Walk a room

Choose **Scan room → Continue → Start walk** under optional camera tools. Use Google Play
Services for AR on a [supported device](https://developers.google.com/ar/devices).
Allow camera access, move slowly in a broad loop, then tap **Save map**.
Drag to rotate the 3D view. Switch to **2D** for the coverage map. An arrow
can appear after five well-spaced readings on the same radio and channel.
It points toward stronger readings relative to the map. The phone cannot
determine a transmitter's location from this evidence.

For a single connected reading, choose **Snapshot**, set X/Y and tap **Mark signal**.
Use **Scan here** to compare multiple radios, subject to Android scan
limits. Use a separate map per floor. The layer selector separates connected
readings from scans. **Export** offers a survey CSV and a 3D PLY point cloud.

Cloudflare receives the download requests and can see your IP. One run requests
at most 20.254 MB of payload. AP labels, results and settings stay on the
phone unless exported. See the [complete phone guide](../../docs/mobile.rst)
for the measurement protocol, interpretation, limits and device acceptance.
Automated tests do not establish physical radio behavior.
