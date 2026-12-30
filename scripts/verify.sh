#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
JAVA11_HOME="${JAVA11_HOME:-/opt/homebrew/opt/openjdk@11/libexec/openjdk.jdk/Contents/Home}"
JAVA21_HOME="${JAVA21_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
MVN="${MVN:-mvn}"

[[ -x "$JAVA11_HOME/bin/java" ]] || {
  printf 'JDK 11 not found at %s; set JAVA11_HOME\n' "$JAVA11_HOME" >&2
  exit 1
}
[[ -x "$JAVA21_HOME/bin/java" ]] || {
  printf 'JDK 21 not found at %s; set JAVA21_HOME\n' "$JAVA21_HOME" >&2
  exit 1
}

printf '[verify] Building and testing the main HPI with JDK 11\n'
export JAVA_HOME="$JAVA11_HOME"
"$MVN" -B -ntp -Daether.dependencyCollector.impl=df \
  -f "$ROOT_DIR/pom.xml" clean install

printf '[verify] Running Jenkins 2.554 / workflow-cps 4275 smoke test with JDK 21\n'
export JAVA_HOME="$JAVA21_HOME"
"$MVN" -B -ntp -Daether.dependencyCollector.impl=df \
  -f "$ROOT_DIR/compat/modern/pom.xml" test

printf '\n[verify] HPI: %s\n' "$ROOT_DIR/target/pipeline-scm-agent-node.hpi"
