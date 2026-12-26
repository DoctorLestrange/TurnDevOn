# Contributing to TurnDevOn

Thanks for helping improve **TurnDevOn**!

## Development Setup
- JDK 21 (or JDK 17+)
- Android Studio or Android SDK command-line tools with API 37 platform
- No signing keystore is required for debug builds, tests, or lint.

## Before Opening a Pull Request
1. Run the test suite and lint checks:
   ```bash
   ./gradlew testDebugUnitTest lintDebug
   ```
2. Keep changes focused, minimal, and consistent with existing Kotlin/Compose conventions.
3. Add or update unit/Robolectric tests in `app/src/test/` for any behavioral change.
4. Check accessibility (content descriptions, WCAG AA contrast, large font scales) and RTL layouts for UI changes.
5. **Never commit** keystores (`*.jks`, `*.keystore`), `keystore.properties`, `local.properties`, or secrets.

## Reporting Bugs
Use the **Bug report** issue template and include your Android version, device/OEM skin, and whether `WRITE_SECURE_SETTINGS` has been granted.
