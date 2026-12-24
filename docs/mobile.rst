Android phone guide
========================

Install
-----------

Download the **wifi-survey-debug-apk** artifact from the successful Android
workflow for your chosen commit. Unzip it and open the APK on an Android 8+
test phone. This is a development build. Different debug keys can prevent an
in-place update. Export results before removing an older build. Uninstalling
also deletes saved maps, client assignments and uplinks.

To build it locally, use JDK 17, Android SDK 35 and Gradle 8.11.1 (AGP 8.9.2).
CI installs Gradle and the repository has no wrapper.

.. code-block:: bash

    cd apps/android
    gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

Wi-Fi map and phone location
--------------------------------

The launcher opens the most recent Wi-Fi floor in **Continuous** mode.
Tap the map name to open or create a floor. A rolling 60-second chart
shows the latest connected Wi-Fi level. A gap means the phone lost the
radio or switched connections. Opening the map starts the live display.
The app only saves signal readings after you confirm a leg or take a
snapshot. This workflow needs neither camera access nor GPS coordinates.

Walk a route
^^^^^^^^^^^^^^^^

1. Turn on Wi-Fi and system Location, then grant precise location when
   prompted. Choose a fixed origin on the floor, for example the modem
   at (0, 0). Mark the start on the grid or type X and Y in metres.
   Tap **Start walk**. The map stays awake while recording.
2. Walk straight towards the next corner. Keep your phone steady and
   the map open. At each turn or stop, mark where you are. The first
   tap pauses capture so you can correct the endpoint before saving.
   The gold line joins your start and endpoint.
3. Tap **Save leg** to see those readings on the map and start recording
   the next leg. At the final stop, mark the endpoint and tap **Finish
   walk**. Select the radio layer to inspect its measurements. To build
   a heatmap, cover the area in both directions. A single straight path
   shows samples but cannot establish a two-dimensional gradient.
4. The counter shows the current leg. Leaving the map or rotating the
   phone pauses it. On return mark where recording paused. **Discard leg**
   stops the walk and clears just the unconfirmed leg. Confirmed legs
   survive an app restart. An unsaved leg can be lost if Android kills
   the app. A full floor pauses recording and needs a new map to continue.

The graph checks the connected signal every second. Android can delay
updates. Full scans are requested every 35 seconds during a walk and
Android may limit them. The connected and nearby measurements have
separate layers. X/Y positions on a walk are estimates between the
marks you supply. See :ref:`walk-placement` for assumptions.

Calibrate and locate this phone
^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^

1. Switch to **Snapshot**. Choose a fixed origin. Enable Wi-Fi and system Location, tap your spot
   or type its X/Y coordinates in metres, then **Scan here**. Grant precise
   location for the Android Wi-Fi scan. The app does not read GPS.
2. Walk to another known spot and move the crosshair before each scan.
   Scan at least three locations 1 m apart or more where the same three
   or more access point radios are visible. For a modem, Wavlink and
   apartment extender, try the hall, doorway and living room. Choose
   positions where all three radios can be heard. They can share a name.
   Repeating a spot refines its median and does not add another position.
3. Move again and choose **Locate phone**. This compares a new scan with
   the saved Wi-Fi patterns on the selected floor. A gold ring marks the
   best matching surveyed spot. A weak, ambiguous or stale scan gives no
   position. The result is an approximate surveyed spot. A fresh
   query never adds readings, coordinates or a route to the saved map.
4. **Repeat every 35 s** is selected by default. Uncheck it for a single
   result. Repeated scans run in the foreground until **Stop locating**
   or leaving the map. The phone marker expires after 35 seconds or sooner
   when a new lookup starts. Android may throttle requests, especially just
   after calibration. It normally permits four foreground scans in two minutes.
5. For a single result, tap **Resume mapping** or pick a spot on the grid
   to return to the survey. **Mark signal** records only the connected radio
   and cannot establish a location pattern. A heatmap of a single radio can
   still be useful when too few radios are visible for location.

