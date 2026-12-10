# Contributing to AndroLLM

Thank you for your interest in contributing to **AndroLLM**!

## Getting Started
1. Fork the repository and create a feature branch from `main`.
2. Open the project in Android Studio (JDK 17, Android SDK 35).
3. Run unit tests and build locally before opening a pull request:
   ```bash
   gradle testDebugUnitTest assembleDebug
   ```

## Guidelines
- Follow the existing multi-module architecture (`app`, `core/*`, `feature/*`).
- Keep UI components consistent with the Liquid Glass design system in `core/designsystem`.
- Never commit API keys, keystore files, or `local.properties` secrets.
- Add unit tests for routing, pricing, parsing, or security changes.
