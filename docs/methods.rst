Methods, evidence and limitations
======================================

Received power
-------------------
RSSI is the receiver's reported power estimate in dBm. Android's ScanResult.level
uses these units. Devices have different calibration, antenna patterns and
orientations: compare surveys with the same device and a consistent posture.
No instrument calibration has been performed for this project.

The summary reports minimum, maximum and median observed RSSI, sample count,
unique-position count and fraction of samples below -75 dBm. This threshold is
an illustrative screening value, not a universal service requirement. Sample
fractions are not percentages of property area. Repeated scans affect summary
statistics; the map first collapses repeats at each position to their median.

Python spatial estimates
------------------------------
For a selected floor, AP, centre frequency and evidence type, the map estimates
RSSI in logarithmic dBm space using inverse-distance weights:

.. math::

   \hat r(x) = \frac{\sum_i r_i / d_i^2}{\sum_i 1 / d_i^2}

Only observations within a user-selected radius (default 8 m) contribute. An
exact observation location returns its median. Outside the coordinate bounding
box or without any neighbour inside the radius the result is unknown (grey).
This is a descriptive visual interpolation choice, not a physical power sum.
The bounding box is not a surveyed polygon: unsampled holes within the radius
can still receive estimates. There is no wall-aware masking or uncertainty
interval. Narrow/collinear surveys cannot establish two-dimensional coverage.
For single-axis surveys the report renders observation points only.

.. _mobile-map-method:

Android signal map and direction
-------------------------------------

One walk represents one level in a local coordinate frame. The mobile app
groups by salted radio ID, centre frequency and acquisition method. Repeated
X/Y positions use the median for the 2D layer. Between measurements, the phone
uses the inverse-square rule above only inside the convex hull of sampled
positions and with at least three neighbours within 4 m. Blank regions are
unknown. Walls and unsampled gaps inside the hull can distort estimates.

For direction the app fits a least-squares plane to median dBm within 6 m of
the last sample. The arrow shows the uphill direction on that local grid.
At least five distinct positions, 0.5 m RMS spread, a 2D scatter determinant
of at least 0.04 times the squared trace, a 6 dB range and a fit with R² at
least 0.65 are required. At least two positions within 60 degrees of that
direction must be 3 dB or more above the last position's median. These are
heuristics. A wall, reflection, change of phone orientation or delayed radio
update may change the result. The arrow cannot identify the transmitter or
geographic north.

.. _walk-placement:

Continuous Wi-Fi walks
-----------------------------

**Evidence.** Each leg starts with the connected radio if available.
The phone listens for network callbacks and polls the latest reported
connection approximately every second. It keeps changes in radio ID,
frequency or RSSI and the first valid reading after a disconnect. Android
does not timestamp this RSSI, so observation time is when the app received
it. During a walk the phone requests nearby scans no more often than
every 35 s and listens for fresh system results. It rejects failed scans,
repeated or older timestamps for each radio and frequency, observations
before the leg, future timestamps and results more than 15 s old.
Observation times for these scans come from Android's elapsed clock.
The chart can display a held value without adding extra observations.

**Position model.** Mark both ends of a straight segment. A simple
accelerometer peak detector helps estimate progress. The magnitude is
smoothed with weight dt / (600 ms + dt). A peak must exceed this baseline
by at least 1.15 m/s². A dip greater than 0.25 m/s² below baseline rearms
the detector. Peaks less than 300 ms apart are ignored. A sensor gap over
500 ms resets the baseline. No raw accelerometer samples are saved.

For 3 to 1,500 detected steps the fraction of progress at a reading is
completed steps divided by total steps. Otherwise use elapsed time divided
by leg duration. The estimated position is start + fraction × (end − start)
in local metres. Both methods assume a straight path. The first assumes
equal strides and holds position during detected pauses. The second assumes
constant speed. Handling the phone, missed steps, late Wi-Fi updates and
incorrect anchors can shift the result. These are uncalibrated estimates.
There is no heading, stride-length or distance inference from radio power.

**Storage.** The app stores confirmed legs separately from manual readings.
The private version 2 map adds a placement byte to each row and reads
version 1 maps as direct entries. A version 1 CSV keeps measured RSSI in
the evidence field. The source identifies the estimated XY method and radio
acquisition, for example ``android-walk-steps-link-v1`` or
``android-walk-time-scan-v1``. The PLY header flags estimated walk
positions. Estimated coordinates never enter the phone location references.

