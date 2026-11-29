#!/usr/bin/env bash
# Checks the dry-run publication in build/local-repo (from `./gradlew publishAllPublicationsToLocalRepoRepository`):
# every artifact Maven Central needs is there, the POMs have the fields Central requires, and ai-chat-compose depends
# on org.ghuri:ai-chat by coordinate. Prints what it found; fails on the first missing piece.
#
#   scripts/check-local-repo.sh            the unsigned dry run
#   scripts/check-local-repo.sh --signed   also: a .asc signature beside every file (from a publish with a signing key)
set -euo pipefail
signed=false
[ "${1:-}" = "--signed" ] && signed=true
version=$(sed -n 's/^VERSION_NAME=//p' gradle.properties)
repo=build/local-repo/org/ghuri
fail() { echo "::error::$1"; exit 1; }

# artifact id, then the files it must have (besides .pom and .module)
check() {
  local id=$1; shift
  local dir="$repo/$id/$version"
  [ -d "$dir" ] || fail "missing $id $version in build/local-repo"
  for suffix in .pom .module -sources.jar -javadoc.jar "$@"; do
    local f="$dir/$id-$version$suffix"
    [ -s "$f" ] || fail "missing $f"
    [ -s "$f.md5" ] && [ -s "$f.sha1" ] || fail "missing checksums for $f"
  done
  if $signed; then
    for f in "$dir"/*; do
      case "$f" in *.md5|*.sha1|*.sha256|*.sha512|*.asc) continue;; esac
      [ -s "$f.asc" ] || fail "missing signature $f.asc"
    done
  fi
  local pom="$dir/$id-$version.pom"
  for tag in name description url license developer connection developerConnection; do
    grep -q "<$tag>" "$pom" || fail "$pom has no <$tag>"
  done
  echo "ok  org.ghuri:$id:$version  ($(cd "$dir" && ls | grep -v -E '\.(md5|sha1|sha256|sha512|asc)$' | tr '\n' ' '))"
}

check ai-chat .jar
check ai-chat-android .aar
check ai-chat-jvm .jar
check ai-chat-iosarm64 .klib
check ai-chat-iossimulatorarm64 .klib
check ai-chat-compose .aar

compose="$repo/ai-chat-compose/$version"
grep -q "<artifactId>ai-chat</artifactId>" "$compose/ai-chat-compose-$version.pom" ||
  fail "ai-chat-compose's POM does not depend on org.ghuri:ai-chat"
grep -q '"module": "ai-chat"' "$compose/ai-chat-compose-$version.module" ||
  fail "ai-chat-compose's .module does not depend on org.ghuri:ai-chat"
if grep -q -E '"(chat|demo|ios-shared)"|ghuri-ai-mobile:' "$compose/ai-chat-compose-$version.module"; then
  fail "ai-chat-compose's .module names a project path"
fi
for p in demo ios-shared; do
  [ ! -e "$repo/$p" ] || fail "$p must never be published"
done
if $signed; then echo "ok  every file has a .asc signature"; fi
echo "ok  ai-chat-compose depends on org.ghuri:ai-chat:$version by coordinate; demo and ios-shared are not published"
