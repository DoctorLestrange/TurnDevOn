# Changelog

All notable changes to **TurnDevOn** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.1] - 2026-12-27

> **Bugfix release**

### Fixed
- Fixed **Open Developer Settings** intermittently showing the system toast *"Please enable developer options first."* even when Developer options were already enabled:
  - Launched `Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS` with `Intent.FLAG_ACTIVITY_CLEAR_TASK` alongside `FLAG_ACTIVITY_NEW_TASK` so Android creates a fresh Developer Settings screen instead of reusing a stale Settings task with cached disabled state (leaving About phone and System Settings shortcuts unchanged).
  - Synchronized `openDeveloperSettings()` with any in-flight toggle write in `DevModeViewModel` so tapping **Open Developer Settings** right after toggling Developer options on waits for `Settings.Global.DEVELOPMENT_SETTINGS_ENABLED` to commit first, while coalescing duplicate taps and adding zero delay when idle.
- Added Robolectric and ViewModel regression tests covering intent flags and in-flight toggle ordering.

### Known Limitations
- On some OEM firmware builds (e.g., certain Samsung One UI 6.x builds), the system Settings app itself can still reject external `ACTION_APPLICATION_DEVELOPMENT_SETTINGS` launches; when that occurs, open **Settings → Developer options** directly.

## [0.1.0] - 2026-12-25

### Added
- Initial public release of **TurnDevOn** (`com.doctorlestrange.turndevon`).
- Live status dashboard for Developer options (`DEVELOPMENT_SETTINGS_ENABLED`), USB debugging (`ADB_ENABLED`), `WRITE_SECURE_SETTINGS` grant state, and `DISALLOW_DEBUGGING_FEATURES` device policy restrictions.
- Direct one-tap toggle when `WRITE_SECURE_SETTINGS` is granted via ADB (no root required).
- Quick shortcuts to Developer Settings, About phone, and System Settings with graceful fallbacks when unavailable.
- Status & Access bottom sheet with live diagnostics, package name, and one-tap copyable ADB grant/revoke commands.
- Light and dark Material 3 themes, edge-to-edge layout, RTL support, haptic feedback, and WCAG AA accessible contrast.
- Real-time `ContentObserver` synchronization while foregrounded and reliable refresh on resume.
- R8 code minification and resource shrinking enabled for release builds, with `SourceFile`/`LineNumberTable` retained for crash debugging.
- Unit, Robolectric, and Compose UI test suite plus GitHub Actions CI and signed release workflows.

[0.1.1]: https://github.com/DoctorLestrange/TurnDevOn/releases/tag/v0.1.1
[0.1.0]: https://github.com/DoctorLestrange/TurnDevOn/releases/tag/v0.1.0
