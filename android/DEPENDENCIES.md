# SolSon AI 1.2.0 — Dependencies & Native Engine Pins

## External Native Dependencies

### 1. `llama.cpp` (Text Inference + Multimodal `mtmd`/`clip` Vision)
- **Repository**: `https://github.com/ggml-org/llama.cpp`
- **Pinned Tag**: `b13267`
- **Pinned Commit**: `fe1563f36b91a9c99b99e1a347e43edde8e5f880`
- **Fetch Archive**: `https://github.com/ggml-org/llama.cpp/archive/fe1563f36b91a9c99b99e1a347e43edde8e5f880.tar.gz`
- **Metadata File**: `inference-native/LLAMA_CPP_COMMIT.txt`
- **Fetch Script**: `scripts/fetch-llama-cpp.sh` (**currently vendored** at `inference-native/src/main/cpp/llama.cpp`)
- **Target Path**: `inference-native/src/main/cpp/llama.cpp`
- **JNI & Header Compatibility Notes**:
  - Verified directly against real vendored `llama.cpp b13267` headers: `75 / 75` symbols referenced by `solson_llama_jni.cpp` and `solson_vision_jni.cpp` exist (including `llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch)`, `common_batch`, `common_chat_params.prompt.str()`, `common_chat_input`, `common_chat_parse`, `common_json::dump_safe`, `llama_vocab_is_eog`).
  - `solson_vision_jni.cpp` fixed to zero-initialize `mtmd_input_text` and set `input_text.text_len = full_prompt.size()` (required by `mtmd.cpp:1779`).
  - `CMakeLists.txt` enables `LLAMA_BUILD_MTMD=ON` and `MTMD_VIDEO=OFF` when `tools/mtmd/CMakeLists.txt` exists, supporting both standalone `mtmd` targets and legacy `clip.cpp` layout.
  - **Build-time fetch note**: `ggml/src/ggml-cpu/CMakeLists.txt:630-683` uses CMake `FetchContent` to download `kleidiai-v1.32.0-src.tar.gz` (MD5 `05f1953428ffe8e8c7f585dc6d508887`) when `GGML_CPU_KLEIDIAI=ON` on ARM64. Pass `-Psolson.kleidiai=false` to Gradle for offline builds (`inference-native/build.gradle.kts` forwards `-DGGML_CPU_KLEIDIAI=OFF`). All other audited `FetchContent`/`ExternalProject` paths (`GGML_OPENMP_FETCH`, `llguidance_ext`, `boringssl`/`libressl`, and `stable-diffusion.cpp`'s nested `ggml`) are inactive under SolSon's flags.
  - **Unverified at compile/link time**: no JDK/Gradle/NDK/CMake toolchain was available in the export container.

### 2. `stable-diffusion.cpp` (Local Image Generation)
- **Repository**: `https://github.com/leejet/stable-diffusion.cpp`
- **Pinned Default Commit**: `0a7ae07f948eff4611968a65a22bd7c7031ad74f` (`master-584-0a7ae07`, includes CVE-2026-47748 fix)
- **Fetch Script**: `scripts/fetch-sd-cpp.sh` (accepts `SD_CPP_COMMIT=<40-char-sha>` or `--commit <sha>`; rejects floating branches)
- **Target Path**: `inference-native/src/main/cpp/stable-diffusion.cpp` (**currently present on disk** with `include/stable-diffusion.h`, `src/`, `ggml/`, and `thirdparty/zip.{c,h}`)
- **Compatibility Audit Notes**:
  1. Verified directly against `include/stable-diffusion.h`: `sd_ctx_params_t`, `sd_img_gen_params_t`, `sd_tiling_params_t`, `EULER_A_SAMPLE_METHOD`, `SD_TYPE_COUNT`, `STD_DEFAULT_RNG`, `sd_set_log_callback`, `sd_set_progress_callback`, `new_sd_ctx`, `free_sd_ctx`, `generate_image`.
  2. `solson_sd_jni.cpp` fixed: removed invalid `#ifdef EULER_A_SAMPLE_METHOD` guard (enum constant, not macro) and added explicit `#include <cstdlib>` for `free()`.
  3. **GGML ABI fix**: `stable-diffusion.cpp/src/ggml_extend.hpp:94` asserts `GGML_MAX_NAME >= 128`, whereas `llama.cpp` defaults to `64`. `CMakeLists.txt` defines `add_compile_definitions(GGML_MAX_NAME=128)` before `add_subdirectory("${LLAMA_SRC}")` so `struct ggml_tensor` layout is identical across all native targets.
  4. **GGML precision API shim**: `llama.cpp b13267` replaced `ggml_mul_mat_set_prec` / `ggml_flash_attn_ext_set_prec` with `ggml_prec_set_acc` (`ggml.c:3312`). `solson_ggml_compat.h` maps both removed functions onto `ggml_prec_set_acc` and is injected solely into target `stable-diffusion` via `-include` without modifying upstream sources. All 4 call sites pass `GGML_PREC_F32` (`10` in both trees).
  5. `SD_WEBP`, `SD_WEBM`, `SD_BUILD_EXAMPLES`, `SD_BUILD_TESTS`, and `SD_BUILD_SHARED_GGML_LIB` are forced `OFF` in `CMakeLists.txt` so only core SD + `thirdparty/zip` compile.
  6. Upstream `sd_progress_cb_t` returns `void`, so cancellation stops before generation starts or discards output upon return.

## Gradle / Maven Dependencies (`gradle/libs.versions.toml`)

### Plugins
| Alias | ID | Version |
| --- | --- | --- |
| `android-application` | `com.android.application` | `8.7.3` |
| `android-library` | `com.android.library` | `8.7.3` |
| `kotlin-android` | `org.jetbrains.kotlin.android` | `2.0.21` |
| `kotlin-jvm` | `org.jetbrains.kotlin.jvm` | `2.0.21` |
| `kotlin-compose` | `org.jetbrains.kotlin.plugin.compose` | `2.0.21` |
| `kotlin-serialization` | `org.jetbrains.kotlin.plugin.serialization` | `2.0.21` |
| `ksp` | `com.google.devtools.ksp` | `2.0.21-1.0.28` |

### Libraries
| Group / Artifact | Version |
| --- | --- |
| `androidx.core:core-ktx` | `1.15.0` |
| `androidx.appcompat:appcompat` | `1.7.0` |
| `androidx.activity:activity-compose` | `1.9.3` |
| `androidx.lifecycle:lifecycle-runtime-ktx` / `runtime-compose` / `viewmodel-compose` | `2.8.7` |
| `androidx.navigation:navigation-compose` | `2.8.5` |
| `androidx.browser:browser` | `1.8.0` |
| `androidx.compose:compose-bom` (ui, graphics, tooling, preview, material3, foundation) | `2024.12.01` |
| `androidx.room:room-runtime` / `room-ktx` / `room-compiler` / `room-testing` | `2.6.1` |
| `androidx.datastore:datastore-preferences` | `1.1.1` |
| `androidx.work:work-runtime-ktx` | `2.10.0` |
| `com.squareup.okhttp3:okhttp` / `mockwebserver` | `4.12.0` |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` / `android` / `test` | `1.9.0` |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | `1.7.3` |
| `cz.adaptech.tesseract4android:tesseract4android` (JitPack, strictly group-scoped) | `4.9.0` |
| `junit:junit` | `4.13.2` |
| `androidx.test.ext:junit` | `1.2.1` |

## Runtime-Only Downloads (Not Bundled in APK)
- **LLM GGUF catalog (6 models, ALL 6/6 exact sizes + SHA-256 verified live against Hugging Face API)**:
  - `N1` (`Qwen3-0.6B-Q4_K_M.gguf`, Apache-2.0) — `396,705,472` bytes, SHA-256 `ac2d9771...7c974c1780d524a`.
  - `N2` (`Qwen3-1.7B-Q4_K_M.gguf`, Apache-2.0) — `1,107,409,472` bytes, SHA-256 `b139949c...2c0d91fa181897`.
  - `R1_1_5B` (`DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf`, MIT) — `1,117,320,800` bytes, SHA-256 `1741e5b2...cfe069af3838ee2f`.
  - `LLAMA32_1B` (`Llama-3.2-1B-Instruct-Q4_K_M.gguf`, Meta Llama 3.2 Community) — `807,694,464` bytes, SHA-256 `6f85a640...fece9385611df83`.
  - `LLAMA32_3B` (`Llama-3.2-3B-Instruct-Q4_K_M.gguf`, Meta Llama 3.2 Community, `requiresHighRam`) — `2,019,377,696` bytes, SHA-256 `6c1a2b41...f296ad037c728ff`.
  - `QWEN25_3B` (`Qwen2.5-3B-Instruct-Q4_K_M.gguf`, Qwen Research License — **Non-Commercial**, `requiresHighRam`) — `1,929,903,264` bytes, SHA-256 `9c9f56a3...235dd9d23253f94`.
- **Offline OCR traineddata (`tesseract-ocr/tessdata_fast`, Apache-2.0, BOTH 2/2 exact sizes + SHA-256 verified live over HTTPS)**:
  - `eng.traineddata`: `4,113,088` bytes, SHA-256 `7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2`.
  - `ara.traineddata`: `1,432,056` bytes, SHA-256 `e3206d3dc87fd50c24a0fb9f01838615911d25168f4e64415244b67d2bb3e729`.
- **Vision model & `mmproj` projector weights**: imported separately via SAF `content://` picker.
- **Stable Diffusion model weights**: imported separately via SAF `content://` picker.
- **Optional Brave Search API key**: user-supplied at runtime; encrypted via Android Keystore AES-256-GCM.

## Generated Artifacts Not Yet Present
- `core-database/schemas/` JSON schema files: configured via KSP (`room.schemaLocation`), `exportSchema = true`, not yet generated because Gradle/KSP has not run in this container.
