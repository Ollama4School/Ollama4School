---
title: Home
---

# Ollama4School Manual

Ollama4School lets students on Android phones and tablets chat with an AI that runs on **your own school PCs**. Nothing leaves the building, and no IP addresses are typed in.

The latest version of this manual is at <https://ollama4school.gitbook.io/ollama4school>.

It has two parts:

| Part | What it is |
|---|---|
| **Server** (`OllamaServer.ps1`, `Install.cmd`) | Installs [Ollama](https://ollama.com) on a Windows PC, starts it at every boot and announces it on the Wi-Fi |
| **Android library** (`com.ollama4school`) | Finds every such PC automatically and spreads students' questions across them |

## Contents

1. [Server setup](server-setup.md) – prepare the PCs
2. [Android app guide](android-guide.md) – add the library to an app
3. [API reference](api-reference.md) – every class and method
4. [Choosing a model](models.md) and [Comparing models](compare-models.md) – default model and how to test others on your PCs
5. [Examples](examples.md) – ready-to-copy code
6. [How it works](how-it-works.md) – discovery and load balancing
7. [Troubleshooting](troubleshooting.md)

## Quick start

1. On each school PC, double-click `Install.cmd` and accept the admin prompt.
2. Add the JitPack repository (no login needed) and `implementation("com.github.Ollama4School:Ollama4School:v1.0.0-alpha14")` to your app (see the [Android guide](android-guide.md), which walks through it stage by stage).
   On Android 17+ also ask for local network access once: `Ollama4School.missingPermissions(context)` (see [Stage 4b](android-guide.md#stage-4b-ask-for-local-network-access-android-17-and-newer)).
3. In the app:

```java
Ollama4School ai = Ollama4School.connect(context);
String answer = ai.ask("What is photosynthesis?").content;
```

Run this on a background thread – see the [Android guide](android-guide.md).
