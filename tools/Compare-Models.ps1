<#
.SYNOPSIS
    Compares Ollama models one after another on this PC: accuracy, Hebrew quality and speed.

.DESCRIPTION
    Run it on a lab PC (the hardware the students' questions will really run on), with nothing
    else heavy running. For every model it
      1. unloads everything, then measures a cold start (model load time),
      2. asks every prompt from model-test-prompts.json (streaming, temperature 0),
      3. measures time to first token, tokens/s and total time per answer,
      4. checks the answer automatically (accuracy against expected patterns, share of Hebrew
         letters, English leaking into Hebrew answers, repetition loops, hitting the length cap).
    Results go to tools\results\<timestamp>\ : summary.md, results.csv, answers.md (all answers
    side by side with an empty column for a person to grade the Hebrew 1-5) and results.json.

    Needs only Windows PowerShell 5.1+ and a running Ollama. No administrator rights.

.EXAMPLE
    .\Compare-Models.ps1
    # default models: llama3.2, gemma4:e2b, gemma4:e4b, qwen3.5:4b

.EXAMPLE
    .\Compare-Models.ps1 -Models gemma4:e2b,gemma4:e4b,qwen3.5:9b -Pull
    # download missing models first

.EXAMPLE
    .\Compare-Models.ps1 -Models gemma4:e4b -PromptLimit 4
    # quick smoke test
#>
[CmdletBinding()]
param(
    [string[]]$Models = @('llama3.2', 'gemma4:e2b', 'gemma4:e4b', 'qwen3.5:4b'),
    [string]$Server = 'http://127.0.0.1:11434',
    [string]$PromptFile = '',
    [string]$OutDir = '',
    [int]$MaxTokens = 400,            # cap per answer; hitting it is reported as "truncated"
    [int]$Threads = 0,                # 0 = Ollama's choice
    [int]$PromptLimit = 0,            # 0 = all prompts
    [switch]$Pull,                    # download models that are not installed yet
    [switch]$UseGpu,                  # default is CPU only, like the school PCs
    [switch]$Think                    # let reasoning models think (slower); default off
)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $PromptFile) { $PromptFile = Join-Path $here 'model-test-prompts.json' }
Add-Type -AssemblyName System.Net.Http
$Models = @($Models | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
if (-not $OutDir) { $OutDir = Join-Path $here ('results\' + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
New-Item -ItemType Directory -Force $OutDir | Out-Null

$http = New-Object System.Net.Http.HttpClient
$http.Timeout = [TimeSpan]::FromMinutes(20)
$utf8 = New-Object System.Text.UTF8Encoding($false)

function Invoke-Api([string]$Path, $Body, [int]$TimeoutSec = 600) {
    Invoke-RestMethod -Uri ($Server + $Path) -Method Post -TimeoutSec $TimeoutSec -ContentType 'application/json; charset=utf-8' `
        -Body ([Text.Encoding]::UTF8.GetBytes(($Body | ConvertTo-Json -Depth 6 -Compress)))
}

function Unload-All {
    $ps = Invoke-RestMethod "$Server/api/ps" -TimeoutSec 10
    foreach ($m in @($ps.models)) { Invoke-Api '/api/generate' @{ model = $m.name; keep_alive = 0 } 60 | Out-Null }
    for ($i = 0; $i -lt 30 -and @((Invoke-RestMethod "$Server/api/ps").models).Count -gt 0; $i++) { Start-Sleep 1 }
}

function Get-Options {
    $o = @{ temperature = 0; seed = 1; num_predict = $MaxTokens; num_ctx = 4096 }
    if (-not $UseGpu) { $o.num_gpu = 0 }
    if ($Threads -gt 0) { $o.num_thread = $Threads }
    $o
}

# One streamed chat. Returns timing + text.
function Invoke-Chat([string]$Model, [string]$Prompt) {
    $body = @{ model = $Model; stream = $true; think = [bool]$Think; options = (Get-Options)
               messages = @(@{ role = 'user'; content = $Prompt }) } | ConvertTo-Json -Depth 6 -Compress
    $req = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Post, "$Server/api/chat")
    $req.Content = New-Object System.Net.Http.StringContent($body, $utf8, 'application/json')
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $resp = $http.SendAsync($req, [System.Net.Http.HttpCompletionOption]::ResponseHeadersRead).GetAwaiter().GetResult()
    if (-not $resp.IsSuccessStatusCode) {
        throw "HTTP $([int]$resp.StatusCode): $($resp.Content.ReadAsStringAsync().GetAwaiter().GetResult())"
    }
    $reader = New-Object System.IO.StreamReader($resp.Content.ReadAsStreamAsync().GetAwaiter().GetResult(), $utf8)
    $text = New-Object Text.StringBuilder
    $thinking = New-Object Text.StringBuilder
    $ttft = $null; $final = $null
    while ($null -ne ($line = $reader.ReadLine())) {
        if (-not $line) { continue }
        $j = $line | ConvertFrom-Json
        if ($j.error) { throw $j.error }
        if ($j.message) {
            if ($j.message.content)  { [void]$text.Append($j.message.content) }
            if ($j.message.thinking) { [void]$thinking.Append($j.message.thinking) }
            if ($null -eq $ttft -and ($j.message.content -or $j.message.thinking)) { $ttft = $sw.Elapsed.TotalSeconds }
        }
        if ($j.done) { $final = $j }
    }
    $sw.Stop(); $reader.Dispose(); $resp.Dispose()
    [pscustomobject]@{
        Text = $text.ToString(); Thinking = $thinking.ToString(); Total = $sw.Elapsed.TotalSeconds
        Ttft = $ttft; Final = $final
    }
}

# Removes inline <think>...</think> (some models write reasoning into the answer).
function Get-Answer([string]$Raw) {
    $a = [regex]::Replace($Raw, '(?s)<think>.*?</think>', '')
    if ($a -match '(?s)<think>') { $a = '' }   # never finished thinking
    $a.Trim()
}

function Test-Answer($Prompt, [string]$Answer, $Final) {
    $ok = $true
    # models like to answer in markdown/LaTeX ("**1948**", "$\text{H}_2\text{O}$"): match on both forms
    $plain = $Answer -replace '\\text|[$\{\}_\\*]', ''
    foreach ($p in @($Prompt.expect)) { if (($Answer -notmatch $p) -and ($plain -notmatch $p)) { $ok = $false } }
    $heb = [regex]::Matches($Answer, '[\u0590-\u05FF]').Count
    $lat = [regex]::Matches($Answer, '[A-Za-z]').Count
    $ratio = if (($heb + $lat) -gt 0) { [math]::Round($heb / ($heb + $lat), 2) } else { 0 }
    $latinWords = [regex]::Matches($Answer, '[A-Za-z]{3,}').Count
    $words = @($Answer -split '\s+' | Where-Object { $_ })
    $loop = $false
    if ($words.Count -ge 30) {
        $tri = @(); for ($i = 0; $i -lt $words.Count - 2; $i++) { $tri += ($words[$i..($i + 2)] -join ' ') }
        $loop = (($tri.Count - ($tri | Select-Object -Unique).Count) / [double]$tri.Count) -gt 0.3
    }
    $truncated = ($Final -and $Final.done_reason -eq 'length')
    $leak = (-not $Prompt.allowLatin) -and ($latinWords -gt 0)
    $hebrewClean = ($Answer.Length -gt 0) -and (-not $loop) -and (-not $truncated) -and (-not $leak) -and ($ratio -ge 0.8 -or $Prompt.allowLatin)
    [pscustomobject]@{ Correct = $ok; HebrewRatio = $ratio; EnglishLeak = $leak; Loop = $loop; Truncated = [bool]$truncated; HebrewClean = $hebrewClean }
}

# --- machine info and sanity checks ---------------------------------------------------------
try { $v = Invoke-RestMethod "$Server/api/version" -TimeoutSec 5 } catch { throw "Ollama does not answer at $Server. Start it first." }
$cpu = (Get-CimInstance Win32_Processor | Select-Object -First 1)
$ramGb = [math]::Round((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB, 1)
$load = [math]::Round((Get-Counter '\Processor(_Total)\% Processor Time' -SampleInterval 1 -MaxSamples 3 | ForEach-Object { $_.CounterSamples.CookedValue } | Measure-Object -Average).Average)
$machine = "$($cpu.Name.Trim()), $($cpu.NumberOfCores) cores / $($cpu.NumberOfLogicalProcessors) threads, $ramGb GB RAM, Ollama $($v.version), $(if ($UseGpu) { 'GPU allowed' } else { 'CPU only' }), threads=$(if ($Threads -gt 0) { $Threads } else { 'auto' })"
Write-Host "Machine: $machine"
if ($load -gt 25) {
    Write-Warning "The CPU is already $load% busy. Close other programs, or the speed numbers will be wrong."
}

$prompts = @((Get-Content $PromptFile -Raw -Encoding UTF8 | ConvertFrom-Json).prompts)
if ($PromptLimit -gt 0) { $prompts = @($prompts | Select-Object -First $PromptLimit) }

$installed = @((Invoke-RestMethod "$Server/api/tags").models | ForEach-Object { $_.name })
function Test-Installed([string]$m) { ($installed -contains $m) -or ($installed -contains "$m`:latest") }

$rows = New-Object System.Collections.ArrayList
$summary = New-Object System.Collections.ArrayList

foreach ($model in $Models) {
    Write-Host "`n=== $model ===" -ForegroundColor Cyan
    if (-not (Test-Installed $model)) {
        if ($Pull) {
            Write-Host "Downloading $model ..."
            Invoke-Api '/api/pull' @{ model = $model; stream = $false } 7200 | Out-Null
            $installed += $model
        } else {
            Write-Warning "$model is not installed; skipped (use -Pull to download it)."
            continue
        }
    }
    try {
        Unload-All
        $cold = Invoke-Chat $model 'שלום'
        $loadS = if ($cold.Final.load_duration) { [math]::Round($cold.Final.load_duration / 1e9, 1) } else { $null }
        Write-Host ("cold start: load {0}s, first answer after {1}s" -f $loadS, [math]::Round($cold.Total, 1))

        $n = 0
        foreach ($p in $prompts) {
            $n++
            $r = Invoke-Chat $model $p.prompt
            $answer = Get-Answer $r.Text
            $chk = Test-Answer $p $answer $r.Final
            $tokS = if ($r.Final.eval_duration) { [math]::Round($r.Final.eval_count / ($r.Final.eval_duration / 1e9), 1) } else { $null }
            [void]$rows.Add([pscustomobject]@{
                Model = $model; Prompt = $p.id; Category = $p.category
                Correct = $chk.Correct; HebrewClean = $chk.HebrewClean; HebrewRatio = $chk.HebrewRatio
                EnglishLeak = $chk.EnglishLeak; Loop = $chk.Loop; Truncated = $chk.Truncated
                TotalSec = [math]::Round($r.Total, 1); TtftSec = if ($r.Ttft) { [math]::Round($r.Ttft, 2) } else { $null }
                Tokens = $r.Final.eval_count; TokPerSec = $tokS
                Answer = $answer; Question = $p.prompt
            })
            Write-Host ("[{0}/{1}] {2,-10} {3,-7} hebrew-clean:{4,-5} {5,5}s {6,5} tok/s" -f $n, $prompts.Count, $p.id, $(if ($chk.Correct) { 'correct' } else { 'WRONG' }), $chk.HebrewClean, [math]::Round($r.Total, 1), $tokS)
        }
        $mine = @($rows | Where-Object Model -eq $model)
        $avg = { param($prop) $vals = @($mine | Where-Object { $null -ne $_.$prop } | ForEach-Object { [double]$_.$prop }); if ($vals.Count) { [math]::Round(($vals | Measure-Object -Average).Average, 1) } else { $null } }
        [void]$summary.Add([pscustomobject]@{
            Model = $model; Correct = "$(@($mine | Where-Object Correct).Count)/$($mine.Count)"
            AccuracyPct = [math]::Round(100 * @($mine | Where-Object Correct).Count / $mine.Count)
            HebrewCleanPct = [math]::Round(100 * @($mine | Where-Object HebrewClean).Count / $mine.Count)
            EnglishLeaks = @($mine | Where-Object EnglishLeak).Count; Loops = @($mine | Where-Object Loop).Count
            Truncated = @($mine | Where-Object Truncated).Count
            ColdLoadSec = $loadS; AvgTtftSec = (& $avg 'TtftSec'); AvgTokPerSec = (& $avg 'TokPerSec'); AvgAnswerSec = (& $avg 'TotalSec')
        })
    } catch {
        Write-Warning "$model failed: $($_.Exception.Message)"
    } finally {
        try { Unload-All } catch { }
    }
}

if ($rows.Count -eq 0) { throw 'No results: no model could be tested.' }

# --- reports -------------------------------------------------------------------------------
$rows | Select-Object Model, Prompt, Category, Correct, HebrewClean, HebrewRatio, EnglishLeak, Loop, Truncated, TotalSec, TtftSec, Tokens, TokPerSec, Answer |
    Export-Csv -Path (Join-Path $OutDir 'results.csv') -NoTypeInformation -Encoding UTF8
@{ machine = $machine; date = (Get-Date -Format s); summary = $summary; results = $rows } | ConvertTo-Json -Depth 6 |
    Set-Content -Path (Join-Path $OutDir 'results.json') -Encoding UTF8

$md = New-Object Text.StringBuilder
[void]$md.AppendLine('# Model comparison')
[void]$md.AppendLine('')
[void]$md.AppendLine("Machine: $machine")
[void]$md.AppendLine("Prompts: $($prompts.Count), temperature 0, max $MaxTokens tokens per answer.")
[void]$md.AppendLine('')
[void]$md.AppendLine('| Model | Accuracy | Hebrew clean | English leaks | Loops | Truncated | Cold load (s) | First token (s) | Tokens/s | Avg answer (s) |')
[void]$md.AppendLine('|---|---|---|---|---|---|---|---|---|---|')
foreach ($s in $summary) {
    [void]$md.AppendLine("| $($s.Model) | $($s.Correct) ($($s.AccuracyPct)%) | $($s.HebrewCleanPct)% | $($s.EnglishLeaks) | $($s.Loops) | $($s.Truncated) | $($s.ColdLoadSec) | $($s.AvgTtftSec) | $($s.AvgTokPerSec) | $($s.AvgAnswerSec) |")
}
[void]$md.AppendLine('')
[void]$md.AppendLine('- **Accuracy**: the answer contains the expected facts/numbers (checked automatically).')
[void]$md.AppendLine('- **Hebrew clean**: answered in Hebrew (>= 80% Hebrew letters), no English words, no repetition loop, not cut off. This is a filter, not a grade: read `answers.md` and grade the Hebrew yourself.')
[void]$md.AppendLine('- **Tokens/s** is the generation speed; **Avg answer** is the whole answer including waiting for the first token.')
Set-Content -Path (Join-Path $OutDir 'summary.md') -Value $md.ToString() -Encoding UTF8

$ans = New-Object Text.StringBuilder
[void]$ans.AppendLine('# Answers (grade the Hebrew 1-5 in the last column)')
foreach ($p in $prompts) {
    [void]$ans.AppendLine('')
    [void]$ans.AppendLine("## $($p.id) ($($p.category))")
    [void]$ans.AppendLine('')
    [void]$ans.AppendLine("> $($p.prompt)")
    [void]$ans.AppendLine('')
    [void]$ans.AppendLine('| Model | Correct | Answer | Hebrew 1-5 |')
    [void]$ans.AppendLine('|---|---|---|---|')
    foreach ($r in @($rows | Where-Object Prompt -eq $p.id)) {
        $t = ($r.Answer -replace '\|', '\|' -replace '\r?\n', ' <br> ')
        [void]$ans.AppendLine("| $($r.Model) | $(if ($r.Correct) { 'yes' } else { 'NO' }) | $t | |")
    }
}
Set-Content -Path (Join-Path $OutDir 'answers.md') -Value $ans.ToString() -Encoding UTF8

Write-Host ''
$summary | Format-Table Model, Correct, HebrewCleanPct, EnglishLeaks, Loops, Truncated, ColdLoadSec, AvgTtftSec, AvgTokPerSec, AvgAnswerSec -AutoSize
Write-Host "Results saved to $OutDir"
