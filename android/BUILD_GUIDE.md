# SolSon AI 1.2.0 — Build Guide

> Note: This project has **not** been compiled with Gradle/NDK inside the source-export container (no JDK, Gradle, Android SDK/NDK, `cmake`, `clang++`, or `adb` were available). Perform the steps below on your build workstation.

## Required Toolchain

| Tool | Required Version / Setting | Source |
| --- | --- | --- |
| JDK | **17** (`sourceCompatibility` / `targetCompatibility` / `jvmTarget`) | `app/build.gradle.kts`, `inference-native/build.gradle.kts`, `core-database/build.gradle.kts` |
| Gradle (Wrapper) | **8.10.2** (`gradle-8.10.2-bin.zip`) | `gradle/wrapper/gradle-wrapper.properties` |
| Android Gradle Plugin | **8.7.3** | `gradle/libs.versions.toml` |
| Kotlin / KSP | **2.0.21** / **2.0.21-1.0.28** | `gradle/libs.versions.toml` |
| Android SDK | `compileSdk = 35`, `targetSdk = 35`, `minSdk = 29` | `app/build.gradle.kts` |
| Android NDK | **27.2.12479018** | `app/build.gradle.kts`, `inference-native/build.gradle.kts` |
| CMake | **3.22.1** | `inference-native/build.gradle.kts`, `CMakeLists.txt` |
| Supported ABI | **`arm64-v8a`** only | `CMakeLists.txt` fails loudly on any other ABI |
| App Version | `applicationId = "com.solson.app"`, `versionCode = 3`, `versionName = "1.2.0"` | `app/build.gradle.kts` |

## Native Build Flags Configured