**Synthetic example.** Walk from (0, 0) to (6, 0) in 10 seconds. A reading
after two of six equal steps at second 5 is placed at (2, 0) by steps or
(3, 0) by time. Exercise synthetic walks, filtering and storage from the
Android project directory with the following command.

.. code-block:: bash

    gradle :app:testDebugUnitTest --tests '*Walk*Test' --tests '*StepPeaksTest'

.. _wifi-fingerprint:

Locating the scanning phone
---------------------------------

The default map uses the phone's foreground Android Wi-Fi observations.
A fingerprint is a set of median dBm readings at an exact surveyed X/Y on
one Wi-Fi floor. The phone groups each radio by its salted BSSID and centre
frequency. Only fresh nearby scans recorded at manual reference spots
form references. Walks, connected-link readings and camera maps are excluded. The displayed heatmap remains a single
radio layer. Location compares separate radio readings across layers.

For a new scan the app compares the same radio and frequency at each spot.
A radio with conflicting query frequencies is ignored. Duplicate readings
of a radio use the median. Each candidate needs at least three distinct
matching radio IDs. Missing radios are ignored. The score is the root mean
square of the matched dBm differences. The best spot must have at least two
comparable alternatives, with the three spots pairwise at least 1 m apart.
The best score must be at most 8 dB and at least 3 dB better than the
runner-up. The app returns that surveyed point, with no extrapolation.
These thresholds are heuristics. Scores are not distances or probabilities.
Similar layouts, shared hardware, moving access points, channel changes,
phone orientation and different sets of visible radios can yield incorrect
matches or no match. A match does not establish that the phone is on the
chosen floor or even inside the surveyed area.

**Synthetic example.** Three positions have median signals (−42, −65, −81),
(−65, −43, −63) and (−84, −64, −41) dBm on the same three radios. A query
of (−63, −45, −63) dBm returns the middle spot at (4, 2) m. These are
invented readings. From the Android project directory, reproduce this and
the rejection cases with the following command.

.. code-block:: bash

    gradle :app:testDebugUnitTest --tests '*WifiFingerprintTest'

ARCore camera walks
------------------------

A local anchor is placed at the initial tracked camera position. Map X and
Y use local X and negative Z, with height relative to the camera's starting
height. For raw depth, optical-axis distances from 0.25 to 6 m with confidence
at least 128/255 are unprojected using camera intrinsics and the estimated
pose. If raw depth is unsupported, sparse camera features within 6 m and
confidence at least 0.5 are used instead. The app retains one point per
12 cm voxel. The apparent surfaces can contain gaps and drift. This is
camera-based geometry, with no LiDAR accuracy claim.

Tracking pauses suppress capture. After the first sample, the app records
the latest connected Wi-Fi reading at most once per second after 0.75 m of
horizontal displacement or a radio/frequency change. Android updates may
lag or repeat. Times on connected rows are capture times. Manual nearby
scans require fresh observations with Android observation timestamps.
The CSV source field distinguishes camera placement, manual connected
observations and scans. CSV is a 2D projection. PLY preserves relative height.

.. _person-method:

Visible-person position
-----------------------------

This optional camera mode is separate from the Wi-Fi survey. A synthetic
eight-second example is available under **Person view** before live capture.
Its joint coordinates and depth planes are generated. Live capture uses
the base ML Kit pose detector in streaming mode on a rotated camera image.
Only one inference runs at a time, at most about 12 requests per second.
Landmarks are rotated back into the original image, then mapped using that
AR frame's view and texture transforms. Coordinates outside the visible
crop are rejected. The pose drawing uses an in-frame likelihood of at least
0.65. The four torso corners require at least 0.8 each. These scores refer
to landmark visibility and do not quantify position error.

This view uses ARCore's smoothed automatic depth where supported. Camera
pixels, gravity direction, calibration and depth are obtained from the same
AR frame. Depth can derive from earlier observations. A repeated depth
timestamp is discarded. Each position requires at least 19 distinct depth
pixels agreeing across a 5 by 5 grid in the central 60% of the torso,
including at least five central samples. Eligible optical depths are
0.5–6 m. Tolerance around the median is 7% of the median bounded to
0.12–0.25 m. The projected shoulder width must be 0.08–0.85 m and the
projected shoulder-to-hip length 0.12–0.90 m. These screening heuristics
can still accept a coherent background and reject unusual postures.