Only this handset can be located with the Wi-Fi map. The map cannot identify
others, track someone without a participating phone or detect people through
walls. Use a separate map per level. Recalibrate if the equipment moves.
See :ref:`wifi-fingerprint` for the method and limitations.

.. _phone-path:

Find where speed falls
---------------------------

1. Enable system Location and Wi-Fi, grant precise location while using the app,
   and use a direct Wi-Fi connection without a VPN. Android uses this permission
   for access point (AP) details. The app does not read GPS.
2. Tap **Speed tests**, connect to the fiber modem and tap **Test Main modem**.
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
   every completed run. **Reset tests** removes speed results, added stops and their AP labels.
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

Speed tests require Internet access. Cloudflare sees normal web
request metadata including the public IP address. Only requested byte counts
are passed in the query. Results, location labels, AP identifiers and scan
data are never uploaded by the app. New Wi-Fi maps initially share a random
salt with speed tests for matching radio labels. Each saved floor retains
its salt so a speed reset preserves its calibration. Resetting speed tests
rotates the salt for new speed results and new maps. Those speed results no
longer label radios on older floors. A previous salt lost before this update
cannot be recovered. Offline surveys have a separate salt. SSIDs and raw
BSSIDs are never saved. Exports can still reveal
sensitive times, positions and pseudonyms. Clearing local data leaves exported
copies untouched.

``wifi-path.csv`` version 1 includes UTC completion time, stop, pseudonymous
AP, starting frequency, RSSI and phone link speed, download Mbps, median HTTPS
ms, final timed payload bytes, evidence and source. Unavailable RSSI or link
rates are blank. Use a spreadsheet to inspect this file. The Python map command
takes the separate signal survey CSV.

Offline signal survey
-------------------------

Tap **Speed tests → Signal survey** to open the existing Android scan collector. Use a manual
origin because GPS is often unsuitable for room-scale positioning. A browser
does not expose Android's nearby Wi-Fi scan API.

1. Enable Wi-Fi, system Location and precise access. Enter a floor or zone
   and X/Y in metres from a consistent origin. Keep distinct buildings separate.
2. Tap **Record this position** and stay still. Only fresh observations are
   saved. Android normally limits foreground requests to four per two minutes.
3. Repeat at each marked point. Export ``wifi-survey.csv`` through the
   document picker and transfer it to your computer.
4. Run ``wifi-analyzer report surveys/wifi-survey.csv``.

Trace saved devices
------------------------

**Connection details** shows the current radio and IP configuration. It
refreshes with the Devices screen. Android can hide the Wi-Fi name (SSID)
and access point address (BSSID). Tap **Allow details** if offered and
allow precise location while using the app. Turn on system Location.
The profile can display the following when reported by Android.

* Signal in dBm, band, channel, frequency, Wi-Fi generation, security,
  advertised channel width from a recent scan and supported Wi-Fi 7 links.
* Transmit and receive link rates and supported maxima. These are radio
  rates. Use **Speed tests** to measure Internet performance. A recent,
  unambiguous test for this radio is shown separately.
* Phone addresses, subnet mask, default gateway, DHCP, DNS and private DNS,
  Internet validation, metering, interface, MTU and NAT64 prefix.

Use this sequence to identify your devices.

1. On a network you manage, open **Devices**. Check the phone and gateway
   addresses. If the phone matches exactly one recent test radio, the app
   shows its likely stop. The gateway alone cannot reveal transparent repeaters.
2. Tap **Find devices on this Wi-Fi** and leave the screen open for up to
   27 seconds, including final name lookups. The app combines UPnP discovery
   (SSDP), local Wi-Fi ping checks (Android 10+) and 20 types of advertised
   services (mDNS on Android 13+). To omit ping, uncheck
   **Include a local ping check** before starting. The search stays on this IPv4 Wi-Fi connection. Each
   result lists its sources. Only distinct addresses count and the
   gateway appears separately. See :ref:`device-evidence`.
