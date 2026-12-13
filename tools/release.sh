#!/bin/sh
set -eu
fail() { printf '%s\n' "$*" >&2; exit 1; }
cd "$(dirname "$0")/.."
version=${1:-}
android=${2:-}
usage='make release name=v0.1.0'
[ "$android" = android ] && usage='make release-android name=v0.1.0 (or make -C android release name=v0.1.0)'
printf '%s\n' "$version" | grep -Eq '^v[0-9]+\.[0-9]+\.[0-9]+$' || fail "Usage: $usage"
tag=$version
if [ "$android" = android ]; then
    tag=android-$version
    [ -n "${SSC_ANDROID_KEYSTORE:-}" ] && [ -f "$SSC_ANDROID_KEYSTORE" ] &&
        [ -n "${SSC_ANDROID_KEYSTORE_PASSWORD:-}" ] && [ -n "${SSC_ANDROID_KEY_ALIAS:-}" ] &&
        [ -n "${SSC_ANDROID_KEY_PASSWORD:-}" ] || fail 'Configure Android APK signing as described in android/README.md.'
fi
command -v gh >/dev/null || fail 'Install and authenticate the GitHub CLI first.'
[ -z "$(git status --porcelain)" ] || fail 'Commit all release changes first.'
[ "$(git branch --show-current)" = main ] || fail 'Release from the main branch.'
git fetch origin main
head=$(git rev-parse HEAD)
[ "$head" = "$(git rev-parse origin/main)" ] || fail 'Push main before releasing.'
git verify-commit "$head"
if git rev-parse --verify "refs/tags/$tag" >/dev/null 2>&1; then
    [ "$(git rev-parse "$tag^{commit}")" = "$head" ] || fail "Tag $tag points to a different commit."
    git verify-tag "$tag"
fi
if [ "$android" = android ]; then
    (cd android && ./gradlew :app:assembleRelease -PsscAndroidVersion="${version#v}")
    apk_dir=android/build/releases/$tag
    apk_name=supersimplechat-$tag.apk
    apk=$apk_dir/$apk_name
    mkdir -p "$apk_dir"
    cp android/app/build/outputs/apk/release/app-release.apk "$apk"
fi
if ! git rev-parse --verify "refs/tags/$tag" >/dev/null 2>&1; then
    git tag -s "$tag" -m "Super Simple Chat $tag"
fi
git push origin "refs/tags/$tag"
if gh release view "$tag" >/dev/null 2>&1; then
    if [ "$android" = android ]; then
        assets=$(gh release view "$tag" --json assets --jq '.assets[].name')
        printf '%s\n' "$assets" | grep -Fxq "$apk_name" || gh release upload "$tag" "$apk"
        if [ "$(gh release view "$tag" --json isDraft --jq .isDraft)" = true ]; then
            gh release edit "$tag" --draft=false --latest=false
        fi
    fi
    gh release view "$tag" --json url --jq .url
elif [ "$android" = android ]; then
    gh release create "$tag" "$apk" --verify-tag --latest=false \
        --title "Super Simple Chat for Android $version" \
        --notes "Download $apk_name to install Super Simple Chat for Android."
else
    gh release create "$tag" --verify-tag --title "Super Simple Chat $tag" --generate-notes
fi
