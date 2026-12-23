# Wi-Fi Analyzer for Android

Compare Internet downloads beside a fiber modem, Wavlink and apartment
extenders. Map signal strength on foot, view saved client routes and inspect
3D room scans. **Signal survey** remains available for offline collection.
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

## Try it on your network

1. Enable Wi-Fi and Location, turn off VPN and allow precise location while
   using the app. No GPS coordinates are collected.
2. Connect directly to the primary router and tap **Test Main modem**.
   Three HTTPS downloads give a median. Uncheck **3 runs** for one test.
3. Connect to the repeater. Make sure the live AP label changed. Tap
   **Wavlink** in the list, then **Test Wavlink**.
4. Repeat for **Apartment 1**. Use **+ Apartment** for each additional extender.
   Compare on the same band and within an hour.
5. Export the speed CSV before resetting tests. Use the separate **Signal
   survey** export for the Python map command.

## See your network

Open **Devices** and use **Find devices on this Wi-Fi** on Android 13+.
Tap an advertised device to save its access point. For silent clients, use
**+ Device** or **Import CSV** with a router snapshot in the
[synthetic example format](examples/router-clients.csv). **View network map**
shows saved assignments with recent speed results. **Uplinks** controls
whether each apartment connects to the modem, Wavlink or an unknown parent.
Verify these connections in the equipment settings.

## See one person in the room

Open **Person view** on the home screen. The moving **SIMULATED** example
needs no camera, Wi-Fi or AR support. The gold marker on the torso matches
the marker on the plan. **Pause demo** freezes the readings.

With the person's permission select **Start camera → Start live**. Hold
the rear camera level, 2–3 m from one person. Move the phone slowly sideways
and keep their shoulders and hips in view. **Depth dots** switches between
video and a depth rendering while the camera remains on. **Stop camera**
returns to the example. Leaving live mode clears the observations.

Google ML Kit estimates a pose on device. Supported phones use ARCore
Depth for distance. Depth can lag or pick up the wall behind someone.
The top view is relative to the phone, separate from saved maps. There
is no person identification, tracking through walls or Wi-Fi localization.
See the [protocol and data handling](../../docs/mobile.rst).

## Walk a room

Choose **Signal map → Scan room → Continue → Start walk**. Use Google Play
Services for AR on a [supported device](https://developers.google.com/ar/devices).
Allow camera access, move slowly in a broad loop, then tap **Save map**.
Drag to rotate the 3D view. Switch to **2D** for the coverage map. An arrow
can appear after five well-spaced readings on the same radio and channel.
It points toward stronger readings relative to the map. The phone cannot
determine a transmitter's location from this evidence.

Without camera tracking, tap positions on the grid and choose **Mark signal**.
Use **Scan nearby APs** to compare multiple radios, subject to Android scan
limits. Use a separate map per floor. The layer selector separates connected
readings from scans. **Export** offers a survey CSV and a 3D PLY point cloud.

Cloudflare receives the download requests and can see your IP. One run requests
at most 20.254 MB of payload. AP labels, results and settings stay on the
phone unless exported. See the [complete phone guide](../../docs/mobile.rst)
for the measurement protocol, interpretation, limits and device acceptance.
Automated tests do not establish physical radio behavior.
