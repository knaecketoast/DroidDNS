# Licensing review for DroidDNS

> AI-generated DroidDNS documentation.

December 20, 2026. This technical review records the checks for 0.4.12-dev and the changes and verification for 0.4.13-dev. It does not replace legal advice on a particular distribution.

## Free of charge and open to forks

**We offer DroidDNS free of charge and without a profit motive.** Contributions and independent versions are welcome. DroidDNS licenses its own code under GPL-3.0-only. The version combined with AdGuard Home uses the GNU General Public License, version 3. Individual third-party components retain their own terms.

| Question | Answer |
| --- | --- |
| Can anyone fork the project and contribute? | Yes. Before [contributing](../CONTRIBUTING.md), check that you have the necessary rights to your contribution and retain existing copyright notices. |
| Can I keep my fork private? | Yes. You do not have to publish purely private changes. If you distribute copies, you must comply with the applicable terms. |
| Can someone sell the app or use it in a business? | Yes. The project chooses to distribute it free of charge. Recipients may use it commercially and charge for redistribution. |
| Can a statement in the README, the app or the terms of use prohibit sales? | No. [Sections 4, 5, 7 and 10 of the AdGuard Home license](https://github.com/AdguardTeam/AdGuardHome/blob/v1.0.2/LICENSE.txt) permit charging for copies and prohibit further restrictions on GPL rights. The [Open Source Initiative](https://opensource.org/faq) explains commercial use. An enforceable restriction on sales would require alternative or separately granted rights for every affected component. |
| Can someone distribute a modified APK and withhold the corresponding source? | GPL obligations apply when distributing the modified work as a whole. The online distribution method chosen here requires access to the Corresponding Source. The GPL does not require anyone to submit changes to this project as a pull request. |

**Finding for 0.4.12-dev.** The review found no conflict between the main license texts examined and the planned distribution under GPLv3. The build replaces the original service logos. The new provenance records document additional license texts. Before publication, verify the final revision, the rights to all project contributions and the completeness of the source offering. The project has not obtained individual trademark clearances.

## Where to provide licenses and notices

| Location | Content and purpose | Implementation |
| --- | --- | --- |
| Source package root | Include the full GPL, copyright notices, rights to modify and redistribute, the warranty disclaimer and a dated description of changes. Keep third-party notices with their components. | Distribute [LICENSE](../LICENSE), [README](../README.md), the [notice index](../THIRD_PARTY_NOTICES.md) and the [licenses directory](../licenses/) together, including in ZIP exports. |
| Modified third-party sources | Preserve the original notices and headers. Describe the scope of changes in the project documentation. For modified Apache-licensed files, also mark each change in the affected file. | See the [patches](../patches/), [integration notes](ENGINE.md) and [build script](../scripts/Build-Engine.ps1). The script marks the three modified dnsproxy files when generating the overlays. |
| Android app | Make **Lizenzen / Licenses** easy to find, even without a running service, login or root access. Provide offline access to project and upstream attribution, the change date, redistribution rights, warranty disclaimer, full GPL and third-party texts. | The [app](../app/src/main/java/io/droiddns/app/) and [Gradle build](../app/build.gradle) use local files under `assets/notices/`. [APK-NOTICE.txt](../licenses/APK-NOTICE.txt) summarizes the terms in German and English. The original texts govern. |
| Web interface | Retain the existing AdGuard Home notice. Link directly to local license pages from the login screen and dashboard. Account for JavaScript files and fonts delivered separately to browsers. | The [web build](../engine/language/build-web.mjs) and [integration code](../engine/language/web-loader.cjs) make `/assets/licenses-de.html` and `/assets/licenses-en.html` available from the device. |
| GitHub release and every other APK download | Link directly from the APK download to the complete Corresponding Source for the same version. Identify the license and changes. Also provide a separate, readable notice bundle and checksums. | Before uploading, replace the placeholders in the template below with actual links and verify the downloads. The notice bundle does not contain the full program source. |
| Screenshots, description and logo | Use third-party product names to identify components accurately. Avoid claims of official affiliation. Check the rights to third-party graphics and replace them where necessary. | DroidDNS uses its own name, app listing and [Android icon](../app/src/main/res/drawable/ic_shield.xml). Version 0.4.12-dev replaces the original service logos. |

**Basis for placement.** [GPLv3 §§ 0, 4 and 5](https://github.com/AdguardTeam/AdGuardHome/blob/v1.0.2/LICENSE.txt) require, among other things, preservation of notices and prominent identification of modifications with a relevant date. Section 5(d) contains an exception for existing interactive interfaces that did not display such notices. DroidDNS provides a visible menu entry in both interfaces. It does not require users to accept a startup dialog. The GPL distinguishes network interaction alone from conveying a copy. The web interface transfers files to the browser.

## Scope and references

- **GPL and Apache.** [AdGuard Home v1.0.2](https://github.com/AdguardTeam/AdGuardHome/tree/v1.0.2) and [urlfilter v0.23.4](https://github.com/AdguardTeam/urlfilter/blob/v0.23.4/LICENSE) include the GPLv3 text. This combination uses version 3. See [Apache’s explanation of compatibility with GPLv3](https://www.apache.org/licenses/GPL-compatibility.html). [Apache License 2.0 §§ 4 and 6](https://www.apache.org/licenses/LICENSE-2.0) cover the license copy, changes, notices to retain and limited trademark use. Include the relevant NOTICE texts. The [wrapper notice](../licenses/gradle/NOTICE.txt) belongs in the source package alongside the Gradle Wrapper.
- **Go and web.** The [178 inventory entries](../licenses/engine/COMPONENTS.tsv) reference 81 distinct [text blocks](../engine/THIRD_PARTY.txt). The checker verifies each reference by SHA-256. The review mapped the 45 Go modules individually. The 130 npm entries come from the production subset of the lockfile. They provide an upper bound on the JavaScript dependencies bundled. The table identifies the primary licenses in human-readable form. It does not constitute a machine-readable SPDX declaration.
- **Additional rights.** The [additional notices](../licenses/engine/ADDITIONAL-NOTICES.txt) retain attribution from the Go runtime, gcache, DHCP, bbolt, dns, LZ4, testify, Gonum, SolidJS, tslib, argparse and the Webpack build, among others. The collection includes all twelve third-party texts from Gonum as a precaution, including notices for tests. A notice alone does not establish that the associated tests ship with the program. Apache-2.0 and MIT cover different parts of YAML v3 and v4. Keep the MIT, BSD, ISC, Zlib, Python and other notices together with their conditions and disclaimers. Observe BSD restrictions on using contributors’ names in advertising and mark modified Zlib sources.
- **Data and fonts.** Retain the [Unicode notice](https://www.unicode.org/license.txt), the provenance of the [Public Suffix List](https://raw.githubusercontent.com/publicsuffix/list/d6c92f1bbb7433e5db7b8405c25d4035fb8ff376/public_suffix_list.dat) and the [MPL-2.0 text](../licenses/engine/MPL-2.0.txt). As a precaution, provide the exact list, generator and any modifications as source for the generated tables. [MPL §§ 3.1–3.3](https://www.mozilla.org/en-US/MPL/2.0/) apply to the covered files. The four Rubik fonts match the web project’s WOFF2 files. Include the copyright notice and [SIL OFL 1.1](https://openfontlicense.org/open-font-license-official-text/). Do not sell the fonts on their own. Check for Reserved Font Names before modifying them.
- **Android.** The [91 resolved modules](../licenses/android/README.md) comprise 45 AARs, 14 JARs and 32 metadata entries. SHA-256 hashes identify the 59 binary archives. The review covers the corresponding source archives, 68 embedded archives and 100 notice locations. In addition to Apache-2.0, parts of the [Kotlin standard library](https://github.com/JetBrains/kotlin/blob/v2.2.10/license/README.md) use BSD-3-Clause and BSL-1.0, among other licenses. Preserve the original META-INF notices during packaging. The previous APK’s five individual AndroidX license files did not cover all components.
- **Native binaries.** Check AdGuard Home, the port helper and AndroidX Graphics Path for each ABI. The [NDK notices](../licenses/native/NOTICES.txt) cover Bionic startup code, headers and [compiler-rt with the LLVM exceptions](https://github.com/llvm/llvm-project/blob/2d287f51eff2a5fbf84458a33f7fb2493cf67965/compiler-rt/LICENSE.TXT). Android supplies the dynamic system libraries. Review statically linked components separately.
- **Limits.** This review excludes compilers, separately downloaded SDKs and test-only programs from the APK contents. Redistributing these tools would require a separate review. Filter lists that users add later are subject to their own terms. Check redistribution rights before bundling or mirroring any list.

## Earlier device checks with 0.4.11-dev

For the 0.4.11-dev universal APK (version code 20), the review compared all 17 files under `assets/notices/` byte for byte with their originals. All nine native files matched their respective engine inventory entries or the AndroidX archive. This established the identity of the binaries. The individual statically linked components remained unresolved at that stage.

With the server running, the review covered the German Android license overview, GPL viewer and search on the Nubia X and LeEco Le Max 2. On both devices, users could read the web license pages in German and English before signing in. The [HTTPS test](../tests/lan-admin.mjs) checks both pages against each device’s certificate and verifies access controls for administration. Repeat these checks for the eventual release APK.

## Issues addressed in 0.4.12-dev

- **Third-party graphics.** The [AdGuard generator](https://github.com/AdguardTeam/AdGuardHome/blob/v1.0.2/scripts/blocked-services/main.go) reads from the [HostlistsRegistry](https://github.com/AdguardTeam/HostlistsRegistry#services-meta). This does not establish blanket trademark clearance for the included graphics. The Android engine now generates its own two-character abbreviations from service identifiers. The [binary check](../engine/Test-Graphics.mjs) found none of the 142 original SVG graphics in any of the three native builds. Testing the running host engine confirmed unchanged service names and identifiers, with 12 groups.
- **Web design.** The web interface uses DroidDNS in the page header, a custom favicon, an original router illustration and neutral device icons. It retains the AdGuard Home copyright notice. Component names identify the software without implying affiliation or endorsement. Review the applicable rights separately for promotional materials or any other use of third-party marks. See [Apache License 2.0 § 6](https://www.apache.org/licenses/LICENSE-2.0) and [GPLv3 § 7](https://github.com/AdguardTeam/AdGuardHome/blob/v1.0.2/LICENSE.txt#L313-L354).
- **FlatBuffers.** The review compared 45 Java classes in Emoji2 and 448 method entries against version 1.12.0. The [supplementary notices](../licenses/ORIGINS.md) include the additional BSD-3-Clause notice for `Utf8Safe.java`, which originated in Protocol Buffers. Include the supplementary notice file in both the APK and the separate notice bundle.
- **Reused functions.** The review checked references to etcd in bbolt and to xxHash in the LZ4 implementation against earlier sources. The [provenance analysis](../licenses/ORIGINS.md) distinguishes confirmed matches from undocumented intermediate revisions and includes the required copyright and license texts.
- **Native components.** The [native binary review](../licenses/native/REVIEW.md) identifies Bionic, startup and end objects, and any archive members linked into each of the three architectures. The offline bundle includes the [notices](../licenses/native/NOTICES.txt). Repeat the comparison whenever the NDK or compiler options change.
- **Source availability.** The review downloaded [237 external inputs](../licenses/SOURCES.json) and checked their hashes and lengths. The web packages also have source references for 52 revisions. The [verification procedure and its limits](SOURCES.md) explain how to match the sources to the actual release.

## Verification of 0.4.12-dev

In the local review build (version code 21), all 20 documents under `assets/notices/` and all nine native files matched the verified originals. The binary comparison covered three engine executables, three port helpers and three AndroidX graphics libraries. All 81 Android unit tests and 1,561 web tests passed. The review included a separate Android test build from the sanitized project and host tests of the engine. The visual checks on phones covered the previous version.

## Changes in 0.4.13-dev

This development version adds optional autostart to the Android app. The external source list is unchanged. The introductory notice shared by the APK and web interface now uses the project name without a version. The rebuilt engines include this change. The signed test APK matched all nine native files and 20 notice assets. External HTTPS checks covered the English and German web license pages. Recheck the [inventory](../engine/DEPENDENCIES.json), notices and web pages for any new candidate. The earlier device checks and native link-map comparison apply to the versions identified above.

## Checks for each release

1. **Fix the source revision.** Confirm the right to license project changes and contributions under the GPL. Follow the [official release checklist](BUILD.md#official-release-checklist) to build from a clean commit, verify the embedded revision and tag the tested commit. Record the version name, commit, checksums and changes together.
2. **Review release materials.** Document the origin of any additional screenshots, graphics and logos. Remove private data and avoid claims of third-party endorsement.
3. **Check the components.** Compare the provenance records and file checks above with the actual release inputs. Update the relevant notices if anything changes.
4. **Prepare the source download.** For the online distribution method chosen under [GPLv3 §§ 1 and 6(d)](https://github.com/AdguardTeam/AdGuardHome/blob/v1.0.2/LICENSE.txt#L220-L263), provide equivalent access to the complete, machine-readable Corresponding Source at no extra charge. Include the preferred form for modifying the Android, C, Go and web code, upstream sources, patches, overlays, required library sources that do not qualify for an exemption, and generation, build and installation scripts. Include the sources for files delivered to browsers. Apply the license definitions when identifying exempt, unmodified general-purpose tools and System Libraries. A GitHub-generated archive of this project alone omits externally retrieved sources.
5. **Check links and installation.** Even if you host the source elsewhere, explain how to obtain it directly beside the APK download and ensure it remains available. Test the build in a clean environment with your own signing key. Keep private signing keys, credentials, location data and device data out of the packages. If you supply a device with the software, separately assess the conditional requirements for Installation Information for User Products under section 6.
6. **Run final checks.** Compare the actual release candidate’s dependencies and bundled files again. Verify the menu and license texts in both languages with the server stopped, then check the license pages served over the web. Finally, test all downloads, including the license and source packages, in a clean environment.

## Reproduce the notice checks

Run these commands with Node.js from the project root.

```powershell
node scripts/Collect-Notices.mjs
node scripts/Collect-Notices.mjs --collect
```

The [checker](../scripts/Collect-Notices.mjs) verifies the [file manifest](../licenses/SHA256SUMS), the wrapper, mappings to the engine texts, the patches and the structure of the Android inventory. With `--collect`, it writes 20 files to a new `build/notices/` directory. It will not overwrite an existing destination. The manifest contains the SHA-256 hashes of the other 19 files, encoded in UTF-8 with LF line endings. Inspect the APK and any new dependencies separately. After a change, review the rights and texts first, then update the inventories and checksums together.

### Release page example

The [0.4.13-dev release](https://github.com/knaecketoast/DroidDNS/releases/tag/v0.4.13-dev) pairs the signed universal APK with the exact DroidDNS source, external source references, license notices and checksums. For each new build, update those links, dates and version numbers together.
