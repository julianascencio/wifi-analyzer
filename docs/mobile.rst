Android phone guide
========================

Install
-----------

Download the **wifi-survey-debug-apk** artifact from the successful Android
workflow for your chosen commit. Unzip it and open the APK on an Android 8+
test phone. This is a development build. Different debug keys can prevent an
in-place update. Export both datasets before removing an older build.

To build it locally, use JDK 17, Android SDK 35 and Gradle 8.11.1 (AGP 8.9.2).
CI installs Gradle and the repository has no wrapper.

.. code-block:: bash

    cd apps/android
    gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

.. _phone-path:

Find where speed falls
---------------------------

1. Enable system Location and Wi-Fi, grant precise location while using the app,
   and use a direct Wi-Fi connection without a VPN. Android uses this permission
   for access point (AP) details. The app does not read GPS.
2. Stand beside the fiber modem and connect directly to it. Tap **Test Main modem**.
   Stay still, keep the app open and wait for three results. Uncheck **3 runs**
   for a single run. Tests start only when you tap the test button.
3. Move beside the Wavlink, connect to it, and select **Wavlink**. Check the live
   AP label before tapping **Test Wavlink**. If the AP did not change, the phone
   may still be using the modem. Check Wi-Fi settings and reconnect.
4. Repeat for **Apartment 1**, then tap **+ Apartment** for each further extender.
   For a fair comparison, use the same phone, similar distance and orientation,
   the same band where possible and a quiet period. Finish within one hour.
5. The top card shows the last download for the selected stop and a separate
   live radio reading. The rows compare median downloads. **Export CSV** saves
   every completed run. **Reset tests** clears speed results and AP labels only.
   Export before changing the layout if you want a separate before/after record.

**Synthetic example.** Suppose three runs give medians of 400 Mbps at the modem,
120 Mbps at the Wavlink and 60 Mbps at Apartment 1. The Wavlink reading is 70%
below the reference and the apartment is another 50% below the Wavlink. First
try moving the Wavlink toward the modem or testing a wired connection to it.
Repeat all three measurements. If the Wavlink is fast but the apartment is
slow, focus on that extender's placement or a wired access point. If an
extender actually connects straight to the modem, use the modem comparison.

Evidence and limits
------------------------

The proposed path is a user-selected model. The live AP label uses six hex
digits of a salted identifier. Comparisons use the full identifier. Radios on
one device can have different IDs. A changed label cannot prove which physical
box the phone is using, or what it uses upstream. The app flags repeated IDs
and differing bands. Android may delay or omit short roaming events.

Each test uses the default Wi-Fi network and binds requests to that network
with Android's ``Network.openConnection``. Cellular, VPN, blocked and detected
captive-portal routes are excluded. Stopping the activity, cancelling or
observing a network, AP or channel change discards the in-progress run. Earlier
completed runs remain saved. No speed is recorded for a failed download.

* The app requests HTTPS downloads from ``speed.cloudflare.com/__down``. A
  1,000-byte warm-up precedes three timed 1,000-byte requests. **HTTPS ms**
  is the median complete response time, including server work.
* The app times 250,000 bytes. If that takes less than a second it requests
  roughly two seconds of data at the observed rate, capped at 20,000,000 bytes.
  Only the last complete timed transfer supplies Mbps, computed as eight times
  payload bytes divided by elapsed seconds and one million. The timer includes
  request setup. Each run requests at most 20.254 MB of payload (60.762 MB for
  three), plus overhead. Redirects, unexpected lengths and compressed responses
  fail the run. Connect and read timeouts are five seconds. A 30-second budget
  is checked between reads and requests. A blocked socket may unwind later.
* A short single-stream transfer can underestimate fast fiber. Server load,
  other users, equipment and Internet routing can affect results. It cannot
  measure an individual backhaul hop or establish the ISP line rate. **Link**
  is Android's reported phone Wi-Fi link rate. **dBm** is phone signal power.
* The median uses up to three most recent consecutive runs at a given stop on
  one AP and center frequency in the last hour. A change starts a new group.
  Old results are marked **Refresh** and excluded from comparative advice.
  The percentage change is 100 × (current median / reference median − 1).
  The 30% drop and −70 dBm weak-signal prompts are screening heuristics.
  There is no field calibration or automatic root-cause determination.

Privacy and export
----------------------

The app has Internet permission for manual tests. Cloudflare sees normal web
request metadata including the public IP address. Only requested byte counts
are passed in the query. Results, location labels, AP identifiers and scan
data are never uploaded by the app. Speed tests and scans have separate
random salts. SSIDs and raw BSSIDs are never saved. Exports can still reveal
sensitive times, positions and pseudonyms. Clearing local data leaves exported
copies untouched.

``wifi-path.csv`` version 1 includes UTC completion time, stop, pseudonymous
AP, starting frequency, RSSI and phone link speed, download Mbps, median HTTPS
ms, final timed payload bytes, evidence and source. Unavailable RSSI or link
rates are blank. Use a spreadsheet to inspect this file. The Python map command
takes the separate signal survey CSV.

Offline signal survey
-------------------------

Tap **Signal survey** to open the existing Android scan collector. Use a manual
origin because GPS is often unsuitable for room-scale positioning. A browser
does not expose Android's nearby Wi-Fi scan API.

1. Enable Wi-Fi, system Location and precise access. Enter a floor or zone
   and X/Y in metres from a consistent origin. Keep distinct buildings separate.
2. Tap **Record this position** and stay still. Only fresh observations are
   saved. Android normally limits foreground requests to four per two minutes.
3. Repeat at each marked point. Export ``wifi-survey.csv`` through the
   document picker and transfer it to your computer.
4. Run ``wifi-analyzer report surveys/wifi-survey.csv``.

Physical-device acceptance checklist
-----------------------------------------

* Deny access, grant approximate only, disable system Location, then restore it.
  Verify the app explains how to recover and never invents an AP.
* Check the AP label against known associations on a modem and two repeaters.
  Change network, switch to mobile data, enable VPN or background the app
  during a transfer. Verify that interrupted runs have no saved row.
* Compare single and triple tests with the downloaded payload and visible
  medians. Test distinct apartments. Reopen, export, cancel export and reset.
* Scan at two positions, test throttling and check that Python imports the
  fresh observations. Confirm resetting one dataset leaves the other intact.

Hardware checks are outstanding. JVM tests use simulated data.

References
---------------

* `Android network callbacks <https://developer.android.com/reference/android/net/ConnectivityManager.NetworkCallback>`_
* `Android network binding <https://developer.android.com/reference/android/net/Network#openConnection(java.net.URL)>`_
* `Cloudflare speed test endpoint <https://github.com/cloudflare/speedtest>`_
* `Android scanning and limits <https://developer.android.com/develop/connectivity/wifi/wifi-scan>`_
* `Extender placement and wireless hops <https://www.tp-link.com/ca/support/faq/3889/>`_
