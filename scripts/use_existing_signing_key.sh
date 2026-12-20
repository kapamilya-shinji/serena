#!/usr/bin/env bash
# Kapamilya Serena: put the EXISTING release signing key into GitHub secrets.
#
# Use this with the key you already sign Kapamilya Serena with
# (serena-release-key.jks, backed up in your Google Drive). Because the key
# stays the same, people who installed Kapamilya Serena can update it without
# uninstalling.
#
# Run this yourself on your own Fedora or other Red Hat family Linux PC:
#
#   bash scripts/use_existing_signing_key.sh ~/Downloads/serena-release-key.jks
#
# It asks you for the key alias and the passwords. What you type is not shown
# on screen, is not saved anywhere on this PC, and never goes into the
# repository. The script checks that the passwords open the key, then puts
# these four secrets into kapamilya-shinji/serena:
#   SIGNING_KEYSTORE_BASE64, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS,
#   SIGNING_KEY_PASSWORD
# After that, every build on GitHub makes signed release APKs and puts them on
#   https://github.com/kapamilya-shinji/serena/releases/latest
#
# Needs: keytool (sudo dnf install java-21-openjdk-headless) and the GitHub CLI
# (sudo dnf install gh), signed in with "gh auth login".
#
# Options: --repo OWNER/NAME (default kapamilya-shinji/serena)
#
# All messages are plain text lines, so they read well with a screen reader.

set -euo pipefail
umask 077

repo="kapamilya-shinji/serena"
keystore=""

say() { printf '%s\n' "$*"; }
fail() { printf 'Stopped: %s\n' "$*" >&2; exit 1; }

while [ $# -gt 0 ]; do
    case "$1" in
        --repo) repo="${2:?--repo needs a value}"; shift 2 ;;
        -h|--help) sed -n '2,28p' "$0"; exit 0 ;;
        -*) fail "Unknown option $1. Run with --help to see the options." ;;
        *) keystore="$1"; shift ;;
    esac
done

[ -n "$keystore" ] || fail "Give the path to your keystore file, for example: bash scripts/use_existing_signing_key.sh ~/Downloads/serena-release-key.jks"
[ -f "$keystore" ] || fail "There is no file at ${keystore}. Check the path and try again."

say "Serena signing key setup, using your existing key."
say "Checking the tools this needs."
missing=""
command -v keytool >/dev/null 2>&1 || missing="${missing} java-21-openjdk-headless"
command -v gh >/dev/null 2>&1 || missing="${missing} gh"
command -v base64 >/dev/null 2>&1 || missing="${missing} coreutils"
if [ -n "$missing" ]; then
    say "Some tools are missing. Install them with this command, then run this script again:"
    say "sudo dnf install${missing}"
    exit 1
fi
gh auth status >/dev/null 2>&1 || fail "The GitHub CLI is not signed in. Run: gh auth login. Then run this script again."
gh repo view "$repo" >/dev/null 2>&1 || fail "GitHub did not let me open the repository ${repo}. Check the name and that you are signed in to the right account."

cleanup() { unset SERENA_STORE_PASS SERENA_KEY_PASS store_pass key_pass 2>/dev/null || true; }
trap cleanup EXIT

printf '%s' "Type the keystore password, then press Enter. Nothing is shown while you type: "
IFS= read -rs store_pass; printf '\n'
[ -n "$store_pass" ] || fail "The keystore password was empty. Nothing was changed."
export SERENA_STORE_PASS="$store_pass"

if ! keytool -list -keystore "$keystore" -storepass:env SERENA_STORE_PASS >/dev/null 2>&1; then
    fail "That password does not open the keystore. Nothing was changed. Check the password note in your backup folder and try again."
fi

say "The password opens the keystore. These are the key aliases inside it:"
keytool -list -keystore "$keystore" -storepass:env SERENA_STORE_PASS 2>/dev/null \
    | grep -iE 'PrivateKeyEntry|Private key entry' | cut -d, -f1 | sed 's/^/  /'
printf '%s' "Type the key alias to use, then press Enter: "
IFS= read -r key_alias
[ -n "$key_alias" ] || fail "The alias was empty. Nothing was changed."
if ! keytool -list -keystore "$keystore" -storepass:env SERENA_STORE_PASS -alias "$key_alias" >/dev/null 2>&1; then
    fail "There is no key called ${key_alias} in this keystore. Nothing was changed."
fi

printf '%s' "Type the key password, or just press Enter if it is the same as the keystore password. Nothing is shown: "
IFS= read -rs key_pass; printf '\n'
[ -n "$key_pass" ] || key_pass="$store_pass"
export SERENA_KEY_PASS="$key_pass"

# Prove the key password opens the key by copying the key into a throwaway store.
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"; cleanup' EXIT
if ! keytool -importkeystore -noprompt \
        -srckeystore "$keystore" -srcstorepass:env SERENA_STORE_PASS \
        -srcalias "$key_alias" -srckeypass:env SERENA_KEY_PASS \
        -destkeystore "$scratch/check.p12" -deststoretype PKCS12 \
        -deststorepass:env SERENA_STORE_PASS -destkeypass:env SERENA_STORE_PASS \
        >/dev/null 2>&1; then
    fail "That key password does not open the key ${key_alias}. Nothing was changed."
fi
rm -rf "$scratch"

if gh secret list --repo "$repo" 2>/dev/null | cut -f1 | grep -qx 'SIGNING_KEYSTORE_BASE64'; then
    say "Note. ${repo} already has a signing key in its secrets. It will be replaced with this one."
fi
printf '%s' "Type yes and press Enter to save the key to GitHub, or just press Enter to stop: "
read -r answer
[ "$answer" = "yes" ] || fail "Nothing was changed."

say "Saving four secrets to GitHub, in ${repo}."
# Values go in through standard input, so they never appear on screen or in
# the list of running programs.
base64 -w 0 "$keystore" | gh secret set SIGNING_KEYSTORE_BASE64 --repo "$repo" >/dev/null \
    || fail "Saving SIGNING_KEYSTORE_BASE64 failed."
printf '%s' "$store_pass" | gh secret set SIGNING_STORE_PASSWORD --repo "$repo" >/dev/null \
    || fail "Saving SIGNING_STORE_PASSWORD failed."
printf '%s' "$key_alias" | gh secret set SIGNING_KEY_ALIAS --repo "$repo" >/dev/null \
    || fail "Saving SIGNING_KEY_ALIAS failed."
printf '%s' "$key_pass" | gh secret set SIGNING_KEY_PASSWORD --repo "$repo" >/dev/null \
    || fail "Saving SIGNING_KEY_PASSWORD failed."

say ""
say "Done. Your existing signing key is now in the GitHub secrets of ${repo}."
say "The next build on GitHub makes signed release APKs and puts them on the release page:"
say "https://github.com/kapamilya-shinji/serena/releases/latest"
say "To start a build now without changing code, run: gh workflow run android.yml --repo ${repo} --ref main"
