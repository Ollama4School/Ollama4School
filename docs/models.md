---
title: Choosing a model
---

# Choosing a model

The default model is **`gemma4:e4b`**, with **`gemma4:e2b`** as the lighter option. Both are served by Ollama and need no GPU. The school PCs this was tuned for have a 4-core 8th-gen i5, 16 GB RAM and 512 GB storage.

| Model | Download | Hebrew | Notes |
|---|---|---|---|
| **`gemma4:e4b`** (default) | ~6.6 GB | Best: fluent, natural, correct on all test prompts | Recommended |
| `gemma4:e2b` | ~4.6 GB | Very good, correct on all test prompts | Faster; use if answers feel slow |
| `qwen3.5:4b` | ~3.3 GB | Acceptable, some invented words | |
| `qwen3.5:9b` | ~6.6 GB | Good grammar, but got facts wrong | Slow on CPU |
| `qwen3.5:2b` | ~2.7 GB | Weak, several wrong answers | |
| `llama3.2` (3B) | ~2.0 GB | Poor grammar, rambles | |
| `lfm2.5:8b` | ~5.2 GB | Reasons in English before answering | Not suited to Hebrew |

Quality was judged on 14 Hebrew prompts (facts, arithmetic, Hebrew language, a tutoring explanation). Speed depends heavily on the CPU, so measure it on your own PCs with the comparison script described in [Comparing models](compare-models.md).

## Using a model

- Install: `OllamaServer.ps1 -Install -Model gemma4:e2b`, or change it later with `-SetModel gemma4:e2b` (see [Server setup](server-setup.md)).
- Use the same model on every PC.
- In an app, `ai.listModels()` returns the models installed on every connected PC, loaded ones first, and `ai.setModel(name)` selects one.
