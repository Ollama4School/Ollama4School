# Ollama4School

Private AI for schools: Windows PCs run [Ollama](https://ollama.com) and announce themselves on the Wi-Fi; Android apps find them automatically and spread students' questions across them.

- **Manual:** https://ollama4school.gitbook.io/ollama4school (also on GitHub Pages: https://ollama4school.github.io/Ollama4School/)
- `OllamaServer.ps1` / `Install.cmd` – server installer
- [`android/`](android) – Java library
- [`examples/`](examples) – sample chat app and code snippets
- [`docs/`](docs) – manual source (synced to GitBook)

## Add the library to an Android app

No login needed. Add JitPack to `settings.gradle.kts`, then the dependency to `app/build.gradle.kts`:

```kotlin
maven { url = uri("https://jitpack.io") }                                   // in dependencyResolutionManagement.repositories
implementation("com.github.Ollama4School:Ollama4School:v1.0.0-alpha3")     // in dependencies
```

Step-by-step instructions (including Jetpack Compose) are in the [Android guide](https://ollama4school.gitbook.io/ollama4school/android-guide).
