#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK r27c}"
work="${HIGHS_WORK:-$PWD/.mobile-deps/native}"
mkdir -p "$work"
src="$work/highspy-1.16.1"
if [[ ! -f "$work/highs.tar.gz" ]]; then
  curl -fSL --retry 3 https://files.pythonhosted.org/packages/9f/b1/040e791d2413db80fe232c090ccc3b95abf090818fff2cbd896f1353527c/highspy-1.16.1.tar.gz -o "$work/highs.tar.gz"
fi
echo "09d0f85d61ca8b1caa0b7bcaa02e75a51d11aaa5ff789b9d19637a99db6c56d4  $work/highs.tar.gz" | shasum -a 256 -c -
tar xzf "$work/highs.tar.gz" -C "$work"
# The PyPI sdist omits the CLI and pkg-config templates, unused by the C API.
mkdir -p "$src/app"
touch "$src/app/CMakeLists.txt" "$src/highs.pc.in"
# Use the same unity batch size and unique-ID macros as the upstream macOS build.
echo 'set_target_properties(highs PROPERTIES UNITY_BUILD ON UNITY_BUILD_BATCH_SIZE 8 UNITY_BUILD_UNIQUE_ID "HIGHS_UNITY_ID")' >> "$src/highs/CMakeLists.txt"
cmake -S "$src" -B "$work/arm64" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
  -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS_RELEASE="-O2 -g0 -DNDEBUG" \
  -DBUILD_TESTING=OFF -DBUILD_EXAMPLES=OFF -DBUILD_CXX_EXE=OFF -DZLIB=OFF \
  -DBUILD_SHARED_LIBS=ON -DBUILD_SHARED_EXTRAS_LIB=OFF -DCMAKE_INTERPROCEDURAL_OPTIMIZATION=OFF
cmake --build "$work/arm64" --target highs -j "${JOBS:-4}"
mkdir -p .mobile-deps/jni/arm64-v8a .mobile-deps/notices
cp -L "$(find "$work/arm64" -name libhighs.so -print -quit)" .mobile-deps/jni/arm64-v8a/libhighs.so
cp "$src"/{LICENSE.txt,THIRD_PARTY_NOTICES.md} .mobile-deps/notices/
