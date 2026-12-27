# Recompiles every class in tools\patch-src into the original game SWF and writes the
# result to rte-patch\assets (which replaces the game's SWF in the app build).
# Class name = path under patch-src, e.g. core\ui\Tooltip.as -> core.ui.Tooltip
param([string[]]$Only)   # optional: only these classes (for bisecting)
$ErrorActionPreference = 'Stop'
$tools = $PSScriptRoot
$java = "$env:USERPROFILE\.jdks\jbr-21.0.11\bin\java.exe"   # this PC; otherwise JAVA_HOME or java on PATH
if (-not (Test-Path $java)) { $java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' } }
$src = Join-Path $tools 'patch-src'
$orig = Join-Path $tools 'swf-orig\ZGame.109338_tracer2.swf'
$out = Join-Path $tools '..\EmpiresAndAllies\rte-patch\assets\ZGame.109338_tracer2.swf'

$pairs = @()
Get-ChildItem $src -Recurse -Filter *.as | ForEach-Object {
    $cls = $_.FullName.Substring($src.Length + 1) -replace '\.as$', '' -replace '\\', '.'
    if ($Only -and $Only -notcontains $cls) { return }
    $pairs += $cls, $_.FullName
    Write-Host "replace $cls"
}
New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
& $java -jar (Join-Path $tools 'ffdec\ffdec.jar') -replace $orig $out @pairs
if ($LASTEXITCODE -ne 0) { throw "FFDec failed ($LASTEXITCODE)" }
Write-Host "OK -> $out ($((Get-Item $out).Length) bytes)"
