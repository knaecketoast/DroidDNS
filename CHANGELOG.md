# Changelog

DroidDNS is an [AI-generated project](AI_DISCLOSURE.md). Each release links to a signed universal APK, checksums, source downloads and third-party notices.

## [0.4.13-dev](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.13-dev) · 2026-12-20

### Added

- Optional [autostart after reboot](README.md#autostart-after-reboot) for an approved Wi-Fi access point and address. DroidDNS waits up to five minutes for the connection.
- Separate approval to restore HTTPS administration on the trusted subnet.
- English and German setup guidance for Android permissions, network checks and stopping the service.

### Changed

- If Android cannot find a saved Wi-Fi network while the screen is off, DroidDNS can briefly wake the display during an approved start or recovery. The lock screen stays in place.
- Android and web license notices share a version-independent introduction.

### Updating

Install the signed APK over the existing app. Start DNS manually and enable autostart on each phone that needs it. Stopping the server or installing another update clears that approval.

[Device results and limitations](docs/BUILD.md#reboot-results) · [Compare changes](https://github.com/knaecketoast/DroidDNS/compare/v0.4.12-dev...v0.4.13-dev)

## [0.4.12-dev](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.12-dev) · 2026-12-20

First public development release. It includes DNS over UDP and TCP on port 53, AdGuard Home filtering, optional LAN administration over HTTPS and Wi-Fi recovery during a running session.
