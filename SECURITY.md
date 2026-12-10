# Security Policy

## Reporting a Vulnerability
If you discover a security issue in **AndroLLM** (such as credential leakage, encryption flaws, or TLS validation issues), please report it privately via GitHub Security Advisories or by contacting the repository maintainer rather than opening a public issue.

## Security Guarantees
- API keys are encrypted locally using **AES-256-GCM** backed by the Android Keystore (`KeystoreCryptoManager`).
- All remote provider connections enforce HTTPS (`usesCleartextTraffic="false"` and runtime URL validation).
- Android cloud backups are disabled (`allowBackup="false"`, `fullBackupContent="false"`).
- Error messages and logs pass through `KeystoreCryptoManager.redactSecrets()` to strip API keys and Bearer tokens.
