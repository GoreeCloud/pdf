#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
fetch() {
  local path=$1 name=$2 digest=$3
  curl --proto '=https' --tlsv1.2 --fail --silent --show-error --connect-timeout 10 --max-time 60 --retry 3 --retry-max-time 45 "https://repo.maven.apache.org/maven2/$path" -o "$tmp/$name"
  printf '%s  %s\n' "$digest" "$tmp/$name" | sha256sum -c -
}
fetch org/junit/platform/junit-platform-console-standalone/1.13.4/junit-platform-console-standalone-1.13.4.jar junit.jar 3fdfc37e29744a9a67dd5365e81467e26fbde0b7aa204e6f8bbe79eeaa7ae892
fetch org/assertj/assertj-core/3.27.7/assertj-core-3.27.7.jar assertj.jar c4a445426c3c2861666863b842cc4ec7bbb1c4226fefd370b6d2fe83d6c4ff0f
fetch org/apache/pdfbox/pdfbox/3.0.8/pdfbox-3.0.8.jar pdfbox.jar 97647cfbde61ebcfc06b4cf8c9b0ffcaaee073396eceb4a7f6836a9b9128903c
fetch org/apache/pdfbox/pdfbox-io/3.0.8/pdfbox-io-3.0.8.jar pdfbox-io.jar 36a0e04001010b4c764857817412b96339930b19755e728959805cc0352061b2
fetch org/apache/pdfbox/fontbox/3.0.8/fontbox-3.0.8.jar fontbox.jar a1915c24e3edbe0ecec93896dfbf6d41427810b663ade97bd4e8bae86ec3fdab
fetch commons-logging/commons-logging/1.4.0/commons-logging-1.4.0.jar commons-logging.jar d175dbd751dd782a63bde28c7a039520e971f25e84b79c19b8435edc3603e0dc
(cd "$tmp"; sha256sum -c "$OLDPWD/imported/pdfbox/DEPENDENCIES.sha256")
sha256sum -c imported/stirling/SHA256SUMS
runtime="$tmp/pdfbox.jar:$tmp/pdfbox-io.jar:$tmp/fontbox.jar:$tmp/commons-logging.jar"
mkdir "$tmp/classes"
find imported/stirling/src/main/java src/main/java -name '*.java' -print0 | xargs -0 javac --release 21 -cp "$runtime" -d "$tmp/classes"
find imported/stirling/src/test/java src/test/java -name '*.java' -print0 | xargs -0 javac --release 21 -cp "$tmp/classes:$tmp/junit.jar:$tmp/assertj.jar:$runtime" -d "$tmp/classes"
timeout 120s java -Dpdfbox.fontcache="$tmp" -Xmx512m -jar "$tmp/junit.jar" execute --class-path "$tmp/classes:$tmp/assertj.jar:$runtime" --scan-class-path --disable-ansi-colors --details summary --fail-if-no-tests
