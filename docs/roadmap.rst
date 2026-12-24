Roadmap
============

Implemented foundation
---------------------------
Versioned CSV, Android signal surveys and Wi-Fi-bound HTTPS tests, Python analysis,
local device inventory and layout, per-radio coverage maps, optional ARCore
point clouds, synthetic gallery, reproducible checks and optional Pages.

Next: field-validated coverage
-----------------------------------
Collect a real 50 m survey; compare repeated observations with one device,
record plan coordinates and label the main router/extenders. Add floor-plan
alignment, surveyed polygons, explicit obstacles and interpolation validation
against held-out positions. Cross-check the on-phone arrow against repeat
walks and test room tracking drift against measured reference distances.

Next: connection reliability
---------------------------------
Add explicit local-gateway latency/loss and controlled LAN throughput probes.
The current Android Internet test requires Wi-Fi. Keep RF strength, LAN quality,
Internet service quality and extender upstream telemetry as distinct quantities.
Add supported router connectors only after their actual APIs are identified.

Research track: CSI sensing
--------------------------------
Add hardware capability discovery, licensed datasets, calibration protocols and
reproducible baselines before interpreting CSI. Treat presence/motion sensing,
localization and 3D geometry reconstruction as different problems. No claim of
LiDAR-quality maps or generic-router support is made by this roadmap.
