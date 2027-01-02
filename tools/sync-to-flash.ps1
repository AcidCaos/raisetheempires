# Copies the code both apps share from this repo (the source of truth) to the Flash app's repo:
#   rte-server/   the game server (Java port of Raise The Empires)
#   game-shell/   loading screen, menu, save editor, save import, multiplayer
# Make shared changes here, then run this script and commit in both repos.
#
#   powershell -File tools\sync-to-flash.ps1 [-Flash <path to EmpiresAlliesFlash>]
param([string]$Flash)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (-not $Flash) { $Flash = Join-Path (Split-Path $repo -Parent) 'EmpiresAlliesFlash' }
if (-not (Test-Path (Join-Path $Flash 'settings.gradle.kts'))) { throw "No Flash app project at $Flash" }

foreach ($dir in 'rte-server', 'game-shell') {
    $src = Join-Path $repo $dir
    $dst = Join-Path $Flash $dir
    # /MIR: the copy matches the source exactly (files removed here are removed there); build outputs are skipped
    robocopy $src $dst /MIR /XD build .gradle /NFL /NDL /NJH /NJS /NP | Out-Null
    if ($LASTEXITCODE -ge 8) { throw "robocopy failed for $dir ($LASTEXITCODE)" }
    Write-Host "synced $dir"
}
exit 0
