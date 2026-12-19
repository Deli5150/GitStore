#!/usr/bin/env bash
# Builds a signed release APK, tags it and publishes a GitHub Release.
# Versions containing "beta" are published as pre-releases.
# Usage: scripts/release.sh [notes.md]
set -euo pipefail
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
TAG="v$VERSION"
NOTES="${1:-}"

if ! grep -q GITSTORE_RELEASE_STORE_FILE ~/.gradle/gradle.properties 2>/dev/null; then
  echo "Missing GITSTORE_RELEASE_* signing settings in ~/.gradle/gradle.properties" >&2
  exit 1
fi
if [ -n "$(git status --porcelain)" ]; then
  echo "Commit your changes first." >&2
  exit 1
fi

./gradlew --console=plain -q clean assembleRelease
mkdir -p dist
APK="dist/GitStore-$VERSION.apk"
cp app/build/outputs/apk/release/app-release.apk "$APK"

FLAGS=()
[[ "$VERSION" == *beta* ]] && FLAGS+=(--prerelease)
if [ -n "$NOTES" ]; then FLAGS+=(--notes-file "$NOTES"); else FLAGS+=(--generate-notes); fi

git tag -a "$TAG" -m "GitStore $VERSION"
git push origin "$TAG"
gh release create "$TAG" "$APK" --title "GitStore $VERSION" "${FLAGS[@]}"
echo "Released $TAG"
