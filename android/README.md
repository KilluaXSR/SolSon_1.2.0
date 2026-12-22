# SolSon AI 1.2.0 (Android)

SolSon AI is a local-first, privacy-focused Android AI application targeting `arm64-v8a` devices (designed with tight memory budgets such as Realme RMX3834, Android 15, 4 GB physical RAM in mind). It combines on-device LLM inference, optional multimodal vision (image + video) inference, standalone offline Arabic+English OCR (`Tesseract4Android 4.9.0`), optional local image generation (`stable-diffusion.cpp`), voice input/TTS, local media management, smart hybrid memory, conversation branching, optional Brave web search, user data export, and full English/Arabic (RTL) localization.

## Architecture Overview

SolSon AI uses **two independent presentation systems** that share application-scoped backend services without sharing UI modules:

- **Fiber (`:experience:fiber`)**: Independent visual identity, navigation, layouts, iconography, animations, and resource-aware presentation built strictly against UI-free contracts in `:core:experience-api`. Zero dependencies on Classic `:feature:*` modules and never receives raw secrets (only `braveSearchConfigured: Boolean`).
- **Classic (`:feature:*`)**: Separate, complete interface system preserving the original screens, layouts, and controls (`:feature:chat`, `:feature:media`, `:feature:memory`, `:feature:model-manager`, `:feature:settings`, `:feature:web-search`).
- **`:app` adapter & lifecycle host**: Bridges shared application services (`SharedImageGenService`, `SharedVisionService`, `LocalOcrService`, `SharedVoiceService`, `SharedAttachmentService`, `UserDataExportService`, `WorkloadCoordinator`, repositories, Room DB v3, and `inferenceEngine`) to both Fiber and Classic.
- **Startup migration policy**: Clean installs default to `FIBER`; upgrades with existing preferences or database preserve `CLASSIC`; explicit or unknown stored values are never overwritten.

## Module Structure

```text
android/
├── app/                     # Entry point, ViewModel, Fiber adapter, shared services, LocalOcrService
├── core-model/              # Domain models, SmartMemoryEngine, ConversationBranching, OutputSanitizer
├── core-ui/                 # Shared base UI helpers for Classic
├── core-database/           # Room database v3 (entities, DAOs, MIGRATION_1_2, MIGRATION_2_3, tests)
├── core-settings/           # DataStore preferences & Android Keystore AES-256-GCM credential cipher
├── core-localization/       # English (values) and Arabic RTL (values-ar) string resources (391 keys)
├── core-resources/          # ResourceBudgetManager, TrimMemoryClassifier, WorkloadCoordinator
├── core-experience-api/     # UI-free DTOs and port contracts between :app and :experience:fiber
├── inference-api/           # Engine-agnostic inference, benchmark, and PerformanceAdvisor contracts
├── inference-native/        # JNI bridges & CMake build for llama.cpp, mtmd/clip, and stable-diffusion.cpp
├── experience-fiber/        # Independent Fiber experience UI
├── feature-chat/            # Classic chat screen and ChatCoordinator
├── feature-media/           # Classic media library and local image editing studio
├── feature-memory/          # Classic user profile & memory notes management
├── feature-model-manager/   # GGUF model catalog, resumable HTTPS downloader, local import/validation
├── feature-settings/        # Classic settings screen (rights, privacy, data export, inference, offline mode)
├── feature-web-search/      # Optional Brave Search HTTP client (disabled in offline-only mode)
├── gradle/                  # Gradle Wrapper (8.10.2) & libs.versions.toml version catalog
├── scripts/                 # Reproducible fetch scripts for llama.cpp and stable-diffusion.cpp
├── build.gradle.kts         # Root Gradle plugin declarations
├── settings.gradle.kts      # Module registry (includes group-scoped JitPack for Tesseract4Android)
├── gradle.properties        # Memory/build defaults
├── gradlew / gradlew.bat    # Gradle Wrapper scripts
└── .gitignore               # Excludes native vendor trees, weights, keystores, builds, temp files
```

## Opening & Building

1. Both pinned native source trees (`llama.cpp b13267` and `stable-diffusion.cpp`) are already populated under `inference-native/src/main/cpp/` (on a fresh checkout, run `./scripts/fetch-llama-cpp.sh` and `./scripts/fetch-sd-cpp.sh` from `android/`).
2. Open `android/` in **Android Studio** (JDK 17, Android SDK 35, NDK `27.2.12479018`, CMake `3.22.1`) or build via Gradle CLI.
3. Configure your local `local.properties` with `sdk.dir` (not included in source).

See `BUILD_GUIDE.md` for exact build/test/alignment commands, `DEPENDENCIES.md` for pinned commits and licenses, and `PROJECT_STATUS.md` for honest source-level verification status.
