# Packs the Minecraft files Horizon prepared on this PC into one file for the tablet.
# They come from your own copy of Minecraft: keep the file to yourself, never upload it.
param(
    [string]$Minecraft = '26.3',
    [string]$OutFolder = [Environment]::GetFolderPath('Desktop')
)
$ErrorActionPreference = 'Stop'

$versions = Join-Path $env:APPDATA 'horizon-launcher\versions'
$found = Get-ChildItem $versions -Directory -ErrorAction SilentlyContinue |
    ForEach-Object { Join-Path $_.FullName ".local\horizon-client\$Minecraft" } |
    Where-Object { Test-Path (Join-Path $_ 'horizon-resources.json') } |
    Sort-Object { (Get-Item (Join-Path $_ 'horizon-resources.json')).LastWriteTime } |
    Select-Object -Last 1
if (-not $found) { throw "No prepared Minecraft $Minecraft files. Open the Horizon launcher and play $Minecraft once, then run this again." }

$out = Join-Path $OutFolder "everblock-game-files-$Minecraft.tar.gz"
# A server plays no sounds, and they are most of the size.
Write-Host "Packing $found (a few minutes)..."
& "$env:SystemRoot\System32\tar.exe" -cz --options 'gzip:compression-level=1' -f $out --exclude './assets/minecraft/sounds' -C $found .
if ($LASTEXITCODE -ne 0) { Remove-Item $out -ErrorAction SilentlyContinue; throw 'Packing failed.' }
Write-Host ("Done: {0} ({1} MB). Copy it to the tablet's Downloads folder." -f $out, [math]::Round((Get-Item $out).Length / 1MB))
