# Source code for DroidDNS 0.4.13-dev

> AI-generated DroidDNS documentation.

For the [0.4.13-dev APK](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.13-dev), download the [DroidDNS source ZIP](https://github.com/knaecketoast/DroidDNS/releases/download/v0.4.13-dev/DroidDNS-0.4.13-dev-source.zip) and follow the [external source guide](https://github.com/knaecketoast/DroidDNS/releases/download/v0.4.13-dev/SOURCE-GUIDE.md). The guide includes the indexed dependencies and the additional web source archives. Use the matching links on each earlier release for previous versions.

The [source index](../licenses/SOURCES.json) lists 237 external files used to prepare this source tree. The [build instructions](BUILD.md) and [engine documentation](ENGINE.md) explain how DroidDNS uses them. The index helps you retrieve and verify the inputs. Before offering an APK for download, check that the source package covers that specific build.

## Source components

| Component | Where to find the source |
| --- | --- |
| DroidDNS | The [Android app](../app/), [native port helper](../root-helper/), [engine extensions](../engine/), [patches](../patches/), [scripts](../scripts/) and Gradle files from the relevant commit. |
| AdGuard Home | The [upstream source tree](https://github.com/AdguardTeam/AdGuardHome/tree/f22b1d1a1418189d6d2b07742f25df6fc3c4b32b). The build applies three patches, adds Go files and replaces the original service and product graphics when building the web interface and engine. The [graphics check](../engine/Test-Graphics.mjs) inspects the executables. |
| Go and its modules | The source archive for the Go version used, 45 module archives and the exact Public Suffix List used to generate the tables. See the [generator and notices](../licenses/engine/ADDITIONAL-NOTICES.txt) for details. |
| Android | The [Android inventory](../licenses/android/inventory.json) provides hashes for 59 Maven source archives. The other 32 nodes in the runtime dependency graph govern selection. Also review [FlatBuffers and other incorporated code](../licenses/ORIGINS.md) and the [native sources](../licenses/native/REVIEW.md). |
| Web | The index lists 130 npm production packages. Each entry has a `source` field that identifies the corresponding source revision. This matters particularly for TypeScript compiled to JavaScript. The Rubik font files come from the web project. Include the [license and copyright notice](../engine/rubik/LICENSE). |

## Verification and limits

The 0.4.12-dev review retrieved all 237 files over HTTPS on December 20, 2026. Version 0.4.13-dev reuses the same external input list and digests. The download checks below refer to that earlier review. They comprise 59 Android archives, 45 Go module archives, 130 npm packages and one file each for AdGuard Home, Go and the Public Suffix List. The Android source hashes came from the Android inventory. The review checked the Go modules against the local module cache and its Go checksums, and the npm packages against the integrity values in the patched lockfile.

The SHA-256 value for GitHub’s generated AdGuard Home archive records the file retrieved on that date. The Git commit and verified tree IDs define the build input. Investigate any change to the archive.

The 130 web packages map to 52 distinct source revisions. The archive endpoints for all 52 revisions responded to HTTP HEAD requests. For 89 packages, the revision came from the corresponding tag. For 38, it came from the `gitHead` field in npm metadata. For [SWC Helpers](https://github.com/swc-project/swc/tree/568b0b490d00e60c5a93e315648d1fb954e9c761), the review used the source reference in the npm provenance data. For [Solid Router](https://github.com/solidjs/solid-router/tree/890c520d511fc7a6f5de0e6a4a34cba283de4c4b) and [Solid Transition Group](https://github.com/solidjs/solid-transition-group/tree/fdb911f017ddfad6bc6c3a7ab0cef0ec205971c7), the review compared the version change with the publication date. The `evidence` field records the basis for each mapping. The review did not independently verify the npm attestation or reproduce every third-party package byte for byte.

## Verify the sources locally

```powershell
node scripts/Collect-Notices.mjs
node scripts/Collect-Sources.mjs
node scripts/Collect-Sources.mjs --download
node scripts/Collect-Sources.mjs --offline
```

With no arguments, the [source checker](../scripts/Collect-Sources.mjs) validates the index and its mappings to the inventories. With `--download`, it saves the 237 external inputs under `build/sources/` and checks each file’s length and SHA-256 hash. It verifies existing files and rejects mismatches. Use `--offline` to recheck cached files without network access. Each filename combines the hash and file extension. The checker does not download the 52 additional source revisions linked in the `source` fields.

The unmodified inputs are for local review. In particular, the original AdGuard Home archive contains the old graphics. Distributing this cache would include material that the build replaces in the finished program. The cache directory therefore stays out of Git and the project archive.

## When offering an APK for download

For the download method chosen under [GPLv3 § 6(d)](https://github.com/AdguardTeam/AdGuardHome/blob/v1.0.2/LICENSE.txt#L245-L260), provide equivalent access to the complete Corresponding Source at no extra charge. Place the source link or instructions next to the APK download. You may host the source elsewhere if you clearly explain how to obtain it and provide equivalent access. The APK distributor remains responsible for keeping the source available.

1. Archive the exact release commit, including the app, source changes, build, installation and generation scripts, and third-party notices. Document the public steps of the signing procedure used for the build. Omit private keys, account information and local build directories.
2. Provide the preferred form for modifying the code integrated into this build and the code delivered to browsers. Include all required library sources that do not qualify for an exemption. Compiled or minified web packages alone do not provide the original TypeScript sources. Cross-check the [source index](../licenses/SOURCES.json), [provenance records](../licenses/ORIGINS.md) and [NDK review](../licenses/native/REVIEW.md). Section 1 defines the exclusions for general-purpose tools and System Libraries.
3. Check redistribution rights before mirroring original third-party files. If you assemble a source bundle, preserve the modified sources and the steps needed to regenerate them. Exclude the third-party graphics removed from the build. When relying on external source hosts, check the version-specific links, licenses and availability.
4. Rebuild in a clean environment using the sources you actually offer. Verify the bundled texts against the [licensing review](LICENSING.md). Record the public release links and checksums only after completing these checks.
