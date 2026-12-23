# SolSon AI 1.2.0

> **An experimental, local-first Android AI assistant built around on-device inference, user-controlled models, and privacy-conscious offline workflows.**

[![Android](https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Language-Kotlin-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4)](https://developer.android.com/compose)
[![Native inference](https://img.shields.io/badge/Inference-llama.cpp-222222)](https://github.com/ggml-org/llama.cpp)
[![Version](https://img.shields.io/badge/Project%20version-1.2.0-blue)](https://github.com/KilluaXSR/SolSon_1.2.0/releases)

**SolSon AI** is an experimental open-source Android application focused on running AI workloads locally on the device. It is designed to let users manage local language models and supporting engines rather than depend on a mandatory cloud AI account.

- **Current repository:** this repository contains the SolSon AI 1.2.0 Android project.
- **Earlier codebase:** [SolSon AI 1.0.0](https://github.com/KilluaXSR/SolSonAi) is the legacy repository and is not the source of truth for 1.2.0.

## Project goals

- Run supported language models on-device through native `llama.cpp` integration.
- Keep conversations, settings, memory, and imported media under local app storage and user control.
- Provide optional local image and video understanding, OCR, image generation, and voice workflows through separate engines.
- Adapt workloads to device resources instead of assuming desktop-class memory or compute.
- Provide English and Arabic interfaces, including right-to-left layout support.
- Keep model weights and other large runtime assets separate from the APK.

## Capabilities in the source

The 1.2.0 source tree includes implementations for the following areas. **Source implementation does not mean every feature has been compiled or verified on a physical device.** See [Project Status](android/PROJECT_STATUS.md) for the exact verification boundary.

| Area | Source-level capability |
|---|---|
| Local text AI | Native JNI integration with `llama.cpp` for on-device GGUF inference |
| Model management | Model catalog, local import, validation, and resumable HTTPS downloads |
| Vision | Separate multimodal vision path using `mtmd` / `clip`; compatible vision model and projector files are required |
| Video | Frame sampling and timestamped frame input for supported vision workflows |
| OCR | Standalone offline OCR using Tesseract, with Arabic and English language data downloaded when needed |
| Image generation | Optional local generation integration through `stable-diffusion.cpp`; compatible model weights are required |
| Voice | Voice input and text-to-speech integration |
| Local data | Conversations, memory, branching, media handling, and user data export |
| Privacy controls | Local credential encryption using Android Keystore, backup restrictions, and an offline-only mode |
| Interface systems | Two independent experiences: Fiber and Classic |
| Localization | English and Arabic resources with RTL support |

These capabilities depend on compatible model files, device resources, and successful builds. No model weights are bundled in the APK or source repository.

## Two independent interface systems

SolSon AI 1.2.0 contains two separate presentation systems:

- **Fiber** — the newer independent experience, designed around its own navigation, layouts, visual language, and resource-aware presentation.
- **Classic** — the preserved original interface, maintained separately from Fiber.

The application shares backend services while keeping the two UI systems isolated. The startup migration policy is designed to select Fiber for clean installs and preserve Classic for existing installations with prior app data.

## Architecture

The Android project is under [`android/`](android/).

Key modules include:

| Module | Responsibility |
|---|---|
| `:app` | Application entry point, lifecycle host, ViewModel, and service adapters |
| `:core:model` | Domain models, memory logic, and conversation branching |
| `:core:database` | Room persistence and database migrations |
| `:core:settings` | DataStore settings and credential protection |
| `:core:localization` | English and Arabic resources |
| `:core:resources` | Resource budgeting and workload coordination |
| `:core:experience-api` | UI-independent contracts between app services and Fiber |
| `:inference:api` | Engine-independent inference contracts |
| `:inference:native` | JNI and CMake integration for native engines |
| `:experience:fiber` | Independent Fiber interface |
| `:feature:*` | Classic interface features |

The project uses Kotlin, Jetpack Compose, AndroidX, Room, DataStore, WorkManager, JNI, and CMake. Native inference is currently targeted at `arm64-v8a`.

## Model and runtime files

Large model files are intentionally managed separately from the application package:

- Text models use the GGUF format.
- Multimodal vision requires a compatible vision model and its matching `mmproj` projector file.
- Image generation requires compatible Stable Diffusion model assets.
- OCR language data is obtained separately when the OCR engine is initialized.

The model catalog includes several small language-model options and larger, higher-memory options. Actual usability depends on available RAM, context length, backend support, and other running applications. A model being listed does not guarantee that it will run on every Android device.

**Model licensing varies.** Review each model's own license and usage terms before downloading or using it. In particular, the catalog marks the Qwen2.5 3B entry as non-commercial under its listed research license.

## Build requirements

The documented build environment is:

| Component | Version / target |
|---|---|
| JDK | 17 |
| Gradle Wrapper | 8.10.2 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.0.21 |
| Android SDK | compile / target 35; minimum 29 |
| Android NDK | 27.2.12479018 |
| CMake | 3.22.1 |
| Native ABI | `arm64-v8a` |

### Build instructions

1. Clone the repository.
2. Open the `android/` directory in Android Studio.
3. Install the required JDK, Android SDK, NDK, and CMake versions listed above.
4. Configure `android/local.properties` with your local Android SDK path.
5. Ensure the pinned native source dependencies are available. On a clean checkout, the fetch scripts are located in `android/scripts/`.
6. From the `android/` directory, run:

```bash
./gradlew testDebugUnitTest
./gradlew :app:assembleDebug
```

For offline build configuration, KleidiAI can be disabled with the documented Gradle property:

```bash
./gradlew :app:assembleDebug -Psolson.kleidiai=false --offline
```

See the detailed [Build Guide](android/BUILD_GUIDE.md) before building. A release APK also requires your own local signing configuration.

## Verification status — read before relying on the source

**Build and basic runtime confirmation:** SolSon AI 1.2.0 was successfully built into an APK, and the resulting application was launched and confirmed working, as reported by the project owner. That build took place outside the source-audit environment described in the detailed status report.

The separate source-audit environment did not contain JDK, Gradle, Android SDK/NDK, CMake, or an Android device, so the audit team could not independently reproduce that build. The following checks remain unconfirmed unless separately recorded:

- Execution of the 97 listed JVM test methods.
- Reproducibility of the build from a clean checkout in the audit environment.
- R8 release processing and 16 KB ELF alignment verification on the delivered APK's native libraries.
- Full device test coverage for RAM pressure, thermal behavior, sustained inference performance, and every Vision/OCR/ImageGen/voice workflow.

The successful APK build and basic app operation are real project milestones, but they do not by themselves prove that every listed feature or every device configuration is production-ready. The detailed [Project Status & Verification Report](android/PROJECT_STATUS.md) distinguishes confirmed build/runtime milestones from tests still pending.

## Documentation

- [Android project overview](android/README.md)
- [Build guide](android/BUILD_GUIDE.md)
- [Project status and verification report](android/PROJECT_STATUS.md)
- [Dependencies and native engine pins](android/DEPENDENCIES.md)

## Repository

- **SolSon AI 1.2.0:** https://github.com/KilluaXSR/SolSon_1.2.0
- **Legacy SolSon AI 1.0.0:** https://github.com/KilluaXSR/SolSonAi

---

SolSon AI is an experimental software project. Review the source, dependency licenses, model licenses, and verification status before using it for important workloads.
