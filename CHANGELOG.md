# Changelog

All notable changes to **AndroLLM** are documented in this file.

## [1.0.7] - 2026-12-11
### Added
- **On-Device Offline AI**: Dual-backend local inference supporting **Google LiteRT-LM** (`.litertlm`, GPU with automatic CPU fallback) and **llama.cpp** (`.gguf`, `libandrollm_llama.so` compiled for `arm64-v8a` and `x86_64`).
- **Offline Model Catalog & Download Manager**: Verified `.litertlm` and `.gguf` models (`Qwen3 0.6B`, `Qwen2.5 1.5B Instruct`, `DeepSeek R1 Distill Qwen 1.5B`, `Gemma 4 E2B IT`, `Gemma 4 E4B IT`, `Gemma 3 1B`, `Llama 3.2 1B`, `Qwen3 1.7B`), compact cards, model info dialog with capability badges, and **Import Model** SAF picker.
- **Online / Offline Mode Isolation**: Floating pill-shaped Liquid Glass top navbar with Online/Offline slider, dedicated local model picker, and `Add Model` button in Offline Mode.
- **First-Launch Provider Initialization**: Structured concurrency initialization (`ProviderInitState`) with Liquid Glass loading dialog and readiness guard in Chat.

### Fixed
- Online Model Picker constrained to 50% screen height with synchronized Auto/Manual routing state.
- Offline Mode user and assistant message persistence in `ChatViewModel`.
- Voice input fallback to `RecognizerIntent.ACTION_RECOGNIZE_SPEECH`.

## [1.0.5] - 2026-12-10
### Added
- **FreeModel** provider (`https://freemodel.in/v1/`).
- **Get API Key** directory button on the Providers screen with website icons and curated free-tier provider links.
- **Fetch Models** live preview checklist inside the Add Provider / Add Key dialog so only selected available models are imported.
- **Provider Test Report** popup dialog after running **Test**, showing working vs. invalid/failed providers and models.
- Realistic rounded-squircle brand icon badges for all AI providers.
- **Free Only** (`FREE_ONLY`) and **Reliable** (`RELIABLE`) routing modes in `ModelRouter`, plus budget hard-limit enforcement in `ChatViewModel`.
- Expanded secret redaction in `KeystoreCryptoManager` and non-chat/discontinued model filtering across providers.

### Changed
- Updated bottom navigation Chat icon and dynamic version comparison in Settings **Check for App Updates**.
- Limited Kilo Gateway (12 models), AI Horde (6 models), OVH AI (5 models), and Google Gemini (15 models) to verified active subsets.
- Changed `rootProject.name` to `AndroLLM` and removed destructive Room fallback migration.

## [1.0.4] - 2026-12-09
### Added
- Keyless smart routing section (**HAL-X** and **AI SENSE**) and combined **Web Search Providers** card.
- Rounded-edge model search bar in Chat and hidden decision-only engines from Chat model picker.

## [1.0.3] - 2026-12-08
### Added
- Expanded provider catalog (AMD Token Labs, NVIDIA NIM, Cerebras, xKiro, APInex, Cohere, Hugging Face, Requesty, Z.ai).
- Compact provider cards, top-right **Test** button with active status dot, saved provider search, and delete controls.

## [1.0.2] - 2026-12-08
### Changed
- Renamed package & APK output to `com.androllm.app` / `AndroLLM.apk`.
- Improved Auto mode failover and Playground Web Search UI (`Parallel Search / Keenable Search`).

## [1.0.1] - 2026-12-08
### Added
- Privacy Mode (`FLAG_SECURE` screenshot & screen-share blocking) and Liquid Glass navbar blur/opacity polish.
