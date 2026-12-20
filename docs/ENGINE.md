# DNS engine

> AI-generated DroidDNS documentation

DroidDNS builds AdGuard Home and its web interface from [upstream release v1.0.2](https://github.com/AdguardTeam/AdGuardHome/releases/tag/v1.0.2). The [build guide](BUILD.md) lists the prerequisites and the order of the build steps. The [engine directory](../engine/) contains the integration code, tests, and dependency inventory.

## Source and patches

[Build-Engine.ps1](../scripts/Build-Engine.ps1) verifies upstream commit `f22b1d1a1418189d6d2b07742f25df6fc3c4b32b` and checks the Git tree IDs as it applies the [patches](../patches/).

| Patch | Effect |
| --- | --- |
| [Integration](../patches/adguardhome-v1.0.2.patch) | Disables DHCP and self-updates, validates the supplied configuration, and adapts the web build for Windows. |
| [Dependencies](../patches/adguardhome-v1.0.2-dependencies.patch) | Updates selected Go and npm packages, their checksums, and the lockfile. |
| [LAN administration](../patches/adguardhome-v1.0.2-lan.patch) | Adds optional HTTPS access with source address and authentication checks. |

The patched tree ID is `087c3143e7db2933f5948a4f2f23b380aeac5d98`. Two further build steps preserve the verified source files.

- A Go overlay integrates the [port 53 code](../engine/port53/) into AdGuard Home and a verified copy of dnsproxy v0.87.0.
- The [language integration](../engine/language/) applies the app’s German or English language setting to the sign-in page and dashboard. A webpack loader adapts language selection in the upstream client. Go embeds the generated files in the engine.

## Native executables

The build produces two Android position-independent executables (PIEs) targeting API 26 for each of `arm64-v8a`, `armeabi-v7a`, and `x86_64`. Both files use the `.so` extension for APK packaging.

- `libadguardhome.so` runs under the app UID and handles DNS queries and web requests.
- [Build-BindHelper.ps1](../scripts/Build-BindHelper.ps1) compiles `libdgbind.so` from [bind53.c](../root-helper/bind53.c). The helper verifies the peer and, once authorized, binds two sockets created by the engine to port 53, one for UDP and one for TCP. It then closes its copies and exits.

## Verification

The engine build checks target selection, language handling, web assets, and ELF properties. The script also supports the following options.

| Option | Coverage |
| --- | --- |
| `-Test` | Runs [Windows host tests](../engine/Test-Host.mjs) for sign-in, DNS, and filtering, [LAN tests](../engine/Test-Lan.mjs) for HTTPS and access controls, and the upstream web tests. |
| `-TestPort53` | Runs unprivileged Linux tests on Ubuntu under WSL. These exercise the Go code for canceling a bind, verifying socket identity, pausing, and resuming without the privileged helper. |
| `-Audit` | Checks production npm dependencies and Go binaries against current vulnerability data. Requires network access. |

## Inventory and licenses

After building all three pairs of executables, use [Inventory.mjs](../engine/Inventory.mjs) to generate the [inventory](../engine/DEPENDENCIES.json) and [license texts](../engine/THIRD_PARTY.txt). For your own builds, review changes to source files, components, and SHA-256 digests. [Verify-Apk.ps1](../engine/Verify-Apk.ps1) compares the local executables and the corresponding APK entries with the inventory. Verify the APK signature separately.

AdGuard Home is licensed under the GNU GPL version 3. The [third-party notices](../THIRD_PARTY_NOTICES.md) document modifications and additional components.

## Graphics in the Android build

The build script replaces the original service catalog’s SVGs with text abbreviations in a separate Go file. The web interface changes also replace the graphical header, original site icons, router illustration, and four operating system icons. The [graphics test](../engine/Test-Graphics.mjs) runs for each Android architecture. It checks the executable’s contents, verifies all 142 service abbreviations, and confirms that the remaining service data is unchanged. The [source records](SOURCES.md) describe the inputs before these build steps.
