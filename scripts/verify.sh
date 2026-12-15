#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
fetch() {
  local path=$1 name=$2 digest=$3
  curl --proto '=https' --tlsv1.2 --fail --silent --show-error --max-time 60 "https://repo.maven.apache.org/maven2/$path" -o "$tmp/$name"
  printf '%s  %s\n' "$digest" "$tmp/$name" | sha256sum -c -
}
fetch org/junit/platform/junit-platform-console-standalone/1.13.4/junit-platform-console-standalone-1.13.4.jar junit.jar 3fdfc37e29744a9a67dd5365e81467e26fbde0b7aa204e6f8bbe79eeaa7ae892
fetch org/assertj/assertj-core/3.27.6/assertj-core-3.27.6.jar assertj.jar b27872b049abc88e23c853ce5917945dd57d43bd31175d852e3941d2a6fd0231
sha256sum -c imported/stirling/SHA256SUMS
mkdir "$tmp/classes"
find imported/stirling/src/main/java src/main/java -name '*.java' -print0 | xargs -0 javac --release 21 -d "$tmp/classes"
find imported/stirling/src/test/java src/test/java -name '*.java' -print0 | xargs -0 javac --release 21 -cp "$tmp/classes:$tmp/junit.jar:$tmp/assertj.jar" -d "$tmp/classes"
java -jar "$tmp/junit.jar" execute --class-path "$tmp/classes:$tmp/assertj.jar" --scan-class-path --disable-ansi-colors --details summary --fail-if-no-tests
