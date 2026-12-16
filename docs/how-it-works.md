---
title: How it works
---

# How it works

## Discovery

Each server PC announces itself over mDNS/DNS-SD as `OLLAMA_SERVER-<COMPUTERNAME>._ollama._tcp` on port 11434, with the model name in its TXT record. `Ollama4School.connect` runs three searches at once (Android's `NsdManager`, the PCs that worked last time, and a fast non-blocking scan of the local subnet) and returns about half a second after the first PC answers. `refreshServers` then collects any others.

**Android 17 local network protection.** On Android 17+, apps that target SDK 37+ may only open connections to local-network addresses after the user grants `ACCESS_LOCAL_NETWORK`. Without it, the subnet scan and the remembered PCs are blocked, and mDNS goes through a system device picker that hands the app only the one PC the user chooses. With the permission granted, all three searches work as described above. Apps request it with `Ollama4School.missingPermissions(context)` (see the [Android guide](android-guide.md#stage-4b-ask-for-local-network-access-android-17-and-newer)).

**Wi-Fi vs. mobile data.** When the school Wi-Fi is weak or has no internet, Android may make mobile data the default network while the phone stays connected to the Wi-Fi. Unbound sockets would then leave over mobile data and never reach `192.168.x.x`. The library therefore binds the scan, the probes and all requests to the Wi-Fi/Ethernet network whenever one is connected.

On the Android Emulator there is no LAN, so none of this applies: the library connects to the development PC at `127.0.0.1:11434` (after `adb reverse tcp:11434 tcp:11434`) or `10.0.2.2:11434`.

## Models

Every PC serves the same model (default `gemma4:e4b`) and keeps it loaded in memory. `Ollama4School.connect` uses the model a PC has loaded; `listModels()` offers the models installed on every connected PC, loaded ones first. See [Choosing a model](models.md).

## Load balancing

Ollama answers one request at a time per PC; other requests wait in that PC's queue. Phones can't see each other, so there is no central coordinator. Instead each question is sent to **two** PCs at once. The first PC to start answering wins and the other request is cancelled; Ollama drops a cancelled request from its queue without doing any work. No PC sits idle while a student waits.

Set `pool().setFanout(1)` for a plain random choice.

## Failures

| Situation | Behaviour |
|---|---|
| PC off or unreachable | Connection fails within 5 s, another PC takes the question; the PC is skipped for 30 s |
| PC sleeps or hangs while a request waits | Checked every 15 s; the question moves to another PC (≈18 s worst case) |
| PC dies while streaming an answer | `ask` throws `IOException`; the student can ask again |

## Capacity

Each PC produces a few tokens/s on its CPU (model- and CPU-dependent; see the model comparison in `docs/models.md`). With N PCs, roughly N students are served at once; the rest queue. `askStream` lets students watch the answer appear.
