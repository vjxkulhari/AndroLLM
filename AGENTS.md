# AndroLLM — Project Memory & Engineering Guidelines

## 1. Repository & Project Overview
- **Application:** AndroLLM (*"One Workspace. Every AI Model. Complete Control."*)
- **Application ID:** `com.androllm.app`
- **Permanent Local Directory:** `C:\Users\vjxku\Documents\AndroLLM_repo`
- **GitHub Repository:** `https://github.com/vjxkulhari/AndroLLM`
- **Primary Branch:** `main`
- **Minimum / Target SDK:** `minSdk = 26`, `targetSdk = 35`, `compileSdk = 35`, Java/Kotlin `17`

### Multi-Module Architecture
- `:app` — Application entry point, navigation, Liquid Glass bottom bar, Splash screen, `AndroLLM.apk` output naming.
- `:core:model` — Domain models (`ProviderType`, `ModelInfo`, `RoutingMode`, `AppSettings`, `AutoSwitchTimeoutPreset`, `BudgetConfig`).
- `:core:designsystem` — Liquid Glass theme (`Dark`/`Light`/`System`), color palette, glass cards, pill buttons, chips.
- `:core:ui` — Shared UI components (`LiquidGlassNavBar`, `MarkdownRenderer`).
- `:core:security` — `KeystoreCryptoManager` (`AES-256-GCM` backed by Android Keystore), `ApiKeyVault`, `SettingsDataStore`.
- `:core:database` — Room database (`modelflow.db` preserved for upgrade compatibility) with explicit migrations (`MIGRATION_1_2`).
- `:core:network` — Streaming SSE adapters (`OpenAiCompatibleAdapter`, `GeminiProviderAdapter`, `AnthropicProviderAdapter`, `AiHordeProviderAdapter`, `DecisionProviderAdapter`, `WebSearchClient`).
- `:core:routing` — `ModelRouter`, `PromptClassifier`, `AdaptiveTimeoutCalculator`, `ProviderCooldownTracker`.
- `:core:analytics` — `AnalyticsRepository`, `CostCalculator`.
- `:feature:*` — `onboarding`, `home`, `chat`, `providers`, `models`, `playground`, `analytics`, `settings`.

---

## 2. Permanent Development Rules
1. **Work Only in the Permanent Directory:** Always use `C:\Users\vjxku\Documents\AndroLLM_repo`. Do not use old `ModelFlow` or temporary scratch directories.
2. **Preserve Identity & Upgrade Compatibility:**
   - Never change `applicationId` (`com.androllm.app`) or package structure.
   - Preserve `modelflow.db`, `modelflow_settings`, and `modelflow_api_key_master` so existing user keys, chats, and settings survive app updates.
   - Never re-enable destructive Room migrations (`.fallbackToDestructiveMigration()`).
3. **Production Signing & Secrets Protection:**
   - Never regenerate, replace, expose, modify, or delete the production keystore (`androllm-release.jks`, alias `androllm`).
   - Never include passwords, API keys, private signing keys, or keystore contents in code, logs, or documentation.
   - Never publish unsigned or debug APKs as production releases.
4. **Preserve Existing Functionality & UI:**
   - Maintain the modern **Liquid Glass** design language across Dark and Light themes.
   - Preserve API key security (`AES-256-GCM`, HTTPS enforcement, `allowBackup="false"`, `KeystoreCryptoManager.redactSecrets()`).
   - Preserve chat history, provider configurations, Smart Auto Switching, and user preferences.
5. **Git & Testing Discipline:**
   - Never use destructive Git commands (`reset --hard`, `push --force`, `clean -fd`) without explicit user permission.
   - Never discard uncommitted local changes; synchronize clean working trees with `git pull --ff-only origin main`.
   - Test all changes (`gradle testDebugUnitTest assembleDebug`) before committing.
   - Never publish a new release without explicit user permission.

---

## 3. UI & Design Guidelines
- Use `LiquidGlassBackground`, `LiquidGlassCard`, `LiquidGlassPillButton`, `LiquidGlassChip`, and `LocalLiquidGlassPalette` from `:core:designsystem`.
- Keep interfaces minimal, high-contrast, and uncluttered across Dark and Light themes.
- Respect `SettingsScreen` Privacy Mode (`FLAG_SECURE` screenshot/screen-share blocking) and Incognito Mode (zero local history persistence).

---

## 4. CI/CD, Versioning & Release Procedures

### Automated Workflows
- **`.github/workflows/android-ci.yml`**
  - Triggers on `push` and `pull_request` to `main`.
  - Sets up JDK 17 + Gradle `9.1.0`, runs `gradle testDebugUnitTest` and `gradle assembleDebug`, and uploads `AndroLLM-debug-apk` artifact.
- **`.github/workflows/release-apk.yml`**
  - Triggers on `push` of tags matching `v*`.
  - Computes `VERSION_NAME` (tag without leading `v`) and `VERSION_CODE = MAJOR * 10000 + MINOR * 100 + PATCH` (must be `> 6`).
  - Runs `gradle testDebugUnitTest`.
  - Decodes `ANDROID_KEYSTORE_BASE64` into `$RUNNER_TEMP/androllm-release.jks`, verifies alias `ANDROID_KEY_ALIAS`, and runs `gradle assembleRelease` with `-PappVersionCode`, `-PappVersionName`, and `-Pandroid.injected.signing.*`.
  - Verifies signature (`apksigner verify`), checks `versionCode` and `versionName` (`aapt2 dump badging`), generates `.sha256` checksum, and creates the GitHub Release (`prerelease: true` when tag contains `-`, e.g. `-beta`, `-rc1`).

### Required GitHub Actions Secrets
- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

### Stable & Beta Release Procedure (Only When Explicitly Requested)
1. Check the latest GitHub release and existing version tags (`gh release list`, `git tag --sort=-v:refname`).
2. Determine the next semantic version (e.g., `v1.0.7` for stable, `v1.0.7-beta.1` or `v1.0.7-rc1` for prerelease).
3. Test all intended changes locally (`gradle testDebugUnitTest assembleDebug`).
4. Update `CHANGELOG.md` and documentation where necessary.
5. Commit and push changes to `main`.
6. Verify **Android CI** completes with `success` on `main`.
7. Create and push the new tag (`git tag vX.Y.Z && git push origin vX.Y.Z`).
8. Let `.github/workflows/release-apk.yml` build, sign, verify, and publish the APK + `.sha256` checksum.
9. Verify the published release, APK, version metadata, SHA-256 checksum, and release notes.
10. Never reuse an existing tag or bypass the automatic release workflow.
