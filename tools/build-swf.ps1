# Recompiles every class in tools\patch-src into the original game SWF and writes the
# result to rte-patch\assets (which replaces the game's SWF in the app build).
# Class name = path under patch-src, e.g. core\ui\Tooltip.as -> core.ui.Tooltip
#
#   -FFDec   path to JPEXS FFDec's ffdec.jar (default: tools\ffdec\ffdec.jar)
#   -Orig    the original game SWF (default: ..\raisetheempires\assets\ZGame.109338_tracer2.swf)
#   -Only    only these classes (for bisecting)
#
# After a build, check classes with E4X filters (see tools\README-swf.md): FFDec 26.6.0 miscompiles
# .(@id == id) when a local variable has the attribute's name; write .(attribute("id") == id).
param([string]$FFDec, [string]$Orig, [string[]]$Only)
$ErrorActionPreference = 'Stop'
$tools = $PSScriptRoot
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' }
if (-not $FFDec) { $FFDec = Join-Path $tools 'ffdec\ffdec.jar' }
if (-not $Orig) { $Orig = Join-Path $tools '..\..\raisetheempires\assets\ZGame.109338_tracer2.swf' }
$src = Join-Path $tools 'patch-src'
$out = Join-Path $tools '..\rte-patch\assets\ZGame.109338_tracer2.swf'

$pairs = @()
Get-ChildItem $src -Recurse -Filter *.as | ForEach-Object {
    $cls = $_.FullName.Substring($src.Length + 1) -replace '\.as$', '' -replace '\\', '.'
    if ($Only -and $Only -notcontains $cls) { return }
    $pairs += $cls, $_.FullName
    Write-Host "replace $cls"
}
New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
& $java -jar $FFDec -replace $Orig $out @pairs
if ($LASTEXITCODE -ne 0) { throw "FFDec failed ($LASTEXITCODE)" }
Write-Host "OK -> $out ($((Get-Item $out).Length) bytes)"
