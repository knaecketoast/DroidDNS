# Third-party notices

**DroidDNS 0.4.13-dev · Changes dated 20 December 2026**

Copyright © 2026 DroidDNS contributors. The project's own code is licensed under the [GNU General Public License, version 3](LICENSE) (GPL-3.0-only). The combined program is distributed under version 3 of the GPL. You may modify and redistribute it under those terms. There is no warranty to the extent permitted by applicable law. Individual components retain their own copyright notices and license terms.

DroidDNS is an independent community project offered free of charge. The GPL also permits commercial use and redistribution for a fee. The project makes no claim of affiliation with or endorsement by AdGuard or any other rights holder. Names and marks belong to their respective owners.

This index is [AI-generated](AI_DISCLOSURE.md). Third-party works and original license texts are attributed to their respective authors.

## Modifications

This development version adds opt-in autostart to the Android app. The shared introduction to the Android and web notices now uses the project name without a version number. The third-party components are unchanged from [0.4.12-dev](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.12-dev).

- **AdGuard Home v1.0.2**, © 2018–2026 AdGuard Home. [Upstream source at f22b1d1](https://github.com/AdguardTeam/AdGuardHome/tree/f22b1d1a1418189d6d2b07742f25df6fc3c4b32b) is licensed under [GPL v3](https://github.com/AdguardTeam/AdGuardHome/blob/v1.0.2/LICENSE.txt). DroidDNS integrates the engine into Android, disables DHCP and self-updates, and adapts the web build, dependencies, authentication and network access controls. The [patches](patches/) record changes to the upstream tree.
- **Graphics and product identification**. Generated text badges replace 142 service logos. Generic device outlines, a custom site icon and the project name replace other third-party graphics. Service names, blocking rules and copyright notices are preserved. The [graphics test](engine/Test-Graphics.mjs) checks the compiled files.
- **Android integration**. The [build script](scripts/Build-Engine.ps1) adds code for port 53, startup and language selection at compile time. The [web loader](engine/language/web-loader.cjs) limits the interface to English and German and follows the language selected on the phone. The [integration guide](docs/ENGINE.md) identifies the relevant sources.
- **dnsproxy v0.87.0**. Copyright 2020 Adguard Software Ltd. The Android build modifies `proxy/server.go`, `proxy/serverudp.go` and `proxy/servertcp.go` to accept pre-bound sockets and handle UDP and TCP. The original code is licensed under the [Apache License 2.0](licenses/Apache-2.0.txt). The [additional files](engine/port53/) carry their own license identifiers.

## License directory

| Component | Notices and texts |
| --- | --- |
| App, port helper and combined work | [GNU GPL version 3](LICENSE) and [short notices for the app and web interface](licenses/APK-NOTICE.txt) |
| AdGuard Home, Go 1.27.5, 45 Go modules, 130 npm entries and Rubik | [178 entries with license mappings](licenses/engine/COMPONENTS.tsv), [build inventory](engine/DEPENDENCIES.json), [81 distinct texts](engine/THIRD_PARTY.txt) and [additional notices](licenses/engine/ADDITIONAL-NOTICES.txt). Each digest in the table identifies a text block. The npm inventory includes production dependencies that may be omitted by the web build. |
| Go runtime and data | [Additional notices](licenses/engine/ADDITIONAL-NOTICES.txt) for Inferno, Sun, fiat-crypto, Gonum, Unicode and the [Public Suffix List](https://raw.githubusercontent.com/publicsuffix/list/d6c92f1bbb7433e5db7b8405c25d4035fb8ff376/public_suffix_list.dat), including the [MPL 2.0](licenses/engine/MPL-2.0.txt) terms for the list. |
| Web interface | Rubik 2.101, © 2015 The Rubik Project Authors, [SIL OFL 1.1](engine/rubik/LICENSE). Four unmodified WOFF2 fonts. See [toggle-selection](engine/toggle-selection/LICENSE) and the two collections of JavaScript notices above. |
| Android runtime | [Review scope](licenses/android/README.md), [versions and digests](licenses/android/inventory.json), [additional terms and credits](licenses/android/NOTICES.txt), [Apache License 2.0](licenses/Apache-2.0.txt) |
| Native code | [Android NDK r30, Bionic and LLVM compiler-rt](licenses/native/NOTICES.txt) |
| Incorporated source code | [Additional copyright notices and licenses](licenses/ORIGINS.md) for FlatBuffers, Protocol Buffers, etcd and xxHash |
| Source references | [Source index](licenses/SOURCES.json), [retrieval guide](docs/SOURCES.md) and [native components](licenses/native/REVIEW.md) |
| Gradle Wrapper 9.8.2 in the source package | [Upstream notices](licenses/gradle/NOTICE.txt) and [Apache License 2.0](licenses/Apache-2.0.txt). The Gradle distribution, Android SDK and NDK are obtained separately. JUnit 4.13.2 is used for testing. |

The following SHA-256 digests apply to the unmodified output of [Inventory.mjs](engine/Inventory.mjs) with LF line endings.

| File | SHA-256 |
| --- | --- |
| `engine/DEPENDENCIES.json` | `5b1a631013b4ef0b71c0c48520c9fbcf3d85658c07ed455b2f09414c131732b0` |
| `engine/THIRD_PARTY.txt` | `04705a979dd3541a12e16b95f73b6d6e3d099d8320a21d1c43f66d1823081ff2` |

The [licensing review](docs/LICENSING.md) explains what remains to be checked before distributing an APK.