3. Tap a result for local names, service names and ports, manufacturer,
   model, ping round trip and first and last sightings. Availability depends
   on what the device shares. **Gateway details** shows the default route
   and any replies from that address. A numbered label like **Device 27**
   uses the last part of the address. Choose **Name & save** after checking
   your router list or **Edit saved** to correct an assignment. A saved
   address match alone cannot establish identity. The phone cannot measure
   another client's Wi-Fi link speed, signal or access point association.
4. For a fuller inventory, check each router and extender admin page and
   combine the visible clients in a UTF-8 CSV. Use **Import CSV** and review
   before confirming. The example below is synthetic.

   .. literalinclude:: ../apps/android/examples/router-clients.csv
      :language: text

   Only ``name`` and ``ip`` are required. Common router headers like
   ``Hostname``, ``Device Name``, ``IP Address`` and ``Manufacturer`` also
   work. Use one line per unique IPv4 address. For ``via`` use
   ``Main modem``, ``Wavlink``, ``Apartment 1``
   through ``Apartment 99`` or ``Unknown``. Optional vendor and Mbps values
   come from the file and are snapshots. The file limit is 256 KiB. Up to
   256 clients can be saved. Reimport replaces imported entries and preserves
   manual entries, which take precedence for the same address.
5. Under **Uplinks**, set the parent for each apartment based on the equipment
   configuration. Open **View network map** for saved routes and recent phone
   speed medians. Dashed links represent the default assumption that an
   apartment uses the Wavlink. An unknown parent disables that comparison.
   The Wavlink itself is assumed to connect to the modem. No router login,
   automatic uplink detection or per-client traffic monitoring is performed.

**If the list contains numbered devices**, let the search finish first.
The app checks for names from local DNS (including the private gateway)
and multicast DNS automatically. A device may answer only ping. Latency
and the last number of an address cannot reveal the brand or owner.

* Without access to a router list, keep **Include a local ping check**
  selected. After a successful scan, tap **Identify by reconnecting**.
  Turn Wi-Fi off on just one device you control. Keep the scanning phone
  and network equipment online. Tap **Scan while off**. Once prompted,
  reconnect the other device, keep it awake and tap **Scan again**. A
  single returning address is a possible match. Confirm it in the other
  device's Wi-Fi settings and use **Name & save**. A missed ping or DHCP
  change can give a misleading result. Reconnect your device even if you
  cancel the comparison.
* If you can access the router list, copy its names and IP addresses or
  take a screenshot before discovery. Exclude credentials and other data.
  After the scan tap **Match router names**. Paste the table or tap
  **Screenshot** to select a cropped image. The bundled ML Kit Latin
  text recognizer processes this image locally and sends usage and
  performance metrics to Google. Check any extracted text, then tap
  **Preview** and **Apply names**. A spelling or alignment error in a
  screenshot can mislabel an address. Only matches to observed clients
  are eligible. No image or pasted text is stored by the app. A short
  trip to the screenshot picker keeps the session open. Unsaved matches
  can be reused on the same connection until you leave Devices. The
  saved inventory stays unchanged until you explicitly edit or save.

**If the list is empty**, wake a known device and try a search with both
phones or devices connected to the main modem. Avoid guest Wi-Fi and VPN.
Save the results you need before changing networks. Repeat beside the
Wavlink and on the apartment extender. A reply from the gateway alone
indicates that the router responded. It cannot establish that the phone
can reach other clients. Sleeping devices, a firewall, client isolation,
separate subnets or private network restrictions can hide clients.
**Missing devices?** opens this guidance and a shortcut to Wi-Fi settings.

The inventory is one private list across networks. Discovery is foreground
only. Use **Clear inventory** before changing properties. The inventory may
contain personal names and IP addresses. Keep source files private.

Map a floor or room
------------------------

* **Continuous.** Mark the start and end of each straight leg as described
  above. Estimated positions are labelled and kept out of calibration.
