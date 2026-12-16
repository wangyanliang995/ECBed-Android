#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/main/java/com/ecbed/remote/Protocol.java tests/ProtocolTest.java
java -cp "$out" ProtocolTest
