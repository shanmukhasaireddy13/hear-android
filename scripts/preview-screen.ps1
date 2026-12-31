param(
    [Parameter(Mandatory = $true)]
    [ValidateSet("update_available", "update_downloading", "update_ready", "update_success", "update_installing", "update_failed", "update_later", "share_prompt", "get_started", "offline_banner")]
    [string]$Screen,
    [int]$Progress = 64,
    [switch]$Simulate,
    [int]$Copy = 0,
    [string]$Out = "preview_$Screen.png",
    [double]$DelaySeconds = 2,
    [string]$Serial = ""
)

$adbArgs = @()
if ($Serial) { $adbArgs += @("-s", $Serial) }

$startArgs = $adbArgs + @(
    "shell", "am", "start", "-W", "-S",
    "-n", "app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity",
    "--es", "screen", $Screen,
    "--ei", "progress", "$Progress",
    "--ei", "copy", "$Copy"
)
if ($Simulate) { $startArgs += @("--ez", "simulate", "true") }

& adb @startArgs | Out-Null
Start-Sleep -Seconds $DelaySeconds

$focus = & adb @($adbArgs + @("shell", "dumpsys", "window")) | Select-String 'mCurrentFocus='
if ("$focus" -notmatch 'app\.hear\.music\.dev.*ScreenPreviewActivity') {
    throw "Hear Dev preview is not visible. No screenshot taken."
}

# Capture raw PNG bytes directly using cmd redirection so PowerShell 5.1 never mangles binary stdout.
$serialFlag = if ($Serial) { "-s $Serial" } else { "" }
cmd /c "adb $serialFlag exec-out screencap -p > `"$Out`""
Write-Host "Saved $Out"
& adb @($adbArgs + @("logcat", "-d", "-t", "50", "*:E")) | Select-String "app\.hear\.music\.dev|ytmrs|FATAL|AndroidRuntime"
