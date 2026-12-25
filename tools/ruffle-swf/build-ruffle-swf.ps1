# Builds assets\ZGame.109338_ruffle.swf, the game SWF used by ruffle.html only (home.html / real Flash keep
# ZGame.109338_tracer2.swf). Every class in patch-src is recompiled into a copy of the original SWF.
# Class name = path under patch-src, e.g. init\GameSettingsInit.as -> init.GameSettingsInit
#
# Needs Java 11+ and JPEXS FFDec (https://github.com/jindrapetrik/jpexs-decompiler/releases, 26.6.0 was used):
#   powershell -ExecutionPolicy Bypass -File tools\ruffle-swf\build-ruffle-swf.ps1 -FFDec C:\path\to\ffdec.jar
# Patches are adapted from https://github.com/Abinpramudya/empire-allies-mobile (tools/patch-src), keeping only the
# ones that do not change how the game plays with a mouse. See README.md next to this script.
param(
    [string]$FFDec = (Join-Path $PSScriptRoot 'ffdec\ffdec.jar'),
    [string[]]$Only   # optional: only these classes (for bisecting a broken patch)
)
$ErrorActionPreference = 'Stop'
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' }
$src = Join-Path $PSScriptRoot 'patch-src'
$root = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$orig = Join-Path $root 'assets\ZGame.109338_tracer2.swf'
$out = Join-Path $root 'assets\ZGame.109338_ruffle.swf'
if (-not (Test-Path $FFDec)) { throw "FFDec not found: $FFDec (pass -FFDec <path to ffdec.jar>)" }

$pairs = @()
Get-ChildItem $src -Recurse -Filter *.as | ForEach-Object {
    $cls = $_.FullName.Substring($src.Length + 1) -replace '\.as$', '' -replace '\\', '.'
    if ($Only -and $Only -notcontains $cls) { return }
    $pairs += $cls, $_.FullName
    Write-Host "replace $cls"
}
& $java -jar $FFDec -replace $orig $out @pairs
if ($LASTEXITCODE -ne 0) { throw "FFDec failed ($LASTEXITCODE)" }
Write-Host "OK -> $out ($((Get-Item $out).Length) bytes)"