`inference-native/build.gradle.kts` configures CMake with:
- `-DCMAKE_BUILD_TYPE=Release`
- `-DANDROID_STL=c++_shared`
- `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`
- `-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384` (16 KB ELF LOAD alignment)
- `packaging.jniLibs.useLegacyPackaging = false`
- `-DBUILD_SHARED_LIBS=ON`
- `-DLLAMA_BUILD_COMMON=ON`, `-DLLAMA_BUILD_APP=OFF`, `-DLLAMA_BUILD_TESTS=OFF`, `-DLLAMA_BUILD_EXAMPLES=OFF`, `-DLLAMA_BUILD_TOOLS=OFF`, `-DLLAMA_OPENSSL=OFF`, `-DLLAMA_SUBPROCESS=OFF`
- `-DGGML_NATIVE=OFF`, `-DGGML_BACKEND_DL=OFF`, `-DGGML_CPU_ALL_VARIANTS=OFF`, `-DGGML_CPU_KLEIDIAI=<ON|OFF>` (via `-Psolson.kleidiai`, defaults to `ON`), `-DGGML_OPENMP=OFF`, `-DGGML_LLAMAFILE=OFF`
  - **OpenMP note**: Disabled (`OFF`) for Android NDK 27 + AGP 8.7 so `ggml` uses its built-in pthread pool without requiring manual packaging of Clang's dynamic `libomp.so` (matching `llama.cpp/examples/llama.android` and `stable-diffusion.cpp/docs/build.md`).
  - **Offline build option (`solson.kleidiai`)**: `llama.cpp/ggml/src/ggml-cpu/CMakeLists.txt` uses CMake `FetchContent` to download `kleidiai-v1.32.0-src.tar.gz` at configure time when `GGML_CPU_KLEIDIAI=ON`. Pass `-Psolson.kleidiai=false` on offline/air-gapped workstations; `inference-native/build.gradle.kts` forwards `-DGGML_CPU_KLEIDIAI=OFF` directly to CMake with zero remaining CMake configure-time downloads (other audited `FetchContent`/`ExternalProject` paths are inactive under SolSon's flags).
- `-DSD_BUILD_SHARED_LIBS=ON`, `-DSD_BUILD_EXAMPLES=OFF`, `-DSD_WEBP=OFF`, `-DSD_WEBM=OFF`

CMake options configured inside `inference-native/src/main/cpp/CMakeLists.txt`:
- **ABI Alignment**: `add_compile_definitions(GGML_MAX_NAME=128)` is applied before `add_subdirectory("${LLAMA_SRC}" build-llama)` so `llama.cpp`'s `ggml` and `stable-diffusion.cpp` share an identical `struct ggml_tensor` layout (`ggml_extend.hpp:94` asserts `GGML_MAX_NAME >= 128`).
- **GGML Precision Shim**: `solson_ggml_compat.h` is injected via `-include` solely on the `stable-diffusion` target to map removed `ggml_mul_mat_set_prec` / `ggml_flash_attn_ext_set_prec` calls onto `llama.cpp b13267`'s `ggml_prec_set_acc`.
- Vision (`mtmd`): automatically enables `LLAMA_BUILD_MTMD=ON` and `MTMD_VIDEO=OFF` when `llama.cpp/tools/mtmd/CMakeLists.txt` exists (supports both standalone `mtmd` target and legacy `clip.cpp` layout).
- ImageGen (`stable-diffusion.cpp`): disables `SD_BUILD_EXAMPLES`, `SD_BUILD_TESTS`, `SD_WEBP`, `SD_WEBM`, and `SD_BUILD_SHARED_GGML_LIB` so only the core library + bundled `thirdparty/zip` are built, reusing `llama.cpp`'s `ggml` target.
- Optional strictness flags: `-DSOLSON_REQUIRE_MTMD=ON` and `-DSOLSON_REQUIRE_SD=ON` fail configure loudly if native sources are missing.

## Step 1: Ensure External Native Sources Are Present

Both pinned native source trees (`inference-native/src/main/cpp/llama.cpp` at `b13267` and `inference-native/src/main/cpp/stable-diffusion.cpp`) are **already present** in this workspace. To re-fetch on a clean checkout, run from `android/`:

```bash
# 1. Fetch pinned llama.cpp (tag b13267, commit fe1563f36b91a9c99b99e1a347e43edde8e5f880)
./scripts/fetch-llama-cpp.sh

# 2. Fetch pinned stable-diffusion.cpp (default commit 0a7ae07f948eff4611968a65a22bd7c7031ad74f)
./scripts/fetch-sd-cpp.sh
```

Alternatively, pass pre-fetched local directories via CMake arguments:
`-DLLAMA_CPP_DIR=/path/to/llama.cpp` and `-DSD_CPP_DIR=/path/to/stable-diffusion.cpp`.

> Note: AI model weights (`.gguf`, `.safetensors`, etc.) and OCR traineddata (`ara.traineddata`, `eng.traineddata`) are **not** bundled with the project or APK. They are downloaded or imported separately inside the app.

## Step 2: Run Pure-JVM Unit Tests

```bash
./gradlew testDebugUnitTest --stacktrace
```

Runs **12 JUnit test files** (**97 `@Test` methods**) across `:core:database`, `:core:experience-api`, `:core:model`, `:core:resources`, `:core:settings`, `:feature:model-manager`, and `:feature:web-search`.

## Step 3: Build APKs

```bash
# Online Debug APK (default: KleidiAI ON, downloads kleidiai-v1.32.0-src.tar.gz at CMake configure time)
./gradlew :app:assembleDebug --stacktrace

# Offline Debug APK (KleidiAI OFF — zero CMake configure-time downloads; requires pre-populated Gradle cache)
./gradlew :app:assembleDebug -Psolson.kleidiai=false --offline --stacktrace

# Online Release APK (R8 minification + resource shrinking enabled, KleidiAI ON)
./gradlew :app:assembleRelease --stacktrace

# Offline Release APK (R8 minification + resource shrinking enabled, KleidiAI OFF)
./gradlew :app:assembleRelease -Psolson.kleidiai=false --offline --stacktrace
```

To build strict release APKs failing loudly if `mtmd` or `stable-diffusion.cpp` are absent, pass `-DSOLSON_REQUIRE_MTMD=ON` and `-DSOLSON_REQUIRE_SD=ON` to CMake via `inference-native/build.gradle.kts`.

### Expected APK Output Paths
- Debug APK: `android/app/build/outputs/apk/debug/app-debug.apk`
- Release APK (unsigned until configured): `android/app/build/outputs/apk/release/app-release-unsigned.apk`

### Release Signing Note
No keystores or `keystore.properties` files are included. Configure your own signing config locally before shipping a signed release APK.

## Step 4: Verify 16 KB Page-Size Alignment

```bash
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep 'lib/arm64-v8a/'
# Extract .so files into a temp dir, then inspect ELF LOAD segment alignment:
$ANDROID_HOME/ndk/27.2.12479018/toolchains/llvm/prebuilt/*/bin/llvm-readelf -l <extracted_dir>/*.so | grep -E 'File:|LOAD|Align'
```

Confirm all packaged `arm64-v8a` shared libraries (`libsolson_llama.so`, `libsolson_vision.so`, `libsolson_sd.so`, `libggml*.so`, `libllama*.so`, `libc++_shared.so`, and Tesseract/Leptonica `.so` libs) report `Align` >= `0x4000` (16384 bytes).

## Step 5: Install & Smoke Test on Device (e.g. Realme RMX3834, Android 15, 4 GB RAM)

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -c
adb logcat | grep -E 'SolSon|AndroidRuntime|libc|DEBUG|lowmemorykiller'
```

## Gradle Memory Configuration

`gradle.properties` sets `org.gradle.daemon=false`, `org.gradle.parallel=true`, `org.gradle.workers.max=2`, `org.gradle.caching=true`, and `org.gradle.jvmargs=-Xmx3072m -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8`. Adjust locally if your build host has more or less RAM.