* **Manual.** Choose **Snapshot**, choose a fixed origin and tap your location
  on the grid, or enter X and Y in metres. Tap **Mark signal** for the latest
  connected Wi-Fi reading. **Scan here** requests a fresh scan of nearby
  radios. Android can throttle these scans. Manual readings save automatically.
* **Camera.** Choose **Scan room**, give the room a name and tap **Continue**
  then **Start walk**. Use Google Play Services for AR on a compatible phone.
  Allow camera and precise location. Keep Wi-Fi and system Location enabled.
  Start in a bright area with visible texture. Walk slowly in a broad loop while
  watching your surroundings. Avoid recording people. Check the Wi-Fi and room
  point counters. The white inset arrow follows the camera. Coloured dots
  show nearby samples of the current radio and frequency. Tap **Save map**.
  Each walk has its own local origin and cannot be extended by a later walk.
* **Interpret.** Choose one radio layer in **2D**. An arrow from its last
  reading points toward stronger local signal if supported by the observations.
  Take at least five nearby samples, spreading out in two dimensions. If the
  phone roams, inspect each layer separately. See :ref:`mobile-map-method`.
  Hold a point for details, pinch to zoom, drag to pan or tap **Fit**.
  Select **3D** and drag to rotate. Grey room points come from the camera.
  Coloured points represent Wi-Fi at the phone. Manual points have zero height.
* **Save or share.** Tap the map name to switch maps or start a new one. Use
  **Export** for the selected layer as a version 1 survey CSV or an ASCII PLY
  with local XYZ in metres and RGB colours. In PLY, ``is_signal=1`` marks
  readings with ``rssi_dbm``. For grey geometry both fields are zero.
  Each map holds up to 1,500 readings and 15,000 camera points. Use
  **Delete this map** to remove a saved walk. Exports remain separate.

Scan only spaces you have permission to map. The app saves coordinates and
radio observations locally, without photos. Room geometry, map names and
timestamps may identify private spaces. Google Play Services for AR has its
own data practices and may need an installation or update. Camera tracking
is optional. Manual mapping works without it.

Person view
----------------

**Try the example.** Tap **Person view** on the main screen. The
**SIMULATED** loop projects an invented moving figure, floor and walls.
It runs through the same depth checks and floor projection as live results.
Use **Pause demo** to inspect the two views. The pose and depth inputs are
synthetic. This example tests rendering and geometry without accessing
the camera or running the pose detector.

**Start live.** Ask one person for permission, then tap **Start camera**
and **Start live**. Allow the rear camera and install or update Google
Play Services for AR if prompted. No location permission is required for
this view. Use even lighting. Start about 2–3 m away. Face the person
with the phone level, keeping their face, shoulders and hips in view.
Move the phone slowly sideways to establish depth. Avoid moving obstacles.
Use **Depth dots** to switch from the camera picture to a depth rendering.
Both use the camera. **Show video** switches back.

**Read the map.** The top panel displays a joint overlay. The lower panel
is a top view centred on the phone and facing forward. The same gold marker
appears on the torso and the plan when depth supports a position. Distance
is horizontal range. Ahead and left/right are components in metres. The
map moves with the phone. It has no connection to saved floor coordinates
or signal maps. It cannot see around corners or through walls.

**Know the limits.** Only one pose is returned. If two people are visible,
the selected person can change. Hands, furniture or a wall can contaminate
depth. Excessive motion, poor texture, occlusion, lighting, distance and
processing delays can cause missing or inaccurate positions. Dashes mean
no reliable estimate is available. The pose can still appear without depth.
Depth dots are camera-derived estimates with no LiDAR precision guarantee.
Live mode needs a compatible ARCore device. The example remains available
on other devices. See :ref:`person-method` for the checks.

