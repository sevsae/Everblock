# Makes the key that signs your Everblock app, once. Android only installs an update signed with the same key:
# keep the file, and never share it.
$ErrorActionPreference = 'Stop'
$folder = Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'Everblock'
$key = Join-Path $folder 'everblock-signing.p12'
if (-not (Test-Path $key)) {
    $keytool = (Get-Command keytool -ErrorAction SilentlyContinue).Source
    if (-not $keytool -and $env:JAVA_HOME) { $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe' }
    if (-not $keytool) { throw 'This needs Java: keytool was not found.' }
    New-Item -ItemType Directory -Force $folder | Out-Null
    & $keytool -genkeypair -keystore $key -storetype PKCS12 -storepass everblock -alias everblock `
        -keyalg RSA -keysize 3072 -validity 20000 -dname 'CN=Everblock'
    if ($LASTEXITCODE -ne 0) { throw 'The key could not be made.' }
}
[Convert]::ToBase64String([IO.File]::ReadAllBytes($key)) | Set-Clipboard
Write-Host "Your key: $key"
Write-Host 'It is on the clipboard now. On GitHub, open the repository, then Settings > Secrets and variables > Actions >'
Write-Host 'New repository secret. Name it SIGNING_KEY, paste into Secret, and save.'
