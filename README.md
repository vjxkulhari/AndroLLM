<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.jpg" width="110" alt="AndroLLM App Icon" />
</p>

# AndroLLM

**One Workspace. Every AI Model. Complete Control.**

AndroLLM is a native Android application built with **Kotlin**, **Jetpack Compose**, **Material 3 + Liquid Glass**, **Hilt**, **Room**, **OkHttp SSE**, and **Android Keystore** encryption. It lets users bring their own API keys (BYOK) or use built-in keyless AI, decision, and web search providers across a unified workspace.

## Supported Providers
- OpenAI (`https://api.openai.com/v1/`)
- Google Gemini (`https://generativelanguage.googleapis.com/v1beta/`)
- Anthropic Claude (`https://api.anthropic.com/v1/`)
- Groq (`https://api.groq.com/openai/v1/`)
- DeepSeek (`https://api.deepseek.com/v1/`)
- OpenRouter (`https://openrouter.ai/api/v1/`)
- Mistral AI (`https://api.mistral.ai/v1/`)
- xAI (`https://api.x.ai/v1/`)
- Together AI (`https://api.together.xyz/v1/`)
- Custom OpenAI-compatible HTTPS endpoints

## Architecture
Modular Clean Architecture + MVVM:
- `:app` — Navigation, `MainActivity`, `ModelFlowApplication`
- `:core:model` — Domain models
- `:core:designsystem` — Liquid Glass theme, palette, and reusable glass components
- `:core:ui` — Floating bottom navigation bar and Markdown/code block renderer
- `:core:security` — Android Keystore AES-256-GCM `KeystoreCryptoManager`, `ApiKeyVault`, `SettingsDataStore`, secret redaction
- `:core:database` — Normalized Room database (`providers`, `api_credential_metadata`, `models`, `conversations`, `messages`, `request_logs`, `model_performance`, `prompt_templates`)
- `:core:network` — Unified `AiProviderAdapter` implementations for OpenAI-compatible, Gemini, and Anthropic SSE streaming & model discovery
- `:core:routing` — Local `PromptClassifier`, `ProviderCooldownTracker`, and `ModelRouter` (Manual, Fastest, Smart, Economical, Balanced)
- `:core:analytics` — `CostCalculator` and `AnalyticsRepository`
- `:feature:*` — `onboarding`, `home`, `chat`, `providers`, `models`, `playground`, `analytics`, `settings`

## Security & Privacy
- API keys are encrypted using Android Keystore (`AES/GCM/NoPadding`, 256-bit) and stored separately from Room.
- `android:allowBackup="false"` and `android:usesCleartextTraffic="false"` are enforced.
- HTTPS is required for all remote provider endpoints.
- Privacy Mode disables local conversation persistence.

## Build & Test
```bash
./gradlew testDebugUnitTest assembleDebug
```
