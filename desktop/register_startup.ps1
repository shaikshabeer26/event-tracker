<#
.SYNOPSIS
    Registers Event Registration Tracker's Windows Toast notifier in Task Scheduler
    to run silently at user logon without opening a console window.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\desktop\register_startup.ps1
#>

param(
    [string]$TaskName = "EventRegistrationTrackerNotifier",
    [string]$PythonWPath = ""
)

$ErrorActionPreference = "Stop"

$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")

if (-not $PythonWPath) {
    $cmd = Get-Command pythonw.exe -ErrorAction SilentlyContinue
    if ($cmd) {
        $PythonWPath = $cmd.Source
    } else {
        $pyCmd = Get-Command python.exe -ErrorAction Stop
        $candidate = Join-Path (Split-Path $pyCmd.Source) "pythonw.exe"
        if (Test-Path $candidate) {
            $PythonWPath = $candidate
        } else {
            throw "pythonw.exe not found. Pass -PythonWPath explicitly."
        }
    }
}

$Arguments = "-m backend.app.windows_notifier"

$Action = New-ScheduledTaskAction `
    -Execute $PythonWPath `
    -Argument $Arguments `
    -WorkingDirectory $RepoRoot.Path

$Trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME

$Settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries `
    -StartWhenAvailable `
    -Hidden `
    -ExecutionTimeLimit ([TimeSpan]::Zero) `
    -RestartCount 3 `
    -RestartInterval (New-TimeSpan -Minutes 2)

Register-ScheduledTask `
    -TaskName $TaskName `
    -Action $Action `
    -Trigger $Trigger `
    -Settings $Settings `
    -Description "Silently polls SQLite for due Event Registration Tracker reminders and fires Windows Toast notifications." `
    -Force | Out-Null

Write-Host "Registered Task Scheduler job '$TaskName' using $PythonWPath" -ForegroundColor Green
Write-Host "Working directory: $($RepoRoot.Path)"
Write-Host "To start immediately: Start-ScheduledTask -TaskName '$TaskName'"
Write-Host "To remove later:      Unregister-ScheduledTask -TaskName '$TaskName' -Confirm:`$false"
