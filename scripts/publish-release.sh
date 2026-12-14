#!/usr/bin/env bash
# Build, verify and publish a Deelife TPMS release to this project's own GitHub repo.
#
# Usage:  scripts/publish-release.sh <release-notes.md> [--draft]
#
# Creates tag v<versionName> (from app/build.gradle.kts), a GitHub release with that
# body, and uploads two assets that the in-app updater relies on:
#   Deelife-TPMS-v<versionName>.apk   signed with the release key
#   update.json                       {versionCode, versionName, apk, sha256, minSdk}
#
# Auth: the GitHub CLI (`gh auth login`). Requires: JDK 17 (JAVA_HOME),
# Android SDK (tpms-app/local.properties), gh, curl, python.
set -euo pipefail

REPO="diegofer2gh/USB-TPMS"

NOTES_FILE="${1:?usage: $0 <release-notes.md> [--draft]}"
DRAFT=false
[[ "${2:-}" == "--draft" ]] && DRAFT=true
[[ -f "$NOTES_FILE" ]] || { echo "Notes file not found: $NOTES_FILE" >&2; exit 1; }
NOTES_FILE="$(cd "$(dirname "$NOTES_FILE")" && pwd)/$(basename "$NOTES_FILE")"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP="$ROOT/tpms-app"
GRADLE_FILE="$APP/app/build.gradle.kts"

VERSION_NAME=$(sed -n 's/^ *versionName *= *"\(.*\)".*/\1/p' "$GRADLE_FILE" | head -1)
VERSION_CODE=$(sed -n 's/^ *versionCode *= *\([0-9]*\).*/\1/p' "$GRADLE_FILE" | head -1)
MIN_SDK=$(sed -n 's/^ *minSdk *= *\([0-9]*\).*/\1/p' "$GRADLE_FILE" | head -1)
TAG="v$VERSION_NAME"
APK_NAME="Deelife-TPMS-$TAG.apk"
echo "==> Releasing $TAG (versionCode $VERSION_CODE, minSdk $MIN_SDK)"

# --- sanity checks -----------------------------------------------------------
if [[ -n "$(git -C "$ROOT" status --porcelain)" ]]; then
    echo "Working tree is not clean; commit first." >&2; exit 1
fi
if git -C "$ROOT" rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
    echo "Tag $TAG already exists; bump versionCode/versionName first." >&2; exit 1
fi
[[ -f "$APP/keystore.properties" ]] || { echo "tpms-app/keystore.properties missing (release key)." >&2; exit 1; }
gh auth status >/dev/null 2>&1 || { echo "GitHub CLI not authenticated; run 'gh auth login'." >&2; exit 1; }

# --- build -------------------------------------------------------------------
echo "==> Building"
(
    cd "$APP"
    ./gradlew --no-daemon -q testDebugUnitTest assembleRelease
)
APK="$APP/app/build/outputs/apk/release/app-release.apk"
[[ -f "$APK" ]] || { echo "Signed release APK not found (is keystore.properties valid?)" >&2; exit 1; }

# --- verify signing key -------------------------------------------------------
if [[ -z "${JAVA_HOME:-}" ]]; then
    JAVA_HOME=$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java.home = //p' | tr -d '\r')
fi
KEYTOOL="$JAVA_HOME/bin/keytool"
STORE_FILE=$(sed -n 's/^storeFile=//p' "$APP/keystore.properties")
STORE_PASS=$(sed -n 's/^storePassword=//p' "$APP/keystore.properties")
KEY_ALIAS=$(sed -n 's/^keyAlias=//p' "$APP/keystore.properties")
EXPECTED_CERT_SHA256=$(
    "$KEYTOOL" -list -v -keystore "$STORE_FILE" -alias "$KEY_ALIAS" -storepass "$STORE_PASS" \
    | sed -n 's/^[[:space:]]*SHA256: *//p' | head -1 | tr -d '\r'
)
CERT=$("$KEYTOOL" -printcert -jarfile "$APK" | sed -n 's/^[[:space:]]*SHA256: *//p' | head -1 | tr -d '\r')
if [[ -z "$EXPECTED_CERT_SHA256" || "$CERT" != "$EXPECTED_CERT_SHA256" ]]; then
    echo "APK signed with unexpected certificate: $CERT" >&2; exit 1
fi
echo "==> Signature OK ($CERT)"

# --- assets --------------------------------------------------------------------
DIST="$APP/build/dist"
rm -rf "$DIST"; mkdir -p "$DIST"
cp "$APK" "$DIST/$APK_NAME"
SHA=$(sha256sum "$DIST/$APK_NAME" | cut -d' ' -f1)
cat > "$DIST/update.json" <<EOF
{"versionCode":$VERSION_CODE,"versionName":"$VERSION_NAME","apk":"$APK_NAME","sha256":"$SHA","minSdk":$MIN_SDK}
EOF
echo "==> $APK_NAME sha256=$SHA"

# --- tag + release -----------------------------------------------------------------
git -C "$ROOT" tag -a "$TAG" -m "Release $TAG"
git -C "$ROOT" push origin "$TAG"

gh release create "$TAG" \
    --repo "$REPO" \
    --title "Deelife TPMS $TAG" \
    --notes-file "$NOTES_FILE" \
    $([[ "$DRAFT" == true ]] && echo --draft) \
    "$DIST/$APK_NAME" "$DIST/update.json"
echo "==> Done: https://github.com/$REPO/releases/tag/$TAG"