**Stop and privacy.** Tap **Stop camera** or leave the activity. Leaving
the foreground ends capture. Returning requires another explicit start.
The app has no person history, export or identity matching. It does not
save or upload images, poses or positions from this view. The bundled
Google ML Kit model runs on the phone. The SDK sends usage and performance
metrics to Google. ARCore has its own data practices. The Android package
also includes SDK components for scheduling work. No person detection runs
in the background.

Physical-device acceptance checklist
-----------------------------------------

* Walk a measured rectangle with a stop halfway along a side. Check step
  counts, radio changes and timing against known positions. Repeat using
  the time fallback. Compare both routes with stationary snapshots and
  report the errors separately. Check that the graph stops in background,
  unconfirmed legs pause and reopening a map preserves confirmed layers.
* Verify a cold launch opens Wi-Fi without requesting the camera. Scan the
  same three or more radios at multiple known reference points. Run separate
  test scans on the same handset at and between the points. Record misses,
  false matches and distance to each selected spot. Repeat after changing
  orientation and after a speed reset. Confirm that lookup never changes saved
  samples and stops on leaving the screen.
* Deny access, grant approximate only, disable system Location, then restore it.
  Verify the app explains how to recover and never invents an AP.
* Check the AP label against known associations on a modem and two repeaters.
  Change network, switch to mobile data, enable VPN or background the app
  during a transfer. Verify that interrupted runs have no saved row.
* Compare single and triple tests with the downloaded payload and visible
  medians. Test distinct apartments. Reopen, export, cancel export and reset.
* Scan at two positions, test throttling and check that Python imports the
  fresh observations. Confirm resetting one dataset leaves the other intact.
* Try a known DHCP name, a multicast-only name and an unnamed device.
  With one device disconnected and reconnected, confirm the proposed IP.
  Repeat with two devices and check that ambiguity is reported. Use a
  cropped, synthetic list screenshot and check that you can edit the
  extracted rows. Reject the preview and verify nothing was saved.
* Compare the Wi-Fi profile with Android settings and the router while
  moving between radios. Verify that revoking permission hides identifiers.
  Compare resolved names against a client list, including a device with no
  hostname. Check the saved label after a router reassigns the address.
* Test one printer or TV, a ping-only device and one device known to
  advertise several services. Compare results with each router's client
  list. Check duplicate suppression, gateway-only feedback and the
  ping opt-out. Check Stop, leaving the app and a network switch. Import the synthetic file, change an uplink and verify
  the map, speed advice and preservation of manual edits on reimport.
* Repeat a measured loop on one radio. Check sparse and inconsistent walks
  suppress direction. Test camera denial, tracking loss, depth availability
  and manual fallback. Compare a known room dimension with the exported PLY.
* In Person view check that the demo requires no camera permission.
  Test live mode with one consenting adult at known forward distances
  and left/right offsets. Compare portrait and landscape, pose-only
  devices, a person leaving the frame and camera permission denial.
  Check the marker clears on tracking loss and the camera stops on exit.

Hardware checks are outstanding. JVM tests use simulated data.

References
---------------

* `Android network callbacks <https://developer.android.com/reference/android/net/ConnectivityManager.NetworkCallback>`_
* `Android network binding <https://developer.android.com/reference/android/net/Network#openConnection(java.net.URL)>`_
* `Cloudflare speed test endpoint <https://github.com/cloudflare/speedtest>`_
* `Android motion sensors <https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion>`_
* `Android scanning and limits <https://developer.android.com/develop/connectivity/wifi/wifi-scan>`_
* `Extender placement and wireless hops <https://www.tp-link.com/ca/support/faq/3889/>`_
* `Android network service discovery <https://developer.android.com/reference/android/net/nsd/NsdManager>`_
* `ARCore supported devices <https://developers.google.com/ar/devices>`_
* `Google Play Services for AR data handling <https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data>`_
* `ML Kit terms and metrics <https://developers.google.com/ml-kit/terms>`_
* `ML Kit Android data disclosures <https://developers.google.com/ml-kit/android-data-disclosure>`_
