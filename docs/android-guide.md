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
| [5b. Jetpack Compose](#stage-5b-jetpack-compose) | The same thing with Compose and a ViewModel |
| [6. Streaming, Stop, New chat](#stage-6-stream-stop-and-reset) | Better user experience |
| [7. Test it](#stage-7-test-it) | On a phone, or the emulator |

## Stage 1: Prerequisites

- At least one school PC set up as in [Server setup](server-setup.html). **Check:** `curl http://<pc-ip>:11434/api/version` prints a version.
- Android Studio (any recent version) with an app project. Jetpack Compose projects work the same as View projects.
- App `minSdk` 21 or higher (the library requires it).
- An internet connection on your development machine for the first Gradle sync.

No account, login or token is needed to download the library.

## Stage 2: Add the JitPack repository

The library is published through [JitPack](https://jitpack.io/#Ollama4School/Ollama4School), which builds it straight from the GitHub release tag.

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
    implementation("com.github.Ollama4School:Ollama4School:v1.0.0-alpha3")
    // ...your other dependencies
}
```

- The version is the git tag of the release, **including the `v`**. See the [releases](https://github.com/Ollama4School/Ollama4School/tags) for the newest one.
- Groovy DSL: `implementation 'com.github.Ollama4School:Ollama4School:v1.0.0-alpha3'`
- Version catalog (`gradle/libs.versions.toml`): add `ollama4school = { module = "com.github.Ollama4School:Ollama4School", version = "v1.0.0-alpha3" }` under `[libraries]` and use `implementation(libs.ollama4school)`.
- OkHttp and Gson come along automatically; do not add them yourself.

Click **Sync Project with Gradle Files**.

**Check:** the sync succeeds, and `import com.ollama4school.Ollama4School` is no longer red in a Java or Kotlin file. The first time a version is requested JitPack may need up to a few minutes to build it; if the sync fails with "Could not find", wait a minute and sync again.

Prefer to build it yourself? Run `./gradlew publishToMavenLocal` in the `android` folder (JDK 17+, Android SDK), add `mavenLocal()` to your repositories and use `io.github.yojob:ollama4school:<version>` instead.

## Stage 4: Allow network access (manifest)

In **`app/src/main/AndroidManifest.xml`** the app needs the internet permission, and Ollama uses plain `http://`, so cleartext traffic must be allowed:

```xml
<uses-permission android:name="android.permission.INTERNET" />

<application
    android:usesCleartextTraffic="true"
    ... >
```

The library adds its other permissions (network state and multicast, used for discovery) automatically.

**Check:** the app still builds and starts.

## Stage 5: Connect and ask

All library calls **block** until the AI answers, so never call them on the main thread. Connect once (for example when the screen opens) and reuse the `Ollama4School` object.

```java
ExecutorService io = Executors.newSingleThreadExecutor();

io.execute(() -> {
    try {
        Ollama4School ai = Ollama4School.connect(this);   // finds all PCs, ~3 s
        ai.setSystemPrompt("You are a patient tutor for middle-school students.");

        OllamaOkHttpClient.Reply r = ai.ask("What is photosynthesis?");
        runOnUiThread(() -> answerView.setText(r.content));
    } catch (IOException e) {
        runOnUiThread(() -> answerView.setText("Can't reach the AI server: " + e.getMessage()));
    }
});
```

**Check:** on a phone connected to the school Wi-Fi, the answer appears after a few seconds. If you see "Can't reach the AI server", see [Troubleshooting](troubleshooting.html).

## Stage 5b: Jetpack Compose

Use this instead of Stage 5 in a Compose app. The ViewModel owns the connection, so it survives screen rotation.

You need the ViewModel Compose helper (new Compose projects already have it). If `viewModel()` is red, add to `app/build.gradle.kts`:

```kotlin
implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
```

**ChatViewModel.kt**

```kotlin
import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ollama4school.Ollama4School
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    var answer by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set

    private var ai: Ollama4School? = null

    fun ask(question: String) {
        if (busy) return
        busy = true
        answer = ""
        viewModelScope.launch(Dispatchers.IO) {          // library calls block: never on Main
            try {
                val client = ai ?: Ollama4School.connect(getApplication<Application>()).also {
                    it.setSystemPrompt("You are a patient tutor for middle-school students.")
                    ai = it
                }
                client.askStream(question) { token -> answer += token }
            } catch (e: IOException) {
                answer = "Can't reach the AI server: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    fun stop() { ai?.cancel() }                          // the running ask ends with an IOException

    fun newChat() {
        ai?.reset()
        answer = ""
    }
}
```

**ChatScreen.kt**

```kotlin
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun ChatScreen(vm: ChatViewModel = viewModel()) {
    var question by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            label = { Text("Ask a question") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.ask(question) }, enabled = !vm.busy && question.isNotBlank()) { Text("Ask") }
            OutlinedButton(onClick = vm::stop, enabled = vm.busy) { Text("Stop") }
            OutlinedButton(onClick = vm::newChat, enabled = !vm.busy) { Text("New chat") }
        }
        Text(vm.answer, Modifier.weight(1f).verticalScroll(rememberScrollState()))
    }
}
```

Call it from `MainActivity`:

```kotlin
setContent {
    MaterialTheme { Surface { ChatScreen() } }
}
```

**Check:** type a question and tap **Ask**. The answer appears word by word; **Stop** cancels it and **New chat** clears the conversation.

## Stage 6: Stream, Stop and reset

These are already part of the Compose example above. For Views:

```java
// Show the answer while it is being written (callbacks arrive on a background thread)
ai.askStream("And what is respiration?", token ->
        runOnUiThread(() -> answerView.append(token)));

// Stop button: the blocked ask/askStream call then throws an IOException
stopButton.setOnClickListener(v -> ai.cancel());

// New conversation (the system prompt is kept)
ai.reset();
```

- `ask` and `askStream` remember the conversation. If a request fails, the question is removed from the history so you can simply retry.
- To also receive the model's reasoning, implement `StreamListener.onThinking`.

## Stage 7: Test it

- **Real phone** on the school Wi-Fi: use `connect(ctx)`. This is the normal setup.
- **Emulator** cannot see LAN mDNS. If Ollama runs on your development PC use `connect(ctx, "http://10.0.2.2:11434")`.
- **Fixed PCs instead of discovery** (for example when the Wi-Fi blocks multicast):

```java
Ollama4School.connect(ctx, "http://192.168.1.20:11434", "http://192.168.1.21:11434");
```

A full sample app is in the [examples](examples.html).
