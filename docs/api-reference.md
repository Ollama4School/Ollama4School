---
title: API reference
---

# API reference

Package `com.ollama4school`. All network methods block and throw `IOException`.

## Ollama4School

| Member | Description |
|---|---|
| `static connect(Context)` | Finds PCs by mDNS, a local subnet scan and remembered PCs, all at once; returns about 0.5 s after the first PC answers. On the Android Emulator it connects to the development PC (`127.0.0.1:11434` after `adb reverse`, or `10.0.2.2:11434`) |
| `static connect(Context, String... urls)` | Uses only the given PCs, e.g. `http://192.168.1.20:11434` |
| `refreshServers(Context)` | Searches again, waiting longer than `connect` so every PC is collected; keeps the conversation |
| `static forgetServers(Context)` | Clears remembered PCs |
| `static missingPermissions(Context)` | Runtime permissions still to request before `connect`: `{ACCESS_LOCAL_NETWORK}` on Android 17+ for apps targeting SDK 37+ that do not have it yet, otherwise an empty array |
| `static hasLocalNetworkPermission(Context)` | `true` if the app may reach PCs on the local network (always `true` before Android 17 or when `targetSdk` ≤ 36) |
| `LOCAL_NETWORK_PERMISSION` | `"android.permission.ACCESS_LOCAL_NETWORK"` |
| `ask(String)` | Sends a question, returns an `OllamaOkHttpClient.Reply` |
| `askStream(String, StreamListener)` | Same, delivering tokens as they are generated |
| `setSystemPrompt(String)` | Instructions for the model |
| `reset()` | New conversation, keeps system prompt |
| `cancel()` | Stops the current answer |
| `setThink(Boolean)` | Enable/disable/auto model reasoning |
| `listModels()` | Models installed on every connected PC as `ModelInfo(name, loaded)`; models loaded in memory first, then alphabetical |
| `setModel(String)` / `getModel()` | Model name, default `gemma4:e4b` |
| `getServers()` | URLs of PCs in use |
| `getLastServer()` | PC that answered last |
| `pool()` | The underlying `OllamaPool` |

### ModelInfo

`Ollama4School.ModelInfo` has `name` and `loaded` (true if a PC currently holds the model in memory, so it answers without a loading delay).

## OllamaOkHttpClient

Talks to a single PC.

- `Reply` – `content` (answer) and `thinking` (reasoning)
- `Message` – `Message.system/user/assistant(text)`
- `StreamListener` – `onContent(String)`, optional `onThinking(String)`
- `version()`, `chat(model, messages)`, `chatStream(model, messages, listener)`, `generate(model, prompt)`, `cancel()`, `setThink(Boolean)`

## OllamaPool

Plain Java load balancer across several PCs.

- `new OllamaPool(Collection<String> urls)`, `setServers(...)`, `getServers()`
- `chat(...)`, `chatStream(...)`, `cancel()`
- `setFanout(int)` – PCs a question is sent to at once (default 2; `1` = random PC)
- `lastServer()`, `stats()` – answers given per PC
- `setThink(Boolean)`

## OllamaServerFinder

- `SERVICE_TYPE` = `_ollama._tcp`
- `findAll(Context, long windowMs)` – list of `Server(name, url, model)`
- `findAll(Context, long windowMs, Listener, AtomicBoolean cancel)` – same, but reports each `Server` to the `Listener` as soon as it is resolved and returns early when `cancel` becomes true
- `find(Context, String name, long timeoutMs)` – one PC by name

## ThinkSplitter

Separates `<think>…</think>` reasoning from the final answer in a token stream. Used internally.
