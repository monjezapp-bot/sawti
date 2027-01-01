#!/bin/sh
# Builds the on-device engine (llama.cpp + sawti-llm) for Android with the NDK.
# Needs: NDK r27+ at $ANDROID_NDK, cmake, and llama.cpp source at $LLAMA_SRC.
# Produces libs-llama/<abi>/*.so ready for build.sh.
set -e
NDK="${ANDROID_NDK:?set ANDROID_NDK}"
SRC="${LLAMA_SRC:?set LLAMA_SRC (a llama.cpp checkout, tag b13879 tested)}"
TC="$NDK/build/cmake/android.toolchain.cmake"
HERE=$(pwd)

ABIS="${ABIS:-arm64-v8a x86_64}"
for abi in $ABIS; do
  case $abi in
    arm64-v8a) TRIPLE=aarch64-linux-android24; LIBCXX=aarch64-linux-android ;;
    x86_64)    TRIPLE=x86_64-linux-android24;  LIBCXX=x86_64-linux-android ;;
  esac
  cmake -S "$SRC" -B "b-$abi" \
    -DCMAKE_TOOLCHAIN_FILE="$TC" -DANDROID_ABI=$abi -DANDROID_PLATFORM=android-24 \
    -DCMAKE_BUILD_TYPE=Release -DLLAMA_STANDALONE=ON -DLLAMA_BUILD_COMMON=ON \
    -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF \
    -DLLAMA_BUILD_SERVER=OFF -DLLAMA_CURL=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF \
    -DGGML_LLAMAFILE=OFF -DLLAMA_OPENSSL=OFF
  cmake --build "b-$abi" --target llama -j2

  mkdir -p "libs-llama/$abi"
  "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/${TRIPLE}-clang++" -O2 -std=c++17 -fPIC \
    -o "libs-llama/$abi/libsawti-llm-exec.so" app/src/main/jni/sawti-llm.cpp \
    -I "$SRC/include" -I "$SRC/ggml/include" -L "b-$abi/bin" \
    -lllama -lggml -lggml-base -lggml-cpu

  cp "b-$abi/bin/libllama.so" "b-$abi/bin/libggml.so" \
     "b-$abi/bin/libggml-base.so" "b-$abi/bin/libggml-cpu.so" "libs-llama/$abi/"
  cp "$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/$LIBCXX/libc++_shared.so" \
     "libs-llama/$abi/"

  "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded libs-llama/$abi/*.so
  rm -rf "b-$abi"
done
echo "OK -> libs-llama/"