The torso centre ray at this median depth is unprojected using texture
intrinsics. The horizontal position is resolved against camera-forward
projected onto the gravity plane and its right axis. Near-vertical views
are rejected. This is a torso estimate relative to the phone at capture
time. It is not a floor contact point. ML Kit landmark Z and Wi-Fi power
are never used to infer distance. The display clears stale observations
after 600 ms and invalidates pending results on tracking loss or display
rotation. Synthetic tests cover image strides, crop, four rotations,
projection, missing depth and range checks. They do not establish detector
accuracy, depth quality or latency on real hardware.

Synthetic 50 m case
------------------------
The four source locations, -38 dBm reference, exponent 2.4 and 12 dB obstacle
penalty are arbitrary illustrative assumptions. There is no measured wall loss,
calibrated antenna pattern, simulated airtime or extender backhaul model. The
case demonstrates analysis mechanics, not expected real-world performance.

What these data cannot establish
-------------------------------------
RSSI alone cannot quantify throughput, packet loss, interference/channel load,
noise floor, roaming reliability or the extender's upstream link. Absence from
a scan is not recorded as zero power or proven disconnection. Map each AP
separately; the strongest advertised signal need not deliver the best Internet.
CSI sensing needs compatible hardware, firmware and a separate validated model;
this project does not implement human tracking or reconstruction from Wi-Fi.

Connected Wi-Fi measurements
---------------------------------
The separate :ref:`Android speed test <phone-path>` observes a download over
the phone's current Wi-Fi network. It does not derive speed from scan RSSI.
Its point comparisons assume the selected devices are on the intended path.
The phone cannot identify the physical repeater, read its uplink quality or
separate radio contention from an Internet bottleneck.

.. _device-evidence:

Local device discovery
-----------------------------

**Evidence and scope.** The app listens only while a user-initiated search
is open. DNS-SD queries and UDP/ICMP sockets use the current Android Wi-Fi
network. VPN, cellular and missing local IPv4 links disable the search.
The app releases its temporary Wi-Fi multicast lock on completion, stop,
leaving the screen or a network switch. Each method can fail independently.

* **mDNS** on Android 13+ checks 20 service types in three batches for
  casting, audio, printing, file sharing, home automation and web services.
  A lookup has a three-second deadline. Android 14+ allows up to three
  simultaneous lookups here. A service name is a self-reported label.
  The app merges services by responding address. It uses only selected
  descriptive TXT attributes, including friendly name, model and maker.
  Advertised ports identify the announced services. No connection is
  made to those ports.
* **SSDP** sends two local UPnP discovery requests, each with a 2.5-second
  reply window. Only valid replies from on-link senders count. The app
  does not open advertised URLs or connect to service ports.
* **Ping** on Android 10+ is enabled by default for a private IPv4 Wi-Fi
  link inside RFC 1918 ranges. A user can opt out before each search.
  Send at most one echo per eligible address, restricted to the phone's
  own /24 or narrower subnet. Exclude subnet boundaries and the phone
  itself. Replies must match address, sequence and a per-search token.
  TTL is one. A reply establishes only that the address responded.
  The displayed round trip uses the elapsed clock around one matching
  request and reply. It includes local processing and scheduling delays.
* **Local names** enrich up to 64 previously observed private addresses
  per search. A nonrecursive PTR question goes to up to two configured
  private IPv4 DNS servers on the link and the private IPv4 default gateway,
  deduplicated. This lets a gateway answer for its own leases even if the
  configured DNS is external. There is no public resolver fallback.
  The router controls its own DNS policy. Responses must match the sender,
  question, identifier and record owner within 1.8 s. An ordinary DNS
  answer with a zero TTL is usable in the current lookup only, as with
  dnsmasq's default DHCP names. No DNS answer is cached for a future scan.
* **Multicast names** use a Wi-Fi multicast socket when available, with
  one-shot queries as a fallback. Only a previously observed sender's
  own IPv4 address record or corresponding reverse name can contribute
  a multicast hostname. Standard multicast announcements can have a zero
  identifier and no question. TTL zero withdraws an mDNS record and cannot
  supply a name. A lookup never creates a client or changes its last-seen
  time. Names can be absent, incorrect or outdated.

**Identifying unnamed clients.** Let B, D and R be sets of responding
client addresses from completed ping checks before disconnecting a known
device, while it is disconnected and after reconnecting it. Only a single
member of the intersection of (B minus D) with R is proposed for review.
The gateway and service-only replies are excluded. Sleep, dropped packets
and reassigned addresses confound this check. A network change cancels it.

