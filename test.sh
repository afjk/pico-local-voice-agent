#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
source tools/common.sh
out=$(mktemp -d "$w/test.XXXXXX")
javac --release 8 -Xlint:-options -encoding UTF-8 -d "$out" core/{Vad,Anticipation,Phrase}.java tests/*.java
java -cp "$out" jp.localvoice.core.VadTest
java -cp "$out" jp.localvoice.core.PolicyTest
