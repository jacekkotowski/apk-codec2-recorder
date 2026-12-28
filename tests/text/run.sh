#!/bin/bash
# Computer test of the text beside a recording (Transcript.java, 2.10). Words.java needs a phone: see PLAN.md "Text while recording".
set -e
cd "$(dirname "$0")/../.."
O=tests/text/out; rm -rf $O; mkdir -p $O
javac -nowarn -encoding UTF-8 -d $O app/src/pl/dyktafon/Transcript.java app/src/pl/dyktafon/Scribe.java app/src/pl/dyktafon/WhisperLib.java tests/text/TT.java tests/text/WT.java 2>&1 | grep -v "^Picked up" || true
java -cp $O pl.dyktafon.TT 2>&1 | grep -v "^Picked up"; [ "${PIPESTATUS[0]}" = 0 ]
# Scribe (2.11, text with Whisper): the cutter with a stand-in; with WHISPER_MODEL set, real Whisper on whisper.cpp's jfk.wav, through
# the app's own JNI code built for this computer (needs cmake and a JDK).
M=${WHISPER_MODEL:-}; ARGS=""
if [ -n "$M" ]; then
  B=build-whisper/host; JH=$(dirname $(dirname $(readlink -f $(which javac))))
  cmake -S third_party/whisper.cpp-1.9.6 -B $B -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF -DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_SERVER=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_CCACHE=OFF > $O/cmake.log 2>&1
  cmake --build $B --target whisper >> $O/cmake.log 2>&1
  g++ -O2 -fPIC -shared -I$JH/include -I$JH/include/linux -Ithird_party/whisper.cpp-1.9.6/include -Ithird_party/whisper.cpp-1.9.6/ggml/include -o $O/libwsp.so app/jni/whisperjni.cpp -Wl,--start-group $B/src/libwhisper.a $B/ggml/src/libggml.a $B/ggml/src/libggml-cpu.a $B/ggml/src/libggml-base.a -Wl,--end-group -lpthread
  ARGS="$M third_party/whisper.cpp-1.9.6/samples/jfk.wav"
fi
java -Djava.library.path=$O -cp $O pl.dyktafon.WT $ARGS 2>&1 | grep -v "^Picked up"; [ "${PIPESTATUS[0]}" = 0 ]