**Router list matching.** A user may paste client rows or choose one image
for on-device text recognition. Bounding boxes group horizontally separate
cells by vertical alignment. The result is editable. English and Spanish
column labels, common delimited lists and DHCP lease rows are supported.
Only an exact IPv4 match to an observed client is shown in the preview.
Conflicting names and placeholders are skipped. A reviewed label is an
address hint, subordinate to live names and manual labels. It does not
create a discovery response or silently overwrite the stored inventory.

**Connection evidence.** The current phone profile combines Android
Wi-Fi information for the selected network with its link properties.
Access point identifiers appear in memory only with location access.
A channel width, when present, comes from a scan up to 30 seconds old
matching both the current BSSID and frequency. The app never triggers
a Wi-Fi scan for this field. Width describes the access point's
advertisement. Transmit and receive speeds describe the local radio
link. Any displayed download result comes from a separate recent test.
No connected-client signal level is inferred from this phone's RSSI.

Results are grouped by IPv4 address, with the gateway shown separately
and up to 256 other addresses. Multiple addresses can belong to one device.
A new response never updates the saved inventory on its own. A discovery
session does not establish access-point association, a full list of clients
or physical presence. No device replies may also mean that isolation is
enabled or that the peers are asleep.

**Synthetic example.** With the phone at 192.0.2.10/24, a reply from the
gateway at 192.0.2.1 and two service types reported at 192.0.2.20 count
as one other address. These example addresses are reserved for documentation.
If 192.0.2.20 alone stops replying and returns, confirm it on the target
device. For a simulated router list, paste the following after a matching
synthetic observation. The unseen address will be excluded.

.. code-block:: text

    Nombre del dispositivo,Dirección IP
    Office printer,192.0.2.20
    Lounge screen,192.0.2.30

Run the offline checks from the Android project directory.

.. code-block:: bash

    gradle :app:testDebugUnitTest --tests '*DeviceSightingsTest' --tests '*HomeLinkTest' \
        --tests '*ServiceDiscoveryTest' --tests '*SsdpRepliesTest' \
        --tests '*ConnectionDetailsTest' --tests '*PeerDetailsTest' --tests '*ReverseDnsTest' \
        --tests '*MdnsNameTest' --tests '*RouterNamesTest' --tests '*OcrTableTest' \
        --tests '*ReconnectCheckTest'

Sources
------------
* `Android Wi-Fi connection information <https://developer.android.com/reference/android/net/wifi/WifiInfo>`_
* `DNS PTR and compression <https://www.rfc-editor.org/rfc/rfc1035>`_
* `Multicast DNS queries and announcements <https://www.rfc-editor.org/rfc/rfc6762>`_
* `dnsmasq local TTL and lease replies <https://thekelleys.org.uk/dnsmasq/docs/dnsmasq-man.html>`_
* `ML Kit text recognition <https://developers.google.com/ml-kit/vision/text-recognition/v2/android>`_
* `Android network service discovery <https://developer.android.com/reference/android/net/nsd/NsdManager>`_
* `Android network-bound sockets <https://developer.android.com/reference/android/net/Network>`_
* `UPnP Device Architecture <https://openconnectivity.org/developer/specifications/upnp-resources/upnp/>`_
* `Android ScanResult reference <https://developer.android.com/reference/android/net/wifi/ScanResult>`_
  defines the received-power level, frequency and monotonic observation timestamp.
* `Android Wi-Fi scanning overview <https://developer.android.com/develop/connectivity/wifi/wifi-scan>`_
  documents permissions, freshness and throttling.
* `NIST Wi-Fi sensing research <https://www.nist.gov/publications/ieee-80211bf-enabling-widespread-adoption-wi-fi-sensing>`_
  describes sensing as a separate use of wireless measurements.
* `ARCore raw depth <https://developers.google.com/ar/develop/java/depth/raw-depth>`_
  explains confidence, depth coordinates and update rates.
* `ARCore depth and image coordinates <https://developers.google.com/ar/develop/java/depth/developer-guide>`_
* `ML Kit pose detection <https://developers.google.com/ml-kit/vision/pose-detection>`_
* `Android ML Kit input orientation <https://developers.google.com/ml-kit/vision/pose-detection/android>`_

Validation status
----------------------
Automated tests check schema rejection, CSV interoperability, group isolation,
exact-position and symmetric IDW cases, duplicate handling, unknown regions and
end-to-end CLI behavior. Android CI builds the app and runs lint and JVM tests for
serialization, comparisons, simulated transfers, client assignments, spatial
interpolation, direction rejection, depth sampling and point-cloud export.
No on-site measurements, RF calibration or physical-phone acceptance results
are supplied in this initial version. AI assisted development; inspect evidence
and validate on your own hardware before relying on conclusions.
