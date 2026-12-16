---
title: Troubleshooting
---

# Troubleshooting

| Problem | Cause and fix |
|---|---|
| `connect` throws "can't reach" / no PCs found | Check the PC is on and finished its first model download (`C:\Ollama4School\ollama4school.log`). Test `curl http://<pc-ip>:11434/api/version` |
| Discovery finds nothing, but IPs work | The Wi-Fi blocks multicast or isolates clients (common on guest networks). Use fixed URLs with `connect(ctx, urls...)` and DHCP reservations |
| Only one PC is found though several run | Old installs all advertise `OLLAMA_SERVER`. Re-run `Install.cmd` on each so names are unique |
| Discovery fails on a PC in a "Public" network | mDNS is blocked on Public networks. Keep `-SetPrivateNetwork $true` or set the network to Private |
| Android 17: a system "choose a device" window appears, or only one PC / no PC is found | The app targets SDK 37+ and does not have the `ACCESS_LOCAL_NETWORK` permission, so Android blocks the subnet scan and remembered PCs. Ask for `Ollama4School.missingPermissions(this)` before `connect` (see [Android guide, Stage 4b](android-guide.md#stage-4b-ask-for-local-network-access-android-17-and-newer)). If the user refused twice, turn it on in Settings → Apps → *app* → Permissions → Nearby devices |
| Phone is on the school Wi-Fi but requests fail with `failed to connect ... from /10.x.x.x` (a mobile-data address) | Weak or no-internet Wi-Fi made Android switch its default network to mobile data. Version alpha14+ sends traffic to the PCs over the Wi-Fi anyway; on older versions turn off mobile data or "Switch to mobile data" while testing |
| `Cleartext HTTP traffic not permitted` | Add `android:usesCleartextTraffic="true"` to `<application>` |
| Gradle: `No matching variant of com.github.Ollama4School:Ollama4School ... library elements 'aar'` | The library is an Android library (`.aar`). Your project is a plain Java/Kotlin JVM project (`java` plugin, no Android plugin). Use it from an Android app module (`com.android.application`, `minSdk 21+`). To use it from a plain JVM project, see "Using the library outside Android" in the [Android guide](android-guide.md) |
| `NetworkOnMainThreadException` | Every call blocks; run it on a background thread |
| Answers are slow | Normal on CPU: several seconds per reply. Add more PCs, or use a smaller model (`-Model gemma4:e2b`) |
| First start takes very long | The model is being downloaded; wait for the log to say it is loaded |
| App can't connect to a PC from another PC | Firewall rule for TCP 11434 is missing; re-run `Install.cmd` |
| Works on a phone, not in the Android Emulator | The emulator has no real LAN. Start Ollama on your PC and run `adb reverse tcp:11434 tcp:11434`; the library then connects to `127.0.0.1:11434`. (`10.0.2.2` does not work on emulators whose default network is the virtual Wi-Fi.) |
| Which model is a PC using? | Run `OllamaServer.ps1 -Status` on it. Change it with `-SetModel <name>` |

Still stuck? Open an issue at <https://github.com/Ollama4School/Ollama4School/issues> with the log file contents.
