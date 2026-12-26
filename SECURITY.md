# Security Policy

## Privacy & Permission Scope

**TurnDevOn** (`com.doctorlestrange.turndevon`) is designed to operate completely offline:

- Requests **no** `INTERNET` or network permissions.
- Collects, stores, or transmits **no** user data or analytics.
- Disables Android cloud backup and device-to-device transfer (`android:allowBackup="false"` and explicit exclusion rules).
- Declares `android.permission.WRITE_SECURE_SETTINGS` solely to toggle `Settings.Global.DEVELOPMENT_SETTINGS_ENABLED` when explicitly granted by the user over ADB.
- You can revoke this permission at any time via:
  ```bash
  adb shell pm revoke com.doctorlestrange.turndevon android.permission.WRITE_SECURE_SETTINGS
  ```

## Verifying Release APKs

Every GitHub release includes:
- `TurnDevOn-vX.Y.Z.apk` — signed release APK verified by `apksigner` during CI.
- `TurnDevOn-vX.Y.Z.apk.sha256` — SHA-256 checksum for integrity verification.

Verify before installing:
```bash
sha256sum -c TurnDevOn-v0.1.0.apk.sha256
```

### Release Signing Certificate Fingerprint
- **SHA-256:** `8c12a3c009268bf3f6ddabff5eeb8f0ad177f8665b9cb3c371ea1a75d23bc41c`
- **Algorithm:** RSA 4096-bit

## Supported Versions

Only the latest published release receives security updates and bug fixes.

## Reporting a Vulnerability

Please report security issues privately through [GitHub Security Advisories](https://github.com/DoctorLestrange/TurnDevOn/security/advisories/new) rather than opening a public issue. Include:
- Affected app version
- Android version and device/OEM
- Steps to reproduce and potential impact
