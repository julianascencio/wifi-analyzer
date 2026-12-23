# Wi-Fi Analyzer for Android

Compare Internet downloads beside a fiber modem, Wavlink and apartment
extenders. Open **Signal survey** for the separate offline signal collector.
Java, Android 8+, SDK 35, JDK 17, Gradle 8.11.1 and Android Gradle Plugin 8.9.2.

## Install

Open the Android workflow for the desired commit on GitHub, download
`wifi-survey-debug-apk`, unzip it and open `app-debug.apk` on your Android phone.
Only install a build you trust. Builds signed with different debug keys cannot
update one another. Export both datasets before removing an older build.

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

Cloudflare receives the download requests and can see your IP. One run requests
at most 20.254 MB of payload. AP labels, results and settings stay on the
phone unless exported. See the [complete phone guide](../../docs/mobile.rst)
for the measurement protocol, interpretation, limits and device acceptance.
Automated tests do not establish physical radio behavior.
