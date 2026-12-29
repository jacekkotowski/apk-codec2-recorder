# Whisper for text (2.11): whisper.cpp 1.9.6 (third_party/, unchanged upstream files, MIT). CMake builds static whisper and ggml once per
# processor type into build-whisper/ (kept between builds: the first build takes minutes), then clang links them with app/jni/whisperjni.cpp.
# 64-bit ARM gets two libraries: libwsp82.so for processors with the dot-product and half-float instructions (most phones from 2018 on, much
# faster) and libwsp.so for older ones; WhisperLib picks one by /proc/cpuinfo.
WSP=third_party/whisper.cpp-1.9.6
whisper_lib() { # out-dir abi clang-target lib-name [arm-arch]
 local o=$1 abi=$2 tgt=$3 name=$4 arch=$5 b=build-whisper/$2-$4; mkdir -p build-whisper
 flock build-whisper/.configure cmake -S $WSP -B $b -G Ninja -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=$abi -DANDROID_PLATFORM=android-29 \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF -DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_TESTS=OFF \
  -DWHISPER_BUILD_SERVER=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_CCACHE=OFF ${arch:+-DGGML_CPU_ARM_ARCH=$arch} > $b.log 2>&1 || { tail -5 $b.log; return 1; }
 cmake --build $b --target whisper >> $b.log 2>&1 || { grep -m5 error $b.log; return 1; }
 $TC/clang++ --target=$tgt -O2 -fPIC -shared -fvisibility=hidden -static-libstdc++ -I$WSP/include -I$WSP/ggml/include -Wl,-z,max-page-size=16384 \
  -Wl,--no-undefined -Wl,--gc-sections -Wl,--exclude-libs,ALL -o $o/lib/$abi/lib$name.so app/jni/whisperjni.cpp \
  -Wl,--start-group $b/src/libwhisper.a $b/ggml/src/libggml.a $b/ggml/src/libggml-cpu.a $b/ggml/src/libggml-base.a -Wl,--end-group -llog -lm -ldl
 $TC/llvm-strip --strip-unneeded $o/lib/$abi/lib$name.so
}
