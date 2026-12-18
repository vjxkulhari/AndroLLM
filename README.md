<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/icon-dark.jpg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/icon-light.jpg" />
    <img src="docs/icon-light.jpg" alt="AndroLLM Logo" width="96" height="96" />
  </picture>
  <h1>AndroLLM</h1>
  <p><strong>One Workspace. Every AI Model. Complete Control.</strong></p>
  <p>
    A modern, privacy-first Android AI workspace built with Jetpack Compose and Liquid Glass UI — connect multiple LLM providers, route prompts intelligently, test keys live, and chat without vendor lock-in.
  </p>

  <p>
    <a href="https://github.com/vjxkulhari/AndroLLM/releases/latest">
      <img src="https://img.shields.io/github/v/release/vjxkulhari/AndroLLM?style=for-the-badge&color=6366F1" alt="Latest Release" />
    </a>
    <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0+" />
    <img src="https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin & Compose" />
    <img src="https://img.shields.io/github/license/vjxkulhari/AndroLLM?style=for-the-badge" alt="License" />
  </p>

  <p>
    <a href="https://github.com/vjxkulhari/AndroLLM/releases/latest"><strong>⬇ Download Latest APK (v1.0.8)</strong></a>
  </p>
</div>

---

## Screenshots

<table>
  <tr>
    <td align="center"><strong>Chat</strong></td>
    <td align="center"><strong>Playground</strong></td>
    <td align="center"><strong>AI Providers</strong></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/chat.png" alt="Chat Screen" width="240" /></td>
    <td><img src="docs/screenshots/playground.png" alt="Playground Screen" width="240" /></td>
    <td><img src="docs/screenshots/providers.png" alt="Providers Screen" width="240" /></td>
  </tr>
  <tr>
    <td align="center"><strong>Analytics</strong></td>
    <td align="center"><strong>Settings</strong></td>
    <td align="center"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/analytics.png" alt="Analytics Screen" width="240" /></td>
    <td><img src="docs/screenshots/settings.png" alt="Settings Screen" width="240" /></td>
    <td></td>
  </tr>
</table>

---

## Key Features

- **Unified Multi-Provider Chat**
  - Switch seamlessly between connected models or use **Auto** mode.
  - Deduplicated model picker with instant search and provider-level fallback when the same model is available across multiple providers.
- **Provider health**
  - Cached models refresh in the background. Expand an enabled provider to see ready models and recent successful requests. Free Only requires current evidence of zero cost.
- **Images in Chat**
  - Ask in English, Hindi or Hinglish or use `/image` to generate directly with an enabled OpenAI, Gemini or OpenRouter provider. Name a model to pin it. Provider charges may apply.
- **Playground with Web Search & Fallback Chain**
  - Test prompts with automatic fallback across active models.
  - Built-in **Search the Web** toggle powered by **Parallel Search** and **Keenable Search** (keyless).
- **Live Model Fetching & Selective Import**
  - Click **Fetch Models** when adding an API key to preview only active, chat-capable models from your key.
  - Automatically filters out non-chat endpoints (embeddings, TTS, audio, image/video generation, moderation, robotics) and legacy/discontinued models across all providers.
- **One-Tap Provider Health Check & Test Report**
  - Tap **Test** in the Providers tab to verify all active API keys, keyless providers, and web search engines, then inspect a detailed **Provider Test Report** popup showing working vs. invalid/failed models.
- **Keyless Free Providers & Smart Routing**
  - Includes pre-configured keyless AI providers (**Kilo Gateway**, **OVH AI Endpoints**, **AI Horde**) and keyless decision engines (**HAL-X**, **AI SENSE**) for Auto routing.
  - Quick **Get API Key** directory right inside the Providers screen.
- **Hardware-Backed Security & Privacy**
  - API keys are encrypted locally using **AES-256-GCM** backed by the Android Keystore.
  - **Privacy Mode** blocks screenshots and screen sharing (`FLAG_SECURE`), plus **Incognito Mode** for zero local history.
- **In-App Update Checker**
  - Compares against the running app version via GitHub Releases and highlights when a new update is available.

---

## Supported Providers

| Category | Providers |
| :--- | :--- |
| **API Key Providers** | OpenAI, Google Gemini, Anthropic Claude, Groq, DeepSeek, OpenRouter, Mistral AI, xAI, Together AI, NVIDIA NIM, Cerebras, AMD Token Labs, Cohere, Hugging Face, FreeModel, Requesty, xKiro, APInex, Z.ai, Custom OpenAI-Compatible |
| **Keyless AI (Free)** | Kilo Gateway, OVH AI Endpoints, AI Horde |
| **Keyless Routing** | HAL-X, AI SENSE |
| **Web Search (Keyless)** | Parallel Search, Keenable Search |

---

## Project Architecture

AndroLLM follows a clean, multi-module Android architecture:

```text
AndroLLM/
├── app/                   # Application entry point, navigation & Liquid Glass navbar
├── core/
│   ├── analytics/         # Usage metrics & request telemetry
│   ├── database/          # Room entities & DAOs
│   ├── designsystem/      # Liquid Glass theme, palette, and shared components
│   ├── model/             # Domain models & ProviderType definitions
│   ├── network/           # Streaming SSE adapters (OpenAI, Gemini, Anthropic, AI Horde, Search)
│   ├── routing/           # Auto routing, fallback chain & decision engine integration
│   ├── security/          # AES-256-GCM Android Keystore vault & DataStore settings
│   └── ui/                # Shared UI helpers
├── feature/
│   ├── analytics/         # Usage & latency dashboard
│   ├── chat/              # Main chat experience & model picker
│   ├── home/              # Workspace entry
│   ├── models/            # Model catalog management
│   ├── onboarding/        # First-run setup
│   ├── playground/        # Fallback chain & web-search playground
│   ├── providers/         # Provider management, Fetch Models & Test Report
│   └── settings/          # Theme, Privacy Mode, Data Management & Updater
└── docs/                  # Repository icon & app screenshots
```

---

## Tech Stack

- **Language:** Kotlin
- **UI:** Jetpack Compose, Material 3, Custom Liquid Glass Design System
- **DI:** Hilt
- **Networking:** OkHttp + Server-Sent Events (SSE) + Kotlinx Serialization
- **Persistence:** Room + Jetpack DataStore
- **Security:** Android Keystore (`AES-256-GCM`)

---

## Building from Source

1. Clone the repository:
   ```bash
   git clone https://github.com/vjxkulhari/AndroLLM.git
   cd AndroLLM
   ```
2. Open in **Android Studio** (or build via Gradle with JDK 17):
   ```bash
   ./gradlew testDebugUnitTest assembleDebug
   ```
3. The APK is generated at `app/build/outputs/apk/debug/AndroLLM.apk`.

---

## License

This project is licensed under the terms of the [LICENSE](LICENSE) file in this repository.
