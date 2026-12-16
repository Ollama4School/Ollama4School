---
title: Comparing models
---

# Comparing models

`tools\Compare-Models.ps1` tests several models one after another on the PC it runs on and reports **accuracy**, **Hebrew quality** and **speed**. Run it on one of the real lab PCs, with nothing else heavy running (it warns if the CPU is busy).

It needs Windows PowerShell 5.1 or newer and a running Ollama (the one installed by Ollama4School works). No administrator rights and no Python.

## Run it

```powershell
cd tools
powershell -ExecutionPolicy Bypass -File .\Compare-Models.ps1
```

Default models: `llama3.2`, `gemma4:e2b`, `gemma4:e4b`, `qwen3.5:4b`. Useful options:

| Option | Meaning |
|---|---|
| `-Models a,b,c` | Models to compare, in order |
| `-Pull` | Download models that are not installed yet |
| `-PromptLimit 4` | Only the first N prompts (quick check) |
| `-MaxTokens 400` | Cap per answer; reaching it is reported as *truncated* |
| `-Threads 4` | Limit CPU threads |
| `-UseGpu` | Allow the GPU (default is CPU only, like the school PCs) |
| `-Think` | Let reasoning models think before answering (slower) |
| `-PromptFile` | Your own prompts (same format as `tools\model-test-prompts.json`) |

## What it measures

For each model it unloads everything, measures a **cold start**, then asks every prompt with temperature 0:

| Column | Meaning |
|---|---|
| Accuracy | The answer contains the expected facts or numbers (checked automatically) |
| Hebrew clean | Answered in Hebrew (80%+ Hebrew letters), no English words, no repetition loop, not cut off |
| English leaks / Loops / Truncated | Counts of those problems |
| Cold load (s) | Time to load the model into memory |
| First token (s) | Wait until the answer starts appearing |
| Tokens/s | Generation speed |
| Avg answer (s) | Whole answer, from asking to the last token |

## Results

Each run writes a folder `tools\results\<date-time>\`:

- `summary.md` – the table above
- `answers.md` – every answer side by side per prompt, with an empty **Hebrew 1–5** column to grade by hand. The automatic *Hebrew clean* check is a filter, not a grade; read the answers.
- `results.csv` / `results.json` – all numbers

To add prompts, edit `tools\model-test-prompts.json`: each entry has an `id`, `category`, `prompt` and `expect`, a list of regular expressions that must all match the answer.
