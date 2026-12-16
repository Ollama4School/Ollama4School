# Ollama4School

Private AI for schools: Windows PCs run [Ollama](https://ollama.com) and announce themselves on the Wi-Fi; Android apps find them automatically and spread students' questions across them.

- **Manual:** https://ollama4school.gitbook.io/ollama4school
- **Windows Server Installer:** Download `Ollama4School.msi` from [Releases](https://github.com/Ollama4School/Ollama4School/releases/latest) (or run `Install.cmd` / `OllamaServer.ps1`)
- [`installer/`](installer) – WiX `.msi` installer source
- [`android/`](android) – Java library
- [`tools/`](tools) – `Compare-Models.ps1`: compare models for accuracy, Hebrew and speed on a lab PC
- [`examples/`](examples) – sample chat screen and code snippets
- **[`Ollama4SchoolApp`](https://github.com/Ollama4School/Ollama4SchoolApp)** – full Android chat app built with this library (auto-discovery, load balancing, streaming with collapsible thinking tabs, saved chat history, and custom system prompts)
- [`docs/`](docs) – manual source (synced to GitBook)

## Add the library to an Android app

No login needed. Add JitPack to `settings.gradle.kts`, then the dependency to `app/build.gradle.kts`:

```kotlin
maven { url = uri("https://jitpack.io") }                                   // in dependencyResolutionManagement.repositories
implementation("com.github.Ollama4School:Ollama4School:v1.0.0-alpha14")     // in dependencies
```

**Android 17+ (`targetSdk` 37):** the app must ask the user for "local network" access (`ACCESS_LOCAL_NETWORK`) before connecting, or Android shows a device picker and only one PC (or none) is found. Use `Ollama4School.missingPermissions(this)`; see Stage 4b of the guide.

Step-by-step instructions are in the [Android guide](https://ollama4school.gitbook.io/ollama4school/android-guide).
