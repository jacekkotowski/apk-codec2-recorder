#!/bin/bash
# Computer test of the text beside a recording (Transcript.java, 2.10). Words.java needs a phone: see PLAN.md "Text while recording".
set -e
cd "$(dirname "$0")/../.."
O=tests/text/out; rm -rf $O; mkdir -p $O
javac -nowarn -encoding UTF-8 -d $O app/src/pl/dyktafon/Transcript.java app/src/pl/dyktafon/Scribe.java app/src/pl/dyktafon/Asr.java tests/text/TT.java tests/text/WT.java 2>&1 | grep -v "^Picked up" || true
java -cp $O pl.dyktafon.TT 2>&1 | grep -v "^Picked up"; [ "${PIPESTATUS[0]}" = 0 ]
# Scribe (2.11; TinyASR since 2.16): the cutter with a stand-in, then real TinyASR on whisper.cpp's jfk.wav (fetched once) through the
# app's own JNI code built for this computer (needs cargo, gcc and a JDK) and the models build.sh puts in the APK.
. ./asrflags.sh; asr_models
JH=$(dirname $(dirname $(readlink -f $(which javac))))
(cd $ASR && CARGO_TARGET_DIR=../../build-asr cargo build -q --release --features c-api)
gcc -O2 -fPIC -shared -I$JH/include -I$JH/include/linux -I$ASR/include -o $O/libasr.so app/jni/asrjni.c build-asr/release/libtinyasr.a -lpthread -ldl -lm
J=tests/text/jfk.wav; [ -f $J ] || curl -fsSL -o $J https://raw.githubusercontent.com/ggml-org/whisper.cpp/v1.7.6/samples/jfk.wav
java -Djava.library.path=$O -cp $O pl.dyktafon.WT $ASRM $J 2>&1 | grep -v "^Picked up"; [ "${PIPESTATUS[0]}" = 0 ]
