# Wi-Fi Analyzer

**Created by [ASVA Consulting](https://asvaconsulting.com)** · Source-available, noncommercial

Reproducible Wi-Fi received-power surveys, analysis and maps. Inspired by
[OrbitalPV](https://github.com/julianascencio/orbital-pv): a modular Python library,
runnable examples, a Sphinx/PyData gallery, explicit evidence and automated checks.

## First working workflow

```bash
python -m venv .venv
source .venv/bin/activate  # Windows: .venv\Scripts\activate
python -m pip install -e '.[dev,docs]'
wifi-analyzer demo --output outputs/demo
# After exporting a real survey from the Android app:
wifi-analyzer report surveys/wifi-survey.csv --output outputs/my-survey --radius-m 8
```

The demo writes a **synthetic** 50 m property survey, four PNG maps and a JSON
summary linking each AP to its map. It models one router and three extenders only
as illustrative signal sources. It is not a measurement of any actual property.
No network connection, router credentials or hardware is needed for the demo.

## Android app

[Wi-Fi Analyzer](apps/android/README.md) runs on Android 8+ and opens on the **Wi-Fi map**.
**Continuous** shows a live graph of your connected radio. Set your start,
tap **Start walk** and keep the map open. Tap where you turn and use **Save
leg** to keep walking. Mark your final location and choose **Finish walk**.
The app estimates positions from steps or elapsed time between the points
you mark. The Wi-Fi readings are real. No camera or GPS is needed.

For phone location, switch to **Snapshot** and use **Scan here** at three
or more known spots at least 1 m apart with three common radios. **Locate
phone** compares fresh scans to the fixed spots and marks a clear match
for this handset. Walking estimates are excluded from calibration.
The app cannot detect a person elsewhere from ordinary signal strength.

Open **Speed tests** and use **Compare stops**
to check a fiber modem, a Wavlink repeater and one or more apartment extenders.
Stand beside each device, confirm the phone has switched access points, select
the stop and tap **Test**. The app compares real HTTPS downloads separately
from the phone's Wi-Fi link rate and received signal. Its suggested path is a
manual assumption. It cannot see the repeater's upstream connection.

* Speed tests use up to 20.254 MB of requested payload per run via Cloudflare
  (three runs by default). Cloudflare sees your public IP. Results stay local
  unless exported. No SSID, raw BSSID or position is sent with requests.
* **Devices** combines local UPnP replies, an optional home Wi-Fi ping check
  (Android 10+) and advertised services (Android 13+). Tap **Connection
  details** to inspect your radio, link rates and network configuration.
  Tap a result for local names, advertised services, device information
  and response time where available. Gateway replies appear separately.
  For an unnamed client, try **Identify by reconnecting** or review
  names from a pasted router list or a screenshot of that list.
  Sleeping or isolated clients can be invisible. Verify saved names and
  uplinks against the router and extender client lists.
* **Wi-Fi map** displays per-radio heatmaps and an arrow toward stronger
  coverage when readings support it. Mark points manually or choose **Scan
  room** on a compatible ARCore phone to see camera geometry and Wi-Fi
  readings together in 3D. Export a selected layer as CSV or PLY.
* **Person view** opens a simulated example without using the camera.
  Start the rear camera with permission to see one visible person's pose.
  Where ARCore depth supports an estimate, a gold dot shows their position
  relative to the phone. This view cannot see through walls. It does not
  use Wi-Fi sensing or save images, poses or locations.
* **Speed tests → Signal survey** opens the offline X/Y collector. It keeps its original
  `wifi-survey.csv` format for the Python report. The speed test exports a
  separate `wifi-path.csv`. Review both before sharing.
* The Android CI job runs lint and JVM tests and builds a debug APK. See the
  [phone guide](docs/mobile.rst) for installation, the test method and physical
  checks. There is no Play Store or iOS release.

## What it does / limits

- Strict versioned CSV import/export with UTC time, position, AP, frequency, RSSI and provenance.
- Summary statistics separated by floor, AP, frequency and measured/synthetic evidence.
- Sample maps with bounded inverse-distance interpolation; repeated positions use median RSSI.
- Two offline runnable gallery examples, CLI and a documented Python API.
- Android Wi-Fi download comparisons and optional, user-triggered coverage scans.

RSSI is received power in dBm, **not Mbps, transmit power or backhaul quality**.
Nearby AP scan results do not prove a device was connected to that AP. No speed,
packet-loss, noise-floor, channel-utilization or extender-uplink measurements are
invented from RSSI. Interpolation does not discover walls or guarantee coverage.
The room scan uses camera tracking. Ordinary Wi-Fi power cannot recover room
geometry, a transmitter bearing or an inventory of every connected device.

## Structure

| Path | Purpose |
|---|---|
| `src/wifi_analyzer/` | Survey schema, analytics, mapping, CLI |
| `apps/android/` | Android tests, device inventory, 2D and 3D mapping |
| `examples/` | Runnable, documented gallery cases |
| `tests/` | Schema, numerical, isolation and CLI regression tests |
| `docs/` | Methods, limitations, mobile workflow, API and roadmap |
| `.github/workflows/` | Python, Android, documentation and optional Pages checks |

## Development and gallery

```bash
ruff check .
ruff format --check .
mypy src/wifi_analyzer
pytest
python -m build
MPLBACKEND=Agg sphinx-build -W --keep-going -b html docs docs/_build/html
```

Open `docs/_build/html/index.html`. The documentation workflow uploads a preview
artifact for PRs. After merge, enable GitHub Pages with **GitHub Actions** as its
source and set repository variable `ENABLE_PAGES=true` to opt into deployment.
No Pages configuration or published package is assumed.

## Evidence and licensing

AI assisted this implementation. Tests establish software behavior, not field
accuracy. Synthetic demos and measured observations are kept distinct. See
[methods](docs/methods.rst), [mobile](docs/mobile.rst), and [roadmap](docs/roadmap.rst).

Original code and docs use the same **ASVA Noncommercial Software License 1.0**
as the reference repository. Commercial use requires separate written permission.
This is source-available, not OSI open source. Dependencies and third-party
materials retain their own terms. See [LICENSE](LICENSE) and [LICENSING.md](LICENSING.md).
