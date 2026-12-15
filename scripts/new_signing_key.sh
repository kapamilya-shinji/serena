#!/usr/bin/env bash
# Kapamilya Serena: make a NEW release signing key and store it in GitHub secrets.
#
# Run this yourself on your own Fedora or other Red Hat family Linux PC:
#
#   bash scripts/new_signing_key.sh
#
# What it does:
#   1. Creates a new keystore (PKCS12, RSA 4096, valid about 27 years) for
#      "CN=Shinji Sakiyama" (no organization), with a long random password
#      made on this PC. The password is never shown on screen and never
#      written into the repository.
#   2. Puts it into the GitHub Actions secrets of kapamilya-shinji/serena:
#      SIGNING_KEYSTORE_BASE64, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS and
#      SIGNING_KEY_PASSWORD. The "Android build" workflow then signs the APKs.
#   3. Saves a private backup (the keystore and a text file with the alias and
#      password) in ~/Serena-signing-key-backup, so you can move it to a private
#      place such as your Google Drive. GitHub secrets can never be read back
#      out, so keep this backup.
#
# Needs: keytool (sudo dnf install java-21-openjdk-headless) and the GitHub CLI
# (sudo dnf install gh), signed in with "gh auth login".
#
# Options (all optional):
#   --repo OWNER/NAME     default kapamilya-shinji/serena
#   --alias NAME          default serena-release
#   --backup-dir FOLDER   default ~/Serena-signing-key-backup
#
# Note: APKs signed with this new key cannot update an install that was signed
# with the old key. Uninstall the old Serena first.
#
# All messages are plain text lines, so they read well with a screen reader.

set -euo pipefail
umask 077

repo="kapamilya-shinji/serena"
alias_name="serena-release"
backup_dir="${HOME}/Serena-signing-key-backup"

say() { printf '%s\n' "$*"; }
fail() { printf 'Stopped: %s\n' "$*" >&2; exit 1; }

while [ $# -gt 0 ]; do
    case "$1" in
        --repo) repo="${2:?--repo needs a value}"; shift 2 ;;
        --alias) alias_name="${2:?--alias needs a value}"; shift 2 ;;
        --backup-dir) backup_dir="${2:?--backup-dir needs a value}"; shift 2 ;;
        -h|--help) sed -n '2,33p' "$0"; exit 0 ;;
        *) fail "Unknown option $1. Run with --help to see the options." ;;
    esac
done

say "Serena signing key setup."
say "Checking the tools this needs."

missing=""
command -v keytool >/dev/null 2>&1 || missing="${missing} java-21-openjdk-headless"
command -v gh >/dev/null 2>&1 || missing="${missing} gh"
for tool in base64 head tr date; do
    command -v "$tool" >/dev/null 2>&1 || missing="${missing} coreutils"
done
if [ -n "$missing" ]; then
    # Remove repeated package names.
    missing="$(printf '%s\n' $missing | sort -u | tr '\n' ' ')"
    say "Some tools are missing. Install them with this command, then run this script again:"
    say "sudo dnf install ${missing}"
    exit 1
fi

if ! gh auth status >/dev/null 2>&1; then
    fail "The GitHub CLI is not signed in. Run: gh auth login. Then run this script again."
fi

if ! gh repo view "$repo" >/dev/null 2>&1; then
    fail "GitHub did not let me open the repository ${repo}. Check the name and that you are signed in to the right account."
fi

# Warn before replacing a key that is already in the secrets.
if gh secret list --repo "$repo" 2>/dev/null | cut -f1 | grep -qx 'SIGNING_KEYSTORE_BASE64'; then
    say "Warning. ${repo} already has a signing key in its secrets."
    say "If you go on, it is replaced, and APKs signed with the new key cannot update apps signed with the old one."
    printf '%s' "Type yes and press Enter to replace it, or just press Enter to stop: "
    read -r answer
    [ "$answer" = "yes" ] || fail "Nothing was changed."
fi

mkdir -p "$backup_dir"
chmod 700 "$backup_dir"
keystore="${backup_dir}/serena-release.jks"
info="${backup_dir}/serena-release-key-info.txt"
if [ -e "$keystore" ] || [ -e "$info" ]; then
    fail "A key backup already exists in ${backup_dir}. Move it somewhere else first so it is not overwritten."
fi

cleanup() {
    unset SERENA_NEW_KEY_PASS password 2>/dev/null || true
}
trap cleanup EXIT

# 48 random letters and digits from the kernel's cryptographic random source.
# Letters and digits only, so nothing needs escaping anywhere.
# Read a fixed amount first, so no command in the pipe is cut off early.
password="$(head -c 2048 /dev/urandom | LC_ALL=C tr -dc 'A-HJ-NP-Za-km-z2-9')"
password="${password:0:48}"
[ "${#password}" -eq 48 ] || fail "Could not make a random password."

# PKCS12 keystores use one password for both the store and the key.
export SERENA_NEW_KEY_PASS="$password"

say "Making the new key. This can take a few seconds."
if ! keytool -genkeypair -noprompt \
        -keystore "$keystore" -storetype PKCS12 \
        -alias "$alias_name" -keyalg RSA -keysize 4096 -validity 10000 \
        -dname "CN=Shinji Sakiyama" \
        -storepass:env SERENA_NEW_KEY_PASS -keypass:env SERENA_NEW_KEY_PASS \
        >/dev/null 2>&1; then
    rm -f "$keystore"
    fail "keytool could not make the key. Nothing was saved to GitHub."
fi
chmod 600 "$keystore"

# Write the backup note before touching GitHub, so the password is never lost.
{
    printf '%s\n' "Kapamilya Serena release signing key. Do not share."
    printf '%s\n' "Created: $(date '+%Y-%m-%d %H:%M')"
    printf '%s\n' "Repository: ${repo}"
    printf '%s\n' "Keystore file: serena-release.jks (PKCS12)"
    printf '%s\n' "Key alias: ${alias_name}"
    printf '%s\n' "Store password and key password (the same): ${password}"
    printf '%s\n' "Owner: CN=Shinji Sakiyama"
} > "$info"
chmod 600 "$info"

say "Saving four secrets to GitHub, in ${repo}."
# Values go in through standard input, so they never appear on screen or in
# the list of running programs.
base64 -w 0 "$keystore" | gh secret set SIGNING_KEYSTORE_BASE64 --repo "$repo" >/dev/null \
    || fail "Saving SIGNING_KEYSTORE_BASE64 failed. Your backup is still in ${backup_dir}."
printf '%s' "$password" | gh secret set SIGNING_STORE_PASSWORD --repo "$repo" >/dev/null \
    || fail "Saving SIGNING_STORE_PASSWORD failed. Your backup is still in ${backup_dir}."
printf '%s' "$alias_name" | gh secret set SIGNING_KEY_ALIAS --repo "$repo" >/dev/null \
    || fail "Saving SIGNING_KEY_ALIAS failed. Your backup is still in ${backup_dir}."
printf '%s' "$password" | gh secret set SIGNING_KEY_PASSWORD --repo "$repo" >/dev/null \
    || fail "Saving SIGNING_KEY_PASSWORD failed. Your backup is still in ${backup_dir}."

say ""
say "Done. The new signing key is now in the GitHub secrets of ${repo}."
say "The next Android build on GitHub makes signed release APKs."
say "Your private backup is in the folder ${backup_dir}."
say "It holds two files: serena-release.jks and serena-release-key-info.txt."
say "Please move that folder to a private place, such as your Google Drive, and do not share it."
