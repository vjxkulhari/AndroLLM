# Changelog

All notable changes to **AndroLLM** are documented in this file.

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
