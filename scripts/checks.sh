#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
python3 scripts/version.py
python3 -m unittest discover -s checks -p 'test_*.py'
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
javac -d "$work" app/src/main/java/com/mjreader/{ReadingText,ReadingPace}.java checks/{ReadingText,ReadingPace}Check.java
java -cp "$work" ReadingTextCheck
java -cp "$work" com.mjreader.ReadingPaceCheck
./gradlew --no-daemon assembleDebug assembleDebugAndroidTest lintDebug "$@"
