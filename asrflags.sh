# TinyASR for text (2.16): third_party/tinyasr-c2e03f2 (github.com/dkaraush/tinyasr at c2e03f2, Apache 2.0, unchanged upstream files),
# built by cargo as a static library for each processor type, then linked by clang with app/jni/asrjni.c into libasr.so (16 KB pages).
# tinypar.tpar (paragraphs, 2.17) is the fifth model file.
# Needs rustup with the three Android targets (setup.sh adds them). The models (about 70 MB, gzipped) are fetched once from the same
# commit into third_party/tinyasr-models/ (not in git) and go into the APK as assets/asr/*.gz; Asr.java unpacks them on the phone.
ASR=third_party/tinyasr-c2e03f2; ASRM=third_party/tinyasr-models
ASR_URL=https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models
ASR_SUMS="571550b959e5214de3d8426db75cf108eda63bb532795200c32f0838fbb91849  pl-cs-sk.tzf.gz
7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20  en-es-it-pt.tzf.gz
4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13  silero_vad.onnx.gz
3c5a84e8ef21c8245f07a9fe1f3ea2c0bf1366b2a2db7ecc26668d491ecf8e79  tinylid.bin.gz
e8b35212b43fd673de7fd86ced813fe44a2b126132a52b1c394d227e04917f4c  tinypar.tpar.gz"
asr_models() { # fetches and checks the four model files once
 mkdir -p $ASRM
 for f in $(echo "$ASR_SUMS" | awk '{print $2}'); do
  if [ ! -f $ASRM/$f ]; then curl -fsSL -o $ASRM/$f.part $ASR_URL/$f && mv -f $ASRM/$f.part $ASRM/$f || true; fi
 done
 (cd $ASRM && echo "$ASR_SUMS" | sha256sum -c --quiet) || { echo "TinyASR models: download or checksum failed"; return 1; }
}
asr_lib() { # out-dir abi clang-target
 local o=$1 abi=$2 tgt=$3 rt rf=
 # 32-bit ARM: its kernels use NEON, which every armeabi-v7a phone Android supports has
 case $abi in arm64-v8a) rt=aarch64-linux-android;; armeabi-v7a) rt=armv7-linux-androideabi; rf="-C target-feature=+neon,+v7,+vfp4";; x86_64) rt=x86_64-linux-android;; esac
 (cd $ASR && CARGO_TARGET_DIR=../../build-asr RUSTFLAGS="$rf" cargo build -q --release --features c-api --target $rt) || return 1
 $TC/clang --target=$tgt -O2 -fPIC -shared -fvisibility=hidden -I$ASR/include -Wl,-z,max-page-size=16384 -Wl,--no-undefined -Wl,--gc-sections \
  -Wl,--exclude-libs,ALL -o $o/lib/$abi/libasr.so app/jni/asrjni.c build-asr/$rt/release/libtinyasr.a -llog -lm -ldl
 $TC/llvm-strip --strip-unneeded $o/lib/$abi/libasr.so
}
