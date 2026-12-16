---
title: Server setup
---

# Server setup

Do this once on every PC that should answer questions. More PCs means more students served at the same time.

## Requirements

- Windows 10/11 (64-bit) with administrator rights
- Internet access for the first run (downloads Ollama and the model, several GB)
- PC and student devices on the same Wi-Fi/LAN

## Install

### Option A: Windows Installer (`.msi`) — recommended

1. Download **`Ollama4School.msi`** from the [latest GitHub Release](https://github.com/Ollama4School/Ollama4School/releases/latest).
2. Double-click **`Ollama4School.msi`** and accept the administrator prompt (if Windows SmartScreen appears, click **More info → Run anyway**).

For school IT / bulk silent deployment (GPO, Intune, or script):

```powershell
msiexec /i Ollama4School.msi /qn
# Optional custom model or service name:
msiexec /i Ollama4School.msi /qn MODEL=gemma4:e2b SERVICENAME=CLASSROOM_AI
```

### Option B: Script install

1. Copy the repository folder to the PC.
2. Double-click **`Install.cmd`** and accept the administrator prompt.

Both methods copy `OllamaServer.ps1` to `C:\Ollama4School` and register a scheduled task named `Ollama4School` that runs at every boot as SYSTEM – no one needs to log in.

On each boot the script:

1. Downloads Ollama to `C:\Ollama` if missing
2. Opens TCP 11434 in the firewall and allows mDNS (UDP 5353)
3. Starts `ollama serve` on `0.0.0.0:11434`
4. Pulls the model (default `gemma4:e4b`) and loads it into memory
5. Announces the PC on the network as `_ollama._tcp`
6. Re-announces when the IP changes and restarts Ollama if it stops

The first start takes a while because of the model download. Progress is written to `C:\Ollama4School\ollama4school.log`.

## Options

Run from an elevated PowerShell:

```powershell
# Different model and name
powershell -ExecutionPolicy Bypass -File .\OllamaServer.ps1 -Install -Model gemma4:e2b -ServiceName CLASSROOM_AI
```

| Parameter | Default | Meaning |
|---|---|---|
| `-Install` | | Install and register the boot task |
| `-SetModel <name>` | | Change the served model **without reinstalling** (admin). The running server pulls and loads it within ~30 s, unloads the old one and re-advertises. Stored in `C:\Ollama4School\config.json`, which wins over the `-Model` baked into the boot task |
| `-Status` | | Show configured model, model in memory, installed models, LAN address, task state and last log lines (no admin needed) |
| `-Uninstall` | | Remove the task and firewall rules (keeps `C:\Ollama` and the models) |
| `-Model` | `gemma4:e4b` | Model to download and serve |
| `-ServiceName` | `OLLAMA_SERVER-<COMPUTERNAME>` | Name shown on the network; must be unique per PC |
| `-Port` | `11434` | TCP port |
| `-OllamaDir` | `C:\Ollama` | Where Ollama and models are stored |
| `-InstallDir` | `C:\Ollama4School` | Where the script and log live |
| `-SetPrivateNetwork` | `$true` | Switch "Public" networks to "Private" (mDNS is blocked on Public) |

Use the same `-Model` on every PC.

## Change the model or check a PC

Change the served model on an installed PC without reinstalling (elevated PowerShell):

```powershell
powershell -ExecutionPolicy Bypass -File C:\Ollama4School\OllamaServer.ps1 -SetModel gemma4:e2b
```

The running server downloads and loads the new model (within about 30 seconds, longer for a large download), then unloads the old one and announces the new model. The choice is stored in `C:\Ollama4School\config.json` and survives reboots.

See what a PC is doing (no administrator rights needed):

```powershell
powershell -ExecutionPolicy Bypass -File C:\Ollama4School\OllamaServer.ps1 -Status
```

It shows the configured model, the model in memory, installed models, the LAN address, the state of the boot task and the last log lines. To choose a model, see [Choosing a model](models.md).

## Check that it works

From any computer on the network:

```
curl http://<pc-ip>:11434/api/version
```

You should get a JSON version number.

## Uninstall

```powershell
powershell -ExecutionPolicy Bypass -File .\OllamaServer.ps1 -Uninstall
```

## Tips

- Give each PC a DHCP reservation so its address stays the same.
- PCs installed with an old script version all advertise `OLLAMA_SERVER`; run `-Install` again on them so each name is unique.
- Faster CPUs and more RAM give faster answers. A short reply typically takes 5–20 s on a 4-core i5; use `-Model gemma4:e2b` for faster answers.
