# Pixel traffic check

Use a synthetic conversation. Record the app commit, APK SHA-256, device, OS,
model availability, radio state and time window. Keep prompts and private notes
out of shared reports.

1. Start with the model already installed. Run `/stats reset` and then
   `/stats` after an idle interval. Record the app's sent and received bytes.
2. Reset again. Run `/bid sell=120 fees=18 ship=20 profit=30 premium=25% ask=43`,
   then `/stats`. Expect PASS and a $41 limit. Record any traffic and verify
   that no download was requested.
3. Repeat for one ordinary synthetic question and one `/review` in airplane
   mode with Wi-Fi off. Repeat with connectivity available and compare to idle.
4. Treat unavailable counters, process restarts and unrelated background work
   as inconclusive. Repeat with a fresh baseline.

Only the two explicit stats commands sample Android's app UID counters.
Model download requests are counted separately during the measurement window.
No history, destinations, device identifiers or byte counts are persisted.
A zero delta cannot establish absence of external connections. These counters
cannot separate WAN from LAN, attribute traffic to a specific answer, measure
Bluetooth, or observe model service traffic under a different UID. A separate
device network trace is required to verify external traffic.

[Android TrafficStats](https://developer.android.com/reference/android/net/TrafficStats)
