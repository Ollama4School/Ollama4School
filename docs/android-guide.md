---
title: Android app guide
---

# Android app guide

Follow the stages in order. Each stage ends with a **Check** so you know it worked before moving on.

| Stage | What you do |
|---|---|
| [1. Prerequisites](#stage-1-prerequisites) | Make sure the server PCs and your tools are ready |
| [2. Add the repository](#stage-2-add-the-jitpack-repository) | Tell Gradle where to download the library |
| [3. Add the dependency](#stage-3-add-the-dependency) | One line in the app module |
| [4. Manifest](#stage-4-allow-network-access-manifest) | Allow the network traffic Ollama needs |
| [5. Ask a question](#stage-5-connect-and-ask) | Plain Android (Views) code |
| [6. Streaming, Stop, New chat](#stage-6-stream-stop-and-reset) | Better user experience |
| [7. Test it](#stage-7-test-it) | On a phone, or the emulator |

## Stage 1: Prerequisites

- At least one school PC set up as in [Server setup](server-setup.md). **Check:** open `http://<pc-ip>:11434/api/version` in a browser (or run `curl http://<pc-ip>:11434/api/version`) — you should see a JSON version number.
- Android Studio (any recent version). When creating a new project, choose **Empty Views Activity**, language **Java**, and **Minimum SDK 21** (or higher). *(Do not pick the default Jetpack Compose template if you are following the Java code below.)*
- An internet connection on your development machine for the first Gradle sync.

No account, login or token is needed to download the library.

## Stage 2: Add the JitPack repository

The library is published through [JitPack](https://jitpack.io/#Ollama4School/Ollama4School), which builds it straight from the GitHub release tag.

> **Which Gradle files do I have?** Look in the left sidebar under **Gradle Scripts**: if your files end in `.kts` (`settings.gradle.kts`, `build.gradle.kts`), use the Kotlin DSL snippets below. If they do not end in `.kts` (`settings.gradle`, `build.gradle`), use the Groovy DSL snippets. If you see `libs.versions.toml`, use the Version catalog option in Stage 3.

Open **`settings.gradle.kts`** (project root) and add the `maven` line inside `dependencyResolutionManagement`:

```kotlin
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }   // <- add this line
    }
}
```

<details>
<summary>Groovy DSL (<code>settings.gradle</code>) or an older project</summary>

```groovy
// settings.gradle
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url 'https://jitpack.io' }
    }
}
```

Older projects have no `dependencyResolutionManagement` block. Add the same `maven { url 'https://jitpack.io' }` line to `allprojects { repositories { ... } }` in the root `build.gradle` instead.

</details>

**Check:** the file still has the `google()` and `mavenCentral()` lines, and you added only the JitPack line.

## Stage 3: Add the dependency

Open **`app/build.gradle.kts`** and add one line to `dependencies`:

```kotlin
dependencies {
    implementation("com.github.Ollama4School:Ollama4School:v1.0.0-alpha13")
    // ...your other dependencies
}
```

- The version is the git tag of the release, **including the `v`**. See the [releases](https://github.com/Ollama4School/Ollama4School/tags) for the newest one.
- Groovy DSL: `implementation 'com.github.Ollama4School:Ollama4School:v1.0.0-alpha13'`
- Version catalog (`gradle/libs.versions.toml`): add `ollama4school = { module = "com.github.Ollama4School:Ollama4School", version = "v1.0.0-alpha13" }` under `[libraries]` and use `implementation(libs.ollama4school)`.
- OkHttp and Gson come along automatically; do not add them yourself.

Click **Sync Project with Gradle Files**.

**Check:** the sync succeeds, and `import com.ollama4school.Ollama4School` is no longer red in a Java or Kotlin file. The first time a version is requested JitPack may need up to a few minutes to build it; if the sync fails with "Could not find", wait a minute and sync again.

Prefer to build it yourself? Run `./gradlew publishToMavenLocal -PreleaseVersion=v1.0.0` in the `android` folder (JDK 17+, Android SDK), add `mavenLocal()` to your repositories, and use `io.github.yojob:ollama4school:1.0.0` instead (without `-PreleaseVersion`, it publishes `1.0.0-SNAPSHOT`).

## Stage 4: Allow network access (manifest)

In **`app/src/main/AndroidManifest.xml`**, allow plain `http://` connections on the school Wi-Fi (`usesCleartextTraffic="true"`):

```xml
<uses-permission android:name="android.permission.INTERNET" />

<application
    android:usesCleartextTraffic="true"
    ... >
```

The library merges its required permissions (`INTERNET`, network state, and multicast, used for automatic PC discovery) automatically.

**Check:** the app still builds and starts.

## Stage 5: Connect and ask

Android blocks network calls on the main (UI) thread, and crashes if you update a `TextView` from a background thread. Because every library call **blocks** until the AI answers:
- Run `connect`, `ask`, and `askStream` inside `io.execute(...)` (a background thread).
- Update the screen inside `runOnUiThread(...)`.

Store `io` and `ai` as fields on your `Activity` so you can connect once in `onCreate` and reuse `ai` when buttons are clicked (see [`ChatActivity.java`](https://github.com/Ollama4School/Ollama4School/blob/main/examples/ChatActivity.java) for a full example):

<details>
<summary>Imports for <code>MainActivity.java</code></summary>

```java
import com.ollama4school.Ollama4School;
import com.ollama4school.OllamaOkHttpClient;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
```

</details>

```java
private final ExecutorService io = Executors.newSingleThreadExecutor();
private volatile Ollama4School ai;

// Inside onCreate (after findViewById for answerView):
io.execute(() -> {
    try {
        Ollama4School client = Ollama4School.connect(MainActivity.this);   // finds all PCs, typically in about a second
        client.setSystemPrompt("You are a patient tutor for middle-school students.");
        ai = client;

        OllamaOkHttpClient.Reply r = ai.ask("What is photosynthesis?");
        runOnUiThread(() -> answerView.setText(r.content));
    } catch (IOException e) {
        runOnUiThread(() -> answerView.setText("Can't reach the AI server: " + e.getMessage()));
    }
});
```

> **Testing on the Android Emulator?** The emulator has no real LAN, so the library looks for Ollama on the development PC instead. Start Ollama on that PC and run once, in a terminal: `adb reverse tcp:11434 tcp:11434`. Then the normal `Ollama4School.connect(MainActivity.this)` works unchanged (it connects to `127.0.0.1:11434`, and also tries `10.0.2.2:11434`).

**Check:** on a phone connected to the school Wi-Fi (or on the emulator after `adb reverse`), the answer appears after a few seconds. If you see "Can't reach the AI server", see [Troubleshooting](troubleshooting.md).

## Stage 6: Stream, Stop and reset

```java
// Show the answer word by word while it is being written (runs on a background thread)
io.execute(() -> {
    try {
        ai.askStream("And what is respiration?", token ->
                runOnUiThread(() -> answerView.append(token)));
    } catch (IOException e) {
        runOnUiThread(() -> answerView.append("\nStopped: " + e.getMessage()));
    }
});

// Stop button: the blocked ask/askStream call then throws an IOException
stopButton.setOnClickListener(v -> {
    if (ai != null) ai.cancel();
});

// New conversation (the system prompt is kept)
newChatButton.setOnClickListener(v -> {
    if (ai != null) ai.reset();
    answerView.setText("");
});
```

- `ask` and `askStream` remember the conversation. If a request fails, the question is removed from the history so you can simply retry.
- To also receive the model's reasoning, implement `StreamListener.onThinking`.
- To let the user choose a model, call `ai.listModels()` (on a background thread). It returns the models installed on every connected PC, those loaded in memory first, then the rest alphabetically. Pass the chosen `ModelInfo.name` to `ai.setModel(...)`.
- In `onDestroy()`, clean up any running request and background thread:

```java
@Override
protected void onDestroy() {
    super.onDestroy();
    if (ai != null) ai.cancel();
    io.shutdownNow();
}
```

## Stage 7: Test it

- **Real phone** on the school Wi-Fi: use `connect(ctx)`. This is the normal setup.
- **Emulator**: run `adb reverse tcp:11434 tcp:11434` with Ollama running on your development PC, then use `connect(ctx)` as usual.
- **Fixed PCs instead of discovery** (for example when the Wi-Fi blocks multicast):

```java
Ollama4School.connect(ctx, "http://192.168.1.20:11434", "http://192.168.1.21:11434");
```

A full sample app is in the [examples](examples.md), or you can open the complete **[Ollama4SchoolApp](https://github.com/Ollama4School/Ollama4SchoolApp)** Android Studio project.

## Using the library outside Android

The dependency is an Android library (`.aar`), so it only resolves in an **Android** Gradle module (a project with the `com.android.application` or `com.android.library` plugin). A plain Java/Kotlin JVM project fails with *"No matching variant … library elements 'aar'"*.

To try the load balancing from a desktop JVM, put `okhttp`, `gson` and the library's `classes.jar` (inside the `.aar`) on the classpath and use `OllamaPool` directly, as in `examples/ConsoleExample.java`. `Ollama4School.connect(context)` and automatic discovery need Android.
