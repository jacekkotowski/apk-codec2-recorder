#!/bin/bash
# Computer test of the text beside a recording (Transcript.java, 2.10). Words.java needs a phone: see PLAN.md "Text while recording".
set -e
cd "$(dirname "$0")/../.."
O=tests/text/out; rm -rf $O; mkdir -p $O
javac -nowarn -encoding UTF-8 -d $O app/src/pl/dyktafon/Transcript.java tests/text/TT.java 2>&1 | grep -v "^Picked up" || true
java -cp $O pl.dyktafon.TT 2>&1 | grep -v "^Picked up"; [ "${PIPESTATUS[0]}" = 0 ]
