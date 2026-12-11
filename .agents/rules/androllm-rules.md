---
trigger: always_on
---

# AndroLLM Workspace Rules

- **Permanent Directory:** Only work in `C:\Users\vjxku\Documents\AndroLLM_repo`. Never use old `ModelFlow` or temporary scratch directories.
- **Application ID & Compatibility:** Never change `applicationId` (`com.androllm.app`), `modelflow.db`, `modelflow_settings`, or `modelflow_api_key_master`.
- **Signing & Secrets:** Never regenerate or replace `androllm-release.jks` (alias `androllm`), never expose or modify GitHub Actions signing secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`), and never commit secrets or keys.
- **Workflows & Versioning:** Preserve `.github/workflows/android-ci.yml`, `.github/workflows/release-apk.yml`, and automatic `appVersionCode` / `appVersionName` Gradle property injection in `app/build.gradle.kts`.
- **Releases:** Never publish a release or push a `v*` tag without explicit user permission. Never upload unsigned or debug APKs as production releases.
- **Safety & Testing:** Never run destructive Git commands without explicit permission. Always run unit tests and build verification before committing. Preserve Liquid Glass UI consistency and existing user data.
