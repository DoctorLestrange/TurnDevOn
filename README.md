# TurnDevOn

A lightweight, privacy-first Android utility to inspect, open, and toggle **Developer options** from a single clean screen.

- **Package ID:** `com.doctorlestrange.turndevon`
- **Repository:** [DoctorLestrange/TurnDevOn](https://github.com/DoctorLestrange/TurnDevOn)
- **Minimum Android:** Android 7.0 (API 24)
- **Target Android:** API 37
- **License:** [MIT](LICENSE)

## Features

- **Live status:** Shows whether Developer options, USB debugging, toggle permission, and device policy restrictions are active.
- **Direct toggle:** Switch `DEVELOPMENT_SETTINGS_ENABLED` on or off with one tap once `WRITE_SECURE_SETTINGS` is granted via ADB (no root required).
- **Quick shortcuts:** Jump straight to Developer Settings, About phone, or System Settings with safe fallbacks.
- **Status & Access sheet:** Live diagnostics, copyable ADB grant and revoke commands, and manual unlock guidance.
- **Built for clarity and accessibility:** Light & dark themes, edge-to-edge UI, full RTL support, haptic feedback, large-font-friendly buttons, and WCAG AA contrast.
- **Zero telemetry:** No `INTERNET` permission, no ads, no analytics, no accounts, and backups/device transfers disabled (`android:allowBackup="false"`).

## Installation

1. Download the signed `TurnDevOn-v0.1.1.apk` from [Releases](https://github.com/DoctorLestrange/TurnDevOn/releases).
2. Optionally verify its integrity against the accompanying `TurnDevOn-v0.1.1.apk.sha256` file:
   ```bash
   sha256sum -c TurnDevOn-v0.1.1.apk.sha256
   ```
3. Install it on your device (or via ADB):
   ```bash
   adb install -r TurnDevOn-v0.1.1.apk
   ```

## One-Time Setup for Direct Toggling

Android protects `WRITE_SECURE_SETTINGS` and does not allow apps to request it through a normal permission dialog. To enable direct toggling without root, run this once from a computer with ADB:

```bash
adb shell pm grant com.doctorlestrange.turndevon android.permission.WRITE_SECURE_SETTINGS
```

To revoke the permission at any time:

```bash
adb shell pm revoke com.doctorlestrange.turndevon android.permission.WRITE_SECURE_SETTINGS
```

Without ADB, the app still shows live status and provides shortcuts to **About phone** (where you can tap **Build number** 7 times to unlock Developer options manually).

### Important Notes

- Direct toggling only writes the `DEVELOPMENT_SETTINGS_ENABLED` flag; it does not silently alter individual sub-settings such as USB debugging.
- Granting `WRITE_SECURE_SETTINGS` persists across toggles and is automatically removed if you uninstall the app.
- Managed work profiles or certain OEM skins (e.g., HyperOS, ColorOS, OriginOS) may restrict `WRITE_SECURE_SETTINGS` or `ACTION_APPLICATION_DEVELOPMENT_SETTINGS` by policy.

## Building From Source

### Prerequisites
- JDK 21 (or JDK 17+)
- Android SDK with API 37 platform installed

### Run Tests & Lint
```bash
./gradlew testDebugUnitTest lintDebug
```

### Build Signed Release APK Locally
Create a gitignored `keystore.properties` in the project root:
```properties
storeFile=release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```
Then run:
```bash
./gradlew assembleRelease
```
The signed APK is written to `app/build/outputs/apk/release/app-release.apk`.

Environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) take precedence over `keystore.properties` and are used by GitHub Actions.

## Automated Releases (GitHub Actions)

- **CI (`.github/workflows/ci.yml`):** Runs unit/Robolectric tests, Android Lint, and an R8 release compilation check on every push to `main` and pull request.
- **Release (`.github/workflows/release.yml`):** Triggered by pushing a `v*` tag (e.g., `v0.1.0`) or running manually via `workflow_dispatch`. It validates signing secrets, builds the signed APK, verifies the signature (`apksigner`) and version tag match (`aapt2`), generates a SHA-256 checksum, and publishes the release with notes extracted from `CHANGELOG.md`.

### Required Repository Secrets
Go to **Settings → Secrets and variables → Actions → New repository secret** and add:

| Secret | Value |
| --- | --- |
| `KEYSTORE_BASE64` | Base64-encoded contents of your release `.jks` keystore |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias inside the keystore |
| `KEY_PASSWORD` | Key password |

## Security & Privacy

See [SECURITY.md](SECURITY.md) for details on permission scope, privacy guarantees, and reporting vulnerabilities.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.

## License

Licensed under the [MIT License](LICENSE).
