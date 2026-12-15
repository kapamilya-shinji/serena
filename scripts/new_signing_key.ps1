# Kapamilya Serena - make a NEW release signing key and store it in GitHub secrets
#
# Run this yourself on your own PC (PowerShell). Nothing secret is written into
# the repository, and the password is never shown on screen.
#
#   powershell -ExecutionPolicy Bypass -File scripts\new_signing_key.ps1
#
# What it does:
#   1. Creates a new keystore (RSA 4096, valid ~27 years) for "CN=Shinji Sakiyama",
#      with a long random password.
#   2. Puts it into the GitHub Actions secrets of kapamilya-shinji/serena:
#      SIGNING_KEYSTORE_BASE64, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS,
#      SIGNING_KEY_PASSWORD. The "Android build" workflow then signs the APKs.
#   3. Saves a backup (keystore + a text file with alias and password) in a
#      folder you choose, so you can move it to a private place such as your
#      Google Drive. GitHub secrets can never be read back out, so keep this backup.
#
# Needs: keytool (comes with Android Studio's JBR or any JDK) and the GitHub CLI
# "gh", signed in with "gh auth login".
#
# Note: APKs signed with this new key cannot update an install that was signed
# with the old key. Uninstall the old Serena first.

param(
    [string]$Repo = "kapamilya-shinji/serena",
    [string]$Alias = "serena-release",
    [string]$BackupDir = (Join-Path ([Environment]::GetFolderPath("MyDocuments")) "Serena-signing-key-backup")
)

$ErrorActionPreference = "Stop"

function Find-Keytool {
    $cmd = Get-Command keytool -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $candidates = @(
        "$env:JAVA_HOME\bin\keytool.exe",
        "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe",
        "$env:LOCALAPPDATA\Programs\Android Studio\jbr\bin\keytool.exe"
    )
    foreach ($c in $candidates) { if ($c -and (Test-Path $c)) { return $c } }
    throw "keytool was not found. Install Android Studio or a JDK, then run this again."
}

if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
    throw "The GitHub CLI (gh) was not found. Install it from https://cli.github.com and run 'gh auth login'."
}
gh auth status *> $null
if ($LASTEXITCODE -ne 0) { throw "gh is not signed in. Run 'gh auth login' first." }

$keytool = Find-Keytool

if (-not (Test-Path $BackupDir)) { New-Item -ItemType Directory -Path $BackupDir | Out-Null }
$keystore = Join-Path $BackupDir "serena-release.jks"
if (Test-Path $keystore) {
    throw "A keystore already exists at $keystore. Move it away first so it is not overwritten."
}

# 48 random characters from a cryptographic random source (letters and digits only,
# so nothing needs escaping anywhere).
$chars = [char[]]"ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
$bytes = New-Object byte[] 48
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$password = -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })

# PKCS12 keystores use one password for the store and the key.
$env:SERENA_NEW_KEY_PASS = $password
try {
    & $keytool -genkeypair -noprompt `
        -keystore $keystore -storetype PKCS12 `
        -alias $Alias -keyalg RSA -keysize 4096 -validity 10000 `
        -dname "CN=Shinji Sakiyama" `
        -storepass:env SERENA_NEW_KEY_PASS -keypass:env SERENA_NEW_KEY_PASS | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed." }

    $b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($keystore))

    Write-Host "Saving the secrets to GitHub ($Repo)..."
    $b64      | gh secret set SIGNING_KEYSTORE_BASE64 --repo $Repo
    $password | gh secret set SIGNING_STORE_PASSWORD  --repo $Repo
    $Alias    | gh secret set SIGNING_KEY_ALIAS       --repo $Repo
    $password | gh secret set SIGNING_KEY_PASSWORD    --repo $Repo
    if ($LASTEXITCODE -ne 0) { throw "gh secret set failed." }

    $info = Join-Path $BackupDir "serena-release-key-info.txt"
    @(
        "Kapamilya Serena release signing key - DO NOT SHARE",
        "Created: $(Get-Date -Format 'yyyy-MM-dd HH:mm')",
        "Keystore file: serena-release.jks (PKCS12)",
        "Key alias: $Alias",
        "Store password and key password (the same): $password",
        "Owner: CN=Shinji Sakiyama"
    ) | Set-Content -Path $info -Encoding UTF8
} finally {
    Remove-Item Env:\SERENA_NEW_KEY_PASS -ErrorAction SilentlyContinue
    $password = $null
}

Write-Host ""
Write-Host "Done. The new key is now in the GitHub secrets of $Repo."
Write-Host "A backup is in the folder: $BackupDir"
Write-Host "It holds serena-release.jks and serena-release-key-info.txt."
Write-Host "Please move that folder to a private place, such as your Google Drive, and do not share it."
